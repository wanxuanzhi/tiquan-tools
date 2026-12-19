package com.dsh.perf.root;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 电池详情抽屉的只读数据层：ACTION_BATTERY_CHANGED 粘性广播 + BatteryManager 标准属性，
 * 原始读数复用 {@link DeviceTools#battery(Context)}。不申请权限、不写系统设置、不需要 Root；
 * 读不到的字段统一返回“不可用”，不编造数值。
 */
final class BatteryDetailHelper {
    private static final String UNAVAILABLE = "不可用";

    static final class Snapshot {
        boolean broadcastOk;
        boolean managerOk;
        boolean available;
        int level = Integer.MIN_VALUE;
        int scale = Integer.MIN_VALUE;
        int pct = -1;
        int status = -1;
        int health = -1;
        int voltageMv = -1;
        int plugged = -1;
        int rawTempTenths = Integer.MIN_VALUE;
        float tempC = -1f;
        float powerW = -1f;
        int currentUa = Integer.MIN_VALUE;
        int chargeCounterUah = Integer.MIN_VALUE;
        int cycleCount = -1;
        String cycleSource = "";
        String cycleUnavailable = "";
        String technology = "";
        String sourceText = "";
        final List<String> raw = new ArrayList<String>();
    }

    private BatteryDetailHelper() {}

    static Snapshot read(Context context) {
        Snapshot s = new Snapshot();
        Context app = context == null ? null : context.getApplicationContext();
        if (app == null) app = context;

        Intent intent = null;
        String intentError = "";
        try {
            if (app != null) {
                intent = app.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (intent == null) intentError = "未收到粘性广播";
            } else {
                intentError = "Context 为空";
            }
        } catch (Throwable t) {
            intentError = "粘性广播读取失败：" + t.getClass().getSimpleName();
        }
        BatteryManager bm = null;
        String bmError = "";
        try {
            if (app != null) bm = (BatteryManager) app.getSystemService(Context.BATTERY_SERVICE);
            if (bm == null) bmError = "BatteryManager 不可用";
        } catch (Throwable t) {
            bmError = "BatteryManager 获取失败：" + t.getClass().getSimpleName();
        }
        s.broadcastOk = intent != null;
        s.managerOk = bm != null;

        int rawTemp = Integer.MIN_VALUE;
        if (intent != null) {
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, Integer.MIN_VALUE);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, Integer.MIN_VALUE);
            s.level = level;
            s.scale = scale;
            if (level >= 0 && scale > 0) {
                int p = Math.round(level * 100f / scale);
                s.pct = Math.max(0, Math.min(100, p));
            }
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            if (status >= 0) s.status = status;
            int health = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1);
            if (health >= 0) s.health = health;
            rawTemp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
            s.rawTempTenths = rawTemp;
            if (rawTemp != Integer.MIN_VALUE) {
                float c = rawTemp / 10f; // EXTRA_TEMPERATURE：0.1°C
                if (c > 0f && c <= 100f) s.tempC = c;
            }
            int voltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
            if (voltage > 0) s.voltageMv = voltage;
            int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1);
            if (plugged >= 0) s.plugged = plugged;
            try {
                String tech = intent.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY);
                if (tech != null) s.technology = tech.trim();
            } catch (Throwable ignored) {}
        }

        int capacity = batteryProperty(bm, BatteryManager.BATTERY_PROPERTY_CAPACITY);
        if (s.pct < 0 && capacity >= 0 && capacity <= 100) s.pct = capacity;
        int current = batteryProperty(bm, BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        if (current != Integer.MIN_VALUE && current != 0) s.currentUa = current;
        int charge = batteryProperty(bm, BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
        if (charge != Integer.MIN_VALUE && charge >= 0) s.chargeCounterUah = charge;

        if (s.voltageMv > 0 && s.currentUa != Integer.MIN_VALUE) {
            // 电池端功率粗算：|电压(mV) × 电流(µA)| / 1e9 = W；只反映电池端，不是 SoC 功耗。
            s.powerW = (float) (Math.abs((long) s.voltageMv * (long) s.currentUa) / 1_000_000_000.0);
        }

        StringBuilder src = new StringBuilder();
        if (intent != null) src.append("ACTION_BATTERY_CHANGED 粘性广播");
        if (bm != null) {
            if (src.length() > 0) src.append(" + ");
            src.append("BatteryManager");
        }
        if (src.length() == 0) src.append(UNAVAILABLE).append("（")
                .append(intentError).append("；").append(bmError).append("）");
        s.sourceText = src.toString();
        s.available = s.pct >= 0;

        s.raw.add("来源：" + s.sourceText);
        s.raw.add("level=" + rawInt(s.level) + " scale=" + rawInt(s.scale));
        s.raw.add("BatteryManager capacity=" + rawInt(capacity));
        s.raw.add("BatteryManager current_now=" + rawInt(current) + " µA");
        s.raw.add("BatteryManager charge_counter=" + rawInt(charge) + " µAh");
        s.raw.add("EXTRA_STATUS=" + s.status + " EXTRA_HEALTH=" + s.health
                + " EXTRA_VOLTAGE=" + s.voltageMv + " mV");
        s.raw.add("EXTRA_TEMPERATURE=" + (rawTemp == Integer.MIN_VALUE
                ? "未提供" : rawTemp + "（0.1°C）"));
        s.raw.add("EXTRA_PLUGGED=" + s.plugged + " EXTRA_TECHNOLOGY="
                + (s.technology.length() == 0 ? "未提供" : s.technology));
        s.raw.add("广播：" + (intent == null ? intentError : "可用")
                + "；BatteryManager：" + (bm == null ? bmError : "可用"));

        try {
            List<String> detail = DeviceTools.battery(app);
            if (detail != null) s.raw.addAll(detail);
        } catch (Throwable ignored) {}

        // 循环次数只在系统/节点真实提供时显示；优先采用 DeviceTools 已标注来源的结果。
        for (int i = 0; i < s.raw.size(); i++) {
            String line = s.raw.get(i);
            if (line == null || !line.startsWith("电池循环次数：")) continue;
            String rest = line.substring("电池循环次数：".length());
            if (rest.contains(UNAVAILABLE)) {
                s.cycleUnavailable = rest;
            } else {
                int paren = rest.indexOf('（');
                String num = paren >= 0 ? rest.substring(0, paren) : rest;
                try {
                    s.cycleCount = Integer.parseInt(num.trim());
                } catch (Throwable ignored) {}
                if (paren >= 0) {
                    String source = rest.substring(paren + 1);
                    if (source.endsWith("）")) source = source.substring(0, source.length() - 1);
                    source = source.trim();
                    if (source.startsWith("来源：")) source = source.substring("来源：".length()).trim();
                    s.cycleSource = source;
                }
            }
            break;
        }
        return s;
    }

    private static int batteryProperty(BatteryManager bm, int property) {
        if (bm == null) return Integer.MIN_VALUE;
        try {
            return bm.getIntProperty(property);
        } catch (Throwable t) {
            return Integer.MIN_VALUE;
        }
    }

    private static String rawInt(int value) {
        return value == Integer.MIN_VALUE ? "不可用" : String.valueOf(value);
    }

    // ------------------------------------------------------------ 展示/复制格式化

    static String pctText(Snapshot s) {
        return s != null && s.pct >= 0 ? s.pct + "%" : UNAVAILABLE;
    }

    static String tempText(Snapshot s) {
        return s != null && s.tempC >= 0f ? String.format(Locale.US, "%.1f °C", s.tempC) : UNAVAILABLE;
    }

    static String voltageText(Snapshot s) {
        return s != null && s.voltageMv > 0
                ? String.format(Locale.US, "%.3f V", s.voltageMv / 1000.0) : UNAVAILABLE;
    }

    static String currentText(Snapshot s) {
        if (s == null || s.currentUa == Integer.MIN_VALUE) return UNAVAILABLE;
        long ma = Math.round(s.currentUa / 1000.0);
        return String.format(Locale.US, "%+d mA", ma);
    }

    static String chargeCounterText(Snapshot s) {
        if (s == null || s.chargeCounterUah == Integer.MIN_VALUE) return UNAVAILABLE;
        return String.format(Locale.US, "%.1f mAh", s.chargeCounterUah / 1000.0);
    }

    static String cycleText(Snapshot s) {
        return s != null && s.cycleCount >= 0 ? s.cycleCount + " 次" : UNAVAILABLE;
    }

    static String healthText(Snapshot s) {
        return s != null && s.health >= 0 ? DeviceTools.batteryHealthText(s.health) : UNAVAILABLE;
    }

    static String statusText(Snapshot s) {
        return s != null && s.status >= 0 ? BatteryReader.statusText(s.status) : UNAVAILABLE;
    }

    static String pluggedText(Snapshot s) {
        return s != null && s.plugged >= 0 ? DeviceTools.pluggedText(s.plugged) : UNAVAILABLE;
    }

    static String technologyText(Snapshot s) {
        return s != null && s.technology != null && s.technology.length() > 0
                ? s.technology : UNAVAILABLE;
    }

    static String powerText(Snapshot s) {
        return s != null && s.powerW >= 0f
                ? String.format(Locale.US, "%.2f W", s.powerW) : UNAVAILABLE;
    }

    static String rawText(Snapshot s) {
        if (s == null || s.raw.isEmpty()) return "没有读到原始数据。";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.raw.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(s.raw.get(i));
        }
        return sb.toString();
    }

    /** 复制全部：核心指标 + 单位/方向说明 + 真实来源 + 原始读数。 */
    static String formatAll(Snapshot s) {
        if (s == null) return "电池信息：不可用";
        StringBuilder sb = new StringBuilder();
        sb.append("电池信息\n");
        sb.append("电量：").append(pctText(s)).append('\n');
        sb.append("充电状态：").append(statusText(s)).append('\n');
        sb.append("电池端功率：").append(powerText(s));
        if (s.powerW >= 0f) sb.append("（|电压×电流| 粗算，非 SoC 功耗）");
        sb.append('\n');
        sb.append("电压：").append(voltageText(s)).append('\n');
        sb.append("电池温度：").append(tempText(s)).append('\n');
        sb.append("健康度：").append(healthText(s)).append('\n');
        sb.append("循环次数：").append(cycleText(s));
        if (s.cycleCount >= 0 && s.cycleSource.length() > 0) {
            sb.append("（来源：").append(s.cycleSource).append("）");
        } else if (s.cycleCount < 0 && s.cycleUnavailable.length() > 0) {
            // cycleUnavailable 形如“不可用（原因）”；“不可用”已由 cycleText 输出，避免重复。
            String extra = s.cycleUnavailable;
            if (extra.startsWith(UNAVAILABLE)) extra = extra.substring(UNAVAILABLE.length());
            sb.append(extra);
        }
        sb.append('\n');
        sb.append("瞬时电流：").append(currentText(s))
                .append("（BatteryManager current_now；正值=充电，负值=放电）\n");
        sb.append("充电计数器：").append(chargeCounterText(s))
                .append("（BatteryManager charge_counter）\n");
        sb.append("电池技术：").append(technologyText(s)).append('\n');
        sb.append("外接电源：").append(pluggedText(s)).append('\n');
        sb.append("数据来源：").append(s.sourceText == null ? UNAVAILABLE : s.sourceText).append('\n');
        sb.append("\n原始数据：\n").append(rawText(s));
        return sb.toString();
    }
}
