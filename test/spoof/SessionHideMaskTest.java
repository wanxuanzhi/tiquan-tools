package com.dsh.perf.root;

public final class SessionHideMaskTest {
    private static int checks = 0;
    private static void ok(boolean v, String m) {
        checks++;
        if (!v) throw new AssertionError(m);
    }
    public static void main(String[] args) {
        String s = SessionHideMask.script("/dev/dsh-session-1", 4242, "/data/adb/ksu/bin/busybox");
        ok(s.contains("set -e"), "set -e");
        ok(s.contains("mknod"), "whiteout via mknod");
        ok(s.contains("/system/bin/su"), "su whiteout path");
        ok(s.contains("hide_data_upper/adb"), "adb whiteout path");
        ok(s.contains("lowerdir=/data"), "data overlay");
        ok(s.contains("lowerdir=/system/bin"), "system/bin overlay");
        ok(s.contains("nsenter -t \"$PID\""), "namespace mount command");
        ok(!s.contains("resetprop -p"), "no persistent resetprop");
        String v = SessionHideMask.verifyCommand(4242);
        ok(v.contains("nsenter -t 4242 -m"), "verify enters namespace");
        ok(v.contains("/system/bin/su"), "verify su path");
        ok(v.contains("/data/adb/ksu"), "verify ksu dir");
        ok(v.contains("grep -Eq"), "verify mount trace");
        ok(SessionHideMask.suPaths().length == 8, "eight su paths");
        ok(SessionHideMask.traceDirs().length == 4, "four trace dirs");
        System.out.println("SessionHideMaskTest: " + checks + " checks passed");
    }
}
