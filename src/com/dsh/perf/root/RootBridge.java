package com.dsh.perf.root;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 仅在用户逐设备授权后调用：通过 su 检查 Root、读取模块与相关进程。 */
final class RootBridge {
    private static volatile android.content.Context appContext;

    /** 保存 application context，供自家 root daemon 回退通道使用（不持有 Activity）。 */
    static void init(android.content.Context c) {
        if (c == null) return;
        try {
            appContext = c.getApplicationContext();
        } catch (Throwable ignored) {}
    }
    private static final int MAX_OUTPUT = 512 * 1024;

    private static boolean officialBuild() {
        android.content.Context c = appContext;
        return c == null || AppIntegrity.isOfficial(c);
    }
    /** 已确认存在临时 Root 通道（Shizuku shell su 或自建守护）时，优先走临时通道，避免卡在直接 su 授权。 */
    private static volatile boolean tempRootPreferred = false;
    /**
     * ChannelSupervisor 选出的显式通道偏好。它与 tempRootPreferred 是两套入口：
     * 显式偏好优先于 tempRootPreferred；调用 setTempRootPreferred(true) 会清掉显式
     * 偏好，保证旧调用方语义不变。null 表示沿用旧逻辑。
     */
    private static volatile ChannelSupervisor.Channel preferredRootChannel;

    static void setTempRootPreferred(boolean preferred) {
        tempRootPreferred = preferred;
        if (preferred) preferredRootChannel = null;
    }

    /**
     * 显式偏好的 Root 通道（仅 ROOTD / SHIZUKU_SU / DIRECT_SU；传入 null、NONE 或
     * SHIZUKU_SHELL 会清除偏好）。runRoot 会先用它，未启动成功才回退旧顺序；
     * runRootOnce 只在这个通道上执行一次，不会跨通道重放。
     */
    static void setPreferredRootChannel(ChannelSupervisor.Channel channel) {
        if (channel == null || channel == ChannelSupervisor.Channel.NONE
                || !channel.isRootCapable()) {
            preferredRootChannel = null;
            return;
        }
        preferredRootChannel = channel;
    }

    static ChannelSupervisor.Channel preferredRootChannel() {
        return preferredRootChannel;
    }

    static void clearPreferredRootChannel() {
        preferredRootChannel = null;
    }

    /** 只走自建 rootd；未配置/未连接时返回 null（不消耗/重放命令）。 */
    private static CmdResult runRootdChannel(String script, int timeoutMs) {
        android.content.Context c = appContext;
        if (c == null) return null;
        RootDaemonClient client = null;
        try {
            if (!RootBootstrap.configFile(c).isFile()) return null;
            client = RootDaemonClient.open(c);
            if (client == null || !client.isAlive()) return null;
            RootDaemonClient.Result dr = client.exec(script, timeoutMs);
            return new CmdResult(dr.code, dr.combined(), dr.timedOut);
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (client != null) try { client.close(); } catch (Throwable ignored) {}
        }
    }

    private static CmdResult runTempRootChannel(String script, int timeoutMs) {
        CmdResult viaDaemon = runRootdChannel(script, timeoutMs);
        if (viaDaemon != null) return viaDaemon;
        return ShizukuBridge.runRootScriptResult(script, timeoutMs);
    }

    /**
     * 只执行指定的单条 Root 通道，不做任何回退。SHIZUKU_SHELL 走的是 uid 2000 降级
     * shell，不是 Root。调用者（如 ChannelSupervisor）负责先探测可用性；非幂等命令
     * 必须用 runRootOnce，且不要在通道之间自动重放。
     */
    static CmdResult runOnChannel(ChannelSupervisor.Channel channel, String script,
                                  int timeoutMs) {
        if (!officialBuild()) return new CmdResult(-1, "非官方签名，已禁用 Root 通道", false);
        if (channel == null || channel == ChannelSupervisor.Channel.NONE) {
            return new CmdResult(-1, "未指定通道", false);
        }
        switch (channel) {
            case ROOTD:
                CmdResult daemon = runRootdChannel(script, timeoutMs);
                return daemon != null ? daemon
                        : new CmdResult(-1, "rootd 未配置或未连接", false);
            case SHIZUKU_SU:
                CmdResult shizuku = ShizukuBridge.runRootScriptResult(script, timeoutMs);
                return shizuku != null ? shizuku
                        : new CmdResult(-1, "Shizuku shell su 不可用", false);
            case DIRECT_SU:
                return runRootDirect(script, timeoutMs);
            case SHIZUKU_SHELL:
                return ShizukuBridge.runShellScriptResult(script, timeoutMs);
            default:
                return new CmdResult(-1, "未知通道", false);
        }
    }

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
    static final String EXEC_START_MARKER = "__DSH_ROOT_EXEC_STARTED__";

    private RootBridge() {}

    static boolean isProtectedModule(String id) {
        for (String p : PROTECTED) if (p.equals(id)) return true;
        return false;
    }

    private static CmdResult exec(String[] cmd, int timeoutMs) {
        Process p = null;
        InputStream is = null;
        final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        Thread reader = null;
        boolean timedOut = false;
        try {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectInput(new File("/dev/null")).start();
            is = p.getInputStream();
            final InputStream fis = is;
            reader = new Thread(new Runnable() {
                public void run() {
                    try {
                        byte[] b = new byte[4096];
                        int n;
                        while ((n = fis.read(b)) > 0) {
                            synchronized (buf) {
                                if (buf.size() < MAX_OUTPUT) {
                                    buf.write(b, 0, Math.min(n, MAX_OUTPUT - buf.size()));
                                }
                            }
                        }
                    } catch (Exception ignored) {}
                }
            });
            reader.setDaemon(true);
            reader.start();
            long end = System.currentTimeMillis() + Math.max(1000, timeoutMs);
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
                    try { Thread.sleep(40); } catch (InterruptedException ie) {
                        timedOut = true;
                        try { p.destroy(); } catch (Exception ignored) {}
                        break;
                    }
                }
            }
            try { reader.join(800); } catch (InterruptedException ignored) {}
            int code = -1;
            try { code = p.exitValue(); } catch (Exception ignored) {}
            String out;
            synchronized (buf) {
                out = new String(buf.toByteArray(), StandardCharsets.UTF_8).trim();
            }
            return new CmdResult(code, out, timedOut);
        } catch (Exception e) {
            return new CmdResult(-1, "启动失败: " + e.getMessage(), timedOut);
        } finally {
            if (is != null) try { is.close(); } catch (Exception ignored) {}
            if (p != null) try { p.destroy(); } catch (Exception ignored) {}
            if (reader != null) try { reader.join(200); } catch (Exception ignored) {}
        }
    }

    /**
     * 仅通过 app 直接启动 su 执行（不再经 Shizuku）；用于判断“完全 Root”，也供 Shizuku UserService 内部调用，避免递归。
     */
    /** 以当前进程身份运行 /system/bin/sh -c（不经过 su）；供 Shizuku shell 终端和 ShellService 使用。 */
    static CmdResult runShellDirect(String script, int timeoutMs) {
        if (!officialBuild()) return new CmdResult(-1, "非官方签名，已禁用 shell 通道", false);
        if (script == null) script = "";
        return exec(new String[]{"/system/bin/sh", "-c", script}, Math.max(1000, timeoutMs));
    }

    static CmdResult runRootDirect(String script, int timeoutMs) {
        if (!officialBuild()) return new CmdResult(-1, "非官方签名，已禁用 Root 通道", false);
        String[] su = {"su", "/system/bin/su", "/system/xbin/su", "/sbin/su"};
        CmdResult last = new CmdResult(-1, "没有可用的 su", false);
        if (script == null) script = "";
        for (int i = 0; i < su.length; i++) {
            if (i > 0 && !new File(su[i]).exists()) continue;
            CmdResult r = exec(new String[]{su[i], "-c", script}, timeoutMs);
            last = r;
            if (r.timedOut || r.code != -1) return r;
        }
        return last;
    }

    /**
     * 常规 Root 执行通道：先试 app 自己的 su；不行再走已授权的 Shizuku UserService 的 shell su。
     * 后者用于 KernelSU late-load 等“临时 Root（仅 shell 可用）”场景。
     */
    static CmdResult runRoot(String script, int timeoutMs) {
        if (!officialBuild()) return new CmdResult(-1, "非官方签名，已禁用 Root 通道", false);
        ChannelSupervisor.Channel preferred = preferredRootChannel;
        if (preferred != null) {
            CmdResult pref = runOnChannel(preferred, script, timeoutMs);
            // 纯幂等入口：首选通道确实执行了命令（成功/非零/超时）就返回真实结果；
            // 只有通道根本没启动成功时才允许回退旧顺序。
            if (pref != null && (pref.ok() || pref.timedOut || pref.code != -1)) return pref;
        }
        if (tempRootPreferred) {
            CmdResult temp = runTempRootChannel(script, timeoutMs);
            if (temp != null) return temp;
        }
        CmdResult direct = runRootDirect(script, timeoutMs);
        if (direct != null && (direct.ok() || direct.timedOut)) return direct;
        // 自家自组织 Root 守护（当前开机），适用于 app 无 manager/su 的临时 Root 场景。
        android.content.Context c = appContext;
        if (c != null) {
            RootDaemonClient client = null;
            try {
                if (RootBootstrap.configFile(c).isFile()) {
                    client = RootDaemonClient.open(c);
                    if (client != null && client.isAlive()) {
                        RootDaemonClient.Result dr = client.exec(script, timeoutMs);
                        return new CmdResult(dr.code, dr.combined(), dr.timedOut);
                    }
                }
            } catch (Throwable ignored) {
                // 守护未启动/未配置时继续回退 Shizuku
            } finally {
                if (client != null) try { client.close(); } catch (Throwable ignored) {}
            }
        }
        CmdResult viaShizuku = ShizukuBridge.runRootScriptResult(script, timeoutMs);
        if (viaShizuku != null) return viaShizuku;
        return direct;
    }

    /** 终端 Root 模式：优先走已授权的 Shizuku shell su（临时 Root 稳定路径），再回退常规通道。 */
    static CmdResult runRootTerminal(String script, int timeoutMs) {
        return runRoot(script, timeoutMs);
    }

    /**
     * 不跨通道重放的执行入口：任一句柄一旦实际执行了命令（包括非零退出/超时），立即返回
     * 真实结果；只在通道没有启动 su/守护/Shizuku 时尝试下一条。用于安装模块等非幂等操作。
     */
    static CmdResult runRootOnce(String script, int timeoutMs) {
        if (!officialBuild()) return new CmdResult(-1, "非官方签名，已禁用 Root 通道", false);
        // 在脚本最前面打印执行标记：su 被 Root 管理器拒绝/未授权时不会出现它，
        // 才能安全地回退到自建守护/Shizuku；出现过则脚本已经进入执行阶段，绝不重放。
        String wrapped = "echo " + EXEC_START_MARKER + "\n" + (script == null ? "" : script);
        ChannelSupervisor.Channel preferred = preferredRootChannel;
        if (preferred != null) {
            CmdResult pref = runOnChannel(preferred, wrapped, timeoutMs);
            if (pref == null) {
                return new CmdResult(-1, "首选 Root 通道不可用，未执行也未重放", false);
            }
            // 显式偏好的入口绝不跨通道重放；即使结果没有执行标记，也只报告这一次结果。
            return pref;
        }
        if (tempRootPreferred) {
            CmdResult temp = runTempRootChannel(wrapped, timeoutMs);
            if (temp != null) return temp; // 通道已尝试过：不重放非幂等脚本
        }
        CmdResult direct = runRootDirect(wrapped, timeoutMs);
        if (direct != null && (direct.timedOut || direct.out.indexOf(EXEC_START_MARKER) >= 0)) return direct;
        if (!tempRootPreferred) {
            android.content.Context c = appContext;
            if (c != null) {
                RootDaemonClient client = null;
                try {
                    if (RootBootstrap.configFile(c).isFile()) {
                        client = RootDaemonClient.open(c);
                        if (client != null && client.isAlive()) {
                            RootDaemonClient.Result dr = client.exec(wrapped, timeoutMs);
                            CmdResult viaDaemon = new CmdResult(dr.code, dr.combined(), dr.timedOut);
                            if (viaDaemon.timedOut || viaDaemon.out.indexOf(EXEC_START_MARKER) >= 0) return viaDaemon;
                        }
                    }
                } catch (Throwable ignored) {
                    // 守护未就绪或未实际执行脚本时继续尝试 Shizuku。
                } finally {
                    if (client != null) try { client.close(); } catch (Throwable ignored) {}
                }
            }
            CmdResult viaShizuku = ShizukuBridge.runRootScriptResult(wrapped, timeoutMs);
            if (viaShizuku != null) return viaShizuku;
        }
        return direct != null ? direct : new CmdResult(-1, "没有可用的 Root 通道", false);
    }

    /** 只反映本应用直接获得 su 的“完全 Root”；临时 Root 用 Shizuku shell su 另行识别。 */
    static boolean isRootAvailable() {
        CmdResult r = runRootDirect("id", 20000);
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
            if (id.length() == 0 || id.equals(".") || id.equals("..")) continue;
            String version = p[3].replace("\r", "").trim();
            String name = p[2].replace("\r", "").trim();
            list.add(new ModuleInfo(id, name, version, "1".equals(p[1].trim())));
        }
        return list;
    }

    /** 只允许删/建 disable 文件来标记启停；真正生效通常需要重启。 */
    static boolean setModuleEnabled(String id, boolean enable) {
        if (id == null || id.length() > 64) return false;
        if (!id.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")) return false;
        if (id.contains("..")) return false;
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
