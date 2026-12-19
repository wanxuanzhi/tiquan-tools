package com.dsh.perf.root;

/** 限时会话的时间计算（纯 Java，便于主机测试）。 */
final class SessionWindow {
    static final int MIN_MINUTES = 5;
    static final int MAX_MINUTES = 240;

    private SessionWindow() {}

    static int clampMinutes(int minutes) {
        if (minutes < MIN_MINUTES) return MIN_MINUTES;
        if (minutes > MAX_MINUTES) return MAX_MINUTES;
        return minutes;
    }

    static long deadline(long nowMs, int minutes) {
        return nowMs + clampMinutes(minutes) * 60000L;
    }

    static boolean active(long deadlineMs, long nowMs) {
        return deadlineMs > 0L && nowMs < deadlineMs;
    }

    /** 返回“X 分 YY 秒”“已到期”或“未设置”。 */
    static String remainingText(long deadlineMs, long nowMs) {
        if (deadlineMs <= 0L) return "未设置";
        long ms = deadlineMs - nowMs;
        if (ms <= 0L) return "已到期";
        long sec = (ms + 999L) / 1000L;
        long min = sec / 60L;
        long s = sec % 60L;
        return min + " 分 " + (s < 10 ? "0" : "") + s + " 秒";
    }
}
