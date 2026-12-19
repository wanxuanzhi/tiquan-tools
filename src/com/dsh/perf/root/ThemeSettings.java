package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

/** 可选界面主题：纯黑 OLED 背景与高对比度文字。默认关闭，不改系统设置。 */
final class ThemeSettings {
    private static final String PREFS = "ui_theme_v1";
    private static final String K_OLED = "oled_black";
    private static final String K_CONTRAST = "high_contrast";
    private static final String K_FONT_SCALE = "font_scale";
    private static final String K_LANGUAGE = "language";
    private static volatile String cachedLanguage = "zh";

    private ThemeSettings() {}

    static boolean oled(Context c) {
        try { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(K_OLED, false); }
        catch (Throwable ignored) { return false; }
    }

    static boolean highContrast(Context c) {
        try { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(K_CONTRAST, false); }
        catch (Throwable ignored) { return false; }
    }

    static void setOled(Context c, boolean on) {
        if (c == null) return;
        try { c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(K_OLED, on).apply(); } catch (Throwable ignored) {}
    }

    static void setHighContrast(Context c, boolean on) {
        if (c == null) return;
        try { c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(K_CONTRAST, on).apply(); } catch (Throwable ignored) {}
    }

    /** 应用内独立字号倍率；只影响本应用，不修改系统设置。 */
    static float fontScale(Context c) {
        try {
            float v = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getFloat(K_FONT_SCALE, 1f);
            if (v < 0.85f) v = 0.85f;
            if (v > 1.35f) v = 1.35f;
            return v;
        } catch (Throwable ignored) {
            return 1f;
        }
    }

    static void setFontScale(Context c, float v) {
        if (c == null) return;
        if (v < 0.85f) v = 0.85f;
        if (v > 1.35f) v = 1.35f;
        try { c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putFloat(K_FONT_SCALE, v).apply(); } catch (Throwable ignored) {}
    }

    /** "zh" / "en"；损坏/未知值回到上次已知语言，读取异常也不会突然掉回中文。 */
    static String language(Context c) {
        try {
            String v = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(K_LANGUAGE, "zh");
            String normalized = LanguagePolicy.normalize(v, cachedLanguage);
            cachedLanguage = normalized;
            return normalized;
        } catch (Throwable ignored) {
            return cachedLanguage;
        }
    }

    static void setLanguage(Context c, String v) {
        if (c == null) return;
        String normalized = LanguagePolicy.normalize(v, cachedLanguage);
        cachedLanguage = normalized;
        try { c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(K_LANGUAGE, normalized).apply(); } catch (Throwable ignored) {}
    }
}
