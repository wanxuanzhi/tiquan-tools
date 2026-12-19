package com.dsh.perf.root;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;

/**
 * 状态通知用的只读快照：Root 通道、引擎、SELinux、内存。
 * 探测可能触发系统/管理器授权提示；调用方必须在后台线程，并由用户明确开启通知。
 */
final class RootStatusCenter {
    static final class Snapshot {
        final String rootText;
        final String engineText;
        final String selinuxText;
        final String memoryText;
        final String rootShort;
        final long time;

        Snapshot(String rootText, String engineText, String selinuxText,
                 String memoryText, String rootShort, long time) {
            this.rootText = rootText == null ? "" : rootText;
            this.engineText = engineText == null ? "" : engineText;
            this.selinuxText = selinuxText == null ? "" : selinuxText;
            this.memoryText = memoryText == null ? "" : memoryText;
            this.rootShort = rootShort == null ? "" : rootShort;
            this.time = time;
        }
    }

    private RootStatusCenter() {}

    static Snapshot collect(Context context) {
        Context c = context == null ? null
                : (context.getApplicationContext() == null ? context : context.getApplicationContext());
        if (c == null) return new Snapshot("未知", "未知", "未知", "未知", "未知", System.currentTimeMillis());
        try {
            RootBridge.init(c);
            ShizukuBridge.init(c);
        } catch (Throwable ignored) {}

        boolean shizukuSu = false;
        boolean daemonRoot = false;
        boolean directRoot = false;
        boolean shizukuReady = false;
        try {
            shizukuReady = ShizukuBridge.isInstalled(c) && ShizukuBridge.binderAlive()
                    && ShizukuBridge.hasPermission();
        } catch (Throwable ignored) {}
        if (shizukuReady) {
            try {
                String raw = ShizukuBridge.probeRoot(c, 6000);
                shizukuSu = raw != null && raw.contains("PROBE_SU=0");
            } catch (Throwable ignored) {}
        }
        if (!shizukuSu) {
            RootDaemonClient client = null;
            try {
                if (RootBootstrap.configFile(c).isFile()) {
                    client = RootDaemonClient.open(c);
                    if (client != null && client.isAlive()) {
                        RootDaemonClient.Result r = client.exec("id", 5000);
                        daemonRoot = r != null && r.ok() && r.combined().contains("uid=0");
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (client != null) try { client.close(); } catch (Throwable ignored) {}
            }
        }
        if (!shizukuSu && !daemonRoot) {
            try {
                RootBridge.CmdResult r = RootBridge.runRootDirect("id", 6000);
                directRoot = r != null && r.ok() && r.out != null && r.out.contains("uid=0");
            } catch (Throwable ignored) {}
        }

        String profile = "";
        try { profile = GhostRoot.currentProfileRelease(c); } catch (Throwable ignored) {}
        boolean temporary = shizukuSu || daemonRoot;
        String rootText;
        String rootShort;
        if (temporary) {
            rootText = "临时 Root（当前开机）";
            rootShort = "临时 Root";
        } else if (directRoot) {
            rootText = "Root 可用（su）";
            rootShort = "Root";
        } else {
            rootText = "未检测到 Root";
            rootShort = "无 Root";
        }

        String engineText;
        if (temporary) {
            engineText = profile.length() > 0
                    ? "GhostLock / KernelSU（profile 已精确匹配）"
                    : (shizukuSu ? "Shizuku shell su / 自建守护" : "应用自建 Root 守护");
        } else if (directRoot) {
            engineText = "外部 su（完整 Root）";
        } else if (shizukuReady) {
            engineText = "Shizuku / ADB（无内核 Root）";
        } else if (profile.length() > 0) {
            engineText = "GhostLock profile 匹配，但未注入";
        } else {
            engineText = "未注入";
        }

        String selinux = selinuxText(temporary || directRoot);
        String memory = memoryText();
        return new Snapshot(rootText, engineText, selinux, memory, rootShort,
                System.currentTimeMillis());
    }

    private static String selinuxText(boolean rootAvailable) {
        String v = readSmall("/sys/fs/selinux/enforce", "UTF-8").trim();
        if ("1".equals(v)) return "强制 (Enforcing)";
        if ("0".equals(v)) return "宽容 (Permissive)";
        if (rootAvailable) {
            try {
                RootBridge.CmdResult r = RootBridge.runRoot("getenforce", 5000);
                if (r != null && r.ok() && r.out != null) {
                    String out = r.out.toUpperCase(java.util.Locale.ROOT);
                    if (out.contains("ENFORCING")) return "强制 (Enforcing)";
                    if (out.contains("PERMISSIVE")) return "宽容 (Permissive)";
                    if (out.contains("DISABLED")) return "已禁用";
                }
            } catch (Throwable ignored) {}
        }
        return "未知";
    }

    static String memoryText() {
        try {
            String s = readSmall("/proc/meminfo", "UTF-8");
            long total = -1L;
            long avail = -1L;
            String[] lines = s.split("\n");
            for (String line : lines) {
                String[] p = line.trim().split("\\s+");
                if (p.length < 2) continue;
                if ("MemTotal:".equals(p[0])) total = parseKb(p[1]);
                else if ("MemAvailable:".equals(p[0])) avail = parseKb(p[1]);
            }
            if (total <= 0L) return "未知";
            if (avail < 0L) avail = 0L;
            if (avail > total) avail = total;
            double g = 1024.0 * 1024.0;
            return String.format(java.util.Locale.US, "%.1f / %.1f GB",
                    (total - avail) / g, total / g);
        } catch (Throwable e) {
            return "未知";
        }
    }

    private static long parseKb(String s) {
        try { return Long.parseLong(s); } catch (Throwable e) { return -1L; }
    }

    private static String readSmall(String path, String charset) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[512];
            int n;
            while ((n = in.read(b)) > 0 && out.size() < 8192) out.write(b, 0, n);
            return new String(out.toByteArray(), charset);
        } catch (Throwable e) {
            return "";
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }
}
