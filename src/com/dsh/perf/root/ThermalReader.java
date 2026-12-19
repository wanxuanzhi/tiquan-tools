package com.dsh.perf.root;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileFilter;
import java.io.FileReader;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

/**
 * 只读解析 /sys/class/thermal/thermal_zone* 的 type 与 temp。
 * 不接收路径参数，不提供写入能力；可供本机或 Shizuku UserService 共用。
 */
final class ThermalReader {
    static final class Snapshot {
        float socC = -1f;
        float cpuC = -1f;
        float gpuC = -1f;
        String socType = "";
        String cpuType = "";
        String gpuType = "";
        int zones = 0;
        boolean available;
        String info = "";
    }

    private ThermalReader() {}

    /** 直接读取 thermal_zone*，输出固定的 "type\\ttemp" 行；读不到返回空串。 */
    static String readDirect() {
        File[] files = null;
        try {
            files = new File("/sys/class/thermal").listFiles(new FileFilter() {
                public boolean accept(File pathname) {
                    return pathname != null && pathname.getName().startsWith("thermal_zone");
                }
            });
        } catch (Exception ignored) {}
        if (files == null || files.length == 0) return "";
        try {
            Arrays.sort(files, new Comparator<File>() {
                public int compare(File a, File b) {
                    return zoneIndex(a.getName()) - zoneIndex(b.getName());
                }
            });
        } catch (Exception ignored) {}
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < files.length && i < 160; i++) {
            File z = files[i];
            String type = firstLine(new File(z, "type"));
            String temp = firstLine(new File(z, "temp"));
            if (temp.length() == 0) continue;
            if (type.length() == 0) type = z.getName();
            if (sb.length() + type.length() + temp.length() + 8 > 16384) break;
            sb.append(type).append('\t').append(temp).append('\n');
        }
        return sb.toString();
    }

    private static int zoneIndex(String name) {
        if (name == null) return Integer.MAX_VALUE;
        int n = 0;
        boolean any = false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c >= '0' && c <= '9') {
                if (n < 100000) n = n * 10 + (c - '0');
                any = true;
            }
        }
        return any ? n : Integer.MAX_VALUE;
    }

    private static String firstLine(File f) {
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(f));
            String line = r.readLine();
            return line == null ? "" : line.trim();
        } catch (Exception e) {
            return "";
        } finally {
            if (r != null) try { r.close(); } catch (Exception ignored) {}
        }
    }

    /**
     * 解析 "type\ttemp" 行并过滤无效值。主曲线取 CPU/GPU/SoC 类 zone 的最热值；
     * 一个都匹配不到时取最热有效 zone。备注固定给出 CPU、GPU 最热 zone。
     */
    static Snapshot parse(String raw, String source) {
        Snapshot s = new Snapshot();
        if (raw == null) return s;
        float hottestAny = -1f;
        String hottestAnyType = "";
        float cpu = -1f;
        String cpuType = "";
        float gpu = -1f;
        String gpuType = "";
        float soc = -1f;
        String socType = "";
        int valid = 0;
        String[] lines = raw.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line == null) continue;
            line = line.trim();
            if (line.length() == 0) continue;
            int at = line.indexOf('\t');
            if (at < 0) at = line.lastIndexOf(' ');
            if (at <= 0 || at >= line.length() - 1) continue;
            String type = line.substring(0, at).trim();
            String temp = line.substring(at + 1).trim();
            float c = toCelsius(temp);
            if (c < 0f) continue;
            valid++;
            if (c > hottestAny) {
                hottestAny = c;
                hottestAnyType = type;
            }
            String t = type.toLowerCase(Locale.US);
            boolean isGpu = t.contains("gpu");
            boolean isCpu = !isGpu && (t.contains("cpu") || t.contains("cluster") || t.startsWith("core"));
            boolean isSoc = t.contains("soc");
            if (isGpu && c > gpu) {
                gpu = c;
                gpuType = type;
            }
            if (isCpu && c > cpu) {
                cpu = c;
                cpuType = type;
            }
            if (isSoc && c > soc) {
                soc = c;
                socType = type;
            }
        }
        s.zones = valid;
        s.cpuC = cpu;
        s.cpuType = cpuType;
        s.gpuC = gpu;
        s.gpuType = gpuType;
        if (valid == 0) {
            s.info = "需要 ADB（Shizuku）或 Root";
            return s;
        }
        boolean matched = cpu >= 0f || gpu >= 0f || soc >= 0f;
        float chosen = -1f;
        String chosenType = "";
        if (cpu >= 0f) {
            chosen = cpu;
            chosenType = cpuType;
        }
        if (gpu > chosen) {
            chosen = gpu;
            chosenType = gpuType;
        }
        if (soc > chosen) {
            chosen = soc;
            chosenType = socType;
        }
        if (chosen < 0f) {
            chosen = hottestAny;
            chosenType = hottestAnyType;
        }
        if (chosen < 0f) {
            s.info = "需要 ADB（Shizuku）或 Root";
            return s;
        }
        s.available = true;
        s.socC = chosen;
        s.socType = chosenType;
        s.info = note(s, source, matched);
        return s;
    }

    private static String note(Snapshot s, String source, boolean matched) {
        StringBuilder b = new StringBuilder();
        b.append("CPU ").append(formatC(s.cpuC));
        b.append(" · GPU ").append(formatC(s.gpuC));
        if (!matched) b.append(" · 取最热区");
        if (source != null && source.length() > 0) b.append(" · ").append(source);
        return b.toString();
    }

    static String formatC(float c) {
        if (c < 0f) return "—";
        return String.format(Locale.US, "%.1f°C", c);
    }

    /** 原始温度值 -> 摄氏度；返回 -1 表示无效（负值、0、超范围或无法解析）。 */
    static float toCelsius(String raw) {
        if (raw == null) return -1f;
        double v;
        try {
            v = Double.parseDouble(raw.trim());
        } catch (Exception e) {
            return -1f;
        }
        if (Double.isNaN(v) || Double.isInfinite(v) || v <= 0.0) return -1f;
        double c;
        if (v >= 1000.0) {
            c = v / 1000.0;          // millidegree：33500 -> 33.5
        } else if (v > 150.0) {
            c = v / 10.0;            // 十分之一度：335 -> 33.5
        } else {
            c = v;                   // 已是摄氏度：32 -> 32.0
        }
        if (c < 1.0 || c > 125.0) return -1f;
        return (float) c;
    }
}
