package com.dsh.perf.root;

import android.app.Activity;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 磁贴/悬浮球共用的快捷小面板：实时指标 + 四档预设 + 锁频台/自动化/清理入口。
 * 预设和清理仍走滑动确认；自动化的逐次写入由自动化页面单独总开关授权。
 */
public class QuickCenterActivity extends Activity {
    static final String EXTRA_PRESET = "preset";
    private final List<MetricBus.Token> tokens = new ArrayList<MetricBus.Token>();
    private TextView cpu;
    private TextView gpu;
    private TextView gpuLabel;
    private TextView temp;
    private TextView battery;
    private TextView rootLine;
    private TextView autoLine;
    private GlassSheet sheet;
    private boolean resumed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        MetricBus.install(this);
        LinearLayout page = Ui.page(this);
        page.addView(Ui.dim(this, "提权tools · 快捷控制"));
        page.addView(Ui.title(this, I18n.t(this, "快捷控制", "Quick controls")));
        page.addView(Ui.tv(this, I18n.t(this,
                        "一个面板连接磁贴与悬浮球；所有写操作仍需确认。",
                        "One panel for the tile and floating ball; writes still require confirmation."),
                12, Ui.C_DIM), Ui.mp(this, 3));
        setContentView(Ui.backgroundWrap(this, page));
        showPanel();
        String preset = savedInstanceState == null && getIntent() != null
                ? getIntent().getStringExtra(EXTRA_PRESET) : null;
        if ("powersave".equals(preset) || "balanced".equals(preset)
                || "performance".equals(preset) || "gaming".equals(preset)) {
            getIntent().removeExtra(EXTRA_PRESET);
            final String p = preset;
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                public void run() {
                    if (!isFinishing()) {
                        TunerQuickActions.confirmPreset(QuickCenterActivity.this, p, new Runnable() {
                            public void run() { autoLine.setText(autoLineText()); }
                        });
                    }
                }
            }, 350L);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        FloatingBallService.setSuppressed(this, true);
        attach();
        if (sheet == null || !sheet.isShowing()) showPanel();
    }

    @Override
    protected void onPause() {
        resumed = false;
        FloatingBallService.setSuppressed(this, false);
        detach();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        detach();
        GlassLoading.dismissAll(this);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (sheet != null) {
            try { sheet.dismiss(); } catch (Throwable ignored) {}
        }
        finish();
    }

    private void showPanel() {
        if (sheet != null) {
            try { sheet.dismiss(); } catch (Throwable ignored) {}
            sheet = null;
        }
        final boolean en = I18n.english(this);
        final boolean authorized = AccessGate.canUseRootTools(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 16);
        box.setPadding(pad, Ui.dp(this, 4), pad, Ui.dp(this, 4));

        rootLine = Ui.tv(this, I18n.t(this, "Root：读取中…", "Root: reading…"), 12, Ui.C_DIM);
        box.addView(rootLine);
        autoLine = Ui.tv(this, autoLineText(), 11.5f, Ui.C_CYAN);
        box.addView(autoLine, Ui.mp(this, 4));
        if (!authorized) {
            box.addView(Ui.tv(this, I18n.t(this,
                            "当前未完成本机授权：只能查看，不能写入。请先到控制台完成两道门禁。",
                            "Device authorization is incomplete: view only. Complete both gates on Console."),
                    11.5f, Ui.C_DANGER), Ui.mp(this, 6));
        }

        LinearLayout r1 = Ui.row(this);
        MetricBox m1 = metricCell("CPU", "—");
        MetricBox m2 = metricCell("GPU", I18n.t(this, "读取中", "Reading…"));
        cpu = m1.value;
        gpu = m2.value;
        gpuLabel = m2.label;
        r1.addView(m1.box, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r1.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        r1.addView(m2.box, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(r1, Ui.mp(this, 10));

        LinearLayout r2 = Ui.row(this);
        MetricBox m3 = metricCell(I18n.t(this, "最高温度", "Max temp"), "—");
        MetricBox m4 = metricCell(I18n.t(this, "电池", "Battery"), "—");
        temp = m3.value;
        battery = m4.value;
        r2.addView(m3.box, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r2.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        r2.addView(m4.box, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(r2, Ui.mp(this, 8));

        box.addView(Ui.tv(this, I18n.t(this, "性能预设（滑动确认后写入）",
                "Performance presets (slide to confirm)"), 11.5f, Ui.C_DIM), Ui.mp(this, 12));
        String[] keys = {"powersave", "balanced", "performance", "gaming"};
        for (int r = 0; r < 2; r++) {
            LinearLayout row = Ui.row(this);
            for (int c = 0; c < 2; c++) {
                final String key = keys[r * 2 + c];
                Button b = Ui.smallCapsule(this, TunerQuickActions.label(key, en));
                b.setEnabled(authorized);
                b.setAlpha(authorized ? 1f : 0.4f);
                b.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        TunerQuickActions.confirmPreset(QuickCenterActivity.this, key, new Runnable() {
                            public void run() {
                                autoLine.setText(autoLineText());
                                Ui.flashValue(autoLine);
                            }
                        });
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (c > 0) lp.leftMargin = Ui.dp(this, 8);
                row.addView(b, lp);
            }
            box.addView(row, Ui.mp(this, 8));
        }

        LinearLayout shortcuts = Ui.row(this);
        shortcuts.addView(actionButton(I18n.t(this, "锁频台", "Tuner"), new Runnable() {
            public void run() {
                startActivity(new Intent(QuickCenterActivity.this, ToolboxActivity.class)
                        .putExtra("screen", "tuner"));
                finish();
            }
        }), Ui.wp(this, 1f, 0));
        shortcuts.addView(gap());
        shortcuts.addView(actionButton(I18n.t(this, "自动化", "Automation"), new Runnable() {
            public void run() {
                startActivity(new Intent(QuickCenterActivity.this, AutomationActivity.class));
            }
        }), Ui.wp(this, 1f, 0));
        box.addView(shortcuts, Ui.mp(this, 12));

        LinearLayout shortcuts2 = Ui.row(this);
        shortcuts2.addView(actionButton(I18n.t(this, "清理并退出", "Cleanup & exit"), new Runnable() {
            public void run() {
                startActivity(new Intent(QuickCenterActivity.this, DangerActionActivity.class)
                        .putExtra(DangerActionActivity.EXTRA_ACTION, DangerActionActivity.ACTION_CLEANUP));
                finish();
            }
        }), Ui.wp(this, 1f, 0));
        shortcuts2.addView(gap());
        FeatureBuiltins.registerAll();
        final FeaturePlugin rawPinned = FeatureRegistry.INSTANCE.find(FeatureStore.tileFeature(this));
        final FeaturePlugin pinned = rawPinned != null && !redundantPinned(rawPinned.meta().id)
                ? rawPinned : null;
        shortcuts2.addView(actionButton(pinned == null
                        ? (en ? "No pinned shortcut" : "未固定快捷功能")
                        : (en ? "Open: " : "打开：") + pinned.meta().title(en),
                new Runnable() {
                    public void run() {
                        if (pinned == null) {
                            startActivity(new Intent(QuickCenterActivity.this, EngineHubActivity.class));
                        } else {
                            FeatureUi.open(QuickCenterActivity.this, pinned);
                        }
                    }
                }), Ui.wp(this, 1f, 0));
        box.addView(shortcuts2, Ui.mp(this, 8));

        Button diag = Ui.smallCapsule(this, I18n.t(this, "复制脱敏诊断", "Copy redacted diagnostics"));
        diag.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { DiagnosticClipboard.copyRedacted(QuickCenterActivity.this); }
        });
        box.addView(diag, Ui.mp(this, 8));

        if (!authorized) box.addView(Ui.tv(this,
                I18n.t(this, "自动化与频率写入未启用。", "Automation and frequency writes are disabled."),
                10.5f, Ui.C_DIM), Ui.mp(this, 8));
        refreshRootAsync();
        GlassSheet.Builder builder = new GlassSheet.Builder(this)
                .setTitle(I18n.t(this, "快捷控制中心", "Quick control center"))
                .setIconGlyph("⚡")
                .setView(box)
                .setCopyable(true)
                .setCopyProvider(new GlassSheet.CopyProvider() {
                    public CharSequence getCopyText() { return quickSnapshot(); }
                })
                .setNegativeButton(I18n.t(this, "关闭", "Close"), null)
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    public void onDismiss(DialogInterface d) {
                        if (resumed) finish();
                    }
                })
                .setOnShowListener(new DialogInterface.OnShowListener() {
                    public void onShow(DialogInterface d) {
                        if (d instanceof GlassSheet) sheet = (GlassSheet) d;
                    }
                });
        builder.show();
    }

    private static final class MetricBox {
        LinearLayout box;
        TextView label;
        TextView value;
    }

    private MetricBox metricCell(String label, String value) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(new GlassDrawable(this, 16f, GlassDrawable.STYLE_CHIP, 1f));
        box.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        TextView l = Ui.tv(this, label, 10f, Ui.C_DIM);
        box.addView(l);
        TextView v = Ui.tv(this, value, 16, Ui.C_TEXT);
        v.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(v, Ui.mp(this, 2));
        MetricBox out = new MetricBox();
        out.box = box;
        out.label = l;
        out.value = v;
        return out;
    }

    private Button actionButton(String label, final Runnable click) {
        Button b = Ui.smallCapsule(this, label);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { click.run(); }
        });
        return b;
    }

    private View gap() {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        return v;
    }

    private String autoLineText() {
        boolean en = I18n.english(this);
        boolean master = AutomationStore.isEnabled(this);
        String last = AutomationFailure.ensureReadable(AutomationStore.lastResult(this), en);
        if (AutomationFailure.looksLikeFailure(last)
                && (last.contains("建议：") || last.contains("Advice:"))) {
            return I18n.t(this, "本地自动化：", "Automation: ") + last;
        }
        if (!master) return I18n.t(this, "本地自动化：关闭", "Automation: off");
        if (!AutomationService.isRunning()) {
            return I18n.t(this, "本地自动化：已开启，服务未运行",
                    "Automation: enabled, service not running");
        }
        if (last == null || last.length() == 0) {
            return I18n.t(this, "本地自动化：运行中，等待触发",
                    "Automation: running, waiting for a trigger");
        }
        return I18n.t(this, "本地自动化：", "Automation: ") + last;
    }

    private String quickSnapshot() {
        boolean en = I18n.english(this);
        StringBuilder b = new StringBuilder();
        b.append(en ? "Tiquan quick diagnostics\n" : "提权tools 快捷控制快照\n");
        b.append("CPU: ").append(text(MetricBus.latest(MetricBus.CPU_FREQ))).append('\n');
        b.append("GPU: ").append(text(MetricBus.latest(MetricBus.GPU_FREQ))).append('\n');
        String gpuState = MetricBus.latest(MetricBus.GPU_FREQ_STATE);
        if (gpuState != null && gpuState.length() > 0) b.append("GPU state: ").append(gpuState).append('\n');
        b.append(en ? "Temp: " : "最高温度：").append(text(MetricBus.latest(MetricBus.THERMAL_MAX))).append('\n');
        b.append(en ? "Battery: " : "电池：").append(text(MetricBus.latest(MetricBus.BATTERY_PCT)))
                .append(" · ").append(text(MetricBus.latest(MetricBus.BATTERY_POWER))).append('\n');
        if (rootLine != null) b.append(en ? "Root: " : "Root：").append(rootLine.getText()).append('\n');
        b.append(autoLineText()).append('\n');
        b.append(en ? "Generated: " : "生成时间：").append(new java.util.Date()).append('\n');
        return PrivacyRedact.redact(b.toString());
    }

    private static boolean redundantPinned(String id) {
        return "quick_center".equals(id) || "automation".equals(id) || "cpu_tuner".equals(id);
    }

    private void attach() {
        detach();
        MetricBus.install(this);
        tokens.add(MetricBus.subscribe(MetricBus.CPU_FREQ, new MetricBus.Listener() {
            public void onMetric(String key, String value) {
                if (cpu != null) cpu.setText(text(value));
            }
        }));
        tokens.add(MetricBus.subscribe(MetricBus.GPU_FREQ, new MetricBus.Listener() {
            public void onMetric(String key, String value) {
                if (gpu != null) gpu.setText(text(value));
            }
        }));
        tokens.add(MetricBus.subscribe(MetricBus.GPU_FREQ_STATE, new MetricBus.Listener() {
            public void onMetric(String key, String value) {
                if (gpuLabel != null) {
                    String badge = value == null ? "" : value;
                    gpuLabel.setText("GPU" + (badge.length() == 0 ? "" : " · " + badge));
                }
            }
        }));
        tokens.add(MetricBus.subscribe(MetricBus.THERMAL_MAX, new MetricBus.Listener() {
            public void onMetric(String key, String value) {
                if (temp != null) temp.setText(text(value));
            }
        }));
        tokens.add(MetricBus.subscribe(MetricBus.BATTERY_PCT, new MetricBus.Listener() {
            public void onMetric(String key, String value) {
                if (battery != null) battery.setText(text(value));
            }
        }));
        tokens.add(MetricBus.subscribe(MetricBus.BATTERY_POWER, new MetricBus.Listener() {
            public void onMetric(String key, String value) {
                if (battery == null) return;
                String pct = MetricBus.latest(MetricBus.BATTERY_PCT);
                battery.setText(text(pct) + (value == null || value.length() == 0 ? "" : " · " + value));
            }
        }));
    }

    private void detach() {
        for (MetricBus.Token t : tokens) if (t != null) t.close();
        tokens.clear();
    }

    private static String text(String s) {
        return s == null || s.length() == 0 ? "—" : s;
    }

    private void refreshRootAsync() {
        if (!AccessGate.canUseRootTools(this)) {
            if (rootLine != null) {
                rootLine.setText(I18n.t(this, "Root：未完成本机授权", "Root: device authorization required"));
            }
            return;
        }
        new Thread(new Runnable() {
            public void run() {
                final RootStatusCenter.Snapshot s;
                try { s = RootStatusCenter.collect(QuickCenterActivity.this); }
                catch (Throwable t) { return; }
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (rootLine == null || isFinishing()) return;
                        rootLine.setText(I18n.t(QuickCenterActivity.this, "Root：", "Root: ")
                                + s.rootText + " · " + s.engineText);
                    }
                });
            }
        }, "quick-center-root").start();
    }
}
