package com.dsh.perf.root;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 可选 AI 增强设置页。默认关闭，不填 API Key 也能完整使用所有本地功能。
 * 接口地址/模型/Key 独立于原有“联网模型诊断”保存；每次真正发送前仍由诊断页
 * 展示脱敏预览并要求用户手动确认。
 */
public class AiSettingsActivity extends Activity {
    private CheckBox enabled;
    private EditText baseEdit;
    private EditText modelsEdit;
    private EditText keyEdit;
    private EditText maxTokensEdit;
    private EditText priceInEdit;
    private EditText priceOutEdit;
    private TextView logView;
    private TextView statusView;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        if (!AppIntegrity.isOfficial(this)) {
            Ui.toast(this, "非官方签名，已禁用 AI 设置");
            finish();
            return;
        }
        setContentView(Ui.backgroundWrap(this, Ui.scroll(this, buildPage())));
        loadValues();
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
        page.addView(Ui.title(this, "AI 增强（可选）"));
        page.addView(Ui.dim(this,
                "默认关闭。只用你自行填写的 OpenAI 兼容接口做事先预览的复杂日志复核、"
                        + "能力包摘要审计建议和候选 profile 核对建议；不经过官方服务器。"
                        + "不填 Key 或不开启时所有本地规则、诊断、能力包功能照常可用。"), Ui.mp(this, 2));

        LinearLayout switchCard = Ui.card(this);
        switchCard.addView(Ui.h2(this, "总开关"));
        enabled = Ui.check(this, "启用联网 AI 复核（默认关闭；可一键关闭）");
        enabled.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                AiSettings.setEnabled(AiSettingsActivity.this, checked);
                Ui.toast(AiSettingsActivity.this, checked ? "AI 增强已开启；每次发送前仍需预览确认" : "AI 增强已关闭");
                refreshLog();
            }
        });
        switchCard.addView(enabled, Ui.mp(this, 4));
        switchCard.addView(Ui.tv(this,
                "即使开启，也必须先在诊断页/能力包页点 AI 按钮、看到将要发送的内容并再点“发送本次”后才会联网。"
                        + "接口失败/断网/无 Key 时会保留本地诊断结果。", 12, Ui.C_DIM), Ui.mp(this, 4));
        page.addView(switchCard, Ui.mp(this, 12));

        LinearLayout endpoint = Ui.card(this);
        endpoint.addView(Ui.h2(this, "接口（OpenAI 兼容）"));
        endpoint.addView(Ui.dim(this, "独立于原有“联网模型诊断”的配置保存。HTTPS 地址，或本机回环 HTTP。"), Ui.mp(this, 2));
        endpoint.addView(Ui.tv(this, "Base URL", 12, Ui.C_DIM), Ui.mp(this, 6));
        baseEdit = Ui.edit(this, "https://…/v1 或 http://127.0.0.1:7863/v1", false);
        endpoint.addView(baseEdit, Ui.mp(this, 2));
        endpoint.addView(Ui.tv(this, "模型（逗号分隔，按顺序回退）", 12, Ui.C_DIM), Ui.mp(this, 6));
        modelsEdit = Ui.edit(this, "例：your-model", false);
        endpoint.addView(modelsEdit, Ui.mp(this, 2));
        endpoint.addView(Ui.tv(this, "API Key（Android Keystore 加密；本机接口可留空）", 12, Ui.C_DIM), Ui.mp(this, 6));
        keyEdit = Ui.password(this, "API Key");
        endpoint.addView(keyEdit, Ui.mp(this, 2));
        page.addView(endpoint, Ui.mp(this, 12));

        LinearLayout budget = Ui.card(this);
        budget.addView(Ui.h2(this, "Token 与费用上限"));
        budget.addView(Ui.dim(this, "输出 token 上限 64–2048。单价用于本地估算，单位是“你填写的币种 / 百万 token”；不填则不显示费用。"), Ui.mp(this, 2));
        budget.addView(Ui.tv(this, "最大输出 token", 12, Ui.C_DIM), Ui.mp(this, 6));
        maxTokensEdit = Ui.edit(this, "600", false);
        try { maxTokensEdit.setInputType(InputType.TYPE_CLASS_NUMBER); } catch (Throwable ignored) {}
        budget.addView(maxTokensEdit, Ui.mp(this, 2));
        budget.addView(Ui.tv(this, "输入单价 / 百万 token", 12, Ui.C_DIM), Ui.mp(this, 6));
        priceInEdit = Ui.edit(this, "0", false);
        try { priceInEdit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL); } catch (Throwable ignored) {}
        budget.addView(priceInEdit, Ui.mp(this, 2));
        budget.addView(Ui.tv(this, "输出单价 / 百万 token", 12, Ui.C_DIM), Ui.mp(this, 6));
        priceOutEdit = Ui.edit(this, "0", false);
        try { priceOutEdit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL); } catch (Throwable ignored) {}
        budget.addView(priceOutEdit, Ui.mp(this, 2));
        page.addView(budget, Ui.mp(this, 12));

        LinearLayout actions = Ui.card(this);
        actions.addView(Ui.h2(this, "保存与控制"));
        Button save = Ui.button(this, "保存接口与预算", true);
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { saveAll(); }
        });
        actions.addView(save, Ui.mp(this, 2));
        Button diag = Ui.button(this, "打开本地诊断页", false);
        diag.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(AiSettingsActivity.this, DiagnosticActivity.class));
            }
        });
        actions.addView(diag, Ui.mp(this, 8));
        Button clearLog = Ui.smallCapsule(this, "清空调用日志");
        clearLog.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                AiSettings.clearCallLog(AiSettingsActivity.this);
                refreshLog();
                Ui.toast(AiSettingsActivity.this, "调用日志已清空");
            }
        });
        actions.addView(clearLog, Ui.mp(this, 8));
        Button clearEndpoint = Ui.smallCapsule(this, "清空接口与 Key");
        clearEndpoint.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (AiSettings.isEnabled(AiSettingsActivity.this)) {
                    Ui.toast(AiSettingsActivity.this, "请先关闭 AI 增强，再清空接口配置");
                    return;
                }
                baseEdit.setText("");
                modelsEdit.setText("");
                keyEdit.setText("");
                AiSettings.saveEndpoint(AiSettingsActivity.this, "", "", "");
                Ui.toast(AiSettingsActivity.this, "已清空接口地址、模型与 API Key");
                refreshLog();
            }
        });
        actions.addView(clearEndpoint, Ui.mp(this, 8));
        statusView = Ui.tv(this, "", 12, Ui.C_DIM);
        actions.addView(statusView, Ui.mp(this, 6));
        page.addView(actions, Ui.mp(this, 12));

        LinearLayout logCard = Ui.card(this);
        logCard.addView(Ui.h2(this, "最近调用（不含内容）"));
        logCard.addView(Ui.dim(this, "只记录时间、模型、token 估算与成功/失败，不保存输入输出原文。"), Ui.mp(this, 2));
        logView = Ui.tv(this, "暂无调用。", 12, Ui.C_DIM);
        logView.setTextIsSelectable(true);
        logCard.addView(logView, Ui.mp(this, 4));
        page.addView(logCard, Ui.mp(this, 12));

        page.addView(Ui.dim(this,
                "安全边界：API Key 不写日志/不显示明文；仅在每次手动确认后发送脱敏摘要、日志摘录或能力包动作清单。"
                        + "不会自动后台调用、不轮询、不自动重试、不发送完整设备指纹/序列号/账号/文件；"
                        + "但自动脱敏不保证覆盖所有敏感内容，发送前请查看预览。Claude 等非 OpenAI 协议"
                        + "需要自行提供 OpenAI 兼容网关；本应用不保证任何第三方模型的准确性和计费。"),
                Ui.mp(this, 14));
        return page;
    }

    private void loadValues() {
        enabled.setChecked(AiSettings.isEnabled(this));
        baseEdit.setText(AiSettings.base(this));
        modelsEdit.setText(AiSettings.models(this));
        keyEdit.setText(AiSettings.apiKey(this));
        maxTokensEdit.setText(String.valueOf(AiSettings.maxTokens(this)));
        priceInEdit.setText(AiSettings.priceInText(this));
        priceOutEdit.setText(AiSettings.priceOutText(this));
        refreshLog();
    }

    private void refreshLog() {
        String log = AiSettings.callLog(this);
        logView.setText(log == null || log.trim().length() == 0 ? "暂无调用。" : log);
        statusView.setText(AiSettings.isEnabled(this)
                ? "当前状态：已开启（仍需每次发送前确认）" : "当前状态：已关闭");
        statusView.setTextColor(AiSettings.isEnabled(this) ? Ui.C_OK : Ui.C_DIM);
    }

    private void saveAll() {
        String base = baseEdit.getText().toString().trim();
        String models = modelsEdit.getText().toString().trim();
        String key = keyEdit.getText().toString();
        boolean enabled = AiSettings.isEnabled(this);
        if (enabled && (base.length() == 0 || models.length() == 0)) {
            Ui.toast(this, "AI 已开启：接口地址和模型不能为空");
            return;
        }
        if (base.length() > 0) {
            String err = UrlPolicy.checkBase(base);
            if (err != null) {
                Ui.toast(this, "接口地址无效：" + err);
                return;
            }
        }
        int maxTokens;
        try {
            maxTokens = Integer.parseInt(maxTokensEdit.getText().toString().trim());
        } catch (Throwable e) {
            Ui.toast(this, "最大输出 token 必须是整数");
            return;
        }
        maxTokens = AiBudget.clampTokens(maxTokens);
        String pin = priceInEdit.getText().toString().trim();
        String pout = priceOutEdit.getText().toString().trim();
        if (!validPrice(pin) || !validPrice(pout)) {
            Ui.toast(this, "单价只能是非负数字（可留空）");
            return;
        }
        if (pin.length() == 0) pin = "0";
        if (pout.length() == 0) pout = "0";
        AiSettings.saveEndpoint(this, base, models, key);
        AiSettings.saveBudget(this, maxTokens, pin, pout);
        maxTokensEdit.setText(String.valueOf(maxTokens));
        try {
            SecurityLog.add(this, "ai-settings", "saved (enabled=" + AiSettings.isEnabled(this) + ")");
        } catch (Throwable ignored) {}
        Ui.toast(this, "已保存");
        refreshLog();
    }

    private static boolean validPrice(String s) {
        if (s == null || s.length() == 0) return true;
        return s.matches("^[0-9]+(\\.[0-9]+)?$");
    }
}
