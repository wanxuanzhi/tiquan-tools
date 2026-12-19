package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 最近一次成功安装模块的回滚记录与“回滚最近安装”入口。
 *
 * <p>只在本机私有 SharedPreferences 中保存：模块 id、安装完成时间、安装前后模块清单摘要
 * （条目数 + SHA-256）。不保存模块脚本、ZIP、能力包、token、密钥或设备标识。</p>
 *
 * <p>回滚本身不会自动触发：必须由 UI 在用户确认后调用 {@link #rollbackLatest(Context, boolean)}，
 * 且只调用现有 {@link ModuleInstaller#uninstall(Context, String)}（经 ksud）卸载，再通过固定只读
 * 命令回读模块目录确认；不会直接 rm 模块目录。</p>
 */
final class ModuleRollback {
    static final String PREFS = "module_rollback_v1";
    private static final String KEY = "last_install";
    private static final String SUMMARY_PREFIX = "n=";
    private static final java.util.regex.Pattern ID =
            java.util.regex.Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$");
    private static final java.util.regex.Pattern SUMMARY =
            java.util.regex.Pattern.compile("^n=[0-9]{1,6};sha256=[0-9a-f]{64}$");
    private static final int MAX_VERSION_CHARS = 64;

    private ModuleRollback() {}

    /** 安装前后清单里的最小模块信息；只用于计算摘要与判断新增 id。 */
    static final class ModuleRef {
        final String id;
        final String version;
        final boolean enabled;

        ModuleRef(String id, String version, boolean enabled) {
            this.id = id == null ? "" : id;
            this.version = version == null ? "" : version;
            this.enabled = enabled;
        }
    }

    /** 最近一次成功安装的记录；字段都已在反序列化时校验。 */
    static final class Record {
        final String id;
        final long installedAt;
        final String beforeSummary;
        final String afterSummary;

        Record(String id, long installedAt, String beforeSummary, String afterSummary) {
            this.id = id == null ? "" : id;
            this.installedAt = installedAt;
            this.beforeSummary = beforeSummary == null ? "" : beforeSummary;
            this.afterSummary = afterSummary == null ? "" : afterSummary;
        }

        String encode() {
            return id + "\n" + installedAt + "\n" + beforeSummary + "\n" + afterSummary;
        }

        static Record decode(String text) {
            if (text == null) return null;
            String[] lines = text.split("\n", -1);
            if (lines.length != 4) return null;
            String id = lines[0];
            long at;
            try {
                at = Long.parseLong(lines[1]);
            } catch (Throwable e) {
                return null;
            }
            if (!isValidId(id) || at < 0) return null;
            if (!SUMMARY.matcher(lines[2]).matches()) return null;
            if (!SUMMARY.matcher(lines[3]).matches()) return null;
            return new Record(id, at, lines[2], lines[3]);
        }
    }

    /** 新装 id 的判定结果；无法唯一确定时 ok=false 且 message 说明原因。 */
    static final class Decision {
        final boolean ok;
        final String id;
        final String message;

        Decision(boolean ok, String id, String message) {
            this.ok = ok;
            this.id = id == null ? "" : id;
            this.message = message == null ? "" : message;
        }
    }

    /** recordInstall 的结果：成功时带记录，失败时带明确原因。 */
    static final class InstallOutcome {
        final boolean ok;
        final Record record;
        final String message;

        InstallOutcome(boolean ok, Record record, String message) {
            this.ok = ok;
            this.record = record;
            this.message = message == null ? "" : message;
        }
    }

    /** 回滚最近安装的结果。 */
    static final class Result {
        final boolean ok;
        final String message;
        final String id;

        Result(boolean ok, String message, String id) {
            this.ok = ok;
            this.message = message == null ? "" : message;
            this.id = id == null ? "" : id;
        }
    }

    static boolean isValidId(String id) {
        return id != null && id.length() <= 64 && ID.matcher(id).matches()
                && id.indexOf("..") < 0;
    }

    /**
     * 计算模块清单摘要：按 id 排序后对 "id\tversion\tenabled" 行做 SHA-256，输出
     * {@code n=<条目数>;sha256=<64位十六进制>}。只包含模块元数据，不含脚本正文。
     */
    static String summarize(List<ModuleRef> modules) {
        List<String> rows = new ArrayList<String>();
        if (modules != null) {
            for (int i = 0; i < modules.size(); i++) {
                ModuleRef m = modules.get(i);
                if (m == null || !isValidId(m.id)) continue;
                rows.add(m.id + "\t" + safeVersion(m.version) + "\t" + (m.enabled ? "1" : "0"));
            }
        }
        Collections.sort(rows);
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) {
            text.append(rows.get(i)).append('\n');
        }
        return SUMMARY_PREFIX + rows.size() + ";sha256="
                + sha256(text.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 仅当安装后清单恰好比安装前多出一个模块 id 时才视为“本次新装”。
     * 0 个（更新/重装/列表不可见）或多个（无法确定）都返回明确失败，不猜测。
     */
    static Decision determineNewInstall(List<ModuleRef> before, List<ModuleRef> after) {
        if (before == null) {
            return new Decision(false, "", "安装前模块清单不可读，无法判定新装 id；不提供猜测式回滚。");
        }
        if (after == null) {
            return new Decision(false, "", "安装后模块清单不可读，无法判定新装 id；不提供猜测式回滚。");
        }
        Set<String> beforeIds = new HashSet<String>();
        for (int i = 0; i < before.size(); i++) {
            ModuleRef m = before.get(i);
            if (m != null && isValidId(m.id)) beforeIds.add(m.id);
        }
        Set<String> added = new HashSet<String>();
        for (int i = 0; i < after.size(); i++) {
            ModuleRef m = after.get(i);
            if (m != null && isValidId(m.id) && !beforeIds.contains(m.id)) added.add(m.id);
        }
        if (added.size() == 1) {
            String id = added.iterator().next();
            return new Decision(true, id, "发现唯一新增模块 id：" + id);
        }
        if (added.isEmpty()) {
            return new Decision(false, "",
                    "未发现新增模块 id（可能是更新、重装，或安装后模块列表尚未可见）；"
                            + "不提供猜测式回滚。");
        }
        return new Decision(false, "",
                "发现多个新增模块 id，无法确定本次安装的是哪一个；不提供猜测式回滚。");
    }

    /** 结合前后清单与时间生成记录；无法唯一判定新装 id 时返回 null。 */
    static Record createRecord(List<ModuleRef> before, List<ModuleRef> after, long now) {
        Decision d = determineNewInstall(before, after);
        if (!d.ok) return null;
        return new Record(d.id, now, summarize(before), summarize(after));
    }

    /** 判定并生成记录；失败时带明确原因。 */
    static InstallOutcome recordInstall(List<ModuleRef> before, List<ModuleRef> after, long now) {
        Decision d = determineNewInstall(before, after);
        if (!d.ok) return new InstallOutcome(false, null, d.message);
        return new InstallOutcome(true, createRecord(before, after, now), d.message);
    }

    /** 保存或清空最近一次安装记录；只动本应用私有 prefs。 */
    static boolean save(Context context, Record record) {
        if (context == null || record == null) return false;
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            return sp.edit().putString(KEY, record.encode()).commit();
        } catch (Throwable e) {
            return false;
        }
    }

    static Record load(Context context) {
        if (context == null) return null;
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            return Record.decode(sp.getString(KEY, ""));
        } catch (Throwable e) {
            return null;
        }
    }

    static void clear(Context context) {
        if (context == null) return;
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().remove(KEY).apply();
        } catch (Throwable ignored) {}
    }

    /**
     * 安装成功后由 ModuleInstaller 调用：能唯一判定新装 id 才写入记录，否则清空旧记录，
     * 避免把更早一次安装误当成本次安装来回滚。
     */
    static InstallOutcome afterSuccessfulInstall(Context context, List<ModuleRef> before,
                                                 List<ModuleRef> after, long now) {
        InstallOutcome outcome;
        try {
            outcome = recordInstall(before, after, now);
        } catch (Throwable e) {
            outcome = new InstallOutcome(false, null, "生成回滚记录时发生异常："
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
        if (outcome.ok) {
            save(context, outcome.record);
        } else {
            clear(context);
        }
        return outcome;
    }

    /**
     * 回滚最近一次成功安装的模块。必须由用户在 UI 确认后传入 confirmed=true；
     * 否则直接失败且不执行任何命令。只通过 ksud 卸载，随后回读模块目录确认已不存在。
     */
    static Result rollbackLatest(Context context, boolean confirmed) {
        if (context == null) return new Result(false, "缺少 Context，未执行回滚。", "");
        if (!confirmed) {
            return new Result(false, "回滚必须由用户确认后调用；未执行任何操作。", "");
        }
        Record record = load(context);
        if (record == null) {
            SecurityLog.add(context, "module", "rollback refused: no recent install record");
            return new Result(false,
                    "没有可回滚的最近安装记录（可能最近一次不是新装，或无法唯一判定新装 id）；"
                            + "未执行卸载，也不会猜测模块 id。", "");
        }
        if (!isValidId(record.id)) {
            SecurityLog.add(context, "module", "rollback refused: invalid id");
            return new Result(false, "记录中的模块 id 非法，拒绝回滚。", record.id);
        }
        if (RootBridge.isProtectedModule(record.id)) {
            SecurityLog.add(context, "module", "rollback refused protected " + record.id);
            return new Result(false, "模块 " + record.id + " 属于核心保护模块，拒绝卸载。",
                    record.id);
        }
        ModuleInstaller.Result un = null;
        try {
            un = ModuleInstaller.uninstall(context, record.id);
        } catch (Throwable e) {
            un = new ModuleInstaller.Result(false, "卸载异常："
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()), "");
        }
        if (un == null || !un.ok) {
            String why = un == null ? "没有返回结果" : un.message;
            SecurityLog.add(context, "module", "rollback failed " + record.id + ": " + why);
            return new Result(false, "通过 ksud 卸载失败：" + why
                    + "\n记录保留，可在检查模块列表后再确认重试。", record.id);
        }
        Readback rb = readbackRemoved(record.id);
        if (!rb.absent) {
            String why = rb.detail.length() > 0 ? rb.detail : "无法确认模块目录已删除";
            SecurityLog.add(context, "module", "rollback unconfirmed " + record.id + ": " + why);
            return new Result(false, "ksud 已返回成功，但回读未能确认模块已移除：" + why
                    + "\n记录保留，请检查模块列表；不要直接删除目录。", record.id);
        }
        clear(context);
        SecurityLog.add(context, "module", "rollback ok " + record.id);
        return new Result(true,
                "已通过 ksud 卸载最近安装的模块 " + record.id + "，回读确认模块目录不存在；"
                        + "记录已清空。是否完全生效（挂载点/进程）通常需要重启后观察，"
                        + "本应用不会自动重启。", record.id);
    }

    private static final class Readback {
        final boolean absent;
        final String detail;

        Readback(boolean absent, String detail) {
            this.absent = absent;
            this.detail = detail == null ? "" : detail;
        }
    }

    /**
     * 固定只读回读：只检查模块目录是否仍在（含 modules_update），不删除、不写文件。
     */
    private static Readback readbackRemoved(String id) {
        String script = "if [ -d '/data/adb/modules/" + id + "' ] || [ -d '/data/adb/modules_update/"
                + id + "' ]; then echo MODULE_ROLLBACK_STILL_PRESENT; "
                + "else echo MODULE_ROLLBACK_CONFIRMED_ABSENT; fi";
        RootBridge.CmdResult r;
        try {
            r = RootBridge.runRoot(script, 15000);
        } catch (Throwable e) {
            return new Readback(false, "回读命令异常：" + e.getClass().getSimpleName());
        }
        if (r == null) return new Readback(false, "回读没有返回结果");
        if (r.timedOut) return new Readback(false, "回读超时");
        String out = r.out == null ? "" : r.out;
        if (r.code != 0) return new Readback(false, "回读命令退出码 " + r.code);
        if (out.indexOf("MODULE_ROLLBACK_STILL_PRESENT") >= 0) {
            return new Readback(false, "模块目录仍存在于 /data/adb/modules 或 modules_update");
        }
        if (out.indexOf("MODULE_ROLLBACK_CONFIRMED_ABSENT") >= 0) {
            return new Readback(true, "");
        }
        return new Readback(false, "回读输出缺少确认标记");
    }

    /** 手动卸载成功后清理指向同一模块的旧记录，避免之后再次“回滚”已不存在的模块。 */
    static void clearIfMatches(Context context, String id) {
        Record record = load(context);
        if (record != null && record.id.equals(id)) clear(context);
    }

    private static String safeVersion(String version) {
        if (version == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < version.length() && b.length() < MAX_VERSION_CHARS; i++) {
            char c = version.charAt(i);
            if (c == '\t' || c < 0x20 || c == 0x7f) c = '?';
            b.append(c);
        }
        return b.toString();
    }

    private static String sha256(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(bytes);
            StringBuilder builder = new StringBuilder(hash.length * 2);
            for (int i = 0; i < hash.length; i++) {
                int value = hash[i] & 0xff;
                if (value < 0x10) builder.append('0');
                builder.append(Integer.toHexString(value));
            }
            return builder.toString();
        } catch (Throwable e) {
            return "0000000000000000000000000000000000000000000000000000000000000000";
        }
    }
}
