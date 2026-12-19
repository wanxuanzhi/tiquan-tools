package com.dsh.perf.root;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * 只读 GPU 频率采样：优先直接读取 sysfs；应用 UID 被 SELinux/DAC 拒绝时，用已授权的 Root
 * 只读通道一次探测多源节点。结果交给 GpuClockPolicy 做缓存、重试计数与显示。
 *
 * <p>所有异常都在这里收口，不向上冒泡；调用方只拿字符串，永远不会因为 GPU 节点异常而中断
 * CPU/电池/温度采样。</p>
 */
final class GpuClockSampler {
    private static final Object LOCK = new Object();
    private static final GpuClockPolicy POLICY = new GpuClockPolicy();

    private static final int ROOT_TIMEOUT_MS = 1200;
    private static final long AUTH_CACHE_MS = 15000L;
    private static final long CANDIDATE_CACHE_MS = 60000L;
    private static final long ROOT_RETRY_BACKOFF_MS = 5000L;
    private static final int ROOT_ATTEMPTS = 2;

    private static long nextAuthCheckAt = 0L;
    private static long nextRootAttemptAt = 0L;
    private static boolean rootAllowed = false;
    private static long candidateBuiltAt = 0L;
    private static String[] candidateCache = null;
    private static String lastSelinux = "";

    private GpuClockSampler() {}

    /** MetricBus 采样线程调用。返回值始终非空；首次读取中、缓存、不可用都走同一状态机。 */
    static String sample(Context context) {
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            try {
                boolean authorized = rootAllowed(context, now);
                String[] paths = candidates(now);
                Probe probe = new Probe();
                probe.authorized = authorized;

                // 直接读取失败时最多再试一次；单次 sysfs 读取通常很快，重试只针对拒绝/错误。
                readDirect(paths, probe);
                if (probe.mhz < 0L && (probe.directDenied || probe.directError)) {
                    sleepQuietly(40L);
                    readDirect(paths, probe);
                }

                if (probe.mhz < 0L && authorized && now >= nextRootAttemptAt) {
                    readRoot(paths, probe);
                }

                if (probe.mhz >= 0L) {
                    POLICY.accept(probe.mhz, probe.path, probe.fromRoot, now);
                    nextRootAttemptAt = 0L;
                } else {
                    POLICY.fail(classify(probe), now);
                    if (probe.rootAttempted) {
                        nextRootAttemptAt = now + ROOT_RETRY_BACKOFF_MS;
                    }
                }
            } catch (Throwable ignored) {
                // 最外层兜底：任何异常只记为一次未知失败，不打断 MetricBus 其它指标。
                POLICY.fail(GpuClockPolicy.REASON_UNKNOWN, now);
            }
            return POLICY.snapshot(now, I18n.english(context)).value;
        }
    }

    /** 诊断摘要/导出包用；会刷新一次并以当前语言返回可读文本。 */
    static String diagnosticText(Context context) {
        sample(context);
        synchronized (LOCK) {
            return describeLocked();
        }
    }

    /** 仅看已有缓存，不触发 Root/系统调用；用于 UI 或轻量报告。 */
    static String cachedDiagnosticText(Context context) {
        synchronized (LOCK) {
            return describeLocked();
        }
    }

    static String currentValue(Context context) {
        synchronized (LOCK) {
            return POLICY.snapshot(System.currentTimeMillis(), I18n.english(context)).value;
        }
    }

    static String currentBadge(Context context) {
        synchronized (LOCK) {
            return POLICY.snapshot(System.currentTimeMillis(), I18n.english(context)).badge;
        }
    }

    private static String describeLocked() {
        long now = System.currentTimeMillis();
        GpuClockPolicy.Snapshot s = POLICY.snapshot(now, false);
        StringBuilder sb = new StringBuilder();
        sb.append("状态：").append(s.state).append('\n');
        sb.append("当前显示：").append(s.value)
                .append(s.badge.length() == 0 ? "" : "（" + s.badge + "）").append('\n');
        sb.append("当前读数：").append(s.mhz < 0L ? "无" : (s.mhz + " MHz")).append('\n');
        sb.append("节点路径：").append(s.path.length() == 0 ? "尚未成功" : s.path).append('\n');
        sb.append("读取通道：").append(s.lastSuccessAt <= 0L ? "尚未成功"
                : (s.fromRoot ? "Root 只读" : "直接读取")).append('\n');
        sb.append("最近成功：").append(timeText(s.lastSuccessAt, now)).append('\n');
        sb.append("最近尝试：").append(timeText(s.lastAttemptAt, now)).append('\n');
        sb.append("连续失败：").append(s.failStreak).append(" / ").append(GpuClockPolicy.FAIL_LIMIT).append('\n');
        if (s.reason.length() == 0) {
            sb.append("失败原因：无\n");
        } else {
            sb.append("失败原因：").append(s.reason)
                    .append("（").append(GpuClockPolicy.reasonLabel(s.reason, false)).append("）\n");
        }
        sb.append("SELinux(enforce)：").append(selinuxText()).append('\n');

        String[] paths = candidates(System.currentTimeMillis());
        sb.append("候选节点（按优先级）：\n");
        boolean foundCurrent = false;
        for (String path : paths) {
            boolean current = path.equals(s.path);
            if (current) foundCurrent = true;
            sb.append(" - ").append(path).append(current ? "  ← 当前" : "").append('\n');
        }
        if (s.path.length() > 0 && !foundCurrent) {
            sb.append(" - ").append(s.path).append("  ← 当前（Root 探测发现）\n");
        }
        return sb.toString();
    }

    private static String timeText(long at, long now) {
        if (at <= 0L) return "尚无";
        String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(at));
        long age = now - at;
        if (age < 0L) age = 0L;
        long sec = age / 1000L;
        if (sec < 60L) return stamp + "（" + sec + " 秒前）";
        if (sec < 3600L) return stamp + "（" + (sec / 60L) + " 分钟前）";
        return stamp;
    }

    private static String selinuxText() {
        if ("1".equals(lastSelinux)) return "Enforcing (1)";
        if ("0".equals(lastSelinux)) return "Permissive (0)";
        ReadResult r = readText("/sys/fs/selinux/enforce");
        String v = r.text.trim();
        if ("1".equals(v)) return "Enforcing (1)";
        if ("0".equals(v)) return "Permissive (0)";
        return "不可读（" + (r.error.length() == 0 ? "未知" : r.error) + "）";
    }

    private static boolean rootAllowed(Context context, long now) {
        if (now >= nextAuthCheckAt) {
            nextAuthCheckAt = now + AUTH_CACHE_MS;
            try {
                rootAllowed = AccessGate.canUseRootTools(context);
            } catch (Throwable ignored) {
                rootAllowed = false;
            }
        }
        return rootAllowed;
    }

    private static String[] candidates(long now) {
        if (candidateCache == null || now - candidateBuiltAt > CANDIDATE_CACHE_MS
                || now < candidateBuiltAt) {
            candidateCache = buildCandidates();
            candidateBuiltAt = now;
        }
        return candidateCache;
    }

    private static String[] buildCandidates() {
        LinkedHashSet<String> out = new LinkedHashSet<String>();
        out.add("/sys/class/kgsl/kgsl-3d0/gpuclk");
        out.add("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq");
        out.add("/sys/class/devfreq/gpufreq/cur_freq");

        File dir = new File("/sys/class/devfreq");
        File[] files = null;
        try { files = dir.listFiles(); } catch (Throwable ignored) {}
        if (files != null) {
            List<File> gpuDirs = new ArrayList<File>();
            for (File f : files) {
                if (f == null) continue;
                String name = f.getName();
                if (!safeName(name) || !gpuName(name)) continue;
                try {
                    if (f.isDirectory()) gpuDirs.add(f);
                } catch (Throwable ignored) {}
            }
            Collections.sort(gpuDirs, new Comparator<File>() {
                public int compare(File a, File b) {
                    int ra = devfreqRank(a.getName());
                    int rb = devfreqRank(b.getName());
                    if (ra != rb) return ra < rb ? -1 : 1;
                    return a.getName().compareToIgnoreCase(b.getName());
                }
            });
            for (File f : gpuDirs) {
                out.add(f.getPath() + "/cur_freq");
                out.add(f.getPath() + "/gpuclk");
            }
        }

        out.add("/sys/kernel/gpu/gpu_clock");
        out.add("/sys/kernel/gpu/gpu_freq");
        out.add("/sys/module/ged/parameters/gpu_cur_freq");
        out.add("/sys/module/ged/parameters/gpu_freq");
        out.add("/sys/class/kgsl/kgsl-3d0/gpu_clock");
        return out.toArray(new String[out.size()]);
    }

    private static int devfreqRank(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        if (n.contains("kgsl")) return 0;
        if (n.contains("gpufreq")) return 1;
        if (n.contains("gpu")) return 2;
        if (n.contains("adreno")) return 3;
        if (n.contains("mali")) return 4;
        if (n.contains("pvr") || n.contains("rgx") || n.contains("xclipse")) return 5;
        return 6;
    }

    private static boolean gpuName(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        return n.contains("gpu") || n.contains("kgsl") || n.contains("adreno")
                || n.contains("mali") || n.contains("pvr") || n.contains("rgx")
                || n.contains("xclipse") || n.contains("sgpu");
    }

    private static boolean safeName(String name) {
        if (name == null || name.length() == 0) return false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-' || c == ',';
            if (!ok) return false;
        }
        return true;
    }

    private static void readDirect(String[] paths, Probe probe) {
        String zeroPath = null;
        for (int i = 0; i < paths.length; i++) {
            String path = paths[i];
            ReadResult rr = readText(path);
            if (rr.error.length() > 0) {
                markError(rr.error, probe);
                continue;
            }
            long mhz = GpuClockPolicy.parseMhz(rr.text);
            if (mhz > 0L) {
                probe.mhz = mhz;
                probe.path = path;
                probe.fromRoot = false;
                return;
            }
            if (mhz == 0L && zeroPath == null) {
                zeroPath = path;
            } else if (mhz < 0L) {
                probe.directError = true;
            }
        }
        if (probe.mhz < 0L && zeroPath != null) {
            probe.mhz = 0L;
            probe.path = zeroPath;
            probe.fromRoot = false;
        }
    }

    private static void markError(String message, Probe probe) {
        String m = message == null ? "" : message.toLowerCase(Locale.US);
        if (m.contains("permission denied") || m.contains("eacces")
                || m.contains("operation not permitted")) {
            probe.directDenied = true;
        } else if (m.contains("no such file") || m.contains("not found")
                || m.contains("enoent")) {
            probe.directMissing = true;
        } else {
            probe.directError = true;
        }
    }

    private static void readRoot(String[] paths, Probe probe) {
        probe.rootAttempted = true;
        String script = buildRootScript(paths);
        for (int attempt = 0; attempt < ROOT_ATTEMPTS; attempt++) {
            RootBridge.CmdResult r = null;
            try {
                r = RootBridge.runRoot(script, ROOT_TIMEOUT_MS);
            } catch (Throwable ignored) {
                probe.rootError = true;
            }
            if (r != null) {
                if (r.timedOut) probe.rootTimeout = true;
                else if (!r.ok()) probe.rootError = true;
                if (parseRootOutput(r.out, probe)) return;
                if (!r.timedOut && r.ok() && r.out != null && r.out.trim().length() == 0) {
                    probe.rootHadData = false;
                }
            }
            if (attempt + 1 < ROOT_ATTEMPTS) sleepQuietly(80L);
        }
    }

    private static boolean parseRootOutput(String out, Probe probe) {
        if (out == null || out.length() == 0) return false;
        String zeroPath = null;
        String[] lines = out.replace("\r", "").split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.startsWith("GPUCLK_OK|")) {
                String[] p = line.split("\\|", 3);
                if (p.length < 3) continue;
                probe.rootHadData = true;
                long mhz = GpuClockPolicy.parseMhz(p[2]);
                if (mhz > 0L && probe.mhz < 0L) {
                    probe.mhz = mhz;
                    probe.path = p[1];
                    probe.fromRoot = true;
                }
                if (mhz == 0L && zeroPath == null) zeroPath = p[1];
            } else if (line.startsWith("GPUCLK_SELINUX|")) {
                String[] p = line.split("\\|", 2);
                if (p.length == 2) lastSelinux = p[1].trim();
            } else if (line.startsWith("GPUCLK_ERR|")) {
                probe.rootHadError = true;
                String m = line.toLowerCase(Locale.US);
                if (m.contains("avc") || m.contains("selinux")) probe.rootSelinux = true;
                if (m.contains("permission denied") || m.contains("eacces")
                        || m.contains("operation not permitted")) probe.rootDenied = true;
            }
        }
        if (probe.mhz < 0L && zeroPath != null) {
            probe.mhz = 0L;
            probe.path = zeroPath;
            probe.fromRoot = true;
        }
        return probe.mhz >= 0L;
    }

    private static String buildRootScript(String[] paths) {
        StringBuilder s = new StringBuilder();
        s.append("probe_gpu_clock(){\n");
        s.append("  _f=\"$1\"; [ -e \"$_f\" ] || return 0;\n");
        s.append("  _v=$(cat \"$_f\" 2>&1); _rc=$?;\n");
        s.append("  _v=$(printf '%s\\n' \"$_v\" | head -n 1);\n");
        s.append("  if [ $_rc -eq 0 ]; then printf 'GPUCLK_OK|%s|%s\\n' \"$_f\" \"$_v\"; ");
        s.append("else printf 'GPUCLK_ERR|%s|%s\\n' \"$_f\" \"$_v\"; fi\n");
        s.append("}\n");
        for (int i = 0; i < paths.length; i++) {
            s.append("probe_gpu_clock ").append(shellQuote(paths[i])).append('\n');
        }
        s.append("for _d in /sys/class/devfreq/*; do\n");
        s.append("  [ -d \"$_d\" ] || continue;\n");
        s.append("  case \"${_d##*/}\" in *gpu*|*kgsl*|*adreno*|*mali*|*pvr*|*rgx*|*xclipse*|*sgpu*) ;; *) continue;; esac\n");
        s.append("  probe_gpu_clock \"$_d/cur_freq\"; probe_gpu_clock \"$_d/gpuclk\"\n");
        s.append("done\n");
        s.append("_s=$(cat /sys/fs/selinux/enforce 2>/dev/null); ");
        s.append("[ -n \"$_s\" ] && printf 'GPUCLK_SELINUX|%s\\n' \"$_s\"\n");
        s.append("exit 0\n");
        return s.toString();
    }

    private static String shellQuote(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static ReadResult readText(String path) {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new FileReader(path));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                String line = reader.readLine();
                if (line == null) break;
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
            return new ReadResult(sb.toString(), "");
        } catch (Throwable t) {
            String msg = t.getMessage();
            if (msg == null || msg.length() == 0) msg = t.getClass().getSimpleName();
            return new ReadResult("", msg);
        } finally {
            if (reader != null) try { reader.close(); } catch (Throwable ignored) {}
        }
    }

    private static String classify(Probe p) {
        if (!p.authorized) return GpuClockPolicy.REASON_UNAUTHORIZED;
        if (p.rootSelinux) return GpuClockPolicy.REASON_SELINUX;
        if (p.rootTimeout) return GpuClockPolicy.REASON_TIMEOUT;
        if (p.directDenied || p.rootDenied) return GpuClockPolicy.REASON_PERMISSION;
        if (p.directError || p.rootError) return GpuClockPolicy.REASON_UNKNOWN;
        if (p.directMissing) return GpuClockPolicy.REASON_NO_NODE;
        if (!p.rootAttempted) return GpuClockPolicy.REASON_PERMISSION;
        if (p.rootHadData) return GpuClockPolicy.REASON_EMPTY;
        return p.rootHadError ? GpuClockPolicy.REASON_UNKNOWN : GpuClockPolicy.REASON_NO_NODE;
    }

    private static void sleepQuietly(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class Probe {
        long mhz = -1L;
        String path = "";
        boolean fromRoot = false;
        boolean authorized = false;
        boolean directDenied = false;
        boolean directMissing = false;
        boolean directError = false;
        boolean rootAttempted = false;
        boolean rootDenied = false;
        boolean rootSelinux = false;
        boolean rootTimeout = false;
        boolean rootError = false;
        boolean rootHadData = false;
        boolean rootHadError = false;
    }

    private static final class ReadResult {
        final String text;
        final String error;

        ReadResult(String text, String error) {
            this.text = text == null ? "" : text;
            this.error = error == null ? "" : error;
        }
    }
}
