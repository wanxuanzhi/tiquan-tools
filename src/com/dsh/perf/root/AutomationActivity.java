package com.dsh.perf.root;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 本地性能自动化配置。写系统的动作由用户一次滑动确认后交给 AutomationService，
 * 服务只在规则边沿写入并保留本应用调频备份；每次条件切换仍会记录并显示结果。
 */
public class AutomationActivity extends Activity {
    private final List<MetricBus.Token> tokens = new ArrayList<MetricBus.Token>();
    private TextView metrics;
    private TextView serviceState;
    private TextView lastResult;
    private TextView thresholdText;
    private Button masterButton;
    private Switch[] ruleSwitches = new Switch[4];
    private EditText gamesEdit;
    private boolean updating = false;
    private boolean resumed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        if (!AccessGate.canUseRootTools(this)) {
            buildBlocked();
            return;
        }
        build();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!AccessGate.canUseRootTools(this)) return;
        resumed = true;
        AutomationService.reconcile(this);
        attach();
        refreshAll();
    }

    @Override
    protected void onPause() {
        resumed = false;
        detach();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        detach();
        super.onDestroy();
    }

    private void buildBlocked() {
        LinearLayout page = Ui.page(this);
        addBack(page);
        page.addView(Ui.dim(this, "本地自动化"));
        page.addView(Ui.title(this, "需要本机授权"));
        page.addView(Ui.tv(this, "自动性能规则会写入 CPU/GPU 频率，必须先完成协议与本机授权。",
                13, Ui.C_TEXT), Ui.mp(this, 6));
        Button go = Ui.button(this, "去完成授权", true);
        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                MainActivity.openSecondary(AutomationActivity.this, "consent");
            }
        });
        page.addView(go, Ui.btnLp(this, 12));
        setContentView(Ui.backgroundWrap(this, Ui.scroll(this, page)));
    }

    private void build() {
        final boolean en = I18n.english(this);
        LinearLayout page = Ui.page(this);
        addBack(page);
        page.addView(Ui.dim(this, I18n.t(this, "本地自动化", "Local automation")));
        page.addView(Ui.title(this, I18n.t(this, "本地自动化", "Local automation")));
        page.addView(Ui.tv(this, I18n.t(this,
                        "让本机按屏幕、游戏前台、温度与充电状态自动切换 CPU/GPU 预设；只影响本次开机。",
                        "Switch CPU/GPU presets from screen, foreground game, temperature, and charging; current boot only."),
                12, Ui.C_DIM), Ui.mp(this, 3));

        LinearLayout status = Ui.card(this);
        status.addView(Ui.h2(this, "实时状态"));
        metrics = Ui.tv(this, "CPU — · 温度 — · 屏幕 — · 充电 —", 12.5f, Ui.C_TEXT);
        status.addView(metrics, Ui.mp(this, 6));
        serviceState = Ui.tv(this, "", 12, Ui.C_DIM);
        status.addView(serviceState, Ui.mp(this, 5));
        lastResult = Ui.tv(this, "", 11.5f, Ui.C_DIM);
        status.addView(lastResult, Ui.mp(this, 3));
        Button copyDiag = Ui.smallCapsule(this, I18n.t(this,
                "复制脱敏诊断", "Copy redacted diagnostics"));
        copyDiag.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                DiagnosticClipboard.copyRedacted(AutomationActivity.this);
            }
        });
        status.addView(copyDiag, Ui.mp(this, 8));
        page.addView(status, Ui.mp(this, 12));

        LinearLayout masterCard = Ui.card(this);
        masterCard.addView(Ui.h2(this, "自动化总开关"));
        masterCard.addView(Ui.tv(this, I18n.t(this,
                        "开启后，规则命中会自动写入频率，不再逐次滑动确认；每次规则切换会记录到脱敏安全日志。"
                                + "首次自动写入会保存独立的自动化基线快照，关闭时会恢复。",
                        "Once enabled, rule hits write clocks automatically without per-event slides. Each transition is logged. "
                                + "The first automatic write saves an independent automation baseline snapshot; disabling restores it."),
                11.5f, Ui.C_DIM), Ui.mp(this, 4));
        masterButton = Ui.button(this, "开启自动化", true);
        masterButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleMaster(); }
        });
        masterCard.addView(masterButton, Ui.btnLp(this, 10));
        page.addView(masterCard, Ui.mp(this, 12));

        LinearLayout rules = Ui.card(this);
        rules.addView(Ui.h2(this, "规则（优先级从高到低）"));
        rules.addView(Ui.tv(this, "息屏 → 省电　·　高温 → 均衡　·　游戏前台 → 性能　·　充电 → 省电"
                        + "\n高温规则有 3°C 回差；冲突时按上面的顺序取最高优先级。",
                11.5f, Ui.C_DIM), Ui.mp(this, 4));
        ruleSwitches[0] = ruleRow(rules, I18n.t(this, "息屏 → 省电", "Screen off → Powersave"),
                I18n.t(this, "屏幕关闭后锁到低性能档；亮屏恢复基线/其他规则。", "Low-power while the screen is off."),
                AutomationStore.screenOff(this), new RuleSetter() {
                    public void set(boolean on) { AutomationStore.setScreenOff(AutomationActivity.this, on); }
                });
        ruleSwitches[1] = ruleRow(rules, I18n.t(this, "高温 → 均衡", "High temp → Balanced"),
                I18n.t(this, "最高温度达到阈值时降档；低于阈值−3°C 才解除。", "Downclocks at the threshold; clears at threshold−3°C."),
                AutomationStore.thermal(this), new RuleSetter() {
                    public void set(boolean on) { AutomationStore.setThermal(AutomationActivity.this, on); }
                });
        ruleSwitches[2] = ruleRow(rules, I18n.t(this, "游戏前台 → 性能", "Game foreground → Performance"),
                I18n.t(this, "仅对下方包名白名单生效；前台探测无 Root/Shizuku 时失败关闭。",
                        "Applies only to the package whitelist below; foreground detection fails closed without root/Shizuku."),
                AutomationStore.game(this), new RuleSetter() {
                    public void set(boolean on) { AutomationStore.setGame(AutomationActivity.this, on); }
                });
        ruleSwitches[3] = ruleRow(rules, I18n.t(this, "充电 → 省电", "Charging → Powersave"),
                I18n.t(this, "充电期间降低频率与发热；拔电后恢复基线/其他规则。",
                        "Reduces clocks and heat while charging; restores on unplug."),
                AutomationStore.charging(this), new RuleSetter() {
                    public void set(boolean on) { AutomationStore.setCharging(AutomationActivity.this, on); }
                });
        page.addView(rules, Ui.mp(this, 12));

        LinearLayout games = Ui.card(this);
        games.addView(Ui.h2(this, "游戏包名白名单"));
        games.addView(Ui.tv(this, "每行/逗号一个包名，最多 20 个；不是包名匹配的 App 不会触发。",
                11.5f, Ui.C_DIM), Ui.mp(this, 4));
        gamesEdit = Ui.edit(this, "com.example.game", true);
        gamesEdit.setText(AutomationStore.gamesCsv(this).replace(',', '\n'));
        gamesEdit.setMinLines(2);
        games.addView(gamesEdit, Ui.mp(this, 6));
        LinearLayout gameButtons = Ui.row(this);
        Button saveGames = Ui.smallCapsule(this, "保存包名");
        saveGames.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                AutomationStore.setGames(AutomationActivity.this, gamesEdit.getText().toString());
                gamesEdit.setText(AutomationStore.gamesCsv(AutomationActivity.this).replace(',', '\n'));
                AutomationService.reconcile(AutomationActivity.this);
                Ui.toast(AutomationActivity.this, "已保存游戏包名");
            }
        });
        Button pickApp = Ui.smallCapsule(this, "从应用选择");
        pickApp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showAppPicker(); }
        });
        gameButtons.addView(saveGames, Ui.wp(this, 1f, 0));
        gameButtons.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        gameButtons.addView(pickApp, Ui.wp(this, 1f, 0));
        games.addView(gameButtons, Ui.mp(this, 8));
        page.addView(games, Ui.mp(this, 12));

        LinearLayout thermal = Ui.card(this);
        thermal.addView(Ui.h2(this, "高温阈值"));
        LinearLayout tr = Ui.row(this);
        thresholdText = Ui.tv(this, "", 20, Ui.C_TEXT);
        thresholdText.setTypeface(Typeface.DEFAULT_BOLD);
        tr.addView(thresholdText, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button minus = Ui.smallCapsule(this, "−5°C");
        minus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                AutomationStore.setThreshold(AutomationActivity.this,
                        AutomationStore.threshold(AutomationActivity.this) - 5);
                refreshAll();
            }
        });
        Button plus = Ui.smallCapsule(this, "+5°C");
        plus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                AutomationStore.setThreshold(AutomationActivity.this,
                        AutomationStore.threshold(AutomationActivity.this) + 5);
                refreshAll();
            }
        });
        tr.addView(minus, new LinearLayout.LayoutParams(Ui.dp(this, 76), ViewGroup.LayoutParams.WRAP_CONTENT));
        tr.addView(plus, new LinearLayout.LayoutParams(Ui.dp(this, 76), ViewGroup.LayoutParams.WRAP_CONTENT));
        thermal.addView(tr, Ui.mp(this, 8));
        thermal.addView(Ui.tv(this, "阈值 45–100°C；读不到温度时不触发高温规则。",
                11f, Ui.C_DIM), Ui.mp(this, 4));
        page.addView(thermal, Ui.mp(this, 12));

        LinearLayout baseline = Ui.card(this);
        baseline.addView(Ui.h2(this, "空档时恢复自动化前快照"));
        baseline.addView(Ui.tv(this, "所有规则解除后，用自动化自己的基线快照恢复 CPU/GPU 调度器、最小/最大频率；"
                        + "不会覆盖或消费用户手动调频的恢复点。若恢复失败会保留快照并明确提示。",
                11.5f, Ui.C_DIM), Ui.mp(this, 4));
        page.addView(baseline, Ui.mp(this, 12));

        page.addView(Ui.tv(this, "注意：这是本地自动化，不是脚本执行器；不会下载命令、不会绕过 Root 授权。"
                        + "若同时启用 Phoenix 充电/过温触发脚本，脚本和性能预设可能互相覆盖。",
                11f, Ui.C_DIM), Ui.mp(this, 16));
        setContentView(Ui.backgroundWrap(this, Ui.scroll(this, page)));
    }

    private interface RuleSetter { void set(boolean on); }

    private Switch ruleRow(LinearLayout parent, String title, String sub, boolean checked,
                           final RuleSetter setter) {
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = Ui.tv(this, title, 14, Ui.C_TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(t);
        TextView s = Ui.tv(this, sub, 11f, Ui.C_DIM);
        texts.addView(s, Ui.mp(this, 2));
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(this);
        sw.setChecked(checked);
        sw.setShowText(false);
        sw.setContentDescription(title);
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (updating) return;
                setter.set(isChecked);
                AutomationService.reconcile(AutomationActivity.this);
                refreshAll();
            }
        });
        row.addView(sw, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(row, Ui.mp(this, 4));
        return sw;
    }

    private void showAppPicker() {
        final List<AppInventory.AppInfo> apps;
        try { apps = AppInventory.list(this, AppInventory.FILTER_USER); }
        catch (Throwable t) { Ui.toast(this, "读取应用列表失败"); return; }
        if (apps == null || apps.isEmpty()) { Ui.toast(this, "没有可选择的用户应用"); return; }
        int limit = Math.min(apps.size(), 100);
        String[] labels = new String[limit];
        for (int i = 0; i < limit; i++) {
            AppInventory.AppInfo info = apps.get(i);
            labels[i] = info.label + " · " + info.packageName;
        }
        new GlassSheet.Builder(this)
                .setTitle("选择要加入白名单的应用（每次一个）")
                .setIconGlyph("＋")
                .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int which) {
                        if (which < 0 || which >= apps.size()) return;
                        String current = gamesEdit.getText().toString().trim();
                        String pkg = apps.get(which).packageName;
                        if (current.length() > 0) current += "\n";
                        gamesEdit.setText(current + pkg);
                        AutomationStore.setGames(AutomationActivity.this, gamesEdit.getText().toString());
                        Ui.toast(AutomationActivity.this, "已加入 " + pkg);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void toggleMaster() {
        if (AutomationStore.isEnabled(this)) {
            SlideConfirmDialog.show(this, "关闭自动化并恢复调频备份？",
                    "会停止前台自动化服务，关闭总开关。如果本应用保存了调频备份（包括自动化首次写入前的快照），"
                            + "关闭后会尝试恢复 CPU/GPU 调度器与频率；失败会明确提示。\n\n"
                            + "不会撤销模块、SELinux 或 Root 授权。",
                    "向右滑动关闭并恢复",
                    new Runnable() {
                        public void run() { disableAutomation(); }
                    });
            return;
        }
        if (!AutomationStore.anyRule(this)) {
            Ui.toast(this, "请先至少开启一条自动化规则");
            return;
        }
        if (!RootStatusNotifier.notificationsAllowed(this)) {
            showNotificationPermission();
            return;
        }
        SlideConfirmDialog.show(this, "开启本地自动化？",
                "开启后，你选定的规则命中时会自动写入 CPU/GPU 频率，不再逐次滑动确认；"
                        + "包括息屏、游戏前台、高温、充电四种条件。\n\n"
                        + "首次写入前会保存本应用调频备份；所有动作记录到脱敏安全日志；"
                        + "重启后 sysfs 调频失效，需要在应用内重新打开自动化。\n\n"
                        + "不使用无障碍服务、不读取通知、不新增权限。",
                "向右滑动开启",
                new Runnable() {
                    public void run() {
                        AutomationStore.setEnabled(AutomationActivity.this, true);
                        boolean ok = AutomationService.startIfEnabled(AutomationActivity.this);
                        if (!ok) {
                            AutomationStore.setEnabled(AutomationActivity.this, false);
                            Ui.toast(AutomationActivity.this, "启动失败：请检查通知权限、Root/Shizuku 或规则");
                        } else {
                            Ui.toast(AutomationActivity.this, "本地自动化已开启");
                        }
                        refreshAll();
                        masterButton.postDelayed(new Runnable() {
                            public void run() { refreshAll(); }
                        }, 1200L);
                    }
                });
    }

    private void disableAutomation() {
        final boolean en = I18n.english(this);
        AutomationStore.setEnabled(this, false);
        AutomationStore.setEngaged(this, false, "");
        AutomationService.stop(this);
        if (!Tuner.hasAutomationBaseline(this)) {
            AutomationStore.setLastResult(this, "已关闭本地自动化");
            Ui.toast(this, "已关闭本地自动化");
            refreshAll();
            return;
        }
        final GlassLoading loading = GlassLoading.show(this, "正在恢复调频备份…");
        new Thread(new Runnable() {
            public void run() {
                final Tuner.Result r;
                try { r = Tuner.restoreAutomationBaseline(AutomationActivity.this); }
                catch (Throwable t) {
                    final String raw = t.getMessage() == null ? "恢复失败" : t.getMessage();
                    final String msg = AutomationFailure.message("恢复失败：", raw, false, en);
                    AutomationStore.setLastResult(AutomationActivity.this, msg);
                    runOnUiThread(new Runnable() { public void run() {
                        loading.dismiss();
                        new GlassSheet.Builder(AutomationActivity.this)
                                .setTitle("恢复未完成")
                                .setMessage(msg)
                                .setPositiveButton("知道了", null)
                                .show();
                        refreshAll();
                    }});
                    return;
                }
                runOnUiThread(new Runnable() {
                    public void run() {
                        loading.dismiss();
                        if (r != null && r.ok) {
                            AutomationStore.setLastResult(AutomationActivity.this,
                                    "已关闭自动化并恢复自动化前调频");
                            Ui.toast(AutomationActivity.this, "已关闭自动化并恢复自动化前调频");
                        } else {
                            String raw = r != null && r.message != null && r.message.length() > 0
                                    ? r.message : "恢复未完成";
                            String msg = AutomationFailure.message("恢复失败：", raw, false, en);
                            AutomationStore.setLastResult(AutomationActivity.this, msg);
                            new GlassSheet.Builder(AutomationActivity.this)
                                    .setTitle("恢复未完成")
                                    .setMessage(msg)
                                    .setPositiveButton("知道了", null)
                                    .show();
                        }
                        refreshAll();
                    }
                });
            }
        }, "automation-restore").start();
    }

    private void showNotificationPermission() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 18);
        box.setPadding(pad, Ui.dp(this, 8), pad, 0);
        box.addView(Ui.tv(this, "本地自动化使用前台服务，必须显示常驻通知，避免在后台静默写入。请先允许本应用通知。",
                13, Ui.C_TEXT));
        Button go = Ui.button(this, "去通知设置", true);
        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    startActivity(new Intent("android.settings.APP_NOTIFICATION_SETTINGS")
                            .putExtra("android.provider.extra.APP_PACKAGE", getPackageName()));
                } catch (Throwable t) {
                    Ui.toast(AutomationActivity.this, "无法打开通知设置");
                }
            }
        });
        box.addView(go, Ui.btnLp(this, 10));
        new GlassSheet.Builder(this)
                .setTitle("权限受限：需要通知权限")
                .setMessage("")
                .setView(box)
                .setNegativeButton("关闭", null)
                .show();
    }

    private void attach() {
        detach();
        MetricBus.install(this);
        tokens.add(MetricBus.subscribe(MetricBus.CPU_FREQ, new MetricBus.Listener() {
            public void onMetric(String key, String value) { refreshStatus(); }
        }));
        for (String key : new String[]{MetricBus.THERMAL_MAX, MetricBus.SCREEN_INTERACTIVE,
                MetricBus.BATTERY_CHARGING}) {
            tokens.add(MetricBus.subscribe(key, new MetricBus.Listener() {
                public void onMetric(String key, String value) { refreshStatus(); }
            }));
        }
    }

    private void detach() {
        for (MetricBus.Token t : tokens) if (t != null) t.close();
        tokens.clear();
    }

    private void refreshStatus() {
        if (metrics == null) return;
        Boolean en = I18n.english(this);
        String cpu = orDash(MetricBus.latest(MetricBus.CPU_FREQ));
        String temp = orDash(MetricBus.latest(MetricBus.THERMAL_MAX));
        String screen = "1".equals(MetricBus.latest(MetricBus.SCREEN_INTERACTIVE))
                ? I18n.t(this, "亮", "On") : I18n.t(this, "灭", "Off");
        String charge = "1".equals(MetricBus.latest(MetricBus.BATTERY_CHARGING))
                ? I18n.t(this, "充电中", "Charging") : I18n.t(this, "未充电", "Not charging");
        metrics.setText("CPU " + cpu + " · " + I18n.t(this, "温度 ", "Temp ") + temp
                + " · " + I18n.t(this, "屏幕 ", "Screen ") + screen
                + " · " + I18n.t(this, "充电 ", "Charge ") + charge);
        if (serviceState != null) {
            serviceState.setText(I18n.t(this, "服务：", "Service: ")
                    + (AutomationService.isRunning() ? I18n.t(this, "运行中", "running")
                    : I18n.t(this, "未运行", "stopped"))
                    + " · " + I18n.t(this, "总开关：", "Master: ")
                    + (AutomationStore.isEnabled(this) ? I18n.t(this, "开", "on") : I18n.t(this, "关", "off")));
        }
    }

    private void refreshAll() {
        if (masterButton == null) return;
        final boolean en = I18n.english(this);
        updating = true;
        try {
            masterButton.setText(AutomationStore.isEnabled(this)
                    ? I18n.t(this, "关闭自动化并恢复原调频", "Disable automation & restore")
                    : I18n.t(this, "开启自动化", "Enable automation"));
            masterButton.setBackground(new GlassDrawable(this, 26f,
                    AutomationStore.isEnabled(this) ? GlassDrawable.STYLE_DANGER : GlassDrawable.STYLE_PRIMARY, 1f));
            boolean[] on = {AutomationStore.screenOff(this), AutomationStore.thermal(this),
                    AutomationStore.game(this), AutomationStore.charging(this)};
            for (int i = 0; i < ruleSwitches.length; i++) {
                if (ruleSwitches[i] != null) ruleSwitches[i].setChecked(on[i]);
            }
            thresholdText.setText(AutomationStore.threshold(this) + "°C");
            if (gamesEdit != null && !gamesEdit.hasFocus()) {
                gamesEdit.setText(AutomationStore.gamesCsv(this).replace(',', '\n'));
            }
            if (lastResult != null) {
                String last = AutomationFailure.ensureReadable(AutomationStore.lastResult(this), en);
                lastResult.setText((en ? "Last: " : "最近结果：") + (last.length() == 0 ? "—" : last));
            }
        } finally {
            updating = false;
        }
        refreshStatus();
    }

    private static String orDash(String s) {
        return s == null || s.length() == 0 ? "—" : s;
    }

    private void addBack(LinearLayout page) {
        TextView back = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
        back.setPadding(0, Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        back.setClickable(true);
        back.setFocusable(true);
        Ui.attachPressSpring(back);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        page.addView(back);
    }
}
