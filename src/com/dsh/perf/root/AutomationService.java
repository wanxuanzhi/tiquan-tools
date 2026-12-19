package com.dsh.perf.root;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import java.util.ArrayList;
import java.util.List;

/**
 * 本地性能自动化前台服务。只在用户从自动化页显式开启后运行；规则命中时通过 Tuner
 * 的真实节点写入，失败不声称成功。所有指标都来自 MetricBus 的一个采样线程。
 * 它不执行脚本/任意命令，不新增权限；不监听开机广播（重启后打开应用时再恢复）。
 */
public class AutomationService extends Service {
    static final String ACTION_STOP = "com.dsh.perf.root.action.STOP_AUTOMATION";
    private static final String CHANNEL_ID = "automation";
    private static final int NOTIF_ID = 104;
    private static final long TICK_MS = 4000L;
    private static final long GAME_DETECT_MS = 5000L;
    private static final long FAIL_RETRY_MS = 30000L;

    private static volatile boolean running = false;
    private volatile boolean alive = false;
    private Thread worker;
    private final List<MetricBus.Token> tokens = new ArrayList<MetricBus.Token>();
    private volatile boolean tempValid = false;
    private volatile float tempC = -1f;
    private volatile boolean charging = false;
    private volatile boolean screenOn = true;
    private volatile boolean notificationsOk = true;
    private final AutomationPolicy.Memory memory = new AutomationPolicy.Memory();
    private volatile long nextAttemptAt = 0L;
    private volatile long nextGameDetectAt = 0L;
    private volatile long nextAuthCheckAt = 0L;
    private volatile boolean authOk = true;
    private volatile String lastGame = "";
    private volatile String lastNotif = "";

    static boolean isRunning() { return running; }

    static boolean startIfEnabled(Context context) {
        if (context == null) return false;
        Context app = context.getApplicationContext() == null ? context : context.getApplicationContext();
        if (!AppIntegrity.isOfficial(app) || !AccessGate.canUseRootTools(app)) return false;
        if (!FeatureStore.enabled(app, "automation")) return false;
        if (!AutomationStore.isEnabled(app) || !AutomationStore.anyRule(app)) return false;
        if (!RootStatusNotifier.notificationsAllowed(app)) return false;
        if (running) return true;
        try {
            Intent i = new Intent(app, AutomationService.class);
            if (Build.VERSION.SDK_INT >= 26) {
                try {
                    Context.class.getMethod("startForegroundService", Intent.class).invoke(app, i);
                } catch (Throwable ignored) { app.startService(i); }
            } else {
                app.startService(i);
            }
            return true;
        } catch (Throwable t) {
            SecurityLog.add(app, "automation", "start failed: " + t.getClass().getSimpleName());
            return false;
        }
    }

    static void stop(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext() == null ? context : context.getApplicationContext();
        try { app.stopService(new Intent(app, AutomationService.class)); } catch (Throwable ignored) {}
    }

    /** 应用回到前台/开关变更后调用：条件不满足时停掉服务，不修改用户保存的规则。 */
    static void reconcile(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext() == null ? context : context.getApplicationContext();
        if (!FeatureStore.enabled(app, "automation")
                || !AutomationStore.isEnabled(app)
                || !AppIntegrity.isOfficial(app) || !AccessGate.canUseRootTools(app)
                || !RootStatusNotifier.notificationsAllowed(app)) {
            stop(app);
        } else if (!AutomationStore.anyRule(app)) {
            // 规则全关时若服务仍在运行，交给它的 tick 先恢复自动化基线再退出。
            if (!running) stop(app);
        } else if (!running) {
            startIfEnabled(app);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (!AppIntegrity.isOfficial(this) || !AccessGate.canUseRootTools(this)
                || !FeatureStore.enabled(this, "automation")
                || !AutomationStore.isEnabled(this) || !AutomationStore.anyRule(this)
                || !RootStatusNotifier.notificationsAllowed(this)) {
            stopSelf();
            return;
        }
        try { RootBridge.init(getApplicationContext()); } catch (Throwable ignored) {}
        try { ShizukuBridge.init(getApplicationContext()); } catch (Throwable ignored) {}
        AutomationStore.normalizeBoot(this);
        MetricBus.install(this);
        subscribeMetrics();
        ensureChannel();
        try {
            startForeground(NOTIF_ID, buildNotification(
                    "正在等待触发", "息屏/游戏/高温/充电规则"));
        } catch (Throwable t) {
            SecurityLog.add(this, "automation", "startForeground failed: " + t.getClass().getSimpleName());
            stopSelf();
            return;
        }
        alive = true;
        running = true;
        startWorker();
    }

    private void subscribeMetrics() {
        tokens.add(MetricBus.subscribe(MetricBus.THERMAL_MAX_C, new MetricBus.Listener() {
            public void onMetric(String key, String value) {
                try {
                    if (value == null || value.length() == 0) { tempValid = false; return; }
                    tempC = Float.parseFloat(value);
                    tempValid = true;
                } catch (Throwable ignored) { tempValid = false; }
            }
        }));
        tokens.add(MetricBus.subscribe(MetricBus.BATTERY_CHARGING, new MetricBus.Listener() {
            public void onMetric(String key, String value) { charging = "1".equals(value); }
        }));
        tokens.add(MetricBus.subscribe(MetricBus.SCREEN_INTERACTIVE, new MetricBus.Listener() {
            public void onMetric(String key, String value) { screenOn = !"0".equals(value); }
        }));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            // 安全的停止：关闭总开关并停止服务；不自动恢复调频（恢复需要滑动确认）。
            AutomationStore.setEnabled(this, false);
            AutomationStore.setEngaged(this, false, "");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!alive && AutomationStore.isEnabled(this) && AutomationStore.anyRule(this)) {
            // 系统恢复 START_STICKY 时 onCreate 已经处理；这里只保留重启语义。
            MetricBus.install(this);
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        alive = false;
        running = false;
        if (worker != null) {
            try { worker.interrupt(); } catch (Throwable ignored) {}
            worker = null;
        }
        for (MetricBus.Token t : tokens) if (t != null) t.close();
        tokens.clear();
        try { stopForeground(true); } catch (Throwable ignored) {}
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIF_ID);
        } catch (Throwable ignored) {}
        super.onDestroy();
    }

    private void startWorker() {
        if (worker != null) return;
        worker = new Thread(new Runnable() {
            public void run() {
                try { Thread.sleep(1200L); } catch (InterruptedException e) { return; }
                while (alive) {
                    try { tick(); } catch (Throwable ignored) {}
                    try { Thread.sleep(TICK_MS); } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        }, "automation-worker");
        worker.setDaemon(true);
        worker.start();
    }

    private void tick() {
        if (!FeatureStore.enabled(this, "automation") || !AutomationStore.isEnabled(this)) {
            stopSelf();
            return;
        }
        notificationsOk = RootStatusNotifier.notificationsAllowed(this);
        if (!notificationsOk) { stopSelf(); return; }
        final long now = System.currentTimeMillis();
        if (now >= nextAuthCheckAt) {
            authOk = AppIntegrity.isOfficial(this) && AccessGate.canUseRootTools(this);
            nextAuthCheckAt = now + 30000L;
        }
        if (!authOk) { stopSelf(); return; }
        if (!AutomationStore.anyRule(this)) {
            if (AutomationStore.engaged(this) && Tuner.hasAutomationBaseline(this)) {
                if (now >= nextAttemptAt) restoreAutomationBaseline(I18n.english(this));
                if (!AutomationStore.engaged(this)) stopSelf();
            } else {
                AutomationStore.setEngaged(this, false, "");
                stopSelf();
            }
            return;
        }

        AutomationPolicy.Config cfg = new AutomationPolicy.Config();
        cfg.screenOff = AutomationStore.screenOff(this);
        cfg.thermal = AutomationStore.thermal(this);
        cfg.game = AutomationStore.game(this);
        cfg.charging = AutomationStore.charging(this);
        cfg.thresholdC = AutomationStore.threshold(this);
        List<String> games = AutomationStore.games(this);

        if (cfg.game && screenOn && !games.isEmpty() && now >= nextGameDetectAt) {
            String pkg = "";
            try { pkg = ForegroundApp.detect(this); } catch (Throwable ignored) {}
            lastGame = pkg == null ? "" : pkg;
            nextGameDetectAt = now + GAME_DETECT_MS;
        }
        if (!cfg.game) lastGame = "";

        AutomationPolicy.Input in = new AutomationPolicy.Input();
        in.screenOn = screenOn;
        in.charging = charging;
        in.gameForeground = screenOn && lastGame.length() > 0 && games.contains(lastGame);
        in.temperatureValid = tempValid;
        in.tempC = tempC;

        AutomationPolicy.Memory prev = new AutomationPolicy.Memory();
        prev.thermalLatched = memory.thermalLatched;
        AutomationPolicy.Decision d = AutomationPolicy.evaluate(cfg, in, prev);
        memory.thermalLatched = d.thermalLatched;
        boolean en = I18n.english(this);

        final boolean engaged = AutomationStore.engaged(this);
        final String lastTarget = AutomationStore.lastTarget(this);
        String desired = d.targetPreset;
        if (desired != null) {
            if (engaged && desired.equals(lastTarget)) {
                updateNotificationIfChanged("规则：" + TunerQuickActions.ruleLabel(d.activeRule, en)
                        + " → " + TunerQuickActions.label(desired, en));
                return;
            }
            if (now < nextAttemptAt) return;
            applyAutomation(desired, d.activeRule, en);
        } else if (engaged) {
            if (now < nextAttemptAt) return;
            restoreAutomationBaseline(en);
        } else {
            updateNotificationIfChanged("等待触发：息屏/游戏/高温/充电规则");
        }
    }

    private void applyAutomation(String preset, String rule, boolean en) {
        Tuner.Result result = null;
        String error = "";
        try {
            Tuner.Snapshot s = Tuner.scan();
            if (s == null || !s.root) {
                error = s != null && s.error != null && s.error.length() > 0
                        ? s.error : "Root 不可用";
            } else {
                Tuner.ensureAutomationBaseline(this, s);
                result = Tuner.applyPresetForAutomation(this, s, Tuner.preset(preset));
            }
        } catch (Throwable t) {
            error = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        }
        long now = System.currentTimeMillis();
        if (result != null && result.ok) {
            AutomationStore.setEngaged(this, true, preset);
            String text = TunerQuickActions.ruleLabel(rule, en) + " → "
                    + TunerQuickActions.label(preset, en)
                    + (AutomationPolicy.RULE_GAME.equals(rule) && lastGame.length() > 0
                    ? " (" + lastGame + ")" : "");
            AutomationStore.setLastResult(this, text);
            SecurityLog.add(this, "automation", "applied " + preset + " by " + (rule == null ? "fallback" : rule)
                    + (result.message == null ? "" : " · " + result.message));
            updateNotificationIfChanged("最近：" + text);
            nextAttemptAt = 0L;
        } else {
            String why = result != null && result.message != null && result.message.length() > 0
                    ? result.message : error;
            String friendly = AutomationFailure.message("失败：", why, true, en);
            AutomationStore.setLastResult(this, friendly);
            SecurityLog.add(this, "automation", "apply " + preset + " failed: "
                    + AutomationFailure.reason(why, false));
            updateNotificationIfChanged((en ? "Write failed: " : "写入失败：")
                    + AutomationFailure.brief(why, en));
            nextAttemptAt = now + FAIL_RETRY_MS;
        }
    }

    /** 所有规则解除后，恢复自动化第一次写入前的独立快照（含调度器与 GPU）。 */
    private void restoreAutomationBaseline(boolean en) {
        Tuner.Result r = null;
        String error = "";
        try { r = Tuner.restoreAutomationBaseline(this); }
        catch (Throwable t) {
            error = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        }
        long now = System.currentTimeMillis();
        if (r != null && r.ok) {
            AutomationStore.setEngaged(this, false, "");
            String text = en ? "Rules cleared → restored baseline" : "规则解除 → 已恢复自动化前调频";
            AutomationStore.setLastResult(this, text);
            SecurityLog.add(this, "automation", "baseline restored after rules cleared"
                    + (r.message == null ? "" : " · " + r.message));
            updateNotificationIfChanged(en ? "Restored original tuning" : "规则解除，已恢复原调频");
            nextAttemptAt = 0L;
        } else {
            String why = r != null && r.message != null && r.message.length() > 0
                    ? r.message : (error.length() > 0 ? error : "恢复失败");
            String friendly = AutomationFailure.message("恢复失败：", why, true, en);
            AutomationStore.setLastResult(this, friendly);
            SecurityLog.add(this, "automation", "baseline restore failed: "
                    + AutomationFailure.reason(why, false));
            updateNotificationIfChanged((en ? "Restore failed: " : "恢复失败：")
                    + AutomationFailure.brief(why, en));
            nextAttemptAt = now + FAIL_RETRY_MS;
        }
    }

    private void updateNotificationIfChanged(String text) {
        if (text == null || text.length() == 0 || text.equals(lastNotif)) return;
        lastNotif = text;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildNotification(text, "本地性能自动化"));
        } catch (Throwable ignored) {}
    }

    private Notification buildNotification(String text, String sub) {
        Notification.Builder b = newBuilder(this, CHANNEL_ID);
        if (b == null) throw new IllegalStateException("notification builder");
        int icon = 0;
        try { icon = getApplicationInfo().icon; } catch (Throwable ignored) {}
        if (icon == 0) icon = android.R.drawable.stat_sys_warning;
        PendingIntent open = PendingIntent.getActivity(this, 401,
                new Intent(this, AutomationActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.setSmallIcon(icon)
                .setContentTitle("提权自动化")
                .setContentText(text)
                .setSubText(sub)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setPriority(Notification.PRIORITY_LOW)
                .setContentIntent(open);
        return b.build();
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            Class<?> nc = Class.forName("android.app.NotificationChannel");
            Object channel = nc.getConstructor(String.class, CharSequence.class, int.class)
                    .newInstance(CHANNEL_ID, "本地自动化", 2);
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.getClass().getMethod("createNotificationChannel", nc).invoke(nm, channel);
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
}
