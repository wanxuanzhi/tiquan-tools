package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 纯 JVM：恢复计划顺序、缺失快照/无 root 通道的跳过判定、摘要不谎报成功。 */
public class RecoveryPlanTest {
    private static int checks = 0;

    public static void main(String[] args) {
        testOrder();
        testDecision();
        testSummary();
        testLabelsAndItems();
        System.out.println("RecoveryPlanTest OK (" + checks + " checks)");
    }

    private static void testOrder() {
        List<String> want = Arrays.asList(
                RecoveryPlan.CANCEL_SESSION,
                RecoveryPlan.ROLLBACK_CAPABILITY,
                RecoveryPlan.RESTORE_TUNER,
                RecoveryPlan.RESTORE_SELINUX,
                RecoveryPlan.CLEAR_ROOT_PREFS,
                RecoveryPlan.STOP_ROOTD);
        check(RecoveryPlan.STEPS.size() == want.size(), "step count");
        for (int i = 0; i < want.size(); i++) {
            check(want.get(i).equals(RecoveryPlan.STEPS.get(i).id), "order at " + i);
        }
        check(RecoveryPlan.STOP_ROOTD.equals(
                RecoveryPlan.STEPS.get(RecoveryPlan.STEPS.size() - 1).id), "rootd stopped last");
        check(RecoveryPlan.step(RecoveryPlan.RESTORE_TUNER).needsRoot, "tuner needs root");
        check(RecoveryPlan.step(RecoveryPlan.RESTORE_SELINUX).needsRoot, "selinux needs root");
        check(RecoveryPlan.step(RecoveryPlan.ROLLBACK_CAPABILITY).needsRoot, "capability needs root");
        check(!RecoveryPlan.step(RecoveryPlan.CANCEL_SESSION).needsRoot, "session cancel no root");
        check(!RecoveryPlan.step(RecoveryPlan.STOP_ROOTD).needsRoot, "rootd stop uses local socket");
        int rootLast = -1;
        for (int i = 0; i < RecoveryPlan.STEPS.size(); i++) {
            if (RecoveryPlan.STEPS.get(i).needsRoot) rootLast = i;
        }
        check(rootLast < RecoveryPlan.STEPS.size() - 1, "all root work before stopping rootd");
        check(RecoveryPlan.NOT_OWNED.length >= 3, "not-owned list separated");
    }

    private static void testDecision() {
        // 缺失快照：即使 root 可用也跳过，不算失败。
        check(RecoveryPlan.DECISION_SKIP.equals(
                RecoveryPlan.decide(false, false, false)), "missing snapshot no root -> skip");
        check(RecoveryPlan.DECISION_SKIP.equals(
                RecoveryPlan.decide(false, true, true)), "missing snapshot root -> skip");
        // 有快照但无 root 通道：需要 root 的项跳过，不需要 root 的项照常执行。
        check(RecoveryPlan.DECISION_SKIP.equals(
                RecoveryPlan.decide(true, true, false)), "needs root but none -> skip");
        check(RecoveryPlan.DECISION_RUN.equals(
                RecoveryPlan.decide(true, false, false)), "no root needed -> run");
        check(RecoveryPlan.DECISION_RUN.equals(
                RecoveryPlan.decide(true, true, true)), "root ready -> run");
    }

    private static void testSummary() {
        List<RecoveryPlan.Item> items = new ArrayList<RecoveryPlan.Item>();
        items.add(new RecoveryPlan.Item("a", "A", RecoveryPlan.STATUS_OK, ""));
        check(RecoveryPlan.summary(items).startsWith("恢复完成"), "all ok says complete");
        check(!RecoveryPlan.summary(items).contains("未完成"), "all ok no failure wording");

        items.add(new RecoveryPlan.Item("b", "B", RecoveryPlan.STATUS_SKIP, ""));
        check(RecoveryPlan.summary(items).startsWith("部分完成"), "skip says partial");
        check(RecoveryPlan.summary(items).contains("成功 1 项")
                && RecoveryPlan.summary(items).contains("跳过 1 项"), "partial counts");

        items.add(new RecoveryPlan.Item("c", "C", RecoveryPlan.STATUS_FAIL, ""));
        String withFail = RecoveryPlan.summary(items);
        check(withFail.startsWith("恢复未完成"), "failure says incomplete");
        check(withFail.contains("失败 1 项"), "failure count");
        check(!withFail.startsWith("恢复完成"), "failure never reported as complete");

        List<RecoveryPlan.Item> onlySkip = new ArrayList<RecoveryPlan.Item>();
        onlySkip.add(new RecoveryPlan.Item("a", "A", RecoveryPlan.STATUS_SKIP, ""));
        check(RecoveryPlan.summary(onlySkip).startsWith("没有执行可用"), "all skipped wording");
        check(RecoveryPlan.summary(null).startsWith("没有执行可用"), "null items wording");
        check(RecoveryPlan.count(items, RecoveryPlan.STATUS_FAIL) == 1, "count helper");
    }

    private static void testLabelsAndItems() {
        check("成功".equals(RecoveryPlan.label(RecoveryPlan.STATUS_OK)), "ok label");
        check("失败".equals(RecoveryPlan.label(RecoveryPlan.STATUS_FAIL)), "fail label");
        check("跳过".equals(RecoveryPlan.label(RecoveryPlan.STATUS_SKIP)), "skip label");
        check("跳过".equals(RecoveryPlan.label("unknown")), "unknown treated as skip");
    }

    private static void check(boolean cond, String message) {
        checks++;
        if (!cond) throw new AssertionError("FAILED: " + message);
    }
}
