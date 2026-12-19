package com.dsh.perf.root;

public final class TriggerPolicyTest {
    private static int checks = 0;
    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + what);
    }
    public static void main(String[] args) {
        check(TriggerPolicy.allowed("查看挂载", "", "mount | head -20"), "safe read-only script");
        check(TriggerPolicy.allowed("降频", "", "echo powersave > /sys/devices/system/cpu/cpufreq/policy0/scaling_governor"),
                "governor write not flagged");
        check(!TriggerPolicy.allowed("清空 logcat 缓冲区（高风险）", "", "logcat -c"),
                "high-risk name is rejected even when command is not flagged");
        check(!TriggerPolicy.allowed("清空 logcat 缓冲区", "高风险：会清空日志缓冲区", "logcat -c"),
                "high-risk riskNote is rejected");
        check(!TriggerPolicy.allowed("重启 SystemUI", "", "killall com.android.systemui"),
                "killall is rejected");
        check(!TriggerPolicy.allowed("空脚本", "", "   "), "empty body rejected");
        System.out.println("TriggerPolicyTest OK (" + checks + " checks)");
    }
}
