package com.dsh.perf.root;

/** 纯 JVM：AI 预算估算测试；不联网、不读取设置。 */
public final class AiBudgetTest {
    private static int checks = 0;

    public static void main(String[] args) {
        check(AiBudget.estimateTokens("") == 0, "空串应为 0 token");
        check(AiBudget.estimateTokens(null) == 0, "null 应为 0 token");
        check(AiBudget.estimateTokens("a") == 1, "单字符应至少 1 token");
        check(AiBudget.estimateTokens("abcd") == 1, "4 个 ASCII 约 1 token");
        check(AiBudget.estimateTokens("abcdefgh") == 2, "8 个 ASCII 约 2 token");
        int zh = AiBudget.estimateTokens("日志诊断失败");
        check(zh >= 6, "6 个中文字应约 6 token，实际 " + zh);
        check(AiBudget.estimateTokens("中文abc") >= 3, "混合文本估算应合理");

        check(AiBudget.clampTokens(0) == AiBudget.MIN_TOKENS, "低于下限应夹到 64");
        check(AiBudget.clampTokens(99999) == AiBudget.MAX_TOKENS, "超过上限应夹到 2048");
        check(AiBudget.clampTokens(600) == 600, "中间值应保留");
        check(AiBudget.DEFAULT_TOKENS == 600, "默认值应为 600");

        double c = AiBudget.estimateMaxCost(1000, 500, 2.0, 8.0);
        check(Math.abs(c - (0.002 + 0.004)) < 1e-12, "费用估算错误：" + c);
        check(AiBudget.estimateMaxCost(-1, 500, 2.0, 8.0) == 0.004, "负输入按 0 处理");
        check(AiBudget.estimateMaxCost(1000, 500, 0, 0) == 0.0, "单价为 0 时应为 0");
        check(AiBudget.estimateMaxCost(1000, 500, -1, -1) == 0.0, "负单价按 0 处理");
        check("0".equals(AiBudget.formatCost(0.0)), "0 应格式化为 0");
        check(AiBudget.formatCost(0.000123).contains("0.000123"), "小额费用应保留精度");
        check(AiBudget.formatCost(1.234567).startsWith("1.2346"), "大额费用格式错误");

        System.out.println("AiBudgetTest: " + checks + " 项通过");
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }
}
