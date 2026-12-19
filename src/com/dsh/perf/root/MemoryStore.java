package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * SharedPreferences 封装：本机成功/失败记忆与最近一次向导日志。
 * 全部在应用私有目录，不写入外部存储，不联网。
 */
final class MemoryStore {
    private static final String PREFS = "local_memory_v1";
    private static final String KEY_MEMORY = "memory";
    private static final String KEY_LAST_LOG = "last_attempt_log";
    private static final String KEY_LAST_TIME = "last_attempt_time";
    private static final int MAX_LOG_CHARS = 96 * 1024;

    private MemoryStore() {}

    static LocalMemory load(Context context) {
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            return LocalMemory.parse(sp.getString(KEY_MEMORY, ""));
        } catch (Throwable e) {
            return LocalMemory.empty();
        }
    }

    static void save(Context context, LocalMemory memory) {
        if (context == null || memory == null) return;
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_MEMORY, memory.serialize()).apply();
        } catch (Throwable ignored) {}
    }

    static void record(Context context, String deviceKey, String engine,
                       String profile, boolean success) {
        if (context == null || deviceKey == null || deviceKey.length() == 0) return;
        LocalMemory memory = load(context);
        memory.record(deviceKey, profile, engine, success, System.currentTimeMillis());
        save(context, memory);
    }

    /** 保存最近一次向导日志（已由调用方过滤/截断），用于离线诊断和“载入最近日志”。 */
    static void saveLastAttempt(Context context, String text) {
        if (context == null || text == null) return;
        String out = text.length() > MAX_LOG_CHARS
                ? text.substring(text.length() - MAX_LOG_CHARS) : text;
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_LAST_LOG, out)
                    .putLong(KEY_LAST_TIME, System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {}
    }

    static String lastAttempt(Context context) {
        try {
            return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_LAST_LOG, "");
        } catch (Throwable e) {
            return "";
        }
    }

    static long lastAttemptTime(Context context) {
        try {
            return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getLong(KEY_LAST_TIME, 0L);
        } catch (Throwable e) {
            return 0L;
        }
    }
}
