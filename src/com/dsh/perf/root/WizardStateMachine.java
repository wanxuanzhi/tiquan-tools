package com.dsh.perf.root;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 引导向导的流程编排器（orchestrator），不是安全边界。
 *
 * <p>它只做四件事：按固定顺序推进状态、给每一步套上超时与重试、
 * 在成功或失败后调用清理回调、把过程通知给观察者。真正的探测、准备、快照、注入、
 * 校验、授权动作全部由调用方传入的 {@link Step} 回调执行；本类自身不执行 shell、
 * 不申请 Root、不读写文件、不联网，也不做任何权限或危险操作判断。那些限制必须在
 * {@link Step} 实现与调用方完成，不能依赖本类。</p>
 *
 * <p>每个步骤（含清理）都在独立的工作线程里执行，由本类用 Future 超时控制；
 * 工作线程是守护线程，run() 结束时线程池一定 shutdownNow()，不留常驻线程。
 * 步骤抛出的异常会被转换成失败结果，不会从 run() 冒出。</p>
 */
final class WizardStateMachine {

    /** 清理回调的固定超时。 */
    static final long CLEANUP_TIMEOUT_MS = 30000L;

    enum State { DETECT, PREPARE, SNAPSHOT, INJECT, VERIFY, AUTHORIZE, DONE, FAILED }

    /** 正常流程的状态顺序；DONE / FAILED 是终态，不参与步骤执行。 */
    private static final State[] FLOW = {
            State.DETECT, State.PREPARE, State.SNAPSHOT,
            State.INJECT, State.VERIFY, State.AUTHORIZE
    };

    /** timeoutMs<=0 表示不设外部超时，由步骤自己保证超时。 */
    static final class StepResult {
        final boolean ok;
        final boolean timedOut;
        final boolean cancelled;
        final String detail;   // 非 null，允许空串
        final String log;      // 非 null，允许空串

        private StepResult(boolean ok, boolean timedOut, boolean cancelled, String detail, String log) {
            this.ok = ok;
            this.timedOut = timedOut;
            this.cancelled = cancelled;
            this.detail = detail == null ? "" : detail;
            this.log = log == null ? "" : log;
        }

        static StepResult ok(String detail, String log) {
            return new StepResult(true, false, false, detail, log);
        }

        static StepResult ok(String detail) {
            return ok(detail, "");
        }

        static StepResult fail(String detail, String log) {
            return new StepResult(false, false, false, detail, log);
        }

        static StepResult fail(String detail) {
            return fail(detail, "");
        }

        static StepResult timeout(String detail) {
            return new StepResult(false, true, false, detail, "");
        }

        static StepResult cancelled(String detail) {
            return new StepResult(false, false, true, detail, "");
        }

        public boolean isOk() { return ok; }

        public boolean isTimedOut() { return timedOut; }

        public boolean isCancelled() { return cancelled; }

        public String getDetail() { return detail; }

        public String getLog() { return log; }
    }

    /** 单个步骤的策略。maxAttempts 小于 1 时按 1 处理。 */
    static final class Policy {
        final long timeoutMs;   // <= 0 表示不设外部超时，由步骤自己保证超时
        final int maxAttempts;  // >= 1
        final boolean retryable;

        Policy(long timeoutMs, int maxAttempts, boolean retryable) {
            this.timeoutMs = timeoutMs;
            this.maxAttempts = maxAttempts < 1 ? 1 : maxAttempts;
            this.retryable = retryable;
        }

        public long getTimeoutMs() { return timeoutMs; }

        public int getMaxAttempts() { return maxAttempts; }

        public boolean isRetryable() { return retryable; }
    }

    interface Step {
        StepResult run(State state, int attempt) throws Exception;
    }

    interface Cleanup {
        // success=true 时表示整条流程成功后照例进入清理；success=false 时 failedAt/失败结果非 null。
        // 实现方可以只记日志、不做危险操作。
        void run(State failedAt, StepResult failure, boolean success) throws Exception;
    }

    interface Observer {
        void onEnter(State state, int attempt);

        void onResult(State state, int attempt, StepResult result);

        void onLog(String line);

        void onStateTransition(State from, State to);
    }

    static final class Outcome {
        final State finalState;        // DONE 或 FAILED
        final State failedAt;          // 成功时为 null；失败时为具体 State（清理失败不会改写它）
        final StepResult failure;      // 步骤失败时为最后一次失败结果；成功或仅清理失败时为 null
        final boolean cleanupAttempted;
        final boolean cleanupOk;
        final String cleanupDetail;    // 非 null
        final int attempts;            // 步骤总尝试次数（不含清理）

        Outcome(State finalState, State failedAt, StepResult failure,
                boolean cleanupAttempted, boolean cleanupOk, String cleanupDetail, int attempts) {
            this.finalState = finalState;
            this.failedAt = failedAt;
            this.failure = failure;
            this.cleanupAttempted = cleanupAttempted;
            this.cleanupOk = cleanupOk;
            this.cleanupDetail = cleanupDetail == null ? "" : cleanupDetail;
            this.attempts = attempts;
        }

        public State getFinalState() { return finalState; }

        public State getFailedAt() { return failedAt; }

        public StepResult getFailure() { return failure; }

        public boolean isCleanupAttempted() { return cleanupAttempted; }

        public boolean isCleanupOk() { return cleanupOk; }

        public String getCleanupDetail() { return cleanupDetail; }

        public int getAttempts() { return attempts; }
    }

    private final Map<State, Policy> overrides;

    /** 使用默认策略。 */
    WizardStateMachine() {
        this.overrides = new EnumMap<State, Policy>(State.class);
    }

    /** 测试用：只覆盖 map 中给出的状态，其余状态仍用默认策略。 */
    WizardStateMachine(Map<State, Policy> overrides) {
        this.overrides = new EnumMap<State, Policy>(State.class);
        if (overrides != null) {
            for (Map.Entry<State, Policy> entry : overrides.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    this.overrides.put(entry.getKey(), entry.getValue());
                }
            }
        }
    }

    /**
     * 默认策略。DONE / FAILED 不定义策略，返回 null。
     * INJECT 默认不设外部超时（由引擎自身的 300 秒超时保证）且不可重试。
     */
    static Policy defaultPolicy(State state) {
        if (state == null) return null;
        switch (state) {
            case DETECT: return new Policy(20000L, 2, true);
            case PREPARE: return new Policy(30000L, 2, true);
            case SNAPSHOT: return new Policy(15000L, 2, true);
            case INJECT: return new Policy(0L, 1, false);
            case VERIFY: return new Policy(15000L, 2, true);
            case AUTHORIZE: return new Policy(15000L, 2, true);
            default: return null;
        }
    }

    /**
     * 跑完整条向导。任何步骤异常 / 超时 / 取消 / 失败都会被收敛成 Outcome，
     * 不会向外抛出（步骤的 Error 也按失败处理）。
     */
    Outcome run(final Step step, final Cleanup cleanup, final Observer observer) {
        final ExecutorService pool = Executors.newCachedThreadPool(new ThreadFactory() {
            private final AtomicInteger seq = new AtomicInteger(1);

            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "wizard-worker-" + seq.getAndIncrement());
                t.setDaemon(true);
                return t;
            }
        });
        try {
            return runWithPool(pool, step, cleanup, observer);
        } finally {
            // run() 结束（无论成功、失败还是意外）都必须关闭线程池，不留常驻线程。
            pool.shutdownNow();
        }
    }

    private Outcome runWithPool(final ExecutorService pool, final Step step,
                                final Cleanup cleanup, final Observer observer) {
        State failedAt = null;
        StepResult failure = null;
        State current = null;
        State previous = null;
        int totalAttempts = 0;

        try {
            for (State state : FLOW) {
                if (previous != null) {
                    notifyTransition(observer, previous, state);
                }
                current = state;
                Policy policy = policyFor(state);

                int attempt = 0;
                StepResult last = null;
                boolean stateOk = false;

                while (true) {
                    attempt++;
                    notifyEnter(observer, state, attempt);
                    notifyLog(observer, "enter " + state + " attempt " + attempt + "/" + policy.maxAttempts);

                    StepResult result = executeStep(pool, step, state, attempt, policy.timeoutMs, observer);
                    totalAttempts++;
                    last = result;

                    notifyResult(observer, state, attempt, result);
                    if (!result.log.isEmpty()) {
                        notifyLog(observer, result.log);
                    }

                    if (result.ok && !result.cancelled) {
                        stateOk = true;
                        break;
                    }
                    if (shouldRetry(state, policy, result, attempt)) {
                        notifyLog(observer, "retry " + state + " attempt " + (attempt + 1)
                                + "/" + policy.maxAttempts + " after: " + result.detail);
                        continue;
                    }
                    break;
                }

                if (!stateOk) {
                    failedAt = state;
                    failure = last;
                    break;
                }
                previous = state;
            }
        } catch (RuntimeException e) {
            // 编排器自身的意外错误也必须收敛为失败，保证清理照常执行。
            State at = current == null ? State.DETECT : current;
            if (failedAt == null) {
                failedAt = at;
                failure = StepResult.fail("internal error while running " + at + ": " + describe(e));
            }
            notifyLog(observer, "internal error: " + describe(e));
        }

        final boolean success = failedAt == null;

        // 无论成功还是失败都清理一次；清理异常 / 超时只记录，不改写最终状态。
        CleanupOutcome cleanupOutcome = runCleanup(pool, cleanup, failedAt, failure, success, observer);

        final State finalState = success ? State.DONE : State.FAILED;
        notifyTransition(observer, success ? State.AUTHORIZE : failedAt, finalState);
        notifyLog(observer, "finished: " + finalState + ", attempts=" + totalAttempts
                + ", cleanupOk=" + cleanupOutcome.ok + ", cleanupDetail=" + cleanupOutcome.detail);

        return new Outcome(finalState, failedAt, failure,
                cleanupOutcome.attempted, cleanupOutcome.ok, cleanupOutcome.detail, totalAttempts);
    }

    private Policy policyFor(State state) {
        Policy policy = overrides.get(state);
        if (policy == null) {
            policy = defaultPolicy(state);
        }
        if (policy == null) {
            policy = new Policy(0L, 1, false);
        }
        // INJECT 在代码里显式强制不可重试：即使 overrides 把它设成 retryable=true 也不生效。
        if (state == State.INJECT && policy.retryable) {
            return new Policy(policy.timeoutMs, policy.maxAttempts, false);
        }
        return policy;
    }

    private static boolean shouldRetry(State state, Policy policy, StepResult result, int attempt) {
        if (state == State.INJECT) return false; // 双保险，策略里也已被强制
        if (!policy.retryable) return false;
        if (result.cancelled) return false;       // 取消不重试
        if (result.ok) return false;
        return attempt < policy.maxAttempts;
    }

    private StepResult executeStep(final ExecutorService pool, final Step step,
                                   final State state, final int attempt,
                                   long timeoutMs, final Observer observer) {
        if (step == null) {
            return StepResult.fail("step handler not provided");
        }
        final Future<StepResult> future;
        try {
            future = pool.submit(new Callable<StepResult>() {
                public StepResult call() throws Exception {
                    return step.run(state, attempt);
                }
            });
        } catch (RuntimeException e) {
            return StepResult.fail("step could not start: " + describe(e));
        }

        try {
            StepResult result;
            if (timeoutMs <= 0L) {
                // 不设外部超时，由步骤自己保证超时。
                result = future.get();
            } else {
                result = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            }
            if (result == null) {
                return StepResult.fail("step returned null result");
            }
            return result;
        } catch (TimeoutException e) {
            future.cancel(true);
            String detail = "timeout after " + timeoutMs + "ms";
            notifyLog(observer, state + " attempt " + attempt + ": " + detail);
            return StepResult.timeout(detail);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            notifyLog(observer, state + " attempt " + attempt + ": interrupted");
            return StepResult.fail("interrupted while waiting for step");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            String detail = "step threw " + describe(cause);
            notifyLog(observer, state + " attempt " + attempt + ": " + detail);
            return StepResult.fail(detail);
        } catch (CancellationException e) {
            notifyLog(observer, state + " attempt " + attempt + ": cancelled");
            return StepResult.cancelled("step was cancelled");
        } catch (RuntimeException e) {
            future.cancel(true);
            String detail = "step failed internally: " + describe(e);
            notifyLog(observer, state + " attempt " + attempt + ": " + detail);
            return StepResult.fail(detail);
        }
    }

    private CleanupOutcome runCleanup(final ExecutorService pool, final Cleanup cleanup,
                                      final State failedAt, final StepResult failure,
                                      final boolean success, final Observer observer) {
        if (cleanup == null) {
            notifyLog(observer, "cleanup: skipped (no handler)");
            return new CleanupOutcome(false, false, "cleanup handler not provided");
        }
        notifyLog(observer, "cleanup: start (success=" + success
                + (failedAt != null ? ", failedAt=" + failedAt : "") + ")");
        final Future<Object> future;
        try {
            future = pool.submit(new Callable<Object>() {
                public Object call() throws Exception {
                    cleanup.run(failedAt, failure, success);
                    return null;
                }
            });
        } catch (RuntimeException e) {
            String detail = "cleanup could not start: " + describe(e);
            notifyLog(observer, "cleanup failed: " + detail);
            return new CleanupOutcome(true, false, detail);
        }

        try {
            future.get(CLEANUP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            notifyLog(observer, "cleanup: ok");
            return new CleanupOutcome(true, true, "cleanup ok");
        } catch (TimeoutException e) {
            future.cancel(true);
            String detail = "cleanup timeout after " + CLEANUP_TIMEOUT_MS + "ms";
            notifyLog(observer, "cleanup failed: " + detail);
            return new CleanupOutcome(true, false, detail);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            String detail = "cleanup interrupted";
            notifyLog(observer, "cleanup failed: " + detail);
            return new CleanupOutcome(true, false, detail);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            String detail = "cleanup failed: " + describe(cause);
            notifyLog(observer, detail);
            return new CleanupOutcome(true, false, detail);
        } catch (CancellationException e) {
            String detail = "cleanup was cancelled";
            notifyLog(observer, "cleanup failed: " + detail);
            return new CleanupOutcome(true, false, detail);
        } catch (RuntimeException e) {
            String detail = "cleanup failed: " + describe(e);
            notifyLog(observer, detail);
            return new CleanupOutcome(true, false, detail);
        }
    }

    /** 观察者回调异常不改变流程；Observer 为 null 时静默。 */
    private static void notifyEnter(Observer observer, State state, int attempt) {
        if (observer == null) return;
        try {
            observer.onEnter(state, attempt);
        } catch (RuntimeException ignored) {
            // 观察者自身的问题不影响状态机。
        }
    }

    private static void notifyResult(Observer observer, State state, int attempt, StepResult result) {
        if (observer == null) return;
        try {
            observer.onResult(state, attempt, result);
        } catch (RuntimeException ignored) {
            // 同上。
        }
    }

    private static void notifyLog(Observer observer, String line) {
        if (observer == null) return;
        try {
            observer.onLog(line == null ? "" : line);
        } catch (RuntimeException ignored) {
            // 同上。
        }
    }

    private static void notifyTransition(Observer observer, State from, State to) {
        if (observer == null) return;
        try {
            observer.onStateTransition(from, to);
        } catch (RuntimeException ignored) {
            // 同上。
        }
    }

    private static String describe(Throwable t) {
        if (t == null) return "unknown error";
        String message = t.getMessage();
        String name = t.getClass().getSimpleName();
        if (message == null || message.isEmpty()) return name;
        return name + ": " + message;
    }

    private static final class CleanupOutcome {
        final boolean attempted;
        final boolean ok;
        final String detail;

        CleanupOutcome(boolean attempted, boolean ok, String detail) {
            this.attempted = attempted;
            this.ok = ok;
            this.detail = detail == null ? "" : detail;
        }
    }
}
