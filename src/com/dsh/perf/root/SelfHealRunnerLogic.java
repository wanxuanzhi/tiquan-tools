package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * SelfHealRunner 的纯 JVM 逻辑：执行前白名单/可用性复查、逐项结果与摘要文案、
 * 脱敏与截断。不依赖 Android，不执行任何命令，供单测直接覆盖。
 *
 * <p>结果只包含步骤 id、标签、状态和短说明；不接收也不输出用户粘贴的日志原文、
 * 设备标识或任意命令字段。</p>
 */
final class SelfHealRunnerLogic {
    static final String STATUS_OK = "ok";
    static final String STATUS_FAIL = "fail";
    static final String STATUS_SKIP = "skip";

    private static final int MAX_DETAIL_CHARS = 180;
    private static final Set<String> WHITELIST = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList(SelfHealPlan.WHITELIST)));

    static final class Item {
        final String id;
        final String label;
        final String status;
        final String detail;

        Item(String id, String label, String status, String detail) {
            this.id = id == null ? "" : id;
            this.label = label == null ? "" : label;
            this.status = status == null ? STATUS_SKIP : status;
            this.detail = detail == null ? "" : detail;
        }
    }

    static final class Selection {
        final List<SelfHealPlan.Action> actions;
        final List<Item> rejected;

        Selection(List<SelfHealPlan.Action> actions, List<Item> rejected) {
            this.actions = Collections.unmodifiableList(new ArrayList<SelfHealPlan.Action>(actions));
            this.rejected = Collections.unmodifiableList(new ArrayList<Item>(rejected));
        }
    }

    private SelfHealRunnerLogic() {}

    static boolean isWhitelisted(String actionId) {
        return actionId != null && WHITELIST.contains(actionId);
    }

    static boolean isCoordinatorAction(String actionId) {
        return isWhitelisted(actionId)
                && !SelfHealPlan.RESTORE_AUTOMATION_BASELINE.equals(actionId);
    }

    /** RecoveryCoordinator 的步骤 id → 本计划的白名单动作 id；非白名单步骤返回空串。 */
    static String actionIdForRecoveryStep(String stepId) {
        if (RecoveryPlan.CANCEL_SESSION.equals(stepId)) return SelfHealPlan.CANCEL_SESSION;
        if (RecoveryPlan.ROLLBACK_CAPABILITY.equals(stepId)) return SelfHealPlan.ROLLBACK_CAPABILITY;
        if (RecoveryPlan.RESTORE_TUNER.equals(stepId)) return SelfHealPlan.RESTORE_TUNER_BACKUP;
        if (RecoveryPlan.RESTORE_SELINUX.equals(stepId)) return SelfHealPlan.RESTORE_SELINUX_ENFORCING;
        if (RecoveryPlan.STOP_ROOTD.equals(stepId)) return SelfHealPlan.STOP_OWN_DAEMON;
        return "";
    }

    /**
     * 执行前复查：请求的动作必须在白名单内、在当前计划里且当前可执行；未知/禁用项
     * 记为跳过并在结果中说明，不会被悄悄执行。requested 为空时取计划里全部可执行项。
     */
    static Selection select(SelfHealPlan.Plan plan, List<String> requested) {
        List<SelfHealPlan.Action> chosen = new ArrayList<SelfHealPlan.Action>();
        List<Item> rejected = new ArrayList<Item>();
        if (plan == null) {
            rejected.add(new Item("plan", "安全恢复计划", STATUS_SKIP, "没有可用的安全恢复计划"));
            return new Selection(chosen, rejected);
        }
        Set<String> seen = new HashSet<String>();
        List<String> ids = new ArrayList<String>();
        if (requested == null || requested.isEmpty()) {
            for (SelfHealPlan.Action a : plan.actions) if (a.enabled) ids.add(a.id);
        } else {
            ids.addAll(requested);
        }
        for (String id : ids) {
            if (id == null || id.length() == 0 || !seen.add(id)) continue;
            if (!isWhitelisted(id)) {
                rejected.add(new Item(id, id, STATUS_SKIP, "不在安全动作白名单内，已拒绝"));
                continue;
            }
            SelfHealPlan.Action found = null;
            for (SelfHealPlan.Action a : plan.actions) {
                if (id.equals(a.id)) { found = a; break; }
            }
            if (found == null) {
                rejected.add(new Item(id, id, STATUS_SKIP, "当前计划没有这个动作，已忽略"));
            } else if (!found.enabled) {
                rejected.add(new Item(id, found.label, STATUS_SKIP,
                        "当前不可执行：" + found.disabledReason));
            } else {
                chosen.add(found);
            }
        }
        return new Selection(chosen, rejected);
    }

    static Item item(String id, String label, String status, String detail) {
        return new Item(id, label, status, sanitize(detail, MAX_DETAIL_CHARS));
    }

    /** 逐项摘要：有失败绝不写成功；全部成功才说完成。 */
    static String summary(List<Item> items) {
        int ok = count(items, STATUS_OK);
        int fail = count(items, STATUS_FAIL);
        int skip = count(items, STATUS_SKIP);
        if (fail > 0) {
            return "安全恢复未完成：成功 " + ok + " 项，失败 " + fail + " 项，跳过 " + skip
                    + " 项；失败项需人工核对，不能视为成功。";
        }
        if (ok == 0) {
            return "没有执行可用的安全动作：成功 0 项，跳过 " + skip + " 项。";
        }
        if (skip > 0) {
            return "部分完成：成功 " + ok + " 项，跳过 " + skip
                    + " 项；跳过原因见逐项说明，不能视为全部完成。";
        }
        return "安全恢复完成：成功 " + ok + " 项，失败 0 项，跳过 0 项。";
    }

    static int count(List<Item> items, String status) {
        int n = 0;
        if (items != null && status != null) {
            for (Item i : items) if (i != null && status.equals(i.status)) n++;
        }
        return n;
    }

    static String statusLabel(String status) {
        if (STATUS_OK.equals(status)) return "成功";
        if (STATUS_FAIL.equals(status)) return "失败";
        return "跳过";
    }

    /** 给界面/诊断展示的结果文本；只含逐项状态、短说明和摘要。 */
    static String reportText(SelfHealPlan.Plan plan, List<Item> items, String summary) {
        StringBuilder b = new StringBuilder();
        if (plan != null) {
            b.append("本次定位：").append(plan.causeLabel).append('\n');
            b.append("原因结论：").append(plan.causeVerdict).append('\n');
        }
        b.append("执行结果：\n");
        if (items == null || items.isEmpty()) {
            b.append("· （没有执行任何动作）\n");
        } else {
            for (Item i : items) {
                b.append("· [").append(statusLabel(i.status)).append("] ")
                        .append(sanitize(i.label, 60)).append("：")
                        .append(sanitize(i.detail, MAX_DETAIL_CHARS)).append('\n');
            }
        }
        b.append("摘要：").append(sanitize(summary, 240)).append('\n');
        if (plan != null && plan.hasCoordinatorActions()) {
            b.append("固定步骤：").append(SelfHealPlan.COORDINATOR_NOTE).append('\n');
        }
        b.append("范围：").append(SelfHealPlan.SAFE_SCOPE_NOTE).append('\n');
        b.append("以上结果来自本应用快照/记录；未执行任意 shell，未修改模块、系统分区或 SELinux policy。"
                + "已写入本机安全日志（脱敏，不含日志原文/设备标识）。");
        return b.toString();
    }

    /** 写入 SecurityLog 的单行摘要：不含日志原文、设备标识和命令。 */
    static String securityDetail(SelfHealPlan.Plan plan, List<Item> items, String summary) {
        StringBuilder b = new StringBuilder();
        b.append("cause=").append(plan == null ? "?" : sanitize(plan.cause, 40));
        b.append(" actions=");
        List<Item> list = items == null ? Collections.<Item>emptyList() : items;
        for (int i = 0; i < list.size(); i++) {
            Item it = list.get(i);
            if (i > 0) b.append(',');
            b.append(sanitize(it.id, 48)).append(':').append(it.status);
        }
        b.append(" summary=").append(sanitize(summary, 160));
        return sanitize(b.toString(), 600);
    }

    /** 去掉控制字符/换行并截断，再做现有脱敏；不接收完整日志。 */
    static String sanitize(String text, int max) {
        if (text == null) return "";
        String s = text.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
        s = PrivacyRedact.redact(s);
        if (max > 0 && s.length() > max) s = s.substring(0, max) + "…";
        return s;
    }
}
