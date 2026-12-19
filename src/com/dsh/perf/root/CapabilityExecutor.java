package com.dsh.perf.root;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 能力包白名单执行器：prop.set / scheduler.set / hosts.add / mount.bind / authorize.package。
 *
 * <p>执行前把原始 hosts 字节、模式/所有者/SELinux 上下文、mount.bind 源文件原始模式/上下文
 * 保存到 /data/adb/capability/&lt;packId&gt;/snapshot/（root 0700 目录、0600 文件），
 * 并把引用与元数据写入 AppliedPack format 3（SharedPreferences 绝不保存 hosts 原始字节）。
 *
 * <p>回滚按固定逆序阶段执行：1) 卸载 hosts 挂载 → 2) 还原 hosts 字节/权限/所有者/上下文
 * 与 mount.bind 源文件标签 → 3) 恢复属性与调度原值 → 4) 恢复授权状态。每阶段内部按记录
 * 逆序处理；单步失败或告警只记录并继续后续清理；已处于基线/已卸载的项跳过成功，重复调用幂等。
 * 每步命令保持既有超时并捕获异常，全部在调用方后台线程执行，不启动任何 UI。</p>
 */
final class CapabilityExecutor {
    static final String HOSTS_TARGET = "/system/etc/hosts";
    private static final String MOUNTINFO = "/proc/self/mountinfo";
    static final String CAPABILITY_ROOT = "/data/adb/capability/";
    private static final String SNAPSHOT_DIR_NAME = "snapshot";
    private static final String SNAPSHOT_HOSTS_NAME = "hosts.orig";
    private static final String OWN_PACKAGE = "com.dsh.perf.root";

    private static final String PHASE_UNMOUNT = "1 卸载挂载";
    private static final String PHASE_HOSTS = "2 hosts 还原";
    private static final String PHASE_RUNTIME = "3 属性/调度";
    private static final String PHASE_AUTH = "4 授权";
    private static final String PHASE_APPLY = "应用";
    private static final String PHASE_SKIP = "跳过（设备已重启）";

    private static final Pattern DEBUG_PROP =
            Pattern.compile("^debug\\.[A-Za-z0-9_][A-Za-z0-9_.-]{0,79}$");
    private static final Pattern SCHED = Pattern.compile(
            "^/sys/devices/system/cpu/cpu(?:[0-9]|[12][0-9]|3[01])/cpufreq/"
                    + "(?:scaling_governor|scaling_min_freq|scaling_max_freq)$"
                    + "|^/sys/class/kgsl/kgsl-3d0/(?:max_pwrlevel|min_pwrlevel)$");
    private static final Pattern PROP_VALUE = Pattern.compile("^[A-Za-z0-9_.,:@/+\\-=]{0,96}$");
    private static final Pattern RO_OLD_VALUE = Pattern.compile("^[A-Za-z0-9_.,:@/+\\-=]{1,96}$");
    private static final Pattern GOV_VALUE = Pattern.compile("^[a-z][a-z0-9_-]{0,23}$");
    private static final Pattern NUM_VALUE = Pattern.compile("^[0-9]{1,12}$");
    private static final Pattern HASH64 = Pattern.compile("^[0-9a-f]{64}$");
    private static final Pattern SAFE_PATH = Pattern.compile("^/[A-Za-z0-9._/-]+$");
    private static final Pattern SAFE_ENTRY = Pattern.compile("^[0-9.]+ [a-z0-9.-]+$");
    private static final Pattern SNAP_MODE = Pattern.compile("^0?[0-7]{3,4}$");
    private static final Pattern SNAP_OWNER = Pattern.compile("^[0-9]{1,6}:[0-9]{1,6}$");
    private static final Pattern SNAP_CONTEXT = Pattern.compile("^[A-Za-z0-9_.:@+-]{1,120}$");
    private static final int MAX_VALUE = 512;
    private static final String[] RESETPROP_CANDIDATES = {
            "/data/adb/ksu/bin/resetprop",
            "/data/adb/magisk/resetprop",
            "/data/adb/ap/bin/resetprop",
            "/system/bin/resetprop",
            "/system/xbin/resetprop"
    };
    private static final String COMMAND_AVAILABLE_SCRIPT =
            "for c in pm dumpsys mount umount sha256sum mkdir chmod chown chcon cp stat ls rm mv cat; do "
                    + "command -v \"$c\" >/dev/null 2>&1 && echo \"$c\"; done";
    private static final String RESETPROP_SCRIPT =
            "for p in /data/adb/ksu/bin/resetprop /data/adb/magisk/resetprop "
                    + "/data/adb/ap/bin/resetprop /system/bin/resetprop "
                    + "/system/xbin/resetprop; do [ -x \"$p\" ] && echo \"$p\"; done; "
                    + "command -v resetprop 2>/dev/null";

    private CapabilityExecutor() {}

    /** 可注入的 Root 命令执行器。once=true 表示写入类命令，只允许在单一通道执行一次。 */
    interface Runner {
        Result run(String script, int timeoutMs, boolean once);
    }

    static final class Result {
        final int code;
        final String out;
        final boolean timedOut;

        Result(int code, String out, boolean timedOut) {
            this.code = code;
            this.out = out == null ? "" : out;
            this.timedOut = timedOut;
        }

        boolean ok() {
            return !timedOut && code == 0;
        }
    }

    static final class Outcome {
        final boolean ok;
        final String message;
        final List<AppliedPack.Change> changes;
        final boolean bootChanged;
        /** 仅在 apply 成功时非空；供调用方写入 AppliedPack 的跨进程快照引用。 */
        final AppliedPack.Snapshot snapshot;
        /** 基线对比/诊断报告，永不为 null（除非外部构造）。 */
        final CapabilityReport report;

        Outcome(boolean ok, String message, List<AppliedPack.Change> changes, boolean bootChanged) {
            this(ok, message, changes, bootChanged, null, null);
        }

        Outcome(boolean ok, String message, List<AppliedPack.Change> changes, boolean bootChanged,
                AppliedPack.Snapshot snapshot, CapabilityReport report) {
            this.ok = ok;
            this.message = message == null ? "" : message;
            this.changes = changes;
            this.bootChanged = bootChanged;
            this.snapshot = snapshot;
            this.report = report;
        }
    }

    /** dumpsys package 中某个权限的授予状态。 */
    static final class PermissionState {
        final boolean installed;
        final boolean found;
        final boolean granted;

        PermissionState(boolean installed, boolean found, boolean granted) {
            this.installed = installed;
            this.found = found;
            this.granted = granted;
        }
    }

    private static final class Read {
        final boolean ok;
        final String value;
        final String error;

        private Read(boolean ok, String value, String error) {
            this.ok = ok;
            this.value = value == null ? "" : value;
            this.error = error == null ? "" : error;
        }

        static Read ok(String value) { return new Read(true, value, ""); }
        static Read fail(String error) { return new Read(false, "", error); }
    }

    private static final class RestoreResult {
        final String status;
        final String after;
        final String afterSafe;
        final String note;

        RestoreResult(String status, String after, String afterSafe, String note) {
            this.status = status;
            this.after = after == null ? "" : after;
            this.afterSafe = afterSafe == null ? this.after : afterSafe;
            this.note = note == null ? "" : note;
        }
    }

    private static final class HostState {
        final String sha256;
        final String mode;
        final String owner;
        final String context;

        HostState(String sha256, String mode, String owner, String context) {
            this.sha256 = sha256;
            this.mode = mode;
            this.owner = owner;
            this.context = context;
        }

        String text() {
            return "sha256=" + val(sha256) + " mode=" + val(mode)
                    + " owner=" + val(owner) + " ctx=" + val(context);
        }
    }

    private static final class SnapshotCapture {
        final AppliedPack.Snapshot snapshot;
        final String error;

        SnapshotCapture(AppliedPack.Snapshot snapshot, String error) {
            this.snapshot = snapshot;
            this.error = error == null ? "" : error;
        }
    }

    static Runner rootRunner() {
        return new Runner() {
            public Result run(String script, int timeoutMs, boolean once) {
                RootBridge.CmdResult r;
                try {
                    r = once ? RootBridge.runRootOnce(script, timeoutMs)
                            : RootBridge.runRoot(script, timeoutMs);
                } catch (Throwable e) {
                    return new Result(-1, "", false);
                }
                if (r == null) return new Result(-1, "", false);
                return new Result(r.code, r.out, r.timedOut);
            }
        };
    }

    static Outcome apply(Context context, CapabilityPack pack) {
        Outcome o = apply(pack, rootRunner());
        try {
            if (o != null) CapabilityReportStore.append(context, o.report);
        } catch (Throwable ignored) {}
        return o;
    }

    /** 应用能力包；失败时按固定阶段自动回滚已写入项。 */
    static Outcome apply(CapabilityPack pack, Runner runner) {
        if (pack == null) return fail("能力包为空");
        if (!pack.isExecutable()) {
            return fail("能力包包含未知动作，不能用自动执行器启用。");
        }
        if (runner == null) return fail("没有可用的命令执行器");
        String problem = availabilityProblem(pack, runner);
        if (problem != null) return fail(problem);

        String resetprop = needsRo(pack) ? findResetprop(runner) : null;
        String packId = pack.id;
        List<CapabilityPack.Action> hostActions = new ArrayList<CapabilityPack.Action>();
        CapabilityPack.Action mountAction = null;
        for (CapabilityPack.Action a : pack.actions) {
            if (!validAction(a)) {
                return fail("动作未通过执行器白名单：" + safeLabel(a.type));
            }
            if ("hosts.add".equals(a.type)) hostActions.add(a);
            if ("mount.bind".equals(a.type)) mountAction = a;
        }
        if (!hostActions.isEmpty() && mountAction != null) {
            return fail("能力包不能同时包含 hosts.add 与 mount.bind：两者都会改写 "
                    + HOSTS_TARGET + "，请只保留一种。");
        }

        // ---------- 1) 只读采集基线（尚未写入任何系统状态） ----------
        List<AppliedPack.Change> all = new ArrayList<AppliedPack.Change>();
        for (CapabilityPack.Action a : pack.actions) {
            if ("hosts.add".equals(a.type) || "mount.bind".equals(a.type)) continue;
            if ("prop.set".equals(a.type)) {
                Read old = readProp(runner, a.target);
                if (!old.ok) return fail("读取属性旧值失败（" + a.target + "）：" + old.error);
                if (!restorableValue(old.value)) {
                    return fail("属性旧值过长或包含控制字符，无法安全回滚：" + a.target);
                }
                if (SessionSpoofPolicy.isAllowedProp(a.target)
                        && !RO_OLD_VALUE.matcher(old.value).matches()) {
                    return fail("只读属性的当前值无法安全写回，已停止：" + a.target);
                }
                if (!validNewProp(a)) return fail("属性新值未通过白名单：" + a.target);
                all.add(new AppliedPack.Change("prop.set", a.target, old.value, a.value, ""));
            } else if ("scheduler.set".equals(a.type)) {
                Read old = readText(runner, "cat " + quote(a.target));
                if (!old.ok) return fail("读取调度节点旧值失败（" + a.target + "）：" + old.error);
                if (!restorableValue(old.value)) {
                    return fail("调度节点旧值无法安全回滚：" + a.target);
                }
                if (!validNewScheduler(a)) return fail("调度值未通过白名单：" + a.target);
                all.add(new AppliedPack.Change("scheduler.set", a.target, old.value, a.value, ""));
            } else if ("authorize.package".equals(a.type)) {
                PermissionState st = readPermission(runner, a.target, a.value);
                if (!st.installed) {
                    return fail("应用未安装或无法读取包信息：" + safeLabel(a.target));
                }
                if (!st.found) {
                    return fail("权限条目不存在：" + safeLabel(a.target) + " / " + safeLabel(a.value));
                }
                all.add(new AppliedPack.Change("authorize.package", a.target,
                        st.granted ? "true" : "false", "true", a.value));
            }
        }

        String hostsOldHash = null;
        String mountSource = null;
        String mountNewHash = null;
        if (mountAction != null) {
            Read mounts = readText(runner, "cat " + quote("/proc/mounts"));
            if (!mounts.ok) return fail("读取挂载状态失败，未修改任何值：" + mounts.error);
            if (mountedSource(mounts.value, HOSTS_TARGET) != null) {
                return fail("目标 " + HOSTS_TARGET + " 当前已被挂载；为避免覆盖其他模块或重复挂载，"
                        + "已停止，未修改任何值。请先处理现有挂载。");
            }
            String source = mountAction.extra;
            if (!sourceExists(runner, source)) {
                return fail("绑定源文件不存在或不是普通文件：" + source
                        + "；请先在 /data/adb/capability/" + packId + "/ 下放置该文件，再重试。");
            }
            hostsOldHash = fileHash(runner, HOSTS_TARGET);
            mountNewHash = fileHash(runner, source);
            if (hostsOldHash == null || mountNewHash == null) {
                return fail("无法计算 hosts 文件校验摘要，未修改任何值。");
            }
            mountSource = source;
        } else if (!hostActions.isEmpty()) {
            Read mounts = readText(runner, "cat " + quote(MOUNTINFO));
            if (!mounts.ok) return fail("读取挂载状态失败，未修改任何值：" + mounts.error);
            if (mountRoot(mounts.value, HOSTS_TARGET) != null) {
                return fail("目标 " + HOSTS_TARGET + " 当前已被挂载；为避免覆盖其他模块或重复挂载，"
                        + "已停止，未修改任何值。请先处理现有挂载。");
            }
            hostsOldHash = fileHash(runner, HOSTS_TARGET);
            if (hostsOldHash == null) return fail("无法计算原始 hosts 校验摘要，未修改任何值。");
        }

        boolean hostsSnapshot = mountAction != null || !hostActions.isEmpty();
        SnapshotCapture sc = captureSnapshot(runner, packId, hostsSnapshot, mountSource, hostsOldHash);
        if (sc.snapshot == null) {
            return fail("生成本机快照失败，未修改任何值：" + sc.error);
        }
        AppliedPack.Snapshot snapshot = sc.snapshot;

        // ---------- 2) 生成/登记变更（此刻仍不写系统状态） ----------
        if (mountAction != null) {
            all.add(new AppliedPack.Change("mount.bind", HOSTS_TARGET, hostsOldHash, mountNewHash,
                    mountSource));
        }
        if (!hostActions.isEmpty()) {
            String gen = hostsPath(packId);
            List<String> entries = new ArrayList<String>();
            for (CapabilityPack.Action h : hostActions) entries.add(h.target + " " + h.value);
            Result genResult = runner.run(hostsScript(packId, entries), 12000, true);
            if (genResult == null || !genResult.ok()) {
                safeRemoveHostsFile(runner, gen);
                return fail("生成 hosts 文件失败，未挂载，未修改系统 hosts。");
            }
            String newHash = fileHash(runner, gen);
            if (newHash == null) {
                safeRemoveHostsFile(runner, gen);
                return fail("生成 hosts 文件后无法计算校验摘要，未挂载。");
            }
            all.add(new AppliedPack.Change("hosts.add", HOSTS_TARGET, hostsOldHash, newHash, gen));
        }

        // ---------- 3) 逐项写入并回读校验；任何失败走同一阶段回滚引擎 ----------
        List<AppliedPack.Change> written = new ArrayList<AppliedPack.Change>();
        for (AppliedPack.Change c : all) {
            String failure = applyChange(runner, c, resetprop, written);
            if (failure != null) {
                AppliedPack applied = new AppliedPack(pack.id, pack.name, pack.version, pack.sha256,
                        bootId(), System.currentTimeMillis(), all, snapshot);
                Outcome rb = rollbackInternal(applied, runner, true);
                CapabilityReport report = rb.report;
                if (report != null) {
                    report.add("失败项", lineFor(c),
                            baselineFor(c, snapshot), "未完成", CapabilityReport.FAIL, failure,
                            baselineForSafe(c, snapshot), "未完成");
                    report.setOk(false);
                }
                return new Outcome(false, failure + "；" + rb.message, null, rb.bootChanged,
                        null, report);
            }
        }

        CapabilityReport report = applyReport(runner, packId, all, snapshot);
        return new Outcome(true,
                "已应用 " + all.size() + " 项动作并逐项回读。\n" + describe(all)
                        + "\n" + report.toText(),
                all, false, snapshot, report);
    }

    /** 返回 null 表示成功；否则返回失败说明（调用方会触发自动回滚）。 */
    private static String applyChange(Runner runner, AppliedPack.Change c, String resetprop,
                                      List<AppliedPack.Change> written) {
        if ("prop.set".equals(c.type)) {
            if (c.oldValue.equals(c.newValue)) return null;
            boolean ro = SessionSpoofPolicy.isAllowedProp(c.target);
            if (!writeProp(runner, c.target, c.newValue, ro ? resetprop : null)) {
                return "写入属性失败（" + c.target + "）";
            }
            written.add(c);
            Read verify = readProp(runner, c.target);
            if (!verify.ok || !c.newValue.equals(verify.value)) {
                return "写入属性后回读不一致（" + c.target + "）";
            }
            return null;
        }
        if ("scheduler.set".equals(c.type)) {
            if (c.oldValue.equals(c.newValue)) return null;
            if (!writeScheduler(runner, c.target, c.newValue)) {
                return "写入调度节点失败（" + c.target + "）";
            }
            written.add(c);
            Read verify = readText(runner, "cat " + quote(c.target));
            if (!verify.ok || !c.newValue.equals(verify.value)) {
                return "写入调度节点后回读不一致（" + c.target + "）";
            }
            return null;
        }
        if ("authorize.package".equals(c.type)) {
            if ("true".equals(c.oldValue)) return null;
            if (!pmGrant(runner, c.target, c.source)) {
                return "pm grant 失败（" + safeLabel(c.target) + "）";
            }
            written.add(c);
            PermissionState verify = readPermissionSettled(runner, c.target, c.source, true);
            if (!verify.installed || !verify.found || !verify.granted) {
                return "授权后回读未确认已授予（" + safeLabel(c.target) + "）";
            }
            return null;
        }
        if ("hosts.add".equals(c.type)) {
            written.add(c);
            if (!bindMount(runner, c.source, c.target)) {
                return "挂载 hosts 失败（" + HOSTS_TARGET + "）";
            }
            if (!verifyMount(runner, c)) return "挂载 hosts 后回读不一致";
            return null;
        }
        if ("mount.bind".equals(c.type)) {
            written.add(c);
            if (!relabelMountSource(runner, c.source)) {
                return "设置挂载源标签失败（" + HOSTS_TARGET + "）；未挂载";
            }
            if (!bindMount(runner, c.source, c.target)) {
                return "bind 挂载失败（" + HOSTS_TARGET + "）";
            }
            if (!verifyMount(runner, c)) return "bind 挂载后回读不一致";
            return null;
        }
        return "未知动作类型";
    }

    private static boolean verifyMount(Runner runner, AppliedPack.Change c) {
        Read mounts = readText(runner, "cat " + quote(MOUNTINFO));
        if (!mounts.ok) return false;
        String root = mountRoot(mounts.value, c.target);
        if (root == null) return false;
        if (!sourceMatchesRoot(root, c.source)) return false;
        String hash = fileHash(runner, c.target);
        return hash != null && hash.equals(c.newValue);
    }

    // ------------------------------------------------------------ 快照

    static String snapshotDir(String packId) {
        return CAPABILITY_ROOT + packId + "/" + SNAPSHOT_DIR_NAME;
    }

    static String snapshotHostsFile(String packId) {
        return snapshotDir(packId) + "/" + SNAPSHOT_HOSTS_NAME;
    }

    /** 准备 root 0700 快照目录并复制 hosts 原始字节为 root 0600 文件。 */
    static String snapshotPrepareScript(String packId, boolean hosts) {
        String dir = snapshotDir(packId);
        StringBuilder sb = new StringBuilder();
        sb.append("set -e\n");
        sb.append("umask 077\n");
        sb.append("mkdir -p ").append(quote(dir)).append("\n");
        sb.append("chmod 700 ").append(quote(dir)).append("\n");
        sb.append("chown 0:0 ").append(quote(dir)).append("\n");
        sb.append("rm -f ").append(quote(snapshotHostsFile(packId))).append("\n");
        if (hosts) {
            String file = snapshotHostsFile(packId);
            sb.append("cp -f ").append(quote(HOSTS_TARGET)).append(" ").append(quote(file)).append("\n");
            sb.append("chmod 600 ").append(quote(file)).append("\n");
            sb.append("chown 0:0 ").append(quote(file)).append("\n");
        }
        return sb.toString();
    }

    static String statScript(String path) {
        return "stat -c '%a %u:%g' " + quote(path) + " 2>/dev/null";
    }

    static String contextReadScript(String path) {
        return "ls -Z " + quote(path) + " 2>/dev/null | awk '{print $1}'";
    }

    /** 用快照文件原子还原 hosts 字节、模式与所有者（SELinux 上下文单独还原）。 */
    static String hostsRestoreScript(String snapFile, String target, String mode, String owner) {
        String tmp = target + ".capability.tmp";
        return "set -e\numask 077\n"
                + "cp -f " + quote(snapFile) + " " + quote(tmp) + "\n"
                + "chmod " + quote(mode) + " " + quote(tmp) + "\n"
                + "chown " + quote(owner) + " " + quote(tmp) + "\n"
                + "mv -f " + quote(tmp) + " " + quote(target) + "\n";
    }

    private static SnapshotCapture captureSnapshot(Runner runner, String packId, boolean hosts,
                                                   String bindSource, String hostsHash) {
        try {
            boolean needHosts = hosts && hostsHash != null;
            if (needHosts && !HASH64.matcher(hostsHash).matches()) {
                return new SnapshotCapture(null, "hosts 基线哈希非法");
            }
            Result prep = runner.run(snapshotPrepareScript(packId, needHosts), 12000, true);
            if (prep == null || !prep.ok()) {
                return new SnapshotCapture(null, prep == null ? "没有返回结果"
                        : (prep.timedOut ? "超时" : "退出码 " + prep.code));
            }
            String dir = snapshotDir(packId);
            String hostsFile = needHosts ? snapshotHostsFile(packId) : "";
            String mode = "";
            String owner = "";
            String context = "";
            if (needHosts) {
                HostState hs = readHostState(runner, HOSTS_TARGET);
                if (hs.mode == null || hs.owner == null || hs.context == null) {
                    return new SnapshotCapture(null, "无法读取 hosts 模式/所有者/上下文");
                }
                if (!SNAP_MODE.matcher(hs.mode).matches() || !SNAP_OWNER.matcher(hs.owner).matches()
                        || !SNAP_CONTEXT.matcher(hs.context).matches()) {
                    return new SnapshotCapture(null, "hosts 模式/所有者/上下文未通过白名单");
                }
                mode = normalizeMode(hs.mode);
                owner = hs.owner;
                context = hs.context;
            }
            List<AppliedPack.BindSnapshot> binds = new ArrayList<AppliedPack.BindSnapshot>();
            if (bindSource != null) {
                HostState src = readHostState(runner, bindSource);
                if (src.mode == null || src.context == null) {
                    return new SnapshotCapture(null, "无法读取绑定源文件模式/上下文");
                }
                if (!SNAP_MODE.matcher(src.mode).matches() || !SNAP_CONTEXT.matcher(src.context).matches()) {
                    return new SnapshotCapture(null, "绑定源文件模式/上下文未通过白名单");
                }
                binds.add(new AppliedPack.BindSnapshot(HOSTS_TARGET, bindSource,
                        normalizeMode(src.mode), src.context));
            }
            return new SnapshotCapture(new AppliedPack.Snapshot(dir, hostsFile,
                    needHosts ? hostsHash : "", mode, owner, context, binds), "");
        } catch (Throwable e) {
            return new SnapshotCapture(null, e.getClass().getSimpleName());
        }
    }

    private static HostState readHostState(Runner runner, String path) {
        try {
            String hash = fileHash(runner, path);
            Read st = readText(runner, statScript(path));
            Read cx = readText(runner, contextReadScript(path));
            String mode = null;
            String owner = null;
            String context = null;
            if (st.ok) {
                String[] parts = st.value.trim().split("\\s+");
                if (parts.length >= 2) {
                    mode = normalizeMode(parts[0]);
                    if (!SNAP_OWNER.matcher(parts[1]).matches()) owner = null;
                    else owner = parts[1];
                }
            }
            if (cx.ok && SNAP_CONTEXT.matcher(cx.value.trim()).matches()) context = cx.value.trim();
            return new HostState(hash, mode, owner, context);
        } catch (Throwable e) {
            return new HostState(null, null, null, null);
        }
    }

    private static String normalizeMode(String raw) {
        if (raw == null) return null;
        String m = raw.trim();
        if (!SNAP_MODE.matcher(m).matches()) return null;
        if (m.length() == 3) m = "0" + m;
        return m;
    }

    // ------------------------------------------------------------ 回滚（固定阶段）

    static Outcome rollback(Context context, AppliedPack applied) {
        Outcome o = rollback(applied, rootRunner());
        try {
            if (o != null) CapabilityReportStore.append(context, o.report);
        } catch (Throwable ignored) {}
        return o;
    }

    /** 回滚到能力包应用前的快照/基线；固定阶段顺序，单步失败继续，重复调用幂等。 */
    static Outcome rollback(AppliedPack applied, Runner runner) {
        return rollbackInternal(applied, runner, false);
    }

    private static Outcome rollbackInternal(AppliedPack applied, Runner runner, boolean auto) {
        String op = auto ? "auto-rollback" : "rollback";
        if (applied == null) return failRollback("没有已启用的能力包记录");
        if (runner == null) return failRollback("没有可用的命令执行器");
        if (applied.changes.isEmpty()) return failRollback("能力包记录没有可回滚的变更");
        for (AppliedPack.Change c : applied.changes) {
            if (!AppliedPack.validChange(c, applied.packId)) {
                return failRollback("回滚记录包含非法或越界项，拒绝执行回滚；记录保留。");
            }
        }
        if (applied.snapshot != null
                && !AppliedPack.validSnapshot(applied.snapshot, applied.packId)) {
            return failRollback("回滚快照元数据非法或越界，拒绝执行回滚；记录保留。");
        }

        String currentBoot = bootId();
        boolean bootChanged = applied.bootId.length() > 0 && currentBoot.length() > 0
                && !applied.bootId.equals(currentBoot);
        boolean hasAuth = false;
        boolean hasHosts = false;
        for (AppliedPack.Change c : applied.changes) {
            if ("authorize.package".equals(c.type)) hasAuth = true;
            if ("hosts.add".equals(c.type) || "mount.bind".equals(c.type)) hasHosts = true;
        }
        CapabilityReport report = new CapabilityReport(op, applied.packId, System.currentTimeMillis());

        if (bootChanged && !hasAuth) {
            // 属性/调度/挂载都会随重启失效；没有需要 Root 的授权项时可直接清理记录。
            for (int i = applied.changes.size() - 1; i >= 0; i--) {
                AppliedPack.Change c = applied.changes.get(i);
                String base = baselineFor(c, applied.snapshot);
                String safe = baselineForSafe(c, applied.snapshot);
                report.add(PHASE_SKIP, lineFor(c), base, base, CapabilityReport.SKIPPED,
                        "设备已重启，修改已失效/挂载已自动消失，跳过", safe, safe);
            }
            report.setOk(true);
            return new Outcome(true,
                    "设备已重启：属性/调度/挂载已随重启失效，记录已清理，无需写入。\n"
                            + report.toText(), null, true, null, report);
        }

        if (!rootAvailable(runner)) {
            return failRollback(bootChanged
                    ? "设备已重启：属性/调度/挂载项已失效并清理记录，但授权项（pm grant）跨重启保留，"
                    + "仍需 Root 才能撤销；当前没有可用的 Root 通道，记录保留。"
                    : "没有可用的 Root 通道；未执行回滚，记录保留。");
        }
        if (hasAuth) {
            String missingAuth = missingCommands(runner, new String[]{"pm", "dumpsys"});
            if (missingAuth != null) {
                return failRollback("缺少 " + missingAuth + " 命令，无法回滚授权项；记录保留。");
            }
        }
        boolean needResetprop = false;
        boolean needHosts = false;
        for (AppliedPack.Change c : applied.changes) {
            if ("prop.set".equals(c.type) && SessionSpoofPolicy.isAllowedProp(c.target)
                    && !bootChanged) needResetprop = true;
            if (("hosts.add".equals(c.type) || "mount.bind".equals(c.type)) && !bootChanged) {
                needHosts = true;
            }
        }
        String resetprop = null;
        if (needResetprop) {
            resetprop = findResetprop(runner);
            if (resetprop == null) {
                return failRollback("缺少 resetprop 工具，无法恢复只读属性；记录保留。");
            }
        }
        if (needHosts) {
            String[] required = {"mount", "umount", "sha256sum"};
            if (applied.snapshot != null && applied.snapshot.hasHosts()) {
                required = new String[]{"mount", "umount", "sha256sum", "cp", "chmod", "chown",
                        "chcon", "stat", "ls", "mv"};
            }
            String missing = missingCommands(runner, required);
            if (missing != null) {
                return failRollback("缺少 " + missing + " 命令，无法校验/还原挂载项；记录保留。");
            }
        }

        // 阶段 1：卸载 hosts / mount.bind 挂载（按记录逆序）
        for (int i = applied.changes.size() - 1; i >= 0; i--) {
            AppliedPack.Change c = applied.changes.get(i);
            if (!("hosts.add".equals(c.type) || "mount.bind".equals(c.type))) continue;
            String base = hostBaselineFor(c, applied.snapshot);
            if (bootChanged) {
                report.add(PHASE_UNMOUNT, lineFor(c), base, base, CapabilityReport.SKIPPED,
                        "设备已重启，挂载已自动消失，跳过");
                continue;
            }
            RestoreResult rr = restoreHostsMount(runner, c);
            report.add(PHASE_UNMOUNT, lineFor(c), base, rr.after, rr.status, rr.note);
        }

        // 阶段 2：还原 hosts 字节/权限/所有者/上下文 + mount.bind 源文件原始标签/模式
        if (applied.snapshot != null) {
            AppliedPack.Snapshot snap = applied.snapshot;
            if (bootChanged) {
                if (snap.hasHosts()) {
                    String base = hostsBaseline(snap);
                    report.add(PHASE_HOSTS, "hosts " + HOSTS_TARGET, base, base,
                            CapabilityReport.SKIPPED, "设备已重启，hosts 快照还原跳过");
                }
                for (int i = snap.binds.size() - 1; i >= 0; i--) {
                    AppliedPack.BindSnapshot b = snap.binds.get(i);
                    String base = "mode=" + b.sourceMode + " ctx=" + b.sourceContext;
                    report.add(PHASE_HOSTS, "bind 源 " + safeLabel(b.source), base, base,
                            CapabilityReport.SKIPPED, "设备已重启，源文件标签还原跳过");
                }
            } else if (hasHosts) {
                if (snap.hasHosts()) {
                    RestoreResult tr = restoreHostsTarget(runner, snap);
                    report.add(PHASE_HOSTS, "hosts " + HOSTS_TARGET, hostsBaseline(snap),
                            tr.after, tr.status, tr.note);
                }
                for (int i = snap.binds.size() - 1; i >= 0; i--) {
                    AppliedPack.BindSnapshot b = snap.binds.get(i);
                    RestoreResult br = restoreBindSource(runner, snap, b);
                    report.add(PHASE_HOSTS, "bind 源 " + safeLabel(b.source),
                            "mode=" + b.sourceMode + " ctx=" + b.sourceContext,
                            br.after, br.status, br.note);
                }
            }
        }

        // 阶段 3：恢复属性与调度原值（按记录逆序）
        for (int i = applied.changes.size() - 1; i >= 0; i--) {
            AppliedPack.Change c = applied.changes.get(i);
            if (!("prop.set".equals(c.type) || "scheduler.set".equals(c.type))) continue;
            String base = valueText(c.oldValue);
            String safeBase = safeValueText(c.oldValue);
            if (bootChanged) {
                report.add(PHASE_RUNTIME, lineFor(c), base, base, CapabilityReport.SKIPPED,
                        "设备已重启，属性/调度已重置，跳过", safeBase, safeBase);
                continue;
            }
            RestoreResult rr = restoreRuntime(runner, c, resetprop);
            report.add(PHASE_RUNTIME, lineFor(c), base, rr.after, rr.status, rr.note,
                    safeBase, rr.afterSafe);
        }

        // 阶段 4：恢复授权状态（按记录逆序）
        for (int i = applied.changes.size() - 1; i >= 0; i--) {
            AppliedPack.Change c = applied.changes.get(i);
            if (!"authorize.package".equals(c.type)) continue;
            String base = "granted=" + c.oldValue;
            RestoreResult rr = restoreAuth(runner, c);
            report.add(PHASE_AUTH, lineFor(c), base, rr.after, rr.status, rr.note);
        }

        int failed = report.count(CapabilityReport.FAIL);
        int warned = report.count(CapabilityReport.WARN);
        int restored = report.count(CapabilityReport.RESTORED);
        int skipped = report.count(CapabilityReport.SKIPPED);
        boolean bad = failed > 0 || warned > 0;
        report.setOk(!bad);
        StringBuilder msg = new StringBuilder();
        if (auto) msg.append("已自动回滚：");
        if (bad) {
            msg.append("回滚未完全成功：恢复 ").append(restored).append(" 项，跳过 ")
                    .append(skipped).append(" 项，警告 ").append(warned).append(" 项，失败 ")
                    .append(failed).append(" 项；记录保留，可修复后重试。\n");
        } else {
            msg.append("回滚完成：恢复 ").append(restored).append(" 项，跳过 ")
                    .append(skipped).append(" 项。\n");
        }
        msg.append(report.toText());
        return new Outcome(!bad, msg.toString(), null, bootChanged, null, report);
    }

    private static RestoreResult restoreRuntime(Runner runner, AppliedPack.Change c, String resetprop) {
        try {
            if ("prop.set".equals(c.type)) {
                Read cur = readProp(runner, c.target);
                if (!cur.ok) {
                    return new RestoreResult(CapabilityReport.FAIL, valueText("?"),
                            safeValueText("?"), "读取当前值失败：" + cur.error);
                }
                if (!c.newValue.equals(cur.value)) {
                    return new RestoreResult(CapabilityReport.SKIPPED, valueText(cur.value),
                            safeValueText(cur.value), "跳过：当前值已被其他来源修改");
                }
                boolean ro = SessionSpoofPolicy.isAllowedProp(c.target);
                if (ro && (resetprop == null || resetprop.length() == 0)) {
                    return new RestoreResult(CapabilityReport.FAIL, valueText(cur.value),
                            safeValueText(cur.value), "缺少 resetprop 工具，无法恢复只读属性");
                }
                if (!writeProp(runner, c.target, c.oldValue, ro ? resetprop : null)) {
                    return new RestoreResult(CapabilityReport.FAIL, valueText(cur.value),
                            safeValueText(cur.value), "写回旧值失败");
                }
                Read verify = readProp(runner, c.target);
                if (!verify.ok || !c.oldValue.equals(verify.value)) {
                    return new RestoreResult(CapabilityReport.FAIL,
                            valueText(verify.ok ? verify.value : "?"),
                            safeValueText(verify.ok ? verify.value : "?"),
                            "写回旧值后回读不一致");
                }
                return new RestoreResult(CapabilityReport.RESTORED, valueText(verify.value),
                        safeValueText(verify.value), "已恢复旧值");
            }
            if ("scheduler.set".equals(c.type)) {
                Read cur = readText(runner, "cat " + quote(c.target));
                if (!cur.ok) {
                    return new RestoreResult(CapabilityReport.FAIL, valueText("?"),
                            safeValueText("?"), "读取当前值失败：" + cur.error);
                }
                if (!c.newValue.equals(cur.value)) {
                    return new RestoreResult(CapabilityReport.SKIPPED, valueText(cur.value),
                            safeValueText(cur.value), "跳过：当前值已被其他来源修改");
                }
                if (!writeScheduler(runner, c.target, c.oldValue)) {
                    return new RestoreResult(CapabilityReport.FAIL, valueText(cur.value),
                            safeValueText(cur.value), "写回旧值失败");
                }
                Read verify = readText(runner, "cat " + quote(c.target));
                if (!verify.ok || !c.oldValue.equals(verify.value)) {
                    return new RestoreResult(CapabilityReport.FAIL,
                            valueText(verify.ok ? verify.value : "?"),
                            safeValueText(verify.ok ? verify.value : "?"),
                            "写回旧值后回读不一致");
                }
                return new RestoreResult(CapabilityReport.RESTORED, valueText(verify.value),
                        safeValueText(verify.value), "已恢复旧值");
            }
        } catch (Throwable e) {
            return new RestoreResult(CapabilityReport.FAIL, "", "",
                    "异常：" + e.getClass().getSimpleName());
        }
        return new RestoreResult(CapabilityReport.FAIL, "", "", "未知动作类型");
    }

    private static RestoreResult restoreAuth(Runner runner, AppliedPack.Change c) {
        try {
            PermissionState st = readPermission(runner, c.target, c.source);
            String before = "granted=" + (st.found ? String.valueOf(st.granted) : "missing");
            if (!st.installed) {
                return new RestoreResult(CapabilityReport.FAIL, before, before,
                        "无法确认包状态（未安装或无法读取）");
            }
            if (!st.found) {
                return new RestoreResult(CapabilityReport.FAIL, before, before,
                        "权限条目不存在，无法确认授权状态");
            }
            if ("true".equals(c.oldValue)) {
                return new RestoreResult(CapabilityReport.SKIPPED, before, before,
                        "跳过：应用前已是授予状态，不撤销");
            }
            if (OWN_PACKAGE.equals(c.target)) {
                return new RestoreResult(CapabilityReport.WARN, before, before,
                        "警告：拒绝通过回滚修改本应用自身权限（旧记录可能来自旧版本）");
            }
            if (!st.granted) {
                return new RestoreResult(CapabilityReport.SKIPPED, before, before,
                        "跳过：当前未授予，无需撤销");
            }
            if (!pmRevoke(runner, c.target, c.source)) {
                return new RestoreResult(CapabilityReport.FAIL, before, before, "pm revoke 失败");
            }
            PermissionState verify = readPermissionSettled(runner, c.target, c.source, false);
            String after = "granted=" + (verify.found ? String.valueOf(verify.granted) : "missing");
            if (!verify.installed || !verify.found || verify.granted) {
                return new RestoreResult(CapabilityReport.FAIL, after, after,
                        "撤销后回读未确认已取消");
            }
            return new RestoreResult(CapabilityReport.RESTORED, after, after, "已撤销授权");
        } catch (Throwable e) {
            return new RestoreResult(CapabilityReport.FAIL, "", "",
                    "异常：" + e.getClass().getSimpleName());
        }
    }

    private static RestoreResult restoreHostsMount(Runner runner, AppliedPack.Change c) {
        try {
            Read mounts = readText(runner, "cat " + quote(MOUNTINFO));
            if (!mounts.ok) {
                return new RestoreResult(CapabilityReport.FAIL, "mount=?", "mount=?",
                        "读取挂载状态失败：" + mounts.error);
            }
            String root = mountRoot(mounts.value, c.target);
            if (root == null) {
                boolean generated = "hosts.add".equals(c.type);
                boolean leftover = generated && (fileExists(runner, c.source)
                        || fileExists(runner, c.source + ".tmp"));
                if (leftover && !safeRemoveHostsFile(runner, c.source)) {
                    return new RestoreResult(CapabilityReport.FAIL, "mount=unmounted", "mount=unmounted",
                            "目标未挂载，但清理生成的 hosts 文件失败");
                }
                return new RestoreResult(CapabilityReport.SKIPPED, "mount=unmounted", "mount=unmounted",
                        generated ? "跳过：目标当前未挂载，已清理生成的 hosts 文件"
                                : "跳过：目标当前未挂载，无需卸载");
            }
            if (!sourceMatchesRoot(root, c.source) && !contentMatches(runner, c)) {
                return new RestoreResult(CapabilityReport.SKIPPED,
                        "mount=mounted:" + safeLabel(root), "mount=mounted:" + safeLabel(root),
                        "跳过：目标当前由其他来源挂载，未卸载");
            }
            if (!umount(runner, c.target)) {
                return new RestoreResult(CapabilityReport.FAIL,
                        "mount=mounted:" + safeLabel(root), "mount=mounted:" + safeLabel(root),
                        "umount 失败");
            }
            Read after = readText(runner, "cat " + quote(MOUNTINFO));
            if (!after.ok || mountRoot(after.value, c.target) != null) {
                return new RestoreResult(CapabilityReport.FAIL, "mount=mounted", "mount=mounted",
                        "umount 后回读仍显示目标被挂载");
            }
            if ("hosts.add".equals(c.type)
                    && (fileExists(runner, c.source) || fileExists(runner, c.source + ".tmp"))
                    && !safeRemoveHostsFile(runner, c.source)) {
                return new RestoreResult(CapabilityReport.FAIL, "mount=unmounted", "mount=unmounted",
                        "已卸载但清理生成的 hosts 文件失败");
            }
            return new RestoreResult(CapabilityReport.RESTORED, "mount=unmounted", "mount=unmounted",
                    "hosts.add".equals(c.type) ? "已卸载并清理生成的 hosts 文件" : "已卸载");
        } catch (Throwable e) {
            return new RestoreResult(CapabilityReport.FAIL, "mount=?", "mount=?",
                    "异常：" + e.getClass().getSimpleName());
        }
    }

    private static RestoreResult restoreHostsTarget(Runner runner, AppliedPack.Snapshot snap) {
        try {
            HostState before = readHostState(runner, HOSTS_TARGET);
            Read mounts = readText(runner, "cat " + quote(MOUNTINFO));
            if (!mounts.ok) {
                return new RestoreResult(CapabilityReport.FAIL, before.text(), before.text(),
                        "读取挂载状态失败：" + mounts.error);
            }
            String mounted = mountRoot(mounts.value, HOSTS_TARGET);
            if (mounted != null) {
                return new RestoreResult(CapabilityReport.WARN, before.text(), before.text(),
                        "警告：目标仍由 " + safeLabel(mounted)
                                + " 挂载，跳过 hosts 字节/权限/上下文还原；不能声称完全还原");
            }
            boolean bytesOk = snap.hostsSha256.equals(before.sha256);
            boolean modeOk = snap.hostsMode.equals(before.mode);
            boolean ownerOk = snap.hostsOwner.equals(before.owner);
            if (bytesOk && modeOk && ownerOk && snap.hostsContext.equals(before.context)) {
                return new RestoreResult(CapabilityReport.SKIPPED, before.text(), before.text(),
                        "已是基线状态（字节/模式/所有者/上下文一致），跳过");
            }
            String err = "";
            HostState cur = before;
            if (!bytesOk || !modeOk || !ownerOk) {
                if (!bytesOk) {
                    if (snap.hostsFile.length() == 0) {
                        return new RestoreResult(CapabilityReport.FAIL, before.text(), before.text(),
                                "缺少 hosts 快照文件，无法还原字节");
                    }
                    if (!runOnce(runner, hostsRestoreScript(snap.hostsFile, HOSTS_TARGET,
                            snap.hostsMode, snap.hostsOwner))) {
                        err = "还原 hosts 字节/权限/所有者失败";
                    }
                } else {
                    if (!modeOk && !runOnce(runner,
                            "chmod " + quote(snap.hostsMode) + " " + quote(HOSTS_TARGET))) {
                        err = "还原 hosts 权限失败";
                    }
                    if (!ownerOk && !runOnce(runner,
                            "chown " + quote(snap.hostsOwner) + " " + quote(HOSTS_TARGET))) {
                        err = appendError(err, "还原 hosts 所有者失败");
                    }
                }
                cur = readHostState(runner, HOSTS_TARGET);
            }
            if (!snap.hostsContext.equals(cur.context)) {
                if (!runOnce(runner,
                        "chcon " + quote(snap.hostsContext) + " " + quote(HOSTS_TARGET))) {
                    err = appendError(err, "还原 hosts SELinux 上下文失败");
                }
                cur = readHostState(runner, HOSTS_TARGET);
            }
            boolean allOk = snap.hostsSha256.equals(cur.sha256) && snap.hostsMode.equals(cur.mode)
                    && snap.hostsOwner.equals(cur.owner) && snap.hostsContext.equals(cur.context);
            if (err.length() > 0) {
                return new RestoreResult(CapabilityReport.FAIL, cur.text(), cur.text(),
                        err + (allOk ? "" : "；当前 " + cur.text() + "，基线 " + hostsBaseline(snap)));
            }
            if (!allOk) {
                return new RestoreResult(CapabilityReport.FAIL, cur.text(), cur.text(),
                        "回读与基线不一致：当前 " + cur.text() + "，基线 " + hostsBaseline(snap));
            }
            return new RestoreResult(CapabilityReport.RESTORED, cur.text(), cur.text(),
                    "已还原 hosts 字节/权限/所有者/上下文（仅还原与基线不同的部分）");
        } catch (Throwable e) {
            return new RestoreResult(CapabilityReport.FAIL, "", "",
                    "异常：" + e.getClass().getSimpleName());
        }
    }

    private static RestoreResult restoreBindSource(Runner runner, AppliedPack.Snapshot snap,
                                                   AppliedPack.BindSnapshot b) {
        try {
            Read mounts = readText(runner, "cat " + quote(MOUNTINFO));
            if (!mounts.ok) {
                return new RestoreResult(CapabilityReport.FAIL, "", "",
                        "读取挂载状态失败：" + mounts.error);
            }
            String mounted = mountRoot(mounts.value, b.target);
            if (mounted != null) {
                return new RestoreResult(CapabilityReport.WARN, "", "",
                        "警告：目标仍由 " + safeLabel(mounted)
                                + " 挂载，跳过 bind 源文件标签/模式还原；不能声称完全还原");
            }
            HostState before = readHostState(runner, b.source);
            String base = "mode=" + b.sourceMode + " ctx=" + b.sourceContext;
            boolean modeOk = b.sourceMode.equals(before.mode);
            boolean ctxOk = b.sourceContext.equals(before.context);
            if (modeOk && ctxOk) {
                return new RestoreResult(CapabilityReport.SKIPPED, before.text(), before.text(),
                        "已是基线状态（源文件模式/标签一致），跳过");
            }
            String err = "";
            HostState cur = before;
            if (!modeOk) {
                if (!runOnce(runner, "chmod " + quote(b.sourceMode) + " " + quote(b.source))) {
                    err = "还原源文件模式失败";
                }
                cur = readHostState(runner, b.source);
            }
            if (!b.sourceContext.equals(cur.context)) {
                if (snap.hostsContext.length() > 0 && !snap.hostsContext.equals(cur.context)) {
                    return new RestoreResult(CapabilityReport.WARN, cur.text(), cur.text(),
                            "警告：源文件 SELinux 标签已被其他来源修改（当前 " + val(cur.context)
                                    + "），未覆盖；基线 " + base + "；不能声称完全还原");
                }
                if (!runOnce(runner,
                        "chcon " + quote(b.sourceContext) + " " + quote(b.source))) {
                    err = appendError(err, "还原源文件 SELinux 标签失败");
                }
                cur = readHostState(runner, b.source);
            }
            boolean allOk = b.sourceMode.equals(cur.mode) && b.sourceContext.equals(cur.context);
            if (err.length() > 0) {
                // SELinux 标签恢复失败属于必须标红告警的残留项，而不是静默成功。
                if (err.contains("标签")) {
                    return new RestoreResult(CapabilityReport.WARN, cur.text(), cur.text(),
                            "警告：" + err + "；当前 " + cur.text() + "，基线 " + base
                                    + "；不能声称完全还原，已写入诊断报告");
                }
                return new RestoreResult(CapabilityReport.FAIL, cur.text(), cur.text(),
                        err + "；当前 " + cur.text() + "，基线 " + base);
            }
            if (!allOk) {
                return new RestoreResult(CapabilityReport.WARN, cur.text(), cur.text(),
                        "警告：源文件模式/标签回读与基线不一致；当前 " + cur.text() + "，基线 "
                                + base + "；不能声称完全还原");
            }
            return new RestoreResult(CapabilityReport.RESTORED, cur.text(), cur.text(),
                    "已还原 bind 源文件模式与 SELinux 标签");
        } catch (Throwable e) {
            return new RestoreResult(CapabilityReport.FAIL, "", "",
                    "异常：" + e.getClass().getSimpleName());
        }
    }

    private static CapabilityReport applyReport(Runner runner, String packId,
                                                List<AppliedPack.Change> all,
                                                AppliedPack.Snapshot snapshot) {
        CapabilityReport report = new CapabilityReport("apply", packId, System.currentTimeMillis());
        HostState hostAfter = null;
        String mountAfter = null;
        for (AppliedPack.Change c : all) {
            if ("hosts.add".equals(c.type) || "mount.bind".equals(c.type)) {
                if (hostAfter == null) {
                    hostAfter = readHostState(runner, HOSTS_TARGET);
                    mountAfter = mountText(runner, HOSTS_TARGET);
                }
                String base = hostBaselineFor(c, snapshot);
                String after = hostAfter.text() + " " + (mountAfter == null ? "mount=?" : mountAfter);
                report.add(PHASE_APPLY, lineFor(c), base, after, CapabilityReport.OK,
                        "已写入并回读（快照已保存）");
            } else if ("prop.set".equals(c.type) || "scheduler.set".equals(c.type)) {
                report.add(PHASE_APPLY, lineFor(c), valueText(c.oldValue), valueText(c.newValue),
                        CapabilityReport.OK, "已写入并回读", safeValueText(c.oldValue),
                        safeValueText(c.newValue));
            } else if ("authorize.package".equals(c.type)) {
                report.add(PHASE_APPLY, lineFor(c), "granted=" + c.oldValue, "granted=true",
                        CapabilityReport.OK, "已授予并回读");
            }
        }
        if (snapshot != null) {
            for (AppliedPack.BindSnapshot b : snapshot.binds) {
                HostState src = readHostState(runner, b.source);
                report.add(PHASE_APPLY, "bind 源 " + safeLabel(b.source),
                        "mode=" + b.sourceMode + " ctx=" + b.sourceContext,
                        "mode=" + val(src.mode) + " ctx=" + val(src.context),
                        CapabilityReport.OK, "源文件标签已设为 hosts 目标上下文（已存原始快照）");
            }
        }
        report.setOk(true);
        return report;
    }

    private static String mountText(Runner runner, String target) {
        try {
            Read mounts = readText(runner, "cat " + quote(MOUNTINFO));
            if (!mounts.ok) return "mount=?";
            String root = mountRoot(mounts.value, target);
            return "mount=" + (root == null ? "unmounted" : "mounted:" + safeLabel(root));
        } catch (Throwable e) {
            return "mount=?";
        }
    }

    private static String hostsBaseline(AppliedPack.Snapshot snap) {
        return "sha256=" + snap.hostsSha256 + " mode=" + snap.hostsMode
                + " owner=" + snap.hostsOwner + " ctx=" + snap.hostsContext;
    }

    private static String hostBaselineFor(AppliedPack.Change c, AppliedPack.Snapshot snap) {
        if (snap != null && snap.hasHosts()) {
            return hostsBaseline(snap) + " mount=unmounted";
        }
        return "sha256=" + val(c == null ? null : c.oldValue) + " mount=unmounted";
    }

    private static String baselineFor(AppliedPack.Change c, AppliedPack.Snapshot snap) {
        if ("prop.set".equals(c.type) || "scheduler.set".equals(c.type)) {
            return valueText(c.oldValue);
        }
        if ("authorize.package".equals(c.type)) return "granted=" + c.oldValue;
        if ("hosts.add".equals(c.type) || "mount.bind".equals(c.type)) {
            return hostBaselineFor(c, snap);
        }
        return "";
    }

    private static String baselineForSafe(AppliedPack.Change c, AppliedPack.Snapshot snap) {
        if ("prop.set".equals(c.type) || "scheduler.set".equals(c.type)) {
            return safeValueText(c.oldValue);
        }
        return baselineFor(c, snap);
    }

    private static String valueText(String v) {
        return "value=" + val(v);
    }

    private static String safeValueText(String v) {
        return "value=" + CapabilityReport.redactValue(v);
    }

    private static String val(String s) {
        return s == null || s.length() == 0 ? "?" : s;
    }

    private static String appendError(String current, String add) {
        if (current == null || current.length() == 0) return add;
        return current + "；" + add;
    }

    // ------------------------------------------------------------ 环境检查

    /** 返回 null 表示当前环境可执行该能力包；否则返回一句通俗原因。 */
    static String availabilityProblem(CapabilityPack pack) {
        return availabilityProblem(pack, rootRunner());
    }

    static String availabilityProblem(CapabilityPack pack, Runner runner) {
        if (pack == null) return "没有选择能力包";
        if (runner == null) return "没有可用的命令执行器";
        if (!rootAvailable(runner)) {
            return "没有可用的 Root（su 或临时 Root），无法执行系统级修改；请先授予 Root。";
        }
        String snapMissing = missingCommands(runner,
                new String[]{"mkdir", "chmod", "chown", "cp", "stat", "ls"});
        if (snapMissing != null) {
            return "缺少 " + snapMissing + " 命令，无法创建/还原执行前快照。";
        }
        if (needsRo(pack) && findResetprop(runner) == null) {
            return "缺少 resetprop 工具（KernelSU / Magisk / APatch 自带），无法修改 ro 只读属性。";
        }
        if (needsAuthorize(pack)) {
            String missing = missingCommands(runner, new String[]{"pm", "dumpsys"});
            if (missing != null) return "缺少 " + missing + " 命令，无法安全授予/回读应用权限。";
            for (CapabilityPack.Action a : pack.actions) {
                if (!"authorize.package".equals(a.type) || !OWN_PACKAGE.equals(a.target)) continue;
                PermissionState st = readPermission(runner, a.target, a.value);
                if (st.installed && st.found) {
                    return "不能通过能力包修改本应用自身已声明的权限（" + safeLabel(a.value)
                            + "）：pm grant/revoke 可能终止本应用进程并打断回滚；请在系统设置中手动处理。";
                }
            }
        }
        if (needsHosts(pack)) {
            String missing = missingCommands(runner,
                    new String[]{"sha256sum", "mount", "umount", "mkdir", "chmod", "chown", "chcon",
                            "cp", "stat", "ls", "mv"});
            if (missing != null) return "缺少 " + missing + " 命令，无法安全挂载/校验/回滚 hosts。";
        }
        return null;
    }

    private static boolean needsRo(CapabilityPack pack) {
        for (CapabilityPack.Action a : pack.actions) {
            if ("prop.set".equals(a.type) && SessionSpoofPolicy.isAllowedProp(a.target)) return true;
        }
        return false;
    }

    private static boolean needsAuthorize(CapabilityPack pack) {
        for (CapabilityPack.Action a : pack.actions) {
            if ("authorize.package".equals(a.type)) return true;
        }
        return false;
    }

    private static boolean needsHosts(CapabilityPack pack) {
        for (CapabilityPack.Action a : pack.actions) {
            if ("hosts.add".equals(a.type) || "mount.bind".equals(a.type)) return true;
        }
        return false;
    }

    private static String missingCommands(Runner runner, String[] needed) {
        List<String> have = commandsAvailable(runner);
        for (String n : needed) if (!have.contains(n)) return n;
        return null;
    }

    private static List<String> commandsAvailable(Runner runner) {
        List<String> out = new ArrayList<String>();
        Result r = runner.run(COMMAND_AVAILABLE_SCRIPT, 8000, false);
        if (r == null || !r.ok()) return out;
        for (String line : r.out.split("\n")) {
            String t = line.trim();
            if (t.length() > 0 && t.length() <= 32) out.add(t);
        }
        return out;
    }

    static String findResetprop(Runner runner) {
        Result r = runner.run(RESETPROP_SCRIPT, 8000, false);
        if (r == null || !r.ok()) return null;
        for (String line : r.out.split("\n")) {
            String p = line.trim();
            if (p.length() == 0 || p.length() > 160) continue;
            if (!SAFE_PATH.matcher(p).matches() || p.contains("..")) continue;
            if (!p.endsWith("/resetprop")) continue;
            boolean known = false;
            for (String c : RESETPROP_CANDIDATES) if (c.equals(p)) known = true;
            // command -v 的 PATH 查找结果也接受，但必须是普通绝对路径且文件名为 resetprop。
            if (known || p.startsWith("/data/adb/") || p.startsWith("/system/")) return p;
        }
        return null;
    }

    private static boolean rootAvailable(Runner runner) {
        Result r;
        try {
            r = runner.run("id", 12000, false);
        } catch (Throwable e) {
            return false;
        }
        return r != null && !r.timedOut && r.code == 0 && r.out.contains("uid=0");
    }

    // ------------------------------------------------------------ 命令构造（固定模板）

    static String hostsPath(String packId) {
        return CAPABILITY_ROOT + packId + "/hosts";
    }

    /** 生成合并文件：原 /system/etc/hosts + 所有 hosts.add 条目；root 拥有、0644。 */
    static String hostsScript(String packId, List<String> entries) {
        String dir = CAPABILITY_ROOT + packId;
        String file = hostsPath(packId);
        String tmp = file + ".tmp";
        StringBuilder sb = new StringBuilder();
        sb.append("set -e\n");
        sb.append("umask 077\n");
        sb.append("mkdir -p ").append(quote(dir)).append("\n");
        sb.append("{ cat ").append(quote(HOSTS_TARGET)).append("; printf '\\n'; printf '%s\\n'");
        for (String e : entries) {
            if (e != null && SAFE_ENTRY.matcher(e).matches()) sb.append(" ").append(quote(e));
        }
        sb.append("; } > ").append(quote(tmp)).append("\n");
        sb.append("chmod 644 ").append(quote(tmp)).append("\n");
        sb.append("chown 0:0 ").append(quote(tmp)).append("\n");
        sb.append(contextScript(tmp)).append("\n");
        sb.append("mv -f ").append(quote(tmp)).append(" ").append(quote(file)).append("\n");
        return sb.toString();
    }

    /** 把文件标签设为 /system/etc/hosts 当前标签；否则 bind 后应用可能因 adb_data_file 标签读不到。 */
    private static String contextScript(String path) {
        return "CTX=$(ls -Z " + quote(HOSTS_TARGET) + " 2>/dev/null | awk '{print $1}'); "
                + "[ -n \"$CTX\" ] || exit 4; chcon \"$CTX\" " + quote(path);
    }

    private static boolean relabelMountSource(Runner runner, String source) {
        if (runner == null || source == null) return false;
        try {
            Result r = runner.run(contextScript(source), 8000, true);
            return r != null && !r.timedOut && r.code == 0;
        } catch (Throwable e) {
            return false;
        }
    }

    static String bindScript(String source, String target) {
        return "mount --bind " + quote(source) + " " + quote(target);
    }

    static String umountScript(String target) {
        return "umount " + quote(target);
    }

    static String resetpropScript(String resetprop, String key, String value) {
        return quote(resetprop) + " -n " + quote(key) + " " + quote(value);
    }

    // ------------------------------------------------------------ 纯 Java 辅助（便于单测）

    /**
     * hosts 合并纯逻辑：原内容（必要时补一个换行）后追加所有注入条目。
     * 不读取设备；实际生成文件由固定 shell 模板完成。条目必须已通过 hosts 白名单。
     */
    static String mergeHosts(String original, List<String> entries) {
        String base = original == null ? "" : original;
        StringBuilder sb = new StringBuilder(base);
        if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '\n') sb.append('\n');
        if (entries != null) {
            for (String e : entries) {
                if (e == null || !SAFE_ENTRY.matcher(e).matches()) continue;
                sb.append(e).append('\n');
            }
        }
        return sb.toString();
    }

    /** 从 /proc/self/mountinfo 取指定挂载点的 root 字段（第 5 列）；不存在返回 null。 */
    static String mountRoot(String mountinfo, String target) {
        if (mountinfo == null || target == null) return null;
        String found = null;
        String[] lines = mountinfo.split("\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.length() == 0) continue;
            String[] parts = line.split(" ");
            if (parts.length < 5) continue;
            if (target.equals(unescapeMount(parts[4]))) found = unescapeMount(parts[3]);
        }
        return found;
    }

    /** bind mount 的 mountinfo root 是源文件相对其文件系统根的路径；这里只接受本包 /data 下的 source。 */
    static boolean sourceMatchesRoot(String root, String source) {
        if (root == null || source == null) return false;
        if (root.equals(source)) return true;
        if (source.startsWith("/data/")) {
            return root.equals(source.substring("/data".length()));
        }
        return false;
    }

    private static boolean contentMatches(Runner runner, AppliedPack.Change c) {
        if (runner == null || c == null) return false;
        String hash = fileHash(runner, c.target);
        return hash != null && hash.equals(c.newValue);
    }

    static String mountedSource(String mounts, String target) {
        if (mounts == null || target == null) return null;
        String found = null;
        String[] lines = mounts.split("\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.length() == 0) continue;
            String[] parts = line.split("\\s+");
            if (parts.length < 2) continue;
            if (target.equals(unescapeMount(parts[1]))) found = unescapeMount(parts[0]);
        }
        return found;
    }

    private static String unescapeMount(String s) {
        return s.replace("\\040", " ");
    }

    /** 授权状态在 pm grant/revoke 后可能短暂滞后；最多重读 3 次，避免把成功误报为失败。 */
    private static PermissionState readPermissionSettled(Runner runner, String pkg, String permission,
                                                         boolean wantGranted) {
        PermissionState st = readPermission(runner, pkg, permission);
        for (int i = 0; i < 2; i++) {
            if (st.installed && st.found && st.granted == wantGranted) return st;
            try { Thread.sleep(180L); } catch (InterruptedException ignored) {}
            st = readPermission(runner, pkg, permission);
        }
        return st;
    }

    /** 解析 dumpsys package 输出：是否安装、权限条目是否存在、granted 状态。 */
    static PermissionState parsePermissionState(String dumpsys, String pkg, String permission) {
        if (dumpsys == null || pkg == null || permission == null) {
            return new PermissionState(false, false, false);
        }
        boolean installed = dumpsys.contains("Package [" + pkg + "]");
        if (!installed) return new PermissionState(false, false, false);
        boolean found = false;
        boolean granted = false;
        String[] lines = dumpsys.split("\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (!line.startsWith(permission + ":")) continue;
            Matcher m = Pattern.compile("\\bgranted=(true|false)").matcher(line);
            if (!m.find()) continue;
            found = true;
            if ("true".equals(m.group(1))) granted = true;
        }
        return new PermissionState(true, found, granted);
    }

    /** 校验动作是否仍在执行器白名单内（不依赖 CapabilityPack 的解析状态）。 */
    static boolean validAction(CapabilityPack.Action a) {
        if (a == null || a.type == null) return false;
        if ("prop.set".equals(a.type)) {
            if (DEBUG_PROP.matcher(a.target).matches()) return PROP_VALUE.matcher(a.value).matches();
            return SessionSpoofPolicy.isAllowedProp(a.target)
                    && a.value.equals(a.value.trim())
                    && SessionSpoofPolicy.validValue(a.target, a.value);
        }
        if ("scheduler.set".equals(a.type)) return validNewScheduler(a);
        if ("hosts.add".equals(a.type)) {
            return a.target != null && a.value != null
                    && a.target.matches("^(?:25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])"
                    + "(?:\\.(?:25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])){3}$")
                    && a.value.matches("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"
                    + "(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$")
                    && a.value.length() <= 253;
        }
        if ("mount.bind".equals(a.type)) {
            return AppliedPack.validCapabilityPath(a.extra, packIdOf(a.extra), false)
                    && HOSTS_TARGET.equals(a.target);
        }
        if ("authorize.package".equals(a.type)) {
            return a.target.matches("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
                    && a.target.length() <= 127
                    && a.value.matches("^android\\.permission\\.[A-Z][A-Z0-9_]{1,79}$");
        }
        return false;
    }

    /** 从 /data/adb/capability/&lt;packId&gt;/... 提取 packId，用于 AppliedPack 路径校验。 */
    private static String packIdOf(String source) {
        if (source == null || !source.startsWith(CAPABILITY_ROOT)) return "";
        String rest = source.substring(CAPABILITY_ROOT.length());
        int slash = rest.indexOf('/');
        return slash <= 0 ? "" : rest.substring(0, slash);
    }

    private static boolean validNewProp(CapabilityPack.Action a) {
        if (DEBUG_PROP.matcher(a.target).matches()) return PROP_VALUE.matcher(a.value).matches();
        return SessionSpoofPolicy.isAllowedProp(a.target)
                && a.value.equals(a.value.trim())
                && SessionSpoofPolicy.validValue(a.target, a.value);
    }

    private static boolean validNewScheduler(CapabilityPack.Action a) {
        if (!SCHED.matcher(a.target).matches() || a.value == null || a.value.length() > 32) {
            return false;
        }
        if (a.target.endsWith("/scaling_governor")) return GOV_VALUE.matcher(a.value).matches();
        return NUM_VALUE.matcher(a.value).matches();
    }

    private static boolean restorableValue(String s) {
        if (s == null || s.length() > MAX_VALUE) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7f) return false;
        }
        return true;
    }

    // ------------------------------------------------------------ 读写实现

    private static Read readProp(Runner runner, String key) {
        return readText(runner, "getprop " + quote(key));
    }

    private static Read readText(Runner runner, String cmd) {
        Result r;
        try {
            r = runner.run(cmd, 8000, false);
        } catch (Throwable e) {
            return Read.fail(e.getClass().getSimpleName());
        }
        if (r == null) return Read.fail("没有返回结果");
        if (r.timedOut) return Read.fail("超时");
        if (r.code != 0) return Read.fail("退出码 " + r.code);
        String v = r.out == null ? "" : r.out;
        while (v.endsWith("\n") || v.endsWith("\r")) v = v.substring(0, v.length() - 1);
        return Read.ok(v);
    }

    private static String fileHash(Runner runner, String path) {
        Result r;
        try {
            r = runner.run("sha256sum " + quote(path) + " 2>/dev/null", 8000, false);
        } catch (Throwable e) {
            return null;
        }
        if (r == null || !r.ok() || r.timedOut) return null;
        String out = r.out.trim();
        if (out.length() < 64) return null;
        String hash = out.substring(0, 64);
        return HASH64.matcher(hash).matches() ? hash : null;
    }

    private static boolean sourceExists(Runner runner, String source) {
        if (source == null) return false;
        Result r;
        try {
            r = runner.run("if [ -f " + quote(source) + " ] && [ ! -L " + quote(source)
                    + " ]; then echo ok; fi", 8000, false);
        } catch (Throwable e) {
            return false;
        }
        return r != null && r.ok() && "ok".equals(r.out.trim());
    }

    private static boolean writeProp(Runner runner, String key, String value, String resetprop) {
        if (!restorableValue(value)) return false;
        String cmd;
        if (resetprop != null) {
            if (!SessionSpoofPolicy.isAllowedProp(key)) return false;
            if (!SAFE_PATH.matcher(resetprop).matches() || resetprop.contains("..")) return false;
            cmd = resetpropScript(resetprop, key, value);
        } else {
            if (!DEBUG_PROP.matcher(key).matches()) return false;
            cmd = "setprop " + quote(key) + " " + quote(value);
        }
        try {
            Result r = runner.run(cmd, 8000, true);
            return r != null && !r.timedOut && r.code == 0;
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean writeScheduler(Runner runner, String path, String value) {
        if (!SCHED.matcher(path).matches() || !restorableValue(value)) return false;
        try {
            Result r = runner.run("echo " + quote(value) + " > " + quote(path), 8000, true);
            return r != null && !r.timedOut && r.code == 0;
        } catch (Throwable e) {
            return false;
        }
    }

    private static PermissionState readPermission(Runner runner, String pkg, String permission) {
        Result r;
        try {
            r = runner.run("dumpsys package " + quote(pkg), 12000, false);
        } catch (Throwable e) {
            return new PermissionState(false, false, false);
        }
        if (r == null || r.timedOut || r.code != 0) {
            return new PermissionState(false, false, false);
        }
        return parsePermissionState(r.out, pkg, permission);
    }

    private static boolean pmGrant(Runner runner, String pkg, String permission) {
        try {
            Result r = runner.run("pm grant " + quote(pkg) + " " + quote(permission), 12000, true);
            return r != null && !r.timedOut && r.code == 0;
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean pmRevoke(Runner runner, String pkg, String permission) {
        try {
            Result r = runner.run("pm revoke " + quote(pkg) + " " + quote(permission), 12000, true);
            return r != null && !r.timedOut && r.code == 0;
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean bindMount(Runner runner, String source, String target) {
        if (!HOSTS_TARGET.equals(target)) return false;
        try {
            Result r = runner.run(bindScript(source, target), 12000, true);
            return r != null && !r.timedOut && r.code == 0;
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean umount(Runner runner, String target) {
        try {
            Result r = runner.run(umountScript(target), 12000, true);
            return r != null && !r.timedOut && r.code == 0;
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean runOnce(Runner runner, String script) {
        try {
            Result r = runner.run(script, 12000, true);
            return r != null && r.ok();
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean fileExists(Runner runner, String path) {
        if (path == null || path.length() == 0) return false;
        try {
            Result r = runner.run("if [ -f " + quote(path) + " ]; then echo ok; fi", 8000, false);
            return r != null && r.ok() && "ok".equals(r.out.trim());
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean safeRemoveHostsFile(Runner runner, String source) {
        if (source == null || !source.startsWith(CAPABILITY_ROOT) || !SAFE_PATH.matcher(source).matches()
                || source.contains("..") || !source.endsWith("/hosts")) return false;
        try {
            Result r = runner.run("rm -f " + quote(source) + " " + quote(source + ".tmp"), 8000, true);
            return r != null && !r.timedOut && r.code == 0;
        } catch (Throwable e) {
            return false;
        }
    }

    private static String lineFor(AppliedPack.Change c) {
        if ("prop.set".equals(c.type)) return "属性 " + safeLabel(c.target);
        if ("scheduler.set".equals(c.type)) return "调度节点 " + safeLabel(c.target);
        if ("hosts.add".equals(c.type)) return "hosts 挂载 " + HOSTS_TARGET;
        if ("mount.bind".equals(c.type)) return "bind 挂载 " + HOSTS_TARGET;
        if ("authorize.package".equals(c.type)) {
            return "授权 " + safeLabel(c.target) + "（" + safeLabel(c.source) + "）";
        }
        return "未知项";
    }

    private static String describe(List<AppliedPack.Change> changes) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < changes.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append("· ").append(lineFor(changes.get(i)));
        }
        return sb.toString();
    }

    private static String safeLabel(String s) {
        if (s == null) return "";
        int limit = Math.min(s.length(), 80);
        StringBuilder b = new StringBuilder(limit);
        for (int i = 0; i < limit; i++) {
            char c = s.charAt(i);
            b.append(c < 0x20 || c == 0x7f ? '?' : c);
        }
        return b.toString();
    }

    /**
     * 只接收已通过白名单的字段；仍然对所有 shell 参数做单引号转义，防止未来调用点
     * 变化时出现命令拼接。单引号内部的换行/美元/反引号不会被执行。
     */
    static String quote(String s) {
        if (s == null) s = "";
        return "'" + s.replace("'", "'\\''") + "'";
    }

    static String bootId() {
        FileInputStream in = null;
        try {
            in = new FileInputStream("/proc/sys/kernel/random/boot_id");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[128];
            int n;
            while ((n = in.read(buf)) > 0 && out.size() < 256) out.write(buf, 0, n);
            return new String(out.toByteArray(), "UTF-8").trim();
        } catch (Throwable e) {
            return "";
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static Outcome fail(String message) {
        CapabilityReport r = new CapabilityReport("apply", "", System.currentTimeMillis());
        r.add("预检", "preflight", "", "", CapabilityReport.FAIL, message);
        r.setOk(false);
        return new Outcome(false, message, null, false, null, r);
    }

    private static Outcome failRollback(String message) {
        CapabilityReport r = new CapabilityReport("rollback", "", System.currentTimeMillis());
        r.add("预检", "preflight", "", "", CapabilityReport.FAIL, message);
        r.setOk(false);
        return new Outcome(false, message, null, false, null, r);
    }
}
