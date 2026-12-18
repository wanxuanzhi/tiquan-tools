package com.dsh.perf.root;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 仅在用户逐设备授权后调用：通过 su 检查 Root、读取模块与相关进程。 */
final class RootBridge {
    static final class CmdResult {
        final int code;
        final String out;
        final boolean timedOut;

        CmdResult(int code, String out, boolean timedOut) {
            this.code = code;
            this.out = out == null ? "" : out;
            this.timedOut = timedOut;
        }

        boolean ok() {
            return !timedOut && code == 0;
        }
    }

    static final class ModuleInfo {
        final String id, name, version;
        final boolean enabled;

        ModuleInfo(String id, String name, String version, boolean enabled) {
            this.id = id;
            this.name = name;
            this.version = version;
            this.enabled = enabled;
        }
    }

    private static final String[] PROTECTED = {"zygisksu", "zygisk_vector"};

    private RootBridge() {}

    static boolean isProtectedModule(String id) {
        for (String p : PROTECTED) if (p.equals(id)) return true;
        return false;
    }

    private static CmdResult exec(String[] cmd, int timeoutMs) {
        Process p;
        try {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        } catch (Exception e) {
            return new CmdResult(-1, "启动失败: " + e.getMessage(), false);
        }
        final InputStream is = p.getInputStream();
        final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        Thread reader = new Thread(new Runnable() {
            public void run() {
                try {
                    byte[] b = new byte[4096];
                    int n;
                    while ((n = is.read(b)) > 0) buf.write(b, 0, n);
                } catch (Exception ignored) {}
            }
        });
        reader.setDaemon(true);
        reader.start();
        long end = System.currentTimeMillis() + timeoutMs;
        boolean timedOut = false;
        while (true) {
            try {
                p.exitValue();
                break;
            } catch (IllegalThreadStateException e) {
                if (System.currentTimeMillis() >= end) {
                    timedOut = true;
                    try { p.destroy(); } catch (Exception ignored) {}
                    break;
                }
                try { Thread.sleep(30); } catch (InterruptedException ignored) {}
            }
        }
        try { reader.join(600); } catch (InterruptedException ignored) {}
        int code = -1;
        try { code = p.exitValue(); } catch (Exception ignored) {}
        String out = new String(buf.toByteArray(), StandardCharsets.UTF_8).trim();
        return new CmdResult(code, out, timedOut);
    }

    static CmdResult runRoot(String script, int timeoutMs) {
        String[] su = {"su", "/system/bin/su", "/system/xbin/su", "/sbin/su"};
        CmdResult last = new CmdResult(-1, "没有可用的 su", false);
        for (int i = 0; i < su.length; i++) {
            if (i > 0 && !new File(su[i]).exists()) continue;
            CmdResult r = exec(new String[]{su[i], "-c", script}, timeoutMs);
            last = r;
            if (r.timedOut || r.code == 0) return r;
            if (r.out.contains("Permission denied") || r.out.contains("not allowed")) return r;
            if (!r.out.contains("not found") && !r.out.contains("No such file") && r.code != -1) return r;
        }
        return last;
    }

    static boolean isRootAvailable() {
        CmdResult r = runRoot("id", 20000);
        return r.ok() && r.out.contains("uid=0");
    }

    static String rootManager() {
        String script = "if [ -d /data/adb/ksu ]; then echo KernelSU; "
                + "elif [ -d /data/adb/magisk ]; then echo Magisk; "
                + "elif [ -d /data/adb/ap ]; then echo APatch; "
                + "else echo 未知; fi";
        CmdResult r = runRoot(script, 12000);
        return r.ok() ? r.out.replace("\n", " ") : "";
    }

    static List<ModuleInfo> listModules() {
        List<ModuleInfo> list = new ArrayList<ModuleInfo>();
        String script = "for d in /data/adb/modules/*; do "
                + "[ -d \"$d\" ] || continue; "
                + "id=${d##*/}; "
                + "p=\"$d/module.prop\"; "
                + "name=\"\"; [ -f \"$p\" ] && name=$(sed -n 's/^name=//p' \"$p\" | head -n 1); "
                + "ver=\"\"; [ -f \"$p\" ] && ver=$(sed -n 's/^version=//p' \"$p\" | head -n 1); "
                + "[ -n \"$name\" ] || name=\"$id\"; "
                + "if [ -f \"$d/disable\" ]; then en=0; else en=1; fi; "
                + "printf '%s\\t%s\\t%s\\t%s\\n' \"$id\" \"$en\" \"$name\" \"$ver\"; "
                + "done";
        CmdResult r = runRoot(script, 20000);
        if (!r.ok()) return list;
        String[] lines = r.out.split("\n");
        for (String line : lines) {
            if (line.trim().length() == 0) continue;
            String[] p = line.split("\t", -1);
            if (p.length < 4) continue;
            String id = p[0].trim();
            if (id.length() == 0) continue;
            list.add(new ModuleInfo(id, p[2].trim(), p[3].trim(), "1".equals(p[1].trim())));
        }
        return list;
    }

    /** 只允许删/建 disable 文件来标记启停；真正生效通常需要重启。 */
    static boolean setModuleEnabled(String id, boolean enable) {
        if (id == null || !id.matches("[A-Za-z0-9._-]+")) return false;
        if (isProtectedModule(id)) return false;
        String path = "/data/adb/modules/" + id + "/disable";
        String script = enable ? "rm -f '" + path + "'" : "touch '" + path + "'";
        return runRoot(script, 12000).ok();
    }

    static List<String> listProcesses() {
        List<String> list = new ArrayList<String>();
        String script = "ps -A -o PID,ARGS 2>/dev/null | "
                + "grep -Ei 'perfweb/|charge_boost\\.sh|nav_guard\\.sh|ksud|magiskd|shizuku|lspd|zygiskd' "
                + "| grep -v grep | head -n 40";
        CmdResult r = runRoot(script, 12000);
        if (!r.ok()) return list;
        for (String line : r.out.split("\n")) {
            if (line.trim().length() > 0) list.add(line.trim());
        }
        return list;
    }
}
