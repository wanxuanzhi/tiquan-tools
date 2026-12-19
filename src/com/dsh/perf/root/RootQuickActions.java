package com.dsh.perf.root;

import android.content.Context;

/**
 * 通知快捷动作共用的有限清理：只停止本应用自建守护、按快照恢复 SELinux。
 * 不清模块、不卸载应用、不改系统分区，也不尝试撤销已加载的内核模块（需重启）。
 */
final class RootQuickActions {
    private RootQuickActions() {}

    static void stopOwnRootDaemon(Context context) {
        RootDaemonClient client = null;
        try {
            if (RootBootstrap.configFile(context).isFile()) {
                client = RootDaemonClient.open(context);
                if (client != null && client.isAlive()) client.shutdownDaemon();
            }
        } catch (Throwable ignored) {
        } finally {
            if (client != null) try { client.close(); } catch (Throwable ignored) {}
        }
    }

    /** 用户从通知、状态面板或首页明确触发；不自动执行。 */
    static void cleanupAndExit(Context context) {
        if (context == null) return;
        cleanupAndExit(context, "notification quick cleanup and exit");
    }

    /** 同一清理逻辑；detail 只写入脱敏安全日志，用于区分通知/悬浮球/定时触发。 */
    static void cleanupAndExit(Context context, String detail) {
        if (context == null) return;
        SecurityLog.add(context, "cleanup", detail);
        SessionTimer.cancel(context);
        stopOwnRootDaemon(context);
        EngineGuard.restore(context, true);
    }
}
