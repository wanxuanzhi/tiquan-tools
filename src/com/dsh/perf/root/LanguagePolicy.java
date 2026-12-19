package com.dsh.perf.root;

import java.util.Locale;

/** 语言偏好归一化；损坏/未知值回到上次已知值，而不是静默掉回中文。 */
final class LanguagePolicy {
    private LanguagePolicy() {}

    static String normalize(String value, String fallback) {
        String fb = "en".equals(fallback) ? "en" : "zh";
        if (value == null) return fb;
        String v = value.trim().toLowerCase(Locale.US);
        if (v.length() == 0) return fb;
        if (v.equals("en") || v.startsWith("en-") || v.startsWith("en_") || v.equals("english")) return "en";
        if (v.equals("zh") || v.startsWith("zh-") || v.startsWith("zh_") || v.equals("chinese")) return "zh";
        return fb;
    }

    static boolean isEnglish(String value, String fallback) {
        return "en".equals(normalize(value, fallback));
    }
}
