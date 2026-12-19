package com.dsh.perf.root;

/** 纯 JVM 测试桩：测试通过注入 Runner 执行，不触碰设备/不调用 RootBridge。 */
final class RootBridge {
    static final class CmdResult {
        final int code;
        final String out;
        final boolean timedOut;

        CmdResult(int code, String out, boolean timedOut) {
            this.code = code;
            this.out = out == null ? "" : out;
            this.timedOut = timedOut;
        }
    }

    private RootBridge() {}

    static CmdResult runRoot(String script, int timeoutMs) {
        return new CmdResult(-1, "test stub", false);
    }

    static CmdResult runRootOnce(String script, int timeoutMs) {
        return new CmdResult(-1, "test stub", false);
    }
}
