package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * “安全自愈”Android 侧执行器：只读本应用自己的记录/快照，只调用既有
 * RecoveryCoordinator.recover(context) 与 Tuner.restoreAutomationBaseline(context)。
 *
 * <p>不拼 shell、不调用 Runtime/ProcessBuilder、不根据日志内容生成命令；
 * 不重试内核 exploit、不改模块/系统分区/SELinux policy；没有自动重试循环或后台定时。
 * 必须在用户明确确认后、在后台工作线程调用。</p>
 */
final class SelfHealRunner {
    private SelfHealRunner() {}

    static final class Outcome {
        final SelfHealPlan.Plan plan;
        final List<SelfHealRunnerLogic.Item> items;
        final String summary;
        final String text;
        final String securityDetail;

        Outcome(SelfHealPlan.Plan plan, List<SelfHealRunnerLogic.Item> items) {
            this.plan = plan;
            this.items = Collections.unmodifiableList(
                    new ArrayList<SelfHealRunnerLogic.Item>(items == null
                            ? new ArrayList<SelfHealRunnerLogic.Item>() : items));
            this.summary = SelfHealRunnerLogic.summary(this.items);
            this.text = SelfHealRunnerLogic.reportText(plan, this.items, this.summary);
            this.securityDetail = SelfHealRunnerLogic.securityDetail(plan, this.items, this.summary);
        }

        boolean anyOk() { return SelfHealRunnerLogic.count(items, SelfHealRunnerLogic.STATUS_OK) > 0; }

        boolean anyFail() { return SelfHealRunnerLogic.count(items, SelfHealRunnerLogic.STATUS_FAIL) > 0; }

        boolean anySkip() { return SelfHealRunnerLogic.count(items, SelfHealRunnerLogic.STATUS_SKIP) > 0; }

        boolean allSucceeded() {
            return anyOk() && !anyFail() && !anySkip();
        }
    }

    /** 读取本应用当前状态与既有记忆，生成当前诊断对应的安全计划（不探测/不提权）。 */
    static SelfHealPlan.Plan plan(Context context, DiagEngine.Report report) {
        return SelfHealPlan.fromReport(report, collectFacts(context));
    }

    static SelfHealPlan.Plan planForCause(Context context, String cause, String advice, String next) {
        return SelfHealPlan.fromCause(cause, advice, next, collectFacts(context));
    }

    /**
     * 只读收集事实：不执行命令、不探测 su/Shizuku/rootd 授权，不触发任何授权提示。
     * Root 通道可用性只依据 ChannelSupervisor 最近一次持久化的探测记录，可能过期；
     * 真正执行时 RecoveryCoordinator 会重新检查。
     */
    static SelfHealPlan.Facts collectFacts(Context context) {
        SelfHealPlan.Facts f = new SelfHealPlan.Facts();
        Context app = app(context);
        if (app == null) return f;
        try {
            long deadline = SessionTimer.deadline(app);
            f.sessionActive = SessionWindow.active(deadline, System.currentTimeMillis());
        } catch (Throwable ignored) {}
        try {
            AppliedPack applied = CapabilityStore.load(app);
            f.capabilityApplied = applied != null && !applied.changes.isEmpty();
            if (f.capabilityApplied) {
                if (applied.bootId.length() == 0) {
                    f.capabilityBootUnchanged = true;
                } else {
                    String current = "";
                    try { current = BootHistory.currentBootId(); } catch (Throwable ignored) {}
                    f.capabilityBootUnchanged = current.length() > 0
                            && applied.bootId.equals(current);
                }
            }
        } catch (Throwable ignored) {}
        try { f.automationBaseline = Tuner.hasAutomationBaseline(app); } catch (Throwable ignored) {}
        try { f.tunerBackup = Tuner.hasBackup(app); } catch (Throwable ignored) {}
        try {
            SharedPreferences sp = app.getSharedPreferences("engine_guard", Context.MODE_PRIVATE);
            int enforce = sp.getInt("enforce", -1);
            f.selinuxSnapshotPresent = enforce == 0 || enforce == 1;
            f.selinuxEnforcingSnapshot = enforce == 1;
        } catch (Throwable ignored) {}
        f.ownDaemonRunning = ownDaemonAlive(app);
        try {
            ChannelSupervisor sup = ChannelRuntime.load(app);
            ChannelSupervisor.Channel primary = sup.primary();
            f.channelLabel = primary == null ? "" : primary.label();
            // rootd 已连通本身就是可用的 Root 通道（不额外探测/提权）。
            f.rootChannelReady = f.ownDaemonRunning
                    || usable(sup.status(ChannelSupervisor.Channel.ROOTD))
                    || usable(sup.status(ChannelSupervisor.Channel.SHIZUKU_SU))
                    || usable(sup.status(ChannelSupervisor.Channel.DIRECT_SU));
        } catch (Throwable ignored) {}
        try {
            f.memory = MemoryStore.load(app);
            f.deviceKey = DeviceInfo.collect(app).deviceKey();
            int fails = 0;
            for (LocalMemory.Entry e : f.memory.entriesFor(f.deviceKey)) {
                if (SelfHealPlan.MEMORY_ENGINE.equals(e.engine)) continue;
                fails += Math.max(0, e.fail);
            }
            f.recentWizardFailures = fails;
        } catch (Throwable ignored) {}
        return f;
    }

    /**
     * 执行用户已确认的安全恢复。只执行确认过的白名单动作；执行前重新读取状态复查
     * 可用性，复查不满足的项记为跳过；自动化基线走 Tuner 既有 API，其余走
     * RecoveryCoordinator.recover。逐项结果如实返回并写脱敏 SecurityLog。
     */
    static Outcome execute(Context context, SelfHealPlan.Plan plan) {
        Context app = app(context);
        List<SelfHealRunnerLogic.Item> items = new ArrayList<SelfHealRunnerLogic.Item>();
        if (app == null) {
            items.add(SelfHealRunnerLogic.item("context", "安全恢复入口",
                    SelfHealRunnerLogic.STATUS_FAIL, "缺少 Context"));
            return new Outcome(plan, items);
        }
        SelfHealPlan.Plan source = plan;
        if (source == null) {
            items.add(SelfHealRunnerLogic.item("plan", "安全恢复计划",
                    SelfHealRunnerLogic.STATUS_SKIP, "没有已确认的安全恢复计划，未执行任何动作"));
            return new Outcome(null, items);
        }

        // 1) 白名单复查：只接受确认时计划里处于可执行状态的动作。
        List<String> confirmedIds = new ArrayList<String>();
        for (SelfHealPlan.Action a : source.enabledActions()) confirmedIds.add(a.id);
        SelfHealRunnerLogic.Selection confirmed = SelfHealRunnerLogic.select(source, confirmedIds);
        for (SelfHealRunnerLogic.Item r : confirmed.rejected) items.add(r);

        // 2) 执行前重新读取本应用状态，复查可用性（不探测授权，不重试）。
        SelfHealPlan.Plan fresh = SelfHealPlan.refresh(source, collectFacts(app));
        List<String> want = new ArrayList<String>();
        for (SelfHealPlan.Action a : confirmed.actions) want.add(a.id);
        SelfHealRunnerLogic.Selection effective = SelfHealRunnerLogic.select(fresh, want);
        for (SelfHealRunnerLogic.Item r : effective.rejected) items.add(r);
        if (effective.actions.isEmpty()) {
            items.add(SelfHealRunnerLogic.item("plan", "安全恢复",
                    SelfHealRunnerLogic.STATUS_SKIP, "执行前复查没有可执行的安全动作，未执行"));
        }

        boolean automation = false;
        boolean coordinator = false;
        for (SelfHealPlan.Action a : effective.actions) {
            if (SelfHealPlan.RESTORE_AUTOMATION_BASELINE.equals(a.id)) automation = true;
            else if (SelfHealRunnerLogic.isCoordinatorAction(a.id)) coordinator = true;
        }

        // 3) 自动化基线走既有 Tuner API（放在停止 rootd 之前）。
        if (automation) {
            try {
                Tuner.Result r = Tuner.restoreAutomationBaseline(app);
                boolean ok = r != null && r.ok;
                String detail = r == null ? "恢复自动化基线没有返回结果" : r.message;
                if (!ok) detail = detail + "；基线保留，可稍后重试";
                items.add(SelfHealRunnerLogic.item(SelfHealPlan.RESTORE_AUTOMATION_BASELINE,
                        "恢复自动化基线",
                        ok ? SelfHealRunnerLogic.STATUS_OK : SelfHealRunnerLogic.STATUS_FAIL,
                        detail));
            } catch (Throwable e) {
                items.add(SelfHealRunnerLogic.item(SelfHealPlan.RESTORE_AUTOMATION_BASELINE,
                        "恢复自动化基线", SelfHealRunnerLogic.STATUS_FAIL,
                        "恢复自动化基线异常：" + e.getClass().getSimpleName() + "；基线保留"));
            }
        }

        // 4) 其余动作只走既有 RecoveryCoordinator.recover（固定顺序/快照检查/回读）。
        if (coordinator) {
            try {
                RecoveryCoordinator.Result r = RecoveryCoordinator.recover(app);
                if (r != null) {
                    for (RecoveryPlan.Item ri : r.items) {
                        String mapped = SelfHealRunnerLogic.actionIdForRecoveryStep(ri.id);
                        String id = mapped.length() > 0 ? mapped : ri.id;
                        items.add(SelfHealRunnerLogic.item(id, ri.label, ri.status, ri.detail));
                    }
                } else {
                    items.add(SelfHealRunnerLogic.item("recovery", "本应用恢复",
                            SelfHealRunnerLogic.STATUS_FAIL, "恢复入口没有返回结果"));
                }
            } catch (Throwable e) {
                items.add(SelfHealRunnerLogic.item("recovery", "本应用恢复",
                        SelfHealRunnerLogic.STATUS_FAIL,
                        "恢复入口异常：" + e.getClass().getSimpleName()));
            }
        }

        Outcome out = new Outcome(source, items);

        // 5) 成功记忆只记成功，复用现有 LocalMemory（不新造存储、不联网）。
        try {
            LocalMemory memory = MemoryStore.load(app);
            String deviceKey = DeviceInfo.collect(app).deviceKey();
            boolean changed = false;
            long now = System.currentTimeMillis();
            for (SelfHealRunnerLogic.Item it : out.items) {
                if (!SelfHealRunnerLogic.STATUS_OK.equals(it.status)) continue;
                if (!SelfHealRunnerLogic.isWhitelisted(it.id)) continue;
                memory.record(deviceKey, it.id, SelfHealPlan.MEMORY_ENGINE, true, now);
                changed = true;
            }
            if (changed) MemoryStore.save(app, memory);
        } catch (Throwable ignored) {}

        // 6) 脱敏安全日志：只写原因此因、动作 id/状态、摘要，不写日志原文/设备标识。
        try { SecurityLog.add(app, "selfheal", out.securityDetail); } catch (Throwable ignored) {}
        return out;
    }

    private static boolean usable(ChannelSupervisor.ProbeStatus s) {
        return s == ChannelSupervisor.ProbeStatus.AVAILABLE
                || s == ChannelSupervisor.ProbeStatus.COMMAND_FAILED;
    }

    private static boolean ownDaemonAlive(Context app) {
        RootDaemonClient client = null;
        try {
            if (!RootBootstrap.configFile(app).isFile()) return false;
            client = RootDaemonClient.open(app);
            return client != null && client.isAlive();
        } catch (Throwable e) {
            return false;
        } finally {
            if (client != null) try { client.close(); } catch (Throwable ignored) {}
        }
    }

    private static Context app(Context context) {
        if (context == null) return null;
        try {
            Context c = context.getApplicationContext();
            return c == null ? context : c;
        } catch (Throwable e) {
            return context;
        }
    }
}
