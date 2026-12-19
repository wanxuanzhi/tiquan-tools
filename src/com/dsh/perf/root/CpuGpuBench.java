package com.dsh.perf.root;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 控制台的 CPU/GPU 实时频率与锁频入口。数据来自 MetricBus 的统一采样线程；
 * 写入仍复用 Tuner 的“备份 → 白名单写入 → 回读”流程，且必须滑动确认。
 */
final class CpuGpuBench {
    private final Activity activity;
    private final boolean authorized;
    private final List<MetricBus.Token> tokens = new ArrayList<MetricBus.Token>();
    private TextView cpu;
    private TextView gpu;
    private TextView gpuLabel;
    private TextView thermal;
    private TextView battery;
    private TextView detail;

    CpuGpuBench(Activity a, boolean authorized) {
        this.activity = a;
        this.authorized = authorized;
        MetricBus.install(a);
        attach();
    }

    View build() {
        boolean en = I18n.english(activity);
        LinearLayout card = Ui.card(activity);
        card.setContentDescription(I18n.t(activity, "CPU GPU 锁频台", "CPU GPU lock bench"));
        LinearLayout head = Ui.row(activity);
        card.addView(head);
        TextView title = Ui.h2(activity, I18n.t(activity, "CPU / GPU 锁频台", "CPU / GPU lock bench"));
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView live = Ui.tv(activity, I18n.t(activity, "实时", "LIVE"), 9.5f, Ui.C_CYAN);
        live.setLetterSpacing(0.12f);
        head.addView(live);

        LinearLayout row1 = Ui.row(activity);
        cpu = metricCell(activity, I18n.t(activity, "CPU 当前最高", "CPU max now"), "—", Ui.C_CYAN);
        gpu = metricCell(activity, "GPU", I18n.t(activity, "读取中", "Reading…"), Ui.C_CYAN);
        gpu.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        gpuLabel = (TextView) ((LinearLayout) gpu.getParent()).getChildAt(0);
        row1.addView(cpu.getParent() == null ? cpu : (View) cpu.getParent(),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row1.addView(new View(activity), new LinearLayout.LayoutParams(Ui.dp(activity, 8), 1));
        row1.addView(gpu.getParent() == null ? gpu : (View) gpu.getParent(),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row1, Ui.mp(activity, 10));

        LinearLayout row2 = Ui.row(activity);
        thermal = metricCell(activity, I18n.t(activity, "最高温度", "Max temp"), "—", Ui.C_WARN);
        battery = metricCell(activity, I18n.t(activity, "电池 / 功率", "Battery / power"), "—", Ui.C_OK);
        row2.addView((View) thermal.getParent(),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row2.addView(new View(activity), new LinearLayout.LayoutParams(Ui.dp(activity, 8), 1));
        row2.addView((View) battery.getParent(),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row2, Ui.mp(activity, 8));

        detail = Ui.tv(activity, authorized
                ? I18n.t(activity, "采样线程读取中…", "Sampling…")
                : I18n.t(activity, "需要先完成本机授权，才能显示完整采样", "Complete device authorization to enable sampling"),
                10.5f, Ui.C_DIM);
        detail.setSingleLine(true);
        detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(detail, Ui.mp(activity, 6));

        android.widget.Button open = Ui.smallCapsule(activity,
                authorized ? I18n.t(activity, "打开锁频台 · 写前备份", "Open lock bench · backup first")
                        : I18n.t(activity, "先授权本机", "Authorize device first"));
        open.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!authorized) {
                    MainActivity.openSecondary(activity, "consent");
                    return;
                }
                showLockBench(activity);
            }
        });
        card.addView(open, Ui.mp(activity, 8));
        return card;
    }

    private TextView metricCell(Activity a, String label, String value, int color) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(new GlassDrawable(a, 16f, GlassDrawable.STYLE_CHIP, 1f));
        box.setPadding(Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 10), Ui.dp(a, 8));
        TextView l = Ui.tv(a, label, 10f, Ui.C_DIM);
        box.addView(l);
        TextView v = Ui.tv(a, value, 15.5f, color);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(v, Ui.mp(a, 2));
        return v;
    }

    private void attach() {
        if (!authorized) return;
        tokens.add(MetricBus.subscribe(MetricBus.CPU_FREQ, new MetricBus.Listener() {
            public void onMetric(String key, String value) {
                if (cpu != null) cpu.setText(value == null || value.length() == 0 ? "—" : value);
            }
        }));
        tokens.add(MetricBus.subscribe(MetricBus.GPU_FREQ, new MetricBus.Listener() {
            public void onMetric(String key, String value) {
                if (gpu != null) {
                    gpu.setText(value == null || value.length() == 0
                            ? I18n.t(activity, "读取中", "Reading…") : value);
                }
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
                if (thermal != null) thermal.setText(value == null || value.length() == 0 ? "—" : value);
            }
        }));
        tokens.add(MetricBus.subscribe(MetricBus.BATTERY_PCT, new MetricBus.Listener() {
            public void onMetric(String key, String value) {
                if (battery == null) return;
                String power = MetricBus.latest(MetricBus.BATTERY_POWER);
                battery.setText((value == null ? "—" : value)
                        + (power.length() == 0 ? "" : " · " + power));
            }
        }));
        tokens.add(MetricBus.subscribe(MetricBus.BATTERY_POWER, new MetricBus.Listener() {
            public void onMetric(String key, String value) {
                if (battery == null) return;
                String pct = MetricBus.latest(MetricBus.BATTERY_PCT);
                battery.setText((pct.length() == 0 ? "—" : pct)
                        + (value == null || value.length() == 0 ? "" : " · " + value));
            }
        }));
        tokens.add(MetricBus.subscribe(MetricBus.CPU_FREQ_DETAIL, new MetricBus.Listener() {
            public void onMetric(String key, String value) {
                if (detail != null && value != null && value.length() > 0) {
                    detail.setText(I18n.english(activity)
                            ? "Clusters: " + value
                            : "各簇：" + value);
                }
            }
        }));
    }

    void dispose() {
        for (MetricBus.Token t : tokens) if (t != null) t.close();
        tokens.clear();
    }

    /** 页面进入后台时停止订阅；采样线程随后自动空闲退出。 */
    void pause() {
        dispose();
    }

    /** 回到前台后重新订阅；字段仍在，不重建卡片。 */
    void resume() {
        if (authorized && tokens.isEmpty()) attach();
    }

    /** 打开锁频台。可从首页、引擎中心或注册表入口调用。 */
    static void showLockBench(final Context context) {
        final Activity a = context instanceof Activity ? (Activity) context : Ui.findActivity(context);
        if (a == null || a.isFinishing()) return;
        if (!AppIntegrity.isOfficial(a)) {
            Ui.toast(a, I18n.t(a, "非官方签名，已禁用调频", "Unofficial build: tuning disabled"));
            return;
        }
        if (!AccessGate.canUseRootTools(a)) {
            Ui.toast(a, I18n.t(a, "请先完成协议与本机授权", "Complete consent and device authorization first"));
            return;
        }
        final GlassLoading loading = GlassLoading.show(a, I18n.t(a, "正在读取 CPU / GPU 频率节点…",
                "Reading CPU / GPU frequency nodes…"));
        new Thread(new Runnable() {
            public void run() {
                final Tuner.Snapshot s;
                try { s = Tuner.scan(); } catch (Throwable t) {
                    final String error = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                    a.runOnUiThread(new Runnable() {
                        public void run() {
                            loading.dismiss();
                            Ui.toast(a, I18n.t(a, "读取频率失败：", "Frequency read failed: ") + error);
                        }
                    });
                    return;
                }
                a.runOnUiThread(new Runnable() {
                    public void run() {
                        loading.dismiss();
                        if (a.isFinishing()) return;
                        showSnapshotSheet(a, s);
                    }
                });
            }
        }, "cpu-gpu-bench-scan").start();
    }

    private static void showSnapshotSheet(final Activity a, final Tuner.Snapshot s) {
        boolean en = I18n.english(a);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(a, 16);
        box.setPadding(pad, Ui.dp(a, 4), pad, Ui.dp(a, 4));

        TextView state = Ui.tv(a, s.root
                        ? I18n.t(a, "已读取真实节点；写入前自动保存备份，只影响本次开机。",
                        "Real nodes read; backup is saved before writes and changes last until reboot.")
                        : (s.error == null || s.error.length() == 0
                        ? I18n.t(a, "没有可用的 Root；可只读查看当前频率，不能写入。",
                        "No usable root; you can inspect clocks but not write.")
                        : s.error),
                12f, s.root ? Ui.C_OK : Ui.C_WARN);
        box.addView(state);

        LinearLayout rows = new LinearLayout(a);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < s.cpus.size(); i++) {
            Tuner.Cpu c = s.cpus.get(i);
            addLine(a, rows, "CPU " + (c.cpus == null || c.cpus.length() == 0 ? ("policy" + i) : c.cpus),
                    Tuner.fmtCpuKhz(c.cur) + "  [" + Tuner.fmtCpuKhz(c.min)
                            + " – " + Tuner.fmtCpuKhz(c.max) + "]");
        }
        if (s.gpu.present) {
            addLine(a, rows, "GPU", Tuner.fmtGpuHz(s.gpu.cur) + "  [" + Tuner.fmtGpuHz(s.gpu.min)
                    + " – " + Tuner.fmtGpuHz(s.gpu.max) + "]"
                    + (s.gpu.model.length() > 0 ? " · " + s.gpu.model : ""));
        } else {
            addLine(a, rows, "GPU", I18n.t(a, "未发现可读调频节点", "No readable clock nodes"));
        }
        box.addView(rows, Ui.mp(a, 8));

        final GlassSheet[] holder = new GlassSheet[1];
        if (!s.root) {
            box.addView(Ui.tv(a, I18n.t(a, "请先在 KernelSU/APatch/Magisk 或 Shizuku shell 授权 Root；"
                            + "本页不会尝试绕过。", "Grant root in KernelSU/APatch/Magisk or Shizuku; no bypass is attempted."),
                    11.5f, Ui.C_DIM), Ui.mp(a, 8));
            new GlassSheet.Builder(a)
                    .setTitle(I18n.t(a, "CPU / GPU 锁频台", "CPU / GPU lock bench"))
                    .setIconGlyph("🎛")
                    .setView(box)
                    .setNegativeButton(I18n.t(a, "关闭", "Close"), null)
                    .show();
            return;
        }

        box.addView(Ui.tv(a, I18n.t(a, "性能预设（滑动确认后写入）", "Performance presets (slide to confirm)"),
                11.5f, Ui.C_DIM), Ui.mp(a, 10));
        final Tuner.Preset[] presets = {
                Tuner.PRESET_POWERSAVE, Tuner.PRESET_BALANCED,
                Tuner.PRESET_PERFORMANCE, Tuner.PRESET_GAMING
        };
        for (int r = 0; r < 2; r++) {
            LinearLayout row = Ui.row(a);
            for (int col = 0; col < 2; col++) {
                final Tuner.Preset p = presets[r * 2 + col];
                android.widget.Button b = Ui.smallCapsule(a, p.label);
                b.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        applyPreset(a, s, p, holder[0]);
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (col > 0) lp.leftMargin = Ui.dp(a, 8);
                row.addView(b, lp);
            }
            box.addView(row, Ui.mp(a, 8));
        }

        android.widget.Button restore = Ui.smallCapsule(a,
                Tuner.hasBackup(a) ? I18n.t(a, "恢复调频备份", "Restore tuning backup")
                        : I18n.t(a, "暂无调频备份", "No tuning backup"));
        restore.setEnabled(Tuner.hasBackup(a));
        restore.setAlpha(Tuner.hasBackup(a) ? 1f : 0.45f);
        restore.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                SlideConfirmDialog.show(a,
                        I18n.t(a, "恢复调频备份？", "Restore tuning backup?"),
                        I18n.t(a, "将把本应用保存的 CPU/GPU 调度器、最小/最大频率写回当前设备；"
                                        + "写后回读，失败会报告但不伪装成功。",
                                "Writes the app-saved CPU/GPU governor and min/max clocks back; verifies after write."),
                        I18n.t(a, "向右滑动恢复", "Slide to restore"),
                        new Runnable() {
                            public void run() {
                                if (holder[0] != null) holder[0].dismiss();
                                performRestore(a);
                            }
                        });
            }
        });
        box.addView(restore, Ui.mp(a, 8));

        new GlassSheet.Builder(a)
                .setTitle(I18n.t(a, "CPU / GPU 锁频台", "CPU / GPU lock bench"))
                .setIconGlyph("🎛")
                .setView(box)
                .setNegativeButton(I18n.t(a, "关闭", "Close"), null)
                .setOnShowListener(new DialogInterface.OnShowListener() {
                    public void onShow(DialogInterface d) {
                        if (d instanceof GlassSheet) holder[0] = (GlassSheet) d;
                    }
                })
                .show();
    }

    private static void applyPreset(final Activity a, final Tuner.Snapshot s, final Tuner.Preset p,
                                    final GlassSheet sheet) {
        SlideConfirmDialog.show(a,
                I18n.t(a, "应用「", "Apply \"") + p.label + I18n.t(a, "」预设？", "\" preset?"),
                I18n.t(a, "将写入 CPU 簇与 GPU 的实际频率档位（不发明设备不支持的频率）；"
                                + "写入前自动备份，写后立即回读。只影响本次开机，可一键恢复。",
                        "Writes real supported CPU/GPU clock steps, backs up first, and reads back. "
                                + "Lasts until reboot; restore is available."),
                I18n.t(a, "向右滑动应用", "Slide to apply"),
                new Runnable() {
                    public void run() {
                        if (sheet != null) {
                            try { sheet.dismiss(); } catch (Throwable ignored) {}
                        }
                        final GlassLoading loading = GlassLoading.show(a,
                                I18n.t(a, "正在写入并回读…", "Applying and verifying…"));
                        new Thread(new Runnable() {
                            public void run() {
                                final Tuner.Result r;
                                try { r = Tuner.applyPreset(a, s, p); } catch (Throwable t) {
                                    showResult(a, loading, false,
                                            t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
                                    return;
                                }
                                showResult(a, loading, r.ok, r.message);
                            }
                        }, "cpu-gpu-bench-apply").start();
                    }
                });
    }

    private static void performRestore(final Activity a) {
        final GlassLoading loading = GlassLoading.show(a,
                I18n.t(a, "正在恢复并回读…", "Restoring and verifying…"));
        new Thread(new Runnable() {
            public void run() {
                final Tuner.Result r;
                try { r = Tuner.restore(a); } catch (Throwable t) {
                    showResult(a, loading, false,
                            t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
                    return;
                }
                showResult(a, loading, r.ok, r.message);
            }
        }, "cpu-gpu-bench-restore").start();
    }

    private static void showResult(final Activity a, final GlassLoading loading,
                                   final boolean ok, final String message) {
        a.runOnUiThread(new Runnable() {
            public void run() {
                loading.dismiss();
                if (a.isFinishing()) return;
                Ui.toast(a, (message == null || message.length() == 0
                        ? (ok ? I18n.t(a, "已完成", "Done") : I18n.t(a, "未完成", "Not completed"))
                        : message));
                if (ok) showLockBench(a);
            }
        });
    }

    private static void addLine(Activity a, LinearLayout parent, String label, String value) {
        LinearLayout row = Ui.row(a);
        TextView l = Ui.tv(a, label, 11f, Ui.C_DIM);
        row.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.38f));
        TextView v = Ui.tv(a, value, 11.5f, Ui.C_TEXT);
        v.setTypeface(Typeface.MONOSPACE);
        row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.62f));
        parent.addView(row, Ui.mp(a, 6));
    }
}
