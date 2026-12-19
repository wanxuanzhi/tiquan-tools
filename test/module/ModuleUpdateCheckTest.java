package com.dsh.perf.root;

/** 纯 JVM：模块 updateJson 的只读版本比较与来源主机解析。 */
public class ModuleUpdateCheckTest {
    private static void check(boolean v, String m) { if (!v) throw new AssertionError(m); }

    public static void main(String[] a) {
        String json = "{\"version\":\"2.0\",\"versionCode\":5,\"zipUrl\":\"https://github.com/x/y/2.zip\",\"changelog\":\"fix <x>\"}";
        ModuleUpdateCheck.Info i = ModuleUpdateCheck.check(json,
                "https://raw.githubusercontent.com/x/y/update.json", "1.0", "4");
        check(i.ok && i.comparable && i.hasUpdate && i.comparisonWasVersionCode, "new version");
        check("raw.githubusercontent.com".equals(i.sourceHost), "source host");
        check("github.com".equals(i.zipHost), "zip host");
        check(i.changelog.contains("fix"), "changelog kept as text");
        check(!i.changelog.contains("<script>"), "no html interpretation");

        ModuleUpdateCheck.Info same = ModuleUpdateCheck.check(json, "https://x.example/u.json", "2.0", "5");
        check(same.ok && same.comparable && !same.hasUpdate, "same versionCode");

        ModuleUpdateCheck.Info stringVersion = ModuleUpdateCheck.check(
                "{\"version\":\"v2.0\",\"versionCode\":\"abc\"}", "https://x.example/u.json", "v1.0", "n/a");
        check(stringVersion.ok && !stringVersion.comparable && !stringVersion.hasUpdate
                && stringVersion.error.contains("无法可靠判断"), "string version fallback must be unknown");
        ModuleUpdateCheck.Info sameString = ModuleUpdateCheck.check(
                "{\"version\":\"v2.0\",\"versionCode\":\"abc\"}", "https://x.example/u.json", "v2.0", "n/a");
        check(sameString.ok && sameString.comparable && !sameString.hasUpdate, "same string version = no update");

        ModuleUpdateCheck.Info unknown = ModuleUpdateCheck.check("{\"version\":\"\"}", "https://x.example/u.json", "1", "1");
        check(!unknown.ok && unknown.error.length() > 0, "missing remote fields");

        ModuleUpdateCheck.Info bad = ModuleUpdateCheck.check("not json", "not a url", "1", "1");
        check(!bad.ok && bad.error.contains("无法解析"), "bad json");
        check(ModuleUpdateCheck.hostOf("https://Example.COM:443/a").equals("example.com"), "host normalize");
        System.out.println("ModuleUpdateCheckTest OK (compare, sources, errors)");
    }
}
