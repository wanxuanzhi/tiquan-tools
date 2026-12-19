package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * ChannelSupervisor 的 Android 生产接线：真实探测四个通道，状态存入 app 私有
 * SharedPreferences；切换事件同时写 SecurityLog。只读探测 su/Shizuku 可能触发
 * 系统或管理器的授权提示，因此只能由用户明确开启的后台服务/界面线程调用。
 */
final class ChannelRuntime {
    private static final String PREFS = "channel_supervisor";
    private static final String KEY_STATE = "state";
    private static final Object TICK_LOCK = new Object();

    private ChannelRuntime() {}

    static ChannelSupervisor load(Context context) {
        Context app = app(context);
        if (app == null) {
            return new ChannelSupervisor(new ChannelSupervisor.Config(), null, null);
        }
        return new ChannelSupervisor(new ChannelSupervisor.Config(),
                new AndroidProbe(app), new PrefsStore(app));
    }

    static ChannelSupervisor.ProbeResult probeChannel(Context context,
                                                      ChannelSupervisor.Channel channel) {
        Context app = app(context);
        if (app == null) return ChannelSupervisor.ProbeResult.unavailable("缺少 Context");
        if (!AppIntegrity.isOfficial(app)) {
            return ChannelSupervisor.ProbeResult.unavailable("非官方签名，已禁用通道探测");
        }
        return new AndroidProbe(app).probe(channel);
    }

    /** 串行探测全部通道、更新主通道并持久化。 */
    static ChannelSupervisor.Plan tick(Context context) {
        Context app = app(context);
        if (app == null) return null;
        synchronized (TICK_LOCK) {
            ChannelSupervisor supervisor = load(app);
            ChannelSupervisor.Plan plan = supervisor.tick(System.currentTimeMillis());
            // 把 supervisor 选出的主通道交给 RootBridge，后续命令才会真正走热备结果；
            // 没有 Root 通道（只剩降级 shell/NONE）时清掉显式偏好，避免把 shell 当 Root。
            if (plan.primary.isRootCapable()) {
                RootBridge.setPreferredRootChannel(plan.primary);
            } else {
                RootBridge.clearPreferredRootChannel();
            }
            if (plan.switched) {
                try {
                    SecurityLog.add(app, "channel-switch",
                            plan.previousPrimary.name() + " -> " + plan.primary.name()
                                    + " (" + plan.status(plan.primary).name() + ")");
                } catch (Throwable ignored) {}
            }
            return plan;
        }
    }

    private static final class PrefsStore implements ChannelSupervisor.StateStore {
        private final SharedPreferences sp;

        PrefsStore(Context app) {
            sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        }

        @Override
        public String load() {
            try {
                return sp.getString(KEY_STATE, "");
            } catch (Throwable ignored) {
                return "";
            }
        }

        @Override
        public void save(String state) {
            try {
                sp.edit().putString(KEY_STATE, state == null ? "" : state).apply();
            } catch (Throwable ignored) {}
        }
    }

    private static final class AndroidProbe implements ChannelSupervisor.Probe {
        private final Context app;
        private ChannelSupervisor.ProbeResult tickRootd;
        private ChannelSupervisor.ProbeResult tickShizukuSu;

        AndroidProbe(Context app) {
            this.app = app;
        }

        @Override
        public ChannelSupervisor.ProbeResult probe(ChannelSupervisor.Channel channel) {
            if (channel == null) return ChannelSupervisor.ProbeResult.unavailable("通道为空");
            switch (channel) {
                case ROOTD:
                    tickRootd = probeRootd();
                    return tickRootd;
                case SHIZUKU_SU:
                    tickShizukuSu = probeShizukuSu();
                    return tickShizukuSu;
                case DIRECT_SU:
                    return probeDirectSu();
                case SHIZUKU_SHELL:
                    return probeShizukuShell();
                default:
                    return ChannelSupervisor.ProbeResult.unavailable("不支持的通道");
            }
        }

        private ChannelSupervisor.ProbeResult probeRootd() {
            if (!RootBootstrap.configFile(app).isFile()) {
                return ChannelSupervisor.ProbeResult.unavailable("rootd 未配置");
            }
            RootDaemonClient client = null;
            try {
                client = RootDaemonClient.open(app);
                RootDaemonClient.Result r = client.exec("id", 5000);
                String out = r.combined();
                if (r.ok() && out.contains("uid=0")) {
                    return ChannelSupervisor.ProbeResult.available("rootd uid=0");
                }
                if (r.timedOut) {
                    return ChannelSupervisor.ProbeResult.commandFailed("rootd id 超时");
                }
                return ChannelSupervisor.ProbeResult.commandFailed(
                        "rootd id code=" + r.code);
            } catch (Throwable e) {
                return ChannelSupervisor.ProbeResult.unavailable(
                        "rootd 连接失败: " + shortError(e));
            } finally {
                if (client != null) try { client.close(); } catch (Throwable ignored) {}
            }
        }

        private ChannelSupervisor.ProbeResult probeShizukuSu() {
            if (!ShizukuBridge.isInstalled(app)) {
                return ChannelSupervisor.ProbeResult.unavailable("Shizuku 未安装");
            }
            if (!ShizukuBridge.binderAlive()) {
                return ChannelSupervisor.ProbeResult.unavailable("Shizuku binder 不可用");
            }
            if (!ShizukuBridge.hasPermission()) {
                return ChannelSupervisor.ProbeResult.unavailable("Shizuku 未授权");
            }
            RootBridge.CmdResult r = ShizukuBridge.runRootScriptResult("id", 5000);
            if (r == null) {
                return ChannelSupervisor.ProbeResult.unavailable(
                        "Shizuku shell su 不可用或服务未就绪");
            }
            if (r.ok() && r.out.contains("uid=0")) {
                return ChannelSupervisor.ProbeResult.available("Shizuku shell su uid=0");
            }
            if (r.timedOut) {
                return ChannelSupervisor.ProbeResult.commandFailed("Shizuku su id 超时");
            }
            return ChannelSupervisor.ProbeResult.commandFailed(
                    "Shizuku su id code=" + r.code);
        }

        private ChannelSupervisor.ProbeResult probeDirectSu() {
            // 已经有更高优先级 Root 通道时不去拉起 su，避免后台反复弹管理器授权框；
            // 一旦高优先级通道不可用，下一次 tick 会真正探测直接 su。
            if (tickRootd != null && tickRootd.status == ChannelSupervisor.ProbeStatus.AVAILABLE) {
                return ChannelSupervisor.ProbeResult.unknown("rootd 已可用，跳过直接 su 探测");
            }
            if (tickShizukuSu != null
                    && tickShizukuSu.status == ChannelSupervisor.ProbeStatus.AVAILABLE) {
                return ChannelSupervisor.ProbeResult.unknown(
                        "Shizuku shell su 已可用，跳过直接 su 探测");
            }
            RootBridge.CmdResult r = RootBridge.runRootDirect("id", 5000);
            if (r == null) return ChannelSupervisor.ProbeResult.unavailable("直接 su 不可用");
            String out = r.out == null ? "" : r.out;
            if (r.ok() && out.contains("uid=0")) {
                return ChannelSupervisor.ProbeResult.available("直接 su uid=0");
            }
            if (r.timedOut) {
                return ChannelSupervisor.ProbeResult.commandFailed("直接 su id 超时");
            }
            if (r.code == -1 && (out.contains("启动失败") || out.contains("没有可用的 su"))) {
                return ChannelSupervisor.ProbeResult.unavailable("没有可用的 su");
            }
            return ChannelSupervisor.ProbeResult.commandFailed(
                    "su 未授权或返回 code=" + r.code);
        }

        private ChannelSupervisor.ProbeResult probeShizukuShell() {
            if (!ShizukuBridge.isInstalled(app)) {
                return ChannelSupervisor.ProbeResult.unavailable("Shizuku 未安装");
            }
            if (!ShizukuBridge.binderAlive()) {
                return ChannelSupervisor.ProbeResult.unavailable("Shizuku binder 不可用");
            }
            if (!ShizukuBridge.hasPermission()) {
                return ChannelSupervisor.ProbeResult.unavailable("Shizuku 未授权");
            }
            RootBridge.CmdResult r = ShizukuBridge.runShellScriptResult("id -u", 5000);
            if (r == null) {
                return ChannelSupervisor.ProbeResult.unavailable("Shizuku shell 不可用");
            }
            String out = r.out == null ? "" : r.out.trim();
            if (r.ok() && "2000".equals(out)) {
                return ChannelSupervisor.ProbeResult.available("Shizuku shell uid=2000");
            }
            if (r.code == -1 && (out.contains("不可用或未授权") || out.contains("身份不是")
                    || out.contains("尚未就绪") || out.contains("应用上下文不可用")
                    || out.contains("不可用") || out.contains("无法保证")
                    || out.contains("无法使用") || out.contains("等待 Shizuku"))) {
                return ChannelSupervisor.ProbeResult.unavailable(out);
            }
            if (r.timedOut) {
                return ChannelSupervisor.ProbeResult.commandFailed("Shizuku shell id 超时");
            }
            return ChannelSupervisor.ProbeResult.commandFailed(
                    "Shizuku shell id code=" + r.code);
        }
    }

    private static Context app(Context context) {
        if (context == null) return null;
        Context c = context.getApplicationContext();
        return c == null ? context : c;
    }

    private static String shortError(Throwable t) {
        if (t == null) return "";
        String m = t.getMessage();
        if (m == null || m.length() == 0) m = t.getClass().getSimpleName();
        return m.length() > 160 ? m.substring(0, 160) + "..." : m;
    }
}
