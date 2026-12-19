package com.dsh.perf.root;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.List;

/**
 * 本地诊断页：规则矩阵分析、本机成功记忆、候选 profile 排序。
 * 规则分析不联网；可选 AI 只在用户预览确认后发送脱敏内容，粘贴日志不落盘。
 */
public class DiagnosticActivity extends Activity {
    private EditText input;
    private TextView metaView;
    private TextView resultView;
    private TextView memoryView;
    private TextView candidateView;
    private TextView aiStatusView;
    private TextView aiView;
    private TextView profileAiView;
    private TextView selfHealView;
    private TextView selfHealResultView;
    private Button analyzeButton;
    private Button loadButton;
    private Button clearButton;
    private Button aiButton;
    private Button profileAiButton;
    private Button aiSettingsButton;
    private Button selfHealButton;
    private Button exportButton;
    private DiagEngine engine;
    private DeviceInfo deviceInfo;
    private LocalMemory memory;
    private String deviceKey = "";
    private boolean busy = false;
    private boolean aiBusy = false;
    private boolean healBusy = false;
    private boolean exportBusy = false;
    private DiagEngine.Report lastReport;
    private SelfHealPlan.Plan selfHealPlan;
    private String lastAnalyzedText = "";
    private ProfileMatcher.Result rankedProfiles;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        if (!AppIntegrity.isOfficial(this)) {
            Ui.toast(this, "非官方签名，已禁用诊断页");
            finish();
            return;
        }
        deviceInfo = DeviceInfo.collect(this);
        deviceKey = deviceInfo.deviceKey();
        memory = MemoryStore.load(this);
        setContentView(Ui.backgroundWrap(this, Ui.scroll(this, buildPage())));
        startLoad();
    }

    @Override protected void onResume() {
        super.onResume();
        updateAiStatus();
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
        page.addView(Ui.title(this, "本地诊断"));
        page.addView(Ui.dim(this,
                "规则匹配完全在 APK 内完成：正则 + 关键词优先级 + 特征哈希；本地诊断不联网、不调用 API。"
                        + "粘贴内容只在内存中分析，不保存。可选 AI 复核默认关闭，需预览确认后才联网。"), Ui.mp(this, 2));

        LinearLayout metaCard = Ui.card(this);
        metaCard.addView(Ui.h2(this, "规则库与设备"));
        metaView = Ui.tv(this, "正在加载内置规则…", 12.5f, Ui.C_DIM);
        metaView.setTextIsSelectable(true);
        metaCard.addView(metaView, Ui.mp(this, 4));
        page.addView(metaCard, Ui.mp(this, 12));

        LinearLayout inputCard = Ui.card(this);
        inputCard.addView(Ui.h2(this, "粘贴日志分析"));
        inputCard.addView(Ui.dim(this,
                "建议包含 avc denied、errno、Unknown symbol、module verification、ksud/挂载失败等完整行。"), Ui.mp(this, 2));
        input = Ui.edit(this, "粘贴 dmesg / logcat / SELinux / 引擎输出…", true);
        input.setTextSize(13f);
        input.setMinLines(6);
        inputCard.addView(input, Ui.mp(this, 6));
        LinearLayout actions = Ui.row(this);
        analyzeButton = Ui.button(this, "分析文本", true);
        analyzeButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { analyze(false); }
        });
        loadButton = Ui.button(this, "最近向导日志", false);
        loadButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { analyze(true); }
        });
        actions.addView(analyzeButton, Ui.wp(this, 1f, 0));
        actions.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 10), 1));
        actions.addView(loadButton, Ui.wp(this, 1f, 0));
        inputCard.addView(actions, Ui.mp(this, 8));
        page.addView(inputCard, Ui.mp(this, 12));

        LinearLayout resultCard = Ui.card(this);
        resultCard.addView(Ui.h2(this, "分析结果"));
        resultView = Ui.tv(this, "还没有分析。粘贴日志后点“分析文本”，或载入最近一次向导日志。",
                12.5f, Ui.C_DIM);
        resultView.setTextIsSelectable(true);
        resultView.setLineSpacing(Ui.dp(this, 3), 1.12f);
        resultCard.addView(resultView, Ui.mp(this, 4));
        page.addView(resultCard, Ui.mp(this, 12));

        LinearLayout healCard = Ui.card(this);
        healCard.addView(Ui.h2(this, "安全自愈（白名单 + 快照回滚）"));
        healCard.addView(Ui.dim(this,
                "只执行本应用已有、可回滚、有快照的动作；不是内核修复。点击后先列出将执行项并要求确认，"
                        + "确认后才会执行，失败/跳过逐项报告，不会说成成功。"), Ui.mp(this, 2));
        selfHealView = Ui.tv(this, "先做一次本地分析，才会给出对应的安全动作或“无安全自动修复”。",
                12.5f, Ui.C_DIM);
        selfHealView.setTextIsSelectable(true);
        selfHealView.setLineSpacing(Ui.dp(this, 3), 1.12f);
        healCard.addView(selfHealView, Ui.mp(this, 4));
        selfHealButton = Ui.button(this, "查看并执行安全恢复（走快照/回滚）", true);
        selfHealButton.setEnabled(false);
        Ui.setEnabled(selfHealButton, false);
        selfHealButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showSelfHealConfirm(); }
        });
        healCard.addView(selfHealButton, Ui.mp(this, 8));
        selfHealResultView = Ui.tv(this, "", 12.5f, Ui.C_TEXT);
        selfHealResultView.setTextIsSelectable(true);
        selfHealResultView.setLineSpacing(Ui.dp(this, 3), 1.12f);
        selfHealResultView.setVisibility(View.GONE);
        healCard.addView(selfHealResultView, Ui.mp(this, 6));
        exportButton = Ui.button(this, "导出脱敏诊断包", false);
        exportButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { exportDiagnosticPack(); }
        });
        healCard.addView(exportButton, Ui.mp(this, 8));
        healCard.addView(Ui.dim(this,
                "导出复用现有 DiagnosticPack.build + share：只含脱敏摘要与有限日志，不含本次粘贴的日志原文；"
                        + "仍建议分享前人工复核。AI 增强保持默认关闭，发送前预览脱敏摘要，失败回退本地诊断。"), Ui.mp(this, 4));
        page.addView(healCard, Ui.mp(this, 12));

        LinearLayout memoryCard = Ui.card(this);
        memoryCard.addView(Ui.h2(this, "本机成功/失败记忆"));
        memoryCard.addView(Ui.dim(this,
                "只保存哈希后的设备键、引擎、profile 和计数；不保存日志、序列号或账号。"), Ui.mp(this, 2));
        memoryView = Ui.tv(this, "读取中…", 12.5f, Ui.C_DIM);
        memoryView.setTextIsSelectable(true);
        memoryCard.addView(memoryView, Ui.mp(this, 4));
        clearButton = Ui.smallCapsule(this, "清空本机记忆");
        clearButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmClear(); }
        });
        memoryCard.addView(clearButton, Ui.mp(this, 8));
        page.addView(memoryCard, Ui.mp(this, 12));

        LinearLayout profileCard = Ui.card(this);
        profileCard.addView(Ui.h2(this, "候选 profile（只读）"));
        profileCard.addView(Ui.dim(this, ProfileMatcher.describeLimits()), Ui.mp(this, 2));
        candidateView = Ui.tv(this, "正在排序…", 12.5f, Ui.C_DIM);
        candidateView.setTextIsSelectable(true);
        profileCard.addView(candidateView, Ui.mp(this, 6));
        profileAiButton = Ui.button(this, "AI 候选 profile 建议（先预览）", false);
        profileAiButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { startProfileAiPreview(); }
        });
        profileCard.addView(profileAiButton, Ui.mp(this, 6));
        profileAiView = Ui.tv(this, "", 12.5f, Ui.C_TEXT);
        profileAiView.setTextIsSelectable(true);
        profileAiView.setVisibility(View.GONE);
        profileCard.addView(profileAiView, Ui.mp(this, 4));
        profileCard.addView(Ui.tv(this,
                "AI 只能根据本地候选给出核对顺序和所需证据；不生成 offset，不把相近候选标成可执行。"
                        + "默认关闭，发送前会展示脱敏摘要并需手动确认。", 11.5f, Ui.C_DIM), Ui.mp(this, 4));
        page.addView(profileCard, Ui.mp(this, 12));

        LinearLayout aiCard = Ui.card(this);
        aiCard.addView(Ui.h2(this, "AI 深度分析（可选，默认关闭）"));
        aiCard.addView(Ui.dim(this,
                "仅当你自行配置 OpenAI 兼容接口并开启后可用；只用于复核本地诊断结果，不替代本地规则。"
                        + "每次发送前会展示将要发送的脱敏摘要与日志摘录，必须手动确认。"), Ui.mp(this, 2));
        aiStatusView = Ui.tv(this, "AI 增强默认关闭；本地诊断无需联网。", 12, Ui.C_DIM);
        aiCard.addView(aiStatusView, Ui.mp(this, 4));
        aiButton = Ui.button(this, "AI 深度分析（先预览）", false);
        aiButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { startAiPreview(); }
        });
        aiCard.addView(aiButton, Ui.mp(this, 8));
        aiSettingsButton = Ui.smallCapsule(this, "AI 增强设置");
        aiSettingsButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(DiagnosticActivity.this, AiSettingsActivity.class));
            }
        });
        aiCard.addView(aiSettingsButton, Ui.mp(this, 8));
        aiView = Ui.tv(this, "", 12.5f, Ui.C_TEXT);
        aiView.setTextIsSelectable(true);
        aiView.setVisibility(View.GONE);
        aiCard.addView(aiView, Ui.mp(this, 6));
        page.addView(aiCard, Ui.mp(this, 12));

        page.addView(Ui.dim(this,
                "边界：本页只给匹配建议，不代表内核可利用，也不会执行注入。AI 结果仅供复核参考，"
                        + "模型可能出错或产生费用；本地匹配结果是主依据。真实执行仍走“一键向导”的精确匹配与二次确认。"),
                Ui.mp(this, 14));
        return page;
    }

    private void startLoad() {
        final String kernel = deviceInfo.kernel;
        new Thread(new Runnable() {
            public void run() {
                String error = "";
                DiagEngine loaded = null;
                List<String> releases = null;
                try {
                    loaded = DiagAssets.load(DiagnosticActivity.this);
                } catch (Throwable e) {
                    error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
                try {
                    releases = GhostRoot.profileReleases(DiagnosticActivity.this);
                } catch (Throwable ignored) {}
                final DiagEngine fe = loaded;
                final String ferror = error;
                final List<String> freleases = releases;
                final ProfileMatcher.Result ranked = ProfileMatcher.rank(
                        kernel, freleases, deviceInfo.soc, memory, deviceKey);
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        engine = fe;
                        StringBuilder meta = new StringBuilder();
                        if (engine == null) {
                            meta.append("规则库加载失败：").append(ferror)
                                    .append("\n请重新安装官方 APK；此页不会联网下载规则。");
                            analyzeButton.setEnabled(false);
                            Ui.setEnabled(analyzeButton, false);
                            loadButton.setEnabled(false);
                            Ui.setEnabled(loadButton, false);
                        } else {
                            meta.append("规则数：").append(engine.ruleCount());
                            if (engine.invalidRuleCount() > 0) {
                                meta.append("（跳过无效规则 ").append(engine.invalidRuleCount()).append(" 条）");
                            }
                            meta.append("\n分类：");
                            String[] cats = {"dmesg", "logcat", "selinux", "exit", "mount",
                                    "permission", "engine", "patch", "su", "module"};
                            for (int i = 0; i < cats.length; i++) {
                                if (i > 0) meta.append(" / ");
                                meta.append(cats[i]).append(" ").append(engine.ruleCount(cats[i]));
                            }
                        }
                        meta.append("\n内核：").append(kernel);
                        meta.append("\nSoC：").append(deviceInfo.soc)
                                .append("　SELinux：").append(deviceInfo.selinux);
                        meta.append("\n设备键：").append(deviceKey.length() > 16
                                ? deviceKey.substring(0, 16) + "…" : deviceKey);
                        metaView.setText(meta.toString());
                        memoryView.setText(memory.display(deviceKey, 8));
                        candidateView.setText(formatCandidates(ranked));
                        rankedProfiles = ranked;
                        updateAiStatus();
                    }
                });
            }
        }).start();
    }

    private static String formatCandidates(ProfileMatcher.Result result) {
        if (result == null) return "无法读取内置 profile 索引。";
        StringBuilder sb = new StringBuilder();
        sb.append("当前内核：").append(result.current == null ? "无法解析"
                : result.current.shortText()).append('\n');
        if (result.candidates.isEmpty()) {
            sb.append("没有可比较的内置 profile。\n");
        } else {
            for (int i = 0; i < result.candidates.size(); i++) {
                ProfileMatcher.Candidate c = result.candidates.get(i);
                sb.append(i + 1).append(". [").append(c.score).append("] ")
                        .append(c.confidence).append('\n').append("   ")
                        .append(c.release).append('\n');
                for (String reason : c.reasons) sb.append("   · ").append(reason).append('\n');
            }
        }
        sb.append("说明：").append(result.note);
        return sb.toString();
    }

    private void analyze(boolean useLast) {
        if (busy) return;
        if (engine == null) {
            Ui.toast(this, "规则库尚未加载");
            return;
        }
        final String text;
        if (useLast) {
            text = MemoryStore.lastAttempt(this);
            if (text.length() == 0) {
                Ui.toast(this, "还没有向导日志；先执行一次一键向导");
                return;
            }
            input.setText(text);
        } else {
            text = input.getText() == null ? "" : input.getText().toString();
        }
        if (text.trim().length() == 0) {
            Ui.toast(this, "请先粘贴日志");
            return;
        }
        busy = true;
        Ui.setEnabled(analyzeButton, false);
        Ui.setEnabled(loadButton, false);
        updateAiStatus();
        resultView.setText("正在本地匹配 " + engine.ruleCount() + " 条规则…");
        final DiagEngine fe = engine;
        new Thread(new Runnable() {
            public void run() {
                final DiagEngine.Report report = fe.analyze(text);
                final SelfHealPlan.Plan healPlan =
                        SelfHealRunner.plan(DiagnosticActivity.this, report);
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        Ui.setEnabled(analyzeButton, true);
                        Ui.setEnabled(loadButton, true);
                        if (isFinishing() || isDestroyed()) return;
                        resultView.setText(formatReport(report));
                        lastReport = report;
                        lastAnalyzedText = text;
                        selfHealPlan = healPlan;
                        if (selfHealResultView != null) {
                            selfHealResultView.setVisibility(View.GONE);
                            selfHealResultView.setText("");
                        }
                        updateSelfHeal();
                        if (aiView != null) {
                            aiView.setVisibility(View.GONE);
                            aiView.setText("");
                        }
                        if (profileAiView != null) {
                            profileAiView.setVisibility(View.GONE);
                            profileAiView.setText("");
                        }
                        updateAiStatus();
                    }
                });
            }
        }).start();
    }

    private void updateSelfHeal() {
        if (selfHealView == null || selfHealButton == null) return;
        if (selfHealPlan == null) {
            selfHealView.setText("先做一次本地分析，才会给出对应的安全动作或“无安全自动修复”。");
            Ui.setEnabled(selfHealButton, false);
            return;
        }
        selfHealView.setText(selfHealPlan.describe());
        boolean can = selfHealPlan.hasExecutableActions() && !healBusy;
        Ui.setEnabled(selfHealButton, can);
    }

    private void showSelfHealConfirm() {
        if (healBusy) return;
        if (selfHealPlan == null) {
            Ui.toast(this, "请先做一次本地分析");
            return;
        }
        if (!selfHealPlan.hasExecutableActions()) {
            Ui.toast(this, selfHealPlan.buttonReason());
            return;
        }
        final SelfHealPlan.Plan plan = selfHealPlan;
        new GlassSheet.Builder(this)
                .setTitle("确认执行安全恢复？")
                .setMessage(plan.confirmText())
                .setNegativeButton("取消", null)
                .setPositiveButton("确认执行", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        runSelfHeal(plan);
                    }
                }).show();
    }

    private void runSelfHeal(final SelfHealPlan.Plan plan) {
        if (healBusy) return;
        healBusy = true;
        Ui.setEnabled(selfHealButton, false);
        if (selfHealResultView != null) {
            selfHealResultView.setVisibility(View.VISIBLE);
            selfHealResultView.setTextColor(Ui.C_TEXT);
            selfHealResultView.setText("正在执行安全恢复（仅本应用快照/回滚）…\n"
                    + "不会执行任意 shell；每项结果完成后逐项展示。");
        }
        new Thread(new Runnable() {
            public void run() {
                final SelfHealRunner.Outcome out =
                        SelfHealRunner.execute(DiagnosticActivity.this, plan);
                final SelfHealPlan.Plan refreshed = SelfHealRunner.planForCause(
                        DiagnosticActivity.this, plan.cause, plan.advice, plan.next);
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        healBusy = false;
                        selfHealPlan = refreshed;
                        selfHealView.setText(refreshed.describe());
                        if (selfHealResultView != null) {
                            selfHealResultView.setVisibility(View.VISIBLE);
                            selfHealResultView.setTextColor(out.anyFail() ? Ui.C_DANGER
                                    : (out.anyOk() ? Ui.C_TEXT : Ui.C_WARN));
                            selfHealResultView.setText(out.text);
                        }
                        Ui.setEnabled(selfHealButton, refreshed.hasExecutableActions());
                        Ui.toast(DiagnosticActivity.this, out.anyFail()
                                ? "安全恢复有失败项，请逐项核对"
                                : (out.anyOk() ? "安全恢复已执行，结果逐项列出" : "没有执行可用的安全动作"));
                    }
                });
            }
        }, "selfheal").start();
    }

    private void exportDiagnosticPack() {
        if (exportBusy) return;
        exportBusy = true;
        Ui.setEnabled(exportButton, false);
        Ui.toast(this, "正在生成脱敏诊断包…");
        final String summary = buildExportSummary();
        new Thread(new Runnable() {
            public void run() {
                File file = null;
                String err = "";
                try {
                    file = DiagnosticPack.build(DiagnosticActivity.this, summary);
                } catch (Throwable e) {
                    err = e.getClass().getSimpleName();
                }
                final File f = file;
                final String ee = err;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        exportBusy = false;
                        if (exportButton != null) Ui.setEnabled(exportButton, true);
                        if (f == null) {
                            Ui.toast(DiagnosticActivity.this,
                                    "诊断包生成失败" + (ee.length() > 0 ? "：" + ee : ""));
                        } else {
                            try {
                                DiagnosticPack.share(DiagnosticActivity.this, f);
                            } catch (Throwable t) {
                                Ui.toast(DiagnosticActivity.this, "无法打开分享面板");
                            }
                        }
                    }
                });
            }
        }, "diag-export").start();
    }

    /** 只放脱敏摘要与被诊断结论，不放入本次粘贴的日志原文或设备标识。 */
    private String buildExportSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append("本地诊断页导出（不含本次粘贴日志原文）\n");
        if (lastReport != null) {
            sb.append("定位：").append(lastReport.causeLabel).append('\n');
            sb.append("命中：").append(lastReport.matchedRules).append(" / ")
                    .append(lastReport.scannedRules).append(" 条规则\n");
        } else {
            sb.append("尚未在本地诊断页分析日志。\n");
        }
        if (selfHealPlan != null) {
            sb.append("安全自愈结论：").append(selfHealPlan.causeVerdict).append('\n');
            sb.append("当前可执行安全动作：");
            List<SelfHealPlan.Action> enabled = selfHealPlan.enabledActions();
            if (enabled.isEmpty()) {
                sb.append("无\n");
            } else {
                for (int i = 0; i < enabled.size(); i++) {
                    if (i > 0) sb.append(',');
                    sb.append(enabled.get(i).id);
                }
                sb.append('\n');
            }
        } else {
            sb.append("安全自愈：尚未分析。\n");
        }
        sb.append("AI 增强：").append(AiSettings.isEnabled(this)
                ? "已开启（发送前仍需预览确认）" : "默认关闭").append('\n');
        sb.append("说明：诊断包由 DiagnosticPack 生成，仍可能含有限日志与设备指纹，分享前请人工复核。\n");
        return PrivacyRedact.redact(sb.toString());
    }

    private static String formatReport(DiagEngine.Report r) {
        if (r == null) return "没有分析结果。";
        StringBuilder sb = new StringBuilder();
        sb.append("定位：").append(r.causeLabel).append('\n');
        sb.append("命中：").append(r.matchedRules).append(" / ").append(r.scannedRules)
                .append(" 条规则　特征哈希：").append(r.featureHash);
        if (!r.causeSummary.isEmpty()) {
            sb.append("\n原因分布：");
            for (int i = 0; i < r.causeSummary.size(); i++) {
                if (i > 0) sb.append("；");
                sb.append(r.causeSummary.get(i));
            }
        }
        sb.append("\n建议：").append(r.advice);
        sb.append("\n下一步：").append(r.next);
        if (!r.findings.isEmpty()) {
            sb.append("\n\n命中规则：");
            for (DiagEngine.Finding f : r.findings) {
                sb.append("\n· ").append(f.ruleId).append(" [").append(f.category).append("] ")
                        .append(f.causeLabel).append("（优先级 ").append(f.priority)
                        .append("，分数 ").append(f.score)
                        .append(f.regexHit ? "，正则" : "，关键词").append("）");
                if (f.excerpt.length() > 0) sb.append("\n  “").append(f.excerpt).append("”");
            }
        }
        sb.append("\n\n提示：多条规则同时命中时，按分数取主因；关键仍要结合失败阶段人工判断。");
        return sb.toString();
    }

    private void updateAiStatus() {
        if (aiStatusView == null) return;
        boolean on = AiSettings.isEnabled(this);
        aiStatusView.setText(on
                ? "AI 增强已开启：只在预览确认后发送；失败时保留本地诊断结果。"
                : "AI 增强默认关闭；本地诊断无需联网。");
        aiStatusView.setTextColor(on ? Ui.C_WARN : Ui.C_DIM);
        if (aiButton != null) Ui.setEnabled(aiButton, !aiBusy && !busy);
        if (profileAiButton != null) {
            Ui.setEnabled(profileAiButton, !aiBusy && !busy && rankedProfiles != null);
        }
    }

    private void showAiSettingsDialog(String title, String message) {
        new GlassSheet.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton("取消", null)
                .setPositiveButton("AI 设置", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        startActivity(new Intent(DiagnosticActivity.this, AiSettingsActivity.class));
                    }
                }).show();
    }

    private void startAiPreview() {
        if (aiBusy || busy) return;
        if (!AiSettings.isEnabled(this)) {
            showAiSettingsDialog("AI 增强未开启",
                    "AI 增强默认关闭，所有本地诊断无需联网。\n\n"
                            + "开启后仍需在每次发送前预览将要发送的脱敏内容并手动确认；"
                            + "接口由你自己填写，不经过官方服务器。");
            return;
        }
        String text = input.getText() == null ? "" : input.getText().toString();
        if (text.trim().length() == 0) {
            Ui.toast(this, "请先粘贴日志并做一次本地分析");
            return;
        }
        if (lastReport == null || !text.equals(lastAnalyzedText)) {
            Ui.toast(this, "请先点“分析文本”对当前日志做本地诊断，再发起 AI 复核");
            return;
        }
        String base = AiSettings.base(this);
        String models = AiSettings.models(this);
        String key = AiSettings.apiKey(this);
        String urlErr = UrlPolicy.checkBase(base);
        if (urlErr != null) {
            showAiSettingsDialog("AI 接口地址无效", urlErr + "\n\n请到 AI 设置里修改 Base URL。");
            return;
        }
        if (models.trim().length() == 0) {
            showAiSettingsDialog("未配置模型", "请到 AI 设置里填写模型名（多个用英文逗号分隔）。");
            return;
        }
        if (!AiEnhancer.isLoopbackBase(base) && (key == null || key.trim().length() == 0)) {
            showAiSettingsDialog("未配置 API Key",
                    "当前接口不是本机回环地址，但还没有 API Key。\n\n"
                            + "未配置时不会发送任何数据，本地诊断结果保留；请到 AI 设置填写 Key 或改成本机接口。");
            return;
        }
        final String payload = buildAiPayload(deviceInfo, lastReport, text);
        final int maxTokens = AiSettings.maxTokens(this);
        final int inputTokens = AiBudget.estimateTokens(AiEnhancer.SYSTEM_PROMPT)
                + AiBudget.estimateTokens(payload);
        double cost = AiBudget.estimateMaxCost(inputTokens, maxTokens,
                AiSettings.priceIn(this), AiSettings.priceOut(this));
        boolean priced = AiSettings.priceIn(this) > 0.0 || AiSettings.priceOut(this) > 0.0;
        StringBuilder msg = new StringBuilder();
        msg.append("接口：").append(base).append('\n');
        msg.append("模型（按顺序回退）：").append(models).append('\n');
        msg.append("输入约 ").append(inputTokens).append(" tokens；输出上限 ")
                .append(maxTokens).append(" tokens\n");
        if (priced) {
            msg.append("费用上限估算：").append(AiBudget.formatCost(cost))
                    .append("（按你填写的单价/百万 token；仅为本地估算）\n");
        } else {
            msg.append("未填写单价：不估算费用。\n");
        }
        msg.append("另会发送固定系统提示（只要求复核本地诊断、不提供利用代码，不含你的设备数据）。\n");
        msg.append("\n以下是将要发送的全部用户数据（本地自动脱敏，不保证无遗漏，请人工复核）：\n\n");
        msg.append(payload);
        final String fbase = base, fmodels = models, fkey = key;
        final int finput = inputTokens;
        new GlassSheet.Builder(this)
                .setTitle("发送给 AI 前确认")
                .setMessage(msg.toString())
                .setNegativeButton("取消", null)
                .setPositiveButton("发送本次", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        doAiCall(fbase, fmodels, fkey, payload, maxTokens, finput,
                                AiEnhancer.SYSTEM_PROMPT, aiView, "review");
                    }
                }).show();
    }

    /** 候选 profile 的 AI 只读核对建议：不发送日志，只发送设备摘要和本地候选列表。 */
    private void startProfileAiPreview() {
        if (aiBusy || busy) return;
        if (!AiSettings.isEnabled(this)) {
            showAiSettingsDialog("AI 增强未开启",
                    "AI 增强默认关闭。开启后仍需每次预览确认；本功能只发送设备摘要与本地候选 profile，"
                            + "不发送日志，也不会执行任何 profile。");
            return;
        }
        if (rankedProfiles == null) {
            Ui.toast(this, "本地候选 profile 尚未就绪");
            return;
        }
        String base = AiSettings.base(this);
        String models = AiSettings.models(this);
        String key = AiSettings.apiKey(this);
        String urlErr = UrlPolicy.checkBase(base);
        if (urlErr != null) {
            showAiSettingsDialog("AI 接口地址无效", urlErr + "\n\n请到 AI 设置里修改 Base URL。");
            return;
        }
        if (models.trim().length() == 0) {
            showAiSettingsDialog("未配置模型", "请到 AI 设置里填写模型名（多个用英文逗号分隔）。");
            return;
        }
        if (!AiEnhancer.isLoopbackBase(base) && (key == null || key.trim().length() == 0)) {
            showAiSettingsDialog("未配置 API Key",
                    "当前接口不是本机回环地址，但还没有 API Key。\n\n"
                            + "未配置时不会发送任何数据，本地候选列表保留；请到 AI 设置填写 Key 或改成本机接口。");
            return;
        }
        final String payload = buildProfileAiPayload(deviceInfo, rankedProfiles);
        final int maxTokens = AiSettings.maxTokens(this);
        final int inputTokens = AiBudget.estimateTokens(AiEnhancer.PROFILE_SUGGEST_PROMPT)
                + AiBudget.estimateTokens(payload);
        double cost = AiBudget.estimateMaxCost(inputTokens, maxTokens,
                AiSettings.priceIn(this), AiSettings.priceOut(this));
        boolean priced = AiSettings.priceIn(this) > 0.0 || AiSettings.priceOut(this) > 0.0;
        StringBuilder msg = new StringBuilder();
        msg.append("接口：").append(base).append('\n');
        msg.append("模型（按顺序回退）：").append(models).append('\n');
        msg.append("输入约 ").append(inputTokens).append(" tokens；输出上限 ")
                .append(maxTokens).append(" tokens\n");
        if (priced) {
            msg.append("费用上限估算：").append(AiBudget.formatCost(cost))
                    .append("（按你填写的单价/百万 token；仅为本地估算）\n");
        } else {
            msg.append("未填写单价：不估算费用。\n");
        }
        msg.append("系统提示：只要求对本地候选做只读核对建议，不生成利用代码/offset，不含你的设备数据。\n");
        msg.append("\n以下是将要发送的全部用户数据（不包含日志；仍建议人工复核）：\n\n");
        msg.append(payload);
        final String fbase = base, fmodels = models, fkey = key;
        final int finput = inputTokens;
        new GlassSheet.Builder(this)
                .setTitle("发送给 AI 前确认（候选 profile）")
                .setMessage(msg.toString())
                .setNegativeButton("取消", null)
                .setPositiveButton("发送本次", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        doAiCall(fbase, fmodels, fkey, payload, maxTokens, finput,
                                AiEnhancer.PROFILE_SUGGEST_PROMPT, profileAiView, "profile");
                    }
                }).show();
    }

    private static String buildProfileAiPayload(DeviceInfo d, ProfileMatcher.Result ranked) {
        StringBuilder sb = new StringBuilder();
        sb.append("【设备摘要】\n");
        sb.append("品牌/型号：").append(d.brand).append(' ').append(d.model).append('\n');
        sb.append("代号/产品：").append(d.device).append(" / ").append(d.product).append('\n');
        sb.append("Android：").append(d.androidVersion).append(" · SDK ").append(d.sdk)
                .append(" · 安全补丁 ").append(d.securityPatch).append('\n');
        sb.append("SoC：").append(d.soc).append(" · ABI：").append(d.abis).append('\n');
        sb.append("内核：").append(d.kernel).append('\n');
        sb.append("SELinux：").append(d.selinux).append('\n');
        sb.append("\n【本地候选 profile（只读匹配，不构成支持保证）】\n");
        sb.append("当前内核解析：").append(ranked.current == null ? "无法解析"
                : ranked.current.shortText()).append('\n');
        for (int i = 0; i < ranked.candidates.size(); i++) {
            ProfileMatcher.Candidate c = ranked.candidates.get(i);
            sb.append(i + 1).append(". [分数 ").append(c.score).append(" · ")
                    .append(c.confidence).append(" · exact=").append(c.exact).append("] ")
                    .append(c.release).append('\n');
            for (String reason : c.reasons) sb.append("   · ").append(reason).append('\n');
        }
        sb.append("本地说明：").append(ranked.note == null ? "" : ranked.note).append('\n');
        sb.append("约束：只有完整 release 的精确匹配才可能在本地执行；相近候选只能用于人工核对。"
                + "请给出还需要核对什么证据，不要编造 offset/符号/支持状态。");
        return PrivacyRedact.redact(sb.toString());
    }

    private static String buildAiPayload(DeviceInfo d, DiagEngine.Report r, String rawLog) {
        StringBuilder sb = new StringBuilder();
        sb.append("【设备摘要】\n");
        sb.append("品牌/型号：").append(d.brand).append(' ').append(d.model).append('\n');
        sb.append("代号/产品：").append(d.device).append(" / ").append(d.product).append('\n');
        sb.append("Android：").append(d.androidVersion).append(" · SDK ").append(d.sdk)
                .append(" · 安全补丁 ").append(d.securityPatch).append('\n');
        sb.append("SoC：").append(d.soc).append(" · ABI：").append(d.abis).append('\n');
        sb.append("内核：").append(d.kernel).append('\n');
        sb.append("SELinux：").append(d.selinux).append('\n');
        sb.append("\n【本地规则诊断】\n");
        sb.append("定位：").append(r.causeLabel).append('\n');
        sb.append("命中：").append(r.matchedRules).append(" / ").append(r.scannedRules).append(" 条规则\n");
        if (!r.causeSummary.isEmpty()) {
            sb.append("原因分布：");
            for (int i = 0; i < r.causeSummary.size(); i++) {
                if (i > 0) sb.append("；");
                sb.append(r.causeSummary.get(i));
            }
            sb.append('\n');
        }
        sb.append("建议：").append(r.advice).append('\n');
        sb.append("下一步：").append(r.next).append('\n');
        if (!r.findings.isEmpty()) {
            sb.append("命中规则：");
            for (int i = 0; i < r.findings.size(); i++) {
                if (i > 0) sb.append("；");
                DiagEngine.Finding f = r.findings.get(i);
                sb.append(f.ruleId).append('[').append(f.causeLabel).append(']');
            }
            sb.append('\n');
        }
        String clean = PrivacyRedact.redact(rawLog == null ? "" : rawLog);
        boolean trunc = clean.length() > 3600;
        if (trunc) clean = clean.substring(clean.length() - 3600);
        sb.append("\n【日志摘录（已本地脱敏；")
                .append(trunc ? "仅末尾 3600 字符" : "全文").append("）】\n").append(clean);
        return PrivacyRedact.redact(sb.toString());
    }

    private void doAiCall(final String base, final String models, final String key,
                          final String payload, final int maxTokens, final int inputTokens,
                          final String systemPrompt, final TextView targetView,
                          final String kind) {
        if (aiBusy) return;
        aiBusy = true;
        updateAiStatus();
        targetView.setVisibility(View.VISIBLE);
        targetView.setText("AI 处理中…（可返回页面，结果只在内存中显示）");
        aiStatusView.setText("正在请求 " + base);
        new Thread(new Runnable() {
            public void run() {
                AiEnhancer.Result res = AiEnhancer.analyzeWithPrompt(
                        systemPrompt, base, models, key, payload, maxTokens);
                String modelLabel = res.model.length() > 0 ? res.model : firstModel(models);
                try {
                    AiSettings.recordCall(DiagnosticActivity.this, modelLabel,
                            res.ok ? res.inputTokens : inputTokens, maxTokens, res.ok, res.error);
                    SecurityLog.add(DiagnosticActivity.this, "ai",
                            kind + " " + (res.ok ? "ok" : "failed") + " model=" + modelLabel);
                } catch (Throwable ignored) {}
                final AiEnhancer.Result fres = res;
                final String fmodel = modelLabel;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        aiBusy = false;
                        updateAiStatus();
                        String label = "profile".equals(kind) ? "AI 候选建议" : "AI 复核";
                        if (fres.ok) {
                            targetView.setTextColor(Ui.C_TEXT);
                            targetView.setText("【" + label + " · " + fmodel
                                    + " · 仅供参考】\n\n" + fres.text);
                            aiStatusView.setText(label + "完成；本地结果是主依据，模型可能出错。");
                            aiStatusView.setTextColor(Ui.C_WARN);
                        } else {
                            targetView.setTextColor(Ui.C_DANGER);
                            targetView.setText(label + "未完成：" + fres.error
                                    + "\n\n本地诊断结果仍保留，可继续使用。");
                            aiStatusView.setText("AI 不可用，已回退本地诊断；可稍后重试。");
                            aiStatusView.setTextColor(Ui.C_WARN);
                        }
                    }
                });
            }
        }, "ai-review").start();
    }

    private static String firstModel(String models) {
        if (models == null) return "";
        String[] parts = models.split(",");
        for (String p : parts) if (p.trim().length() > 0) return p.trim();
        return "";
    }

    private void confirmClear() {
        new GlassSheet.Builder(this)
                .setTitle("清空本机成功/失败记忆？")
                .setMessage("只删除本机的引擎/profile 成功失败计数和最近向导日志；不会卸载模块、不会改变 Root 状态，也不会恢复。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        MemoryStore.save(DiagnosticActivity.this, LocalMemory.empty());
                        MemoryStore.saveLastAttempt(DiagnosticActivity.this, "");
                        memory = LocalMemory.empty();
                        memoryView.setText(memory.display(deviceKey, 8));
                        Ui.toast(DiagnosticActivity.this, "本机记忆已清空");
                    }
                }).show();
    }
}
