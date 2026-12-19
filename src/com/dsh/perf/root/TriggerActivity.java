package com.dsh.perf.root;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 触发任务配置：充电/断开、过温/冷却时执行本地脚本库中用户确认过的非高风险脚本。
 * 仅在 Phoenix 前台守护运行时由它检查；不内置 CPU/GPU 写入，也不在后台主动请求授权。
 */
public class TriggerActivity extends Activity {
    private static final int T_CHARGE = 0;
    private static final int T_CHARGE_RESTORE = 1;
    private static final int T_HEAT = 2;
    private static final int T_COOL = 3;

    private CheckBox chargeCheck;
    private CheckBox heatCheck;
    private EditText thresholdEdit;
    private TextView chargeView;
    private TextView chargeRestoreView;
    private TextView heatView;
    private TextView coolView;
    private TextView lastView;

    private String chargeId = "";
    private String chargeRestoreId = "";
    private String heatId = "";
    private String coolId = "";

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        if (!AppIntegrity.isOfficial(this)) {
            Ui.toast(this, "非官方签名，已禁用触发任务");
            finish();
            return;
        }
        if (!AccessGate.hasDeviceAuth(this)) {
            Ui.toast(this, "请先在主界面完成协议与本机授权");
            finish();
            return;
        }
        RootBridge.init(getApplicationContext());
        ShizukuBridge.init(getApplicationContext());
        setContentView(Ui.backgroundWrapStatic(this, Ui.scroll(this, buildPage())));
        loadConfig();
    }

    private View buildPage() {
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        page.addView(back);
        page.addView(Ui.dim(this, "提权tools · 触发任务"));
        page.addView(Ui.title(this, "充电 / 过温触发脚本"));
        page.addView(Ui.dim(this,
                "只在用户开启 Phoenix 前台守护时，由它的工作线程按条件检查。"
                        + "任务动作是本地脚本库里你录制的“非高风险”脚本；本页不内置 CPU/GPU 写入，"
                        + "也不会为了触发任务偷偷申请授权。Phoenix 关闭、通道不可用或无权限时不会执行。"),
                Ui.mp(this, 2));

        LinearLayout charge = Ui.card(this);
        charge.addView(Ui.h2(this, "充电条件"));
        chargeCheck = Ui.check(this, "充电时执行优化脚本");
        charge.addView(chargeCheck, Ui.mp(this, 4));
        chargeView = addPicker(charge, "充电优化脚本（必选）", T_CHARGE);
        chargeRestoreView = addPicker(charge, "断开充电后的恢复脚本（可选）", T_CHARGE_RESTORE);
        charge.addView(Ui.tv(this,
                "电流状态来自电池广播；插电/断开是边沿触发，每个充电周期最多尝试 3 次，"
                        + "至少间隔约 45 秒。脚本失败不会自动重试到无限；可随时关闭。",
                11.5f, Ui.C_DIM), Ui.mp(this, 4));
        page.addView(charge, Ui.mp(this, 12));

        LinearLayout heat = Ui.card(this);
        heat.addView(Ui.h2(this, "过温条件"));
        heatCheck = Ui.check(this, "温度达到阈值时执行降频脚本");
        heat.addView(heatCheck, Ui.mp(this, 4));
        LinearLayout tr = Ui.row(this);
        tr.addView(Ui.tv(this, "阈值（°C，40–100）：", 12.5f, Ui.C_TEXT));
        thresholdEdit = Ui.edit(this, "75", false);
        thresholdEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        thresholdEdit.setTextSize(13f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tr.addView(thresholdEdit, tlp);
        heat.addView(tr, Ui.mp(this, 6));
        heatView = addPicker(heat, "过温降频脚本（必选）", T_HEAT);
        coolView = addPicker(heat, "冷却后的恢复脚本（可选）", T_COOL);
        heat.addView(Ui.tv(this,
                "温度优先取 thermal_zone 中的 SoC/CPU/GPU 最热有效值；不可读时回退电池温度。"
                        + "阈值与冷却线相差 3°C（回落 3°C 才算冷却），避免在边界反复触发。",
                11.5f, Ui.C_DIM), Ui.mp(this, 4));
        page.addView(heat, Ui.mp(this, 12));

        LinearLayout actions = Ui.card(this);
        actions.addView(Ui.h2(this, "保存与状态"));
        Button save = Ui.button(this, "保存并启用所选条件…", true);
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmSave(); }
        });
        actions.addView(save, Ui.btnLp(this, 6));
        LinearLayout row = Ui.row(this);
        Button off = Ui.button(this, "全部关闭", false);
        off.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                AutoTriggers.disableAll(TriggerActivity.this);
                AutoTriggers.resetEpisodes(TriggerActivity.this);
                render();
                Ui.toast(TriggerActivity.this, "已关闭充电/过温触发");
            }
        });
        Button phoenix = Ui.button(this, "Phoenix 守护", false);
        phoenix.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(TriggerActivity.this, PhoenixActivity.class));
            }
        });
        row.addView(off, Ui.wp(this, 1f, 0));
        row.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        row.addView(phoenix, Ui.wp(this, 1f, 0));
        actions.addView(row, Ui.mp(this, 8));
        actions.addView(Ui.tv(this,
                "脚本必须来自本地脚本库；含下载、安装、删除、改系统设置、重启/杀进程、"
                        + "写入敏感路径等高风险模式的脚本会被拒绝用于自动触发。"
                        + "自动触发只说明“按条件执行”，不保证脚本在特定机型上成功。", 11.5f, Ui.C_DIM), Ui.mp(this, 4));
        page.addView(actions, Ui.mp(this, 12));

        LinearLayout last = Ui.card(this);
        last.addView(Ui.h2(this, "最近一次触发"));
        lastView = Ui.tv(this, "尚无触发记录。", 12, Ui.C_DIM);
        lastView.setTextIsSelectable(true);
        last.addView(lastView, Ui.mp(this, 4));
        page.addView(last, Ui.mp(this, 12));
        return page;
    }

    private TextView addPicker(LinearLayout card, String label, final int target) {
        TextView tv = Ui.tv(this, "", 12, Ui.C_DIM);
        card.addView(Ui.tv(this, label, 12, Ui.C_DIM), Ui.mp(this, 5));
        card.addView(tv, Ui.mp(this, 1));
        Button b = Ui.smallCapsule(this, "选择脚本");
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickScript(target); }
        });
        card.addView(b, Ui.mp(this, 3));
        return tv;
    }

    private void loadConfig() {
        chargeId = AutoTriggers.chargeScript(this);
        chargeRestoreId = AutoTriggers.chargeRestoreScript(this);
        heatId = AutoTriggers.heatScript(this);
        coolId = AutoTriggers.coolScript(this);
        chargeCheck.setChecked(AutoTriggers.chargeEnabled(this));
        heatCheck.setChecked(AutoTriggers.heatEnabled(this));
        thresholdEdit.setText(String.valueOf(AutoTriggers.heatThreshold(this)));
        render();
    }

    private void render() {
        chargeView.setText("当前：" + name(chargeId));
        chargeRestoreView.setText("当前：" + name(chargeRestoreId));
        heatView.setText("当前：" + name(heatId));
        coolView.setText("当前：" + name(coolId));
        String last = AutoTriggers.lastResult(this);
        lastView.setText(last.length() == 0 ? "尚无触发记录。" : last);
    }

    private String name(String id) {
        ScriptLibrary.Script s = ScriptLibrary.findById(this, id);
        return s == null ? "未设置" : s.name;
    }

    private void pickScript(final int target) {
        final List<ScriptLibrary.Script> all = new ArrayList<ScriptLibrary.Script>();
        for (ScriptLibrary.Script s : ScriptLibrary.templates()) {
            if (AutoTriggers.scriptAllowed(s)) all.add(s);
        }
        for (ScriptLibrary.Script s : ScriptLibrary.custom(this)) {
            if (AutoTriggers.scriptAllowed(s)) all.add(s);
        }
        String[] labels = new String[all.size() + 1];
        labels[0] = "（不设置）";
        for (int i = 0; i < all.size(); i++) {
            labels[i + 1] = all.get(i).name
                    + (all.get(i).custom ? " · 自定义" : " · 模板");
        }
        new GlassSheet.Builder(this)
                .setTitle("选择本地脚本（仅非高风险）")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        String id = which == 0 ? "" : all.get(which - 1).id;
                        if (target == T_CHARGE) chargeId = id;
                        else if (target == T_CHARGE_RESTORE) chargeRestoreId = id;
                        else if (target == T_HEAT) heatId = id;
                        else coolId = id;
                        render();
                    }
                }).show();
    }

    private void confirmSave() {
        boolean chargeOn = chargeCheck.isChecked();
        boolean heatOn = heatCheck.isChecked();
        if (!chargeOn && !heatOn) {
            Ui.toast(this, "至少启用一个条件，或点“全部关闭”");
            return;
        }
        if (chargeOn) {
            ScriptLibrary.Script s = ScriptLibrary.findById(this, chargeId);
            if (s == null) { Ui.toast(this, "充电优化脚本未选择"); return; }
            if (!AutoTriggers.scriptAllowed(s)) { Ui.toast(this, "充电优化脚本含高风险命令，不能自动触发"); return; }
            ScriptLibrary.Script r = ScriptLibrary.findById(this, chargeRestoreId);
            if (chargeRestoreId.length() > 0 && (r == null || !AutoTriggers.scriptAllowed(r))) {
                Ui.toast(this, "充电恢复脚本为空或含高风险命令"); return;
            }
        }
        if (heatOn) {
            ScriptLibrary.Script s = ScriptLibrary.findById(this, heatId);
            if (s == null) { Ui.toast(this, "过温降频脚本未选择"); return; }
            if (!AutoTriggers.scriptAllowed(s)) { Ui.toast(this, "过温降频脚本含高风险命令，不能自动触发"); return; }
            ScriptLibrary.Script r = ScriptLibrary.findById(this, coolId);
            if (coolId.length() > 0 && (r == null || !AutoTriggers.scriptAllowed(r))) {
                Ui.toast(this, "冷却恢复脚本为空或含高风险命令"); return;
            }
        }
        int threshold;
        try { threshold = Integer.parseInt(thresholdEdit.getText().toString().trim()); }
        catch (Throwable t) { threshold = -1; }
        if (threshold < 40 || threshold > 100) {
            Ui.toast(this, "温度阈值需在 40–100°C");
            return;
        }
        final boolean fCharge = chargeOn;
        final boolean fHeat = heatOn;
        final int fThreshold = threshold;
        StringBuilder plan = new StringBuilder();
        plan.append("充电触发：").append(chargeOn ? "开启" : "关闭");
        if (chargeOn) {
            plan.append("；优化脚本=").append(name(chargeId))
                    .append("；恢复脚本=").append(name(chargeRestoreId));
        }
        plan.append("\n过温触发：").append(heatOn ? "开启" : "关闭");
        if (heatOn) {
            plan.append("；阈值=").append(threshold).append("°C；降频脚本=").append(name(heatId))
                    .append("；冷却脚本=").append(name(coolId));
        }
        plan.append("\n\n触发时会在后台执行上面选定的脚本；仅在 Phoenix 前台守护运行时检查。"
                + "高风险脚本已被排除；关闭 Phoenix 或条件后不会触发。");
        SlideConfirmDialog.show(this, "保存并启用自动触发？", plan.toString(),
                "向右滑动保存并启用",
                new Runnable() {
                    public void run() {
                        applyConfig(fCharge, fHeat, fThreshold);
                    }
                });
    }

    private void applyConfig(boolean chargeOn, boolean heatOn, int threshold) {
        AutoTriggers.setChargeEnabled(this, chargeOn);
        AutoTriggers.setHeatEnabled(this, heatOn);
        AutoTriggers.setChargeScript(this, chargeId);
        AutoTriggers.setChargeRestoreScript(this, chargeRestoreId);
        AutoTriggers.setHeatScript(this, heatId);
        AutoTriggers.setCoolScript(this, coolId);
        AutoTriggers.setHeatThreshold(this, threshold);
        AutoTriggers.resetEpisodes(this);
        render();
        Ui.toast(this, "已保存触发配置；仅在 Phoenix 守护运行时生效");
    }
}
