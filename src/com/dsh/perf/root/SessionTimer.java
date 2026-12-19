package com.dsh.perf.root;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

/**
 * 本应用自己的“限时会话”清理：到点后只停自建 Root 守护并按快照恢复 SELinux。
 * 不使用精确闹钟权限；系统省电可能延迟。不会撤销外部管理器对其他 App 的授权。
 */
final class SessionTimer {
    static final String ACTION_AUTO_CLEANUP = "com.dsh.perf.root.action.AUTO_CLEANUP";
    private static final String PREFS = "session_timer";
    private static final String K_DEADLINE = "deadline";
    private static final String K_BOOT = "boot_id";
    private static final int REQUEST = 310;

    private SessionTimer() {}

    static boolean schedule(Context context, int minutes) {
        if (context == null) return false;
        final Context app = context.getApplicationContext() == null
                ? context : context.getApplicationContext();
        int m = SessionWindow.clampMinutes(minutes);
        long deadline = SessionWindow.deadline(System.currentTimeMillis(), m);
        AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return false;
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, deadline, pending(app));
        } catch (Throwable e) {
            return false;
        }
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong(K_DEADLINE, deadline)
                .putString(K_BOOT, BootHistory.currentBootId())
                .apply();
        return true;
    }

    static void cancel(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext() == null ? context : context.getApplicationContext();
        try {
            AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(pending(app));
        } catch (Throwable ignored) {}
        try {
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .remove(K_DEADLINE).remove(K_BOOT).apply();
        } catch (Throwable ignored) {}
    }

    /** 读取截止时间；重启后旧 alarm 已失效时自动清理记录并返回 0。 */
    static long deadline(Context context) {
        if (context == null) return 0L;
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            long deadline = sp.getLong(K_DEADLINE, 0L);
            if (deadline <= 0L) return 0L;
            String boot = sp.getString(K_BOOT, "");
            String current = BootHistory.currentBootId();
            if (boot.length() > 0 && current.length() > 0 && !boot.equals(current)) {
                cancel(context);
                return 0L;
            }
            return deadline;
        } catch (Throwable e) {
            return 0L;
        }
    }

    static boolean isActive(Context context) {
        return SessionWindow.active(deadline(context), System.currentTimeMillis());
    }

    private static PendingIntent pending(Context context) {
        Intent i = new Intent(context, StatusActionReceiver.class).setAction(ACTION_AUTO_CLEANUP);
        return PendingIntent.getBroadcast(context, REQUEST, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
