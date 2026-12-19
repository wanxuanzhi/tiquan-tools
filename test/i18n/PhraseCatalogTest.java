package com.dsh.perf.root;

import java.util.HashMap;
import java.util.Map;

/** 英文短语目录：整句优先、动态拼接按最长片段替换、未知数据原样保留。 */
public final class PhraseCatalogTest {
    private static int checks;

    public static void main(String[] args) {
        Map<String, String> m = new HashMap<String, String>();
        m.put("回滚完成：", "Rollback complete: ");
        m.put("回滚未完成：", "Rollback incomplete: ");
        m.put(" 项", " items");
        m.put("权限受限：", "Permission limited: ");
        m.put("需要通知权限", "notification permission required");
        m.put("提权tools", "Tiquan tools");
        m.put("允许提权tools；", "allow Tiquan tools;");
        m.put("返回本应用后会自动开启。", "It turns on automatically.");
        PhraseCatalog c = new PhraseCatalog(m);

        check("Rollback complete: 3 items".equals(c.translate("回滚完成：3 项")),
                "dynamic concatenation uses longest phrase");
        check("Rollback incomplete: 0 items".equals(c.translate("回滚未完成：0 项")),
                "longer phrase wins over shorter prefix");
        check("Permission limited: notification permission required".equals(
                c.translate("权限受限：需要通知权限")), "full sentence matches exact");
        check("Tiquan tools 0.35.1".equals(c.translate("提权tools 0.35.1")),
                "mixed brand and version keeps version");
        check("allow Tiquan tools; It turns on automatically.".equals(
                c.translate("允许提权tools；返回本应用后会自动开启。")),
                "translated semicolon gets a separating space");
        check("already English".equals(c.translate("already English")),
                "English passes through");
        check("unknown payload 中文".equals(c.translate("unknown payload 中文")),
                "unknown payload is not corrupted");
        System.out.println("PhraseCatalogTest: " + checks + " checks passed");
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + what);
    }
}
