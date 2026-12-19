package com.dsh.perf.root;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;

import java.util.Locale;

/**
 * 通过 ACTION_BATTERY_CHANGED 粘性广播与 BatteryManager 只读读取电量、温度与充电状态。
 * 不注册常驻接收器，不需要任何新权限。
 */
final class BatteryReader {
    static final class State {
        int pct = -1;
        float tempC = -1f;
        int status = -1;
        int currentUa = Integer.MIN_VALUE;
        int voltageMv = -1;
        /** 电池端功率粗算（W），取充放电电流绝对值；不是 SoC 功耗。 */
        float powerW = -1f;
        boolean available;
        String info = "";
    }

    private BatteryReader() {}

    static State read(Context c) {
        State s = new State();
        if (c == null) {
            s.info = "状态未知";
            return s;
        }
        Intent intent = null;
        try {
            intent = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        } catch (Throwable ignored) {}
        if (intent != null) {
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if (level >= 0 && scale > 0) {
                int p = Math.round(level * 100f / scale);
                if (p < 0) p = 0;
                if (p > 100) p = 100;
                s.pct = p;
            }
            int t = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
            if (t != Integer.MIN_VALUE) {
                float c0 = t / 10f;   // EXTRA_TEMPERATURE 单位：十分之一摄氏度
                if (c0 > 0f && c0 <= 100f) s.tempC = c0;
            }
            s.status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            s.voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
        }
        if (s.pct < 0) {
            try {
                BatteryManager bm = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
                if (bm != null) {
                    int p = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                    if (p >= 0 && p <= 100) s.pct = p;
                }
            } catch (Throwable ignored) {}
        }
        try {
            BatteryManager bm = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
            if (bm != null) {
                int cur = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                if (cur != Integer.MIN_VALUE && cur != 0) s.currentUa = cur;
            }
        } catch (Throwable ignored) {}
        if (s.voltageMv > 0 && s.currentUa != Integer.MIN_VALUE && s.currentUa != 0) {
            s.powerW = (float) (Math.abs((long) s.voltageMv * (long) s.currentUa) / 1_000_000_000.0);
        }
        s.available = s.pct >= 0;
        String tempText = s.tempC >= 0f ? String.format(Locale.US, "%.1f°C", s.tempC) : "—";
        s.info = "温度 " + tempText + " · " + statusText(s.status);
        return s;
    }

    static String statusText(int status) {
        switch (status) {
            case BatteryManager.BATTERY_STATUS_CHARGING:
                return "充电中";
            case BatteryManager.BATTERY_STATUS_FULL:
                return "已充满";
            case BatteryManager.BATTERY_STATUS_DISCHARGING:
                return "放电中";
            case BatteryManager.BATTERY_STATUS_NOT_CHARGING:
                return "未充电";
            default:
                return "状态未知";
        }
    }
}
