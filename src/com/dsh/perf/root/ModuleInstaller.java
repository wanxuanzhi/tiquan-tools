package com.dsh.perf.root;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 通过 KernelSU 的 ksud CLI 安装/卸载模块。走应用现有 Root 通道（直接 su / 自建守护 /
 * 已授权的 Shizuku shell su），不静默绕过系统授权。
 *
 * <p>ZAMR 等模块管理器把 ZIP 安装、备份、action 作为便捷组件；本类实现安装、卸载，
 * 以及只写/移除 disable 标记的启用/禁用（可撤销）。安装可采用带预期 SHA-256 的入口做强制哈希校验，
 * 安装前由调用方做 ModuleSafety 预检和用户确认，卸载前也要二次确认。
 * 卸载会删除模块目录，不能像 disable 那样撤销；不会自动重启设备。</p>
 */
final class ModuleInstaller {
    static final class Result {
        final boolean ok;
        final String message;
        final String output;
        /** disable/enable 时是否真的改变了 disable 标记；no-op 或失败为 false。 */
        final boolean changed;

        Result(boolean ok, String message, String output) {
            this(ok, message, output, false);
        }

        Result(boolean ok, String message, String output, boolean changed) {
            this.ok = ok;
            this.message = message == null ? "" : message;
            this.output = output == null ? "" : output;
            this.changed = changed;
        }
    }

    private ModuleInstaller() {}

    private static List<String> ksudCandidates(Context context) {
        List<String> candidates = new ArrayList<String>();
        if (context != null) {
            try {
                String managerKsud = GhostRoot.findManagerKsud(context);
                if (managerKsud != null && managerKsud.length() > 0) candidates.add(managerKsud);
            } catch (Throwable ignored) {}
            try {
                candidates.add(RootBootstrap.defaultKsudFile(context).getAbsolutePath());
            } catch (Throwable ignored) {}
        }
        candidates.add("/data/adb/ksud");
        candidates.add("/data/adb/ksu/bin/ksud");
        return candidates;
    }

    /** 同步安装模块 ZIP（阻塞，调用方必须在后台线程）。 */
    static Result install(Context context, File zip) {
        try {
            if (context == null) return new Result(false, "缺少 Context", "");
            if (zip == null || !zip.isFile()) return new Result(false, "找不到待安装的 ZIP", "");
            Context app = context.getApplicationContext();
            if (app != null) context = app;
            // 安装前读取一次只读清单，供成功后判断“本次新装”的模块 id。
            List<ModuleRollback.ModuleRef> beforeRefs = readModuleRefs();
            List<String> candidates = ksudCandidates(context);
            String script = buildInstallScript(zip, candidates);
            RootBridge.CmdResult r = RootBridge.runRootOnce(script, 60000);
            if (r == null) {
                return new Result(false, "没有可用的 Root 通道（直接 su / 自建守护 / Shizuku shell su 均不可用）", "");
            }
            String out = r.out == null ? "" : r.out;
            String tail = out.length() > 4000 ? out.substring(out.length() - 4000) : out;
            if (r.timedOut) {
                return new Result(false, "ksud 安装超时；可能在执行模块安装脚本。请稍后检查模块列表，不要重复盲目安装。", tail);
            }
            if (out.indexOf("MODULE_INSTALL_NO_KSUD") >= 0) {
                return new Result(false, "未找到可执行的 ksud（需要 KernelSU 管理器、自建守护或 /data/adb 下的 ksud）", tail);
            }
            int ksudExit = parseExitMarker(out);
            if (ksudExit < 0) {
                if (r.code == -1 && out.indexOf("没有可用的 su") >= 0) {
                    return new Result(false, "没有可用的 Root 通道（直接 su / 自建守护 / Shizuku shell su 均不可用）", tail);
                }
                return new Result(false, "未收到 ksud 退出码标记，无法确认安装结果（通道退出码 " + r.code
                        + "）；请先检查模块列表，不要立即重复安装。", tail);
            }
            if (ksudExit != 0 || r.code != 0) {
                String msg = "安装失败（ksud 退出码 " + ksudExit + "）";
                String detail = lastNonEmptyLine(out);
                if (detail.length() > 0) msg += "：" + detail;
                return new Result(false, msg, tail);
            }
            String message = "ksud 已执行安装并返回成功；是否真正出现在模块列表/重启后生效仍需核对，"
                    + "通常需要重启或按模块要求重启相关进程。";
            ModuleRollback.InstallOutcome outcome = null;
            try {
                outcome = ModuleRollback.afterSuccessfulInstall(context, beforeRefs,
                        readModuleRefs(), System.currentTimeMillis());
            } catch (Throwable ignored) {}
            if (outcome != null && outcome.ok) {
                message += "\n已记录最近安装的模块 id：" + outcome.record.id
                        + "（回滚需用户确认，不会自动执行）。";
            } else {
                message += "\n未建立回滚记录："
                        + (outcome == null ? "生成记录时发生异常" : outcome.message);
            }
            return new Result(true, message, stripExitMarker(tail));
        } catch (Throwable e) {
            return new Result(false, "安装异常：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()), "");
        }
    }

    /**
     * 强制哈希校验后的安装入口：expectedSha256 必须与 ZIP 实际 SHA-256 一致，且必须
     * confirmed=true（由 UI 二次确认后传入）。校验失败不会调用 ksud，也不会改任何文件。
     */
    static Result install(Context context, File zip, String expectedSha256, boolean confirmed) {
        if (context == null) return new Result(false, "缺少 Context", "");
        if (!confirmed) return new Result(false, "安装必须由用户确认后调用；未执行任何操作。", "");
        if (zip == null || !zip.isFile()) return new Result(false, "找不到待安装的 ZIP", "");
        String expected = expectedSha256 == null ? "" : expectedSha256.trim();
        if (!ModuleSafety.isSha256Hex(expected)) {
            return new Result(false, "预期 SHA-256 缺失或格式错误；强制哈希校验未通过，未执行安装。", "");
        }
        String actual;
        try {
            actual = ModuleSafety.sha256File(zip);
        } catch (Throwable e) {
            return new Result(false, "无法计算 ZIP 的 SHA-256；未执行安装。", "");
        }
        if (!expected.equalsIgnoreCase(actual)) {
            return new Result(false, "ZIP 的 SHA-256 与预期不一致（预期 " + expected + "，实际 "
                    + actual + "）；文件可能被替换或损坏，未执行安装。", "");
        }
        return install(context, zip);
    }

    /**
     * 通过写入/移除 /data/adb/modules/<id>/disable 标记来禁用/启用模块。
     * 只改这一个标记文件，不删除模块目录、不改 module.prop、不执行模块脚本；可再次切换撤销。
     * 调用方必须传入 confirmed=true，并自行记录审计日志。
     */
    static Result setDisabled(Context context, String id, boolean disabled, boolean confirmed) {
        if (context == null) return new Result(false, "缺少 Context", "");
        if (!confirmed) return new Result(false, "禁用/启用模块必须由用户确认后调用；未执行任何操作。", "");
        if (!isValidModuleId(id)) return new Result(false, "模块 id 非法", "");
        if (RootBridge.isProtectedModule(id)) {
            return new Result(false, "核心框架模块已保护，不能用本应用禁用/启用", "");
        }
        Context app = context.getApplicationContext();
        if (app != null) context = app;
        String script = buildSetDisabledScript(id, disabled);
        RootBridge.CmdResult r = RootBridge.runRootOnce(script, 20000);
        if (r == null) {
            return new Result(false, "没有可用的 Root 通道；未修改 disable 标记。", "");
        }
        String out = r.out == null ? "" : r.out;
        String tail = out.length() > 4000 ? out.substring(out.length() - 4000) : out;
        if (r.timedOut) {
            return new Result(false, "写入 disable 标记超时；请检查模块列表后再决定，不要重复操作。", tail);
        }
        if (out.indexOf("MODULE_DISABLE_NO_DIR") >= 0) {
            return new Result(false, "找不到 /data/adb/modules/" + id + "；未修改任何文件。", tail);
        }
        int state = parseDisableState(out);
        if (state < 0) {
            return new Result(false, "未收到 disable 标记回读结果（通道退出码 " + r.code
                    + "）；无法确认状态。", tail);
        }
        boolean changed = out.indexOf("MODULE_DISABLE_CHANGED=1") >= 0;
        if (disabled) {
            if (state != 1) {
                return new Result(false, "写入 disable 标记后回读仍为启用；未确认禁用成功。", tail);
            }
            return new Result(true,
                    "已写入 disable 标记并回读确认模块 " + id + " 处于禁用状态；只改标记文件，"
                            + "未删除模块数据，可再次切换撤销。重启后生效/是否完全生效需再核对。",
                    stripDisableMarkers(tail), changed);
        }
        if (state != 0) {
            return new Result(false, "移除 disable 标记后回读仍为禁用；未确认启用成功。", tail);
        }
        return new Result(true,
                "已移除 disable 标记并回读确认模块 " + id + " 处于启用状态；未修改其他文件。"
                        + "重启后生效/是否完全生效需再核对。",
                stripDisableMarkers(tail), changed);
    }

    static Result enable(Context context, String id, boolean confirmed) {
        return setDisabled(context, id, false, confirmed);
    }

    static String buildSetDisabledScript(String id, boolean disabled) {
        StringBuilder s = new StringBuilder();
        s.append("set -u\n");
        s.append("MOD=").append(shQuote("/data/adb/modules/" + id)).append("\n");
        s.append("if [ ! -d \"$MOD\" ]; then echo MODULE_DISABLE_NO_DIR; exit 2; fi\n");
        if (disabled) {
            s.append("if [ -e \"$MOD/disable\" ]; then echo MODULE_DISABLE_ALREADY=1; "
                    + "else : > \"$MOD/disable\"; echo MODULE_DISABLE_CHANGED=1; fi\n");
        } else {
            s.append("if [ -e \"$MOD/disable\" ]; then rm -f \"$MOD/disable\"; "
                    + "echo MODULE_DISABLE_CHANGED=1; else echo MODULE_DISABLE_ALREADY=0; fi\n");
        }
        s.append("if [ -e \"$MOD/disable\" ]; then echo MODULE_DISABLE_STATE=1; "
                + "else echo MODULE_DISABLE_STATE=0; fi\n");
        return s.toString();
    }

    static int parseDisableState(String out) {
        if (out == null) return -1;
        int at = out.lastIndexOf("MODULE_DISABLE_STATE=");
        if (at < 0) return -1;
        int nl = out.indexOf('\n', at);
        String line = nl < 0 ? out.substring(at) : out.substring(at, nl);
        try {
            return Integer.parseInt(line.substring("MODULE_DISABLE_STATE=".length()).trim());
        } catch (Throwable e) {
            return -1;
        }
    }

    static String stripDisableMarkers(String out) {
        if (out == null) return "";
        StringBuilder sb = new StringBuilder();
        String[] lines = out.replace("\r", "").split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].startsWith("MODULE_DISABLE_STATE=")
                    || lines[i].startsWith("MODULE_DISABLE_CHANGED=")
                    || lines[i].startsWith("MODULE_DISABLE_ALREADY=")) continue;
            if (lines[i].equals(RootBridge.EXEC_START_MARKER)) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(lines[i]);
        }
        return sb.toString().trim();
    }

    /** 通过 ksud 卸载模块（会删除模块目录，通常重启后完全生效；不可撤销）。 */
    static Result uninstall(Context context, String id) {
        try {
            if (context == null) return new Result(false, "缺少 Context", "");
            if (!isValidModuleId(id)) return new Result(false, "模块 id 非法", "");
            if (RootBridge.isProtectedModule(id)) {
                return new Result(false, "核心框架模块已保护，不能用本应用卸载", "");
            }
            Context app = context.getApplicationContext();
            if (app != null) context = app;
            String script = buildUninstallScript(id, ksudCandidates(context));
            RootBridge.CmdResult r = RootBridge.runRootOnce(script, 30000);
            if (r == null) {
                return new Result(false, "没有可用的 Root 通道（直接 su / 自建守护 / Shizuku shell su 均不可用）", "");
            }
            String out = r.out == null ? "" : r.out;
            String tail = out.length() > 4000 ? out.substring(out.length() - 4000) : out;
            if (r.timedOut) {
                return new Result(false, "ksud 卸载超时；请检查模块列表，不要重复卸载。", tail);
            }
            if (out.indexOf("MODULE_UNINSTALL_NO_KSUD") >= 0) {
                return new Result(false, "未找到可执行的 ksud；本应用不会绕过 ksud 直接删除模块目录", tail);
            }
            int exit = parseUninstallExitMarker(out);
            if (exit < 0) {
                return new Result(false, "未收到 ksud 退出码标记，无法确认卸载结果（通道退出码 " + r.code
                        + "）；请先检查模块列表。", tail);
            }
            if (exit != 0 || r.code != 0) {
                String detail = lastNonEmptyLine(out);
                return new Result(false, "卸载失败（ksud 退出码 " + exit + "）"
                        + (detail.length() > 0 ? "：" + detail : ""), tail);
            }
            try {
                ModuleRollback.clearIfMatches(context, id);
            } catch (Throwable ignored) {}
            return new Result(true, "ksud 已执行卸载并返回成功。模块目录/挂载点是否立即全部清理、"
                    + "是否需要重启才完全生效，需要再核对模块列表。", stripUninstallMarkers(tail));
        } catch (Throwable e) {
            return new Result(false, "卸载异常：" + (e.getMessage() == null
                    ? e.getClass().getSimpleName() : e.getMessage()), "");
        }
    }

    static boolean isValidModuleId(String id) {
        return id != null && id.length() <= 64 && id.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
                && !id.contains("..");
    }

    static String buildUninstallScript(String id, List<String> candidates) {
        StringBuilder s = new StringBuilder();
        s.append("set -u\n");
        s.append("KSUD=''\n");
        if (candidates != null) {
            for (int i = 0; i < candidates.size() && i < 12; i++) {
                String p = candidates.get(i);
                if (p == null || p.length() == 0) continue;
                s.append("if [ -z \"$KSUD\" ] && [ -x ").append(shQuote(p)).append(" ]; then KSUD=")
                        .append(shQuote(p)).append("; fi\n");
            }
        }
        s.append("if [ -z \"$KSUD\" ]; then echo MODULE_UNINSTALL_NO_KSUD; exit 127; fi\n");
        s.append("echo \"MODULE_UNINSTALL_KSUD=$KSUD\"\n");
        s.append("\"$KSUD\" module uninstall ").append(shQuote(id)).append("\n");
        s.append("MODULE_UNINSTALL_RC=$?\n");
        s.append("echo \"MODULE_UNINSTALL_RC=$MODULE_UNINSTALL_RC\"\n");
        s.append("exit $MODULE_UNINSTALL_RC\n");
        return s.toString();
    }

    static String buildInstallScript(File zip, List<String> candidates) {
        StringBuilder s = new StringBuilder();
        s.append("set -u\n");
        s.append("KSUD=''\n");
        if (candidates != null) {
            for (int i = 0; i < candidates.size() && i < 12; i++) {
                String p = candidates.get(i);
                if (p == null || p.length() == 0) continue;
                s.append("if [ -z \"$KSUD\" ] && [ -x ").append(shQuote(p)).append(" ]; then KSUD=")
                        .append(shQuote(p)).append("; fi\n");
            }
        }
        s.append("if [ -z \"$KSUD\" ]; then echo MODULE_INSTALL_NO_KSUD; exit 127; fi\n");
        s.append("echo \"MODULE_INSTALL_KSUD=$KSUD\"\n");
        s.append("\"$KSUD\" module install ").append(shQuote(zip.getAbsolutePath())).append("\n");
        s.append("MODULE_INSTALL_EXIT=$?\n");
        s.append("echo \"MODULE_INSTALL_RC=$MODULE_INSTALL_EXIT\"\n");
        s.append("exit $MODULE_INSTALL_EXIT\n");
        return s.toString();
    }

    /**
     * 固定只读命令读取已安装模块清单（id/version/enabled），带首尾标记以便区分“空列表”
     * 与“Root 通道失败”。只读，不执行模块脚本，不修改任何文件。
     */
    private static List<ModuleRollback.ModuleRef> readModuleRefs() {
        try {
            String script = "echo MODULE_ROLLBACK_LIST_BEGIN\n"
                    + "for d in /data/adb/modules/*; do "
                    + "[ -d \"$d\" ] || continue; "
                    + "id=${d##*/}; "
                    + "case \"$id\" in .|..) continue;; esac; "
                    + "p=\"$d/module.prop\"; "
                    + "ver=\"\"; [ -f \"$p\" ] && ver=$(sed -n 's/^version=//p' \"$p\" | head -n 1); "
                    + "if [ -f \"$d/disable\" ]; then en=0; else en=1; fi; "
                    + "printf '%s\\t%s\\t%s\\n' \"$id\" \"$en\" \"$ver\"; "
                    + "done\n"
                    + "echo MODULE_ROLLBACK_LIST_END\n";
            RootBridge.CmdResult r = RootBridge.runRoot(script, 20000);
            if (r == null || r.timedOut || r.code != 0) return null;
            String out = r.out == null ? "" : r.out;
            String beginMarker = "MODULE_ROLLBACK_LIST_BEGIN";
            String endMarker = "MODULE_ROLLBACK_LIST_END";
            int begin = out.indexOf(beginMarker);
            int end = out.indexOf(endMarker);
            if (begin < 0 || end < 0 || end < begin) return null;
            String body = out.substring(begin + beginMarker.length(), end);
            List<ModuleRollback.ModuleRef> list = new ArrayList<ModuleRollback.ModuleRef>();
            String[] lines = body.replace("\r", "").split("\n");
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i];
                if (line.trim().length() == 0) continue;
                String[] p = line.split("\t", -1);
                if (p.length < 3) continue;
                String id = p[0].trim();
                if (!ModuleRollback.isValidId(id)) continue;
                String version = p[2].trim();
                list.add(new ModuleRollback.ModuleRef(id, version, "1".equals(p[1].trim())));
            }
            return list;
        } catch (Throwable e) {
            return null;
        }
    }

    private static String shQuote(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "'\\''") + "'";
    }

    static int parseExitMarker(String out) {
        if (out == null) return -1;
        int at = out.lastIndexOf("MODULE_INSTALL_RC=");
        if (at < 0) return -1;
        int nl = out.indexOf('\n', at);
        String line = nl < 0 ? out.substring(at) : out.substring(at, nl);
        try {
            return Integer.parseInt(line.substring("MODULE_INSTALL_RC=".length()).trim());
        } catch (Throwable e) {
            return -1;
        }
    }

    static String stripExitMarker(String out) {
        if (out == null) return "";
        StringBuilder sb = new StringBuilder();
        String[] lines = out.replace("\r", "").split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].startsWith("MODULE_INSTALL_RC=")) continue;
            if (lines[i].equals(RootBridge.EXEC_START_MARKER)) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(lines[i]);
        }
        return sb.toString().trim();
    }

    static int parseUninstallExitMarker(String out) {
        if (out == null) return -1;
        int at = out.lastIndexOf("MODULE_UNINSTALL_RC=");
        if (at < 0) return -1;
        int nl = out.indexOf('\n', at);
        String line = nl < 0 ? out.substring(at) : out.substring(at, nl);
        try {
            return Integer.parseInt(line.substring("MODULE_UNINSTALL_RC=".length()).trim());
        } catch (Throwable e) {
            return -1;
        }
    }

    static String stripUninstallMarkers(String out) {
        if (out == null) return "";
        StringBuilder sb = new StringBuilder();
        String[] lines = out.replace("\r", "").split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].startsWith("MODULE_UNINSTALL_RC=")) continue;
            if (lines[i].startsWith("MODULE_UNINSTALL_KSUD=")) continue;
            if (lines[i].equals(RootBridge.EXEC_START_MARKER)) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(lines[i]);
        }
        return sb.toString().trim();
    }

    private static String lastNonEmptyLine(String s) {
        if (s == null) return "";
        String[] lines = s.replace("\r", "").split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].trim();
            if (line.length() > 0 && !line.startsWith("MODULE_INSTALL_KSUD=")
                    && !line.startsWith("MODULE_INSTALL_RC=")
                    && !line.startsWith("MODULE_UNINSTALL_KSUD=")
                    && !line.startsWith("MODULE_UNINSTALL_RC=")
                    && !line.equals(RootBridge.EXEC_START_MARKER)) return line;
        }
        return "";
    }
}
