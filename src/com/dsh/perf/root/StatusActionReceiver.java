package com.dsh.perf.root;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 状态通知/限时会话的动作入口：刷新快照 / 一键清理并退出 / 定时清理。只由本应用 PendingIntent 触发，
 * 接收器 exported=false；外部分配的 Intent 无法到达。
 */
public class StatusActionReceiver extends BroadcastReceiver {
    static final String ACTION_REFRESH = "com.dsh.perf.root.action.REFRESH_STATUS";
    static final String ACTION_CLEANUP = "com.dsh.perf.root.action.CLEANUP";

    @Override public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (!ACTION_REFRESH.equals(action) && !ACTION_CLEANUP.equals(action)
                && !SessionTimer.ACTION_AUTO_CLEANUP.equals(action)) return;
        if (!AppIntegrity.isOfficial(context)) return;
        final Context app = context.getApplicationContext() == null
                ? context : context.getApplicationContext();
        final String fa = action;
        final PendingResult pending = goAsync();
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    RootBridge.init(app);
                    ShizukuBridge.init(app);
                    if (ACTION_CLEANUP.equals(fa)) {
                        try {
                            Intent i = new Intent(app, DangerActionActivity.class)
                                    .putExtra(DangerActionActivity.EXTRA_ACTION,
                                            DangerActionActivity.ACTION_CLEANUP)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            app.startActivity(i);
                        } catch (Throwable ignored) {}
                    } else if (SessionTimer.ACTION_AUTO_CLEANUP.equals(fa)) {
                        RootQuickActions.cleanupAndExit(app, "scheduled session cleanup");
                    }
                    if (RootStatusNotifier.isEnabled(app)) {
                        RootStatusNotifier.refreshAsync(app, true);
                    }
                } catch (Throwable ignored) {
                } finally {
                    try { pending.finish(); } catch (Throwable ignored) {}
                }
            }
        }, "status-action");
        t.setDaemon(true);
        t.start();
    }
}
