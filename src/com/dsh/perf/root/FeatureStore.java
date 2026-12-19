package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/** 功能启停、首页固定与 Quick Tile 指向；只保存 id，不保存功能数据。 */
final class FeatureStore {
    private static final String PREFS = "feature_plugin_v1";
    private static final String K_PINNED = "pinned_home";
    private static final String K_TILE = "tile_feature";
    private static final String P_ENABLED = "enabled_";
    private static final int MAX_PINS = 12;

    private FeatureStore() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean enabled(Context c, String id) {
        try {
            return sp(c).getBoolean(P_ENABLED + id, defaultEnabled(id));
        } catch (Throwable t) {
            return defaultEnabled(id);
        }
    }

    /** v0.30 的会话伪装/反检测必须由用户在功能详情里明确启用，默认关闭。 */
    static boolean defaultEnabled(String id) {
        return !("overlay_session".equals(id) || "prop_spoof".equals(id)
                || "selinux_session".equals(id) || "anti_detect".equals(id));
    }

    static void setEnabled(Context c, String id, boolean on) {
        try {
            sp(c).edit().putBoolean(P_ENABLED + id, on).apply();
        } catch (Throwable ignored) {}
    }

    static List<String> pinned(Context c) {
        List<String> out = new ArrayList<String>();
        try {
            String raw = sp(c).getString(K_PINNED, "");
            if (raw == null) return out;
            for (String s : raw.split(",")) {
                s = s.trim();
                if (s.length() > 0 && !out.contains(s)) out.add(s);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    static boolean isPinned(Context c, String id) {
        return id != null && pinned(c).contains(id);
    }

    static void setPinned(Context c, String id, boolean on) {
        if (id == null || id.length() == 0) return;
        List<String> list = pinned(c);
        if (on) {
            if (!list.contains(id)) list.add(id);
            while (list.size() > MAX_PINS) list.remove(0);
        } else {
            list.remove(id);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(list.get(i));
        }
        try { sp(c).edit().putString(K_PINNED, sb.toString()).apply(); } catch (Throwable ignored) {}
    }

    static String tileFeature(Context c) {
        try { return sp(c).getString(K_TILE, ""); } catch (Throwable t) { return ""; }
    }

    static void setTileFeature(Context c, String id) {
        try { sp(c).edit().putString(K_TILE, id == null ? "" : id).apply(); } catch (Throwable ignored) {}
    }
}
