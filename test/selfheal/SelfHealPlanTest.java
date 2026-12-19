package com.dsh.perf.root;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 纯 JVM 安全自愈测试：不联网、不依赖 Android、不执行任何命令。 */
public final class SelfHealPlanTest {
    private static int checks = 0;

    public static void main(String[] args) throws Exception {
        File root = new File(args.length > 0 ? args[0] : ".");
        testCauseMapping();
        testAllRuleCausesMapped(root);
        testAvailability();
        testMemoryPriority();
        testConfirmAndForbiddenFields(root);
        testRedactionAndNoLogs();
        testSelectionAndMapping();
        testSummaryDoesNotLie();
        testRefresh();
        System.out.println("SelfHealPlanTest: " + checks + " 项通过");
    }

    /** 规则库里的每个 cause 都必须落入已知映射；空事实下任何原因都不能自动修复。 */
    private static void testAllRuleCausesMapped(File root) throws Exception {
        File rulesFile = new File(root, "assets/diag/rules.tsv");
        check(rulesFile.isFile(), "缺少 assets/diag/rules.tsv");
        String text = new String(Files.readAllBytes(rulesFile.toPath()), StandardCharsets.UTF_8);
        DiagEngine engine = DiagEngine.load(text);
        check(engine.ruleCount() >= 500, "规则数应 >= 500，实际 " + engine.ruleCount());
        java.util.Set<String> causes = new java.util.HashSet<String>();
        for (String line : text.split("\n", -1)) {
            if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
            if (line.trim().length() == 0 || line.trim().startsWith("#")) continue;
            String[] f = line.split("\t", -1);
            if (f.length != 8) continue;
            causes.add(f[2].trim());
        }
        check(!causes.isEmpty(), "规则库没有解析出 cause");
        for (String cause : causes) {
            check(DiagEngine.isKnownCause(cause), "规则库出现未知 cause：" + cause);
            SelfHealPlan.Plan p = SelfHealPlan.fromCause(cause, null, null,
                    new SelfHealPlan.Facts());
            check(!p.hasExecutableActions(), cause + " 空状态下不应有可执行安全动作");
            check(!p.causeAutoFixable, cause + " 空状态下不应标为可自动修复");
            check(p.causeVerdict.indexOf("无安全自动修复") >= 0, cause + " 空状态必须明示无安全自动修复");
        }
    }

    private static void testCauseMapping() {
        String[] noSafe = {DiagEngine.OFFSET, DiagEngine.SYMBOL, DiagEngine.FIXED,
                DiagEngine.DRIVER, DiagEngine.MOUNT, DiagEngine.PATCH_CONFLICT,
                DiagEngine.VENDOR, DiagEngine.PERM, DiagEngine.UNKNOWN};
        for (String cause : noSafe) {
            SelfHealPlan.Plan p = SelfHealPlan.fromCause(cause, "建议只读核对", "下一步",
                    new SelfHealPlan.Facts());
            check(!p.causeAutoFixable, cause + " 不应有自动修复");
            check(!p.hasExecutableActions(), cause + " 空事实不应有可执行动作");
            check(p.causeVerdict.indexOf("无安全自动修复") >= 0, cause + " 必须明示无安全自动修复");
            check(p.describe().indexOf("无安全自动修复") >= 0, cause + " 说明要含无安全自动修复");
            check(p.buttonReason().length() > 0, cause + " 置灰要有通俗原因");
            check(p.manualNote.indexOf("不执行任意命令") >= 0, cause + " 必须说明不执行任意命令");
        }
        // 即使本应用有可恢复记录，OFFSET 这类原因本身仍明确“无安全自动修复”。
        SelfHealPlan.Facts all = allFacts();
        SelfHealPlan.Plan offset = SelfHealPlan.fromCause(DiagEngine.OFFSET, "建议", "下一步", all);
        check(!offset.causeAutoFixable, "OFFSET 原因本身不得被判为可自动修复");
        check(offset.causeVerdict.indexOf("无安全自动修复") >= 0, "OFFSET 结论仍须无安全自动修复");
        check(offset.hasExecutableActions(), "本应用有记录时可另列本应用恢复动作");
        check(offset.manualNote.indexOf("不修改内核/挂载/SELinux policy/模块/系统分区") >= 0,
                "OFFSET 说明必须列出禁区");

        SelfHealPlan.Facts sel = new SelfHealPlan.Facts();
        sel.selinuxSnapshotPresent = true;
        sel.selinuxEnforcingSnapshot = true;
        sel.rootChannelReady = true;
        SelfHealPlan.Plan selinux = SelfHealPlan.fromCause(DiagEngine.SELINUX, "建议", "下一步", sel);
        check(selinux.causeAutoFixable, "SELinux 有 Enforcing 快照且有 Root 通道应可安全恢复");
        SelfHealPlan.Action sa = find(selinux, SelfHealPlan.RESTORE_SELINUX_ENFORCING);
        check(sa != null && sa.enabled && sa.causeRelevant, "应启用 SELinux 安全恢复动作");
        check(sa != null && RecoveryPlan.RESTORE_SELINUX.equals(sa.mappedStep),
                "SELinux 动作应映射到 RecoveryCoordinator 的 RESTORE_SELINUX 步骤");

        SelfHealPlan.Facts noSnap = new SelfHealPlan.Facts();
        noSnap.rootChannelReady = true;
        SelfHealPlan.Plan selNo = SelfHealPlan.fromCause(DiagEngine.SELINUX, "建议", "下一步", noSnap);
        check(!selNo.causeAutoFixable, "没有 Enforcing 快照不得自动修复");
        check(!selNo.hasExecutableActions(), "没有快照时没有可执行动作");
        check(selNo.causeVerdict.indexOf("无安全自动修复") >= 0, "没有快照要明示无安全自动修复");
        SelfHealPlan.Action sa2 = find(selNo, SelfHealPlan.RESTORE_SELINUX_ENFORCING);
        check(sa2 != null && !sa2.enabled
                && sa2.disabledReason.indexOf("没有 SELinux 快照") >= 0, "应给出 SELinux 置灰原因");

        SelfHealPlan.Facts permSnap = new SelfHealPlan.Facts();
        permSnap.selinuxSnapshotPresent = true;
        permSnap.selinuxEnforcingSnapshot = false;
        permSnap.rootChannelReady = true;
        SelfHealPlan.Plan perm = SelfHealPlan.fromCause(DiagEngine.SELINUX, "建议", "下一步", permSnap);
        check(!perm.causeAutoFixable, "快照不是 Enforcing 时不得自动恢复");
        SelfHealPlan.Action sa3 = find(perm, SelfHealPlan.RESTORE_SELINUX_ENFORCING);
        check(sa3 != null && !sa3.enabled
                && sa3.disabledReason.indexOf("不是 Enforcing") >= 0, "非 Enforcing 快照要拒绝并说明");
    }

    private static void testAvailability() {
        SelfHealPlan.Facts f = new SelfHealPlan.Facts();
        f.sessionActive = true;
        SelfHealPlan.Plan p = SelfHealPlan.fromCause(DiagEngine.OFFSET, null, null, f);
        check(find(p, SelfHealPlan.CANCEL_SESSION).enabled, "限时会话存在时应可取消");

        f = new SelfHealPlan.Facts();
        f.capabilityApplied = true;
        f.capabilityBootUnchanged = true;
        p = SelfHealPlan.fromCause(DiagEngine.OFFSET, null, null, f);
        check(!find(p, SelfHealPlan.ROLLBACK_CAPABILITY).enabled, "没有 Root 通道记录不能回滚能力包");
        f.rootChannelReady = true;
        p = SelfHealPlan.fromCause(DiagEngine.OFFSET, null, null, f);
        check(find(p, SelfHealPlan.ROLLBACK_CAPABILITY).enabled, "能力包+Root 通道应可回滚");
        f.capabilityBootUnchanged = false;
        p = SelfHealPlan.fromCause(DiagEngine.OFFSET, null, null, f);
        check(!find(p, SelfHealPlan.ROLLBACK_CAPABILITY).enabled
                && find(p, SelfHealPlan.ROLLBACK_CAPABILITY).disabledReason.indexOf("上次开机") >= 0,
                "跨开机能力包记录不得回滚");

        f = new SelfHealPlan.Facts();
        f.tunerBackup = true;
        p = SelfHealPlan.fromCause(DiagEngine.OFFSET, null, null, f);
        check(!find(p, SelfHealPlan.RESTORE_TUNER_BACKUP).enabled, "没有 Root 通道不能恢复 Tuner");
        f.rootChannelReady = true;
        p = SelfHealPlan.fromCause(DiagEngine.OFFSET, null, null, f);
        check(find(p, SelfHealPlan.RESTORE_TUNER_BACKUP).enabled, "Tuner 备份+Root 通道可恢复");
        check(RecoveryPlan.RESTORE_TUNER.equals(
                find(p, SelfHealPlan.RESTORE_TUNER_BACKUP).mappedStep), "应映射 RESTORE_TUNER");

        f = new SelfHealPlan.Facts();
        f.automationBaseline = true;
        p = SelfHealPlan.fromCause(DiagEngine.OFFSET, null, null, f);
        check(!find(p, SelfHealPlan.RESTORE_AUTOMATION_BASELINE).enabled, "无 Root 通道不能恢复自动化基线");
        f.rootChannelReady = true;
        p = SelfHealPlan.fromCause(DiagEngine.OFFSET, null, null, f);
        check(find(p, SelfHealPlan.RESTORE_AUTOMATION_BASELINE).enabled, "自动化基线+Root 通道可恢复");
        check(!SelfHealRunnerLogic.isCoordinatorAction(SelfHealPlan.RESTORE_AUTOMATION_BASELINE),
                "自动化基线由 Tuner 单独恢复，不走 RecoveryCoordinator");

        f = new SelfHealPlan.Facts();
        f.ownDaemonRunning = true;
        p = SelfHealPlan.fromCause(DiagEngine.OFFSET, null, null, f);
        SelfHealPlan.Action stop = find(p, SelfHealPlan.STOP_OWN_DAEMON);
        check(stop != null && stop.enabled, "rootd 运行时停止动作不需要 Root 通道");
        check(RecoveryPlan.STOP_ROOTD.equals(stop.mappedStep), "停止 rootd 应映射 STOP_ROOTD");

        SelfHealPlan.Facts none = new SelfHealPlan.Facts();
        p = SelfHealPlan.fromCause(DiagEngine.OFFSET, null, null, none);
        check(p.actions.isEmpty() && p.buttonReason().indexOf("没有安全自动修复") >= 0,
                "无状态时应无动作并给出置灰原因");
    }

    private static void testMemoryPriority() {
        String dk = "hash-device";
        LocalMemory memory = LocalMemory.empty();
        memory.record(dk, SelfHealPlan.RESTORE_AUTOMATION_BASELINE, SelfHealPlan.MEMORY_ENGINE, true, 1000L);
        memory.record(dk, SelfHealPlan.RESTORE_AUTOMATION_BASELINE, SelfHealPlan.MEMORY_ENGINE, true, 3000L);
        memory.record(dk, SelfHealPlan.ROLLBACK_CAPABILITY, SelfHealPlan.MEMORY_ENGINE, true, 2000L);
        memory.record(dk, SelfHealPlan.STOP_OWN_DAEMON, SelfHealPlan.MEMORY_ENGINE, true, 4000L);
        memory.record(dk, "5.10-test-release", "ghostlock", true, 5000L);

        SelfHealPlan.Facts f = new SelfHealPlan.Facts();
        f.sessionActive = true;
        f.capabilityApplied = true;
        f.automationBaseline = true;
        f.tunerBackup = true;
        f.ownDaemonRunning = true;
        f.rootChannelReady = true;
        f.memory = memory;
        f.deviceKey = dk;
        SelfHealPlan.Plan p = SelfHealPlan.fromCause(DiagEngine.OFFSET, null, null, f);
        List<SelfHealPlan.Action> en = p.enabledActions();
        check(en.size() == 5, "应列出 5 个可执行安全动作，实际 " + en.size());
        check(SelfHealPlan.RESTORE_AUTOMATION_BASELINE.equals(en.get(0).id),
                "成功 2 次的动作应优先展示，实际 " + en.get(0).id);
        check(SelfHealPlan.STOP_OWN_DAEMON.equals(en.get(1).id),
                "同成功次数按最近成功时间：停止 rootd 最近，实际 " + en.get(1).id);
        check(SelfHealPlan.ROLLBACK_CAPABILITY.equals(en.get(2).id),
                "同成功次数按最近成功时间：能力包回滚其次，实际 " + en.get(2).id);
        check(find(p, SelfHealPlan.RESTORE_AUTOMATION_BASELINE).successCount == 2,
                "应展示历史成功次数");
        check(find(p, SelfHealPlan.RESTORE_AUTOMATION_BASELINE).lastSuccessAt == 3000L,
                "应展示最近成功时间");
        check(find(p, SelfHealPlan.RESTORE_AUTOMATION_BASELINE).memoryText().indexOf("历史成功 2 次") >= 0,
                "动作说明应含成功记忆");
        check(p.strategyNote.indexOf("ghostlock") >= 0
                && p.strategyNote.indexOf("5.10-test-release") >= 0,
                "应只读复用现有 profile 成功记忆");
        check(p.strategyNote.indexOf("不自动执行") >= 0, "成功记忆只作提示，不自动执行");

        SelfHealPlan.Facts g = new SelfHealPlan.Facts();
        g.selinuxSnapshotPresent = true;
        g.selinuxEnforcingSnapshot = false; // 禁用
        g.rootChannelReady = true;
        g.memory = LocalMemory.empty();
        g.deviceKey = dk;
        g.memory.record(dk, SelfHealPlan.RESTORE_SELINUX_ENFORCING, SelfHealPlan.MEMORY_ENGINE, true, 9999L);
        g.capabilityApplied = true;
        g.capabilityBootUnchanged = true;
        SelfHealPlan.Plan q = SelfHealPlan.fromCause(DiagEngine.OFFSET, null, null, g);
        check(q.enabledActions().get(0).id.equals(SelfHealPlan.ROLLBACK_CAPABILITY),
                "禁用的动作即使有成功记忆也不能排到可执行动作前");
    }

    private static void testConfirmAndForbiddenFields(File root) throws Exception {
        SelfHealPlan.Facts f = allFacts();
        SelfHealPlan.Plan p = SelfHealPlan.fromCause(DiagEngine.SELINUX, "建议", "下一步", f);
        String confirm = p.confirmText();
        check(confirm.indexOf("只恢复本应用自己的记录，不碰模块/系统分区/SELinux policy") >= 0,
                "确认文案必须含范围声明");
        check(confirm.indexOf("确认后才会执行") >= 0, "确认文案必须要求明确确认");
        check(confirm.indexOf("失败/跳过不会说成成功") >= 0, "确认文案要说明如实报告");
        String[] banned = {"sh -c", "su -c", "| sh", "&&", "`", "$(",
                "Runtime.getRuntime", "ProcessBuilder", "insmod", "mount -o",
                "setenforce", "chmod", "rm -rf", "ksud"};
        for (String b : banned) {
            check(confirm.indexOf(b) < 0, "确认文案不得包含危险动作片段：" + b);
            check(p.describe().indexOf(b) < 0, "计划说明不得包含危险动作片段：" + b);
        }
        // 禁用/无可执行动作的确认文案也不能包含命令。
        SelfHealPlan.Plan empty = SelfHealPlan.fromCause(DiagEngine.OFFSET, null, null,
                new SelfHealPlan.Facts());
        check(empty.confirmText().indexOf("没有可执行的安全动作") >= 0, "空计划确认文案要明示无动作");
        check(empty.confirmText().indexOf("sh -c") < 0, "空计划确认文案不得有命令");

        // 反射确认没有 command/shell/cmd/script/argv/exec 字段或危险方法。
        Class<?>[] classes = {SelfHealPlan.Action.class, SelfHealPlan.Plan.class,
                SelfHealPlan.Facts.class, SelfHealRunnerLogic.Item.class};
        for (Class<?> c : classes) {
            for (java.lang.reflect.Field field : c.getDeclaredFields()) {
                String n = field.getName().toLowerCase(java.util.Locale.ROOT);
                check(n.indexOf("command") < 0 && n.indexOf("shell") < 0 && n.indexOf("cmd") < 0
                                && n.indexOf("argv") < 0 && n.indexOf("exec") < 0
                                && !java.util.regex.Pattern.compile("(^|_)script($|_)")
                                        .matcher(n).find(),
                        c.getSimpleName() + " 不允许命令字段：" + field.getName());
            }
        }
        for (String id : SelfHealPlan.WHITELIST) {
            check(id.matches("[a-z][a-z0-9_]*"), "白名单 id 只能是固定标识符：" + id);
            check(!SelfHealRunnerLogic.isWhitelisted("shell"), "shell 不在白名单");
            check(!SelfHealRunnerLogic.isWhitelisted("exec"), "exec 不在白名单");
        }

        // 源码级检查：SelfHeal* 不得出现任意命令执行入口。
        File src = new File(root, "src/com/dsh/perf/root");
        String[] files = {"SelfHealPlan.java", "SelfHealRunnerLogic.java", "SelfHealRunner.java"};
        String[] forbiddenSource = {"Runtime.getRuntime", "new ProcessBuilder(", "ProcessBuilder(",
                ".exec(", "sh -c", "su -c", "setenforce", "insmod", "mount -o", "rm -rf"};
        for (String name : files) {
            String text = new String(Files.readAllBytes(new File(src, name).toPath()),
                    StandardCharsets.UTF_8);
            for (String bad : forbiddenSource) {
                check(text.indexOf(bad) < 0, name + " 源码不得包含：" + bad);
            }
        }
    }

    private static void testRedactionAndNoLogs() {
        String raw = "avc: denied serialno=ABC1234567890 ip 10.1.2.3 android_id=1234abcd56";
        DiagEngine.Finding finding = new DiagEngine.Finding("D001", "selinux",
                DiagEngine.SELINUX, 5, 80, true, raw, "建议", "下一步");
        DiagEngine.Report report = new DiagEngine.Report(DiagEngine.SELINUX, "建议", "下一步",
                1, 1, "hash", Arrays.asList(finding), new ArrayList<String>());
        SelfHealPlan.Plan p = SelfHealPlan.fromReport(report, allFacts());
        String all = p.describe() + "\n" + p.confirmText();
        check(all.indexOf("ABC1234567890") < 0, "计划不得包含原始设备序列号/日志原文");
        check(all.indexOf("10.1.2.3") < 0, "计划不得包含原始 IP");
        check(all.indexOf("android_id=1234abcd56") < 0, "计划不得包含原始 Android ID");
        check(all.indexOf("avc: denied") < 0, "计划不得包含日志原文摘录");

        // Runner 结果文案的脱敏与截断。
        String cleaned = SelfHealRunnerLogic.sanitize(
                "serialno=ABC1234567890\n10.1.2.3  " + repeat("x", 400), 80);
        check(cleaned.indexOf("ABC1234567890") < 0, "sanitize 必须脱敏序列号");
        check(cleaned.indexOf("10.1.2.3") < 0, "sanitize 必须脱敏 IP");
        check(cleaned.indexOf('\n') < 0, "sanitize 必须压平换行");
        check(cleaned.length() <= 81, "sanitize 必须截断");

        List<SelfHealRunnerLogic.Item> items = new ArrayList<SelfHealRunnerLogic.Item>();
        items.add(SelfHealRunnerLogic.item("cancel_session", "取消限时会话",
                SelfHealRunnerLogic.STATUS_OK, "已取消 serialno=ABC1234567890"));
        items.add(SelfHealRunnerLogic.item("restore_tuner_backup", "恢复 Tuner 备份",
                SelfHealRunnerLogic.STATUS_FAIL, "回滚异常\n" + repeat("y", 500)));
        String summary = SelfHealRunnerLogic.summary(items);
        String text = SelfHealRunnerLogic.reportText(p, items, summary);
        check(text.indexOf("ABC1234567890") < 0, "结果文本不得包含序列号");
        check(text.indexOf("回滚异常") >= 0 && text.indexOf("未完成") >= 0, "失败要逐项报告");
        String detail = SelfHealRunnerLogic.securityDetail(p, items, summary);
        check(detail.indexOf("ABC1234567890") < 0, "安全日志摘要不得包含序列号");
        check(detail.indexOf('\n') < 0, "安全日志摘要应为单行");
    }

    private static void testSelectionAndMapping() {
        SelfHealPlan.Plan p = SelfHealPlan.fromCause(DiagEngine.OFFSET, null, null, allFacts());
        SelfHealRunnerLogic.Selection sel = SelfHealRunnerLogic.select(p,
                Arrays.asList(SelfHealPlan.ROLLBACK_CAPABILITY, "shell",
                        "does_not_exist", SelfHealPlan.ROLLBACK_CAPABILITY,
                        SelfHealPlan.RESTORE_TUNER_BACKUP));
        check(sel.actions.size() == 2, "只应选中白名单内且可执行的两个动作");
        boolean shellRejected = false;
        boolean missingRejected = false;
        for (SelfHealRunnerLogic.Item r : sel.rejected) {
            if ("shell".equals(r.id) && r.detail.indexOf("不在安全动作白名单") >= 0) shellRejected = true;
            if ("does_not_exist".equals(r.id) && r.status.equals(SelfHealRunnerLogic.STATUS_SKIP)) {
                missingRejected = true;
            }
        }
        check(shellRejected, "任意命令名必须在白名单复查时被拒绝");
        check(missingRejected, "不存在的动作必须被忽略并说明");
        check(sel.actions.size() + sel.rejected.size() == 4, "重复请求应去重");

        SelfHealPlan.Facts f = new SelfHealPlan.Facts();
        f.tunerBackup = true; // 没 Root 通道 → 禁用
        SelfHealPlan.Plan q = SelfHealPlan.fromCause(DiagEngine.OFFSET, null, null, f);
        SelfHealRunnerLogic.Selection s2 = SelfHealRunnerLogic.select(q,
                Arrays.asList(SelfHealPlan.RESTORE_TUNER_BACKUP));
        check(s2.actions.isEmpty() && s2.rejected.size() == 1
                && s2.rejected.get(0).detail.indexOf("当前不可执行") >= 0,
                "执行前复查发现不满足条件的动作必须跳过");

        SelfHealRunnerLogic.Selection all = SelfHealRunnerLogic.select(p, null);
        check(all.actions.size() == p.enabledActions().size(), "未指定请求时取计划全部可执行动作");

        check(SelfHealPlan.CANCEL_SESSION.equals(
                SelfHealRunnerLogic.actionIdForRecoveryStep(RecoveryPlan.CANCEL_SESSION)), "映射 CANCEL_SESSION");
        check(SelfHealPlan.ROLLBACK_CAPABILITY.equals(
                SelfHealRunnerLogic.actionIdForRecoveryStep(RecoveryPlan.ROLLBACK_CAPABILITY)), "映射 ROLLBACK");
        check(SelfHealPlan.RESTORE_TUNER_BACKUP.equals(
                SelfHealRunnerLogic.actionIdForRecoveryStep(RecoveryPlan.RESTORE_TUNER)), "映射 TUNER");
        check(SelfHealPlan.RESTORE_SELINUX_ENFORCING.equals(
                SelfHealRunnerLogic.actionIdForRecoveryStep(RecoveryPlan.RESTORE_SELINUX)), "映射 SELINUX");
        check(SelfHealPlan.STOP_OWN_DAEMON.equals(
                SelfHealRunnerLogic.actionIdForRecoveryStep(RecoveryPlan.STOP_ROOTD)), "映射 ROOTD");
        check(SelfHealRunnerLogic.actionIdForRecoveryStep(RecoveryPlan.CLEAR_ROOT_PREFS).length() == 0,
                "clear_root_prefs 不在白名单动作中");
        check(SelfHealRunnerLogic.actionIdForRecoveryStep("arbitrary").length() == 0,
                "任意步骤 id 不得映射为动作");

        // 所有计划动作的映射步骤都必须是 RecoveryPlan 里有定义的步骤（自动化基线除外）。
        for (SelfHealPlan.Action a : p.actions) {
            if (SelfHealPlan.RESTORE_AUTOMATION_BASELINE.equals(a.id)) continue;
            check(RecoveryPlan.step(a.mappedStep) != null,
                    "动作映射到 RecoveryCoordinator 已知步骤：" + a.id + " -> " + a.mappedStep);
        }
    }

    private static void testSummaryDoesNotLie() {
        List<SelfHealRunnerLogic.Item> okSkip = new ArrayList<SelfHealRunnerLogic.Item>();
        okSkip.add(item("cancel_session", SelfHealRunnerLogic.STATUS_OK));
        okSkip.add(item("restore_tuner_backup", SelfHealRunnerLogic.STATUS_SKIP));
        String s = SelfHealRunnerLogic.summary(okSkip);
        check(s.indexOf("部分完成") >= 0 && s.indexOf("不能视为全部完成") >= 0,
                "有跳过项不能说全部完成");
        check(!s.equals("安全恢复完成：成功 1 项，失败 0 项，跳过 0 项。"), "有跳过不能报全成功");

        List<SelfHealRunnerLogic.Item> failed = new ArrayList<SelfHealRunnerLogic.Item>();
        failed.add(item("cancel_session", SelfHealRunnerLogic.STATUS_OK));
        failed.add(item("restore_tuner_backup", SelfHealRunnerLogic.STATUS_FAIL));
        String sf = SelfHealRunnerLogic.summary(failed);
        check(sf.indexOf("未完成") >= 0 && sf.indexOf("不能视为成功") >= 0, "有失败必须说未完成");
        check(sf.indexOf("恢复完成") < 0, "有失败不得出现恢复完成");

        List<SelfHealRunnerLogic.Item> allOk = new ArrayList<SelfHealRunnerLogic.Item>();
        allOk.add(item("cancel_session", SelfHealRunnerLogic.STATUS_OK));
        allOk.add(item("stop_own_daemon", SelfHealRunnerLogic.STATUS_OK));
        String so = SelfHealRunnerLogic.summary(allOk);
        check(so.indexOf("安全恢复完成") >= 0 && so.indexOf("失败 0 项") >= 0, "全部成功才报完成");

        List<SelfHealRunnerLogic.Item> onlySkip = new ArrayList<SelfHealRunnerLogic.Item>();
        onlySkip.add(item("plan", SelfHealRunnerLogic.STATUS_SKIP));
        String ss = SelfHealRunnerLogic.summary(onlySkip);
        check(ss.indexOf("没有执行可用的安全动作") >= 0, "全跳过要说没有执行");
    }

    private static void testRefresh() {
        SelfHealPlan.Facts old = new SelfHealPlan.Facts();
        old.selinuxSnapshotPresent = false;
        SelfHealPlan.Plan p = SelfHealPlan.fromCause(DiagEngine.SELINUX, "建议", "下一步", old);
        check(!p.hasExecutableActions(), "旧计划没有可执行动作");
        SelfHealPlan.Facts fresh = new SelfHealPlan.Facts();
        fresh.selinuxSnapshotPresent = true;
        fresh.selinuxEnforcingSnapshot = true;
        fresh.rootChannelReady = true;
        SelfHealPlan.Plan refreshed = SelfHealPlan.refresh(p, fresh);
        check(refreshed.causeAutoFixable && refreshed.hasExecutableActions(),
                "最新状态满足条件后复查应变为可执行");
        check(DiagEngine.SELINUX.equals(refreshed.cause), "复查保留原因");
        check("建议".equals(refreshed.advice) && "下一步".equals(refreshed.next), "复查保留建议文案");

        SelfHealPlan.Plan back = SelfHealPlan.refresh(refreshed, new SelfHealPlan.Facts());
        check(!back.hasExecutableActions(), "最新状态不满足时复查应变为不可执行");
    }

    private static SelfHealPlan.Facts allFacts() {
        SelfHealPlan.Facts f = new SelfHealPlan.Facts();
        f.sessionActive = true;
        f.capabilityApplied = true;
        f.capabilityBootUnchanged = true;
        f.automationBaseline = true;
        f.tunerBackup = true;
        f.selinuxSnapshotPresent = true;
        f.selinuxEnforcingSnapshot = true;
        f.ownDaemonRunning = true;
        f.rootChannelReady = true;
        return f;
    }

    private static SelfHealPlan.Action find(SelfHealPlan.Plan p, String id) {
        for (SelfHealPlan.Action a : p.actions) if (id.equals(a.id)) return a;
        return null;
    }

    private static SelfHealRunnerLogic.Item item(String id, String status) {
        return new SelfHealRunnerLogic.Item(id, id, status, "detail");
    }

    private static String repeat(String s, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(s);
        return b.toString();
    }

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError("失败：" + msg);
    }
}
