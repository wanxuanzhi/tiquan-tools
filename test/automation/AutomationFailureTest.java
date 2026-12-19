package com.dsh.perf.root;

/** 自动化失败可读化：禁止回显路径/协议行/异常类名，并包含建议。 */
public final class AutomationFailureTest {
    private static int checks;

    public static void main(String[] args) {
        String raw = "部分节点没有接受写入（可能被温控/其它调频模块覆盖）：\n"
                + "ERR|/sys/class/kgsl/kgsl-3d0/max_pwrlevel|2|3";
        String zh = AutomationFailure.message("失败：", raw, true, false);
        check(!zh.contains("/sys/"), "raw sysfs path hidden");
        check(!zh.contains("ERR|"), "raw protocol line hidden");
        check(!zh.contains("max_pwrlevel"), "raw node name hidden");
        check(zh.contains("建议："), "advice included");
        check(zh.contains("基线已保留"), "baseline retention stated");
        check(zh.contains("稍后自动重试"), "retry stated");
        check(AutomationFailure.brief(raw, false).contains("基线已保留"), "brief states baseline");
        check(AutomationFailure.looksLikeFailure(zh), "failure detector recognizes text");

        String timeout = AutomationFailure.message("失败：", "写入超时；请刷新查看实际值。", false, false);
        check(timeout.contains("写入超时"), "timeout reason");
        check(timeout.contains("基线已保留"), "manual retention stated");
        check(!timeout.contains("稍后自动重试"), "manual retry not promised");

        String parse = AutomationFailure.message("恢复失败：", "备份解析失败：java.lang.NumberFormatException: x", false, false);
        check(parse.contains("基线损坏"), "corrupt baseline reason");
        check(parse.contains("保留基线"), "corrupt baseline advice");
        check(!parse.contains("NumberFormatException"), "exception class hidden");

        String root = AutomationFailure.reason("permission denied: EACCES", false);
        check(root.contains("Root") || root.contains("权限"), "permission mapped to root reason");

        String eng = AutomationFailure.message("Failed: ", raw, true, true);
        check(eng.contains("Baseline kept") && eng.contains("Advice"), "English advice");
        check(!eng.contains("max_pwrlevel"), "English output hides raw node");

        check(AutomationFailure.ensureReadable("失败：节点拒绝写入", false).contains("建议："),
                "legacy lastResult upgraded");
        check(AutomationFailure.ensureReadable("规则解除 → 已恢复", false).equals("规则解除 → 已恢复"),
                "success text passed through");

        System.out.println("AutomationFailureTest: " + checks + " checks passed");
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + what);
    }
}
