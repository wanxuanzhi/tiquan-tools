package com.dsh.perf.root;

import android.content.Context;
import android.content.Intent;

import java.util.List;

/** 注册表/元数据的纯 JVM 回归测试；不启动 Android 运行时，不执行任何功能。 */
public final class FeatureRegistryTest {
    private static int checks;

    public static void main(String[] args) {
        FeatureRegistry r = new FeatureRegistry();
        r.register(fake("alpha.tool", "阿尔法工具", "Alpha tool", "调校", "Tuning",
                FeatureMeta.Risk.READ_ONLY, false, null));
        r.register(fake("beta.write", "贝塔修改", "Beta write", "系统", "System",
                FeatureMeta.Risk.SYSTEM_WRITE, true, "Root (su)"));

        check(r.size() == 2, "two registered");
        check(r.find("alpha.tool") != null, "find by id");
        check(r.find("missing") == null, "missing returns null");
        check(r.search("阿尔法").size() == 1, "search Chinese title");
        check(r.search("alpha").size() == 1, "search English title");
        check(r.search("tuning").size() == 1, "search category");
        check(r.search("Root").size() == 1, "search permission text");
        check(r.search("").size() == 2, "empty query returns all");
        check(r.categories(false).contains("调校"), "category index zh");
        check(r.categories(true).contains("Tuning"), "category index en");

        boolean duplicate = false;
        try {
            r.register(fake("alpha.tool", "重复", "Duplicate", "调校", "Tuning",
                    FeatureMeta.Risk.READ_ONLY, false, null));
        } catch (IllegalArgumentException expected) {
            duplicate = true;
        }
        check(duplicate, "duplicate id rejected");

        boolean badId = false;
        try {
            r.register(fake("Bad ID", "坏", "Bad", "调校", "Tuning",
                    FeatureMeta.Risk.READ_ONLY, false, null));
        } catch (IllegalArgumentException expected) {
            badId = true;
        }
        check(badId, "invalid id rejected");

        boolean noPerm = false;
        try {
            r.register(fake("gamma.write", "伽马修改", "Gamma write", "系统", "System",
                    FeatureMeta.Risk.SYSTEM_WRITE, true, null));
        } catch (IllegalArgumentException expected) {
            noPerm = true;
        }
        check(noPerm, "system write without permission rejected");

        FeatureMeta w = r.find("beta.write").meta();
        check(w.snapshotRequired && w.verifyRequired && w.rollbackRequired,
                "system write forces snapshot/verify/rollback flags");
        check(w.writesSystem(), "write risk classified");
        check(!r.find("alpha.tool").meta().writesSystem(), "read-only classified");
        check(r.find("alpha.tool").meta().title(true).equals("Alpha tool"), "English meta title");
        check(r.find("alpha.tool").meta().title(false).equals("阿尔法工具"), "Chinese meta title");
        check(r.all().size() == 2, "all() sorted list");
        List<FeaturePlugin> all = r.search("tool");
        check(all.size() == 1 && all.get(0).meta().id.equals("alpha.tool"), "search result stable");

        FeatureRegistry shortIds = new FeatureRegistry();
        shortIds.register(fake("ai", "AI", "AI", "界面", "UI",
                FeatureMeta.Risk.READ_ONLY, false, null));
        check(shortIds.find("ai") != null, "two-character id accepted");

        System.out.println("feature registry checks: " + checks + " passed");
    }

    private static FeaturePlugin fake(String id, String zh, String en, String catZh, String catEn,
                                      FeatureMeta.Risk risk, boolean root, String permission) {
        FeatureMeta.Builder b = FeatureMeta.builder(id, zh, en)
                .summary(zh + " 摘要", en + " summary")
                .glyph("◇")
                .category(catZh, catEn)
                .risk(risk)
                .requiresRoot(root)
                .pinnable(true)
                .authorizationRequired(true)
                .order(10);
        if (permission != null) b.permissions(permission);
        final FeatureMeta m = b.build();
        return new FeaturePlugin() {
            public FeatureMeta meta() { return m; }
            public boolean available(Context context) { return true; }
            public void open(Context context) {}
            public Intent tileIntent(Context context) { return null; }
        };
    }

    private static void check(boolean ok, String name) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + name);
    }
}
