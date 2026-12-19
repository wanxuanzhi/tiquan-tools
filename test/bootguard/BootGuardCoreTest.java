package com.dsh.perf.root;

/** 纯 JVM：Boot Guard 状态机的启动成功/失败计数、连续失败判定与重复/旧广播处理。 */
public class BootGuardCoreTest {
    private static int checks = 0;

    public static void main(String[] args) {
        testBeginAndStable();
        testConsecutiveFailures();
        testSafeModeThreshold();
        testDuplicateBootDoesNotCount();
        testStaleStableIgnored();
        testStableResetsFailures();
        testEmptyBootId();
        testDisableAdvice();
        System.out.println("BootGuardCoreTest OK (" + checks + " checks)");
    }

    private static void testBeginAndStable() {
        BootGuardCore.State s = BootGuardCore.fresh();
        check(s.consecutiveFailures == 0, "fresh failures=0");
        BootGuardCore.Step first = BootGuardCore.beginBoot(s, "boot-a", 1000L);
        check(first.bootRecorded, "first boot recorded");
        check(!first.failureCounted, "first boot is not a failure");
        check("boot-a".equals(first.state.pendingBootId), "pending boot id");
        check(first.state.pendingAt == 1000L, "pending time");
        check(first.state.records.size() == 1, "one record");
        BootGuardCore.Record r = first.state.records.get(0);
        check(!r.previousPending, "first record previousPending=false");
        check(!r.countedFailure, "first record countedFailure=false");
        check(first.state.consecutiveFailures == 0, "no failure after first boot");

        BootGuardCore.Step stable = BootGuardCore.markStable(first.state, "boot-a", 2000L);
        check(stable.stable, "stable mark succeeds");
        check(stable.state.pendingBootId.length() == 0, "pending cleared");
        check(stable.state.consecutiveFailures == 0, "failures stay zero");
        check("boot-a".equals(stable.state.lastStableBootId), "last stable boot recorded");
        check(stable.state.lastStableAt == 2000L, "last stable time");
        check("stable".equals(stable.state.records.get(0).result), "record marked stable");

        BootGuardCore.Step next = BootGuardCore.beginBoot(stable.state, "boot-b", 3000L);
        check(!next.failureCounted, "boot after stable is not a failure");
        check("boot-b".equals(next.state.pendingBootId), "new pending boot");
    }

    private static void testConsecutiveFailures() {
        BootGuardCore.State s = BootGuardCore.fresh();
        s = BootGuardCore.beginBoot(s, "a", 1L).state; // 待定，随后重启未完成稳定标记
        BootGuardCore.Step b = BootGuardCore.beginBoot(s, "b", 2L);
        check(b.failureCounted && b.state.consecutiveFailures == 1, "second boot counts failure 1");
        check(b.state.records.get(1).previousPending, "b record knows previous was pending");
        check(b.state.records.get(1).countedFailure, "b record countedFailure");
        check(b.state.records.get(1).failuresAfter == 1, "b record failuresAfter=1");
        check(!b.state.pendingPreviousPending == false, "pending knows previous was pending");

        BootGuardCore.Step c = BootGuardCore.beginBoot(b.state, "c", 3L);
        check(c.failureCounted && c.state.consecutiveFailures == 2, "failure 2");
        BootGuardCore.Step d = BootGuardCore.beginBoot(c.state, "d", 4L);
        check(d.failureCounted && d.state.consecutiveFailures == 3, "failure 3");
        check(BootGuardCore.safeModeSuggested(d.state, 3), "3 failures => suggested");
        check(!BootGuardCore.safeModeSuggested(c.state, 3), "2 failures => not suggested");

        // 记录只保留最近 MAX_RECORDS 条。
        BootGuardCore.State many = BootGuardCore.fresh();
        for (int i = 0; i < BootGuardCore.MAX_RECORDS + 5; i++) {
            many = BootGuardCore.beginBoot(many, "id-" + i, 10L + i).state;
        }
        check(many.records.size() == BootGuardCore.MAX_RECORDS, "records trimmed to max");
        check(many.records.get(many.records.size() - 1).bootId
                .equals("id-" + (BootGuardCore.MAX_RECORDS + 4)), "newest record kept");
    }

    private static void testSafeModeThreshold() {
        BootGuardCore.State s = BootGuardCore.fresh();
        for (int i = 0; i < 3; i++) s = BootGuardCore.beginBoot(s, "x" + i, i + 1L).state;
        check(s.consecutiveFailures == 2, "2 counted failures with 3 boots");
        check(!BootGuardCore.safeModeSuggested(s, BootGuardCore.DEFAULT_FAILURE_THRESHOLD),
                "default threshold 3 not reached");
        check(BootGuardCore.safeModeSuggested(s, 2), "custom threshold 2 reached");
        check(!BootGuardCore.safeModeSuggested(null, 3), "null state is safe");
        check(BootGuardCore.clampThreshold(0) == 1, "threshold lower clamp");
        check(BootGuardCore.clampThreshold(99) == 10, "threshold upper clamp");
    }

    private static void testDuplicateBootDoesNotCount() {
        BootGuardCore.State s = BootGuardCore.beginBoot(BootGuardCore.fresh(), "a", 1L).state;
        BootGuardCore.Step dup = BootGuardCore.beginBoot(s, "a", 2L);
        check(dup.duplicate, "same boot flagged duplicate");
        check(!dup.bootRecorded, "duplicate does not add record");
        check(!dup.failureCounted, "duplicate does not count failure");
        check(dup.state.consecutiveFailures == 0, "duplicate failure count unchanged");
        check(dup.state.records.size() == 1, "duplicate record count unchanged");
        check(dup.state.pendingAt == 2L, "duplicate refreshes pending time");
        check("a".equals(dup.state.pendingBootId), "still pending");
    }

    private static void testStaleStableIgnored() {
        BootGuardCore.State s = BootGuardCore.beginBoot(BootGuardCore.fresh(), "a", 1L).state;
        BootGuardCore.Step stale = BootGuardCore.markStable(s, "old-boot", 2L);
        check(!stale.stable, "stale stable broadcast is ignored");
        check("a".equals(stale.state.pendingBootId), "pending unchanged");
        check(stale.state.lastStableBootId.length() == 0, "no stable recorded");
        check(stale.state.consecutiveFailures == 0, "failure count unchanged");

        BootGuardCore.Step none = BootGuardCore.markStable(BootGuardCore.fresh(), "a", 3L);
        check(!none.stable, "no pending record means no success");
    }

    private static void testStableResetsFailures() {
        BootGuardCore.State s = BootGuardCore.fresh();
        s = BootGuardCore.beginBoot(s, "a", 1L).state;
        s = BootGuardCore.beginBoot(s, "b", 2L).state;
        s = BootGuardCore.beginBoot(s, "c", 3L).state;
        s = BootGuardCore.beginBoot(s, "d", 4L).state;
        check(s.consecutiveFailures == 3, "3 failures");
        BootGuardCore.Step stable = BootGuardCore.markStable(s, "d", 5L);
        check(stable.stable, "stable succeeds after failures");
        check(stable.state.consecutiveFailures == 0, "success resets consecutive failures");
        check(!BootGuardCore.safeModeSuggested(stable.state, 3), "no longer suggested");
        BootGuardCore.Step after = BootGuardCore.beginBoot(stable.state, "e", 6L);
        check(!after.failureCounted && after.state.consecutiveFailures == 0,
                "next boot after success does not inherit old failures");
    }

    private static void testEmptyBootId() {
        BootGuardCore.Step begin = BootGuardCore.beginBoot(BootGuardCore.fresh(), "", 1L);
        check(!begin.bootRecorded, "empty boot id not recorded");
        check(begin.state.pendingBootId.length() == 0, "empty boot id leaves no pending");
        check(begin.state.records.isEmpty(), "empty boot id adds no record");
        BootGuardCore.Step stable = BootGuardCore.markStable(
                BootGuardCore.beginBoot(BootGuardCore.fresh(), "a", 1L).state, "  ", 2L);
        check(!stable.stable, "empty boot id cannot mark stable");
    }

    private static void testDisableAdvice() {
        BootGuardCore.State s = BootGuardCore.fresh();
        for (int i = 0; i < 4; i++) s = BootGuardCore.beginBoot(s, "m" + i, i + 1L).state;
        check(s.consecutiveFailures == 3, "3 failures for advice");

        BootGuardCore.DisableAdvice none = BootGuardCore.disableAdvice(
                BootGuardCore.fresh(), "recentmod", 3, true, true);
        check(!none.thresholdReached && !none.suggested && !none.autoAttemptAllowed,
                "below threshold no suggestion");

        BootGuardCore.DisableAdvice suggest = BootGuardCore.disableAdvice(s, "recentmod", 3, false, true);
        check(suggest.thresholdReached && suggest.suggested, "threshold + candidate suggests");
        check(!suggest.autoAttemptAllowed, "auto disabled by default/off");
        check(suggest.message.contains("仅建议") && suggest.message.contains("recentmod"),
                "suggestion names module and says not applied");

        BootGuardCore.DisableAdvice noRoot = BootGuardCore.disableAdvice(s, "recentmod", 3, true, false);
        check(noRoot.suggested && !noRoot.autoAttemptAllowed, "no root prevents auto disable");
        check(noRoot.message.contains("没有 Root") && noRoot.message.contains("未修改"),
                "no root message is honest");

        BootGuardCore.DisableAdvice auto = BootGuardCore.disableAdvice(s, "recentmod", 3, true, true);
        check(auto.autoAttemptAllowed, "explicit opt-in + root allows attempt");
        check(auto.message.contains("可撤销") && auto.message.contains("不删文件"),
                "auto message states reversibility and no file deletion");

        BootGuardCore.DisableAdvice noCandidate = BootGuardCore.disableAdvice(s, "", 3, true, true);
        check(noCandidate.thresholdReached && !noCandidate.suggested && !noCandidate.autoAttemptAllowed,
                "no recent module gives no target");

        BootGuardCore.DisableAdvice badId = BootGuardCore.disableAdvice(s, "../bad", 3, true, true);
        check(badId.suggested && !badId.autoAttemptAllowed, "invalid id never auto-disabled");
        check(badId.message.contains("不合法"), "invalid id reason");

        BootGuardCore.State recorded = BootGuardCore.recordDisableSuggestion(s, "recentmod", 999L);
        check("recentmod".equals(recorded.lastDisableSuggestedModule), "suggestion recorded");
        check(recorded.lastDisableSuggestedAt == 999L, "suggestion time recorded");
        check(s.lastDisableSuggestedModule.length() == 0, "original state not mutated");
        BootGuardCore.State copied = BootGuardCore.copy(recorded);
        check("recentmod".equals(copied.lastDisableSuggestedModule), "suggestion copied");
        BootGuardCore.State badRecorded = BootGuardCore.recordDisableSuggestion(recorded, "../bad", 1000L);
        check("recentmod".equals(badRecorded.lastDisableSuggestedModule),
                "invalid id does not overwrite recorded suggestion");
    }

    private static void check(boolean cond, String message) {
        checks++;
        if (!cond) throw new AssertionError("FAILED: " + message);
    }
}
