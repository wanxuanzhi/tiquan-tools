package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

/** 本机能力包应用记录；只在应用私有目录，不保存能力包原文，不联网。 */
final class CapabilityStore {
    private static final String PREFS = "capability_v1";
    private static final String KEY_APPLIED = "applied";

    private CapabilityStore() {}

    static AppliedPack load(Context context) {
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            return AppliedPack.fromJson(sp.getString(KEY_APPLIED, ""));
        } catch (Throwable e) {
            return null;
        }
    }

    static void save(Context context, AppliedPack applied) {
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_APPLIED, applied == null ? "" : applied.toJson()).apply();
        } catch (Throwable ignored) {}
    }

    static void clear(Context context) {
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .remove(KEY_APPLIED).apply();
        } catch (Throwable ignored) {}
    }
}
