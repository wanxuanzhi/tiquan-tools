package com.dsh.perf.root;

import android.content.Context;

/**
 * 只读前台包名探测，不新增 PACKAGE_USAGE_STATS/Accessibility 权限。
 * 仅在用户启用游戏规则、屏幕亮着时由自动化服务低频调用；无可用通道时失败关闭。
 */
final class ForegroundApp {
    private static final String CMD = "dumpsys window | grep -m1 -E 'mCurrentFocus|mFocusedApp'";
    private static final String FALLBACK = "dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'";

    private ForegroundApp() {}

    static String detect(Context c) {
        if (c == null || !AppIntegrity.isOfficial(c)) return "";
        try { RootBridge.init(c.getApplicationContext()); } catch (Throwable ignored) {}
        try { ShizukuBridge.init(c.getApplicationContext()); } catch (Throwable ignored) {}
        String out = run(c, CMD);
        String pkg = ForegroundAppParser.extractPackage(out);
        if (pkg.length() == 0) {
            out = run(c, FALLBACK);
            pkg = ForegroundAppParser.extractPackage(out);
        }
        return pkg;
    }

    private static String run(Context c, String cmd) {
        try {
            RootBridge.CmdResult r = RootBridge.runRoot(cmd, 4000);
            if (r != null && r.ok() && r.out != null && r.out.trim().length() > 0) return r.out;
        } catch (Throwable ignored) {}
        try {
            if (ShizukuBridge.isServiceReady()) {
                RootBridge.CmdResult r = ShizukuBridge.runShellScriptResult(cmd, 4000);
                if (r != null && r.ok() && r.out != null) return r.out;
            }
        } catch (Throwable ignored) {}
        return "";
    }
}
