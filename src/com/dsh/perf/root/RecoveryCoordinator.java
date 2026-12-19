package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 统一“恢复提权前状态”的本应用状态。只处理本应用自己记录/自己可控的项：
 * 限时会话、能力包属性、Tuner CPU/GPU 快照、SELinux 快照、本应用 Root 状态偏好，
 * 最后才停止本应用 rootd。不碰未知系统挂载、内核模块、其他应用数据，也不撤销
 * 外部管理器对本应用的授权。
 *
 * <p>失败不会被吞掉或说成成功：每项返回 ok/fail/skip，摘要按失败数明确写“未完成”。
 * 需要 root 的步骤只在当前确实能通过既有通道取得 uid 0 时执行；通道检查与执行都
 * 走现有 RootBridge，可能触发系统/管理器的正常授权提示，不绕过提示、不尝试提权
 * 漏洞、不虚构成功。</p>
 *
 * <p>本方法会做文件/进程/root 调用，必须在工作线程、由用户明确触发时调用。</p>
 */
final class RecoveryCoordinator {
    /** 本应用 Root 引擎状态账本键；只清状态，不清引擎地址/模型等用户设置。 */
    private static final String ROOT_PREFS = "rootkit";
    private static final String[] ROOT_STATE_KEYS = {
            "engine_state", "engine_boot", "engine_attempts",
            "engine_started", "engine_detail", "engine_finished"
    };

    private static final String ENGINE_GUARD_PREFS = "engine_guard";
    private static final String ENGINE_GUARD_ENFORCE = "enforce";

    private static final Object LOCK = new Object();

    static final class Result {
        final List<RecoveryPlan.Item> items;
        final String summary;
        final List<String> notOwned;

        Result(List<RecoveryPlan.Item> items, String summary, List<String> notOwned) {
            this.items = items == null ? Collections.<RecoveryPlan.Item>emptyList()
                    : Collections.unmodifiableList(new ArrayList<RecoveryPlan.Item>(items));
            this.summary = summary == null ? "" : summary;
            this.notOwned = notOwned == null ? Collections.<String>emptyList()
                    : Collections.unmodifiableList(new ArrayList<String>(notOwned));
        }

        int okCount() { return RecoveryPlan.count(items, RecoveryPlan.STATUS_OK); }
        int failCount() { return RecoveryPlan.count(items, RecoveryPlan.STATUS_FAIL); }
        int skipCount() { return RecoveryPlan.count(items, RecoveryPlan.STATUS_SKIP); }

        /** 是否没有任何失败（有跳过项时也不能当作全部恢复；以 summary 为准）。 */
        boolean allSucceeded() {
            return failCount() == 0 && skipCount() == 0 && okCount() > 0;
        }

        /** 包含逐项结果、摘要和“无法负责项”的可读文本。 */
        String text() {
            StringBuilder b = new StringBuilder();
            b.append("本应用可恢复项：\n");
            for (RecoveryPlan.Item i : items) {
                b.append("· [").append(RecoveryPlan.label(i.status)).append("] ")
                        .append(i.label).append("：").append(i.detail).append('\n');
            }
            b.append("摘要：").append(summary).append('\n');
            b.append("无法负责项（本次不会触碰）：\n");
            if (notOwned.isEmpty()) {
                b.append("· （无）\n");
            } else {
                for (String s : notOwned) b.append("· ").append(s).append('\n');
            }
            return b.toString().trim();
        }
    }

    private RecoveryCoordinator() {}

    /**
     * 执行恢复。顺序固定为 RecoveryPlan.STEPS：先取消会话，再在保留 root 通道的情况下
     * 回滚能力包/调频/SELinux，然后清 Root 状态偏好，最后停 rootd。
     *
     * @return 逐项结果；调用方必须读取 fail/skip，不要把有失败项的 result 当作成功。
     */
    static Result recover(Context context) {
        if (context == null) {
            RecoveryPlan.Item missing = new RecoveryPlan.Item(
                    "context", "恢复入口", RecoveryPlan.STATUS_FAIL, "缺少 Context");
            List<RecoveryPlan.Item> one = new ArrayList<RecoveryPlan.Item>();
            one.add(missing);
            return new Result(one, RecoveryPlan.summary(one),
                    Arrays.asList(RecoveryPlan.NOT_OWNED));
        }
        Context app;
        try {
            Context c = context.getApplicationContext();
            app = c == null ? context : c;
        } catch (Throwable e) {
            app = context;
        }
        synchronized (LOCK) {
            List<RecoveryPlan.Item> items = new ArrayList<RecoveryPlan.Item>();
            try {
                RootBridge.init(app);
                ShizukuBridge.init(app);
            } catch (Throwable ignored) {}

            // 1) 取消限时会话：不需要 root，先做。
            long deadline = 0L;
            try { deadline = SessionTimer.deadline(app); } catch (Throwable ignored) {}
            try { SessionTimer.cancel(app); } catch (Throwable ignored) {}
            if (deadline > 0L) {
                String when = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                        .format(new Date(deadline));
                items.add(item(RecoveryPlan.CANCEL_SESSION, RecoveryPlan.STATUS_OK,
                        "已取消限时会话（原定 " + when + "）；其 alarm 不再触发"));
            } else {
                items.add(item(RecoveryPlan.CANCEL_SESSION, RecoveryPlan.STATUS_SKIP,
                        "没有尚未到期的限时会话"));
            }

            // 先读清快照存在性，只有确实有 root 项要做时才探测 root 通道。
            AppliedPack applied = null;
            try { applied = CapabilityStore.load(app); } catch (Throwable ignored) {}
            boolean appliedHasChanges = applied != null && !applied.changes.isEmpty();
            boolean bootUnchanged = appliedHasChanges && appliedBootUnchanged(applied);
            boolean tunerSnapshot = false;
            try { tunerSnapshot = Tuner.hasBackup(app); } catch (Throwable ignored) {}
            int enforceSnapshot = readSelinuxSnapshot(app);
            boolean selinuxSnapshot = enforceSnapshot == 0 || enforceSnapshot == 1;
            boolean rootWork = (appliedHasChanges && bootUnchanged)
                    || tunerSnapshot || selinuxSnapshot;
            boolean rootReady = rootWork && rootAvailable(app);

            // 2) 回滚能力包属性（AppliedPack + CapabilityExecutor）。
            if (applied == null) {
                items.add(item(RecoveryPlan.ROLLBACK_CAPABILITY, RecoveryPlan.STATUS_SKIP,
                        "没有已启用的能力包记录"));
            } else if (!appliedHasChanges) {
                items.add(item(RecoveryPlan.ROLLBACK_CAPABILITY, RecoveryPlan.STATUS_SKIP,
                        "能力包记录没有可回滚的变更"));
            } else if (RecoveryPlan.DECISION_SKIP.equals(
                    RecoveryPlan.decide(true, bootUnchanged, rootReady))) {
                items.add(item(RecoveryPlan.ROLLBACK_CAPABILITY, RecoveryPlan.STATUS_SKIP,
                        "没有可用的 Root 通道，未执行回滚；能力包记录保留"));
            } else {
                try {
                    CapabilityExecutor.Outcome o = CapabilityExecutor.rollback(app, applied);
                    if (o != null && o.ok) CapabilityStore.clear(app);
                    String detail = o == null ? "回滚没有返回结果" : o.message;
                    if (o != null && o.ok) {
                        detail = detail + (o.bootChanged
                                ? "；已清除能力包记录"
                                : "；本应用能力包记录已清除");
                    } else {
                        detail = detail + "；能力包记录保留，可稍后重试";
                    }
                    items.add(item(RecoveryPlan.ROLLBACK_CAPABILITY,
                            o != null && o.ok ? RecoveryPlan.STATUS_OK : RecoveryPlan.STATUS_FAIL,
                            detail));
                } catch (Throwable e) {
                    items.add(item(RecoveryPlan.ROLLBACK_CAPABILITY, RecoveryPlan.STATUS_FAIL,
                            "回滚异常：" + e.getClass().getSimpleName() + "；记录保留"));
                }
            }

            // 3) 恢复 Tuner 的 CPU/GPU 快照。
            if (RecoveryPlan.DECISION_SKIP.equals(
                    RecoveryPlan.decide(tunerSnapshot, true, rootReady))) {
                items.add(item(RecoveryPlan.RESTORE_TUNER, RecoveryPlan.STATUS_SKIP,
                        tunerSnapshot
                                ? "没有可用的 Root 通道，未执行调频恢复；备份保留"
                                : "没有 CPU/GPU 调频备份"));
            } else {
                try {
                    Tuner.Result r = Tuner.restore(app);
                    boolean ok = r != null && r.ok;
                    String detail = r == null ? "调频恢复没有返回结果" : r.message;
                    if (!ok) detail = detail + "；备份保留，可稍后重试";
                    items.add(item(RecoveryPlan.RESTORE_TUNER,
                            ok ? RecoveryPlan.STATUS_OK : RecoveryPlan.STATUS_FAIL, detail));
                } catch (Throwable e) {
                    items.add(item(RecoveryPlan.RESTORE_TUNER, RecoveryPlan.STATUS_FAIL,
                            "调频恢复异常：" + e.getClass().getSimpleName() + "；备份保留"));
                }
            }

            // 4) 按 EngineGuard 快照恢复 SELinux，并回读确认。
            if (RecoveryPlan.DECISION_SKIP.equals(
                    RecoveryPlan.decide(selinuxSnapshot, true, rootReady))) {
                items.add(item(RecoveryPlan.RESTORE_SELINUX, RecoveryPlan.STATUS_SKIP,
                        selinuxSnapshot
                                ? "没有可用的 Root 通道，未执行 SELinux 恢复"
                                : "没有 SELinux 快照；不主动放宽或收紧 SELinux"));
            } else {
                try {
                    EngineGuard.restore(app, true);
                    int actual = readSelinux(app);
                    if (actual == enforceSnapshot) {
                        items.add(item(RecoveryPlan.RESTORE_SELINUX, RecoveryPlan.STATUS_OK,
                                "已调用 EngineGuard.restore，回读 SELinux="
                                        + selinuxLabel(actual) + "，与快照一致"));
                    } else {
                        items.add(item(RecoveryPlan.RESTORE_SELINUX, RecoveryPlan.STATUS_FAIL,
                                "已调用 EngineGuard.restore，但回读 SELinux="
                                        + selinuxLabel(actual) + "，与快照 "
                                        + selinuxLabel(enforceSnapshot) + " 不一致，无法确认成功"));
                    }
                } catch (Throwable e) {
                    items.add(item(RecoveryPlan.RESTORE_SELINUX, RecoveryPlan.STATUS_FAIL,
                            "SELinux 恢复异常：" + e.getClass().getSimpleName()));
                }
            }

            // 5) 清理本应用 Root 引擎状态/心跳偏好（不删用户设置）。
            items.add(clearRootPrefs(app));

            // 6) 最后才停止本应用 rootd；此时前面的 root 恢复已经做完。
            items.add(stopOwnRootDaemon(app));

            String summary = RecoveryPlan.summary(items);
            try { SecurityLog.add(app, "recovery", summary); } catch (Throwable ignored) {}
            return new Result(items, summary, Arrays.asList(RecoveryPlan.NOT_OWNED));
        }
    }

    /** 固定计划文本，供 UI 在执行前展示。 */
    static String describePlan() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < RecoveryPlan.STEPS.size(); i++) {
            RecoveryPlan.Step s = RecoveryPlan.STEPS.get(i);
            b.append(i + 1).append(". ").append(s.label)
                    .append(s.needsRoot ? "（需要 Root）" : "").append('\n');
        }
        b.append("不负责：");
        for (int i = 0; i < RecoveryPlan.NOT_OWNED.length; i++) {
            if (i > 0) b.append("；");
            b.append(RecoveryPlan.NOT_OWNED[i]);
        }
        return b.toString();
    }

    private static RecoveryPlan.Item item(String id, String status, String detail) {
        RecoveryPlan.Step s = RecoveryPlan.step(id);
        String label = s == null ? id : s.label;
        return new RecoveryPlan.Item(id, label, status, detail);
    }

    private static boolean appliedBootUnchanged(AppliedPack applied) {
        if (applied == null) return true;
        if (applied.bootId.length() == 0) return true;
        String current = BootHistory.currentBootId();
        return current.length() > 0 && applied.bootId.equals(current);
    }

    /**
     * 当前是否可用 uid 0：与 CapabilityExecutor 相同的既有通道检查（RootBridge.runRoot）。
     * 会走正常授权流程，可能触发 su/管理器提示；失败/超时按不可用处理，不重试其它提权方式。
     */
    private static boolean rootAvailable(Context app) {
        try {
            RootBridge.CmdResult r = RootBridge.runRoot("id", 12000);
            return r != null && !r.timedOut && r.code == 0
                    && r.out != null && r.out.contains("uid=0");
        } catch (Throwable e) {
            return false;
        }
    }

    private static int readSelinuxSnapshot(Context app) {
        try {
            SharedPreferences sp = app.getSharedPreferences(ENGINE_GUARD_PREFS, Context.MODE_PRIVATE);
            return sp.getInt(ENGINE_GUARD_ENFORCE, -1);
        } catch (Throwable e) {
            return -1;
        }
    }

    private static int readSelinux(Context app) {
        try {
            RootBridge.CmdResult r = RootBridge.runRoot(
                    "getenforce 2>/dev/null || cat /sys/fs/selinux/enforce 2>/dev/null", 8000);
            if (r == null || r.timedOut || r.out == null) return -1;
            String v = r.out.trim().toLowerCase(Locale.ROOT);
            if ("1".equals(v)) return 1;
            if ("0".equals(v)) return 0;
            if (v.indexOf("enforc") >= 0) return 1;
            if (v.indexOf("permiss") >= 0) return 0;
            return -1;
        } catch (Throwable e) {
            return -1;
        }
    }

    private static String selinuxLabel(int v) {
        if (v == 1) return "强制 (Enforcing)";
        if (v == 0) return "宽容 (Permissive)";
        return "未知";
    }

    private static RecoveryPlan.Item clearRootPrefs(Context app) {
        try {
            SharedPreferences sp = app.getSharedPreferences(ROOT_PREFS, Context.MODE_PRIVATE);
            List<String> present = new ArrayList<String>();
            for (String k : ROOT_STATE_KEYS) if (sp.contains(k)) present.add(k);
            if (present.isEmpty()) {
                return item(RecoveryPlan.CLEAR_ROOT_PREFS, RecoveryPlan.STATUS_SKIP,
                        "未发现本应用 Root 引擎状态/心跳偏好（无需清理）");
            }
            SharedPreferences.Editor e = sp.edit();
            for (String k : present) e.remove(k);
            boolean committed = e.commit();
            if (committed) {
                return item(RecoveryPlan.CLEAR_ROOT_PREFS, RecoveryPlan.STATUS_OK,
                        "已清理 Root 引擎状态键（" + join(present)
                                + "）；未发现独立心跳偏好键，用户设置保持不变");
            }
            return item(RecoveryPlan.CLEAR_ROOT_PREFS, RecoveryPlan.STATUS_FAIL,
                    "清理 Root 状态偏好的提交失败；键仍保留");
        } catch (Throwable e) {
            return item(RecoveryPlan.CLEAR_ROOT_PREFS, RecoveryPlan.STATUS_FAIL,
                    "清理 Root 状态偏好异常：" + e.getClass().getSimpleName());
        }
    }

    private static String join(List<String> values) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) b.append("/");
            b.append(values.get(i));
        }
        return b.toString();
    }

    private static RecoveryPlan.Item stopOwnRootDaemon(Context app) {
        try {
            if (!RootBootstrap.configFile(app).isFile()) {
                return item(RecoveryPlan.STOP_ROOTD, RecoveryPlan.STATUS_SKIP,
                        "没有本应用 rootd 配置，未运行");
            }
            if (!ownDaemonAlive(app)) {
                return item(RecoveryPlan.STOP_ROOTD, RecoveryPlan.STATUS_SKIP,
                        "本应用 rootd 未运行或当前不可连接");
            }
            RootQuickActions.stopOwnRootDaemon(app);
            if (!ownDaemonAlive(app)) {
                return item(RecoveryPlan.STOP_ROOTD, RecoveryPlan.STATUS_OK,
                        "已请求停止本应用 rootd，并回读确认不再响应");
            }
            return item(RecoveryPlan.STOP_ROOTD, RecoveryPlan.STATUS_FAIL,
                    "已请求停止本应用 rootd，但回读仍可连接；请稍后重试或重启设备");
        } catch (Throwable e) {
            return item(RecoveryPlan.STOP_ROOTD, RecoveryPlan.STATUS_FAIL,
                    "停止 rootd 异常：" + e.getClass().getSimpleName());
        }
    }

    private static boolean ownDaemonAlive(Context app) {
        RootDaemonClient client = null;
        try {
            if (!RootBootstrap.configFile(app).isFile()) return false;
            client = RootDaemonClient.open(app);
            return client != null && client.isAlive();
        } catch (Throwable e) {
            return false;
        } finally {
            if (client != null) try { client.close(); } catch (Throwable ignored) {}
        }
    }
}
