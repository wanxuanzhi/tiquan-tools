package com.dsh.perf.root;

import android.content.Context;

/** 新外壳的最小双语助手；旧页面仍使用既有中文文案。 */
final class I18n {
    private static volatile boolean cachedEnglish = false;

    private I18n() {}

    static boolean english(Context c) {
        try {
            cachedEnglish = "en".equals(ThemeSettings.language(c));
        } catch (Throwable ignored) {
            // 保留上一次已知语言，避免一次读取异常让整个外壳突然回到中文。
        }
        return cachedEnglish;
    }

    static String t(Context c, String zh, String en) {
        return english(c) ? en : zh;
    }
}
