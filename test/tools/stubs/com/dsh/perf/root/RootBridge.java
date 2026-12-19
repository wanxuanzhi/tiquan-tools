package com.dsh.perf.root;

/** 主机测试用的最小 RootBridge 桩；不调用 Root/Shizuku，也不会触碰设备。 */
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

        boolean ok() {
            return !timedOut && code == 0;
        }
    }

    private RootBridge() {}

    static CmdResult runRoot(String script, int timeoutMs) {
        return new CmdResult(-1, "主机测试桩：无 Root", false);
    }
}
