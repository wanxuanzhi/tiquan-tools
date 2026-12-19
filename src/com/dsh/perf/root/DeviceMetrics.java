package com.dsh.perf.root;

import android.app.ActivityManager;
import android.content.Context;
import android.os.BatteryManager;
import android.os.PowerManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 只有 MetricBus 的单一后台采样线程会调用这里。所有读取均为只读 sysfs / 粘性电池广播，
 * 不申请权限、不启动 Root；未来新传感器只需把结果 publish 到同一个总线。
 */
final class DeviceMetrics {
    private DeviceMetrics() {}

    static Map<String, String> sample(Context c) {
        return sample(c, true);
    }

    static Map<String, String> sample(Context c, boolean wantGpu) {
        Map<String, String> out = new HashMap<String, String>();
        DeviceMetrics.collect(c, out, wantGpu);
        return out;
    }

    static void collect(Context c, Map<String, String> out) {
        collect(c, out, true);
    }

    static void collect(Context c, Map<String, String> out, boolean wantGpu) {
        try {
            List<Long> cpu = new ArrayList<Long>();
            for (int i = 0; i < 16; i++) {
                long khz = readKhz("/sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq");
                if (khz <= 0L) khz = readKhz("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_cur_freq");
                if (khz > 0L && !cpu.contains(khz)) cpu.add(khz);
            }
            if (cpu.isEmpty()) {
                out.put(MetricBus.CPU_FREQ, "—");
                out.put(MetricBus.CPU_FREQ_DETAIL, "不可读");
            } else {
                Collections.sort(cpu, Collections.reverseOrder());
                long max = cpu.get(0);
                out.put(MetricBus.CPU_FREQ, Tuner.fmtCpuKhz(max));
                StringBuilder detail = new StringBuilder();
                for (int i = 0; i < cpu.size() && i < 6; i++) {
                    if (i > 0) detail.append(" / ");
                    detail.append(Tuner.fmtCpuKhz(cpu.get(i)));
                }
                out.put(MetricBus.CPU_FREQ_DETAIL, detail.toString());
            }
        } catch (Throwable t) {
            out.put(MetricBus.CPU_FREQ, "—");
            out.put(MetricBus.CPU_FREQ_DETAIL, "不可读");
        }

        if (wantGpu) {
            try {
                String value = GpuClockSampler.sample(c);
                out.put(MetricBus.GPU_FREQ, value);
                out.put(MetricBus.GPU_FREQ_STATE, GpuClockSampler.currentBadge(c));
            } catch (Throwable ignored) {
                out.put(MetricBus.GPU_FREQ, GpuClockSampler.currentValue(c));
                out.put(MetricBus.GPU_FREQ_STATE, GpuClockSampler.currentBadge(c));
            }
        }

        boolean charging = false;
        try {
            BatteryReader.State b = BatteryReader.read(c);
            out.put(MetricBus.BATTERY_PCT, b.available ? b.pct + "%" : "—");
            charging = b.status == BatteryManager.BATTERY_STATUS_CHARGING;
            String status = b.status >= 0 ? BatteryReader.statusText(b.status) : "状态未知";
            String temp = b.tempC >= 0f ? String.format(Locale.US, "%.1f°C", b.tempC) : "—";
            out.put(MetricBus.BATTERY_STATUS, temp + " · " + status);
            out.put(MetricBus.BATTERY_POWER, b.powerW >= 0f
                    ? String.format(Locale.US, "%.1f W", b.powerW) : "—");
        } catch (Throwable t) {
            out.put(MetricBus.BATTERY_PCT, "—");
            out.put(MetricBus.BATTERY_STATUS, "不可读");
            out.put(MetricBus.BATTERY_POWER, "—");
        }
        out.put(MetricBus.BATTERY_CHARGING, charging ? "1" : "0");

        try {
            ThermalReader.Snapshot t = ThermalReader.parse(ThermalReader.readDirect(), "直接读取");
            float max = -1f;
            if (t.socC > max) max = t.socC;
            if (t.cpuC > max) max = t.cpuC;
            if (t.gpuC > max) max = t.gpuC;
            out.put(MetricBus.THERMAL_MAX, t.available && max >= 0f
                    ? String.format(Locale.US, "%.1f°C", max) : "—");
            out.put(MetricBus.THERMAL_MAX_C, t.available && max >= 0f
                    ? String.format(Locale.US, "%.1f", max) : "");
        } catch (Throwable t) {
            out.put(MetricBus.THERMAL_MAX, "—");
            out.put(MetricBus.THERMAL_MAX_C, "");
        }

        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            out.put(MetricBus.SCREEN_INTERACTIVE, pm != null && pm.isInteractive() ? "1" : "0");
        } catch (Throwable t) {
            out.put(MetricBus.SCREEN_INTERACTIVE, "1");
        }

        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                out.put(MetricBus.MEMORY_AVAIL, DeviceTools.formatBytes(mi.availMem));
            } else {
                out.put(MetricBus.MEMORY_AVAIL, "—");
            }
        } catch (Throwable t) {
            out.put(MetricBus.MEMORY_AVAIL, "—");
        }

        boolean phoenix = false;
        try { phoenix = PhoenixService.isEnabled(c); } catch (Throwable ignored) {}
        String cause = "";
        try { cause = DaemonSupervisor.lastCause(c); } catch (Throwable ignored) {}
        out.put(MetricBus.DAEMON_HEARTBEAT, phoenix
                ? (cause == null || cause.length() == 0 ? "守护运行中" : "守护：" + cause)
                : "守护未开启");
    }

    private static long readKhz(String path) {
        long v = readLong(path);
        return v > 0L ? v : -1L;
    }

    private static long readLong(String path) {
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(new File(path)));
            String line = r.readLine();
            return line == null ? -1L : Long.parseLong(line.trim());
        } catch (Throwable ignored) {
            return -1L;
        } finally {
            if (r != null) try { r.close(); } catch (Throwable ignored) {}
        }
    }
}
