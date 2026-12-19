package com.dsh.perf.root;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 隔离面只读自检 + 手动内核异常脉冲采样。
 * 不隐藏 Root/包名、不修改挂载或属性；只把本机暴露面和可读的内核异常记录展示给机主。
 */
public class IsolationActivity extends Activity {
    private TextView reportView;
    private TextView kernelView;
    private Button refresh;
    private Button sample;
    private boolean busy = false;
    private boolean kernelBusy = false;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        RootBridge.init(getApplicationContext());
        ShizukuBridge.init(getApplicationContext());
        setContentView(Ui.backgroundWrapStatic(this, Ui.scroll(this, buildPage())));
        refreshReport();
    }

    private View buildPage() {
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        page.addView(back);
        page.addView(Ui.dim(this, "提权tools · 隔离面自检"));
        page.addView(Ui.title(this, "隔离自检（只读）"));
        page.addView(Ui.dim(this,
                IsolationAudit.DISCLAIMER_ZH + " 本页只读取本机文件/属性/包名/挂载信息，"
                        + "不提供向其他应用隐藏 Root、改包名、欺骗检测、修改挂载命名空间或系统属性的功能。"), Ui.mp(this, 2));

        LinearLayout report = Ui.card(this);
        report.addView(Ui.h2(this, "检测面"));
        reportView = Ui.tv(this, "正在读取…", 12.5f, Ui.C_TEXT);
        reportView.setTextIsSelectable(true);
        report.addView(reportView, Ui.mp(this, 4));
        refresh = Ui.button(this, "重新只读自检", false);
        refresh.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { refreshReport(); }
        });
        report.addView(refresh, Ui.btnLp(this, 8));
        page.addView(report, Ui.mp(this, 12));

        LinearLayout kernel = Ui.card(this);
        kernel.addView(Ui.h2(this, "内核异常脉冲（手动只读采样）"));
        kernel.addView(Ui.tv(this,
                "点击后通过当前已授权通道执行固定的只读 cat/dmesg 命令，读取 pstore、last_kmsg 与 dmesg 尾部，"
                        + "解析 panic、Oops/BUG、soft/hard lockup、watchdog、hung task 与 avc: denied。"
                        + "pstore 记录可能属于上一次崩溃，不等同于“当前正在发生”；没有写操作。", 12, Ui.C_DIM), Ui.mp(this, 2));
        sample = Ui.button(this, "读取当前/上次内核异常（需 Root/已授权通道）", false);
        sample.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sampleKernel(); }
        });
        kernel.addView(sample, Ui.btnLp(this, 8));
        kernelView = Ui.tv(this, "尚未读取。", 12f, Ui.C_DIM);
        kernelView.setTextIsSelectable(true);
        kernel.addView(kernelView, Ui.mp(this, 6));
        page.addView(kernel, Ui.mp(this, 12));

        page.addView(Ui.tv(this,
                "真正发生 soft lockup/panic 时应用可能已经无法运行；本页只做记录和提示，不能保证回滚。"
                        + "自检结果受系统包可见性、SELinux/权限与设备差异影响，未发现不代表不存在。",
                11.5f, Ui.C_DIM), Ui.mp(this, 14));
        return page;
    }

    private void refreshReport() {
        if (busy) return;
        busy = true;
        Ui.setEnabled(refresh, false);
        refresh.setText("正在读取…");
        new Thread(new Runnable() {
            public void run() {
                IsolationAudit.AuditReport report = null;
                String error = "";
                try {
                    report = IsolationAudit.collect(IsolationActivity.this);
                } catch (Throwable t) {
                    error = t.getClass().getSimpleName() + ": "
                            + (t.getMessage() == null ? "" : t.getMessage());
                }
                final IsolationAudit.AuditReport fr = report;
                final String fe = error;
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        Ui.setEnabled(refresh, true);
                        refresh.setText("重新只读自检");
                        if (fr == null) {
                            reportView.setText("自检不可用：" + fe);
                            return;
                        }
                        StringBuilder sb = new StringBuilder(fr.summaryZh());
                        for (IsolationAudit.Finding f : fr.findings) {
                            sb.append("\n\n[").append(f.severity).append("] ")
                                    .append(f.titleZh).append('\n')
                                    .append(f.detail);
                            if (f.evidence.length() > 0) {
                                sb.append("\n证据：").append(f.evidence);
                            }
                        }
                        sb.append("\n\n建议（只展示，不代改设置）：");
                        String[] recs = IsolationAudit.recommendationsZh();
                        for (String s : recs) sb.append("\n· ").append(s);
                        reportView.setText(sb.toString());
                    }
                });
            }
        }, "isolation-audit").start();
    }

    private void sampleKernel() {
        if (kernelBusy) return;
        if (!AccessGate.canUseRootTools(this)) {
            Ui.toast(this, "请先在主界面完成协议与本机授权");
            return;
        }
        kernelBusy = true;
        Ui.setEnabled(sample, false);
        sample.setText("正在读取内核日志…");
        kernelView.setText("正在经现有通道读取 pstore/last_kmsg/dmesg；如弹出授权请选择。");
        new Thread(new Runnable() {
            public void run() {
                KernelPulse.BaselineCapture capture = null;
                String error = "";
                try {
                    KernelPulse.CommandRunner runner = new KernelPulse.CommandRunner() {
                        public KernelPulse.CommandResult run(String command, int timeoutMs) {
                            RootBridge.CmdResult r = RootBridge.runRoot(command, timeoutMs);
                            return new KernelPulse.CommandResult(r.code, r.out, r.timedOut);
                        }
                    };
                    capture = KernelPulse.captureBaseline(runner, 6000);
                } catch (Throwable t) {
                    error = t.getClass().getSimpleName() + ": "
                            + (t.getMessage() == null ? "" : t.getMessage());
                }
                final KernelPulse.BaselineCapture fc = capture;
                final String fe = error;
                runOnUiThread(new Runnable() {
                    public void run() {
                        kernelBusy = false;
                        if (isFinishing() || isDestroyed()) return;
                        Ui.setEnabled(sample, true);
                        sample.setText("读取当前/上次内核异常（需 Root/已授权通道）");
                        if (fc == null) {
                            kernelView.setText("采样没有结果" + (fe.length() > 0 ? "：" + fe : ""));
                            return;
                        }
                        StringBuilder sb = new StringBuilder();
                        sb.append("可读来源：").append(fc.readableSources()).append(" / ")
                                .append(fc.reads.size())
                                .append(fc.hasReadableSource() ? "（监控在授权通道上可用）" : "（全部不可读，监控未生效）")
                                .append('\n');
                        for (int i = 0; i < fc.reads.size(); i++) {
                            KernelPulse.SourceRead r = fc.reads.get(i);
                            sb.append("· ").append(r.source).append("：").append(r.stateZh());
                            if (r.note.length() > 0) sb.append("（").append(r.note).append("）");
                            sb.append('\n');
                        }
                        int fatal = 0, warn = 0, info = 0;
                        for (KernelPulse.Signal s : fc.baseline.parsed.signals) {
                            if (s.kind.fatal) fatal++;
                            else if (s.kind.severity == KernelPulse.Severity.WARN) warn++;
                            else info++;
                        }
                        sb.append("\n解析到 ").append(fc.baseline.parsed.signals.size())
                                .append(" 个去重信号（致命 ").append(fatal)
                                .append(" / 警告 ").append(warn).append(" / 信息 ").append(info).append("）：\n");
                        int shown = 0;
                        for (KernelPulse.Signal s : fc.baseline.parsed.signals) {
                            if (shown >= 24) {
                                sb.append("… 其余省略\n");
                                break;
                            }
                            sb.append("· [").append(s.kind.severity).append("] ")
                                    .append(s.summaryZh()).append('\n');
                            shown++;
                        }
                        sb.append("\npstore 可能来自上次崩溃；这里的记录不等于“当前正在发生”。\n")
                                .append(KernelPulse.LIMITATIONS_ZH);
                        kernelView.setText(sb.toString());
                    }
                });
            }
        }, "kernel-pulse-sample").start();
    }
}
