package com.dsh.perf.root;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.EnumMap;
import java.util.List;

/** 0.11.0 一键提权向导骨架：检测 -> 匹配 -> 执行 -> 校验 -> 回滚/清理。 */
public class EngineWizardActivity extends Activity {
    private static final WizardStateMachine.State[] FLOW_ORDER = {
            WizardStateMachine.State.DETECT,
            WizardStateMachine.State.PREPARE,
            WizardStateMachine.State.SNAPSHOT,
            WizardStateMachine.State.INJECT,
            WizardStateMachine.State.VERIFY,
            WizardStateMachine.State.AUTHORIZE
    };

    private TextView stepView;
    private TextView recommendView;
    private TextView candidateView;
    private TextView logView;
    private Button runButton;
    private Button probeButton;
    private RootEngine chosen;
    private String chosenProfile = "";
    private List<RootEngine.Probe> probes;
    private boolean busy = false;
    private boolean probed = false;
    private DeviceInfo deviceInfo;
    private LocalMemory memory;
    private String deviceKey = "";
    private final StringBuilder logBuffer = new StringBuilder();
    private final EnumMap<WizardStateMachine.State, String> flowLines =
            new EnumMap<WizardStateMachine.State, String>(WizardStateMachine.State.class);
    private String cleanupLine = "未触发";

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        if (!AppIntegrity.isOfficial(this)) {
            Ui.toast(this, "非官方签名，已禁用一键提权");
            finish();
            return;
        }
        ShizukuBridge.init(getApplicationContext());
        RootBridge.init(getApplicationContext());
        deviceInfo = DeviceInfo.collect(this);
        deviceKey = deviceInfo.deviceKey();
        memory = MemoryStore.load(this);
        setContentView(Ui.backgroundWrap(this, Ui.scroll(this, buildPage())));
        startProbe();
    }

    private View buildPage() {
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        page.addView(back);
        page.addView(Ui.dim(this, "提权tools · 0.35.2"));
        page.addView(Ui.title(this, "一键提权向导"));
        page.addView(Ui.dim(this, "状态机：检测匹配 → 准备 → 快照 → 注入 → 校验 → 授权确认 → 回滚/清理；每步有超时与失败记录，注入不自动重试。"), Ui.mp(this, 2));

        LinearLayout steps = Ui.card(this);
        steps.addView(Ui.h2(this, "流程"));
        stepView = Ui.tv(this,
                "① 检测与匹配：等待开始…\n② 准备：等待检测\n③ 快照：等待\n④ 注入：等待确认\n⑤ 校验：等待\n⑥ 授权：等待\n⑦ 回滚/清理：未触发",
                12.5f, Ui.C_TEXT);
        stepView.setLineSpacing(Ui.dp(this, 4), 1.1f);
        steps.addView(stepView, Ui.mp(this, 4));
        page.addView(steps, Ui.mp(this, 12));

        LinearLayout rec = Ui.card(this);
        rec.addView(Ui.h2(this, "推荐与探测"));
        recommendView = Ui.tv(this, "正在探测可用引擎…", 12.5f, Ui.C_DIM);
        recommendView.setTextIsSelectable(true);
        rec.addView(recommendView, Ui.mp(this, 4));
        page.addView(rec, Ui.mp(this, 12));

        LinearLayout cand = Ui.card(this);
        cand.addView(Ui.h2(this, "自适应候选 profile（只读）"));
        cand.addView(Ui.dim(this, ProfileMatcher.describeLimits()), Ui.mp(this, 2));
        candidateView = Ui.tv(this, "正在按内核版本与本机成功记忆排序…", 12, Ui.C_DIM);
        candidateView.setTextIsSelectable(true);
        cand.addView(candidateView, Ui.mp(this, 4));
        page.addView(cand, Ui.mp(this, 12));

        LinearLayout logCard = Ui.card(this);
        logCard.addView(Ui.h2(this, "实时日志"));
        logView = Ui.tv(this, "", 11.5f, Ui.C_DIM);
        logView.setTypeface(android.graphics.Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        logCard.addView(logView, Ui.mp(this, 4));
        page.addView(logCard, Ui.mp(this, 12));

        LinearLayout actions = Ui.row(this);
        runButton = Ui.button(this, "一键执行", true);
        runButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmRun(); }
        });
        probeButton = Ui.button(this, "重新检测", false);
        probeButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { startProbe(); }
        });
        actions.addView(runButton, Ui.wp(this, 1f, 0));
        actions.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 10), 1));
        actions.addView(probeButton, Ui.wp(this, 1f, 0));
        page.addView(actions, Ui.mp(this, 14));
        runButton.setEnabled(false);
        Ui.setEnabled(runButton, false);
        return page;
    }

    private void startProbe() {
        if (busy) return;
        busy = true;
        probed = false;
        Ui.setEnabled(runButton, false);
        Ui.setEnabled(probeButton, false);
        recommendView.setText("正在探测 GhostLock、Shizuku/ADB 与当前 Root 通道…");
        stepView.setText(
                "① 检测与匹配：探测中…\n② 准备：等待检测\n③ 快照：等待\n④ 注入：等待确认\n⑤ 校验：等待\n⑥ 授权：等待\n⑦ 回滚/清理：未触发");
        new Thread(new Runnable() {
            public void run() {
                final List<RootEngine.Probe> ps = EngineRegistry.probeAll(EngineWizardActivity.this);
                final RootEngine pick = EngineRegistry.recommend(ps);
                ProfileMatcher.Result ranked = null;
                try {
                    List<String> releases = GhostRoot.profileReleases(EngineWizardActivity.this);
                    ranked = ProfileMatcher.rank(deviceInfo.kernel, releases, deviceInfo.soc, memory, deviceKey);
                } catch (Throwable ignored) {}
                final ProfileMatcher.Result franked = ranked;
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        probed = true;
                        probes = ps;
                        chosen = pick;
                        chosenProfile = "";
                        if (chosen != null) {
                            for (RootEngine.Probe p : ps) {
                                if (chosen.id().equals(p.engineId)) {
                                    chosenProfile = p.profile == null ? "" : p.profile;
                                    break;
                                }
                            }
                        }
                        Ui.setEnabled(probeButton, true);
                        boolean canRun = chosen != null && "ghostlock".equals(chosen.id());
                        Ui.setEnabled(runButton, canRun);
                        StringBuilder sb = new StringBuilder();
                        if (ps.isEmpty()) sb.append("没有探测结果。\n");
                        for (RootEngine.Probe p : ps) {
                            sb.append(p.available ? "● " : "○ ").append(p.name)
                                    .append("  [").append(p.available ? "可用" : "不可用").append("]\n")
                                    .append("   ").append(p.detail).append("\n");
                            if (p.profile.length() > 0) sb.append("   profile：").append(p.profile).append("\n");
                        }
                        if (chosen == null) sb.append("\n没有可用引擎；请检查 Shizuku 授权或内核 profile。");
                        else if ("temp-root".equals(chosen.id())) sb.append("\n推荐：当前已有临时 Root，不重复执行注入。");
                        else if ("ghostlock".equals(chosen.id())) sb.append("\n推荐：GhostLock（临时 Root，高风险，重启失效）。");
                        else sb.append("\n推荐：Shizuku/ADB 降级通道（不执行内核注入，可去工具箱/终端使用）。");
                        recommendView.setText(sb.toString());
                        stepView.setText("① 检测与匹配：完成（"
                                + (chosen == null ? "无可用引擎" : chosen.displayName())
                                + "）\n② 准备：等待确认\n③ 快照：等待\n④ 注入：等待确认\n⑤ 校验：等待\n⑥ 授权：等待\n⑦ 回滚/清理：未触发");
                        candidateView.setText(formatCandidates(franked));
                    }
                });
            }
        }).start();
    }

    private static String formatCandidates(ProfileMatcher.Result result) {
        if (result == null) return "无法读取内置 profile 索引或解析当前内核。";
        StringBuilder sb = new StringBuilder();
        if (result.candidates.isEmpty()) {
            sb.append("没有可比较的内置 profile。\n");
        } else {
            for (int i = 0; i < result.candidates.size(); i++) {
                ProfileMatcher.Candidate c = result.candidates.get(i);
                sb.append(i + 1).append(". [").append(c.score).append("] ")
                        .append(c.confidence).append('\n');
                sb.append("   ").append(c.release).append('\n');
                for (String reason : c.reasons) sb.append("   · ").append(reason).append('\n');
                sb.append('\n');
            }
        }
        sb.append(result.note);
        return sb.toString().trim();
    }

    private void confirmRun() {
        if (busy || chosen == null) return;
        if (!"ghostlock".equals(chosen.id())) {
            String title = "temp-root".equals(chosen.id()) ? "当前已有临时 Root" : "没有可执行的临时 Root 引擎";
            String msg = "temp-root".equals(chosen.id())
                    ? "当前开机已经检测到 shell su 临时 Root，不建议重复执行漏洞链；可以直接使用终端/模块。"
                    : "当前没有精确匹配的 GhostLock profile。Shizuku/ADB 只能作为 shell 降级通道，不能执行内核注入。";
            new GlassSheet.Builder(this)
                    .setTitle(title)
                    .setMessage(msg)
                    .setNegativeButton("取消", null)
                    .setPositiveButton("去工具箱", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            startActivity(new android.content.Intent(EngineWizardActivity.this, ToolboxActivity.class));
                        }
                    }).show();
            return;
        }
        SlideConfirmDialog.show(this, "确认一键提权？",
                "将执行内置 GhostLock/KernelSU late-load 链，可能触发内核 panic、硬重启、热重启或数据丢失；临时 Root 仅当前开机有效。\n\n"
                        + "执行前会保存 SELinux/启动快照；失败后会尝试恢复 SELinux 和清理残留。\n\n"
                        + "如果缺少 ksud，本应用会联网下载官方 ksud 并做 SHA-256 校验，再准备本机 selfroot wrapper；"
                        + "不要求你先安装 KernelSU 管理器。\n\n"
                        + "若设备上已有 Root 或本次开机已运行过同一引擎，重复执行风险更高。",
                "向右滑动开始执行",
                new Runnable() { public void run() { runWizard(); } });
    }

    private void runWizard() {
        if (busy || chosen == null) return;
        busy = true;
        Ui.setEnabled(runButton, false);
        Ui.setEnabled(probeButton, false);
        SecurityLog.add(this, "root-wizard", "start " + chosen.id());
        logBuffer.setLength(0);
        logView.setText("");
        initFlowForRun();
        final RootEngine engine = chosen;
        final String profile = chosenProfile;
        new Thread(new Runnable() {
            public void run() {
                final Attempt attempt = new Attempt(engine, profile, deviceInfo.kernel);
                WizardStateMachine.Outcome outcome = null;
                try {
                    outcome = new WizardStateMachine().run(
                            new WizardStateMachine.Step() {
                                public WizardStateMachine.StepResult run(
                                        WizardStateMachine.State state, int attemptNo) throws Exception {
                                    return runWizardStep(engine, attempt, state);
                                }
                            },
                            new WizardStateMachine.Cleanup() {
                                public void run(WizardStateMachine.State failedAt,
                                                WizardStateMachine.StepResult failure,
                                                boolean success) throws Exception {
                                    runWizardCleanup(engine, attempt, success);
                                }
                            },
                            new WizardStateMachine.Observer() {
                                public void onEnter(WizardStateMachine.State state, int attemptNo) {
                                    setFlowOnUi(state, "进行中（第 " + attemptNo + " 次）");
                                }

                                public void onResult(WizardStateMachine.State state, int attemptNo,
                                                     WizardStateMachine.StepResult result) {
                                    setFlowOnUi(state, resultText(result));
                                    if (state == WizardStateMachine.State.SNAPSHOT
                                            && result != null && result.log.length() > 0) {
                                        appendLog(result.log);
                                    }
                                }

                                public void onLog(String line) {
                                    // 机器日志会重复步骤结果和引擎全文；界面以 onEnter/onResult
                                    // 与引擎 Listener 的输出为准，这里不再刷屏。
                                }

                                public void onStateTransition(WizardStateMachine.State from,
                                                              WizardStateMachine.State to) {
                                    appendLog("[状态机] " + stateName(from) + " → " + stateName(to));
                                }
                            });
                } catch (Throwable e) {
                    appendLog("[wizard] 状态机异常：" + e.getClass().getSimpleName());
                }
                finishWizardRun(engine, profile, attempt, outcome);
            }
        }).start();
    }

    /** 每个状态的实际动作；由 WizardStateMachine 在独立工作线程调用。 */
    private WizardStateMachine.StepResult runWizardStep(RootEngine engine, Attempt attempt,
                                                         WizardStateMachine.State state) throws Exception {
        try {
            if (state == WizardStateMachine.State.DETECT) {
                RootEngine.Probe p = engine.probe(EngineWizardActivity.this);
                if (p == null || !p.available) {
                    return WizardStateMachine.StepResult.fail("引擎不再可用"
                            + (p != null && p.detail.length() > 0 ? "：" + p.detail : ""), "");
                }
                if (attempt.profile.length() > 0 && p.profile.length() > 0
                        && !attempt.profile.equals(p.profile)) {
                    return WizardStateMachine.StepResult.fail("profile 已变化，需重新检测", "");
                }
                return WizardStateMachine.StepResult.ok("引擎仍可用", p.detail);
            }
            if (state == WizardStateMachine.State.PREPARE) {
                boolean ok = engine.prepare(EngineWizardActivity.this);
                attempt.prepared = ok;
                return ok ? WizardStateMachine.StepResult.ok("执行前快照/准备完成", "")
                        : WizardStateMachine.StepResult.fail("准备或快照失败", "");
            }
            if (state == WizardStateMachine.State.SNAPSHOT) {
                boolean ok = EngineGuard.capture(EngineWizardActivity.this);
                return ok ? WizardStateMachine.StepResult.ok("SELinux 与启动快照已刷新",
                        EngineGuard.describe(EngineWizardActivity.this))
                        : WizardStateMachine.StepResult.fail("快照保存失败", "");
            }
            if (state == WizardStateMachine.State.INJECT) {
                attempt.injectAttempted = true;
                // 只读内核脉冲：注入前建立基线，注入期间低频比较；只通过已授权的 shell 通道读取，
                // 不在这里发起 su 授权提示。没有可读源就明确说“监控未生效”，不制造安全感。
                KernelPulse.CommandRunner runner = kernelPulseRunner();
                KernelPulse.BaselineCapture baseline = KernelPulse.captureBaseline(runner, 1500);
                attempt.kernelBaseline = baseline;
                appendLog("[kernel] 基线：" + baseline.readableSources() + "/"
                        + baseline.reads.size() + " 个内核日志源可读"
                        + (baseline.hasReadableSource() ? "" : "，注入期间内核脉冲监控未生效"));
                final InjectionControl control = engine instanceof InjectionControl
                        ? (InjectionControl) engine : null;
                final KernelPulse.Sampler sampler;
                if (baseline.hasReadableSource()) {
                    sampler = new KernelPulse.Sampler(runner, 2000L, 1500);
                    attempt.kernelSampler = sampler;
                    sampler.startWithBaseline(baseline.baseline, new KernelPulse.Listener() {
                        public void onPoll(KernelPulse.Snapshot snapshot) {
                            if (snapshot == null) return;
                            attempt.kernelSummary = snapshot.summaryZh();
                            if (!snapshot.shouldAbort()) return;
                            attempt.kernelAbort = true;
                            if (!attempt.kernelNewSignalsLogged) {
                                attempt.kernelNewSignalsLogged = true;
                                appendLog("[kernel] 发现注入后新出现的致命信号："
                                        + snapshot.summaryZh());
                            }
                            if (control != null && control.cancelInjection()) {
                                attempt.kernelCancelRequested = true;
                            }
                        }
                    });
                } else {
                    sampler = null;
                }
                RootEngine.Result result;
                try {
                    result = engine.inject(EngineWizardActivity.this,
                            new RootEngine.Listener() {
                                public void onStep(final String step, final int percent, final String detail) {
                                    setFlowOnUi(WizardStateMachine.State.INJECT,
                                            (detail == null ? "" : detail) + "（" + percent + "%）");
                                }

                                public void onLog(String line) {
                                    attempt.addLog(line);
                                    appendLog(line);
                                }
                            });
                } finally {
                    if (sampler != null) sampler.stop();
                    attempt.kernelSampler = null;
                }
                attempt.result = result;
                if (attempt.kernelAbort) {
                    String detail = attempt.kernelSummary == null ? "" : attempt.kernelSummary;
                    String msg = "内核脉冲发现注入后新出现的致命异常"
                            + (attempt.kernelCancelRequested
                            ? "，已请求引擎取消；实际停止/回滚结果以本次清理为准"
                            : "；引擎不支持中途取消，只能等本次注入返回后标记失败并清理");
                    return WizardStateMachine.StepResult.fail(msg, detail
                            + (baseline.hasReadableSource() ? "" : "\n本次没有可读的内核日志源。"));
                }
                if (result == null) {
                    return WizardStateMachine.StepResult.fail("引擎异常退出，未返回结果", "");
                }
                if (result.cancelled) return WizardStateMachine.StepResult.cancelled("已取消");
                if (result.timedOut) return WizardStateMachine.StepResult.timeout("引擎超时");
                if (!result.success) {
                    return WizardStateMachine.StepResult.fail(result.message,
                            result.log == null ? "" : result.log);
                }
                return WizardStateMachine.StepResult.ok(result.message,
                        result.log == null ? "" : result.log);
            }
            if (state == WizardStateMachine.State.VERIFY) {
                RootEngine.Result result = attempt.result;
                if (result == null || !result.success) {
                    return WizardStateMachine.StepResult.fail("没有可校验的成功注入结果", "");
                }
                boolean ok = engine.verify(EngineWizardActivity.this);
                if (!ok) {
                    try { Thread.sleep(500L); } catch (InterruptedException ignored) {}
                    ok = engine.verify(EngineWizardActivity.this);
                }
                attempt.verified = ok;
                return ok ? WizardStateMachine.StepResult.ok("Root 已核验", "")
                        : WizardStateMachine.StepResult.fail("未核验到 Root", "");
            }
            if (state == WizardStateMachine.State.AUTHORIZE) {
                boolean ok;
                try {
                    ok = RootBridge.isRootAvailable();
                } catch (Throwable e) {
                    ok = false;
                }
                if (!ok) {
                    try { ok = engine.verify(EngineWizardActivity.this); } catch (Throwable ignored) {}
                }
                attempt.authorized = ok;
                return ok ? WizardStateMachine.StepResult.ok("本应用 Root 通道确认可用（不向其他 App 授权）", "")
                        : WizardStateMachine.StepResult.fail("Root 通道确认失败", "");
            }
            return WizardStateMachine.StepResult.fail("未知状态", "");
        } catch (Throwable e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return WizardStateMachine.StepResult.fail("步骤异常：" + msg, "");
        }
    }

    /** 仅使用已授权的 Shizuku shell 或本应用 uid 的只读命令；不发起 Root 授权。 */
    private KernelPulse.CommandRunner kernelPulseRunner() {
        final android.content.Context app = getApplicationContext();
        return new KernelPulse.CommandRunner() {
            public KernelPulse.CommandResult run(String command, int timeoutMs) {
                try {
                    RootBridge.CmdResult r;
                    if (ShizukuBridge.isInstalled(app) && ShizukuBridge.binderAlive()
                            && ShizukuBridge.hasPermission()) {
                        r = ShizukuBridge.runShellScriptResult(command, timeoutMs);
                    } else {
                        r = RootBridge.runShellDirect(command, timeoutMs);
                    }
                    if (r == null) return new KernelPulse.CommandResult(-1, "", false);
                    return new KernelPulse.CommandResult(r.code, r.out, r.timedOut);
                } catch (Throwable e) {
                    return new KernelPulse.CommandResult(-1,
                            e.getClass().getSimpleName(), false);
                }
            }
        };
    }

    private void runWizardCleanup(RootEngine engine, Attempt attempt, boolean success) throws Exception {
        if (success) {
            appendLog("[wizard] 流程完成：临时 Root 保留到重启，无需回滚");
            return;
        }
        if (!attempt.prepared && !attempt.injectAttempted) {
            appendLog("[wizard] 未进入注入阶段，无需回滚");
            return;
        }
        try {
            if (attempt.result != null) engine.recover(EngineWizardActivity.this, attempt.result);
            engine.cleanup(EngineWizardActivity.this, attempt.result);
        } catch (Throwable e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            throw new Exception(msg);
        }
        appendLog("[wizard] 已尝试恢复 SELinux 并清理残留");
    }

    private void finishWizardRun(RootEngine engine, String profile, Attempt attempt,
                                 WizardStateMachine.Outcome outcome) {
        final boolean success = outcome != null
                && outcome.finalState == WizardStateMachine.State.DONE;
        boolean shizukuAvailable = false;
        if (probes != null) {
            for (RootEngine.Probe p : probes) {
                if (p != null && "shizuku".equals(p.engineId) && p.available) {
                    shizukuAvailable = true;
                    break;
                }
            }
        }
        final boolean fshizuku = shizukuAvailable;
        String attemptLog = buildAttemptLog(engine, attempt, outcome);
        try {
            MemoryStore.saveLastAttempt(getApplicationContext(), attemptLog);
        } catch (Throwable ignored) {}
        DiagEngine.Report diag = null;
        if (!success) {
            try {
                DiagEngine de = DiagAssets.load(getApplicationContext());
                diag = de.analyze(attemptLog);
            } catch (Throwable e) {
                appendLog("[诊断] 规则库加载失败：" + e.getClass().getSimpleName());
            }
        }
        if (attempt.injectAttempted) {
            try {
                MemoryStore.record(getApplicationContext(), deviceKey, engine.id(), profile, success);
            } catch (Throwable ignored) {}
        }
        try {
            SecurityLog.add(this, "root-wizard",
                    "result " + (success ? "verified" : "failed") + " engine=" + engine.id());
        } catch (Throwable ignored) {}
        final DiagEngine.Report fdiag = diag;
        final WizardStateMachine.Outcome fo = outcome;
        runOnUiThread(new Runnable() {
            public void run() {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                Ui.setEnabled(probeButton, true);
                // 一次运行结束后必须先重新检测，避免在根已存在或刚失败时无提示地连续注入。
                Ui.setEnabled(runButton, false);
                if (fo == null) {
                    cleanupLine = "状态机异常退出，未确认清理结果";
                    appendLog("[wizard] 状态机异常退出；请重新检测后再操作");
                } else {
                    markRemainingStatesNotRun(fo.failedAt);
                    if (!fo.cleanupAttempted) {
                        cleanupLine = "未执行";
                    } else if (!fo.cleanupOk) {
                        cleanupLine = "清理失败：" + shortText(fo.cleanupDetail, 70);
                    } else if (success) {
                        cleanupLine = "无需回滚（临时 Root 保留到重启）";
                    } else if (!attempt.prepared && !attempt.injectAttempted) {
                        cleanupLine = "未进入注入阶段，无需回滚";
                    } else {
                        cleanupLine = "已尝试恢复/清理";
                    }
                    renderFlow();
                }
                appendLog("[wizard] 结果：" + (success ? "临时 Root 校验通过" : "未通过"));
                if (fo != null && fo.failedAt != null) {
                    appendLog("[wizard] 失败阶段：" + stateTitle(fo.failedAt)
                            + (fo.failure != null && fo.failure.detail.length() > 0
                            ? "（" + shortText(fo.failure.detail, 100) + "）" : ""));
                }
                if (fdiag != null) {
                    appendLog("[诊断] 定位：" + fdiag.causeLabel
                            + "（" + fdiag.matchedRules + " 条规则命中）");
                    appendLog("[诊断] 建议：" + fdiag.advice);
                    appendLog("[诊断] 下一步：" + fdiag.next);
                }
                if (attempt.injectAttempted) {
                    appendLog(success
                            ? "[记忆] 已记录本机成功路径：" + engine.id()
                            + (attempt.profile.length() > 0 ? " / " + attempt.profile : "")
                            : "[记忆] 已记录本机失败路径；下次排序会参考");
                }
                if (!success) {
                    if (fshizuku) {
                        appendLog("[降级] 已结束本次内核注入；可用 Shizuku/ADB 通道继续终端/日志/只读模块。");
                    } else {
                        appendLog("[降级] 没有可用的 Shizuku/ADB 通道；保持安全清理并退出。");
                    }
                    appendLog("[自愈] 相近 profile 不会自动套用，也不会自动重试注入；核对诊断后再由你确认下一次操作。");
                }
                appendLog("[流程] 一次运行只执行一次；要再次操作请先点“重新检测”。");
                try {
                    CharSequence old = recommendView.getText();
                    recommendView.setText((old == null ? "" : old) + "\n\n本次流程" + (success ? "已结束" : "失败并已清理")
                            + "；请点“重新检测”后再决定下一步。");
                } catch (Throwable ignored) {}
                if (!success && fshizuku && !isFinishing() && !isDestroyed()) {
                    new GlassSheet.Builder(EngineWizardActivity.this)
                            .setTitle("已降级：Shizuku / ADB 通道")
                            .setMessage("本次内核注入流程未通过，已完成安全清理与本地诊断。\n\n"
                                    + "Shizuku/ADB shell 通道可用，可继续使用终端、日志和只读模块；"
                                    + "它不提供内核 Root。\n\n"
                                    + "不会自动重试内核注入，也不会套用相近 profile。"
                                    + "要重试请先点“重新检测”。")
                            .setNegativeButton("留在此页", null)
                            .setPositiveButton("打开工具箱", new DialogInterface.OnClickListener() {
                                public void onClick(DialogInterface d, int w) {
                                    startActivity(new android.content.Intent(EngineWizardActivity.this,
                                            ToolboxActivity.class));
                                }
                            }).show();
                }
            }
        });
    }

    private static String buildAttemptLog(RootEngine engine, Attempt attempt,
                                          WizardStateMachine.Outcome outcome) {
        StringBuilder sb = new StringBuilder();
        sb.append("[wizard] engine=").append(engine.id())
                .append("\n[wizard] kernel=").append(attempt.kernel)
                .append("\n[wizard] profile=").append(attempt.profile)
                .append("\n[wizard] prepared=").append(attempt.prepared)
                .append("\n[wizard] injectAttempted=").append(attempt.injectAttempted)
                .append("\n[wizard] verified=").append(attempt.verified)
                .append("\n[wizard] authorized=").append(attempt.authorized);
        if (outcome != null) {
            sb.append("\n[wizard] finalState=").append(outcome.finalState)
                    .append("\n[wizard] failedAt=").append(outcome.failedAt)
                    .append("\n[wizard] attempts=").append(outcome.attempts)
                    .append("\n[wizard] cleanupOk=").append(outcome.cleanupOk);
            if (outcome.failure != null) {
                sb.append("\n[wizard] failure=").append(outcome.failure.detail);
            }
        } else {
            sb.append("\n[wizard] finalState=null");
        }
        RootEngine.Result r = attempt.result;
        if (r != null) {
            sb.append("\n[wizard] message=").append(r.message)
                    .append("\n[wizard] exitCode=").append(r.exitCode)
                    .append("\n[wizard] timedOut=").append(r.timedOut)
                    .append("\n[wizard] cancelled=").append(r.cancelled)
                    .append("\n[wizard] elapsedMs=").append(r.elapsedMs);
        }
        sb.append('\n').append(attempt.log);
        return sb.toString();
    }

    private static String resultText(WizardStateMachine.StepResult r) {
        if (r == null) return "无结果";
        if (r.cancelled) return "已取消";
        if (r.timedOut) return "超时";
        String detail = r.detail.length() == 0 ? "" : " · " + shortText(r.detail, 90);
        return (r.ok ? "完成" : "失败") + detail;
    }

    private static String shortText(String s, int max) {
        if (s == null) return "";
        String t = s.replace('\n', ' ').replace('\r', ' ').trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    private static String stateTitle(WizardStateMachine.State state) {
        if (state == WizardStateMachine.State.DETECT) return "① 检测与匹配";
        if (state == WizardStateMachine.State.PREPARE) return "② 准备";
        if (state == WizardStateMachine.State.SNAPSHOT) return "③ 快照";
        if (state == WizardStateMachine.State.INJECT) return "④ 注入";
        if (state == WizardStateMachine.State.VERIFY) return "⑤ 校验";
        if (state == WizardStateMachine.State.AUTHORIZE) return "⑥ 授权";
        if (state == WizardStateMachine.State.DONE) return "完成";
        return "失败";
    }

    private static String stateName(WizardStateMachine.State state) {
        return state == null ? "null" : state.name();
    }

    private void initFlowForRun() {
        flowLines.clear();
        for (WizardStateMachine.State s : FLOW_ORDER) {
            flowLines.put(s, stateTitle(s) + "：等待");
        }
        cleanupLine = "未触发";
        renderFlow();
    }

    private void markRemainingStatesNotRun(WizardStateMachine.State failedAt) {
        if (failedAt == null) return;
        boolean after = false;
        for (WizardStateMachine.State s : FLOW_ORDER) {
            if (s == failedAt) { after = true; continue; }
            if (after) flowLines.put(s, stateTitle(s) + "：未执行");
        }
    }

    private void setFlowOnUi(final WizardStateMachine.State state, final String text) {
        runOnUiThread(new Runnable() {
            public void run() {
                if (isFinishing() || isDestroyed()) return;
                flowLines.put(state, stateTitle(state) + "：" + text);
                renderFlow();
            }
        });
    }

    private void renderFlow() {
        StringBuilder sb = new StringBuilder();
        for (WizardStateMachine.State s : FLOW_ORDER) {
            String line = flowLines.get(s);
            if (line == null) line = stateTitle(s) + "：等待";
            sb.append(line).append('\n');
        }
        sb.append("⑦ 回滚/清理：").append(cleanupLine);
        stepView.setText(sb.toString());
    }

    private static final class Attempt {
        final RootEngine engine;
        final String profile;
        final String kernel;
        boolean prepared;
        boolean injectAttempted;
        boolean verified;
        boolean authorized;
        RootEngine.Result result;
        KernelPulse.BaselineCapture kernelBaseline;
        volatile KernelPulse.Sampler kernelSampler;
        volatile boolean kernelAbort;
        volatile boolean kernelCancelRequested;
        volatile boolean kernelNewSignalsLogged;
        volatile String kernelSummary = "";
        final StringBuilder log = new StringBuilder();

        Attempt(RootEngine engine, String profile, String kernel) {
            this.engine = engine;
            this.profile = profile == null ? "" : profile;
            this.kernel = kernel == null ? "" : kernel;
        }

        void addLog(String line) {
            if (line == null) return;
            if (log.length() > 200000) {
                int cut = log.indexOf("\n", 60000);
                if (cut < 0) cut = 60000;
                log.delete(0, cut + 1);
            }
            log.append(line).append('\n');
        }
    }

    private void appendLog(String line) {
        if (line == null) return;
        if (logBuffer.length() > 18000) {
            int cut = logBuffer.indexOf("\n", 6000);
            if (cut < 0) cut = 6000;
            logBuffer.delete(0, cut + 1);
        }
        logBuffer.append(line).append('\n');
        runOnUiThread(new Runnable() {
            public void run() {
                if (!isFinishing() && !isDestroyed()) logView.setText(logBuffer.toString());
            }
        });
    }
}
