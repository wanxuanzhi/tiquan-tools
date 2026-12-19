package com.dsh.perf.root;

/** GPU 频率单位解析、0=空闲、缓存与 3 次失败门限的纯 JVM 回归。 */
public final class GpuClockPolicyTest {
    private static int checks;

    public static void main(String[] args) {
        units();
        cacheAndThreshold();
        zeroIsIdle();
        recovery();
        unauthorizedAndSelinux();
        hysteresis();
        System.out.println("GpuClockPolicyTest: " + checks + " checks passed");
    }

    private static void units() {
        check(GpuClockPolicy.parseMhz("770000000") == 770L, "Hz raw -> MHz");
        check(GpuClockPolicy.parseMhz("770000") == 770L, "kHz raw -> MHz");
        check(GpuClockPolicy.parseMhz("770") == 770L, "MHz raw -> MHz");
        check(GpuClockPolicy.parseMhz("770 MHz") == 770L, "MHz unit");
        check(GpuClockPolicy.parseMhz("1.20 GHz") == 1200L, "GHz unit");
        check(GpuClockPolicy.parseMhz("770000000 Hz") == 770L, "Hz unit");
        check(GpuClockPolicy.parseMhz("390000 0 0 0") == 390L, "multi-value vendor line");
        check(GpuClockPolicy.parseMhz("0 0 770000000") == 770L, "leading zero skipped");
        check(GpuClockPolicy.parseMhz("0") == 0L, "zero is a valid reading");
        check(GpuClockPolicy.parseMhz("") == -1L, "empty text is invalid");
        check(GpuClockPolicy.parseMhz("no number") == -1L, "no number is invalid");
        check(GpuClockPolicy.parseMhz("999999999999") == -1L, "implausible value rejected");
    }

    private static void cacheAndThreshold() {
        GpuClockPolicy p = new GpuClockPolicy();
        GpuClockPolicy.Snapshot s = p.snapshot(1000L, false);
        check("读取中".equals(s.value), "initial state is reading, not dash");
        check(!p.hasValid(), "no cached value yet");

        p.accept(770L, "/sys/class/kgsl/kgsl-3d0/gpuclk", true, 1000L);
        s = p.snapshot(1500L, false);
        check("770 MHz".equals(s.value), "fresh value shown");
        check("".equals(s.badge), "fresh value has no state badge");
        check("实时".equals(s.state), "fresh state");
        check(p.failStreak() == 0, "success clears failures");

        p.fail(GpuClockPolicy.REASON_PERMISSION, 3000L);
        s = p.snapshot(4000L, false);
        check("770 MHz".equals(s.value), "first failure keeps last valid value");
        check("缓存".equals(s.badge), "first failure marks cached");
        check("缓存".equals(s.state), "cached state");

        p.fail(GpuClockPolicy.REASON_PERMISSION, 4500L);
        s = p.snapshot(5000L, false);
        check("770 MHz".equals(s.value), "second failure still cached");
        check("缓存".equals(s.badge), "second failure still cached badge");
        check(p.failStreak() == 2, "failure count 2");

        p.fail(GpuClockPolicy.REASON_PERMISSION, 6000L);
        s = p.snapshot(6500L, false);
        check("不可用".equals(s.value), "third failure shows unavailable");
        check("权限不足".equals(s.badge), "third failure exposes reason badge");
        check(s.unavailable, "unavailable flag");
        check(p.failStreak() == 3, "failure count 3");
        check(p.lastMhz() == 770L, "last valid value retained in diagnostics");
        check("/sys/class/kgsl/kgsl-3d0/gpuclk".equals(p.lastPath()), "last path retained");
    }

    private static void zeroIsIdle() {
        GpuClockPolicy p = new GpuClockPolicy();
        p.accept(0L, "/sys/class/devfreq/gpu/cur_freq", false, 1000L);
        GpuClockPolicy.Snapshot s = p.snapshot(1500L, false);
        check("—".equals(s.value), "idle hides the 0 MHz value");
        check("空闲".equals(s.badge), "zero is marked idle");
        check("实时".equals(s.state), "zero is a successful reading");
        check(p.failStreak() == 0, "zero resets failures");

        p.fail(GpuClockPolicy.REASON_TIMEOUT, 2000L);
        s = p.snapshot(2500L, false);
        check("—".equals(s.value), "idle value stays hidden on a transient failure");
        check("缓存".equals(s.badge), "idle cached badge");
    }

    private static void recovery() {
        GpuClockPolicy p = new GpuClockPolicy();
        p.accept(770L, "a", false, 1000L);
        p.fail(GpuClockPolicy.REASON_NO_NODE, 2000L);
        p.fail(GpuClockPolicy.REASON_NO_NODE, 3000L);
        p.fail(GpuClockPolicy.REASON_NO_NODE, 4000L);
        check("不可用".equals(p.snapshot(4500L, false).value), "three misses unavailable");
        p.accept(900L, "b", false, 5000L);
        GpuClockPolicy.Snapshot s = p.snapshot(5500L, false);
        check("900 MHz".equals(s.value) && "".equals(s.badge), "success recovers");
        check(p.failStreak() == 0, "recovery resets failures");
        check("b".equals(p.lastPath()), "recovery updates path");
    }

    private static void unauthorizedAndSelinux() {
        GpuClockPolicy p = new GpuClockPolicy();
        p.fail(GpuClockPolicy.REASON_UNAUTHORIZED, 1000L);
        p.fail(GpuClockPolicy.REASON_UNAUTHORIZED, 2000L);
        GpuClockPolicy.Snapshot s = p.snapshot(2500L, false);
        check("读取中".equals(s.value), "first two misses do not show dash/unavailable");
        p.fail(GpuClockPolicy.REASON_UNAUTHORIZED, 3000L);
        s = p.snapshot(3500L, false);
        check("不可用".equals(s.value), "three unauthorized misses unavailable");
        check("未授权".equals(s.badge), "authorization reason badge");

        GpuClockPolicy q = new GpuClockPolicy();
        q.fail(GpuClockPolicy.REASON_SELINUX, 1000L);
        q.fail(GpuClockPolicy.REASON_SELINUX, 2000L);
        q.fail(GpuClockPolicy.REASON_SELINUX, 3000L);
        s = q.snapshot(3500L, false);
        check("SELinux 拒绝".equals(s.badge), "SELinux reason badge");
        check("no node".equals(GpuClockPolicy.reasonLabel(GpuClockPolicy.REASON_NO_NODE, true)),
                "English no-node label");
    }

    private static void hysteresis() {
        GpuClockPolicy p = new GpuClockPolicy();
        p.accept(990L, "x", false, 1000L);
        check("990 MHz".equals(p.snapshot(1000L, false).value), "sub-GHz starts in MHz");
        p.accept(1010L, "x", false, 2000L);
        check("1010 MHz".equals(p.snapshot(2000L, false).value), "MHz sticks below 1020");
        p.accept(1020L, "x", false, 3000L);
        check("1.02 GHz".equals(p.snapshot(3000L, false).value), "switches to GHz at 1020");
        p.accept(990L, "x", false, 4000L);
        check("0.99 GHz".equals(p.snapshot(4000L, false).value), "GHz sticks above 980");
        p.accept(979L, "x", false, 5000L);
        check("979 MHz".equals(p.snapshot(5000L, false).value), "switches to MHz below 980");
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + what);
    }
}
