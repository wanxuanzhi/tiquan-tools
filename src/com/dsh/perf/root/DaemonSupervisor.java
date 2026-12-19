package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * rootd 健康观察与有限自恢复。
 *
 * <p>只在备用 Root 通道（Shizuku shell su / 直接 su）已被探测为可用时，才通过
 * {@link RootBootstrap#daemonOnlyCommand} 复用现有 wrapper 启动 rootd；不会再次调用
 * GhostLock/漏洞链。失败按 {@link RecoveryPolicy} 指数退避，最多 3 次。所有 Root
 * 通道都不可用时只复位临时 Root 偏好、记录并尽力按快照恢复 SELinux，不杀进程、
 * 不卸载模块、不碰分区。</p>
 */
final class DaemonSupervisor {
    private static final String PREFS = "daemon_supervisor";
    private static final String KEY_ATTEMPTS = "recovery_attempts";
    private static final String KEY_NEXT_AT = "recovery_next_at";
    private static final String KEY_LAST_CAUSE = "last_cause";
    private static final String KEY_LAST_HEALTH = "last_health";
    private static final String KEY_LAST_EVIDENCE = "last_evidence";
    private static final String KEY_LAST_EVIDENCE_AT = "last_evidence_at";
    private static final String KEY_ALL_LOST = "all_root_lost";
    private static final String KEY_LAST_RESTORE_AT = "last_restore_at";

    private static final int MAX_ATTEMPTS = 3;
    private static final long BASE_BACKOFF_MS = 15000L;
    private static final long MAX_BACKOFF_MS = 120000L;
    private static final long RESTORE_RETRY_MS = 300000L;
    private static final long RESTART_WAIT_MS = 6000L;
    private static final long EVIDENCE_MIN_INTERVAL_MS = 60000L;

    /** 只读日志片段；结果只作为证据保存，分类不因它变成“已确认 OOM”。 */
    private static final String EVIDENCE_SCRIPT =
            "logcat -d -t 400 -v brief 2>/dev/null | grep -Ei "
                    + "'dshrootd|RootDaemon|lowmemorykiller|lmkd|Out of memory|Killed process|SIGKILL' "
                    + "| tail -n 12; echo '---dmesg---'; dmesg 2>/dev/null | grep -Ei "
                    + "'dshrootd|RootDaemon|lowmemorykiller|lmkd|Out of memory|Killed process' "
                    + "| tail -n 12";

    private DaemonSupervisor() {}

    static final class Outcome {
        final DaemonHealth.Snapshot health;
        final String action;
        final boolean restarted;
        final ChannelSupervisor.Channel backupChannel;
        final boolean allRootLost;
        final long nextAttemptAt;

        Outcome(DaemonHealth.Snapshot health, String action, boolean restarted,
                ChannelSupervisor.Channel backupChannel, boolean allRootLost,
                long nextAttemptAt) {
            this.health = health;
            this.action = action == null ? "" : action;
            this.restarted = restarted;
            this.backupChannel = backupChannel == null
                    ? ChannelSupervisor.Channel.NONE : backupChannel;
            this.allRootLost = allRootLost;
            this.nextAttemptAt = nextAttemptAt;
        }
    }

    /** 供 PhoenixService 每个 tick 调用；只读/有限动作，不执行漏洞链。 */
    static synchronized Outcome reconcile(Context context, ChannelSupervisor.Plan plan) {
        if (context == null || plan == null) return null;
        Context app = app(context);
        long now = System.currentTimeMillis();
        SharedPreferences sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        RecoveryPolicy policy = loadPolicy(sp);
        DaemonHealth.Snapshot health = DaemonHealth.inspect(
                RootBootstrap.selfRootDir(app), DaemonHealth.PROC_CHECKER, now);

        ChannelSupervisor.ProbeStatus rootd = plan.status(ChannelSupervisor.Channel.ROOTD);
        if (rootd == ChannelSupervisor.ProbeStatus.AVAILABLE) {
            policy.recordSuccess();
            persistPolicy(sp, policy);
            sp.edit().putBoolean(KEY_ALL_LOST, false)
                    .putString(KEY_LAST_HEALTH, health.summary()).apply();
            return new Outcome(health, "rootd available", false,
                    ChannelSupervisor.Channel.NONE, false, 0L);
        }
        if (rootd == ChannelSupervisor.ProbeStatus.COMMAND_FAILED) {
            sp.edit().putString(KEY_LAST_HEALTH, health.summary())
                    .putString(KEY_LAST_CAUSE, health.cause.tag()).apply();
            return new Outcome(health,
                    "rootd reachable but probe command failed; no restart", false,
                    ChannelSupervisor.Channel.NONE, false, policy.nextAttemptAt());
        }
        if (rootd != ChannelSupervisor.ProbeStatus.UNAVAILABLE) {
            sp.edit().putString(KEY_LAST_HEALTH, health.summary()).apply();
            return new Outcome(health, "rootd availability unknown; no action", false,
                    ChannelSupervisor.Channel.NONE, false, policy.nextAttemptAt());
        }

        if (!plan.anyRootUsable) {
            return handleAllRootLost(app, plan, sp, health, now);
        }

        ChannelSupervisor.Channel backup =
                plan.status(ChannelSupervisor.Channel.SHIZUKU_SU)
                        == ChannelSupervisor.ProbeStatus.AVAILABLE
                        ? ChannelSupervisor.Channel.SHIZUKU_SU
                        : (plan.status(ChannelSupervisor.Channel.DIRECT_SU)
                        == ChannelSupervisor.ProbeStatus.AVAILABLE
                        ? ChannelSupervisor.Channel.DIRECT_SU
                        : ChannelSupervisor.Channel.NONE);
        rememberHealth(sp, health);
        if (backup == ChannelSupervisor.Channel.NONE) {
            return new Outcome(health,
                    "rootd lost; no confirmed backup root channel; no restart", false,
                    ChannelSupervisor.Channel.NONE, false, policy.nextAttemptAt());
        }

        if (health.cause == DaemonHealth.Cause.KILLED_OR_OOM) {
            maybeCollectEvidence(app, plan, backup, sp, now);
        }
        if (!policy.canAttempt(now)) {
            return new Outcome(health,
                    "rootd recovery limited (attempts=" + policy.attempts()
                            + ", next=" + policy.nextAttemptAt() + ")", false,
                    backup, false, policy.nextAttemptAt());
        }

        boolean restarted = tryDaemonOnlyRestart(app, backup);
        if (restarted) {
            policy.recordSuccess();
            persistPolicy(sp, policy);
            sp.edit().putBoolean(KEY_ALL_LOST, false)
                    .putString(KEY_LAST_HEALTH, health.summary()).apply();
            SecurityLog.add(app, "daemon-recovery",
                    "rootd restarted via " + backup.name() + " (daemon-only)");
            return new Outcome(health, "rootd restarted via " + backup.name()
                    + " (daemon-only)", true, backup, false, 0L);
        }

        long delay = policy.recordFailure(now);
        persistPolicy(sp, policy);
        SecurityLog.add(app, "daemon-recovery",
                "rootd restart failed via " + backup.name() + "; backoffMs=" + delay
                        + " attempts=" + policy.attempts());
        return new Outcome(health, "rootd restart failed; backoffMs=" + delay,
                false, backup, false, policy.nextAttemptAt());
    }

    private static Outcome handleAllRootLost(Context app, ChannelSupervisor.Plan plan,
                                             SharedPreferences sp,
                                             DaemonHealth.Snapshot health, long now) {
        // 所有 Root 通道都失效：复位偏好，尽力按快照恢复 SELinux；不做更激进的清理。
        RootBridge.setTempRootPreferred(false);
        RootBridge.clearPreferredRootChannel();
        boolean wasAllLost = sp.getBoolean(KEY_ALL_LOST, false);
        long lastRestore = sp.getLong(KEY_LAST_RESTORE_AT, 0L);
        boolean shouldRestore = !wasAllLost || now - lastRestore >= RESTORE_RETRY_MS;
        if (shouldRestore) {
            if (!wasAllLost) {
                SecurityLog.add(app, "root-channel",
                        "all root channels unavailable; cause=" + health.cause.tag()
                                + " " + health.summary());
                maybeCollectEvidence(app, plan, ChannelSupervisor.Channel.NONE, sp, now);
            } else {
                SecurityLog.add(app, "root-channel",
                        "all root channels still unavailable; retrying SELinux snapshot restore");
            }
            try {
                EngineGuard.restore(app, true);
            } catch (Throwable ignored) {
            }
            sp.edit().putLong(KEY_LAST_RESTORE_AT, now).apply();
        }
        sp.edit().putBoolean(KEY_ALL_LOST, true).apply();
        rememberHealth(sp, health);
        return new Outcome(health,
                shouldRestore
                        ? "all root channels lost; temp preference reset and SELinux snapshot restore attempted"
                        : "all root channels lost; SELinux restore throttled",
                false, ChannelSupervisor.Channel.NONE, true, 0L);
    }

    private static boolean tryDaemonOnlyRestart(Context app,
                                                ChannelSupervisor.Channel backup) {
        try {
            // 复用现有 token/config/wrapper；不下载 ksud，不触发 GhostLock。
            RootBootstrap.prepare(app, null);
        } catch (Throwable e) {
            SecurityLog.add(app, "daemon-recovery",
                    "prepare failed: " + e.getClass().getSimpleName());
            return false;
        }
        String command = RootBootstrap.daemonOnlyCommand(app);
        if (command.length() == 0) return false;

        RootBridge.CmdResult result;
        try {
            if (backup == ChannelSupervisor.Channel.SHIZUKU_SU) {
                result = ShizukuBridge.runRootScriptResult(command, 15000);
            } else if (backup == ChannelSupervisor.Channel.DIRECT_SU) {
                result = RootBridge.runRootDirect(command, 15000);
            } else {
                return false;
            }
        } catch (Throwable e) {
            return false;
        }
        if (result == null) return false;

        long deadline = System.currentTimeMillis() + RESTART_WAIT_MS;
        while (true) {
            ChannelSupervisor.ProbeResult probe =
                    ChannelRuntime.probeChannel(app, ChannelSupervisor.Channel.ROOTD);
            if (probe != null && probe.status == ChannelSupervisor.ProbeStatus.AVAILABLE) {
                return true;
            }
            if (System.currentTimeMillis() >= deadline) break;
            try {
                Thread.sleep(250L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return false;
    }

    private static void maybeCollectEvidence(Context app, ChannelSupervisor.Plan plan,
                                             ChannelSupervisor.Channel backup,
                                             SharedPreferences sp, long now) {
        long last = sp.getLong(KEY_LAST_EVIDENCE_AT, 0L);
        if (last > 0L && now - last < EVIDENCE_MIN_INTERVAL_MS) return;
        String evidence = collectEvidence(app, plan, backup);
        sp.edit().putLong(KEY_LAST_EVIDENCE_AT, now).apply();
        if (evidence.length() == 0) {
            SecurityLog.add(app, "daemon-evidence",
                    "none (logcat/dmesg unavailable or no matching lines)");
            return;
        }
        sp.edit().putString(KEY_LAST_EVIDENCE, evidence).apply();
        SecurityLog.add(app, "daemon-evidence", evidence);
    }

    private static String collectEvidence(Context app, ChannelSupervisor.Plan plan,
                                          ChannelSupervisor.Channel backup) {
        RootBridge.CmdResult r = null;
        try {
            if (backup == ChannelSupervisor.Channel.SHIZUKU_SU) {
                r = ShizukuBridge.runRootScriptResult(EVIDENCE_SCRIPT, 7000);
            } else if (backup == ChannelSupervisor.Channel.DIRECT_SU) {
                r = RootBridge.runRootDirect(EVIDENCE_SCRIPT, 7000);
            } else if (plan.status(ChannelSupervisor.Channel.SHIZUKU_SHELL)
                    == ChannelSupervisor.ProbeStatus.AVAILABLE) {
                // 降级通道也只在用户已授权的 Shizuku shell 内取只读日志。
                r = ShizukuBridge.runShellScriptResult(EVIDENCE_SCRIPT, 7000);
            }
        } catch (Throwable ignored) {
            return "";
        }
        if (r == null || r.out == null) return "";
        String out = r.out.trim();
        if (out.length() == 0) return "";
        if (out.length() > 1500) out = out.substring(0, 1500) + "...";
        return "（原始日志片段，不构成 OOM 结论）\n" + out;
    }

    private static void rememberHealth(SharedPreferences sp, DaemonHealth.Snapshot health) {
        sp.edit().putString(KEY_LAST_HEALTH, health.summary())
                .putString(KEY_LAST_CAUSE, health.cause.tag()).apply();
    }

    private static RecoveryPolicy loadPolicy(SharedPreferences sp) {
        RecoveryPolicy p = new RecoveryPolicy(MAX_ATTEMPTS, BASE_BACKOFF_MS, MAX_BACKOFF_MS);
        p.restore(sp.getInt(KEY_ATTEMPTS, 0), sp.getLong(KEY_NEXT_AT, 0L));
        return p;
    }

    private static void persistPolicy(SharedPreferences sp, RecoveryPolicy p) {
        sp.edit().putInt(KEY_ATTEMPTS, p.attempts())
                .putLong(KEY_NEXT_AT, p.nextAttemptAt()).apply();
    }

    static String lastCause(Context context) {
        if (context == null) return "";
        try {
            return app(context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_LAST_CAUSE, "");
        } catch (Throwable ignored) {
            return "";
        }
    }

    static String lastEvidence(Context context) {
        if (context == null) return "";
        try {
            return app(context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_LAST_EVIDENCE, "");
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static Context app(Context context) {
        Context c = context.getApplicationContext();
        return c == null ? context : c;
    }
}
