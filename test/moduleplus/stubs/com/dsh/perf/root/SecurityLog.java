package com.dsh.perf.root;

import android.content.Context;

/** 测试桩：纯 JVM 测试不做文件写入。 */
final class SecurityLog {
    private SecurityLog() {}

    static void add(Context context, String action, String detail) {}

    static String read(Context context) {
        return "";
    }
}
