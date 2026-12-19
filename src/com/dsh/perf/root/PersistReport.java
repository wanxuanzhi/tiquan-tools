package com.dsh.perf.root;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * v0.31 持久化路线的步骤级推演报告（纯 JVM、只读、可导出）。
 *
 * <p>本类只把 {@link PersistRoute.Result}、{@link PersistDryRun.Result} 与外部只读
 * {@link PersistDryRun.Facts} 组装成结构化报告，并渲染为 Markdown / JSON。它不执行任何
 * 命令、不读写文件、不联网；导出由调用方（Activity）完成。报告始终声明
 * “仅推演，不执行，未真机验证”。</p>
 *
 * <p>隐私：报告不包含 boot_id 原值、通道探测 detail、已安装模块列表内容，也不包含
 * 其它设备标识；boot_id 统一替换为 {@link #BOOT_ID_PLACEHOLDER}。</p>
 */
public final class PersistReport {
    public static final int REPORT_FORMAT = 1;
    public static final String KIND = "persist-dry-run-report";
    public static final String DISCLAIMER = "仅推演，不执行，未真机验证";
    public static final String BOOT_ID_PLACEHOLDER = "<boot_id>";
    public static final String NO_EXECUTOR_NOTE =
            "本版没有真实持久化执行器：报告只描述声明与外部只读 Facts，不执行任何 shell、挂载、写文件或联网操作。";

    private static final Pattern SAFE_ID =
            Pattern.compile("^[a-z0-9](?:[a-z0-9._-]{0,62}[a-z0-9])?$");
    private static final Pattern SAFE_TIMESTAMP = Pattern.compile("^[0-9]{8}-[0-9]{6}$");
    /** 报告派生文本中的连续十六进制串（boot_id 前缀/截断更可能以这种形式出现）。 */
    private static final Pattern HEX_RUN =
            Pattern.compile("(?i)(?<![0-9a-f])[0-9a-f]{8,64}(?![0-9a-f])");

    private PersistReport() {}

    // ------------------------------------------------------------------
    // 报告结构
    // ------------------------------------------------------------------

    public static final class Meta {
        public final String id;
        public final int version;
        public final String titleZh;
        public final String titleEn;
        public final String summary;
        public final String scope;
        public final String carrier;
        public final String evidenceLevel;
        public final String risk;
        public final boolean requiresRoot;
        public final boolean requiresReboot;
        public final String rawSha256;
        public final String canonicalSha256;
        public final String signatureStatus;
        public final boolean signatureVerified;
        public final String signatureAlg;
        public final String signatureKeyId;

        Meta(PersistRoute.Route route, PersistRoute.Result pr) {
            id = route.id;
            version = route.version;
            titleZh = route.titleZh;
            titleEn = route.titleEn;
            summary = route.summary;
            scope = route.scope == null ? "" : route.scope.name();
            carrier = route.carrier == null ? "" : route.carrier.name();
            evidenceLevel = route.evidenceLevel == null ? "" : route.evidenceLevel.name();
            risk = route.risk == null ? "" : route.risk.name();
            requiresRoot = route.requiresRoot;
            requiresReboot = route.requiresReboot;
            rawSha256 = pr.rawSha256 == null ? "" : pr.rawSha256;
            canonicalSha256 = pr.canonicalSha256 == null ? "" : pr.canonicalSha256;
            signatureStatus = pr.signatureStatus == null ? PersistRoute.SIG_UNKNOWN
                    : pr.signatureStatus;
            signatureVerified = pr.signed();
            signatureAlg = route.signature == null ? "" : route.signature.alg;
            signatureKeyId = route.signature == null ? "" : route.signature.keyId;
        }
    }

    public static final class SourceInfo {
        public final String repo;
        public final String ref;
        public final String sha256;
        public final String license;

        SourceInfo(PersistRoute.Source s) {
            repo = s.repo == null ? "" : s.repo;
            ref = s.ref == null ? "" : s.ref;
            sha256 = s.sha256 == null ? "" : s.sha256;
            license = s.license == null ? "" : s.license;
        }
    }

    public static final class Condition {
        public final int index;
        public final String type;
        public final String arg;
        public final String detail;
        public final PersistDryRun.Status status;
        public final String reason;
        public final String hint;

        Condition(int index, String type, String arg, String detail,
                  PersistDryRun.Status status, String reason, String hint) {
            this.index = index;
            this.type = type == null ? "" : type;
            this.arg = arg == null ? "" : arg;
            this.detail = detail == null ? "" : detail;
            this.status = status == null ? PersistDryRun.Status.WAIT : status;
            this.reason = reason == null ? "" : reason;
            this.hint = hint == null ? "" : hint;
        }
    }

    public static final class StepReport {
        public final int index;
        public final String adapter;
        public final String label;
        public final String note;
        /** 白名单语义说明：该步预计会做什么（仅报告，不执行）。 */
        public final String plannedAction;
        public final PersistDryRun.Status status;
        /** 若该步失败，预计的恢复动作（仅报告，不执行）。 */
        public final String failureRecovery;

        StepReport(int index, String adapter, String label, String note,
                   String plannedAction, PersistDryRun.Status status, String failureRecovery) {
            this.index = index;
            this.adapter = adapter == null ? "" : adapter;
            this.label = label == null ? "" : label;
            this.note = note == null ? "" : note;
            this.plannedAction = plannedAction == null ? "" : plannedAction;
            this.status = status == null ? PersistDryRun.Status.SIM : status;
            this.failureRecovery = failureRecovery == null ? "" : failureRecovery;
        }
    }

    public static final class SnapshotItem {
        public final int index;
        public final String item;

        SnapshotItem(int index, String item) {
            this.index = index;
            this.item = item == null ? "" : item;
        }
    }

    public static final class RollbackItem {
        public final int index;
        public final String adapter;
        public final String label;
        public final String note;

        RollbackItem(int index, PersistRoute.Step step) {
            this.index = index;
            this.adapter = step.adapter == null ? "" : step.adapter;
            this.label = step.label == null ? "" : step.label;
            this.note = step.note == null ? "" : step.note;
        }
    }

    public static final class Fact {
        public final String key;
        public final String label;
        public final String value;

        Fact(String key, String label, String value) {
            this.key = key == null ? "" : key;
            this.label = label == null ? "" : label;
            this.value = value == null ? "" : value;
        }
    }

    public static final class Report {
        public final String generatedAt;
        public final Meta route;
        public final List<SourceInfo> sources;
        public final String summary;
        public final boolean blocked;
        public final boolean waiting;
        public final int passCount;
        public final int failCount;
        public final int waitCount;
        public final int simCount;
        public final String riskLevel;
        public final String riskNote;
        public final List<String> declarations;
        public final List<String> notes;
        public final List<Condition> preconditions;
        public final List<StepReport> steps;
        public final List<SnapshotItem> snapshot;
        public final List<RollbackItem> rollback;
        public final List<Fact> facts;
        public final String restartImpact;
        public final String processExitImpact;

        Report(String generatedAt, Meta route, List<SourceInfo> sources, String summary,
               boolean blocked, boolean waiting, int passCount, int failCount, int waitCount,
               int simCount, String riskLevel, String riskNote, List<String> declarations,
               List<String> notes, List<Condition> preconditions, List<StepReport> steps,
               List<SnapshotItem> snapshot, List<RollbackItem> rollback, List<Fact> facts,
               String restartImpact, String processExitImpact) {
            this.generatedAt = generatedAt;
            this.route = route;
            this.sources = sources;
            this.summary = summary;
            this.blocked = blocked;
            this.waiting = waiting;
            this.passCount = passCount;
            this.failCount = failCount;
            this.waitCount = waitCount;
            this.simCount = simCount;
            this.riskLevel = riskLevel;
            this.riskNote = riskNote;
            this.declarations = declarations;
            this.notes = notes;
            this.preconditions = preconditions;
            this.steps = steps;
            this.snapshot = snapshot;
            this.rollback = rollback;
            this.facts = facts;
            this.restartImpact = restartImpact;
            this.processExitImpact = processExitImpact;
        }
    }

    // ------------------------------------------------------------------
    // 构建
    // ------------------------------------------------------------------

    /**
     * 生成报告；路线无效或 Dry-Run 结果为空时返回 {@code null}。
     */
    public static Report build(PersistRoute.Result pr, PersistDryRun.Result dr,
                               PersistDryRun.Facts facts, long generatedAtMillis) {
        if (pr == null || pr.route == null || dr == null) return null;
        PersistRoute.Route route = pr.route;
        PersistDryRun.Facts f = facts == null ? new PersistDryRun.Facts() : facts;

        Meta meta = new Meta(route, pr);
        List<SourceInfo> sources = new ArrayList<SourceInfo>();
        for (PersistRoute.Source s : route.sources) sources.add(new SourceInfo(s));

        List<Condition> conditions = buildConditions(route, dr, f);
        List<StepReport> steps = buildSteps(route, dr, f);
        List<SnapshotItem> snapshot = new ArrayList<SnapshotItem>();
        int si = 1;
        for (String s : route.snapshot) {
            snapshot.add(new SnapshotItem(si++, scrubRoute(s, f.bootId)));
        }
        List<RollbackItem> rollback = new ArrayList<RollbackItem>();
        int ri = 1;
        for (PersistRoute.Step s : route.rollback) rollback.add(new RollbackItem(ri++, s));

        List<Fact> factList = buildFacts(f);
        List<String> notes = new ArrayList<String>();
        for (String n : dr.notes) notes.add(scrubDerived(n, f.bootId, false, ""));

        return new Report(
                formatTime(generatedAtMillis),
                meta,
                sources,
                scrubRoute(dr.summary, f.bootId),
                dr.blocked,
                dr.waiting,
                dr.passCount,
                dr.failCount,
                dr.waitCount,
                dr.simCount,
                meta.risk,
                riskNote(route.risk),
                buildDeclarations(route, dr, f),
                notes,
                conditions,
                steps,
                snapshot,
                rollback,
                factList,
                restartImpact(route),
                processExitImpact());
    }

    private static List<Condition> buildConditions(PersistRoute.Route route,
                                                   PersistDryRun.Result dr,
                                                   PersistDryRun.Facts f) {
        List<PersistDryRun.Item> conditionItems = new ArrayList<PersistDryRun.Item>();
        for (PersistDryRun.Item it : dr.items) {
            if ("条件".equals(it.group)) conditionItems.add(it);
        }
        List<Condition> out = new ArrayList<Condition>();
        int index = 1;
        for (int i = 0; i < route.preconditions.size(); i++) {
            PersistRoute.Precondition p = route.preconditions.get(i);
            PersistDryRun.Item it = i < conditionItems.size() ? conditionItems.get(i) : null;
            boolean bootArgRestricted = "BOOT_ID_MATCH".equals(p.type)
                    && p.arg != null && !"ANY".equalsIgnoreCase(p.arg);
            String bootArg = bootArgRestricted ? p.arg : "";
            String arg = bootArgRestricted ? BOOT_ID_PLACEHOLDER : p.arg;
            String detail = replaceLiteral(scrubRoute(p.detail, f.bootId), bootArg);
            String reason = it == null ? "Dry-Run 未返回该条件的结果。"
                    : scrubDerived(it.reason, f.bootId, "CHANNEL_AVAILABLE".equals(p.type),
                    bootArg);
            String hint = it == null ? "重新运行 Dry-Run 后再导出报告。"
                    : scrubDerived(it.hint, f.bootId, false, bootArg);
            PersistDryRun.Status status =
                    it == null ? PersistDryRun.Status.WAIT : it.status;
            out.add(new Condition(index++, p.type, arg, detail, status, reason, hint));
        }
        return out;
    }

    private static List<StepReport> buildSteps(PersistRoute.Route route, PersistDryRun.Result dr,
                                               PersistDryRun.Facts f) {
        List<PersistDryRun.Item> stepItems = new ArrayList<PersistDryRun.Item>();
        for (PersistDryRun.Item it : dr.items) {
            if ("步骤".equals(it.group)) stepItems.add(it);
        }
        List<StepReport> out = new ArrayList<StepReport>();
        int index = 1;
        for (int i = 0; i < route.steps.size(); i++) {
            PersistRoute.Step step = route.steps.get(i);
            PersistDryRun.Item it = i < stepItems.size() ? stepItems.get(i) : null;
            PersistDryRun.Status status =
                    it == null ? PersistDryRun.Status.SIM : it.status;
            out.add(new StepReport(
                    index++,
                    step.adapter,
                    scrubRoute(step.label, f.bootId),
                    scrubRoute(step.note, f.bootId),
                    plannedAction(step.adapter),
                    status,
                    failureRecovery(step.adapter, route)));
        }
        return out;
    }

    /** 白名单适配器语义：报告里只描述“预计会做什么”，绝不执行。 */
    public static String plannedAction(String adapter) {
        String a = adapter == null ? "" : adapter;
        if ("CHANNEL_PROBE".equals(a)) {
            return "只读探测 ROOTD/SHIZUKU_SU/DIRECT_SU/SHIZUKU_SHELL 通道可用性；"
                    + "白名单语义：仅允许固定探测，不接受任意命令。";
        }
        if ("BOOT_STATE_READ".equals(a)) {
            return "只读读取 boot_id 与启动状态；报告只保留是否匹配的结果，不导出 boot_id 原值。";
        }
        if ("MODULE_LIST_READ".equals(a)) {
            return "只读列出 /data/adb/modules 目录；报告不包含已安装模块列表内容。";
        }
        if ("MODULE_PROBE_READ".equals(a)) {
            return "只读读取目标模块的声明信息；不修改模块目录。";
        }
        if ("SELINUX_SNAPSHOT_READ".equals(a)) {
            return "只读记录 SELinux 状态与策略版本作为快照基线。";
        }
        if ("CURRENT_BOOT_VERIFY".equals(a)) {
            return "只读回读本次开机的 Root 状态与证据；不写入任何状态。";
        }
        if ("CAPABILITY_APPLY".equals(a)) {
            return "按路线声明的白名单能力表应用变更（当前没有执行器，本版不实现任何变更）。";
        }
        if ("CAPABILITY_ROLLBACK".equals(a)) {
            return "按路线声明的白名单能力表回滚变更（当前没有执行器，本版不实现任何回滚）。";
        }
        return "未知适配器：不属于白名单，预计不会执行。";
    }

    private static String failureRecovery(String adapter, PersistRoute.Route route) {
        String rb = rollbackSummary(route);
        if ("CAPABILITY_APPLY".equals(adapter)) {
            return "停止后续步骤；预计恢复动作 = 按路线 rollback 逐项回滚" + rb
                    + "（仅声明，不执行）。";
        }
        if ("CAPABILITY_ROLLBACK".equals(adapter)) {
            return "停止回滚并保留现场状态；依据 monitor 与快照人工核对，不自动重试"
                    + "（仅声明，不执行）。";
        }
        if ("CURRENT_BOOT_VERIFY".equals(adapter)) {
            return "视为验证未通过；预计恢复动作 = 按路线 rollback 逐项回滚" + rb
                    + "，并重新读取快照核对（仅声明，不执行）。";
        }
        return "只读步骤失败：停止后续步骤，不产生需要回滚的状态；已读取的快照保留在报告中供核对。";
    }

    private static String rollbackSummary(PersistRoute.Route route) {
        if (route.rollback.isEmpty()) return "（rollback 为空，路线未声明预计恢复点）";
        PersistRoute.Step first = route.rollback.get(0);
        return "（共 " + route.rollback.size() + " 项，首项 " + first.adapter + "：" + first.label + "）";
    }

    private static List<Fact> buildFacts(PersistDryRun.Facts f) {
        List<Fact> out = new ArrayList<Fact>();
        out.add(new Fact("bootId", "boot_id", BOOT_ID_PLACEHOLDER + "（已脱敏）"));
        out.add(new Fact("kernelVersion", "内核版本", orUnknown(f.kernelRelease)));
        out.add(new Fact("kmi", "KMI", orUnknown(f.kmi)));
        out.add(new Fact("patchState", "补丁状态", orUnknown(f.patchState)));
        out.add(new Fact("soc", "SoC", orUnknown(f.soc)));
        out.add(new Fact("bootloader", "Bootloader 状态", orUnknown(f.blState)));
        out.add(new Fact("gki", "GKI", orUnknown(f.gki)));
        out.add(new Fact("bootGuard", "Boot Guard 状态", orUnknown(f.bootGuardState)));

        StringBuilder channels = new StringBuilder();
        String[] order = {"ROOTD", "SHIZUKU_SU", "DIRECT_SU", "SHIZUKU_SHELL"};
        for (String ch : order) {
            if (channels.length() > 0) channels.append(" · ");
            String st = f.channelStatus == null ? null : f.channelStatus.get(ch);
            channels.append(ch).append('=').append(st == null ? "UNKNOWN" : st);
        }
        // 注意：只导出通道可用性，不导出通道探测 detail（可能含设备标识/路径）。
        out.add(new Fact("channels", "通道可用性（仅状态）", channels.toString()));

        if (!f.modulesReadable) {
            out.add(new Fact("modules", "/data/adb/modules",
                    "不可读（按未知处理；不导出模块列表）"));
        } else {
            out.add(new Fact("modules", "/data/adb/modules",
                    "可读；共 " + f.modules.size() + " 个目录（不导出模块列表内容）"));
        }
        return out;
    }

    private static String orUnknown(String s) {
        if (s == null) return "UNKNOWN";
        String t = s.trim();
        if (t.length() == 0 || "未知".equals(t)) return "UNKNOWN";
        return t;
    }

    private static String riskNote(PersistRoute.Risk risk) {
        String head;
        if (risk == PersistRoute.Risk.LOW) {
            head = "低：路线以只读检查或本次开机内可逆操作为主，仍需完整快照与恢复点。";
        } else if (risk == PersistRoute.Risk.MEDIUM) {
            head = "中：可能修改系统状态，需要完整快照与可验证的恢复点。";
        } else if (risk == PersistRoute.Risk.HIGH) {
            head = "高：涉及内核/安全边界或跨重启持久化，失败可能导致 bootloop 或安全状态变化。";
        } else if (risk == PersistRoute.Risk.CRITICAL) {
            head = "极高：涉及系统分区、系统 UID 或启动链，失败可能导致无法启动或数据损坏。";
        } else {
            head = "未知：路线未声明可识别的风险等级。";
        }
        return head + " 当前没有真实载体/执行器，实际风险未经真机验证。";
    }

    private static List<String> buildDeclarations(PersistRoute.Route route,
                                                  PersistDryRun.Result dr,
                                                  PersistDryRun.Facts f) {
        List<String> out = new ArrayList<String>();
        out.add("仅推演：本报告由契约级 Dry-Run 生成，只读取路线声明与外部只读 Facts，"
                + "不执行任何 shell、挂载、写文件或联网操作。");
        out.add("未真机验证：本版没有真实持久化载体、执行器或可信实测路线，"
                + "所有路线均为模板/契约，不能声明 VERIFIED。");
        if (route.evidenceLevel == PersistRoute.EvidenceLevel.TEMPLATE) {
            out.add("模板声明：evidenceLevel=TEMPLATE，仅表示来源为模板，不代表真机验证。");
        } else if (route.evidenceLevel == PersistRoute.EvidenceLevel.DOCUMENTED) {
            out.add("文档声明：evidenceLevel=DOCUMENTED，仅有文档来源，不代表真机验证。");
        } else if (route.evidenceLevel == PersistRoute.EvidenceLevel.BLOCKED) {
            out.add("阻塞声明：evidenceLevel=BLOCKED，路线已知缺失载体或实现，不能视为可执行路线。");
        }
        if (route.scope == PersistRoute.Scope.COLD_BOOT) {
            out.add("冷启动阻塞：" + PersistDryRun.COLD_BOOT_REASON);
        }
        if (route.carrier == PersistRoute.Carrier.NONE) {
            out.add("载体声明：carrier=NONE，路线没有持久化载体。");
        }
        if (dr.blocked) {
            out.add("推演结论：存在阻断项，不能执行；需先消除阻断并重新演练。");
        } else if (dr.waiting) {
            out.add("推演结论：存在 WAIT 项，WAIT 不算通过，不能视为可执行。");
        } else {
            out.add("推演结论：声明的条件全部通过，但仍仅模拟，本版没有执行器。");
        }
        if (route.signed()) {
            out.add("签名声明：路线带签名对象，验签结果见“签名状态/验签结果”；"
                    + "签名通过只证明 canonical 内容与固定公钥一致，不证明路线安全或真机可用。");
        } else {
            out.add("签名声明：路线无签名，仅模板/契约，不能作为可信来源。");
        }
        out.add("脱敏声明：报告不包含 boot_id 原值、通道探测 detail、已安装模块列表内容"
                + "或其它设备标识；boot_id 统一替换为 " + BOOT_ID_PLACEHOLDER + "。");
        out.add("导出声明：报告由用户手动导出到应用外部文件目录，不自动发送、不联网。");
        return out;
    }

    private static String restartImpact(PersistRoute.Route route) {
        if (route.scope == PersistRoute.Scope.CURRENT_BOOT) {
            return "重启影响：CURRENT_BOOT 路线仅对本次开机有效；重启后 boot_id 变化，"
                    + "快照与预计恢复点全部失效，旧记录不可复用，需重新采集并演练。";
        }
        if (route.scope == PersistRoute.Scope.WARM_REBOOT) {
            return "重启影响：WARM_REBOOT 路线要求重启后仍存在真实载体；本版没有真实载体，"
                    + "重启后预计恢复点不可依赖。";
        }
        return "重启影响：COLD_BOOT 路线在本机被阻断；重启后 KernelSU 临时 late-load 不会"
                + "自动恢复，预计恢复点不可依赖。";
    }

    private static String processExitImpact() {
        return "进程退出影响：本版只推演，不创建任何真实恢复点；未来即使有执行器，"
                + "进程内状态在退出后即丢失，恢复必须依赖路线声明的快照与 rollback；"
                + "本版不会执行 rollback。";
    }

    // ------------------------------------------------------------------
    // 导出文件名
    // ------------------------------------------------------------------

    /** 与持久化路线 id 白名单一致：1-64 位小写字母/数字/._-，首尾必须是字母或数字。 */
    public static boolean isSafeId(String id) {
        return id != null && SAFE_ID.matcher(id).matches();
    }

    public static String timestampForFile(long millis) {
        return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date(millis));
    }

    public static String generatedAt(long millis) {
        return formatTime(millis);
    }

    private static String formatTime(long millis) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US)
                .format(new Date(millis));
    }

    /**
     * 生成安全的报告文件名；id、时间戳或扩展名不合法时返回 {@code null}，
     * 调用方必须拒绝导出，不能自行拼接路径。
     *
     * @param ext {@code md} 或 {@code json}
     */
    public static String fileName(String id, String timestamp, String ext) {
        if (!isSafeId(id)) return null;
        if (timestamp == null || !SAFE_TIMESTAMP.matcher(timestamp).matches()) return null;
        if (!"md".equals(ext) && !"json".equals(ext)) return null;
        return id + "-" + timestamp + "." + ext;
    }

    // ------------------------------------------------------------------
    // Markdown
    // ------------------------------------------------------------------

    public static String toMarkdown(Report r) {
        if (r == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("# 持久化路线步骤级推演报告\n\n");
        sb.append("> **").append(DISCLAIMER).append("。** 本报告由契约级 Dry-Run 生成，")
                .append("不执行任何 shell、挂载、写文件或联网操作。\n\n");
        sb.append("- 生成时间：").append(r.generatedAt).append('\n');
        sb.append("- 报告类型：").append(KIND).append(" v").append(REPORT_FORMAT).append('\n');
        sb.append("- Dry-Run 结论：").append(r.summary).append('\n');
        sb.append("- 计数：PASS ").append(r.passCount).append(" · FAIL ").append(r.failCount)
                .append(" · WAIT ").append(r.waitCount).append(" · SIM ").append(r.simCount)
                .append('\n');
        sb.append("- 风险等级：").append(r.riskLevel).append('\n');
        sb.append("- signatureVerified（验签通过）：").append(r.route.signatureVerified)
                .append('\n');
        sb.append('\n');

        sb.append("## 路线元数据\n\n");
        sb.append("| 字段 | 值 |\n| --- | --- |\n");
        row(sb, "id", r.route.id);
        row(sb, "version", String.valueOf(r.route.version));
        row(sb, "title.zh", r.route.titleZh);
        row(sb, "title.en", r.route.titleEn);
        row(sb, "summary", r.route.summary);
        row(sb, "scope", r.route.scope);
        row(sb, "carrier", r.route.carrier);
        row(sb, "evidenceLevel", r.route.evidenceLevel);
        row(sb, "risk", r.route.risk);
        row(sb, "requiresRoot", String.valueOf(r.route.requiresRoot));
        row(sb, "requiresReboot", String.valueOf(r.route.requiresReboot));
        row(sb, "fileSha256", r.route.rawSha256);
        row(sb, "canonicalSha256", r.route.canonicalSha256);
        row(sb, "signatureStatus", r.route.signatureStatus);
        row(sb, "signatureVerified", String.valueOf(r.route.signatureVerified));
        if (r.route.signatureAlg.length() > 0) row(sb, "signatureAlg", r.route.signatureAlg);
        if (r.route.signatureKeyId.length() > 0) row(sb, "signatureKeyId", r.route.signatureKeyId);
        sb.append('\n');

        if (!r.sources.isEmpty()) {
            sb.append("### 来源\n\n");
            for (SourceInfo s : r.sources) {
                sb.append("- `").append(s.repo).append("` @ ").append(s.ref)
                        .append(" · license=").append(s.license)
                        .append(" · sha256=")
                        .append(s.sha256.length() == 0 ? "未提供" : s.sha256)
                        .append('\n');
            }
            sb.append('\n');
        }

        sb.append("## 前置条件（逐项）\n\n");
        sb.append("结果使用 PASS/FAIL/WAIT/SIM；WAIT 不算通过，SIM 仅模拟。\n\n");
        sb.append("| # | type | arg | detail | 结果 | 原因 | 下一步 |\n");
        sb.append("| --- | --- | --- | --- | --- | --- | --- |\n");
        for (Condition c : r.preconditions) {
            sb.append("| ").append(c.index).append(" | ").append(cell(c.type))
                    .append(" | ").append(cell(c.arg)).append(" | ").append(cell(c.detail))
                    .append(" | ").append(c.status.name()).append(" | ").append(cell(c.reason))
                    .append(" | ").append(cell(c.hint)).append(" |\n");
        }
        if (r.preconditions.isEmpty()) sb.append("| - | （无前置条件） |  |  |  |  |  |\n");
        sb.append('\n');

        sb.append("## 步骤推演（逐项）\n\n");
        sb.append("所有步骤均为模拟状态，仅在报告中说明，不执行。"
                + "“预计操作”是白名单适配器的语义说明。\n\n");
        sb.append("| 序号 | adapter | label | note | 预计操作（白名单语义，仅报告不执行） | 模拟状态 | 若失败预计恢复动作 |\n");
        sb.append("| --- | --- | --- | --- | --- | --- | --- |\n");
        for (StepReport s : r.steps) {
            sb.append("| ").append(s.index).append(" | ").append(cell(s.adapter))
                    .append(" | ").append(cell(s.label)).append(" | ").append(cell(s.note))
                    .append(" | ").append(cell(s.plannedAction)).append(" | ")
                    .append(s.status.name()).append(" | ").append(cell(s.failureRecovery))
                    .append(" |\n");
        }
        if (r.steps.isEmpty()) sb.append("| - | （无步骤） |  |  |  |  |  |\n");
        sb.append('\n');

        sb.append("## 快照项\n\n");
        sb.append("| # | 快照项（route.snapshot） |\n| --- | --- |\n");
        for (SnapshotItem s : r.snapshot) {
            sb.append("| ").append(s.index).append(" | ").append(cell(s.item)).append(" |\n");
        }
        if (r.snapshot.isEmpty()) sb.append("| - | （未声明快照项） |\n");
        sb.append('\n');

        sb.append("## 预计恢复点（rollback 逐项）\n\n");
        sb.append("| # | adapter | label | note |\n| --- | --- | --- | --- |\n");
        for (RollbackItem b : r.rollback) {
            sb.append("| ").append(b.index).append(" | ").append(cell(b.adapter))
                    .append(" | ").append(cell(b.label)).append(" | ").append(cell(b.note))
                    .append(" |\n");
        }
        if (r.rollback.isEmpty()) sb.append("| - | （未声明预计恢复点） |  |  |\n");
        sb.append('\n');

        sb.append("## 重启与进程退出的影响\n\n");
        sb.append("- ").append(r.restartImpact).append('\n');
        sb.append("- ").append(r.processExitImpact).append('\n');
        sb.append('\n');

        sb.append("## 风险等级与说明\n\n");
        sb.append("- 风险等级：").append(r.riskLevel).append('\n');
        sb.append("- 风险说明：").append(r.riskNote).append('\n');
        sb.append('\n');

        sb.append("## 设备事实（脱敏）\n\n");
        sb.append("| 字段 | 值 |\n| --- | --- |\n");
        for (Fact f : r.facts) row(sb, f.label, f.value);
        sb.append('\n');

        sb.append("## 未验证 / 模板 / 阻塞声明\n\n");
        for (String d : r.declarations) sb.append("- ").append(d).append('\n');
        sb.append('\n');

        if (!r.notes.isEmpty()) {
            sb.append("## Dry-Run 说明\n\n");
            for (String n : r.notes) sb.append("- ").append(n).append('\n');
            sb.append('\n');
        }

        sb.append("## 声明\n\n");
        sb.append("**").append(DISCLAIMER).append("。** ")
                .append(NO_EXECUTOR_NOTE).append('\n');
        return sb.toString();
    }

    private static void row(StringBuilder sb, String key, String value) {
        sb.append("| ").append(cell(key)).append(" | ").append(cell(value)).append(" |\n");
    }

    private static String cell(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("|", "\\|")
                .replace("\r", "").replace("\n", "<br>");
    }

    // ------------------------------------------------------------------
    // JSON
    // ------------------------------------------------------------------

    public static String toJson(Report r) {
        if (r == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"kind\": ").append(q(KIND)).append(",\n");
        sb.append("  \"reportFormat\": ").append(REPORT_FORMAT).append(",\n");
        sb.append("  \"disclaimer\": ").append(q(DISCLAIMER)).append(",\n");
        sb.append("  \"generatedAt\": ").append(q(r.generatedAt)).append(",\n");
        sb.append("  \"route\": {\n");
        sb.append("    \"id\": ").append(q(r.route.id)).append(",\n");
        sb.append("    \"version\": ").append(r.route.version).append(",\n");
        sb.append("    \"title\": {\"zh\": ").append(q(r.route.titleZh))
                .append(", \"en\": ").append(q(r.route.titleEn)).append("},\n");
        sb.append("    \"summary\": ").append(q(r.route.summary)).append(",\n");
        sb.append("    \"scope\": ").append(q(r.route.scope)).append(",\n");
        sb.append("    \"carrier\": ").append(q(r.route.carrier)).append(",\n");
        sb.append("    \"evidenceLevel\": ").append(q(r.route.evidenceLevel)).append(",\n");
        sb.append("    \"risk\": ").append(q(r.route.risk)).append(",\n");
        sb.append("    \"requiresRoot\": ").append(r.route.requiresRoot).append(",\n");
        sb.append("    \"requiresReboot\": ").append(r.route.requiresReboot).append(",\n");
        sb.append("    \"fileSha256\": ").append(q(r.route.rawSha256)).append(",\n");
        sb.append("    \"canonicalSha256\": ").append(q(r.route.canonicalSha256)).append(",\n");
        sb.append("    \"signatureStatus\": ").append(q(r.route.signatureStatus)).append(",\n");
        sb.append("    \"signatureVerified\": ").append(r.route.signatureVerified).append(",\n");
        sb.append("    \"signatureAlg\": ").append(q(r.route.signatureAlg)).append(",\n");
        sb.append("    \"signatureKeyId\": ").append(q(r.route.signatureKeyId)).append(",\n");
        sb.append("    \"sources\": [");
        for (int i = 0; i < r.sources.size(); i++) {
            SourceInfo s = r.sources.get(i);
            if (i > 0) sb.append(",\n      ");
            else sb.append('\n');
            sb.append("{\"repo\": ").append(q(s.repo))
                    .append(", \"ref\": ").append(q(s.ref))
                    .append(", \"sha256\": ").append(q(s.sha256))
                    .append(", \"license\": ").append(q(s.license)).append('}');
        }
        sb.append(r.sources.isEmpty() ? "]\n" : "\n    ]\n");
        sb.append("  },\n");
        sb.append("  \"summary\": ").append(q(r.summary)).append(",\n");
        sb.append("  \"counts\": {\"pass\": ").append(r.passCount)
                .append(", \"fail\": ").append(r.failCount)
                .append(", \"wait\": ").append(r.waitCount)
                .append(", \"sim\": ").append(r.simCount).append("},\n");
        sb.append("  \"blocked\": ").append(r.blocked).append(",\n");
        sb.append("  \"waiting\": ").append(r.waiting).append(",\n");
        sb.append("  \"riskLevel\": ").append(q(r.riskLevel)).append(",\n");
        sb.append("  \"riskNote\": ").append(q(r.riskNote)).append(",\n");
        sb.append("  \"restartImpact\": ").append(q(r.restartImpact)).append(",\n");
        sb.append("  \"processExitImpact\": ").append(q(r.processExitImpact)).append(",\n");
        sb.append("  \"declarations\": [");
        for (int i = 0; i < r.declarations.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(q(r.declarations.get(i)));
        }
        sb.append("],\n");
        sb.append("  \"notes\": [");
        for (int i = 0; i < r.notes.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(q(r.notes.get(i)));
        }
        sb.append("],\n");

        sb.append("  \"preconditions\": [");
        for (int i = 0; i < r.preconditions.size(); i++) {
            Condition c = r.preconditions.get(i);
            if (i > 0) sb.append(',');
            sb.append("\n    {\"index\": ").append(c.index)
                    .append(", \"type\": ").append(q(c.type))
                    .append(", \"arg\": ").append(q(c.arg))
                    .append(", \"detail\": ").append(q(c.detail))
                    .append(", \"status\": ").append(q(c.status.name()))
                    .append(", \"reason\": ").append(q(c.reason))
                    .append(", \"hint\": ").append(q(c.hint)).append('}');
        }
        sb.append(r.preconditions.isEmpty() ? "],\n" : "\n  ],\n");

        sb.append("  \"steps\": [");
        for (int i = 0; i < r.steps.size(); i++) {
            StepReport s = r.steps.get(i);
            if (i > 0) sb.append(',');
            sb.append("\n    {\"index\": ").append(s.index)
                    .append(", \"adapter\": ").append(q(s.adapter))
                    .append(", \"label\": ").append(q(s.label))
                    .append(", \"note\": ").append(q(s.note))
                    .append(", \"plannedAction\": ").append(q(s.plannedAction))
                    .append(", \"status\": ").append(q(s.status.name()))
                    .append(", \"failureRecovery\": ").append(q(s.failureRecovery)).append('}');
        }
        sb.append(r.steps.isEmpty() ? "],\n" : "\n  ],\n");

        sb.append("  \"snapshot\": [");
        for (int i = 0; i < r.snapshot.size(); i++) {
            SnapshotItem s = r.snapshot.get(i);
            if (i > 0) sb.append(',');
            sb.append("\n    {\"index\": ").append(s.index)
                    .append(", \"item\": ").append(q(s.item)).append('}');
        }
        sb.append(r.snapshot.isEmpty() ? "],\n" : "\n  ],\n");

        sb.append("  \"rollback\": [");
        for (int i = 0; i < r.rollback.size(); i++) {
            RollbackItem b = r.rollback.get(i);
            if (i > 0) sb.append(',');
            sb.append("\n    {\"index\": ").append(b.index)
                    .append(", \"adapter\": ").append(q(b.adapter))
                    .append(", \"label\": ").append(q(b.label))
                    .append(", \"note\": ").append(q(b.note)).append('}');
        }
        sb.append(r.rollback.isEmpty() ? "],\n" : "\n  ],\n");

        sb.append("  \"facts\": [");
        for (int i = 0; i < r.facts.size(); i++) {
            Fact f = r.facts.get(i);
            if (i > 0) sb.append(',');
            sb.append("\n    {\"key\": ").append(q(f.key))
                    .append(", \"label\": ").append(q(f.label))
                    .append(", \"value\": ").append(q(f.value)).append('}');
        }
        sb.append(r.facts.isEmpty() ? "]\n" : "\n  ]\n");
        sb.append("}\n");
        return sb.toString();
    }

    private static String q(String s) {
        StringBuilder sb = new StringBuilder();
        sb.append('"');
        String v = s == null ? "" : s;
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format(Locale.US, "\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append('"');
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // 脱敏
    // ------------------------------------------------------------------

    /** 路线自身文本：只替换实际采集到的 boot_id 原值，不破坏哈希/来源等验证信息。 */
    static String scrubRoute(String s, String bootId) {
        return replaceLiteral(s, bootId);
    }

    /**
     * Dry-Run 派生文本（原因/下一步等）：替换 boot_id 原值、限定 boot_id 参数与连续十六进制串；
     * 通道条件额外去掉探测 detail 的括号内容（可能含设备标识或路径）。
     */
    static String scrubDerived(String s, String bootId, boolean stripChannelDetail,
                               String bootArg) {
        String out = replaceLiteral(s, bootId);
        if (stripChannelDetail) out = stripParens(out);
        if (bootArg != null && bootArg.length() >= 8) out = replaceLiteral(out, bootArg);
        out = HEX_RUN.matcher(out).replaceAll(BOOT_ID_PLACEHOLDER);
        return out;
    }

    private static String replaceLiteral(String s, String literal) {
        if (s == null) return "";
        if (literal == null) return s;
        String lit = literal.trim();
        if (lit.length() < 8) return s;
        String out = s.replace(lit, BOOT_ID_PLACEHOLDER);
        String lower = lit.toLowerCase(Locale.ROOT);
        if (!lower.equals(lit)) out = out.replace(lower, BOOT_ID_PLACEHOLDER);
        String upper = lit.toUpperCase(Locale.ROOT);
        if (!upper.equals(lit)) out = out.replace(upper, BOOT_ID_PLACEHOLDER);
        return out;
    }

    private static String stripParens(String s) {
        if (s == null) return "";
        String prev;
        String out = s;
        do {
            prev = out;
            out = out.replaceAll("\\([^()]*\\)", "");
        } while (!out.equals(prev));
        return out;
    }
}
