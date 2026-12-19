package com.dsh.perf.root;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 可选的 Phoenix 通道守护前台服务。
 *
 * <p>默认关闭，由 UI 调用 {@link #setEnabled} 后启动；固定间隔（15–120s）调用
 * {@link ChannelRuntime#tick} 和 {@link DaemonSupervisor#reconcile}。不使用精确闹钟、
 * 不监听开机广播、不新增权限；通知渠道用反射创建以兼容 API 24。</p>
 */
public class PhoenixService extends Service {
    static final String ACTION_STOP = "com.dsh.perf.root.action.STOP_PHOENIX";
    private static final String CHANNEL_ID = "phoenix_channels";
    private static final int NOTIF_ID = 103;
    private static final String PREFS = "phoenix_service";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_INTERVAL = "interval_seconds";
    static final int MIN_INTERVAL_SECONDS = 15;
    static final int MAX_INTERVAL_SECONDS = 120;
    static final int DEFAULT_INTERVAL_SECONDS = 30;

    private volatile boolean alive = false;
    private Thread worker;

    static boolean isEnabled(Context context) {
        if (context == null) return false;
        try {
            return app(context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_ENABLED, false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static int getIntervalSeconds(Context context) {
        if (context == null) return DEFAULT_INTERVAL_SECONDS;
        try {
            int v = app(context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getInt(KEY_INTERVAL, DEFAULT_INTERVAL_SECONDS);
            return clampInterval(v);
        } catch (Throwable ignored) {
            return DEFAULT_INTERVAL_SECONDS;
        }
    }

    static void setIntervalSeconds(Context context, int seconds) {
        if (context == null) return;
        try {
            app(context).getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putInt(KEY_INTERVAL, clampInterval(seconds)).apply();
        } catch (Throwable ignored) {}
    }

    /** 开关 prefs；打开时创建渠道并启动，关闭时停止服务。 */
    static void setEnabled(Context context, boolean enabled) {
        if (context == null) return;
        Context app = app(context);
        try {
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_ENABLED, enabled).apply();
        } catch (Throwable ignored) {}
        if (enabled) {
            ensureChannel(app);
            startIfEnabled(app);
        } else {
            // 关闭守护后不再覆盖 UI/旧逻辑的通道选择。
            RootBridge.clearPreferredRootChannel();
            stop(app);
            try {
                NotificationManager nm = (NotificationManager) app.getSystemService(
                        Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.cancel(NOTIF_ID);
            } catch (Throwable ignored) {}
        }
    }

    /**
     * 只在开关打开且系统允许通知时启动前台服务。调用方应是 Activity/用户明确开启的
     * 入口；不要从开机广播调用（本服务不做开机自启）。
     */
    static boolean startIfEnabled(Context context) {
        if (context == null) return false;
        Context app = app(context);
        if (!isEnabled(app)) return false;
        if (!RootStatusNotifier.notificationsAllowed(app)) {
            SecurityLog.add(app, "phoenix", "notifications blocked; service not started");
            return false;
        }
        try {
            Intent i = new Intent(app, PhoenixService.class);
            if (Build.VERSION.SDK_INT >= 26) {
                // 编译用 android-23 平台 jar，API 26 方法用反射调用。
                try {
                    Context.class.getMethod("startForegroundService", Intent.class)
                            .invoke(app, i);
                } catch (Throwable ignored) {
                    app.startService(i);
                }
            } else {
                app.startService(i);
            }
            return true;
        } catch (Throwable e) {
            SecurityLog.add(app, "phoenix",
                    "start failed: " + e.getClass().getSimpleName());
            return false;
        }
    }

    /** 只停止服务，不改 prefs；要持久关闭请用 setEnabled(false)。 */
    static void stop(Context context) {
        if (context == null) return;
        try {
            app(context).stopService(new Intent(app(context), PhoenixService.class));
        } catch (Throwable ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try { RootBridge.init(getApplicationContext()); } catch (Throwable ignored) {}
        try { ShizukuBridge.init(getApplicationContext()); } catch (Throwable ignored) {}
        alive = true;
        ensureChannel(this);
        try {
            startForeground(NOTIF_ID, buildNotification("主通道：初始化中…",
                    System.currentTimeMillis()));
        } catch (Throwable e) {
            alive = false;
            SecurityLog.add(this, "phoenix",
                    "startForeground failed: " + e.getClass().getSimpleName());
            stopSelf();
            return;
        }
        startWorker();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            setEnabled(this, false);
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        alive = false;
        if (worker != null) {
            try {
                worker.interrupt();
            } catch (Throwable ignored) {}
            worker = null;
        }
        try {
            stopForeground(true);
        } catch (Throwable ignored) {}
        try {
            NotificationManager nm = (NotificationManager) getSystemService(
                    Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIF_ID);
        } catch (Throwable ignored) {}
        super.onDestroy();
    }

    private void startWorker() {
        worker = new Thread(new Runnable() {
            @Override
            public void run() {
                while (alive) {
                    long started = SystemClock.elapsedRealtime();
                    try {
                        ChannelSupervisor.Plan plan = ChannelRuntime.tick(PhoenixService.this);
                        if (plan != null) {
                            DaemonSupervisor.reconcile(PhoenixService.this, plan);
                            updateNotification(plan);
                            AutoTriggers.onTick(PhoenixService.this, plan);
                        }
                    } catch (Throwable ignored) {
                        // 下一轮继续；通道探测/恢复失败不应让服务崩溃。
                    }
                    long intervalMs = getIntervalSeconds(PhoenixService.this) * 1000L;
                    long elapsed = SystemClock.elapsedRealtime() - started;
                    long remain = intervalMs - elapsed;
                    if (remain > 0L) {
                        try {
                            Thread.sleep(remain);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                }
            }
        }, "phoenix-channel");
        worker.setDaemon(true);
        worker.start();
    }

    private void updateNotification(ChannelSupervisor.Plan plan) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(
                    Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            String text = "主通道：" + plan.primary.label()
                    + " · 最近探测 " + formatTime(plan.timestamp);
            nm.notify(NOTIF_ID, buildNotification(text, plan.timestamp));
        } catch (Throwable ignored) {}
    }

    private Notification buildNotification(String text, long when) {
        Notification.Builder b = newBuilder(this, CHANNEL_ID);
        if (b == null) throw new IllegalStateException("notification builder");
        int icon = 0;
        try {
            icon = getApplicationInfo().icon;
        } catch (Throwable ignored) {}
        if (icon == 0) icon = android.R.drawable.stat_sys_warning;
        PendingIntent open = PendingIntent.getActivity(this, 301,
                new Intent(this, MainActivity.class).setFlags(
                        Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 302,
                new Intent(this, PhoenixService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.setSmallIcon(icon)
                .setContentTitle("提权tools · Phoenix 通道守护")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text
                        + "\n固定间隔探测通道；不使用精确闹钟，不自动开机启动。"))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(true)
                .setWhen(when)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setPriority(Notification.PRIORITY_LOW)
                .setContentIntent(open)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止守护", stop);
        return b.build();
    }

    private static String formatTime(long time) {
        if (time <= 0L) return "尚未探测";
        return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date(time));
    }

    private static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            Class<?> nc = Class.forName("android.app.NotificationChannel");
            Object channel = nc.getConstructor(String.class, CharSequence.class, int.class)
                    .newInstance(CHANNEL_ID, "Phoenix 通道守护", 2);
            try {
                nc.getMethod("setDescription", String.class).invoke(channel,
                        "后台按固定间隔探测 Root 通道并显示最近探测时间");
            } catch (Throwable ignored) {}
            NotificationManager nm = (NotificationManager) context.getSystemService(
                    Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.getClass().getMethod("createNotificationChannel", nc)
                        .invoke(nm, channel);
            }
        } catch (Throwable ignored) {}
    }

    private static Notification.Builder newBuilder(Context context, String channelId) {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                return (Notification.Builder) Notification.Builder.class
                        .getConstructor(Context.class, String.class)
                        .newInstance(context, channelId);
            } catch (Throwable ignored) {
                return null;
            }
        }
        return new Notification.Builder(context);
    }

    private static int clampInterval(int seconds) {
        if (seconds < MIN_INTERVAL_SECONDS) return MIN_INTERVAL_SECONDS;
        if (seconds > MAX_INTERVAL_SECONDS) return MAX_INTERVAL_SECONDS;
        return seconds;
    }

    private static Context app(Context context) {
        Context c = context.getApplicationContext();
        return c == null ? context : c;
    }
}
