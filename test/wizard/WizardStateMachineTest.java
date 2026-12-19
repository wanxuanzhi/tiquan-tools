package com.dsh.perf.root;

import com.dsh.perf.root.WizardStateMachine.Cleanup;
import com.dsh.perf.root.WizardStateMachine.Observer;
import com.dsh.perf.root.WizardStateMachine.Outcome;
import com.dsh.perf.root.WizardStateMachine.Policy;
import com.dsh.perf.root.WizardStateMachine.State;
import com.dsh.perf.root.WizardStateMachine.Step;
import com.dsh.perf.root.WizardStateMachine.StepResult;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static com.dsh.perf.root.WizardStateMachine.State.AUTHORIZE;
import static com.dsh.perf.root.WizardStateMachine.State.DETECT;
import static com.dsh.perf.root.WizardStateMachine.State.DONE;
import static com.dsh.perf.root.WizardStateMachine.State.FAILED;
import static com.dsh.perf.root.WizardStateMachine.State.INJECT;
import static com.dsh.perf.root.WizardStateMachine.State.PREPARE;
import static com.dsh.perf.root.WizardStateMachine.State.SNAPSHOT;
import static com.dsh.perf.root.WizardStateMachine.State.VERIFY;

/**
 * WizardStateMachine 纯 JVM 测试：不依赖 Android、不联网。
 * 直接运行 main，打印通过项数；失败抛 AssertionError。
 */
public final class WizardStateMachineTest {

    private static int passed = 0;

    public static void main(String[] args) throws Exception {
        testNormalPath();
        testSnapshotFailure();
        testTimeoutRetry();
        testInjectNeverRetries();
        testRetryExhausted();
        testExceptionIsConverted();
        testCleanupFailureDoesNotOverrideResult();
        testNoExternalTimeoutWhenTimeoutNotPositive();
        testDefaultPolicies();
        testNullObserver();
        testCancelledDoesNotRetry();
        testWorkerPoolIsShutDown();
        System.out.println("WizardStateMachineTest 通过 " + passed + " 项");
    }

    // ------------------------------------------------------------------ 测试用例

    private static void testNormalPath() {
        StepScript step = new StepScript();
        CleanupProbe cleanup = new CleanupProbe();
        Recorder observer = new Recorder();

        Outcome outcome = new WizardStateMachine().run(step, cleanup, observer);

        eq(Arrays.asList(DETECT, PREPARE, SNAPSHOT, INJECT, VERIFY, AUTHORIZE), step.calls,
                "正常流程的状态顺序");
        eq(Arrays.asList(1, 1, 1, 1, 1, 1), step.attempts, "每个状态第一次即成功");
        eq(6, outcome.attempts, "总尝试次数");
        eq(DONE, outcome.finalState, "最终状态");
        eq(null, outcome.failedAt, "成功时 failedAt");
        eq(null, outcome.failure, "成功时 failure");
        check(outcome.cleanupAttempted, "成功路径必须调用清理");
        check(outcome.cleanupOk, "成功路径清理应成功");
        check(outcome.cleanupDetail != null, "cleanupDetail 必须非 null");

        eq(1, cleanup.calls, "清理调用次数");
        check(cleanup.success, "成功路径清理 success=true");
        eq(null, cleanup.failedAt, "成功路径清理 failedAt 为 null");
        eq(null, cleanup.failure, "成功路径清理 failure 为 null");

        eq(Arrays.asList("DETECT->PREPARE", "PREPARE->SNAPSHOT", "SNAPSHOT->INJECT",
                        "INJECT->VERIFY", "VERIFY->AUTHORIZE", "AUTHORIZE->DONE"),
                observer.transitions, "状态切换通知");
        eq(6, observer.entered.size(), "onEnter 次数");
        eq(6, observer.results.size(), "onResult 次数");
        eq(Arrays.asList(1, 1, 1, 1, 1, 1), observer.enteredAttempts, "onEnter attempt 从 1 开始");
        for (StepResult r : observer.results) {
            check(r.ok, "正常路径所有结果都应成功");
        }
        pass("正常路径");
    }

    private static void testSnapshotFailure() {
        StepScript step = new StepScript().on(SNAPSHOT,
                new Action() {
                    public StepResult run(int attempt) {
                        return StepResult.fail("snapshot failed", "snapshot log line");
                    }
                });
        CleanupProbe cleanup = new CleanupProbe();
        Recorder observer = new Recorder();

        Outcome outcome = new WizardStateMachine().run(step, cleanup, observer);

        eq(Arrays.asList(DETECT, PREPARE, SNAPSHOT, SNAPSHOT), step.calls,
                "SNAPSHOT 重试一次后停止，不进入 INJECT");
        eq(2, step.count(SNAPSHOT), "SNAPSHOT 默认 2 次尝试");
        eq(0, step.count(INJECT), "SNAPSHOT 失败后不应进入 INJECT");
        eq(4, outcome.attempts, "总尝试次数");
        eq(FAILED, outcome.finalState, "最终状态");
        eq(SNAPSHOT, outcome.failedAt, "failedAt");
        check(outcome.failure != null && !outcome.failure.ok, "failure 应为失败结果");
        eq("snapshot failed", outcome.failure.detail, "failure.detail");

        eq(1, cleanup.calls, "清理调用一次");
        check(!cleanup.success, "失败路径清理 success=false");
        eq(SNAPSHOT, cleanup.failedAt, "清理收到 failedAt");
        check(cleanup.failure == outcome.failure, "清理收到的失败结果与 Outcome 一致");
        check(observer.hasLogContaining("snapshot log line"), "步骤日志应转发给 observer");
        check(observer.hasLogContaining("retry SNAPSHOT"), "重试应有日志通知");
        eq(Arrays.asList("DETECT->PREPARE", "PREPARE->SNAPSHOT", "SNAPSHOT->FAILED"),
                observer.transitions, "失败路径的状态切换");
        pass("SNAPSHOT 失败");
    }

    private static void testTimeoutRetry() {
        Map<State, Policy> overrides = new EnumMap<State, Policy>(State.class);
        overrides.put(VERIFY, new Policy(50L, 2, true));
        StepScript step = new StepScript().on(VERIFY, new Action() {
            public StepResult run(int attempt) throws Exception {
                if (attempt == 1) {
                    Thread.sleep(200L);
                    return StepResult.ok("late", "");
                }
                return StepResult.ok("verify ok", "");
            }
        });
        CleanupProbe cleanup = new CleanupProbe();
        Recorder observer = new Recorder();

        long startNanos = System.nanoTime();
        Outcome outcome = new WizardStateMachine(overrides).run(step, cleanup, observer);
        long elapsedMs = (System.nanoTime() - startNanos) / 1000000L;

        eq(DONE, outcome.finalState, "超时后重试成功，最终 DONE");
        eq(7, outcome.attempts, "总尝试次数 = 6 个步骤 + 1 次 VERIFY 重试");
        eq(2, step.count(VERIFY), "VERIFY 尝试次数");
        eq(Arrays.asList(1, 2), attemptsOf(step, VERIFY), "VERIFY attempt 1、2");

        StepResult first = observer.resultFor(VERIFY, 1);
        check(first != null && first.timedOut && !first.ok, "observer 应收到第一次超时结果");
        StepResult second = observer.resultFor(VERIFY, 2);
        check(second != null && second.ok, "observer 应收到第二次成功结果");
        check(observer.hasLogContaining("timeout"), "超时应有日志通知");
        check(observer.hasLogContaining("retry VERIFY"), "重试应有日志通知");
        check(elapsedMs < 2000L, "测试等待时长应合理，实际 " + elapsedMs + "ms");
        check(cleanup.calls == 1 && cleanup.success, "重试成功后照常清理且 success=true");
        check(observer.transitions.size() == 6, "重试不产生状态切换通知");
        pass("超时重试");
    }

    private static void testInjectNeverRetries() {
        Map<State, Policy> overrides = new EnumMap<State, Policy>(State.class);
        // 故意把 INJECT 设成可重试、3 次，验证代码里仍然强制不可重试。
        overrides.put(INJECT, new Policy(1000L, 3, true));
        StepScript step = new StepScript().on(INJECT, new Action() {
            public StepResult run(int attempt) {
                return StepResult.fail("inject failed", "");
            }
        });
        CleanupProbe cleanup = new CleanupProbe();
        Recorder observer = new Recorder();

        Outcome outcome = new WizardStateMachine(overrides).run(step, cleanup, observer);

        eq(1, step.count(INJECT), "INJECT 只能被调用一次");
        eq(Arrays.asList(DETECT, PREPARE, SNAPSHOT, INJECT), step.calls, "失败后直接结束");
        eq(4, outcome.attempts, "总尝试次数");
        eq(FAILED, outcome.finalState, "最终 FAILED");
        eq(INJECT, outcome.failedAt, "failedAt=INJECT");
        check(!observer.hasLogContaining("retry INJECT"), "INJECT 不应出现重试日志");
        eq(1, cleanup.calls, "清理调用一次");
        check(!cleanup.success, "失败路径清理 success=false");
        eq(INJECT, cleanup.failedAt, "清理收到 INJECT");
        pass("INJECT 失败不重试");
    }

    private static void testRetryExhausted() {
        Map<State, Policy> overrides = new EnumMap<State, Policy>(State.class);
        overrides.put(PREPARE, new Policy(1000L, 3, true));
        StepScript step = new StepScript().on(PREPARE, new Action() {
            public StepResult run(int attempt) {
                return StepResult.fail("prepare failed", "");
            }
        });
        CleanupProbe cleanup = new CleanupProbe();
        Recorder observer = new Recorder();

        Outcome outcome = new WizardStateMachine(overrides).run(step, cleanup, observer);

        eq(3, step.count(PREPARE), "PREPARE 连续失败 maxAttempts 次");
        eq(Arrays.asList(DETECT, PREPARE, PREPARE, PREPARE), step.calls, "尝试顺序");
        eq(Arrays.asList(1, 2, 3), attemptsOf(step, PREPARE), "PREPARE attempt 1、2、3");
        eq(4, outcome.attempts, "总尝试次数 = DETECT 1 + PREPARE 3");
        eq(FAILED, outcome.finalState, "重试耗尽最终 FAILED");
        eq(PREPARE, outcome.failedAt, "failedAt=PREPARE");
        check(outcome.failure != null && "prepare failed".equals(outcome.failure.detail),
                "failure 保留最后一次失败结果");
        eq(3, observer.countEntered(PREPARE), "onEnter 每次尝试都调用");
        eq(3, observer.countResultsFor(PREPARE), "onResult 每次尝试都调用");
        eq(Arrays.asList("DETECT->PREPARE", "PREPARE->FAILED"), observer.transitions,
                "重试耗尽的状态切换");
        check(cleanup.calls == 1 && !cleanup.success, "清理调用一次且 success=false");
        eq(PREPARE, cleanup.failedAt, "清理收到 PREPARE");
        check(cleanup.failure == outcome.failure, "清理收到最后一次失败结果");
        pass("重试耗尽");
    }

    private static void testExceptionIsConverted() {
        StepScript step = new StepScript().on(INJECT, new Action() {
            public StepResult run(int attempt) {
                throw new IllegalStateException("boom");
            }
        });
        CleanupProbe cleanup = new CleanupProbe();
        Recorder observer = new Recorder();

        Outcome outcome;
        try {
            outcome = new WizardStateMachine().run(step, cleanup, observer);
        } catch (Throwable t) {
            throw new AssertionError("步骤抛异常时 run() 不应向外抛出，实际抛出: " + t);
        }

        eq(FAILED, outcome.finalState, "异常转为 FAILED");
        eq(INJECT, outcome.failedAt, "failedAt=INJECT");
        check(outcome.failure != null && !outcome.failure.ok, "failure 非 null 且失败");
        check(outcome.failure.detail.contains("boom"),
                "failure.detail 应包含异常信息，实际: " + outcome.failure.detail);
        eq(1, step.count(INJECT), "INJECT 异常后不重试");
        eq(1, cleanup.calls, "异常后仍要清理");
        check(!cleanup.success, "清理 success=false");
        check(cleanup.failure == outcome.failure, "清理收到失败结果");
        check(observer.hasLogContaining("boom"), "异常应通知 observer 日志");
        pass("步骤抛异常");
    }

    private static void testCleanupFailureDoesNotOverrideResult() {
        Cleanup throwing = new Cleanup() {
            public void run(State failedAt, StepResult failure, boolean success) {
                throw new IllegalStateException("cleanup boom");
            }
        };

        // success 路径：清理抛异常，仍 DONE。
        StepScript okStep = new StepScript();
        Recorder okObserver = new Recorder();
        Outcome okOutcome = new WizardStateMachine().run(okStep, throwing, okObserver);
        eq(DONE, okOutcome.finalState, "清理异常不改变 DONE");
        eq(null, okOutcome.failedAt, "成功路径清理异常时 failedAt 仍为 null");
        eq(null, okOutcome.failure, "成功路径清理异常时 failure 仍为 null");
        check(okOutcome.cleanupAttempted, "清理已尝试");
        check(!okOutcome.cleanupOk, "清理失败 cleanupOk=false");
        check(okOutcome.cleanupDetail != null && okOutcome.cleanupDetail.contains("boom"),
                "cleanupDetail 应包含异常信息，实际: " + okOutcome.cleanupDetail);
        eq(6, okOutcome.attempts, "清理异常不影响步骤尝试次数");
        check(okObserver.hasLogContaining("cleanup failed"), "清理失败应有日志通知");
        check(okObserver.transitions.get(okObserver.transitions.size() - 1).equals("AUTHORIZE->DONE"),
                "成功路径最终通知 AUTHORIZE->DONE");

        // 失败路径：清理也抛异常，仍 FAILED，failedAt 保留原失败步骤。
        StepScript failStep = new StepScript().on(SNAPSHOT, new Action() {
            public StepResult run(int attempt) {
                return StepResult.fail("snap fail", "");
            }
        });
        Recorder failObserver = new Recorder();
        Outcome failOutcome = new WizardStateMachine().run(failStep, throwing, failObserver);
        eq(FAILED, failOutcome.finalState, "失败路径清理异常仍 FAILED");
        eq(SNAPSHOT, failOutcome.failedAt, "failedAt 保留 SNAPSHOT");
        check(failOutcome.failure != null && "snap fail".equals(failOutcome.failure.detail),
                "failure 保留原步骤失败结果");
        check(failOutcome.cleanupAttempted, "清理已尝试");
        check(!failOutcome.cleanupOk, "清理失败 cleanupOk=false");
        check(failOutcome.cleanupDetail != null && failOutcome.cleanupDetail.contains("boom"),
                "cleanupDetail 应包含异常信息");
        check(failObserver.hasLogContaining("cleanup failed"), "清理失败应有日志通知");
        pass("清理抛异常");
    }

    private static void testNoExternalTimeoutWhenTimeoutNotPositive() {
        // timeoutMs=0：不设外部超时，步骤自己睡 80ms 仍应成功。
        Map<State, Policy> overrides = new EnumMap<State, Policy>(State.class);
        overrides.put(PREPARE, new Policy(0L, 1, true));
        StepScript step = new StepScript().on(PREPARE, new Action() {
            public StepResult run(int attempt) throws Exception {
                Thread.sleep(80L);
                return StepResult.ok("prepare ok", "");
            }
        });
        Recorder observer = new Recorder();

        long startNanos = System.nanoTime();
        Outcome outcome = new WizardStateMachine(overrides).run(step, new CleanupProbe(), observer);
        long elapsedMs = (System.nanoTime() - startNanos) / 1000000L;

        eq(DONE, outcome.finalState, "timeoutMs=0 时不设外部超时，最终 DONE");
        eq(1, step.count(PREPARE), "PREPARE 只尝试一次");
        check(elapsedMs >= 60L, "步骤确实被等待了，实际 " + elapsedMs + "ms");
        check(elapsedMs < 2000L, "等待时长应合理，实际 " + elapsedMs + "ms");
        check(!observer.hasTimedOutResult(PREPARE), "不应产生超时结果");

        // 负值同样按“不设外部超时”处理。
        Map<State, Policy> negative = new EnumMap<State, Policy>(State.class);
        negative.put(VERIFY, new Policy(-5L, 1, true));
        StepScript step2 = new StepScript().on(VERIFY, new Action() {
            public StepResult run(int attempt) throws Exception {
                Thread.sleep(30L);
                return StepResult.ok("verify ok", "");
            }
        });
        Recorder observer2 = new Recorder();
        Outcome outcome2 = new WizardStateMachine(negative).run(step2, new CleanupProbe(), observer2);
        eq(DONE, outcome2.finalState, "timeoutMs<0 时不设外部超时，最终 DONE");
        check(!observer2.hasTimedOutResult(VERIFY), "负超时不应产生超时结果");
        pass("timeoutMs<=0 不设外部超时");
    }

    private static void testDefaultPolicies() {
        Policy detect = WizardStateMachine.defaultPolicy(DETECT);
        check(detect != null && detect.timeoutMs == 20000L && detect.maxAttempts == 2 && detect.retryable,
                "DETECT 默认 20s/2 次/可重试");
        Policy prepare = WizardStateMachine.defaultPolicy(PREPARE);
        check(prepare != null && prepare.timeoutMs == 30000L && prepare.maxAttempts == 2 && prepare.retryable,
                "PREPARE 默认 30s/2 次/可重试");
        Policy snapshot = WizardStateMachine.defaultPolicy(SNAPSHOT);
        check(snapshot != null && snapshot.timeoutMs == 15000L && snapshot.maxAttempts == 2 && snapshot.retryable,
                "SNAPSHOT 默认 15s/2 次/可重试");
        Policy verify = WizardStateMachine.defaultPolicy(VERIFY);
        check(verify != null && verify.timeoutMs == 15000L && verify.maxAttempts == 2 && verify.retryable,
                "VERIFY 默认 15s/2 次/可重试");
        Policy authorize = WizardStateMachine.defaultPolicy(AUTHORIZE);
        check(authorize != null && authorize.timeoutMs == 15000L && authorize.maxAttempts == 2 && authorize.retryable,
                "AUTHORIZE 默认 15s/2 次/可重试");

        Policy inject = WizardStateMachine.defaultPolicy(INJECT);
        check(inject != null && inject.timeoutMs == 0L && inject.maxAttempts == 1 && !inject.retryable,
                "INJECT 默认不设外部超时/1 次/不可重试");

        eq(null, WizardStateMachine.defaultPolicy(DONE), "DONE 不定义策略");
        eq(null, WizardStateMachine.defaultPolicy(FAILED), "FAILED 不定义策略");
        eq(30000L, WizardStateMachine.CLEANUP_TIMEOUT_MS, "清理超时固定 30s");
        eq(1, new Policy(1000L, 0, true).maxAttempts, "maxAttempts 小于 1 时按 1 处理");

        // 可执行状态都应有默认策略，终态没有。
        State[] executable = {DETECT, PREPARE, SNAPSHOT, INJECT, VERIFY, AUTHORIZE};
        for (State state : executable) {
            check(WizardStateMachine.defaultPolicy(state) != null, state + " 应有默认策略");
        }
        check(WizardStateMachine.defaultPolicy(DONE) == null, "DONE 无默认策略");
        check(WizardStateMachine.defaultPolicy(FAILED) == null, "FAILED 无默认策略");
        pass("默认策略");
    }

    private static void testNullObserver() {
        Outcome okOutcome = new WizardStateMachine().run(new StepScript(), new CleanupProbe(), null);
        eq(DONE, okOutcome.finalState, "Observer=null 正常路径不 NPE");
        eq(6, okOutcome.attempts, "Observer=null 尝试次数正确");

        StepScript failStep = new StepScript().on(SNAPSHOT, new Action() {
            public StepResult run(int attempt) {
                return StepResult.fail("snap fail", "");
            }
        });
        Outcome failOutcome = new WizardStateMachine().run(failStep, new CleanupProbe(), null);
        eq(FAILED, failOutcome.finalState, "Observer=null 失败路径不 NPE");
        eq(SNAPSHOT, failOutcome.failedAt, "Observer=null failedAt 正确");
        pass("Observer 为 null");
    }

    private static void testCancelledDoesNotRetry() {
        Map<State, Policy> overrides = new EnumMap<State, Policy>(State.class);
        overrides.put(VERIFY, new Policy(1000L, 3, true));
        StepScript step = new StepScript().on(VERIFY, new Action() {
            public StepResult run(int attempt) {
                return StepResult.cancelled("user cancelled");
            }
        });
        CleanupProbe cleanup = new CleanupProbe();
        Recorder observer = new Recorder();

        Outcome outcome = new WizardStateMachine(overrides).run(step, cleanup, observer);

        eq(1, step.count(VERIFY), "取消后不重试");
        eq(5, outcome.attempts, "总尝试次数 = DETECT/PREPARE/SNAPSHOT/INJECT/VERIFY 各 1 次");
        eq(FAILED, outcome.finalState, "取消最终 FAILED");
        eq(VERIFY, outcome.failedAt, "failedAt=VERIFY");
        check(outcome.failure != null && outcome.failure.cancelled && !outcome.failure.ok,
                "failure 保留取消结果");
        check(!observer.hasLogContaining("retry VERIFY"), "取消不应有重试日志");
        check(cleanup.calls == 1 && !cleanup.success, "取消后仍要清理");
        pass("取消不重试");
    }

    private static void testWorkerPoolIsShutDown() throws Exception {
        new WizardStateMachine().run(new StepScript(), new CleanupProbe(), null);

        long deadline = System.currentTimeMillis() + 2000L;
        while (hasWizardWorkerAlive() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L);
        }
        check(!hasWizardWorkerAlive(), "run() 结束后不应残留 wizard-worker 线程");
        pass("线程池关闭");
    }

    // ------------------------------------------------------------------ 辅助类型

    private interface Action {
        StepResult run(int attempt) throws Exception;
    }

    /** 可脚本化的 Step：默认每个状态都成功，并记录调用顺序与每次 attempt。 */
    private static final class StepScript implements Step {
        final List<State> calls = new ArrayList<State>();
        final List<Integer> attempts = new ArrayList<Integer>();
        final Map<State, Integer> counts = new EnumMap<State, Integer>(State.class);
        final Map<State, Action> actions = new EnumMap<State, Action>(State.class);

        StepScript on(State state, Action action) {
            actions.put(state, action);
            return this;
        }

        public StepResult run(State state, int attempt) throws Exception {
            calls.add(state);
            attempts.add(Integer.valueOf(attempt));
            Integer count = counts.get(state);
            counts.put(state, Integer.valueOf(count == null ? 1 : count.intValue() + 1));
            Action action = actions.get(state);
            if (action == null) {
                return StepResult.ok(state.name() + " ok", "");
            }
            return action.run(attempt);
        }

        int count(State state) {
            Integer count = counts.get(state);
            return count == null ? 0 : count.intValue();
        }
    }

    private static final class CleanupProbe implements Cleanup {
        int calls;
        State failedAt;
        StepResult failure;
        boolean success;

        public void run(State failedAt, StepResult failure, boolean success) {
            calls++;
            this.failedAt = failedAt;
            this.failure = failure;
            this.success = success;
        }
    }

    private static final class Recorder implements Observer {
        final List<State> entered = new ArrayList<State>();
        final List<Integer> enteredAttempts = new ArrayList<Integer>();
        final List<State> resultStates = new ArrayList<State>();
        final List<Integer> resultAttempts = new ArrayList<Integer>();
        final List<StepResult> results = new ArrayList<StepResult>();
        final List<String> logs = new ArrayList<String>();
        final List<String> transitions = new ArrayList<String>();

        public void onEnter(State state, int attempt) {
            entered.add(state);
            enteredAttempts.add(Integer.valueOf(attempt));
        }

        public void onResult(State state, int attempt, StepResult result) {
            resultStates.add(state);
            resultAttempts.add(Integer.valueOf(attempt));
            results.add(result);
        }

        public void onLog(String line) {
            logs.add(line);
        }

        public void onStateTransition(State from, State to) {
            transitions.add(from + "->" + to);
        }

        boolean hasLogContaining(String text) {
            for (String line : logs) {
                if (line != null && line.contains(text)) return true;
            }
            return false;
        }

        StepResult resultFor(State state, int attempt) {
            for (int i = 0; i < results.size(); i++) {
                if (resultStates.get(i) == state && resultAttempts.get(i).intValue() == attempt) {
                    return results.get(i);
                }
            }
            return null;
        }

        int countEntered(State state) {
            int n = 0;
            for (State s : entered) {
                if (s == state) n++;
            }
            return n;
        }

        int countResultsFor(State state) {
            int n = 0;
            for (State s : resultStates) {
                if (s == state) n++;
            }
            return n;
        }

        boolean hasTimedOutResult(State state) {
            for (int i = 0; i < results.size(); i++) {
                if (resultStates.get(i) == state && results.get(i).timedOut) return true;
            }
            return false;
        }
    }

    // ------------------------------------------------------------------ 断言与工具

    private static List<Integer> attemptsOf(StepScript step, State state) {
        List<Integer> out = new ArrayList<Integer>();
        for (int i = 0; i < step.calls.size(); i++) {
            if (step.calls.get(i) == state) {
                out.add(step.attempts.get(i));
            }
        }
        return out;
    }

    private static boolean hasWizardWorkerAlive() {
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.isAlive() && thread.getName() != null
                    && thread.getName().startsWith("wizard-worker-")) {
                return true;
            }
        }
        return false;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void eq(Object expected, Object actual, String what) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(what + ": expected=" + expected + " actual=" + actual);
        }
    }

    private static void pass(String name) {
        passed++;
        System.out.println("PASS " + name);
    }
}
