package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 可选 AI 增强的本机配置。与原有“联网模型诊断”完全分开存储（独立 prefs 和
 * Keystore 别名），避免两个页面互相覆盖；AI 增强默认关闭，每次发送前仍必须预览确认。
 */
final class AiSettings {
    private static final String PREFS = "ai_settings";
    private static final String K_ENABLED = "ai_enhance_enabled";
    private static final String K_MAX_TOKENS = "ai_max_tokens";
    private static final String K_PRICE_IN = "ai_price_in_per_m";
    private static final String K_PRICE_OUT = "ai_price_out_per_m";
    private static final String K_CALL_LOG = "ai_call_log";
    static final String DEFAULT_BASE = "";
    static final String DEFAULT_MODELS = "";
    private static final int MAX_LOG_LINES = 20;

    private AiSettings() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean isEnabled(Context c) {
        try { return prefs(c).getBoolean(K_ENABLED, false); } catch (Throwable e) { return false; }
    }

    static void setEnabled(Context c, boolean on) {
        try { prefs(c).edit().putBoolean(K_ENABLED, on).apply(); } catch (Throwable ignored) {}
    }

    static String base(Context c) {
        try { return prefs(c).getString("base", DEFAULT_BASE); } catch (Throwable e) { return DEFAULT_BASE; }
    }

    static String models(Context c) {
        try { return prefs(c).getString("models", DEFAULT_MODELS); } catch (Throwable e) { return DEFAULT_MODELS; }
    }

    static int maxTokens(Context c) {
        try { return AiBudget.clampTokens(prefs(c).getInt(K_MAX_TOKENS, AiBudget.DEFAULT_TOKENS)); }
        catch (Throwable e) { return AiBudget.DEFAULT_TOKENS; }
    }

    static String priceInText(Context c) {
        try { return prefs(c).getString(K_PRICE_IN, "0"); } catch (Throwable e) { return "0"; }
    }

    static String priceOutText(Context c) {
        try { return prefs(c).getString(K_PRICE_OUT, "0"); } catch (Throwable e) { return "0"; }
    }

    static double priceIn(Context c) { return parsePrice(priceInText(c)); }
    static double priceOut(Context c) { return parsePrice(priceOutText(c)); }

    static double parsePrice(String text) {
        try {
            double v = Double.parseDouble(text == null ? "0" : text.trim());
            if (v < 0 || v > 1000000.0) return 0.0;
            return v;
        } catch (Throwable e) {
            return 0.0;
        }
    }

    /** 保存接口配置；Key 只进 Keystore。空 Key 会清掉旧 Key。 */
    static void saveEndpoint(Context c, String base, String models, String key) {
        prefs(c).edit()
                .putString("base", base == null ? "" : base.trim())
                .putString("models", models == null ? "" : models.trim())
                .apply();
        AiKeyStore.saveKey(c, key == null ? "" : key);
    }

    static void saveBudget(Context c, int maxTokens, String priceIn, String priceOut) {
        prefs(c).edit()
                .putInt(K_MAX_TOKENS, AiBudget.clampTokens(maxTokens))
                .putString(K_PRICE_IN, priceIn == null ? "0" : priceIn.trim())
                .putString(K_PRICE_OUT, priceOut == null ? "0" : priceOut.trim())
                .apply();
    }

    static String apiKey(Context c) {
        try { return AiKeyStore.loadKey(c); } catch (Throwable e) { return ""; }
    }

    static void recordCall(Context c, String model, int inputTokens, int maxTokens,
                           boolean ok, String note) {
        try {
            String time = new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date());
            String line = time + " | " + (model == null || model.length() == 0 ? "?" : model)
                    + " | in≈" + inputTokens + " | maxOut=" + maxTokens
                    + " | " + (ok ? "ok" : "fail")
                    + (note == null || note.length() == 0 ? "" : " | " + shortNote(note));
            String old = prefs(c).getString(K_CALL_LOG, "");
            StringBuilder sb = new StringBuilder();
            String[] lines = old.split("\n");
            int start = Math.max(0, lines.length - (MAX_LOG_LINES - 1));
            for (int i = start; i < lines.length; i++) {
                if (lines[i].trim().length() > 0) sb.append(lines[i]).append('\n');
            }
            sb.append(line);
            prefs(c).edit().putString(K_CALL_LOG, sb.toString()).apply();
        } catch (Throwable ignored) {}
    }

    static String callLog(Context c) {
        try { return prefs(c).getString(K_CALL_LOG, ""); } catch (Throwable e) { return ""; }
    }

    static void clearCallLog(Context c) {
        try { prefs(c).edit().remove(K_CALL_LOG).apply(); } catch (Throwable ignored) {}
    }

    private static String shortNote(String s) {
        String t = s.replace('\n', ' ').replace('\r', ' ');
        return t.length() > 100 ? t.substring(0, 100) + "…" : t;
    }
}
