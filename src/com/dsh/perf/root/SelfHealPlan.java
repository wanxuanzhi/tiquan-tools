package com.dsh.perf.root;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * “安全自愈”纯逻辑计划：只把诊断原因和本应用自己的状态映射到固定白名单动作，
 * 不接收日志原文、不生成命令、不联网、不读写文件，可在 JVM 上单测。
 *
 * <p>白名单动作只覆盖本应用已有、可回滚、有快照的动作：
 * 取消限时会话、回滚能力包属性、恢复自动化基线、恢复 Tuner 备份、
 * 按快照恢复 SELinux Enforcing、停止本应用 rootd。任何内核/权限/驱动/厂商节点/
 * offset 问题都不在白名单内，必须明确标注“无安全自动修复，仅建议人工处理”。</p>
 *
 * <p>动作对象只有 id/说明/风险/可用性/确认标记/记忆计数，没有 command/shell/script
 * 之类字段，避免“把日志内容拼成命令”的路径。</p>
 */
final class SelfHealPlan {
    /** 白名单动作 id；与 RecoveryCoordinator 的固定恢复步骤一一对应（自动化基线除外）。 */
    static final String CANCEL_SESSION = "cancel_session";
    static final String ROLLBACK_CAPABILITY = "rollback_capability";
    static final String RESTORE_AUTOMATION_BASELINE = "restore_automation_baseline";
    static final String RESTORE_TUNER_BACKUP = "restore_tuner_backup";
    static final String RESTORE_SELINUX_ENFORCING = "restore_selinux_enforcing";
    static final String STOP_OWN_DAEMON = "stop_own_daemon";
    /** 没有可执行动作时的占位，不是可执行动作。 */
    static final String NONE = "none";

    static final String[] WHITELIST = {
            CANCEL_SESSION, ROLLBACK_CAPABILITY, RESTORE_AUTOMATION_BASELINE,
            RESTORE_TUNER_BACKUP, RESTORE_SELINUX_ENFORCING, STOP_OWN_DAEMON
    };

    /** 成功记忆沿用 LocalMemory 现有存储：engine 固定为 selfheal，profile 为动作 id。 */
    static final String MEMORY_ENGINE = "selfheal";

    static final String NO_SAFE_FIX = "无安全自动修复：仅建议，需人工按建议处理。";
    static final String SAFE_SCOPE_NOTE =
            "只恢复本应用自己的记录，不碰模块/系统分区/SELinux policy。";
    static final String COORDINATOR_NOTE =
            "确认后由既有 RecoveryCoordinator 按固定顺序逐项处理本应用状态；不存在的快照或记录会跳过，"
                    + "失败会逐项报告。它还会清理本应用 Root 引擎状态键（固定步骤，不属于额外自愈动作）。";
    static final String NO_RETRY_NOTE =
            "不执行任意 shell，不自动重试内核 exploit，不自动修改模块、系统分区或 SELinux policy；"
                    + "本页不新增自动重试循环或后台定时。";

    static final class Facts {
        /** 本应用限时会话是否尚未到期。 */
        boolean sessionActive;
        /** 本应用是否有已启用的能力包记录（含修改项）。 */
        boolean capabilityApplied;
        /** 能力包记录是否来自当前这次开机（跨开机记录按现有规则不回滚）。 */
        boolean capabilityBootUnchanged = true;
        /** 本应用是否存在自动化独立基线。 */
        boolean automationBaseline;
        /** 本应用是否有手动调频备份。 */
        boolean tunerBackup;
        /** 是否存在 SELinux 快照（0 或 1）。 */
        boolean selinuxSnapshotPresent;
        /** SELinux 快照是否为 Enforcing（只有 Enforcing 才允许自动恢复）。 */
        boolean selinuxEnforcingSnapshot;
        /** 本应用 rootd 当前是否可连接。 */
        boolean ownDaemonRunning;
        /** 依据最近一次通道探测，是否有可用的本应用 Root 通道。 */
        boolean rootChannelReady;
        /** 本机向导历史失败次数（来自 LocalMemory，仅用于降级提示）。 */
        int recentWizardFailures;
        /** 最近一次通道探测的主通道标签，可为空。 */
        String channelLabel = "";
        /** 现有本机成功/失败记忆；可空。 */
        LocalMemory memory;
        /** 哈希后的设备键；可空（为空时不读记忆）。 */
        String deviceKey = "";

        Facts copy() {
            Facts f = new Facts();
            f.sessionActive = sessionActive;
            f.capabilityApplied = capabilityApplied;
            f.capabilityBootUnchanged = capabilityBootUnchanged;
            f.automationBaseline = automationBaseline;
            f.tunerBackup = tunerBackup;
            f.selinuxSnapshotPresent = selinuxSnapshotPresent;
            f.selinuxEnforcingSnapshot = selinuxEnforcingSnapshot;
            f.ownDaemonRunning = ownDaemonRunning;
            f.rootChannelReady = rootChannelReady;
            f.recentWizardFailures = recentWizardFailures;
            f.channelLabel = channelLabel == null ? "" : channelLabel;
            f.memory = memory;
            f.deviceKey = deviceKey == null ? "" : deviceKey;
            return f;
        }
    }

    static final class Action {
        final String id;
        final String label;
        final String description;
        final String risk;
        final boolean needsConfirm;
        final boolean enabled;
        final String disabledReason;
        /** 是否直接对应本次诊断原因（目前只有 SELinux）。 */
        final boolean causeRelevant;
        /** 对应的既有恢复步骤 id（仅展示与核对，不是命令）。 */
        final String mappedStep;
        /** 来自 LocalMemory 的历史成功次数与最近成功时间（只读复用）。 */
        final int successCount;
        final long lastSuccessAt;

        Action(String id, String label, String description, String risk, boolean needsConfirm,
               boolean enabled, String disabledReason, boolean causeRelevant, String mappedStep,
               int successCount, long lastSuccessAt) {
            this.id = id;
            this.label = label;
            this.description = description;
            this.risk = risk;
            this.needsConfirm = needsConfirm;
            this.enabled = enabled;
            this.disabledReason = disabledReason == null ? "" : disabledReason;
            this.causeRelevant = causeRelevant;
            this.mappedStep = mappedStep == null ? "" : mappedStep;
            this.successCount = Math.max(0, successCount);
            this.lastSuccessAt = Math.max(0L, lastSuccessAt);
        }

        boolean isNone() { return NONE.equals(id); }

        String memoryText() {
            if (successCount <= 0) return "暂无历史成功记录";
            StringBuilder b = new StringBuilder();
            b.append("历史成功 ").append(successCount).append(" 次");
            if (lastSuccessAt > 0) {
                b.append("，最近成功 ").append(new SimpleDateFormat("MM-dd HH:mm", Locale.US)
                        .format(new Date(lastSuccessAt)));
            }
            return b.toString();
        }
    }

    static final class Plan {
        final String cause;
        final String causeLabel;
        final String advice;
        final String next;
        /** 本次原因本身是否有可执行的安全动作。 */
        final boolean causeAutoFixable;
        /** 针对本次原因的结论：安全动作或“无安全自动修复”。 */
        final String causeVerdict;
        /** 人工建议与边界说明（无安全动作时明确写出）。 */
        final String manualNote;
        final List<Action> actions;
        final String strategyNote;
        final String degradeNote;

        Plan(String cause, String causeLabel, String advice, String next,
             boolean causeAutoFixable, String causeVerdict, String manualNote,
             List<Action> actions, String strategyNote, String degradeNote) {
            this.cause = cause == null ? DiagEngine.UNKNOWN : cause;
            this.causeLabel = causeLabel == null ? this.cause : causeLabel;
            this.advice = advice == null ? "" : advice;
            this.next = next == null ? "" : next;
            this.causeAutoFixable = causeAutoFixable;
            this.causeVerdict = causeVerdict == null ? "" : causeVerdict;
            this.manualNote = manualNote == null ? "" : manualNote;
            this.actions = actions == null ? Collections.<Action>emptyList()
                    : Collections.unmodifiableList(new ArrayList<Action>(actions));
            this.strategyNote = strategyNote == null ? "" : strategyNote;
            this.degradeNote = degradeNote == null ? "" : degradeNote;
        }

        List<Action> enabledActions() {
            List<Action> out = new ArrayList<Action>();
            for (Action a : actions) if (a.enabled) out.add(a);
            return out;
        }

        boolean hasExecutableActions() { return !enabledActions().isEmpty(); }

        /** 是否需要调用 RecoveryCoordinator（自动化基线由 Tuner 单独恢复）。 */
        boolean hasCoordinatorActions() {
            for (Action a : actions) {
                if (a.enabled && SelfHealRunnerLogic.isCoordinatorAction(a.id)) return true;
            }
            return false;
        }

        /** 没有可执行动作时给按钮的通俗原因。 */
        String buttonReason() {
            if (hasExecutableActions()) return "";
            if (actions.isEmpty()) {
                return "本次原因没有安全自动修复，也没有本应用可恢复的快照/记录；请按建议人工处理。";
            }
            Action first = actions.get(0);
            return "当前没有可执行的安全动作：" + first.disabledReason;
        }

        /** 卡片用的完整说明；不包含日志原文、设备标识或任何命令。 */
        String describe() {
            StringBuilder b = new StringBuilder();
            b.append("本次定位：").append(causeLabel).append('\n');
            b.append("安全自愈结论：").append(causeVerdict).append('\n');
            if (!actions.isEmpty()) {
                b.append("安全动作（白名单，按成功记忆优先展示）：\n");
                for (Action a : actions) {
                    b.append("· ").append(a.label).append(" [").append(a.id).append("]：");
                    if (a.enabled) {
                        b.append("当前可执行（需要确认）");
                    } else {
                        b.append("当前不可执行（").append(a.disabledReason).append("）");
                    }
                    b.append("\n  风险：").append(a.risk)
                            .append("；需要确认：").append(a.needsConfirm ? "是" : "否")
                            .append("\n  记忆：").append(a.memoryText());
                    if (a.causeRelevant) b.append("；对应本次原因");
                    if (a.mappedStep.length() > 0) b.append("；映射步骤：").append(a.mappedStep);
                    b.append('\n');
                }
            } else {
                b.append("安全动作：无。\n");
            }
            if (manualNote.length() > 0) b.append("说明：").append(manualNote).append('\n');
            if (strategyNote.length() > 0) b.append(strategyNote).append('\n');
            if (degradeNote.length() > 0) b.append(degradeNote).append('\n');
            if (!hasExecutableActions()) {
                b.append("按钮不可用：").append(buttonReason()).append('\n');
            }
            b.append("执行范围：").append(SAFE_SCOPE_NOTE).append('\n');
            b.append(NO_RETRY_NOTE);
            return b.toString().trim();
        }

        /** 确认弹层文案；必须列出将执行项和明确边界，且不含任何命令。 */
        String confirmText() {
            StringBuilder b = new StringBuilder();
            b.append("将执行以下安全恢复（仅本应用自己的记录/快照）：\n");
            List<Action> en = enabledActions();
            if (en.isEmpty()) {
                b.append("· （没有可执行的安全动作）\n");
            } else {
                for (Action a : en) {
                    b.append("· ").append(a.label).append("：").append(a.description)
                            .append("（风险：").append(a.risk).append("）\n");
                }
            }
            b.append("\n本次诊断原因：").append(causeLabel).append('\n');
            b.append(SAFE_SCOPE_NOTE).append('\n');
            b.append(COORDINATOR_NOTE).append('\n');
            b.append(NO_RETRY_NOTE).append('\n');
            b.append("执行顺序：先恢复自动化基线（若上面列出），再由 RecoveryCoordinator 按固定顺序处理；"
                    + "结果逐项报告，失败/跳过不会说成成功。\n");
            b.append("确认后才会执行；取消不产生任何改动。");
            return b.toString();
        }
    }

    private SelfHealPlan() {}

    static Facts facts() { return new Facts(); }

    static Plan fromReport(DiagEngine.Report report, Facts facts) {
        if (report == null) return fromCause(DiagEngine.UNKNOWN, null, null, facts);
        return fromCause(report.cause, report.advice, report.next, facts);
    }

    static Plan fromCause(String cause, String advice, String next, Facts facts) {
        return build(cause, advice, next, facts == null ? new Facts() : facts);
    }

    /** 用最新 Facts 重算同一原因的可用性；用于执行前复查。 */
    static Plan refresh(Plan old, Facts freshFacts) {
        if (old == null) return fromCause(DiagEngine.UNKNOWN, null, null, freshFacts);
        return build(old.cause, old.advice, old.next, freshFacts == null ? new Facts() : freshFacts);
    }

    private static Plan build(String cause, String advice, String next, Facts facts) {
        String c = cause == null ? DiagEngine.UNKNOWN : cause;
        String label = DiagEngine.label(c);
        Map<String, MemStat> mem = readMemory(facts);
        List<Action> actions = new ArrayList<Action>();

        addIf(actions, facts.sessionActive, CANCEL_SESSION, "取消限时会话",
                "取消本应用自己的限时会话；其 alarm 不再触发。",
                "低：只影响本应用限时清理，不撤销外部管理器授权。",
                "", true, false, RecoveryPlan.CANCEL_SESSION, mem);
        addIf(actions, facts.capabilityApplied, ROLLBACK_CAPABILITY, "回滚能力包属性",
                "按本应用记录把已写入的属性逐项恢复旧值，成功后清除能力包记录。",
                "低：只回滚本应用能力包记录并回读确认；需要 Root 通道。",
                capabilityReason(facts), facts.capabilityApplied && facts.capabilityBootUnchanged
                        && facts.rootChannelReady, false, RecoveryPlan.ROLLBACK_CAPABILITY, mem);
        addIf(actions, facts.automationBaseline, RESTORE_AUTOMATION_BASELINE, "恢复自动化基线",
                "恢复自动化第一次写入前的 CPU/GPU 独立基线；成功后清除基线。",
                "低：只恢复本应用保存的调频基线并回读；需要 Root 通道。",
                rootReason(facts), facts.automationBaseline && facts.rootChannelReady,
                false, "tuner:restore_automation_baseline", mem);
        addIf(actions, facts.tunerBackup, RESTORE_TUNER_BACKUP, "恢复 Tuner 备份",
                "恢复本应用手动调频第一次修改前的 CPU/GPU 快照；成功后清除备份。",
                "低：只恢复本应用保存的快照并回读；需要 Root 通道。",
                rootReason(facts), facts.tunerBackup && facts.rootChannelReady,
                false, RecoveryPlan.RESTORE_TUNER, mem);
        boolean selinuxCause = DiagEngine.SELINUX.equals(c);
        addIf(actions, facts.selinuxSnapshotPresent || selinuxCause,
                RESTORE_SELINUX_ENFORCING, "按快照恢复 SELinux Enforcing",
                "仅当本应用 EngineGuard 快照为 Enforcing 时尝试恢复强制模式并回读确认；不修改策略。",
                "中：会切换 SELinux 强制状态并回读；不修改 SELinux policy，不主动放宽。",
                selinuxReason(facts),
                facts.selinuxEnforcingSnapshot && facts.rootChannelReady,
                selinuxCause, RecoveryPlan.RESTORE_SELINUX, mem);
        addIf(actions, facts.ownDaemonRunning, STOP_OWN_DAEMON, "停止本应用 rootd",
                "停止本应用自己的 rootd 守护，并回读确认不再响应。",
                "低：只停止本应用自己的守护，不影响外部 Root 管理器授权。",
                "本应用 rootd 未运行或当前不可连接", facts.ownDaemonRunning,
                false, RecoveryPlan.STOP_ROOTD, mem);

        // 成功记忆优先展示：可执行 → 有成功历史 → 成功次数 → 最近成功 → 固定顺序。
        final Map<String, Integer> order = new HashMap<String, Integer>();
        for (int i = 0; i < WHITELIST.length; i++) order.put(WHITELIST[i], i);
        Collections.sort(actions, new Comparator<Action>() {
            public int compare(Action a, Action b) {
                if (a.enabled != b.enabled) return a.enabled ? -1 : 1;
                boolean am = a.successCount > 0;
                boolean bm = b.successCount > 0;
                if (am != bm) return am ? -1 : 1;
                if (a.successCount != b.successCount) return b.successCount - a.successCount;
                if (a.lastSuccessAt != b.lastSuccessAt) {
                    return a.lastSuccessAt > b.lastSuccessAt ? -1 : 1;
                }
                Integer ao = order.get(a.id);
                Integer bo = order.get(b.id);
                int av = ao == null ? 99 : ao;
                int bv = bo == null ? 99 : bo;
                return av < bv ? -1 : (av > bv ? 1 : 0);
            }
        });

        boolean causeAutoFixable = false;
        String disabledCauseReason = "";
        for (Action a : actions) {
            if (a.causeRelevant) {
                if (a.enabled) causeAutoFixable = true;
                else if (disabledCauseReason.length() == 0) disabledCauseReason = a.disabledReason;
            }
        }

        String verdict;
        String manual;
        if (causeAutoFixable) {
            verdict = "本次原因有可执行的安全动作（需确认后执行）。";
            manual = "只按本应用快照恢复 SELinux Enforcing；不修改 SELinux policy，也不关闭 SELinux。"
                    + "其他改动仍按人工建议处理。";
        } else if (selinuxCause) {
            verdict = "无安全自动修复，需人工按建议处理（SELinux 快照不可用："
                    + (disabledCauseReason.length() == 0 ? "没有 Enforcing 快照或没有 Root 通道" : disabledCauseReason)
                    + "）。";
            manual = NO_SAFE_FIX
                    + (advice == null || advice.length() == 0 ? "" : " 建议：" + advice)
                    + " 不要直接关闭 SELinux 或修改 SELinux policy。";
        } else {
            verdict = NO_SAFE_FIX;
            manual = NO_SAFE_FIX
                    + (advice == null || advice.length() == 0 ? "" : " 建议：" + advice)
                    + " 本类问题不在白名单内，不执行任意命令，不修改内核/挂载/SELinux policy/模块/系统分区。";
        }

        String nextText = next == null ? "" : next.trim();
        if (nextText.length() > 0 && !causeAutoFixable) manual = manual + " 人工下一步：" + nextText + "。";

        return new Plan(c, label, advice, next,
                causeAutoFixable, verdict, manual, actions, strategyNote(facts), degradeNote(facts));
    }

    private static void addIf(List<Action> out, boolean include, String id, String label,
                              String description, String risk, String disabledReason,
                              boolean enabled, boolean causeRelevant, String mappedStep,
                              Map<String, MemStat> mem) {
        if (!include) return;
        MemStat m = mem.get(id);
        int ok = m == null ? 0 : m.ok;
        long last = m == null ? 0L : m.lastAt;
        out.add(new Action(id, label, description, risk, true, enabled,
                enabled ? "" : disabledReason, causeRelevant, mappedStep, ok, last));
    }

    private static String rootReason(Facts f) {
        return f.rootChannelReady
                ? "已有本应用恢复记录"
                : "依据最近一次通道探测没有可用的 Root 通道；不会自动提权，需在现有向导/通道热备中重新探测";
    }

    private static String capabilityReason(Facts f) {
        if (!f.capabilityBootUnchanged) return "能力包记录来自上次开机，按现有规则不回滚；记录保留";
        return rootReason(f);
    }

    private static String selinuxReason(Facts f) {
        if (!f.selinuxSnapshotPresent) return "本应用没有 SELinux 快照";
        if (!f.selinuxEnforcingSnapshot) return "本应用 SELinux 快照不是 Enforcing；不主动放宽 SELinux";
        return rootReason(f);
    }

    private static final class MemStat {
        int ok;
        long lastAt;
    }

    /** 只读复用 LocalMemory：engine=selfheal 的记录按动作 id 汇总成功次数与最近成功时间。 */
    private static Map<String, MemStat> readMemory(Facts facts) {
        Map<String, MemStat> out = new HashMap<String, MemStat>();
        if (facts.memory == null || facts.deviceKey == null || facts.deviceKey.length() == 0) {
            return out;
        }
        try {
            for (LocalMemory.Entry e : facts.memory.entriesFor(facts.deviceKey)) {
                if (!MEMORY_ENGINE.equals(e.engine)) continue;
                MemStat m = out.get(e.profile);
                if (m == null) {
                    m = new MemStat();
                    out.put(e.profile, m);
                }
                m.ok += e.ok;
                if (e.lastAt > m.lastAt) m.lastAt = e.lastAt;
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** 复用现有 profile/引擎成功记忆，仅作人工策略提示，不自动执行任何策略。 */
    private static String strategyNote(Facts facts) {
        if (facts.memory == null || facts.deviceKey == null || facts.deviceKey.length() == 0) {
            return "本机成功策略记忆：不可用（未读取到本机记忆）。";
        }
        LocalMemory.Entry best = null;
        try {
            for (LocalMemory.Entry e : facts.memory.entriesFor(facts.deviceKey)) {
                if (MEMORY_ENGINE.equals(e.engine)) continue;
                if (e.ok <= 0 || e.ok <= e.fail) continue;
                if (best == null || e.ok > best.ok
                        || (e.ok == best.ok && e.lastAt > best.lastAt)) best = e;
            }
        } catch (Throwable ignored) {}
        if (best == null) return "本机成功策略记忆：暂无成功过的引擎/profile；不联网、不新造策略。";
        String when = best.lastAt > 0
                ? new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(best.lastAt)) : "未知";
        return "本机成功策略记忆（只读复用，不自动执行）：engine=" + best.engine
                + "，profile=" + ("-".equals(best.profile) ? "未记录" : best.profile)
                + "，成功 " + best.ok + " 次 / 失败 " + best.fail + " 次，最近记录 " + when
                + "；仅作人工优先核对参考，不联网、不改 profile/offset。";
    }

    private static String degradeNote(Facts facts) {
        StringBuilder b = new StringBuilder();
        b.append("状态机降级：当前通道=")
                .append(facts.channelLabel == null || facts.channelLabel.length() == 0
                        ? "未知" : facts.channelLabel)
                .append("；本应用 Root 通道最近记录=")
                .append(facts.rootChannelReady ? "可用" : "不可用或未知")
                .append("。");
        if (facts.recentWizardFailures > 0) {
            b.append("本机向导失败记录 ").append(facts.recentWizardFailures).append(" 次。");
        }
        b.append("降级重试只指重新探测/切换本应用已有通道（ChannelSupervisor/RecoveryCoordinator 既有逻辑），"
                + "不是对内核 exploit 的自动重试；本页不触发自动注入或重放。");
        return b.toString();
    }
}
