package com.dsh.perf.root;

/** 自动化规则优先级、回差与 dumpsys 包名解析的纯 JVM 回归。 */
public final class AutomationPolicyTest {
    private static int checks;

    public static void main(String[] args) {
        AutomationPolicy.Config cfg = new AutomationPolicy.Config();
        AutomationPolicy.Input in = new AutomationPolicy.Input();
        AutomationPolicy.Memory mem = new AutomationPolicy.Memory();

        in.screenOn = true;
        AutomationPolicy.Decision d = decide(cfg, in, mem);
        check(d.targetPreset == null && d.activeRule == null, "no rules -> no target");

        cfg.screenOff = true;
        in.screenOn = false;
        d = decide(cfg, in, mem);
        check("powersave".equals(d.targetPreset), "screen off -> powersave");
        check("screen_off".equals(d.activeRule), "screen off rule label");
        in.screenOn = true;
        d = decide(cfg, in, mem);
        check(d.targetPreset == null, "screen on -> no target");

        cfg.screenOff = false;
        cfg.thermal = true;
        cfg.thresholdC = 75;
        in.tempC = 74.9f;
        in.temperatureValid = true;
        d = decide(cfg, in, mem);
        check(d.targetPreset == null && !d.thermalLatched, "below threshold -> no thermal");
        in.tempC = 75f;
        d = decide(cfg, in, mem);
        check("balanced".equals(d.targetPreset) && d.thermalLatched, "at threshold -> balanced");
        in.tempC = 73f;
        AutomationPolicy.Memory latched = new AutomationPolicy.Memory();
        latched.thermalLatched = true;
        d = decide(cfg, in, latched);
        check("balanced".equals(d.targetPreset) && d.thermalLatched, "hysteresis keeps within 3C");
        mem.thermalLatched = true;
        in.tempC = 72f;
        d = decide(cfg, in, mem);
        check(d.targetPreset == null && !d.thermalLatched, "at threshold-3C clears latch");
        in.tempC = 74f;
        mem.thermalLatched = true;
        d = decide(cfg, in, mem);
        check("balanced".equals(d.targetPreset), "previous latch active until clear point");

        // priority: screen off > thermal > game > charging
        cfg = new AutomationPolicy.Config();
        cfg.screenOff = true;
        cfg.thermal = true;
        cfg.game = true;
        cfg.charging = true;
        in = new AutomationPolicy.Input();
        in.screenOn = false;
        in.temperatureValid = true;
        in.tempC = 80f;
        in.gameForeground = true;
        in.charging = true;
        d = decide(cfg, in, new AutomationPolicy.Memory());
        check("powersave".equals(d.targetPreset) && "screen_off".equals(d.activeRule),
                "screen-off outranks all");
        in.screenOn = true;
        d = decide(cfg, in, new AutomationPolicy.Memory());
        check("balanced".equals(d.targetPreset) && "thermal".equals(d.activeRule),
                "thermal outranks game/charging");
        in.tempC = 70f;
        d = decide(cfg, in, new AutomationPolicy.Memory());
        check("performance".equals(d.targetPreset) && "game".equals(d.activeRule),
                "game outranks charging");
        in.gameForeground = false;
        d = decide(cfg, in, new AutomationPolicy.Memory());
        check("powersave".equals(d.targetPreset) && "charging".equals(d.activeRule),
                "charging -> powersave");

        cfg.thermal = false;
        in.tempC = 99f;
        d = decide(cfg, in, new AutomationPolicy.Memory());
        check(!d.thermalLatched, "disabled thermal resets latch");
        cfg.game = false;
        cfg.charging = false;
        d = decide(cfg, in, new AutomationPolicy.Memory());
        check(d.targetPreset == null, "all disabled -> no target");
        check("balanced".equals(AutomationPolicy.normalizeBaseline("gaming")),
                "unknown baseline falls back to balanced");
        check("powersave".equals(AutomationPolicy.normalizeBaseline("powersave")),
                "known baseline accepted");

        // foreground dumpsys parsing
        String dumpsys = "  mResumedActivity: ActivityRecord{123 u0 com.tencent.tmgp.cod/.Main t9}\n"
                + "  topResumedActivity=ActivityRecord{456 u0 com.example.game/com.example.game.Main t10}\n";
        check("com.tencent.tmgp.cod".equals(ForegroundAppParser.extractPackage(dumpsys)),
                "parse mResumedActivity package");
        check("com.example.game".equals(ForegroundAppParser.extractPackage(
                        "mCurrentFocus=Window{1 u0 com.example.game/com.example.game.Main}")),
                "parse mCurrentFocus package");
        check("com.android.systemui".equals(ForegroundAppParser.extractPackage(
                        "mCurrentFocus=Window{1 u0 com.android.systemui/.Shade}")),
                "parse other foreground package");
        check("".equals(ForegroundAppParser.extractPackage(null)), "null dumpsys");
        check("".equals(ForegroundAppParser.extractPackage("no focus line here")), "no package");

        System.out.println("automation policy checks: " + checks + " passed");
    }

    private static AutomationPolicy.Decision decide(AutomationPolicy.Config cfg,
                                                     AutomationPolicy.Input in,
                                                     AutomationPolicy.Memory mem) {
        return AutomationPolicy.evaluate(cfg, in, mem);
    }

    private static void check(boolean ok, String name) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + name);
    }
}
