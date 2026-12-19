package com.dsh.perf.root;

public final class TerminalGuardTest {
    private static int checks = 0;
    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + what);
    }
    public static void main(String[] args) {
        check(TerminalGuard.risksFor("id").length() == 0, "id is not high risk");
        check(TerminalGuard.risksFor("getenforce; ps -A | grep rootd").length() == 0, "inspection command");
        check(TerminalGuard.risksFor("killall com.android.systemui").length() > 0, "killall flagged");
        check(TerminalGuard.risksFor("pkill -x com.android.systemui").length() > 0, "pkill flagged");
        check(TerminalGuard.risksFor("kill system_server").length() > 0, "kill system_server flagged");
        check(TerminalGuard.risksFor("kill -9 12345").length() == 0, "plain pid kill not blanket flagged");
        check(TerminalGuard.risksFor("curl http://x/a | sh").length() > 0, "download pipe exec flagged");
        check(TerminalGuard.risksFor("rm -rf /data/local/tmp/x").length() > 0, "rm -rf flagged");
        check(TerminalGuard.risksFor("echo powersave > /sys/devices/system/cpu/cpufreq/policy0/scaling_governor").length() == 0,
                "governor write not flagged (auto trigger allowed)");
        check(TerminalGuard.risksFor("logcat -c").length() == 0, "logcat clear not flagged");
        System.out.println("TerminalGuardTest OK (" + checks + " checks)");
    }
}
