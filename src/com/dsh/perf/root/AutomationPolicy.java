package com.dsh.perf.root;

/**
 * 纯 Java 的本地自动化判定：不读系统、不写系统，方便主机回归。
 * 规则优先级固定为：息屏 → 高温 → 游戏前台 → 充电。高温使用 3°C 回差避免抖动。
 * 没有规则命中时返回 null，由服务决定是否回退到用户定义的空闲预设。
 */
final class AutomationPolicy {
    static final String RULE_SCREEN_OFF = "screen_off";
    static final String RULE_THERMAL = "thermal";
    static final String RULE_GAME = "game";
    static final String RULE_CHARGING = "charging";

    static final String PRESET_POWERSAVE = "powersave";
    static final String PRESET_BALANCED = "balanced";
    static final String PRESET_PERFORMANCE = "performance";
    static final int HYSTERESIS_C = 3;

    static final class Config {
        boolean screenOff;
        boolean thermal;
        boolean game;
        boolean charging;
        int thresholdC = 75;
    }

    static final class Input {
        boolean screenOn;
        boolean charging;
        boolean gameForeground;
        boolean temperatureValid;
        float tempC;
    }

    static final class Memory {
        boolean thermalLatched;
    }

    static final class Decision {
        final String targetPreset;
        final String activeRule;
        final boolean thermalLatched;

        Decision(String targetPreset, String activeRule, boolean thermalLatched) {
            this.targetPreset = targetPreset;
            this.activeRule = activeRule;
            this.thermalLatched = thermalLatched;
        }
    }

    private AutomationPolicy() {}

    static Decision evaluate(Config cfg, Input in, Memory previous) {
        if (cfg == null || in == null) return new Decision(null, null, false);
        boolean latched = previous != null && previous.thermalLatched;
        if (!cfg.thermal) {
            latched = false;
        } else if (in.temperatureValid) {
            if (in.tempC >= cfg.thresholdC) latched = true;
            else if (in.tempC <= cfg.thresholdC - HYSTERESIS_C) latched = false;
        }

        String target = null;
        String rule = null;
        if (cfg.screenOff && !in.screenOn) {
            target = PRESET_POWERSAVE;
            rule = RULE_SCREEN_OFF;
        } else if (latched) {
            target = PRESET_BALANCED;
            rule = RULE_THERMAL;
        } else if (cfg.game && in.gameForeground) {
            target = PRESET_PERFORMANCE;
            rule = RULE_GAME;
        } else if (cfg.charging && in.charging) {
            target = PRESET_POWERSAVE;
            rule = RULE_CHARGING;
        }
        return new Decision(target, rule, latched);
    }

    /** 离线配置校验：只接受本版认识的预设键。 */
    static String normalizeBaseline(String preset) {
        if (PRESET_POWERSAVE.equals(preset) || PRESET_PERFORMANCE.equals(preset)
                || PRESET_BALANCED.equals(preset)) return preset;
        return PRESET_BALANCED;
    }
}
