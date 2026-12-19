package com.dsh.perf.root;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;

import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 可选的常驻状态通知：显示 Root/引擎/SELinux/内存，并提供刷新与一键清理动作。
 * 通知在应用可见、用户点刷新或清理后更新；不启动前台服务，进程被系统停止后不会自动刷新。
 */
final class RootStatusNotifier {
    static final String CHANNEL_ID = "root_status";
    private static final String PREFS = "status_notifier";
    private static final String KEY_ENABLED = "enabled";
    private static final int NOTIF_ID = 101;
    private static final int REQ_OPEN = 1010;
    private static final int REQ_REFRESH = 1011;
    private static final int REQ_CLEANUP = 1012;
    private static final long MIN_REFRESH_MS = 20000L;
    private static final Object LOCK = new Object();
    private static boolean refreshing = false;
    private static long lastRefreshAt = 0L;
    private static boolean lastPostWasBlocked = false;

    private RootStatusNotifier() {}

    static boolean isEnabled(Context context) {
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            return sp.getBoolean(KEY_ENABLED, false);
        } catch (Throwable e) {
            return false;
        }
    }

    /** 开关打开且系统允许通知，才算真正开启。 */
    static boolean isActuallyEnabled(Context context) {
        return isEnabled(context) && notificationsAllowed(context);
    }

    /** 权限被系统重置/收回时，关掉残留开关，避免按钮显示“已开启”但没有通知。 */
    static void reconcileBlocked(Context context) {
        try {
            if (isEnabled(context) && !notificationsAllowed(context)) {
                setEnabled(context, false);
            }
        } catch (Throwable ignored) {}
    }

    static void setEnabled(Context context, boolean enabled) {
        if (context == null) return;
        Context app = app(context);
        try {
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_ENABLED, enabled).apply();
        } catch (Throwable ignored) {}
        if (enabled) {
            // 先创建渠道：targetSdk<=32 的设备在 Android 13+ 会在首次创建渠道/通知时
            // 由系统弹出通知权限提示；实际状态快照在后台刷新后再发通知。
            ensureChannel(app);
            refreshAsync(app, true);
        } else {
            cancel(app);
        }
    }

    /** 系统通知是否被用户在系统设置中关闭（反射兼容 API 24）。 */
    static boolean notificationsAllowed(Context context) {
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(
                    Context.NOTIFICATION_SERVICE);
            if (nm == null) return false;
            Method m = nm.getClass().getMethod("areNotificationsEnabled");
            Object r = m.invoke(nm);
            return !(r instanceof Boolean) || ((Boolean) r).booleanValue();
        } catch (Throwable e) {
            return true;
        }
    }

    static void cancel(Context context) {
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(
                    Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIF_ID);
        } catch (Throwable ignored) {}
    }

    static void refreshAsync(Context context) {
        refreshAsync(context, false);
    }

    static void refreshAsync(Context context, boolean force) {
        if (context == null) return;
        final Context app = app(context);
        if (!AppIntegrity.isOfficial(app)) return;
        if (!isEnabled(app)) return;
        boolean allowed = notificationsAllowed(app);
        synchronized (LOCK) {
            long now = SystemClock.elapsedRealtime();
            if (refreshing) return;
            if (!allowed) {
                lastPostWasBlocked = true;
                return;
            }
            if (!force && now - lastRefreshAt < MIN_REFRESH_MS && !lastPostWasBlocked) return;
            lastPostWasBlocked = false;
            refreshing = true;
            lastRefreshAt = now;
        }
        Thread t = new Thread(new Runnable() {
            public void run() {
                RootStatusCenter.Snapshot snap = null;
                try {
                    snap = RootStatusCenter.collect(app);
                } catch (Throwable ignored) {
                } finally {
                    synchronized (LOCK) { refreshing = false; }
                }
                if (snap == null || !isEnabled(app)) return;
                try { post(app, snap); } catch (Throwable ignored) {}
            }
        }, "root-status-notifier");
        t.setDaemon(true);
        t.start();
    }

    private static void post(Context context, RootStatusCenter.Snapshot s) {
        NotificationManager nm = (NotificationManager) context.getSystemService(
                Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        ensureChannel(context);
        Notification.Builder b = newBuilder(context);
        if (b == null) return;
        String when = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
                .format(new Date(s.time));
        String big = "Root：" + s.rootText
                + "\n引擎：" + s.engineText
                + "\nSELinux：" + s.selinuxText
                + "\n内存：" + s.memoryText
                + "\n刷新：" + when
                + "\n\n动作可能触发系统/授权提示；「清理并退出」只恢复 SELinux 并停自建守护，"
                + "已加载的内核模块仍需重启后才完全退出。";
        PendingIntent open = PendingIntent.getActivity(context, REQ_OPEN,
                new Intent(context, MainActivity.class).setFlags(
                        Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        int icon = 0;
        try { icon = context.getApplicationInfo().icon; } catch (Throwable ignored) {}
        if (icon == 0) icon = android.R.drawable.stat_sys_warning;
        b.setSmallIcon(icon)
                .setContentTitle("提权tools · " + s.rootShort)
                .setContentText("SELinux：" + s.selinuxText + " · " + s.engineText)
                .setStyle(new Notification.BigTextStyle().bigText(big))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(true)
                .setWhen(s.time)
                .setCategory(Notification.CATEGORY_STATUS)
                .setPriority(Notification.PRIORITY_LOW)
                .setContentIntent(open)
                .addAction(android.R.drawable.ic_menu_rotate, "刷新", action(context,
                        StatusActionReceiver.ACTION_REFRESH, REQ_REFRESH))
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "清理并退出",
                        cleanupAction(context));
        nm.notify(NOTIF_ID, b.build());
    }

    /** 清理是系统修改类动作：通知栏只负责把用户送到滑动确认页，不在广播里静默执行。 */
    private static PendingIntent cleanupAction(Context context) {
        Intent i = new Intent(context, DangerActionActivity.class)
                .putExtra(DangerActionActivity.EXTRA_ACTION, DangerActionActivity.ACTION_CLEANUP)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(context, REQ_CLEANUP, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent action(Context context, String action, int requestCode) {
        Intent i = new Intent(context, StatusActionReceiver.class).setAction(action);
        return PendingIntent.getBroadcast(context, requestCode, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static Notification.Builder newBuilder(Context context) {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                return (Notification.Builder) Notification.Builder.class
                        .getConstructor(Context.class, String.class)
                        .newInstance(context, CHANNEL_ID);
            } catch (Throwable ignored) {
                return null;
            }
        }
        return new Notification.Builder(context);
    }

    private static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            Class<?> nc = Class.forName("android.app.NotificationChannel");
            Object channel = nc.getConstructor(String.class, CharSequence.class, int.class)
                    .newInstance(CHANNEL_ID, "Root 状态", 2);
            try {
                nc.getMethod("setDescription", String.class)
                        .invoke(channel, "临时 Root / SELinux / 内存状态与快捷清理");
            } catch (Throwable ignored) {}
            NotificationManager nm = (NotificationManager) context.getSystemService(
                    Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.getClass().getMethod("createNotificationChannel", nc).invoke(nm, channel);
            }
        } catch (Throwable ignored) {}
    }

    private static Context app(Context context) {
        Context a = context.getApplicationContext();
        return a == null ? context : a;
    }
}
