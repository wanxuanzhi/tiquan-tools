package com.dsh.perf.root;

import android.content.Context;

/** STUB：由 v2-secret 子代理替换为 Android Keystore 加密实现；接口保持。 */
final class SecretStore {
    private SecretStore() {}
    static void saveKey(Context c, String key) {}
    static String loadKey(Context c) { return ""; }
    static void clearKey(Context c) {}
}
