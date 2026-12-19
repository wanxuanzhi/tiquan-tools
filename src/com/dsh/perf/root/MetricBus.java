package com.dsh.perf.root;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * 轻量进程内指标总线。一个后台采样线程统一读取/发布，订阅者只接收主线程回调；
 * 没有订阅者时自动停止采样，避免页面离开后继续轮询。
 */
final class MetricBus {
    static final String CPU_FREQ = "cpu.freq";
    static final String CPU_FREQ_DETAIL = "cpu.freq.detail";
    static final String GPU_FREQ = "gpu.freq";
    static final String GPU_FREQ_STATE = "gpu.freq.state";
    static final String SESSION_ACTIVE = "session.active";
    static final String SESSION_HIDE = "session.hide";
    static final String SESSION_OVERLAY = "session.overlay";
    static final String SESSION_PROP = "session.prop";
    static final String SESSION_SELINUX = "session.selinux";
    static final String DETECT_SCORE = "detect.score";
    static final String BATTERY_PCT = "battery.pct";
    static final String BATTERY_STATUS = "battery.status";
    static final String BATTERY_POWER = "battery.power";
    static final String BATTERY_CHARGING = "battery.charging";
    static final String THERMAL_MAX = "thermal.max";
    static final String THERMAL_MAX_C = "thermal.max.c";
    static final String MEMORY_AVAIL = "memory.avail";
    static final String DAEMON_HEARTBEAT = "daemon.heartbeat";
    static final String SCREEN_INTERACTIVE = "screen.interactive";

    interface Listener {
        void onMetric(String key, String value);
    }

    static final class Token {
        private final String key;
        private final WeakReference<Listener> ref;
        // 由订阅方持有 Token 时，回调对象也必须保持强引用；否则匿名 Listener 会被 GC，
        // 总线上只剩一个已清空的弱引用，页面就再也收不到更新。close() 时两者一起释放。
        private final Listener listener;
        private boolean closed;

        private Token(String key, Listener listener) {
            this.key = key;
            this.ref = new WeakReference<Listener>(listener);
            this.listener = listener;
        }

        void close() {
            synchronized (MetricBus.class) {
                if (closed) return;
                closed = true;
                MetricBus.remove(key, ref);
            }
        }
    }

    private static final long SAMPLE_MS = 1500L;
    private static final Map<String, List<WeakReference<Listener>>> LISTENERS =
            new HashMap<String, List<WeakReference<Listener>>>();
    private static final Map<String, String> VALUES = new HashMap<String, String>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Context app;
    private static ScheduledExecutorService executor;
    private static ScheduledFuture<?> future;

    private MetricBus() {}

    static void install(Context context) {
        if (context == null) return;
        synchronized (MetricBus.class) {
            if (app == null) app = context.getApplicationContext();
        }
    }

    static Token subscribe(String key, Listener listener) {
        if (key == null || listener == null) return null;
        Token token = new Token(key, listener);
        String current;
        synchronized (MetricBus.class) {
            List<WeakReference<Listener>> list = LISTENERS.get(key);
            if (list == null) {
                list = new ArrayList<WeakReference<Listener>>();
                LISTENERS.put(key, list);
            }
            list.add(token.ref);
            current = VALUES.get(key);
            ensureRunning();
        }
        if (current != null) deliverListener(listener, key, current);
        return token;
    }

    static String latest(String key) {
        synchronized (MetricBus.class) {
            String v = VALUES.get(key);
            return v == null ? "" : v;
        }
    }

    /** 服务/守护等非采样来源可直接写入；仍通过同一主线程通道分发。 */
    static void publish(String key, String value) {
        if (key == null || value == null) return;
        List<Listener> copy = new ArrayList<Listener>();
        synchronized (MetricBus.class) {
            VALUES.put(key, value);
            List<WeakReference<Listener>> list = LISTENERS.get(key);
            if (list != null) {
                Iterator<WeakReference<Listener>> it = list.iterator();
                while (it.hasNext()) {
                    Listener l = it.next().get();
                    if (l == null) it.remove();
                    else copy.add(l);
                }
            }
        }
        for (final Listener l : copy) deliverListener(l, key, value);
    }

    private static void deliverListener(final Listener listener, final String key, final String value) {
        MAIN.post(new Runnable() {
            public void run() { listener.onMetric(key, value); }
        });
    }

    private static synchronized void ensureRunning() {
        if (future != null || app == null) return;
        executor = Executors.newSingleThreadScheduledExecutor(new java.util.concurrent.ThreadFactory() {
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "metric-bus");
                t.setDaemon(true);
                return t;
            }
        });
        future = executor.scheduleWithFixedDelay(new Runnable() {
            public void run() {
                Context c;
                synchronized (MetricBus.class) { c = app; }
                if (c == null) return;
                try {
                    boolean wantGpu = hasLiveListener(GPU_FREQ) || hasLiveListener(GPU_FREQ_STATE);
                    Map<String, String> sample = DeviceMetrics.sample(c, wantGpu);
                    for (Map.Entry<String, String> e : sample.entrySet()) publish(e.getKey(), e.getValue());
                } catch (Throwable ignored) {}
            }
        }, 0L, SAMPLE_MS, TimeUnit.MILLISECONDS);
    }

    private static synchronized void remove(String key, WeakReference<Listener> ref) {
        List<WeakReference<Listener>> list = LISTENERS.get(key);
        if (list != null) {
            Iterator<WeakReference<Listener>> it = list.iterator();
            while (it.hasNext()) {
                WeakReference<Listener> r = it.next();
                if (r == ref || r.get() == null) it.remove();
            }
            if (list.isEmpty()) LISTENERS.remove(key);
        }
        boolean any = false;
        for (List<WeakReference<Listener>> values : LISTENERS.values()) {
            if (!values.isEmpty()) { any = true; break; }
        }
        if (!any) stop();
    }

    private static void stop() {
        if (future != null) { future.cancel(false); future = null; }
        if (executor != null) { executor.shutdownNow(); executor = null; }
    }

    private static synchronized boolean hasLiveListener(String key) {
        List<WeakReference<Listener>> list = LISTENERS.get(key);
        if (list == null) return false;
        for (WeakReference<Listener> r : list) if (r != null && r.get() != null) return true;
        return false;
    }

    /** 测试/诊断：清空监听，采样线程在下一轮空闲后自动退出。 */
    static void shutdown() {
        synchronized (MetricBus.class) {
            LISTENERS.clear();
            stop();
        }
    }
}
