package com.dsh.perf.root;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GPU 频率的纯 Java 解析、缓存与显示状态机。文件/命令读取在 GpuClockSampler 中完成；
 * 这里不依赖 Android，方便对单位换算、0=空闲、失败缓存和 3 次失败门限做纯 JVM 回归。
 */
final class GpuClockPolicy {
    static final int FAIL_LIMIT = 3;

    static final String REASON_NONE = "";
    static final String REASON_NO_NODE = "no_node";
    static final String REASON_PERMISSION = "permission";
    static final String REASON_SELINUX = "selinux";
    static final String REASON_UNAUTHORIZED = "unauthorized";
    static final String REASON_TIMEOUT = "timeout";
    static final String REASON_EMPTY = "empty";
    static final String REASON_UNKNOWN = "unknown";

    // GPU 当前频率不会超过 100 GHz；用于拒绝明显误读的文本。
    private static final long MAX_PLAUSIBLE_MHZ = 100000L;
    private static final Pattern NUMBER = Pattern.compile(
            "([0-9]+(?:\\.[0-9]+)?)\\s*(ghz|mhz|khz|hz)?", Pattern.CASE_INSENSITIVE);

    private long lastMhz = -1L;
    private long lastSuccessAt = 0L;
    private String lastPath = "";
    private boolean lastFromRoot = false;
    private int failStreak = 0;
    private String lastReason = REASON_NONE;
    private long lastAttemptAt = 0L;
    private boolean useGhz = false;

    void reset() {
        lastMhz = -1L;
        lastSuccessAt = 0L;
        lastPath = "";
        lastFromRoot = false;
        failStreak = 0;
        lastReason = REASON_NONE;
        lastAttemptAt = 0L;
        useGhz = false;
    }

    /** 接受一次成功读数。0 是合法的空闲值，不是失败。 */
    void accept(long mhz, String path, boolean fromRoot, long now) {
        if (mhz < 0 || mhz > MAX_PLAUSIBLE_MHZ) return;
        if (lastMhz < 0L) {
            useGhz = mhz >= 1000L;
        } else if (mhz >= 1020L) {
            useGhz = true;
        } else if (mhz < 980L) {
            useGhz = false;
        }
        lastMhz = mhz;
        lastSuccessAt = now;
        lastPath = path == null ? "" : path;
        lastFromRoot = fromRoot;
        failStreak = 0;
        lastReason = REASON_NONE;
        lastAttemptAt = now;
    }

    void fail(String reason, long now) {
        failStreak++;
        lastReason = reason == null || reason.length() == 0 ? REASON_UNKNOWN : reason;
        lastAttemptAt = now;
    }

    boolean hasValid() {
        return lastMhz >= 0L;
    }

    long lastMhz() {
        return lastMhz;
    }

    String lastPath() {
        return lastPath;
    }

    int failStreak() {
        return failStreak;
    }

    String lastReason() {
        return lastReason;
    }

    /**
     * 解析 sysfs / vendor 文本。优先使用数值后的明确单位；没有单位时按数量级判断
     * （Hz / kHz / MHz）。返回 MHz；无法解析返回 -1，0 表示空闲。
     */
    static long parseMhz(String raw) {
        if (raw == null) return -1L;
        String text = raw.trim();
        if (text.length() == 0) return -1L;
        Matcher m = NUMBER.matcher(text);
        boolean sawZero = false;
        while (m.find()) {
            final double value;
            try {
                value = Double.parseDouble(m.group(1));
            } catch (Throwable ignored) {
                continue;
            }
            if (value <= 0d) {
                sawZero = true;
                continue;
            }
            String unit = m.group(2);
            long mhz = toMhz(value, unit);
            if (mhz >= 0L) return mhz;
        }
        return sawZero ? 0L : -1L;
    }

    private static long toMhz(double value, String unit) {
        double mhz;
        if (unit == null || unit.length() == 0) {
            if (value >= 10000000d) mhz = value / 1000000d;       // Hz
            else if (value >= 10000d) mhz = value / 1000d;         // kHz
            else mhz = value;                                      // MHz
        } else if ("ghz".equalsIgnoreCase(unit)) {
            mhz = value * 1000d;
        } else if ("mhz".equalsIgnoreCase(unit)) {
            mhz = value;
        } else if ("khz".equalsIgnoreCase(unit)) {
            mhz = value / 1000d;
        } else {
            mhz = value / 1000000d;                                // Hz
        }
        long rounded = Math.round(mhz);
        if (rounded < 0L || rounded > MAX_PLAUSIBLE_MHZ) return -1L;
        return rounded;
    }

    static String reasonLabel(String code, boolean en) {
        if (REASON_NO_NODE.equals(code)) return en ? "no node" : "无节点";
        if (REASON_PERMISSION.equals(code)) return en ? "permission denied" : "权限不足";
        if (REASON_SELINUX.equals(code)) return en ? "SELinux denied" : "SELinux 拒绝";
        if (REASON_UNAUTHORIZED.equals(code)) return en ? "unauthorized" : "未授权";
        if (REASON_TIMEOUT.equals(code)) return en ? "timeout" : "读取超时";
        if (REASON_EMPTY.equals(code)) return en ? "no reading" : "无有效读数";
        if (REASON_UNKNOWN.equals(code)) return en ? "read failed" : "读取失败";
        return "";
    }

    Snapshot snapshot(long now, boolean en) {
        boolean unavailable = failStreak >= FAIL_LIMIT;
        boolean cached = !unavailable && failStreak > 0 && lastMhz >= 0L;
        boolean probing = !unavailable && lastMhz < 0L;
        String label;
        String badge = "";
        if (unavailable) {
            label = en ? "Unavailable" : "不可用";
            badge = reasonLabel(lastReason, en);
            if (badge.length() == 0) badge = en ? "read failed" : "读取失败";
        } else if (probing) {
            label = en ? "Reading…" : "读取中";
        } else {
            String freq;
            if (lastMhz == 0L) {
                // 空闲时不显示 0 MHz 读数，只保留“空闲”角标；真实读数仍保存在 lastMhz 供诊断。
                freq = "—";
                badge = en ? "idle" : "空闲";
            } else if (useGhz) {
                freq = String.format(Locale.US, "%.2f GHz", lastMhz / 1000d);
            } else {
                freq = lastMhz + " MHz";
            }
            label = freq;
            if (cached) badge = en ? "cached" : "缓存";
        }
        String state;
        if (unavailable) state = en ? "unavailable" : "不可用";
        else if (probing) state = en ? "reading" : "读取中";
        else if (cached) state = en ? "cached" : "缓存";
        else state = en ? "live" : "实时";
        return new Snapshot(lastMhz, lastSuccessAt, lastPath, lastFromRoot, failStreak,
                lastReason, lastAttemptAt, label, badge, state, unavailable, cached, probing);
    }

    static final class Snapshot {
        final long mhz;
        final long lastSuccessAt;
        final String path;
        final boolean fromRoot;
        final int failStreak;
        final String reason;
        final long lastAttemptAt;
        final String value;
        final String badge;
        final String state;
        final boolean unavailable;
        final boolean cached;
        final boolean probing;

        Snapshot(long mhz, long lastSuccessAt, String path, boolean fromRoot, int failStreak,
                 String reason, long lastAttemptAt, String value, String badge, String state,
                 boolean unavailable, boolean cached, boolean probing) {
            this.mhz = mhz;
            this.lastSuccessAt = lastSuccessAt;
            this.path = path == null ? "" : path;
            this.fromRoot = fromRoot;
            this.failStreak = failStreak;
            this.reason = reason == null ? "" : reason;
            this.lastAttemptAt = lastAttemptAt;
            this.value = value;
            this.badge = badge == null ? "" : badge;
            this.state = state;
            this.unavailable = unavailable;
            this.cached = cached;
            this.probing = probing;
        }
    }
}
