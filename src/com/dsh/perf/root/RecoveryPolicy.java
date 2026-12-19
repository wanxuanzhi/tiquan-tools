package com.dsh.perf.root;

/**
 * rootd 自动重启用的退避/次数上限策略（纯 JVM，可持久化 attempts/nextAttemptAt）。
 *
 * <p>只有连续失败才退避，成功一次就清零；达到 maxAttempts 后停止自动尝试，直到上层
 * 观察到 rootd 恢复或用户重新进入流程。这样不会出现后台反复重启 rootd 的循环。</p>
 */
public final class RecoveryPolicy {
    private final int maxAttempts;
    private final long baseDelayMs;
    private final long maxDelayMs;
    private int attempts;
    private long nextAttemptAt;

    public RecoveryPolicy(int maxAttempts, long baseDelayMs, long maxDelayMs) {
        this.maxAttempts = Math.max(1, maxAttempts);
        this.baseDelayMs = Math.max(1L, baseDelayMs);
        this.maxDelayMs = Math.max(this.baseDelayMs, maxDelayMs);
    }

    /** 第 failures 次失败后的等待时间：base * 2^(failures-1)，封顶 maxDelay。 */
    public static long delayFor(int failures, long baseDelayMs, long maxDelayMs) {
        long base = Math.max(1L, baseDelayMs);
        long cap = Math.max(base, maxDelayMs);
        int n = Math.max(1, failures);
        long delay = base;
        for (int i = 1; i < n && delay < cap; i++) {
            if (delay > cap / 2) {
                delay = cap;
                break;
            }
            delay *= 2;
        }
        return Math.min(delay, cap);
    }

    public boolean canAttempt(long now) {
        return attempts < maxAttempts && now >= nextAttemptAt;
    }

    /** 记录一次失败，返回本次失败后的等待时间。 */
    public long recordFailure(long now) {
        attempts++;
        long delay = delayFor(attempts, baseDelayMs, maxDelayMs);
        nextAttemptAt = now + delay;
        return delay;
    }

    public void recordSuccess() {
        attempts = 0;
        nextAttemptAt = 0L;
    }

    /** 从持久化设置恢复；非法值会被夹到安全范围。 */
    public void restore(int attempts, long nextAttemptAt) {
        this.attempts = Math.max(0, Math.min(maxAttempts, attempts));
        this.nextAttemptAt = Math.max(0L, nextAttemptAt);
    }

    public int attempts() {
        return attempts;
    }

    public long nextAttemptAt() {
        return nextAttemptAt;
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    public long baseDelayMs() {
        return baseDelayMs;
    }

    public long maxDelayMs() {
        return maxDelayMs;
    }
}
