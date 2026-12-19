package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * CPU/GPU 频率调度的统一入口。
 *
 * 兼容策略参考本机已有的成熟实现（KernelSU-Tuner / perfweb）：
 *  - CPU 以 cpufreq policy 为单位，不按核心硬写；policy* 不存在时回退逐 CPU 的 cpufreq 目录。
 *  - 频率一律从设备实际 available_frequencies（fallback cpuinfo_min/max）中选，不发明数值。
 *  - governor 从设备实际 available_governors 中挑；没有合适项就不改。
 *  - GPU 优先高通 KGSL 的 max_pwrlevel（避免直接写 max_gpuclk 的热限制 QoS 路），
 *    非 KGSL / Mali / 通用 devfreq 才走 max_freq；两者都做实际回读。
 *  - 修改前保存备份，支持一键恢复；所有写入都进行数值/路径白名单校验。
 *  - 只使用 Root；无 Root 时仍可读取节点，但不能写。
 *
 * 不复制 KernelSU-Tuner（GPLv3）脚本代码；这里是按同一套 sysfs 规则独立实现的 Java/shell。
 */
final class Tuner {
    static final String PREFS = "rootkit";
    static final String BACKUP_KEY = "tuner_backup_v1";
    /** 自动化单独的快照；不占用/覆盖用户手动调频的恢复点。 */
    static final String AUTOMATION_BASELINE_KEY = "automation_baseline_v1";
    static final int MAX_OUTPUT = 64 * 1024;

    static final class Cpu {
        String dir;
        String cpus;
        String governor;
        String[] governors = new String[0];
        long cur;
        long min;
        long max;
        long[] freqs = new long[0];
    }

    static final class Gpu {
        boolean present;
        String model = "";
        String devfreqPath = "";
        String governor = "";
        String[] governors = new String[0];
        long cur;
        long min;
        long max;
        long[] freqs = new long[0];      // 升序，用于显示和百分比选择
        long[] levelFreqs = new long[0]; // 原始顺序（通常从高到低），用于 max_pwrlevel 映射
        String kgslDir = "";
        int numPwr;
        int maxPwr = -1;
        boolean useKgsl;
    }

    static final class Snapshot {
        boolean root;
        boolean kst;
        boolean kstActive;
        boolean perfweb;
        String error = "";
        String raw = "";
        List<Cpu> cpus = new ArrayList<Cpu>();
        Gpu gpu = new Gpu();
    }

    static final class Result {
        boolean ok;
        String message;
        String output;
    }

    private Tuner() {}

    /**
     * 读取所有 CPU policy 与 GPU 节点。一次 root shell 完成，返回可解析的稳定格式。
     * 所有节点都以只读方式访问；su 授权/Shizuku shell root 由 RootBridge 负责。
     */
    static Snapshot scan() {
        Snapshot s = new Snapshot();
        RootBridge.CmdResult r = RootBridge.runRoot(SCAN_SCRIPT, 25000);
        s.raw = r == null ? "" : r.out;
        s.error = r == null ? "没有 Root 返回" : (r.timedOut ? "读取超时（可能正在等待 Root 授权）" : "");
        if (r != null && !r.ok() && r.out.trim().length() == 0) {
            s.error = "Root 命令失败（code " + r.code + "）";
        }
        parse(s, s.raw);
        if (!s.root && s.error.length() == 0) {
            s.error = "未拿到可用的 Root；请先在 KernelSU/APatch/Magisk 授权本应用，或确认 Shizuku shell Root。";
        }
        return s;
    }

    private static void parse(Snapshot s, String out) {
        if (out == null) return;
        String[] lines = out.split("\n");
        for (String line : lines) {
            if (line == null) continue;
            line = line.replace("\r", "").trim();
            if (line.length() == 0) continue;
            if (line.startsWith("ROOT|")) {
                String[] p = line.split("\\|", -1);
                s.root = p.length > 1 && "0".equals(p[1].trim());
            } else if (line.startsWith("KST|")) {
                String[] p = line.split("\\|", -1);
                s.kst = p.length > 1 && "1".equals(p[1].trim());
            } else if (line.startsWith("KSTA|")) {
                String[] p = line.split("\\|", -1);
                s.kstActive = p.length > 1 && "1".equals(p[1].trim());
            } else if (line.startsWith("PW|")) {
                String[] p = line.split("\\|", -1);
                s.perfweb = p.length > 1 && "1".equals(p[1].trim());
            } else if (line.startsWith("CPU|")) {
                String[] p = line.split("\\|", -1);
                if (p.length < 9) continue;
                Cpu c = new Cpu();
                c.dir = p[1].trim();
                c.cpus = p[2].trim();
                c.governor = p[3].trim();
                c.governors = splitWords(p[4]);
                c.cur = parseLong(p[5]);
                c.min = parseLong(p[6]);
                c.max = parseLong(p[7]);
                c.freqs = parseFreqs(p[8], true);
                if (validPath(c.dir) && c.freqs.length > 0) s.cpus.add(c);
            } else if (line.startsWith("GPU|")) {
                String[] p = line.split("\\|", -1);
                if (p.length < 12) continue;
                Gpu g = new Gpu();
                g.present = true;
                g.model = p[1].trim();
                g.devfreqPath = p[2].trim();
                g.governor = p[3].trim();
                g.governors = splitWords(p[4]);
                g.cur = parseLong(p[5]);
                g.min = parseLong(p[6]);
                g.max = parseLong(p[7]);
                g.levelFreqs = parseFreqs(p[8], false);
                g.freqs = parseFreqs(p[8], true);
                g.kgslDir = p[9].trim();
                g.numPwr = parseInt(p[10]);
                g.maxPwr = parseInt(p[11]);
                g.useKgsl = validPath(g.kgslDir) && g.numPwr > 0 && g.maxPwr >= 0;
                s.gpu = g;
            }
        }
    }

    private static String[] splitWords(String s) {
        if (s == null) return new String[0];
        s = s.trim();
        if (s.length() == 0) return new String[0];
        String[] raw = s.split("\\s+");
        List<String> out = new ArrayList<String>();
        for (String w : raw) if (w.length() > 0) out.add(w);
        return out.toArray(new String[0]);
    }

    private static long[] parseFreqs(String s, boolean sort) {
        if (s == null) return new long[0];
        String[] parts = s.trim().split("\\s+");
        List<Long> vals = new ArrayList<Long>();
        for (String p : parts) {
            if (p == null || p.length() == 0) continue;
            try {
                long v = Long.parseLong(p);
                if (v > 0 && !vals.contains(v)) vals.add(v);
            } catch (Throwable ignored) {}
        }
        long[] a = new long[vals.size()];
        for (int i = 0; i < a.length; i++) a[i] = vals.get(i);
        if (sort) Arrays.sort(a);
        return a;
    }

    private static long parseLong(String s) {
        try { return Long.parseLong(s == null ? "" : s.trim()); } catch (Throwable e) { return -1; }
    }

    private static int parseInt(String s) {
        try { return Integer.parseInt(s == null ? "" : s.trim()); } catch (Throwable e) { return -1; }
    }

    private static boolean validPath(String p) {
        return p != null && p.matches("/[A-Za-z0-9_.,:/+\\-]{1,240}");
    }

    /** 选出给定频率表中位于 [lo,hi] 范围内、最接近百分比 pct 的一档。 */
    static long pickPercent(long[] sorted, int pct) {
        if (sorted == null || sorted.length == 0) return -1;
        if (pct < 0) pct = 0;
        if (pct > 100) pct = 100;
        long lo = sorted[0], hi = sorted[sorted.length - 1];
        long target = lo + (hi - lo) * pct / 100;
        long best = sorted[0];
        long diff = Long.MAX_VALUE;
        for (long v : sorted) {
            long d = Math.abs(v - target);
            if (d < diff) { diff = d; best = v; }
        }
        return best;
    }

    static String pickGovernor(String[] available, String[] preference) {
        if (available == null || preference == null) return "";
        for (String want : preference) {
            for (String have : available) if (want.equals(have)) return want;
        }
        return "";
    }

    static String fmtCpuKhz(long khz) {
        if (khz <= 0) return "—";
        if (khz >= 1000000) return String.format(Locale.US, "%.2f GHz", khz / 1000000f);
        if (khz >= 1000) return String.format(Locale.US, "%d MHz", Math.round(khz / 1000f));
        return khz + " kHz";
    }

    static String fmtGpuHz(long hz) {
        if (hz <= 0) return "—";
        if (hz >= 1000000000L) return String.format(Locale.US, "%.2f GHz", hz / 1000000000f);
        if (hz >= 1000000L) return String.format(Locale.US, "%d MHz", Math.round(hz / 1000000f));
        if (hz >= 1000L) return String.format(Locale.US, "%.1f kHz", hz / 1000f);
        return hz + " Hz";
    }

    static int levelForFreq(Gpu g, long targetHz) {
        if (g == null || !g.useKgsl || g.levelFreqs == null || g.levelFreqs.length == 0) return -1;
        // KGSL 的 pwrlevel 0 通常是最高频；如果内核暴露的列表是升序则反向映射。
        boolean descending = g.levelFreqs.length < 2 || g.levelFreqs[0] >= g.levelFreqs[g.levelFreqs.length - 1];
        long best = g.levelFreqs[0];
        int bestIndex = 0;
        long diff = Long.MAX_VALUE;
        for (int i = 0; i < g.levelFreqs.length; i++) {
            long d = Math.abs(g.levelFreqs[i] - targetHz);
            if (d < diff) { diff = d; best = g.levelFreqs[i]; bestIndex = i; }
        }
        int level = descending ? bestIndex : (g.levelFreqs.length - 1 - bestIndex);
        if (level < 0) level = 0;
        if (level >= g.levelFreqs.length) level = g.levelFreqs.length - 1;
        return level;
    }

    /** 四档预设。CPU 百分比参考 KernelSU-Tuner 的 10–45 / 20–75 / 45–92 / 60–100。 */
    static final class Preset {
        final String key;
        final String label;
        final int cpuMinPct;
        final int cpuMaxPct;
        final int gpuMaxPct;
        final String[] cpuGov;
        Preset(String key, String label, int cpuMinPct, int cpuMaxPct, int gpuMaxPct, String[] cpuGov) {
            this.key = key; this.label = label; this.cpuMinPct = cpuMinPct; this.cpuMaxPct = cpuMaxPct;
            this.gpuMaxPct = gpuMaxPct; this.cpuGov = cpuGov;
        }
    }

    static final Preset PRESET_POWERSAVE = new Preset("powersave", "省电", 10, 45, 0,
            new String[]{"powersave", "schedutil", "walt", "ondemand", "conservative", "interactive"});
    static final Preset PRESET_BALANCED = new Preset("balanced", "均衡", 20, 75, 100, null);
    static final Preset PRESET_PERFORMANCE = new Preset("performance", "性能", 45, 92, 100,
            new String[]{"walt", "performance", "schedutil", "interactive", "ondemand"});
    static final Preset PRESET_GAMING = new Preset("gaming", "游戏", 60, 100, 100,
            new String[]{"walt", "performance", "schedutil", "interactive", "ondemand"});

    static Preset preset(String key) {
        if ("powersave".equals(key)) return PRESET_POWERSAVE;
        if ("performance".equals(key)) return PRESET_PERFORMANCE;
        if ("gaming".equals(key)) return PRESET_GAMING;
        return PRESET_BALANCED;
    }

    static Result applyPreset(Context ctx, Snapshot s, Preset p) {
        return applyPreset(ctx, s, p, true);
    }

    /** 自动化写入不创建/覆盖用户手动恢复点；自动化使用独立的 automation baseline。 */
    static Result applyPresetForAutomation(Context ctx, Snapshot s, Preset p) {
        return applyPreset(ctx, s, p, false);
    }

    private static Result applyPreset(Context ctx, Snapshot s, Preset p, boolean saveBackup) {
        if (s == null || p == null) return fail("没有设备信息");
        if (!s.root) return fail("需要 Root 才能修改频率；当前没有可用 Root。");
        if (s.cpus.isEmpty() && !s.gpu.present) return fail("没有发现可调的 CPUfreq / GPU 节点。");
        if (saveBackup) ensureBackup(ctx, s);
        StringBuilder sb = new StringBuilder();
        int changes = 0;
        for (Cpu c : s.cpus) {
            long lo = pickPercent(c.freqs, p.cpuMinPct);
            long hi = pickPercent(c.freqs, p.cpuMaxPct);
            if (lo < 0 || hi < 0) continue;
            if (lo > hi) lo = hi;
            String gov = "";
            if (p.cpuGov != null) gov = pickGovernor(c.governors, p.cpuGov);
            sb.append(s.perfweb ? cpuPerfwebCommand(c, gov, lo, hi) : cpuCommand(c, gov, lo, hi));
            changes++;
        }
        if (s.gpu.present && s.gpu.freqs.length > 0) {
            long target = pickPercent(s.gpu.freqs, p.gpuMaxPct);
            if (target > 0) {
                String[] pref = "powersave".equals(p.key)
                        ? new String[]{"powersave", "simple_ondemand", "msm-adreno-tz"}
                        : new String[]{"performance", "msm-adreno-tz", "simple_ondemand"};
                String gov = "balanced".equals(p.key) ? "" : pickGovernor(s.gpu.governors, pref);
                sb.append(s.perfweb ? gpuPerfwebCommand(s.gpu, target, gov) : gpuCommand(s.gpu, target, gov));
                changes++;
            }
        }
        if (changes == 0) return fail("没有找到可用的频率档位。");
        return runWrite(sb.toString(), "已应用" + p.label + "预设");
    }

    static Result applyCpuRange(Context ctx, Snapshot s, int index, long min, long max, String gov) {
        if (s == null || index < 0 || index >= s.cpus.size()) return fail("CPU 簇不存在");
        if (!s.root) return fail("需要 Root 才能写入频率。");
        Cpu c = s.cpus.get(index);
        if (min <= 0 || max <= 0 || min > max) return fail("频率范围无效");
        if (gov != null && gov.length() > 0 && !contains(c.governors, gov)) return fail("设备不支持该 governor");
        ensureBackup(ctx, s);
        StringBuilder sb = new StringBuilder();
        sb.append(s.perfweb ? cpuPerfwebCommand(c, gov == null ? "" : gov, min, max)
                : cpuCommand(c, gov == null ? "" : gov, min, max));
        return runWrite(sb.toString(), "已应用 CPU 频率");
    }

    static Result applyGpuMax(Context ctx, Snapshot s, long maxHz, String gov) {
        if (s == null || !s.gpu.present) return fail("没有发现 GPU 调频节点");
        if (!s.root) return fail("需要 Root 才能写入 GPU 频率。");
        if (s.gpu.freqs.length == 0) return fail("GPU 没有可用频率表");
        long target = maxHz;
        boolean found = false;
        for (long f : s.gpu.freqs) if (f == target) { found = true; break; }
        if (!found) return fail("目标 GPU 频率不在设备支持列表中");
        if (gov != null && gov.length() > 0 && !contains(s.gpu.governors, gov)) return fail("GPU 不支持该 governor");
        ensureBackup(ctx, s);
        StringBuilder sb = new StringBuilder();
        sb.append(s.perfweb ? gpuPerfwebCommand(s.gpu, target, gov == null ? "" : gov)
                : gpuCommand(s.gpu, target, gov == null ? "" : gov));
        return runWrite(sb.toString(), "已应用 GPU 上限");
    }

    static Result applyGpuGovernor(Context ctx, Snapshot s, String gov) {
        if (s == null || !s.gpu.present) return fail("没有发现 GPU 调频节点");
        if (!s.root) return fail("需要 Root 才能写入 GPU governor。");
        if (gov == null || !contains(s.gpu.governors, gov)) return fail("GPU 不支持该 governor");
        ensureBackup(ctx, s);
        return runWrite(govCommand(s.gpu, gov), "已应用 GPU 调度器");
    }

    private static String cpuGroup(Cpu c) {
        if (c == null || c.dir == null) return "";
        int i = c.dir.lastIndexOf('/');
        String b = i >= 0 ? c.dir.substring(i + 1) : c.dir;
        return b.matches("policy[0-9]+") ? b : "";
    }

    private static String cpuPerfwebCommand(Cpu c, String gov, long min, long max) {
        String g = cpuGroup(c);
        if (g.length() == 0) return cpuCommand(c, gov, min, max);
        StringBuilder sb = new StringBuilder();
        if (gov != null && gov.length() > 0 && validPath(c.dir)) {
            sb.append("wfile ").append(q(c.dir + "/scaling_governor")).append(" ").append(q(gov)).append("\n");
        }
        sb.append("perf_set ").append(q(g)).append(" ").append(min).append(" ").append(max).append("\n");
        return sb.toString();
    }

    private static String gpuPerfwebCommand(Gpu g, long maxHz, String gov) {
        if (g == null || g.freqs.length == 0) return "";
        long minHz = g.freqs[0];
        if (g.min > 0 && g.min <= maxHz) minHz = g.min;
        if (minHz > maxHz) minHz = g.freqs[0];
        StringBuilder sb = new StringBuilder();
        if (gov != null && gov.length() > 0 && validPath(g.devfreqPath)) {
            sb.append("wfile ").append(q(g.devfreqPath + "/governor")).append(" ").append(q(gov)).append("\n");
        }
        sb.append("perf_set gpu ").append(minHz).append(" ").append(maxHz).append("\n");
        return sb.toString();
    }

    private static String cpuCommand(Cpu c, String gov, long min, long max) {
        if (!validPath(c.dir)) return "";
        return "set_cpu " + q(c.dir) + " " + q(gov == null ? "" : gov) + " " + min + " " + max + "\n";
    }

    private static String gpuCommand(Gpu g, long maxHz, String gov) {
        StringBuilder sb = new StringBuilder();
        if (gov != null && gov.length() > 0 && validPath(g.devfreqPath)) {
            sb.append("wfile ").append(q(g.devfreqPath + "/governor")).append(" ").append(q(gov)).append("\n");
        }
        if (g.useKgsl) {
            int level = levelForFreq(g, maxHz);
            if (level >= 0) sb.append("wfile ").append(q(g.kgslDir + "/max_pwrlevel")).append(" ").append(level).append("\n");
        } else if (validPath(g.devfreqPath)) {
            sb.append("set_devfreq_max ").append(q(g.devfreqPath)).append(" ").append(maxHz).append("\n");
        }
        return sb.toString();
    }

    private static String govCommand(Gpu g, String gov) {
        if (!validPath(g.devfreqPath)) return "";
        return "wfile " + q(g.devfreqPath + "/governor") + " " + q(gov) + "\n";
    }

    /**
     * 统一写入脚本。帮助函数只接受白名单路径和数字；每个节点写后立即回读，
     * 任何一项失败都会输出 ERR，由 UI 明确显示。
     */
    private static Result runWrite(String body, String successPrefix) {
        if (body == null || body.trim().length() == 0) return fail("没有可写入的项目");
        String script = WRITE_HELPERS + body;
        RootBridge.CmdResult r = RootBridge.runRootOnce(script, 25000);
        if (r == null) return fail("Root 写入没有返回");
        String out = r.out == null ? "" : r.out;
        List<String> errors = new ArrayList<String>();
        int okCount = 0;
        for (String line : out.split("\n")) {
            line = line.replace("\r", "").trim();
            if (line.startsWith("ERR|")) errors.add(line);
            else if (line.startsWith("OK|")) okCount++;
        }
        Result res = new Result();
        res.output = out;
        res.ok = errors.isEmpty() && okCount > 0 && !r.timedOut;
        if (r.timedOut) {
            res.ok = false;
            res.message = "写入超时；请刷新查看实际值，必要时恢复原值。";
        } else if (!errors.isEmpty()) {
            res.ok = false;
            res.message = "部分节点没有接受写入（可能被温控/其它调频模块覆盖）：\n" + joinLines(errors, 4);
        } else if (okCount == 0) {
            res.ok = false;
            res.message = "没有节点写入成功：" + oneLine(out);
        } else {
            res.message = successPrefix + "（" + okCount + " 个节点已回读确认）。";
        }
        return res;
    }

    private static Result fail(String msg) {
        Result r = new Result();
        r.ok = false;
        r.message = msg == null ? "操作失败" : msg;
        return r;
    }

    static boolean hasBackup(Context c) {
        if (c == null) return false;
        try {
            String v = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(BACKUP_KEY, "");
            return v != null && v.trim().length() > 2;
        } catch (Throwable e) { return false; }
    }

    /** 第一次修改前备份；已有备份绝不覆盖（恢复点是第一次修改前的原值）。 */
    static void ensureBackup(Context c, Snapshot s) {
        ensureSnapshot(c, BACKUP_KEY, s);
    }

    /** 自动化独立基线：第一次自动写入前保存，不覆盖用户手动调频的恢复点。 */
    static void ensureAutomationBaseline(Context c, Snapshot s) {
        ensureSnapshot(c, AUTOMATION_BASELINE_KEY, s);
    }

    static boolean hasAutomationBaseline(Context c) {
        return hasKey(c, AUTOMATION_BASELINE_KEY);
    }

    private static boolean hasKey(Context c, String key) {
        if (c == null || key == null) return false;
        try {
            String v = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, "");
            return v != null && v.trim().length() > 2;
        } catch (Throwable e) { return false; }
    }

    private static void ensureSnapshot(Context c, String key, Snapshot s) {
        if (c == null || s == null || !s.root || key == null) return;
        try {
            SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if (sp.getString(key, "").trim().length() > 2) return;
            String json = encodeSnapshot(s);
            if (json.length() > 2) sp.edit().putString(key, json).apply();
        } catch (Throwable ignored) {}
    }

    private static String encodeSnapshot(Snapshot s) {
        try {
            JSONObject root = new JSONObject();
            JSONArray cpus = new JSONArray();
            for (Cpu cp : s.cpus) {
                JSONObject o = new JSONObject();
                o.put("dir", cp.dir);
                o.put("gov", cp.governor == null ? "" : cp.governor);
                o.put("min", cp.min);
                o.put("max", cp.max);
                cpus.put(o);
            }
            root.put("cpus", cpus);
            root.put("perfweb", s.perfweb);
            if (s.gpu.present) {
                JSONObject g = new JSONObject();
                g.put("useKgsl", s.gpu.useKgsl);
                g.put("kgsl", s.gpu.kgslDir == null ? "" : s.gpu.kgslDir);
                g.put("maxPwr", s.gpu.maxPwr);
                g.put("devfreq", s.gpu.devfreqPath == null ? "" : s.gpu.devfreqPath);
                g.put("gov", s.gpu.governor == null ? "" : s.gpu.governor);
                g.put("min", s.gpu.min);
                g.put("max", s.gpu.max);
                root.put("gpu", g);
            }
            root.put("t", System.currentTimeMillis());
            return root.toString();
        } catch (Throwable e) {
            return "";
        }
    }

    /**
     * 恢复第一次修改前的 CPU/GPU 值。恢复成功后清除备份；有节点失败则保留备份并报告。
     */
    static Result restore(Context c) {
        return restoreFrom(c, BACKUP_KEY);
    }

    /** 恢复自动化第一次写入前的独立基线；成功后才清除。 */
    static Result restoreAutomationBaseline(Context c) {
        return restoreFrom(c, AUTOMATION_BASELINE_KEY);
    }

    private static Result restoreFrom(Context c, String key) {
        if (c == null) return fail("没有上下文");
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = sp.getString(key, "");
        if (raw == null || raw.trim().length() < 3) return fail("还没有备份；先应用一次调频后才能恢复。");
        try {
            JSONObject root = new JSONObject(raw);
            boolean usePerfweb = root.optBoolean("perfweb", false);
            StringBuilder sb = new StringBuilder();
            JSONArray cpus = root.optJSONArray("cpus");
            if (cpus != null) {
                for (int i = 0; i < cpus.length(); i++) {
                    JSONObject o = cpus.optJSONObject(i);
                    if (o == null) continue;
                    String dir = o.optString("dir", "");
                    String gov = o.optString("gov", "");
                    long min = o.optLong("min", -1);
                    long max = o.optLong("max", -1);
                    if (!validPath(dir) || min <= 0 || max <= 0 || min > max) continue;
                    if (gov.length() > 0) sb.append("wfile ").append(q(dir + "/scaling_governor")).append(" ").append(q(gov)).append("\n");
                    int slash = dir.lastIndexOf('/');
                    String grp = slash >= 0 ? dir.substring(slash + 1) : "";
                    if (usePerfweb && grp.matches("policy[0-9]+")) {
                        sb.append("perf_set ").append(q(grp)).append(" ").append(min).append(" ").append(max).append("\n");
                    } else {
                        sb.append("set_cpu ").append(q(dir)).append(" '' ").append(min).append(" ").append(max).append("\n");
                    }
                }
            }
            JSONObject g = root.optJSONObject("gpu");
            if (g != null) {
                boolean useKgsl = g.optBoolean("useKgsl", false);
                String kgsl = g.optString("kgsl", "");
                int maxPwr = g.optInt("maxPwr", -1);
                String devfreq = g.optString("devfreq", "");
                String gov = g.optString("gov", "");
                long min = g.optLong("min", -1);
                long max = g.optLong("max", -1);
                if (validPath(devfreq) && gov.length() > 0) {
                    sb.append("wfile ").append(q(devfreq + "/governor")).append(" ").append(q(gov)).append("\n");
                }
                if (usePerfweb && min > 0 && max > 0 && min <= max) {
                    sb.append("perf_set gpu ").append(min).append(" ").append(max).append("\n");
                } else if (useKgsl && validPath(kgsl) && maxPwr >= 0) {
                    sb.append("wfile ").append(q(kgsl + "/max_pwrlevel")).append(" ").append(maxPwr).append("\n");
                } else if (validPath(devfreq) && min > 0 && max > 0 && min <= max) {
                    sb.append("set_devfreq_range ").append(q(devfreq)).append(" ").append(min).append(" ").append(max).append("\n");
                }
            }
            if (sb.length() == 0) return fail("备份里没有可恢复的节点");
            Result r = runWrite(sb.toString(), "已恢复修改前原值");
            if (r.ok) sp.edit().remove(key).apply();
            return r;
        } catch (Throwable e) {
            return fail("备份解析失败：" + e.getMessage());
        }
    }

    static boolean contains(String[] arr, String v) {
        if (arr == null || v == null) return false;
        for (String a : arr) if (v.equals(a)) return true;
        return false;
    }

    private static String q(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static String joinLines(List<String> lines, int max) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size() && i < max; i++) {
            if (i > 0) sb.append("\n");
            sb.append(lines.get(i));
        }
        if (lines.size() > max) sb.append("\n…");
        return sb.toString();
    }

    private static String oneLine(String s) {
        if (s == null) return "";
        s = s.replace("\n", " ").replace("\r", " ").trim();
        return s.length() > 160 ? s.substring(0, 160) + "…" : s;
    }

    private static final String SCAN_SCRIPT =
            "id -u | sed 's/^/ROOT|/'\n" +
            "if [ -d /data/adb/modules/KernelSU-Tuner ] || [ -f /data/adb/ksu_tuner/config.conf ]; then echo \"KST|1\"; else echo \"KST|0\"; fi\n" +
            "ka=0; [ -f /data/adb/ksu_tuner/config.conf ] && grep -Eq '^(AUTOPILOT|APPWATCH|WATCHDOG)=1' /data/adb/ksu_tuner/config.conf 2>/dev/null && ka=1; " +
            "ps -A 2>/dev/null | grep -E 'autopilot\\.sh|appwatch\\.sh|watchdog\\.sh' | grep -v grep >/dev/null 2>&1 && ka=1; echo \"KSTA|$ka\"\n" +
            "pw=0; [ -x /data/local/tmp/perfweb/cgi-bin/set ] && ps -A -o ARGS 2>/dev/null | grep -F 'perfweb/lockd.sh' | grep -v grep >/dev/null 2>&1 && pw=1; echo \"PW|$pw\"\n" +
            "dump_cpu(){ d=\"$1\"; [ -d \"$d\" ] || return 0; " +
            "rel=$(cat \"$d/related_cpus\" 2>/dev/null | tr '\\n' ' '); " +
            "g=$(cat \"$d/scaling_governor\" 2>/dev/null); " +
            "gs=$(cat \"$d/scaling_available_governors\" 2>/dev/null | tr '\\n' ' '); " +
            "cu=$(cat \"$d/scaling_cur_freq\" 2>/dev/null); [ -n \"$cu\" ] || cu=$(cat \"$d/cpuinfo_cur_freq\" 2>/dev/null); " +
            "mn=$(cat \"$d/scaling_min_freq\" 2>/dev/null); mx=$(cat \"$d/scaling_max_freq\" 2>/dev/null); " +
            "fl=$(cat \"$d/scaling_available_frequencies\" 2>/dev/null | tr '\\n' ' '); " +
            "if [ -z \"$fl\" ]; then a=$(cat \"$d/cpuinfo_min_freq\" 2>/dev/null); b=$(cat \"$d/cpuinfo_max_freq\" 2>/dev/null); fl=\"$a $b\"; fi; " +
            "printf 'CPU|%s|%s|%s|%s|%s|%s|%s|%s\\n' \"$d\" \"$rel\" \"$g\" \"$gs\" \"$cu\" \"$mn\" \"$mx\" \"$fl\"; " +
            "}\n" +
            "n=0; for d in /sys/devices/system/cpu/cpufreq/policy*; do [ -d \"$d\" ] || continue; dump_cpu \"$d\"; n=$((n+1)); done\n" +
            "if [ \"$n\" = 0 ]; then for d in /sys/devices/system/cpu/cpu[0-9]*/cpufreq; do [ -d \"$d\" ] && dump_cpu \"$d\"; done; fi\n" +
            "kgsl=''; [ -d /sys/class/kgsl/kgsl-3d0 ] && kgsl=/sys/class/kgsl/kgsl-3d0\n" +
            "df=''; [ -n \"$kgsl\" ] && [ -d \"$kgsl/devfreq\" ] && df=\"$kgsl/devfreq\"\n" +
            "if [ -z \"$df\" ]; then for d in /sys/class/devfreq/*; do [ -d \"$d\" ] || continue; case \"${d##*/}\" in *mali*|*gpu*|*kgsl*|*adreno*) df=\"$d\"; break;; esac; done; fi\n" +
            "if [ -n \"$df\" ]; then " +
            "model=$(cat \"$kgsl/gpu_model\" 2>/dev/null); [ -n \"$model\" ] || model=$(cat \"$df/name\" 2>/dev/null); " +
            "gov=$(cat \"$df/governor\" 2>/dev/null); gs=$(cat \"$df/available_governors\" 2>/dev/null | tr '\\n' ' '); " +
            "cu=$(cat \"$df/cur_freq\" 2>/dev/null); [ -n \"$cu\" ] || cu=$(cat \"$kgsl/gpuclk\" 2>/dev/null); " +
            "mn=$(cat \"$df/min_freq\" 2>/dev/null); mx=$(cat \"$df/max_freq\" 2>/dev/null); " +
            "fl=$(cat \"$kgsl/gpu_available_frequencies\" 2>/dev/null); [ -n \"$fl\" ] || fl=$(cat \"$df/available_frequencies\" 2>/dev/null); " +
            "np=$(cat \"$kgsl/num_pwrlevels\" 2>/dev/null); mp=$(cat \"$kgsl/max_pwrlevel\" 2>/dev/null); " +
            "printf 'GPU|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s\\n' \"$model\" \"$df\" \"$gov\" \"$gs\" \"$cu\" \"$mn\" \"$mx\" \"$fl\" \"$kgsl\" \"$np\" \"$mp\"; " +
            "fi\n";

    private static final String WRITE_HELPERS =
            "perf_set(){ g=\"$1\"; imn=\"$2\"; imx=\"$3\"; [ -x /data/local/tmp/perfweb/cgi-bin/set ] || { echo \"ERR|perf|$g|cgi-missing\"; return 1; }; " +
            "out=$(QUERY_STRING=\"g=$g&min=$imn&max=$imx\" sh /data/local/tmp/perfweb/cgi-bin/set 2>&1); " +
            "last=$(printf '%s\\n' \"$out\" | tail -n 1); case \"$last\" in ok*) echo \"OK|perf|$g|$imn|$imx\"; return 0;; *) echo \"ERR|perf|$g|$last\"; return 1;; esac; }\n" +
            "wfile(){ p=\"$1\"; v=\"$2\"; [ -f \"$p\" ] || { echo \"ERR|$p|$v|missing\"; return 1; }; " +
            "( printf '%s' \"$v\" > \"$p\" ) 2>/dev/null; i=0; " +
            "while [ \"$i\" -lt 6 ]; do now=$(cat \"$p\" 2>/dev/null | tr -d '\\n\\r'); " +
            "if [ \"$now\" = \"$v\" ]; then echo \"OK|$p|$v\"; return 0; fi; i=$((i+1)); sleep 0.03 2>/dev/null; done; " +
            "now=$(cat \"$p\" 2>/dev/null | tr -d '\\n\\r'); echo \"ERR|$p|$v|$now\"; return 1; }\n" +
            "set_cpu(){ d=\"$1\"; g=\"$2\"; lo=\"$3\"; hi=\"$4\"; [ -d \"$d\" ] || { echo \"ERR|$d|missing\"; return 1; }; " +
            "case \"$lo$hi\" in *[!0-9]*|'') echo \"ERR|$d|bad-range\"; return 1;; esac; " +
            "if [ \"$lo\" -gt \"$hi\" ]; then echo \"ERR|$d|min-gt-max\"; return 1; fi; " +
            "[ -z \"$g\" ] || wfile \"$d/scaling_governor\" \"$g\"; " +
            "cmn=$(cat \"$d/scaling_min_freq\" 2>/dev/null | tr -d '\\n\\r'); cmx=$(cat \"$d/scaling_max_freq\" 2>/dev/null | tr -d '\\n\\r'); " +
            "case \"$cmn$cmx\" in *[!0-9]*|'') cmn=\"$hi\"; cmx=\"$hi\";; esac; " +
            "if [ \"$hi\" -lt \"$cmn\" ]; then wfile \"$d/scaling_min_freq\" \"$lo\"; wfile \"$d/scaling_max_freq\" \"$hi\"; " +
            "else wfile \"$d/scaling_max_freq\" \"$hi\"; wfile \"$d/scaling_min_freq\" \"$lo\"; fi; }\n" +
            "set_devfreq_max(){ d=\"$1\"; hi=\"$2\"; [ -d \"$d\" ] || { echo \"ERR|$d|missing\"; return 1; }; " +
            "case \"$hi\" in *[!0-9]*|'') echo \"ERR|$d|bad-freq\"; return 1;; esac; " +
            "cmn=$(cat \"$d/min_freq\" 2>/dev/null | tr -d '\\n\\r'); " +
            "if [ -n \"$cmn\" ] && [ \"$hi\" -lt \"$cmn\" ]; then " +
            "lo=''; for v in $(cat \"$d/available_frequencies\" 2>/dev/null); do case \"$v\" in ''|*[!0-9]*) continue;; esac; if [ -z \"$lo\" ] || [ \"$v\" -lt \"$lo\" ]; then lo=\"$v\"; fi; done; " +
            "[ -n \"$lo\" ] && wfile \"$d/min_freq\" \"$lo\"; fi; " +
            "wfile \"$d/max_freq\" \"$hi\"; }\n" +
            "set_devfreq_range(){ d=\"$1\"; lo=\"$2\"; hi=\"$3\"; [ -d \"$d\" ] || { echo \"ERR|$d|missing\"; return 1; }; " +
            "case \"$lo$hi\" in *[!0-9]*|'') echo \"ERR|$d|bad-range\"; return 1;; esac; " +
            "if [ \"$lo\" -gt \"$hi\" ]; then echo \"ERR|$d|min-gt-max\"; return 1; fi; " +
            "cmn=$(cat \"$d/min_freq\" 2>/dev/null | tr -d '\\n\\r'); " +
            "if [ \"$hi\" -lt \"$cmn\" ]; then wfile \"$d/min_freq\" \"$lo\"; wfile \"$d/max_freq\" \"$hi\"; " +
            "else wfile \"$d/max_freq\" \"$hi\"; wfile \"$d/min_freq\" \"$lo\"; fi; }\n";
}
