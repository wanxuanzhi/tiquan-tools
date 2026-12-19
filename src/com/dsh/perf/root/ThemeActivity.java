package com.dsh.perf.root;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 可选界面主题：纯黑 OLED 背景与高对比度文字/描边。只影响本应用，不改系统设置。 */
public class ThemeActivity extends Activity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applyTheme(this);
        Ui.applySystemBars(this);
        if (!AppIntegrity.isOfficial(this)) {
            Ui.toast(this, I18n.t(this, "非官方签名，已禁用主题设置", "Unofficial signature: theme settings disabled"));
            finish();
            return;
        }
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, I18n.t(this, "‹ 返回", "‹ Back"), 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        page.addView(back);
        page.addView(Ui.dim(this, I18n.t(this, "提权tools · 显示主题", "Tiquan tools · Display theme")));
        page.addView(Ui.title(this, I18n.t(this, "纯黑 OLED / 高对比度", "Pure-black OLED / High contrast")));
        page.addView(Ui.dim(this, I18n.t(this,
                "只影响本应用界面，不修改系统主题、无障碍设置或任何系统文件。默认关闭。"
                        + "切换后本页立即重建；其他已经打开的页面重新进入后生效。",
                "Affects this app only; it does not change the system theme, accessibility settings, or any system file. Off by default. This page rebuilds immediately; other open pages pick it up after you re-enter them.")), Ui.mp(this, 2));

        LinearLayout card = Ui.card(this);
        final CheckBox oled = Ui.check(this, I18n.t(this, "纯黑 OLED 背景（不绘制弥散光晕）", "Pure-black OLED background (no animated glow)"));
        oled.setChecked(ThemeSettings.oled(this));
        oled.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                ThemeSettings.setOled(ThemeActivity.this, checked);
                Ui.applyTheme(ThemeActivity.this);
                recreate();
            }
        });
        card.addView(oled, Ui.mp(this, 8));
        card.addView(Ui.tv(this, I18n.t(this,
                "开启后页面背景使用纯黑；卡片仍是本应用自己的深色玻璃层。可减少 OLED 发光面积，"
                        + "但不保证省电比例。",
                "When on, the page background is pure black; cards keep this app's dark glass layers. It can reduce lit OLED area but does not guarantee a power saving."), 12, Ui.C_DIM), Ui.mp(this, 4));

        final CheckBox contrast = Ui.check(this, I18n.t(this, "高对比度文字与描边", "High-contrast text and outlines"));
        contrast.setChecked(ThemeSettings.highContrast(this));
        contrast.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                ThemeSettings.setHighContrast(ThemeActivity.this, checked);
                Ui.applyTheme(ThemeActivity.this);
                recreate();
            }
        });
        card.addView(contrast, Ui.mp(this, 12));
        card.addView(Ui.tv(this, I18n.t(this,
                "主要文字改为纯白，次要文字/描边更亮。它只改变几个通用颜色，不保证所有硬编码颜色"
                        + "都达到 WCAG 对比度；系统字体放大仍由系统设置控制。",
                "Primary text becomes pure white; secondary text and outlines get brighter. This only changes a few shared colors and does not guarantee WCAG contrast for every hardcoded color. System font scaling is still controlled by the system."), 12, Ui.C_DIM), Ui.mp(this, 4));
        page.addView(card, Ui.mp(this, 12));

        page.addView(Ui.tv(this, I18n.t(this,
                "应用内字号在“设置”页单独调节（85%–135%）；全应用英文资源已补齐。系统字体缩放也会影响本应用使用的 sp 文本。",
                "In-app font size is adjusted separately in Settings (85%–135%). English resources now cover all tool pages. System font scaling also affects the sp text used by this app."),
                11.5f, Ui.C_DIM), Ui.mp(this, 14));

        Button close = Ui.button(this, I18n.t(this, "关闭", "Close"), false);
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        page.addView(close, Ui.btnLp(this, 12));

        setContentView(Ui.backgroundWrapStatic(this, Ui.scroll(this, page)));
    }
}
