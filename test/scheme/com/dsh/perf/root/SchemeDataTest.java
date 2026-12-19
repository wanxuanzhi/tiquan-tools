package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 纯 JVM 数据层测试（不依赖 Android 运行时、不联网）：
 * 解析器对多种表头 / HTML / 链接 / 代码块 / 状态定义表的处理，以及品牌目录顺序与别名匹配。
 *
 * 运行：sh test/scheme/run.sh
 */
public class SchemeDataTest {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        testParseTables();
        testCleanTextAndSplit();
        testStatusGroups();
        testBrands();
        System.out.println("passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testParseTables() {
        String md = lines(
                "---",
                "title: Test Brand",
                "description: Test fixture; should be ignored.",
                "---",
                "",
                "# Test Brand",
                "",
                "Intro with [Loader project](https://example.com/intro) and status words Tested.",
                "",
                "## Status definitions",
                "",
                "| Status | Meaning |",
                "| --- | --- |",
                "| <kbd>Tested</kbd> | Should not be parsed as a scheme. |",
                "",
                "## Supported builds",
                "",
                "| Device / status | Model or codename | Build or kernel / loader |",
                "| --- | --- | --- |",
                "| Xiaomi 15 (Shark-en)<br><kbd>Tested</kbd><br>[Source](https://example.com/src1) | dada / 24129PN74G (Global) | `OS3.0.303.0.WOCMIXM`, `6.6.118-android15-8-g...-4k`<br>Loader: [Shark-en](https://github.com/kpgc10kai/Shark-en) (`CVE-2026-98260`); extra [report](https://example.com/report) |",
                "| Redmi K80<br><kbd>User Reported</kbd> | zorn / 24117RK2CC | HyperOS 4, `6.1.157-android14-11-g...`<br>Loader: [Shark-en 2.5.22](https://example.com/rel) |",
                "",
                "| Model / status | Supported build | KMI |",
                "| --- | --- | --- |",
                "| Pixel 11, 11 Pro<br><kbd>Tested</kbd> | `CD1A.260618.001.C2` | `android16-6.12` |",
                "",
                "| Device / status | Model | Kernel / loader |",
                "| --- | --- | --- |",
                "| vivo X300 Ultra<br><kbd>Experimental</kbd> | V2562 | `6.12.58-android16-6-g...`<br>Loader: [Shark-en](https://github.com/kpgc10kai/Shark-en) |",
                "",
                "### Upstream kernel profiles",
                "",
                "[GhostLock App](https://github.com/YuKongA/ghostlock-app) ships these profiles.",
                "",
                "| Device | Kernel (`uname -r`) |",
                "| --- | --- |",
                "| Xiaomi 14 | `6.1.118-android14-11-gca0ef6d17716-ab13624819`, `6.1.138-android14-11-g0c3d559bcd85-ab14529422` |",
                "| Pixel 9a | `6.1.162-android14-11-g...` |",
                "",
                "## Notes",
                "",
                "This paragraph mentions Xiaomi 14 and has an inline | pipe | but is not a table.",
                "",
                "```markdown",
                "| Device | Kernel |",
                "| --- | --- |",
                "| Fake Device | fake |",
                "```",
                "",
                "| Device / status | Model | Build or kernel / loader |",
                "| --- | --- | --- |",
                "| End of file row<br><kbd>Not supported</kbd> | end / X1 | `6.0.0`<br>Loader: [EndLoader](https://example.com/end) |");

        List<Scheme> list = SchemeParser.parse("testbrand", "测试品牌", "https://example.com/test.md", md);
        eq("scheme count (no status table / code fence / prose)", 7, list.size());

        // 1) 标准 Device/status 表
        Scheme s = list.get(0);
        eq("id", "testbrand#0", s.id);
        eq("brand", "testbrand", s.brand);
        eq("brandName", "测试品牌", s.brandName);
        eq("kind", Scheme.KIND_BUILD, s.kind);
        eq("section", "Supported builds", s.section);
        eq("device without status/Source", "Xiaomi 15 (Shark-en)", s.device);
        eq("model", "dada / 24129PN74G (Global)", s.model);
        eq("status", "Tested", s.status);
        eq("statusGroup", Scheme.GROUP_HARDWARE, s.statusGroup);
        eq("loader name", "Shark-en (CVE-2026-98260)", s.loader);
        eq("loader url", "https://github.com/kpgc10kai/Shark-en", s.loaderUrl);
        eq("sourceUrl", "https://example.com/test.md", s.sourceUrl);
        check(s.buildKernel.contains("OS3.0.303.0.WOCMIXM"), "buildKernel keeps build id");
        check(s.buildKernel.contains("Loader: Shark-en"), "buildKernel keeps readable loader line");
        check(!s.buildKernel.contains("`"), "buildKernel has no backticks");
        check(!s.buildKernel.contains("<br>"), "buildKernel has no <br>");
        check(s.buildKernel.contains("\n"), "buildKernel keeps line break");
        eq("links count", 3, s.links.size());
        eq("link[0]", "Source", s.links.get(0).label);
        eq("link[2]", "report", s.links.get(2).label);
        check(s.rawText.contains("<kbd>Tested</kbd>"), "rawText keeps original markdown");
        check(s.rawText.contains("https://example.com/src1"), "rawText keeps raw links");

        // 2) 第二行
        Scheme s2 = list.get(1);
        eq("second status", "User Reported", s2.status);
        eq("second loader", "Shark-en 2.5.22", s2.loader);
        eq("second loader url", "https://example.com/rel", s2.loaderUrl);
        eq("second model", "zorn / 24117RK2CC", s2.model);
        eq("second links", 1, s2.links.size());

        // 3) Pixel 风格表：Model / status | Supported build | KMI
        Scheme px = list.get(2);
        eq("pixel device", "Pixel 11, 11 Pro", px.device);
        eq("pixel model empty", "", px.model);
        eq("pixel status", "Tested", px.status);
        eq("pixel kind", Scheme.KIND_BUILD, px.kind);
        check(px.buildKernel.contains("CD1A.260618.001.C2"), "pixel build kept");
        check(px.buildKernel.contains("KMI: android16-6.12"), "pixel KMI prefixed");

        // 4) vivo 风格表：Device / status | Model | Kernel / loader
        Scheme vo = list.get(3);
        eq("vivo device", "vivo X300 Ultra", vo.device);
        eq("vivo status", "Experimental", vo.status);
        eq("vivo group", Scheme.GROUP_EXPERIMENTAL, vo.statusGroup);
        eq("vivo model", "V2562", vo.model);
        eq("vivo loader", "Shark-en", vo.loader);
        eq("vivo loader url", "https://github.com/kpgc10kai/Shark-en", vo.loaderUrl);

        // 5) Upstream kernel profiles 表：Xiaomi 14 必须能解析出来
        Scheme prof = list.get(4);
        eq("profile device", "Xiaomi 14", prof.device);
        eq("profile kind", Scheme.KIND_PROFILE, prof.kind);
        eq("profile status", "Upstream profile", prof.status);
        eq("profile group", Scheme.GROUP_PROFILE, prof.statusGroup);
        eq("profile section", "Upstream kernel profiles", prof.section);
        eq("profile model empty", "", prof.model);
        eq("profile loader from intro", "GhostLock App", prof.loader);
        eq("profile loader url", "https://github.com/YuKongA/ghostlock-app", prof.loaderUrl);
        check(prof.isProfile(), "isProfile() true");
        check(prof.buildKernel.contains("6.1.118-android14-11-gca0ef6d17716-ab13624819"),
                "profile first kernel kept");
        check(prof.buildKernel.contains("6.1.138-android14-11-g0c3d559bcd85-ab14529422"),
                "profile second kernel kept");
        eq("profile no row links", 0, prof.links.size());

        // 6) profile 第二行
        Scheme prof2 = list.get(5);
        eq("profile2 device", "Pixel 9a", prof2.device);
        eq("profile2 status", "Upstream profile", prof2.status);
        eq("profile2 kind", Scheme.KIND_PROFILE, prof2.kind);

        // 7) 文件末尾的表
        Scheme end = list.get(6);
        eq("last device", "End of file row", end.device);
        eq("last status", "Not supported", end.status);
        eq("last group", Scheme.GROUP_UNSUPPORTED, end.statusGroup);
        eq("last loader", "EndLoader", end.loader);

        // 空/无效输入
        eq("null markdown", 0, SchemeParser.parse("x", "x", "https://e", null).size());
        eq("prose only", 0, SchemeParser.parse("x", "x", "https://e",
                "Xiaomi 14 is listed here but there is no table.\n\n| not a table |").size());
    }

    private static void testCleanTextAndSplit() {
        eq("clean html/br/kbd/link/entity",
                "A\nTested\nx& b",
                SchemeParser.cleanText("A<br><kbd>Tested</kbd><br>[x](https://e)&amp; b"));
        eq("clean tags", "foo bar", SchemeParser.cleanText("<b>foo</b> <span>bar</span>"));
        eq("clean autolink", "see https://example.com/a",
                SchemeParser.cleanText("see <https://example.com/a>"));
        eq("clean bold and code", "bold value",
                SchemeParser.cleanText("**bold** `value`"));

        List<String> cells = SchemeParser.splitRow("| a \\| b | c |");
        eq("escaped pipe cell count", 2, cells.size());
        eq("escaped pipe cell 0", "a | b", cells.get(0));
        eq("escaped pipe cell 1", "c", cells.get(1));
    }

    private static void testStatusGroups() {
        eq("Tested", Scheme.GROUP_HARDWARE, Scheme.groupOfStatus("Tested"));
        eq("Maintainer Verified", Scheme.GROUP_HARDWARE, Scheme.groupOfStatus("Maintainer Verified"));
        eq("User Reported", Scheme.GROUP_HARDWARE, Scheme.groupOfStatus("User Reported"));
        eq("Experimental", Scheme.GROUP_EXPERIMENTAL, Scheme.groupOfStatus("Experimental"));
        eq("Upstream profile", Scheme.GROUP_PROFILE, Scheme.groupOfStatus("Upstream profile"));
        eq("Unverified candidate", Scheme.GROUP_PROFILE, Scheme.groupOfStatus("Unverified candidate"));
        eq("Not supported", Scheme.GROUP_UNSUPPORTED, Scheme.groupOfStatus("Not supported"));
        eq("empty", Scheme.GROUP_UNKNOWN, Scheme.groupOfStatus(""));
    }

    private static void testBrands() {
        StringBuilder sb = new StringBuilder();
        List<SchemeBrand> all = SchemeBrand.all();
        for (int i = 0; i < all.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(all.get(i).id);
        }
        eq("brand order", "xiaomi,samsung,oppo,vivo,oneplus,realme,honor,pixel,asus,nothing,nokia,other-brands,other",
                sb.toString());
        eq("brand count", 13, all.size());
        for (int i = 0; i < all.size(); i++) {
            SchemeBrand b = all.get(i);
            check(b.name.length() > 0, "brand has display name: " + b.id);
            check(b.pageUrl.equals(SchemeBrand.RAW_BASE + b.file), "brand page url: " + b.id);
            check(b.pageUrl.startsWith("https://raw.githubusercontent.com/"), "brand https: " + b.id);
            check(b.aliases.size() > 0, "brand has aliases: " + b.id);
            check(SchemeBrand.byId(b.id) == b, "byId roundtrip: " + b.id);
        }
        eq("pinned first", "pixel", SchemeBrand.withPinned("pixel").get(0).id);
        eq("pinned count unchanged", 13, SchemeBrand.withPinned("pixel").size());
        eq("pinned unknown keeps order", "xiaomi", SchemeBrand.withPinned("nope").get(0).id);
        eq("unknown brand", null, SchemeBrand.byId("nope"));

        eq("idFor xiaomi", "xiaomi", SchemeBrand.idFor("Xiaomi", "Xiaomi 14"));
        eq("idFor redmi", "xiaomi", SchemeBrand.idFor("Redmi", "Note 14"));
        eq("idFor poco", "xiaomi", SchemeBrand.idFor("POCO", "M8 Pro"));
        eq("idFor google", "pixel", SchemeBrand.idFor("Google", "Pixel 9"));
        eq("idFor oneplus", "oneplus", SchemeBrand.idFor("OnePlus", "12"));
        eq("idFor honor", "honor", SchemeBrand.idFor("HONOR", "X6"));
        eq("idFor hmd", "nokia", SchemeBrand.idFor("HMD Global", "Nokia G22"));
        eq("idFor oppo", "oppo", SchemeBrand.idFor("OPPO", "Find X9"));
        eq("idFor realme", "realme", SchemeBrand.idFor("realme", "GT"));
        eq("idFor asus", "asus", SchemeBrand.idFor("ASUS", "Zenfone 9"));
        eq("idFor nothing", "nothing", SchemeBrand.idFor("Nothing", "Phone 3a"));
        eq("idFor vivo", "vivo", SchemeBrand.idFor("vivo", "X300"));
        eq("idFor samsung", "samsung", SchemeBrand.idFor("Samsung", "Galaxy S25"));
        eq("idFor model fallback", "oneplus", SchemeBrand.idFor("Unknown", "OnePlus 12"));
        eq("idFor unknown", null, SchemeBrand.idFor("Unknown", "Mystery"));
    }

    private static String lines(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append('\n');
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    private static void eq(String what, Object expected, Object actual) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + what + "\n  expected: " + expected + "\n  actual:   " + actual);
        }
    }

    private static void check(boolean ok, String what) {
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + what);
        }
    }
}
