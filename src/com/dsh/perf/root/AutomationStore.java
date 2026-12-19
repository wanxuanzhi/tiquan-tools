package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;

/**
 * 本地性能自动化配置。只保存布尔规则、包名白名单和预设键，不保存命令。
 * 服务重启时通过启动时间基线识别是否跨开机，避免把重启前的 engaged 状态带过来。
 */
final class AutomationStore {
    private static final String PREFS = "automation_v1";
    private static final String K_ENABLED = "enabled";
    private static final String K_SCREEN_OFF = "rule_screen_off";
    private static final String K_THERMAL = "rule_thermal";
    private static final String K_GAME = "rule_game";
    private static final String K_CHARGING = "rule_charging";
    private static final String K_THRESHOLD = "threshold_c";
    private static final String K_GAMES = "game_packages";
    private static final String K_LAST_RESULT = "last_result";
    private static final String K_ENGAGED = "engaged";
    private static final String K_LAST_TARGET = "last_target";
    private static final String K_BOOT_ID = "boot_id";
    private static final int MAX_GAMES = 20;
    private static final long BOOT_TOLERANCE_MS = 120000L;

    private AutomationStore() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean isEnabled(Context c) { return bool(c, K_ENABLED, false); }
    static void setEnabled(Context c, boolean on) { putBool(c, K_ENABLED, on); }
    static boolean screenOff(Context c) { return bool(c, K_SCREEN_OFF, false); }
    static boolean thermal(Context c) { return bool(c, K_THERMAL, false); }
    static boolean game(Context c) { return bool(c, K_GAME, false); }
    static boolean charging(Context c) { return bool(c, K_CHARGING, false); }
    static void setScreenOff(Context c, boolean on) { putBool(c, K_SCREEN_OFF, on); }
    static void setThermal(Context c, boolean on) { putBool(c, K_THERMAL, on); }
    static void setGame(Context c, boolean on) { putBool(c, K_GAME, on); }
    static void setCharging(Context c, boolean on) { putBool(c, K_CHARGING, on); }

    static boolean anyRule(Context c) {
        return screenOff(c) || thermal(c) || game(c) || charging(c);
    }

    static int threshold(Context c) {
        int v = 75;
        try { v = sp(c).getInt(K_THRESHOLD, 75); } catch (Throwable ignored) {}
        return v < 45 ? 45 : (v > 100 ? 100 : v);
    }

    static void setThreshold(Context c, int v) {
        if (c == null) return;
        int n = v < 45 ? 45 : (v > 100 ? 100 : v);
        try { sp(c).edit().putInt(K_THRESHOLD, n).apply(); } catch (Throwable ignored) {}
    }

    static List<String> games(Context c) {
        List<String> out = new ArrayList<String>();
        String raw = str(c, K_GAMES);
        if (raw == null || raw.length() == 0) return out;
        for (String token : raw.split("[,\\s]+")) {
            String pkg = token == null ? "" : token.trim();
            if (validPackage(pkg) && !out.contains(pkg) && out.size() < MAX_GAMES) out.add(pkg);
        }
        return out;
    }

    static String gamesCsv(Context c) {
        return str(c, K_GAMES);
    }

    static void setGames(Context c, String raw) {
        if (c == null) return;
        List<String> clean = new ArrayList<String>();
        if (raw != null) {
            for (String token : raw.split("[,\\s]+")) {
                String pkg = token == null ? "" : token.trim();
                if (validPackage(pkg) && !clean.contains(pkg) && clean.size() < MAX_GAMES) clean.add(pkg);
            }
        }
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < clean.size(); i++) {
            if (i > 0) b.append(',');
            b.append(clean.get(i));
        }
        try { sp(c).edit().putString(K_GAMES, b.toString()).apply(); } catch (Throwable ignored) {}
    }

    private static boolean validPackage(String p) {
        return p != null && p.length() <= 128
                && p.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+");
    }

    static String lastResult(Context c) {
        String v = str(c, K_LAST_RESULT);
        return v == null ? "" : v;
    }

    static void setLastResult(Context c, String text) {
        if (c == null || text == null) return;
        try { sp(c).edit().putString(K_LAST_RESULT, text).apply(); } catch (Throwable ignored) {}
    }

    static boolean engaged(Context c) { return bool(c, K_ENGAGED, false); }
    static String lastTarget(Context c) { return str(c, K_LAST_TARGET); }

    static void setEngaged(Context c, boolean engaged, String target) {
        if (c == null) return;
        try {
            sp(c).edit().putBoolean(K_ENGAGED, engaged)
                    .putString(K_LAST_TARGET, engaged && target != null ? target : "")
                    .putLong(K_BOOT_ID, bootId())
                    .apply();
        } catch (Throwable ignored) {}
    }

    /** 若系统重启过，清理上一次开机遗留的 engaged 标记；sysfs 调频本就不会跨重启。 */
    static void normalizeBoot(Context c) {
        if (c == null) return;
        try {
            long stored = sp(c).getLong(K_BOOT_ID, 0L);
            long now = bootId();
            if (stored != 0L && Math.abs(now - stored) > BOOT_TOLERANCE_MS) {
                sp(c).edit().putBoolean(K_ENGAGED, false).putString(K_LAST_TARGET, "")
                        .putLong(K_BOOT_ID, now).apply();
            }
        } catch (Throwable ignored) {}
    }

    private static long bootId() {
        return System.currentTimeMillis() - SystemClock.elapsedRealtime();
    }

    static String describe(Context c) {
        StringBuilder b = new StringBuilder();
        b.append("总开关：").append(isEnabled(c) ? "开" : "关")
                .append(" · 服务：").append(AutomationService.isRunning() ? "运行中" : "未运行");
        b.append("\n息屏→省电：").append(screenOff(c) ? "开" : "关")
                .append(" · 高温→均衡：").append(thermal(c) ? "开（≥" + threshold(c) + "°C）" : "关")
                .append("\n游戏→性能：").append(game(c) ? "开" : "关")
                .append(" · 充电→省电：").append(charging(c) ? "开" : "关")
                .append(" · 空闲时恢复自动化基线快照");
        b.append("\n游戏包名：").append(gamesCsv(c).length() == 0 ? "未设置" : gamesCsv(c));
        String last = lastResult(c);
        b.append("\n最近结果：").append(last.length() == 0 ? "无" : last);
        return b.toString();
    }

    private static boolean bool(Context c, String key, boolean fallback) {
        try { return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(key, fallback); } catch (Throwable t) { return fallback; }
    }

    private static void putBool(Context c, String key, boolean value) {
        if (c == null) return;
        try { sp(c).edit().putBoolean(key, value).apply(); } catch (Throwable ignored) {}
    }

    private static String str(Context c, String key) {
        try { return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(key, ""); } catch (Throwable t) { return ""; }
    }
}
