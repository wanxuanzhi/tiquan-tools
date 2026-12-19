package com.dsh.perf.root;

/** 语言偏好归一化与“不静默回落中文”的边界回归。 */
public final class LanguagePolicyTest {
    private static int checks;

    public static void main(String[] args) {
        check("en".equals(LanguagePolicy.normalize("en", "zh")), "en");
        check("en".equals(LanguagePolicy.normalize(" EN-us ", "zh")), "EN-us");
        check("en".equals(LanguagePolicy.normalize("english", "zh")), "english");
        check("zh".equals(LanguagePolicy.normalize("zh-CN", "en")), "zh-CN");
        check("en".equals(LanguagePolicy.normalize("", "en")), "empty keeps cached en");
        check("en".equals(LanguagePolicy.normalize("garbage", "en")), "unknown keeps cached en");
        check("zh".equals(LanguagePolicy.normalize(null, "zh")), "null falls back");
        check(LanguagePolicy.isEnglish("English", "zh"), "isEnglish");
        check(!LanguagePolicy.isEnglish("zh_CN", "en"), "isEnglish false");
        System.out.println("LanguagePolicyTest: " + checks + " checks passed");
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + what);
    }
}
