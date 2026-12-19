package com.dsh.perf.root;

import android.content.Context;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.HashMap;
import java.util.Locale;

/** 本机性能采样：/proc/stat、/proc/meminfo、GPU sysfs、thermal_zone 与系统电池广播。不联网。 */
final class Monitor {
    static final class Sample {
        float cpu = -1f;
        float gpu = -1f;
        float memPct = -1f;
        float cachePct = -1f;
        long memTotalKb, memUsedKb, cacheKb, swapTotalKb, swapUsedKb;
        long maxCpuKhz = -1L;
        float powerW = -1f;
        String cpuInfo = "";
        String gpuInfo = "";
        boolean gpuAvailable;
        boolean cpuAvailable;
        ThermalReader.Snapshot thermal = new ThermalReader.Snapshot();
        BatteryReader.State battery = new BatteryReader.State();
    }

    private final Context appContext;
    private long lastCpuTotal = -1L;
    private long lastCpuIdle = -1L;
    private boolean rootCpuTried = false;
    private boolean rootCpuWorks = false;
    private boolean rootGpuTried = false;
    private boolean rootGpuWorks = false;
    private boolean rootThermalTried = false;
    private boolean rootThermalWorks = false;

    Monitor() {
        this(null);
    }

    Monitor(Context c) {
        appContext = c == null ? null : c.getApplicationContext();
    }

    void reset() {
        lastCpuTotal = -1L;
        lastCpuIdle = -1L;
    }

    /**
     * @param allowPrivileged 本机授权门禁：为 false 时既不走 Shizuku 也不走 Root，
     *                        只有应用自身可读的 /proc、/sys 与电池广播可用。
     */
    Sample sample(boolean allowPrivileged) {
        Sample s = new Sample();
        s.cpu = readCpu(s, allowPrivileged);
        readGpu(s, allowPrivileged);
        readMemory(s);
        try {
            readThermal(s, allowPrivileged);
        } catch (Throwable ignored) {
            s.thermal = ThermalReader.parse("", null);
        }
        try {
            s.battery = BatteryReader.read(appContext);
        } catch (Throwable ignored) {
            s.battery = new BatteryReader.State();
            s.battery.info = "状态未知";
        }
        s.powerW = s.battery == null ? -1f : s.battery.powerW;
        return s;
    }

    private float readCpu(Sample s, boolean allowPrivileged) {
        long maxKhz = 0;
        for (int i = 0; i < 16; i++) {
            long khz = parseLong(readLine("/sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq"));
            if (khz > maxKhz) maxKhz = khz;
        }
        s.maxCpuKhz = maxKhz;
        String freqText = maxKhz > 0 ? "频率 " + formatGhz(maxKhz) : "";
        s.cpuAvailable = false;
        String line = readLine("/proc/stat");
        boolean usedShizuku = false;
        if (line == null && allowPrivileged) {
            String shizuku = ShizukuBridge.readCpuStat();
            if (shizuku != null && shizuku.trim().length() > 0) {
                line = shizuku.trim();
                usedShizuku = true;
            }
        }
        boolean usedRoot = false;
        if (line == null && allowPrivileged) {
            if (!rootCpuTried) {
                rootCpuTried = true;
                RootBridge.CmdResult r = RootBridge.runRoot("cat /proc/stat", 12000);
                rootCpuWorks = r.ok();
                if (rootCpuWorks) line = firstLine(r.out);
            } else if (rootCpuWorks) {
                RootBridge.CmdResult r = RootBridge.runRoot("cat /proc/stat", 12000);
                if (r.ok()) line = firstLine(r.out);
            }
            usedRoot = line != null;
        }
        if (line == null) {
            s.cpuInfo = allowPrivileged ? "需要 ADB（Shizuku）或 Root" : "需要先完成本机授权";
            return -1f;
        }
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 5 || !"cpu".equals(parts[0])) {
            s.cpuInfo = "读取失败";
            return -1f;
        }
        long total = 0;
        long idle = 0;
        for (int i = 1; i < parts.length && i <= 8; i++) {
            long v = parseLong(parts[i]);
            if (v < 0) {
                s.cpuInfo = "读取失败";
                return -1f;
            }
            total += v;
            if (i == 4 || i == 5) idle += v;
        }
        s.cpuAvailable = true;
        if (usedRoot) s.cpuInfo = freqText.length() > 0 ? freqText + " · Root" : "Root 读取";
        else if (usedShizuku) s.cpuInfo = freqText.length() > 0 ? freqText + " · ADB/Shizuku" : "ADB/Shizuku";
        else s.cpuInfo = freqText;
        if (lastCpuTotal < 0) {
            lastCpuTotal = total;
            lastCpuIdle = idle;
            return -1f;
        }
        long dTotal = total - lastCpuTotal;
        long dIdle = idle - lastCpuIdle;
        lastCpuTotal = total;
        lastCpuIdle = idle;
        if (dTotal <= 0) return -1f;
        return clampPct((dTotal - dIdle) * 100f / dTotal);
    }

    private void readGpu(Sample s, boolean allowPrivileged) {
        float p = -1f;
        String[] pctPaths = {
                "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
                "/sys/kernel/gpu/gpu_utilization",
                "/sys/class/misc/mali0/device/utilization",
                "/sys/class/misc/mali0/device/gpu_utilization",
                "/proc/mali/utilization",
                "/sys/module/ged/parameters/gpu_loading"
        };
        for (String path : pctPaths) {
            p = parsePercent(readLine(path));
            if (p >= 0) break;
        }
        if (p < 0) {
            p = parseGpuBusy(readLine("/sys/class/kgsl/kgsl-3d0/gpubusy"));
        }
        if (p < 0 && allowPrivileged) {
            String shizuku = ShizukuBridge.readGpuBusy();
            if (shizuku != null && shizuku.trim().length() > 0) p = parseGpuBusy(shizuku);
        }
        if (p < 0 && allowPrivileged) {
            if (!rootGpuTried) {
                rootGpuTried = true;
                RootBridge.CmdResult r = RootBridge.runRoot(
                        "cat /sys/class/kgsl/kgsl-3d0/gpubusy", 12000);
                rootGpuWorks = r.ok();
                if (rootGpuWorks) p = parseGpuBusy(r.out);
            } else if (rootGpuWorks) {
                RootBridge.CmdResult r = RootBridge.runRoot(
                        "cat /sys/class/kgsl/kgsl-3d0/gpubusy", 12000);
                if (r.ok()) p = parseGpuBusy(r.out);
            }
        }
        String model = readLine("/sys/class/kgsl/kgsl-3d0/gpu_model");
        if (model == null && allowPrivileged) {
            String shizukuModel = ShizukuBridge.readGpuModel();
            if (shizukuModel != null && shizukuModel.trim().length() > 0) model = shizukuModel.trim();
        }
        if (model == null) model = "";
        model = model.trim();
        s.gpu = p;
        s.gpuAvailable = p >= 0f;
        if (model.length() > 0) s.gpuInfo = model;
        else if (s.gpuAvailable) s.gpuInfo = "GPU";
        else s.gpuInfo = allowPrivileged ? "该机型或权限不可读" : "需要先完成本机授权";
    }

    /**
     * 温度优先走 Shizuku UserService；不可用时回退直接读取，最后在已获本机授权
     * （allowPrivileged）的前提下走既有的 su 通道。全部固定只读，不接收任何用户输入的命令。
     */
    private void readThermal(Sample s, boolean allowPrivileged) {
        String shizuku = allowPrivileged ? ShizukuBridge.readThermal() : null;
        if (shizuku != null && shizuku.trim().length() > 0) {
            ThermalReader.Snapshot t = ThermalReader.parse(shizuku, "ADB/Shizuku");
            if (t.available) {
                s.thermal = t;
                return;
            }
        }
        String direct = ThermalReader.readDirect();
        if (direct != null && direct.trim().length() > 0) {
            ThermalReader.Snapshot t = ThermalReader.parse(direct, "直接读取");
            if (t.available) {
                s.thermal = t;
                return;
            }
        }
        if (allowPrivileged) {
            if (!rootThermalTried) {
                rootThermalTried = true;
                RootBridge.CmdResult r = RootBridge.runRoot(ROOT_THERMAL_CMD, 12000);
                rootThermalWorks = false;
                if (r.ok()) {
                    ThermalReader.Snapshot t = ThermalReader.parse(r.out, "Root");
                    if (t.available) {
                        rootThermalWorks = true;
                        s.thermal = t;
                        return;
                    }
                }
            } else if (rootThermalWorks) {
                RootBridge.CmdResult r = RootBridge.runRoot(ROOT_THERMAL_CMD, 12000);
                if (r.ok()) {
                    ThermalReader.Snapshot t = ThermalReader.parse(r.out, "Root");
                    if (t.available) {
                        s.thermal = t;
                        return;
                    }
                }
                rootThermalWorks = false;
            }
        }
        s.thermal = ThermalReader.parse("", null);
        if (!allowPrivileged) s.thermal.info = "需要先完成本机授权";
    }

    private static final String ROOT_THERMAL_CMD =
            "for z in /sys/class/thermal/thermal_zone*; do "
                    + "[ -d \"$z\" ] || continue; "
                    + "t=$(cat \"$z/type\" 2>/dev/null); v=$(cat \"$z/temp\" 2>/dev/null); "
                    + "[ -n \"$v\" ] && printf '%s\\t%s\\n' \"${t:-${z##*/}}\" \"$v\"; "
                    + "done";

    private void readMemory(Sample s) {
        HashMap<String, Long> m = readMeminfo();
        if (m.isEmpty()) return;
        long total = value(m, "MemTotal");
        if (total <= 0) return;
        long avail = value(m, "MemAvailable");
        if (avail <= 0) {
            long free = value(m, "MemFree");
            long buffers = value(m, "Buffers");
            long cached = value(m, "Cached");
            avail = Math.max(0, total - free - buffers - cached);
        }
        long used = total - avail;
        if (used < 0) used = 0;
        if (used > total) used = total;
        long cache = value(m, "Cached") + value(m, "Buffers");
        if (cache < 0) cache = 0;
        if (cache > total) cache = total;
        long swapTotal = value(m, "SwapTotal");
        long swapFree = value(m, "SwapFree");
        long swapUsed = swapTotal > 0 ? Math.max(0, swapTotal - swapFree) : 0;

        s.memTotalKb = total;
        s.memUsedKb = used;
        s.cacheKb = cache;
        s.swapTotalKb = swapTotal;
        s.swapUsedKb = swapUsed;
        s.memPct = clampPct(used * 100f / total);
        s.cachePct = clampPct(cache * 100f / total);
    }

    // ------------------------------------------------------------------ helpers

    private static float parsePercent(String line) {
        if (line == null) return -1f;
        String[] p = line.replace("%", " ").trim().split("\\s+");
        if (p.length == 0) return -1f;
        try {
            float v = Float.parseFloat(p[0]);
            if (v >= 0f && v <= 100f) return v;
        } catch (Exception ignored) {}
        return -1f;
    }

    private static float parseGpuBusy(String line) {
        if (line == null) return -1f;
        String[] p = line.trim().split("\\s+");
        if (p.length < 2) return -1f;
        try {
            double busy = Double.parseDouble(p[0]);
            double total = Double.parseDouble(p[1]);
            if (total == 0 && busy == 0) return 0f;
            if (total > 0) return clampPct((float) (busy * 100.0 / total));
        } catch (Exception ignored) {}
        return -1f;
    }

    private static float clampPct(float p) {
        if (p < 0f) return 0f;
        if (p > 100f) return 100f;
        return p;
    }

    private static HashMap<String, Long> readMeminfo() {
        HashMap<String, Long> map = new HashMap<String, Long>();
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader("/proc/meminfo"));
            String line;
            while ((line = r.readLine()) != null) {
                int at = line.indexOf(':');
                if (at <= 0) continue;
                String key = line.substring(0, at);
                String[] rest = line.substring(at + 1).trim().split("\\s+");
                if (rest.length == 0) continue;
                long v = parseLong(rest[0]);
                if (v >= 0) map.put(key, v);
            }
        } catch (Exception ignored) {
        } finally {
            if (r != null) try { r.close(); } catch (Exception ignored) {}
        }
        return map;
    }

    private static long value(HashMap<String, Long> map, String key) {
        Long v = map.get(key);
        return v == null ? 0L : v;
    }

    private static String firstLine(String s) {
        if (s == null) return null;
        int at = s.indexOf('\n');
        String line = at >= 0 ? s.substring(0, at) : s;
        line = line.trim();
        return line.length() == 0 ? null : line;
    }

    private static String readLine(String path) {
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(path));
            return r.readLine();
        } catch (Exception e) {
            return null;
        } finally {
            if (r != null) try { r.close(); } catch (Exception ignored) {}
        }
    }

    private static long parseLong(String s) {
        if (s == null) return -1L;
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return -1L;
        }
    }

    static String formatGb(long kb) {
        return String.format(Locale.US, "%.1f GB", kb / 1048576.0);
    }

    static String formatGhz(long khz) {
        return String.format(Locale.US, "%.1f GHz", khz / 1000000.0);
    }

    static String formatPct(float v) {
        return Math.round(v) + "%";
    }
}
