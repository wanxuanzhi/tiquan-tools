package com.dsh.perf.root;

import android.content.Context;

/** 测试桩：不让纯 JVM 测试真正调用 ksud。 */
final class ModuleInstaller {
    static final class Result {
        final boolean ok;
        final String message;
        final String output;

        Result(boolean ok, String message, String output) {
            this.ok = ok;
            this.message = message == null ? "" : message;
            this.output = output == null ? "" : output;
        }
    }

    private ModuleInstaller() {}

    static Result uninstall(Context context, String id) {
        return new Result(false, "测试桩不执行卸载", "");
    }

    static boolean isValidModuleId(String id) {
        return id != null && id.length() <= 64
                && id.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}") && !id.contains("..");
    }
}
