package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Calendar;
import java.util.Locale;

/**
 * v0.35.2 实验性能力（极客模式）总闸与 4 张会话伪装卡的状态/路由模型。
 *
 * <p>总闸是写操作前置门：默认关闭；关闭时 4 项能力状态全部置为未启用。
 * 具体写操作仍复用 SessionSpoofManager（独立 root helper 私有 mount namespace、
 * resetprop -n 内存属性、失败回滚、退出/超时恢复）；本类不执行任何系统写入。
 * SELinux 仍只检查不 apply。</p>
 */
final class Experimental {
    static final String MASTER = "master";
    static final String OVERLAY = "overlay_session";
    static final String PROP = "prop_spoof";
    static final String SELINUX = "selinux_session";
    static final String ANTI = "anti_detect";
    static final String[] IDS = {OVERLAY, PROP, SELINUX, ANTI};

    private static final String PREFS = "experimental_gate_v1";
    private static final String K_MASTER = "master_on";

    /** 总闸未开时点击启用：引导先开总闸再继续确认。 */
    static final int GATE_MASTER_FIRST = 1;
    /** 总闸已开时可直接进入滑动确认。 */
    static final int GATE_DIRECT = 2;
    /** 能力不可用（无 Root/无载体）。 */
    static final int GATE_UNAVAILABLE = 3;

    private Experimental() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean isExperimentalId(String id) {
        if (id == null) return false;
        for (String i : IDS) if (i.equals(id)) return true;
        return false;
    }

    static boolean masterOn(Context c) {
        if (c == null) return false;
        try { return sp(c).getBoolean(K_MASTER, false); } catch (Throwable t) { return false; }
    }

    /** 写总闸；关闭总闸时同步把 4 项能力的启用标记全部清零（写操作清理由调用方执行）。 */
    static void setMasterOn(Context c, boolean on) {
        if (c == null) return;
        try { sp(c).edit().putBoolean(K_MASTER, on).apply(); } catch (Throwable ignored) {}
        if (!on) {
            for (String id : IDS) FeatureStore.setEnabled(c, id, false);
        }
    }

    /** 总闸开启且单项标记为启用。 */
    static boolean featureOn(Context c, String id) {
        return isExperimentalId(id) && masterOn(c) && FeatureStore.enabled(c, id);
    }

    static int enabledCount(Context c) {
        int n = 0;
        for (String id : IDS) if (featureOn(c, id)) n++;
        return n;
    }

    /** 纯状态文案；selinux_session 启用时明确为只读检查。 */
    static String stateLabel(boolean master, boolean flag, String id, boolean en) {
        if (!master || !flag) return en ? "Off · experimental" : "未启用·实验";
        if (SELINUX.equals(id)) return en ? "Check only" : "只读·检查";
        return en ? "On · experimental" : "已启用·实验";
    }

    static String stateLabel(Context c, String id, boolean en) {
        return stateLabel(masterOn(c), FeatureStore.enabled(c, id), id, en);
    }

    /** 点击启用时的门禁决策（纯函数，可 JVM 断言）。 */
    static int gatePlan(boolean master, boolean wantOn, boolean available) {
        if (!wantOn) return GATE_DIRECT;
        if (!available) return GATE_UNAVAILABLE;
        return master ? GATE_DIRECT : GATE_MASTER_FIRST;
    }

    /**
     * 搜索直达路由：OverlayFS / 属性伪装 / 反检测 / SELinux / 实验 → master 或对应功能 id。
     * 纯函数，无 Context。
     */
    static String route(String query) {
        if (query == null) return null;
        String q = query.trim().toLowerCase(Locale.US);
        if (q.length() == 0) return null;
        if (q.contains("overlay") || q.contains("挂载") || q.contains("mount")
                || q.contains("hosts")) return OVERLAY;
        if (q.contains("属性") || q.contains("resetprop") || q.contains("prop")
                || q.contains("ro.")) return PROP;
        if (q.contains("反检测") || q.contains("anti") || q.contains("自检")
                || q.contains("隐藏")) return ANTI;
        if (q.contains("selinux") || q.contains("sepolicy") || q.contains("策略")) return SELINUX;
        if (q.contains("实验") || q.contains("极客") || q.contains("experiment")
                || q.contains("实验性")) return MASTER;
        return null;
    }

    static String routeTitle(boolean en, String route) {
        if (MASTER.equals(route)) return en ? "Experimental master switch" : "实验性能力（极客模式）总闸";
        if (OVERLAY.equals(route)) return en ? "Session mounts / OverlayFS" : "会话挂载 / OverlayFS";
        if (PROP.equals(route)) return en ? "ro.* property spoof" : "ro.* 属性伪装";
        if (SELINUX.equals(route)) return en ? "SELinux micro-policy (check only)" : "SELinux 策略微调（仅检查）";
        if (ANTI.equals(route)) return en ? "Anti-detection self-test" : "反检测自检（本地）";
        return "";
    }

    static String title(boolean en, String id) {
        return routeTitle(en, id);
    }

    static String scope(Context c, String id, boolean en) {
        if (OVERLAY.equals(id)) {
            return en ? "Separate root helper's private mount namespace; allowlisted /system/etc/hosts, /system/etc, /vendor/etc only; other apps and this app's process cannot see it."
                    : "独立 root helper 的私有 mount namespace；仅白名单 /system/etc/hosts、/system/etc、/vendor/etc；其他应用和本应用进程不可见。";
        }
        if (PROP.equals(id)) {
            return en ? "Session memory only, allowlisted ro.* via resetprop -n; persist.* / -p forbidden; no disk persistence."
                    : "仅本会话内存，白名单 ro.* 经 resetprop -n；禁止 persist.* / -p；不落盘、不持久化。";
        }
        if (SELINUX.equals(id)) {
            return en ? "Local syntax check only (ksud sepolicy check). Global SELinux policy is never patched/applied."
                    : "仅本地语法检查（ksud sepolicy check）；不修改、不 apply 全局 SELinux 策略。";
        }
        if (ANTI.equals(id)) {
            return en ? "Local exposure check plus optional hide inside the helper's private mount namespace and temporary memory properties."
                    : "本地暴露面检查；可选在 helper 私有 mount namespace 内白化 su/data 并临时改内存属性。";
        }
        return "";
    }

    static String preconditions(Context c, String id, boolean en) {
        if (OVERLAY.equals(id)) {
            return en ? "Root, OverlayFS, unshare/nsenter, busybox, exact device profile."
                    : "需要 Root、OverlayFS、unshare/nsenter、busybox，且匹配精确设备 profile。";
        }
        if (PROP.equals(id)) {
            return en ? "Root, resetprop, SELinux Enforcing, exact device profile."
                    : "需要 Root、resetprop、SELinux Enforcing，且匹配精确设备 profile。";
        }
        if (SELINUX.equals(id)) {
            return en ? "Root and ksud sepolicy check; no policy apply."
                    : "需要 Root 与 ksud sepolicy check；不执行 apply。";
        }
        if (ANTI.equals(id)) {
            return en ? "Root, OverlayFS, unshare/nsenter, busybox, resetprop, exact device profile."
                    : "需要 Root、OverlayFS、unshare/nsenter、busybox、resetprop，且匹配精确设备 profile。";
        }
        return "";
    }

    static String safety(Context c, String id, boolean en) {
        if (SELINUX.equals(id)) {
            return en ? "Check only · no snapshot/rollback needed, and no global policy change."
                    : "只读检查；无系统写入，无需快照/回滚；不全局改 SELinux。";
        }
        return en ? "Snapshot old values/targets before write, read back and verify, auto-rollback on failure; disable/exit/timeout restores. No cold-boot persistence."
                : "写入前保存旧值/挂载快照，写后回读校验，失败自动回滚；停用/退出/超时恢复。不承诺冷启动持久化。";
    }

    static String action(Context c, String id, boolean en) {
        if (OVERLAY.equals(id)) {
            return en ? "Bind allowlisted hosts override in the private namespace (snapshot before apply)."
                    : "在私有 namespace 内 bind 白名单 hosts 覆盖（启用前快照）。";
        }
        if (PROP.equals(id)) {
            return en ? "Apply allowlisted ro.* presets in memory only, then read back."
                    : "仅内存应用白名单 ro.* 预设并回读校验。";
        }
        if (SELINUX.equals(id)) {
            return en ? "Mark for local check only; optional syntax check does not touch policy."
                    : "仅标记为本地检查；可选语法检查不改策略。";
        }
        if (ANTI.equals(id)) {
            return en ? "Record before/after local scores; optional real hide in helper namespace + temporary props."
                    : "记录本地自检前后对比；可选真实隐藏在 helper 私有 namespace 与临时属性内。";
        }
        return "";
    }

}
