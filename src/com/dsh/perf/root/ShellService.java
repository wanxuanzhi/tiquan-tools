package com.dsh.perf.root;

import android.os.Binder;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.FileReader;
import java.nio.charset.StandardCharsets;

/** Shizuku UserService：以 ADB/shell（uid 2000）身份直接读取系统节点。 */
public class ShellService extends IShellService.Stub {
    private static final int TERMINAL_OUT_LIMIT = 80000;
    private final int expectedCallerUid;

    public ShellService() {
        expectedCallerUid = readExpectedCallerUid();
    }

    /** 从 Shizuku 启动的进程名（包名:shell<appUid>）推导唯一合法调用方 UID。 */
    private static int readExpectedCallerUid() {
        FileInputStream in = null;
        try {
            in = new FileInputStream("/proc/self/cmdline");
            byte[] b = new byte[512];
            int n = in.read(b);
            if (n <= 0) return -1;
            String s = new String(b, 0, n, StandardCharsets.UTF_8);
            int z = s.indexOf('\0');
            if (z >= 0) s = s.substring(0, z);
            int p = s.indexOf(":shell");
            if (p < 0) return -1;
            String tail = s.substring(p + 6);
            int end = 0;
            while (end < tail.length() && Character.isDigit(tail.charAt(end))) end++;
            if (end == 0) return -1;
            return Integer.parseInt(tail.substring(0, end));
        } catch (Throwable e) {
            return -1;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    @Override
    public void destroy() {
        System.exit(0);
    }

    @Override
    public String readCpuStat() {
        return callerAllowed() ? firstLine("/proc/stat") : "";
    }

    @Override
    public String readGpuBusy() {
        return callerAllowed() ? firstLine("/sys/class/kgsl/kgsl-3d0/gpubusy") : "";
    }

    @Override
    public String readGpuModel() {
        return callerAllowed() ? firstLine("/sys/class/kgsl/kgsl-3d0/gpu_model") : "";
    }

    @Override
    public String readThermal() {
        // 固定只读全部 thermal_zone* 的 type/temp；不接受路径或命令参数。
        return callerAllowed() ? ThermalReader.readDirect() : "";
    }

    @Override
    public String probeRoot() {
        if (!callerAllowed()) return "";
        // Shizuku UserService 以 shell(uid 2000) 身份运行；临时 Root 会话可能只放行 shell 的 su。
        // 固定脚本、不接受调用方参数，只用于区分“完全 Root / 临时 Root”，不做任何写入。
        String script = "echo PROBE_SU=$(id -u); "
                + "echo PROBE_KSU_MOD=$(grep -c '^kernelsu ' /proc/modules 2>/dev/null); "
                + "echo PROBE_KSU_DIR=$(test -d /data/adb/ksu && echo 1 || echo 0); "
                + "echo PROBE_MAGISK_DIR=$(test -d /data/adb/magisk && echo 1 || echo 0); "
                + "echo PROBE_AP_DIR=$(test -d /data/adb/ap && echo 1 || echo 0); "
                + "echo PROBE_KSU_LATE=${KSU_LATE_LOAD:-0}; "
                + "echo PROBE_SELINUX=$(getenforce 2>/dev/null); "
                + "echo PROBE_BOOT=$(cat /proc/sys/kernel/random/boot_id 2>/dev/null);";
        try {
            RootBridge.CmdResult r = RootBridge.runRootDirect(script, 8000);
            return r == null ? "" : r.out;
        } catch (Throwable e) {
            return "PROBE_ERROR=" + e.getClass().getSimpleName();
        }
    }

    private boolean callerAllowed() {
        return expectedCallerUid >= 0 && Binder.getCallingUid() == expectedCallerUid;
    }

    @Override
    public String runShellScript(String script, int timeoutMs) {
        if (!callerAllowed()) {
            return RootScriptFrame.encode(-1, false, "caller not allowed");
        }
        if (script == null || script.length() > 65536) {
            return RootScriptFrame.encode(-1, false, "invalid script");
        }
        try {
            int t = Math.max(1000, Math.min(timeoutMs, 60000));
            RootBridge.CmdResult r = RootBridge.runShellDirect(script, t);
            if (r == null) return RootScriptFrame.encode(-1, false, "no result");
            String out = r.out == null ? "" : r.out;
            if (out.length() > TERMINAL_OUT_LIMIT) {
                out = out.substring(0, TERMINAL_OUT_LIMIT) + "\n[输出超过 " + TERMINAL_OUT_LIMIT + " 字符，已截断]";
            }
            return RootScriptFrame.encode(r.code, r.timedOut, out);
        } catch (Throwable e) {
            return RootScriptFrame.encode(-1, false, "ShellService error: " + e.getClass().getSimpleName());
        }
    }

    @Override
    public String runRootScript(String script, int timeoutMs) {
        if (!callerAllowed()) {
            return RootScriptFrame.encode(-1, false, "caller not allowed");
        }
        if (script == null || script.length() > 65536) {
            return RootScriptFrame.encode(-1, false, "invalid script");
        }
        try {
            int t = Math.max(1000, Math.min(timeoutMs, 60000));
            RootBridge.CmdResult r = RootBridge.runRootDirect(script, t);
            if (r == null) return RootScriptFrame.encode(-1, false, "no result");
            return RootScriptFrame.encode(r.code, r.timedOut, r.out);
        } catch (Throwable e) {
            return RootScriptFrame.encode(-1, false,
                    "ShellService error: " + e.getClass().getSimpleName());
        }
    }

    private static String firstLine(String path) {
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(path));
            String line = r.readLine();
            return line == null ? "" : line.trim();
        } catch (Exception e) {
            return "";
        } finally {
            if (r != null) try { r.close(); } catch (Exception ignored) {}
        }
    }
}
