package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/**
 * 本地启动历史（只在本机）。用于动作触发时的动态审计（模块运行/临时 Root）判断短时间
 * 是否多次开机；不联网、不包含账号或设备标识。BootReceiver 与主界面共用。
 */
final class BootHistory {
    private static final String PREFS = "rootkit";
    private static final String KEY_HISTORY = "audit_boot_history";
    private static final String KEY_LAST_BOOT = "audit_last_boot_id";
    private static final String KEY_DERIVED = "audit_derived_boot_count";
    private static final int MAX_RECORDS = 20;

    private BootHistory() {}

    static String currentBootId() {
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(
                    new FileInputStream("/proc/sys/kernel/random/boot_id"), "UTF-8"));
            String line = r.readLine();
            return line == null ? "" : line.trim();
        } catch (Exception e) {
            return "";
        } finally {
            if (r != null) try { r.close(); } catch (Exception ignored) {}
        }
    }

    private static int readBootCount(Context c) {
        try {
            return Settings.Global.getInt(c.getContentResolver(), "boot_count", -1);
        } catch (Throwable e) {
            return -1;
        }
    }

    static synchronized void record(Context context) {
        if (context == null) return;
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String bootId = currentBootId();
            if (bootId.length() == 0) return;
            long wall = System.currentTimeMillis();
            long uptime = SystemClock.elapsedRealtime() / 1000L;
            int bootCount = readBootCount(context);
            JSONArray old = new JSONArray(sp.getString(KEY_HISTORY, "[]"));
            String lastBoot = sp.getString(KEY_LAST_BOOT, "");
            int derived = sp.getInt(KEY_DERIVED, 0);
            boolean newBoot = bootId.length() > 0 && !bootId.equals(lastBoot);
            if (derived <= 0) derived = 1;
            if (newBoot && old.length() > 0) derived++;
            if (bootCount < 0) bootCount = derived;
            if (newBoot || old.length() == 0) {
                JSONObject rec = new JSONObject();
                rec.put("wall", wall);
                rec.put("bootCount", bootCount);
                rec.put("uptime", uptime);
                rec.put("fp", Build.FINGERPRINT == null ? "" : Build.FINGERPRINT);
                old.put(rec);
            }
            int start = Math.max(0, old.length() - MAX_RECORDS);
            JSONArray trim = new JSONArray();
            for (int i = start; i < old.length(); i++) trim.put(old.get(i));
            sp.edit().putString(KEY_HISTORY, trim.toString())
                    .putString(KEY_LAST_BOOT, bootId)
                    .putInt(KEY_DERIVED, derived)
                    .apply();
        } catch (Throwable ignored) {}
    }

    static synchronized List<ModuleSafety.BootRecord> load(Context context) {
        List<ModuleSafety.BootRecord> out = new ArrayList<ModuleSafety.BootRecord>();
        if (context == null) return out;
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONArray arr = new JSONArray(sp.getString(KEY_HISTORY, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                out.add(new ModuleSafety.BootRecord(o.optLong("wall", 0L),
                        o.optInt("bootCount", -1), o.optLong("uptime", 0L),
                        o.optString("fp", "")));
            }
        } catch (Throwable ignored) {}
        return out;
    }
}
