package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 内存回收参数与块设备 IO 调度的只读扫描 / 有限写入。
 *
 * <p>只写固定白名单节点：/proc/sys/vm/swappiness、vfs_cache_pressure、指定块设备的
 * scheduler 与 read_ahead_kb。不修改 ZRAM 压缩算法/容量，不重建 swap，不写任意路径。
 * 首次修改前保存旧值；可一键恢复；每次写入都回读确认，失败尝试回滚。调用会走现有
 * Root 通道，可能触发授权提示；没有 Root 时明确失败，不绕过。</p>
 */
final class PlatformTuner {
    static final String PREFS = "platform_tuner_v1";
    private static final String K_SWAP = "mem_swappiness";
    private static final String K_VFS = "mem_vfs_cache_pressure";
    private static final String K_IO_PREFIX = "io_";
    private static final String K_MEM_PRESET = "mem_preset";

    static final class IoDevice {
        final String device;
        final String scheduler;
        final String[] available;
        final int readAheadKb;

        IoDevice(String device, String scheduler, String[] available, int readAheadKb) {
            this.device = device == null ? "" : device;
            this.scheduler = scheduler == null ? "" : scheduler;
            this.available = available == null ? new String[0] : available;
            this.readAheadKb = readAheadKb;
        }
    }

    static final class Snapshot {
        final boolean root;
        final int swappiness;
        final int vfsCachePressure;
        final String meminfo;
        final String zram;
        final List<IoDevice> io;
        final String error;

        Snapshot(boolean root, int swappiness, int vfsCachePressure, String meminfo,
                 String zram, List<IoDevice> io, String error) {
            this.root = root;
            this.swappiness = swappiness;
            this.vfsCachePressure = vfsCachePressure;
            this.meminfo = meminfo == null ? "" : meminfo;
            this.zram = zram == null ? "" : zram;
            this.io = io == null ? Collections.<IoDevice>emptyList() : io;
            this.error = error == null ? "" : error;
        }

        boolean hasMemoryValues() {
            return swappiness >= 0 && vfsCachePressure >= 0;
        }
    }

    static final class Result {
        final boolean ok;
        final String message;

        Result(boolean ok, String message) {
            this.ok = ok;
            this.message = message == null ? "" : message;
        }
    }

    private PlatformTuner() {}

    static boolean validDevice(String d) {
        return PlatformPolicy.validDevice(d);
    }

    static boolean validScheduler(String s) {
        return PlatformPolicy.validScheduler(s);
    }

    static int clampReadAhead(int kb) {
        return PlatformPolicy.clampReadAhead(kb);
    }

    static Snapshot scan(Context context) {
        if (context == null) {
            return new Snapshot(false, -1, -1, "", "", null, "缺少 Context");
        }
        RootBridge.init(context);
        String script =
                "echo __VM__;"
                        + " cat /proc/sys/vm/swappiness 2>/dev/null;"
                        + " cat /proc/sys/vm/vfs_cache_pressure 2>/dev/null;"
                        + " echo __MEM__;"
                        + " grep -E '^(MemTotal|MemAvailable|SwapTotal|SwapFree):' /proc/meminfo 2>/dev/null;"
                        + " echo __ZRAM__;"
                        + " for f in disksize mem_used_total comp_algorithm; do"
                        + " echo \"$f=$(cat /sys/block/zram0/$f 2>/dev/null)\"; done;"
                        + " echo \"mm_stat=$(head -n 1 /sys/block/zram0/mm_stat 2>/dev/null)\";"
                        + " echo __IO__;"
                        + " for s in /sys/block/*/queue/scheduler; do"
                        + " [ -r \"$s\" ] || continue;"
                        + " d=${s#/sys/block/}; d=${d%%/*};"
                        + " echo \"$d|$(cat \"$s\" 2>/dev/null)|$(cat \"${s%scheduler}read_ahead_kb\" 2>/dev/null)\";"
                        + " done";
        RootBridge.CmdResult r;
        try {
            r = RootBridge.runRoot(script, 20000);
        } catch (Throwable t) {
            return new Snapshot(false, -1, -1, "", "", null,
                    "读取失败：" + t.getClass().getSimpleName());
        }
        if (r == null || r.timedOut) {
            return new Snapshot(false, -1, -1, "", "", null,
                    "读取超时或没有返回；需要可用的 Root 通道");
        }
        String out = r.out == null ? "" : r.out;
        if (!r.ok() || !out.contains("__VM__")) {
            return new Snapshot(false, -1, -1, "", "", null,
                    "没有读到节点（" + (out.length() > 120 ? out.substring(0, 120) + "…" : out)
                            + "）；需要可用的 Root 通道");
        }
        String vm = section(out, "__VM__", "__MEM__");
        String mem = section(out, "__MEM__", "__ZRAM__");
        String zram = section(out, "__ZRAM__", "__IO__");
        String io = section(out, "__IO__", null);
        int swappiness = -1, vfs = -1;
        String[] lines = vm.split("\n");
        for (String line : lines) {
            String t = line.trim();
            if (t.length() == 0) continue;
            int n = parseInt(t, -1);
            if (n < 0) continue;
            if (swappiness < 0) swappiness = n;
            else if (vfs < 0) vfs = n;
        }
        List<IoDevice> devices = new ArrayList<IoDevice>();
        for (String line : io.split("\n")) {
            String t = line.trim();
            if (t.length() == 0 || t.indexOf('|') < 0) continue;
            String[] p = t.split("\\|", -1);
            if (p.length < 3) continue;
            String d = p[0].trim();
            if (!validDevice(d)) continue;
            if (d.startsWith("loop") || d.startsWith("ram") || d.startsWith("zram")) continue;
            String schedRaw = p[1].trim();
            String active = parseActiveScheduler(schedRaw);
            String[] avail = parseSchedulers(schedRaw);
            int ra = parseInt(p[2].trim(), -1);
            devices.add(new IoDevice(d, active, avail, ra));
        }
        return new Snapshot(true, swappiness, vfs, mem.trim(), zram.trim(), devices, "");
    }

    private static String section(String out, String start, String end) {
        int a = out.indexOf(start);
        if (a < 0) return "";
        a += start.length();
        int b = end == null ? -1 : out.indexOf(end, a);
        if (b < 0) b = out.length();
        return out.substring(a, b);
    }

    static String parseActiveScheduler(String raw) {
        return PlatformPolicy.parseActiveScheduler(raw);
    }

    static String[] parseSchedulers(String raw) {
        return PlatformPolicy.parseSchedulers(raw);
    }

    static boolean hasBackup(Context context) {
        if (context == null) return false;
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (sp.contains(K_SWAP) || sp.contains(K_VFS)) return true;
        for (String k : sp.getAll().keySet()) {
            if (k.startsWith(K_IO_PREFIX)) return true;
        }
        return false;
    }

    static String backupSummary(Context context) {
        if (context == null) return "";
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        StringBuilder b = new StringBuilder();
        if (sp.contains(K_SWAP) || sp.contains(K_VFS)) {
            b.append("内存：swappiness=").append(sp.getInt(K_SWAP, -1))
                    .append("，vfs_cache_pressure=").append(sp.getInt(K_VFS, -1)).append('\n');
        }
        List<String> keys = new ArrayList<String>(sp.getAll().keySet());
        Collections.sort(keys);
        for (String k : keys) {
            if (!k.startsWith(K_IO_PREFIX)) continue;
            b.append("IO ").append(k.substring(K_IO_PREFIX.length()))
                    .append("：").append(sp.getString(k, "")).append('\n');
        }
        return b.toString().trim();
    }

    static Result applyMemory(Context context, int swappiness, int vfsCachePressure,
                              String presetLabel) {
        if (context == null) return new Result(false, "缺少 Context");
        if (swappiness < 0 || swappiness > 200) return new Result(false, "swappiness 超出 0..200");
        if (vfsCachePressure < 0 || vfsCachePressure > 1000) {
            return new Result(false, "vfs_cache_pressure 超出 0..1000");
        }
        RootBridge.init(context);
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int oldSwap = readIntFileViaRoot("/proc/sys/vm/swappiness");
        int oldVfs = readIntFileViaRoot("/proc/sys/vm/vfs_cache_pressure");
        if (oldSwap < 0 || oldVfs < 0) {
            return new Result(false, "读取旧值失败；需要可用的 Root 通道");
        }
        if (!sp.contains(K_SWAP)) sp.edit().putInt(K_SWAP, oldSwap).apply();
        if (!sp.contains(K_VFS)) sp.edit().putInt(K_VFS, oldVfs).apply();
        if (presetLabel != null && presetLabel.length() > 0) {
            sp.edit().putString(K_MEM_PRESET, presetLabel).apply();
        }
        String script =
                "echo " + swappiness + " > /proc/sys/vm/swappiness 2>/dev/null;"
                        + " echo " + vfsCachePressure + " > /proc/sys/vm/vfs_cache_pressure 2>/dev/null;"
                        + " echo -n 'RB '; cat /proc/sys/vm/swappiness 2>/dev/null;"
                        + " echo -n ' '; cat /proc/sys/vm/vfs_cache_pressure 2>/dev/null";
        RootBridge.CmdResult r = run(script);
        String out = r == null ? "" : r.out;
        String[] p = out.replace("RB", " ").trim().split("\\s+");
        int gotSwap = p.length > 0 ? parseInt(p[0], -1) : -1;
        int gotVfs = p.length > 1 ? parseInt(p[1], -1) : -1;
        if (gotSwap == swappiness && gotVfs == vfsCachePressure) {
            return new Result(true, "已写入并回读：swappiness=" + gotSwap
                    + "，vfs_cache_pressure=" + gotVfs
                    + "。只影响本次开机，重启恢复内核默认。");
        }
        // 回读不一致：尝试恢复刚读到的旧值，记录真实结果。
        String restore = "echo " + oldSwap + " > /proc/sys/vm/swappiness 2>/dev/null;"
                + " echo " + oldVfs + " > /proc/sys/vm/vfs_cache_pressure 2>/dev/null";
        run(restore);
        return new Result(false, "写入后回读不一致（当前 " + gotSwap + "/" + gotVfs
                + "）；已尝试恢复旧值 " + oldSwap + "/" + oldVfs + "，请重新扫描确认。");
    }

    static Result applyIo(Context context, String device, String scheduler, int readAheadKb) {
        if (context == null) return new Result(false, "缺少 Context");
        if (!validDevice(device)) return new Result(false, "设备名不合法");
        if (!validScheduler(scheduler)) return new Result(false, "调度器名不合法");
        int ra = clampReadAhead(readAheadKb);
        RootBridge.init(context);
        String schedPath = "/sys/block/" + device + "/queue/scheduler";
        String raPath = "/sys/block/" + device + "/queue/read_ahead_kb";
        String read = "cat " + schedPath + " 2>/dev/null; echo ---; cat " + raPath + " 2>/dev/null";
        RootBridge.CmdResult rr = run(read);
        if (rr == null || !rr.ok() || rr.out == null || rr.out.indexOf("---") < 0) {
            return new Result(false, "读取设备 " + device + " 失败；需要可用的 Root 通道");
        }
        String[] before = rr.out.split("---", -1);
        String schedRaw = before[0].trim();
        int oldRa = parseInt(before.length > 1 ? before[1].trim() : "", -1);
        String[] avail = parseSchedulers(schedRaw);
        String oldSched = parseActiveScheduler(schedRaw);
        boolean supported = false;
        for (String a : avail) if (a.equals(scheduler)) supported = true;
        if (!supported) {
            return new Result(false, "设备 " + device + " 不支持调度器 " + scheduler
                    + "；可选：" + join(avail));
        }
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String key = K_IO_PREFIX + device;
        if (!sp.contains(key) && oldSched.length() > 0 && oldRa >= 0) {
            sp.edit().putString(key, oldSched + "|" + oldRa).apply();
        }
        String script = "echo " + scheduler + " > " + schedPath + " 2>/dev/null;"
                + " echo " + ra + " > " + raPath + " 2>/dev/null;"
                + " echo -n 'RB '; cat " + schedPath + " 2>/dev/null;"
                + " echo -n ' '; cat " + raPath + " 2>/dev/null";
        RootBridge.CmdResult r = run(script);
        String out = r == null ? "" : r.out;
        String[] p = out.replace("RB", " ").trim().split("\\s+");
        String gotSched = p.length > 0 ? parseActiveScheduler(p[0]) : "";
        int gotRa = p.length > 1 ? parseInt(p[1], -1) : -1;
        if (scheduler.equals(gotSched) && ra == gotRa) {
            return new Result(true, "已写入并回读 " + device + "：调度器=" + gotSched
                    + "，预读=" + gotRa + " KiB。只影响本次开机。");
        }
        if (oldSched.length() > 0 && oldRa >= 0) {
            run("echo " + q(oldSched) + " > " + schedPath + " 2>/dev/null;"
                    + " echo " + oldRa + " > " + raPath + " 2>/dev/null");
        }
        return new Result(false, "写入后回读不一致（" + gotSched + "/" + gotRa
                + "）；已尝试恢复旧值。");
    }

    static Result restoreAll(Context context) {
        if (context == null) return new Result(false, "缺少 Context");
        RootBridge.init(context);
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean any = false;
        boolean failed = false;
        StringBuilder msg = new StringBuilder();
        if (sp.contains(K_SWAP) && sp.contains(K_VFS)) {
            any = true;
            int sw = sp.getInt(K_SWAP, -1);
            int vf = sp.getInt(K_VFS, -1);
            RootBridge.CmdResult r = run("echo " + sw + " > /proc/sys/vm/swappiness 2>/dev/null;"
                    + " echo " + vf + " > /proc/sys/vm/vfs_cache_pressure 2>/dev/null;"
                    + " echo -n 'RB '; cat /proc/sys/vm/swappiness 2>/dev/null;"
                    + " echo -n ' '; cat /proc/sys/vm/vfs_cache_pressure 2>/dev/null");
            String[] p = (r == null ? "" : r.out).replace("RB", " ").trim().split("\\s+");
            boolean ok = sw == parseInt(p.length > 0 ? p[0] : "", -1)
                    && vf == parseInt(p.length > 1 ? p[1] : "", -1);
            if (ok) {
                sp.edit().remove(K_SWAP).remove(K_VFS).remove(K_MEM_PRESET).apply();
                msg.append("内存参数已恢复。 ");
            } else {
                failed = true;
                msg.append("内存参数恢复回读不一致，保留备份。 ");
            }
        }
        List<String> keys = new ArrayList<String>();
        for (String k : sp.getAll().keySet()) if (k.startsWith(K_IO_PREFIX)) keys.add(k);
        Collections.sort(keys);
        for (String k : keys) {
            any = true;
            String d = k.substring(K_IO_PREFIX.length());
            if (!validDevice(d)) {
                failed = true;
                continue;
            }
            String v = sp.getString(k, "");
            String[] p = v.split("\\|", -1);
            if (p.length < 2 || !validScheduler(p[0])) {
                failed = true;
                continue;
            }
            int ra = parseInt(p[1], -1);
            if (ra < 0) {
                failed = true;
                continue;
            }
            RootBridge.CmdResult r = run("echo " + q(p[0]) + " > /sys/block/" + d
                    + "/queue/scheduler 2>/dev/null; echo " + ra + " > /sys/block/" + d
                    + "/queue/read_ahead_kb 2>/dev/null; echo -n 'RB '; cat /sys/block/" + d
                    + "/queue/scheduler 2>/dev/null; echo -n ' '; cat /sys/block/" + d
                    + "/queue/read_ahead_kb 2>/dev/null");
            String[] o = (r == null ? "" : r.out).replace("RB", " ").trim().split("\\s+");
            boolean ok = p[0].equals(parseActiveScheduler(o.length > 0 ? o[0] : ""))
                    && ra == parseInt(o.length > 1 ? o[1] : "", -1);
            if (ok) {
                sp.edit().remove(k).apply();
                msg.append("IO ").append(d).append(" 已恢复。 ");
            } else {
                failed = true;
                msg.append("IO ").append(d).append(" 恢复失败，保留备份。 ");
            }
        }
        if (!any) return new Result(false, "没有可恢复的内存/IO 快照。");
        return new Result(!failed, msg.toString().trim()
                + (failed ? " 有失败项，请重新扫描确认。" : ""));
    }

    private static int readIntFileViaRoot(String path) {
        RootBridge.CmdResult r = run("cat " + path + " 2>/dev/null");
        return r == null ? -1 : parseInt(r.out == null ? "" : r.out.trim(), -1);
    }

    private static RootBridge.CmdResult run(String script) {
        try {
            return RootBridge.runRoot(script, 12000);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int parseInt(String s, int fallback) {
        try { return Integer.parseInt(s.trim()); } catch (Throwable t) { return fallback; }
    }

    private static String join(String[] values) {
        if (values == null || values.length == 0) return "（无）";
        StringBuilder b = new StringBuilder();
        for (String v : values) {
            if (b.length() > 0) b.append("/");
            b.append(v);
        }
        return b.toString();
    }

    private static String q(String s) {
        return "'" + (s == null ? "" : s.replace("'", "'\\''")) + "'";
    }
}
