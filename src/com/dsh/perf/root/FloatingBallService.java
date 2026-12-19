package com.dsh.perf.root;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 可选悬浮球（需要“显示在其他应用上层”权限）：小球显示温度/温度占位，点击展开
 * 内存、温度、Root、引擎、SELinux 和快捷操作。它是前台服务，通知渠道独立于状态通知。
 * 只读采集指标；清理动作复用 RootQuickActions（停自建守护、恢复 SELinux）。
 */
public class FloatingBallService extends Service {
    static final String ACTION_STOP = "com.dsh.perf.root.action.STOP_FLOATING_BALL";
    private static final String CHANNEL_ID = "floating_ball";
    private static final int NOTIF_ID = 102;
    private static final String PREFS = "floating_ball";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_PENDING_ENABLE = "pending_enable";
    private static volatile boolean running = false;
    private static volatile FloatingBallService instance;
    private static volatile boolean suppressed = false;

    private WindowManager wm;
    private View root;
    private LinearLayout panel;
    private TextView ball;
    private TextView rootLine;
    private TextView engineLine;
    private TextView selinuxLine;
    private TextView metricLine;
    private WindowManager.LayoutParams lp;
    private Handler main;
    private volatile boolean alive = false;
    private volatile boolean rootRefreshing = false;
    private final List<MetricBus.Token> tokens = new ArrayList<MetricBus.Token>();
    private Runnable ballLongPress;
    private boolean ballLongPressed = false;
    private long ballDownAt = 0L;
    private int screenW;
    private int ballPx;

    static boolean isEnabled(Context context) {
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            return sp.getBoolean(KEY_ENABLED, false);
        } catch (Throwable e) {
            return false;
        }
    }

    static void setEnabled(Context context, boolean on) {
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_ENABLED, on).putBoolean(KEY_PENDING_ENABLE, false).apply();
        } catch (Throwable ignored) {}
    }

    /** 用户在权限说明里点了“去设置”：返回且已授权时自动开启，不需要再点一次。 */
    static void markPendingEnable(Context context) {
        if (context == null) return;
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_PENDING_ENABLE, true).apply();
        } catch (Throwable ignored) {}
    }

    private static boolean isPendingEnable(Context context) {
        try {
            return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_PENDING_ENABLE, false);
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * 从系统“显示在其他应用上层”页返回后调用：已经授权时 syncState 会自动开启并清掉
     * 待启用标记；授权没有发生时由这里消费标记，返回 true，让界面明确显示“权限受限”。
     */
    static boolean consumePendingDenied(Context context) {
        if (context == null || !isPendingEnable(context) || canDraw(context)) return false;
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_PENDING_ENABLE, false).apply();
        } catch (Throwable ignored) {}
        return true;
    }

    /** QuickCenter/危险确认页在前台时把悬浮球暂时收起，避免遮住面板标题和复制按钮。 */
    static void setSuppressed(Context context, boolean on) {
        suppressed = on;
        FloatingBallService s = instance;
        if (s != null) s.applySuppressed();
    }

    static boolean canDraw(Context context) {
        try {
            return Settings.canDrawOverlays(context);
        } catch (Throwable e) {
            return false;
        }
    }

    static boolean isRunning() { return running; }

    static void start(Context context) {
        if (context == null) return;
        try {
            context.startService(new Intent(context, FloatingBallService.class));
        } catch (Throwable ignored) {}
    }

    static void stop(Context context) {
        if (context == null) return;
        try { context.stopService(new Intent(context, FloatingBallService.class)); } catch (Throwable ignored) {}
    }

    /** 应用回到前台时调用：权限还在就尝试恢复，权限被收回就清掉开关。 */
    static boolean syncState(Context context) {
        if (context == null) return false;
        boolean changed = false;
        if (!isEnabled(context) && isPendingEnable(context) && canDraw(context)) {
            setEnabled(context, true);
            start(context);
            Ui.toast(context, "已自动开启悬浮球");
            changed = true;
        }
        if (isEnabled(context)) {
            if (!canDraw(context)) {
                setEnabled(context, false);
                stop(context);
                changed = true;
            } else if (!running) {
                start(context);
                changed = true;
            }
        } else if (running) {
            stop(context);
            changed = true;
        }
        return changed;
    }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        main = new Handler(Looper.getMainLooper());
        running = true;
        try {
            ensureChannel();
            startForeground(NOTIF_ID, buildNotification());
        } catch (Throwable e) {
            running = false;
            stopSelf();
            return;
        }
        if (!canDraw(this)) {
            setEnabled(this, false);
            running = false;
            stopSelf();
            return;
        }
        try {
            createOverlay();
            applySuppressed();
        } catch (Throwable e) {
            Ui.toast(this, "悬浮球创建失败，请确认已允许“显示在其他应用上层”");
            setEnabled(this, false);
            running = false;
            stopSelf();
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            setEnabled(this, false);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!alive && canDraw(this)) {
            try { createOverlay(); } catch (Throwable e) {
                setEnabled(this, false);
                stopSelf();
                return START_NOT_STICKY;
            }
        }
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        if (instance == this) instance = null;
        alive = false;
        closeMetricTokens();
        if (ballLongPress != null) main.removeCallbacks(ballLongPress);
        if (root != null && wm != null) {
            try { wm.removeView(root); } catch (Throwable ignored) {}
        }
        root = null;
        panel = null;
        ball = null;
        try { stopForeground(true); } catch (Throwable ignored) {}
        try {
            NotificationManager nm = (NotificationManager) getSystemService(
                    Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(NOTIF_ID);
                // 部分 OEM 会把无声前台通知自动归到 ID=1 的“静默通知”分组摘要；
                // 子通知移除后摘要有时不会立刻消失。本应用没有其他 ID=1 的通知。
                nm.cancel(1);
            }
        } catch (Throwable ignored) {}
        running = false;
        super.onDestroy();
    }

    private void applySuppressed() {
        final View r = root;
        if (r == null) return;
        if (main != null && Looper.myLooper() != Looper.getMainLooper()) {
            main.post(new Runnable() { public void run() { applySuppressed(); } });
            return;
        }
        r.setVisibility(suppressed ? View.GONE : View.VISIBLE);
    }

    private void createOverlay() {
        if (alive) return;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) throw new IllegalStateException("no WindowManager");
        screenW = getResources().getDisplayMetrics().widthPixels;
        ballPx = Ui.dp(this, 46);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.END);
        box.setPadding(Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2));

        ball = Ui.textView(this);
        ball.setText("R");
        ball.setTextSize(13f);
        ball.setTypeface(Typeface.DEFAULT_BOLD);
        ball.setTextColor(Ui.C_TEXT);
        ball.setGravity(Gravity.CENTER);
        ball.setBackground(Ui.round(0xDD0B2236, 24, 1, 0xCC5B8CFF, this));
        ball.setContentDescription("提权tools 状态悬浮球，点按展开，长按或上滑打开快捷控制");
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ballPx, ballPx);
        blp.gravity = Gravity.END;
        box.addView(ball, blp);

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(Ui.round(0xEE0B1220, 20, 1, 0xAA5B8CFF, this));
        int pad = Ui.dp(this, 12);
        panel.setPadding(pad, pad, pad, pad);
        panel.setVisibility(View.GONE);

        TextView title = Ui.tv(this, "会话状态", 14, Ui.C_TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        panel.addView(title);
        rootLine = Ui.tv(this, "Root：读取中…", 11.5f, Ui.C_DIM);
        engineLine = Ui.tv(this, "引擎：…", 11.5f, Ui.C_DIM);
        selinuxLine = Ui.tv(this, "SELinux：…", 11.5f, Ui.C_DIM);
        metricLine = Ui.tv(this, "内存 / 温度读取中…", 11.5f, Ui.C_DIM);
        panel.addView(rootLine, Ui.mp(this, 6));
        panel.addView(engineLine, Ui.mp(this, 2));
        panel.addView(selinuxLine, Ui.mp(this, 2));
        panel.addView(metricLine, Ui.mp(this, 2));

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        Button open = tinyButton("打开");
        open.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    Intent i = new Intent(FloatingBallService.this, MainActivity.class);
                    i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    startActivity(i);
                } catch (Throwable ignored) {}
            }
        });
        Button refresh = tinyButton("刷新");
        refresh.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { refreshRootAsync(); }
        });
        row1.addView(open, weighted());
        row1.addView(new View(this), gap());
        row1.addView(refresh, weighted());
        panel.addView(row1, Ui.mp(this, 8));

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        Button cleanup = tinyButton("清理");
        cleanup.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doCleanup(); }
        });
        Button close = tinyButton("关闭悬浮球");
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                setEnabled(FloatingBallService.this, false);
                stopSelf();
            }
        });
        row2.addView(cleanup, weighted());
        row2.addView(new View(this), gap());
        row2.addView(close, weighted());
        panel.addView(row2, Ui.mp(this, 6));

        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        Button save = tinyButton("省电");
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openQuickCenter("powersave");
            }
        });
        Button perf = tinyButton("性能");
        perf.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openQuickCenter("performance");
            }
        });
        Button scripts = tinyButton("脚本");
        scripts.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    startActivity(new Intent(FloatingBallService.this, ToolboxActivity.class)
                            .putExtra("screen", "scripts")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
                } catch (Throwable ignored) {}
            }
        });
        row3.addView(save, weighted());
        row3.addView(new View(this), gap());
        row3.addView(perf, weighted());
        row3.addView(new View(this), gap());
        row3.addView(scripts, weighted());
        panel.addView(row3, Ui.mp(this, 6));
        box.addView(panel, new LinearLayout.LayoutParams(Ui.dp(this, 292),
                LinearLayout.LayoutParams.WRAP_CONTENT));

        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= 26 ? 2038 : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = screenW - ballPx - Ui.dp(this, 6);
        lp.y = Ui.dp(this, 180);

        ballLongPress = new Runnable() {
            public void run() {
                if (!alive) return;
                ballLongPressed = true;
                try { ball.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); } catch (Throwable ignored) {}
                openQuickCenter(null);
            }
        };
        ball.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startX, startY;
            boolean moved;
            public boolean onTouch(View v, MotionEvent e) {
                if (lp == null || wm == null) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startX = lp.x;
                        startY = lp.y;
                        moved = false;
                        ballLongPressed = false;
                        ballDownAt = SystemClock.uptimeMillis();
                        if (ballLongPress != null) {
                            main.removeCallbacks(ballLongPress);
                            main.postDelayed(ballLongPress, 560L);
                        }
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (e.getRawX() - downX);
                        int dy = (int) (e.getRawY() - downY);
                        if (Math.abs(dx) + Math.abs(dy) > Ui.dp(FloatingBallService.this, 6)) {
                            moved = true;
                            if (ballLongPress != null) main.removeCallbacks(ballLongPress);
                        }
                        if (ballLongPressed) return true;
                        lp.x = clamp(startX + dx, 0, Math.max(0, screenW - ballPx));
                        lp.y = Math.max(0, startY + dy);
                        try { wm.updateViewLayout(root, lp); } catch (Throwable ignored) {}
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (ballLongPress != null) main.removeCallbacks(ballLongPress);
                        if (ballLongPressed) {
                            return true;
                        }
                        long took = SystemClock.uptimeMillis() - ballDownAt;
                        float totalDx = e.getRawX() - downX;
                        float totalDy = e.getRawY() - downY;
                        if (moved && took < 360L
                                && totalDy < -Ui.dp(FloatingBallService.this, 56)
                                && Math.abs(totalDy) > Math.abs(totalDx) * 1.4f) {
                            // 快速上滑：回到原位并打开快捷控制。
                            lp.x = startX;
                            lp.y = startY;
                            try { wm.updateViewLayout(root, lp); } catch (Throwable ignored) {}
                            try { ball.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) {}
                            openQuickCenter(null);
                            return true;
                        }
                        if (!moved) {
                            togglePanel();
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        if (ballLongPress != null) main.removeCallbacks(ballLongPress);
                        return true;
                }
                return false;
            }
        });

        root = box;
        try {
            wm.addView(root, lp);
        } catch (Throwable e) {
            root = null;
            throw new IllegalStateException("overlay add failed", e);
        }
        alive = true;
        subscribeMetrics();
        refreshRootAsync();
    }

    private Button tinyButton(String text) {
        Button b = new LButton(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(11.5f);
        b.setTextColor(Ui.C_TEXT);
        b.setBackground(Ui.round(0xCC1B2A3C, 14, 1, 0x33FFFFFF, this));
        b.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        return b;
    }

    private LinearLayout.LayoutParams weighted() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    private LinearLayout.LayoutParams gap() {
        return new LinearLayout.LayoutParams(Ui.dp(this, 6), 1);
    }

    private void togglePanel() {
        if (panel == null) return;
        panel.setVisibility(panel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        if (panel.getVisibility() == View.VISIBLE) {
            refreshRootAsync();
        }
        if (root != null && lp != null) {
            root.post(new Runnable() {
                public void run() {
                    if (root == null || lp == null) return;
                    int w = root.getWidth();
                    lp.x = Math.max(Ui.dp(FloatingBallService.this, 4),
                            screenW - (w > 0 ? w : ballPx) - Ui.dp(FloatingBallService.this, 6));
                    try { wm.updateViewLayout(root, lp); } catch (Throwable ignored) {}
                }
            });
        }
    }

    private static int clamp(int v, int min, int max) {
        if (v < min) return min;
        if (v > max) return max;
        return v;
    }

    /** 不再自建 4 秒轮询线程；悬浮球只订阅 MetricBus 的统一采样。 */
    private void subscribeMetrics() {
        MetricBus.install(this);
        closeMetricTokens();
        tokens.add(MetricBus.subscribe(MetricBus.THERMAL_MAX, new MetricBus.Listener() {
            public void onMetric(String key, String value) { updateBallMetrics(); }
        }));
        tokens.add(MetricBus.subscribe(MetricBus.CPU_FREQ, new MetricBus.Listener() {
            public void onMetric(String key, String value) { updateBallMetrics(); }
        }));
        tokens.add(MetricBus.subscribe(MetricBus.BATTERY_PCT, new MetricBus.Listener() {
            public void onMetric(String key, String value) { updateBallMetrics(); }
        }));
        updateBallMetrics();
    }

    private void closeMetricTokens() {
        for (MetricBus.Token t : tokens) if (t != null) t.close();
        tokens.clear();
    }

    private void updateBallMetrics() {
        final String cpu = dash(MetricBus.latest(MetricBus.CPU_FREQ));
        final String temp = dash(MetricBus.latest(MetricBus.THERMAL_MAX));
        final String pct = dash(MetricBus.latest(MetricBus.BATTERY_PCT));
        final float tempC = parseTemp(MetricBus.latest(MetricBus.THERMAL_MAX));
        final String line = "CPU " + cpu + " · 温度 " + temp + " · 电池 " + pct;
        main.post(new Runnable() {
            public void run() {
                if (!alive) return;
                if (metricLine != null) metricLine.setText(line);
                if (ball != null) ball.setText(tempC >= 0f
                        ? String.format(Locale.US, "%.0f°", tempC) : "R");
            }
        });
    }

    private static String dash(String s) {
        return s == null || s.length() == 0 ? "—" : s;
    }

    private static float parseTemp(String s) {
        if (s == null) return -1f;
        s = s.trim();
        if (s.length() == 0 || "—".equals(s)) return -1f;
        try { return Float.parseFloat(s.replace("°C", "").trim()); }
        catch (Throwable t) { return -1f; }
    }

    private void refreshRootAsync() {
        if (rootRefreshing) return;
        rootRefreshing = true;
        Thread t = new Thread(new Runnable() {
            public void run() {
                RootStatusCenter.Snapshot s = null;
                try { s = RootStatusCenter.collect(FloatingBallService.this); } catch (Throwable ignored) {}
                final RootStatusCenter.Snapshot fs = s;
                rootRefreshing = false;
                main.post(new Runnable() {
                    public void run() {
                        if (!alive || fs == null) return;
                        rootLine.setText("Root：" + fs.rootText);
                        engineLine.setText("引擎：" + fs.engineText);
                        selinuxLine.setText("SELinux：" + fs.selinuxText);
                        int color = (fs.rootText.indexOf("Root") >= 0 && fs.rootText.indexOf("未检测") < 0)
                                ? 0xFF34D399 : 0xFFF5A524;
                        if (ball != null) {
                            ball.setBackground(Ui.round(0xDD0B2236, 24, 1, color, FloatingBallService.this));
                        }
                    }
                });
            }
        }, "floating-ball-root");
        t.setDaemon(true);
        t.start();
    }

    private void doCleanup() {
        try {
            Intent i = new Intent(this, DangerActionActivity.class)
                    .putExtra(DangerActionActivity.EXTRA_ACTION, DangerActionActivity.ACTION_CLEANUP)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
        } catch (Throwable ignored) {
            Ui.toast(this, "无法打开确认页");
        }
    }

    /** 悬浮球快捷入口：长按、上滑或面板按钮都打开同一个快捷面板。 */
    private void openQuickCenter(String preset) {
        try {
            Intent i = new Intent(this, QuickCenterActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            if (preset != null) i.putExtra(QuickCenterActivity.EXTRA_PRESET, preset);
            startActivity(i);
        } catch (Throwable ignored) {}
    }

    private Notification buildNotification() {
        Notification.Builder b = newBuilder(this, CHANNEL_ID);
        if (b == null) throw new IllegalStateException("notification builder");
        int icon = 0;
        try { icon = getApplicationInfo().icon; } catch (Throwable ignored) {}
        if (icon == 0) icon = android.R.drawable.stat_sys_warning;
        PendingIntent open = PendingIntent.getActivity(this, 201,
                new Intent(this, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 202,
                new Intent(this, FloatingBallService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.setSmallIcon(icon)
                .setContentTitle("提权tools 悬浮球")
                .setContentText("显示内存/温度与状态，点按悬浮球展开")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setPriority(Notification.PRIORITY_LOW)
                .setContentIntent(open)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止悬浮球", stop);
        return b.build();
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            Class<?> nc = Class.forName("android.app.NotificationChannel");
            Object channel = nc.getConstructor(String.class, CharSequence.class, int.class)
                    .newInstance(CHANNEL_ID, "悬浮球", 2);
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.getClass().getMethod("createNotificationChannel", nc).invoke(nm, channel);
        } catch (Throwable ignored) {}
    }

    private static Notification.Builder newBuilder(Context context, String channelId) {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                return (Notification.Builder) Notification.Builder.class
                        .getConstructor(Context.class, String.class).newInstance(context, channelId);
            } catch (Throwable ignored) {
                return null;
            }
        }
        return new Notification.Builder(context);
    }
}
