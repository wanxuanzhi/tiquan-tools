package com.dsh.perf.root;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 固定 4 Tab 骨架。根页面用 Ui.backgroundWrap(..., TabBar.wrap(...)) 包一层，
 * 子页面不再显示底部栏；Tab 切换只发生在根 Activity 之间，避免功能越多首页越高。
 */
final class TabBar {
    static final int CONSOLE = 0;
    static final int ENGINE = 1;
    static final int TOOLBOX = 2;
    static final int SETTINGS = 3;

    private static final String[] GLYPHS = {"◉", "⚙", "▦", "☰"};
    private static final String[] ZH = {"控制台", "引擎", "工具箱", "设置"};
    private static final String[] EN = {"Console", "Engines", "Toolbox", "Settings"};

    private TabBar() {}

    static View wrap(Activity a, View content, int active) {
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0x00000000);
        if (content != null) {
            root.addView(content, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            root.addView(new View(a), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }
        root.addView(buildBar(a, active));
        return root;
    }

    private static View buildBar(final Activity a, int active) {
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(a, 8), Ui.dp(a, 8), Ui.dp(a, 8), Ui.dp(a, 8));
        bar.setMinimumHeight(Ui.dp(a, 64));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF20A0F18);
        float r = Ui.dp(a, 24);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        bg.setStroke(Ui.dp(a, 1), 0x22FFFFFF);
        bar.setBackground(bg);
        for (int i = 0; i < 4; i++) {
            final int tab = i;
            boolean on = i == active;
            LinearLayout item = new LinearLayout(a);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setClickable(true);
            item.setFocusable(true);
            item.setContentDescription(label(a, i));
            item.setPadding(Ui.dp(a, 6), Ui.dp(a, 7), Ui.dp(a, 6), Ui.dp(a, 7));
            item.setBackground(Ui.round(on ? 0x261E3A5F : 0x00000000, 18, 0, 0, a));
            Ui.attachPressSpring(item);
            TextView glyph = Ui.tv(a, GLYPHS[i], 17, on ? Ui.C_ACCENT : 0xFF7B8496);
            glyph.setGravity(Gravity.CENTER);
            item.addView(glyph);
            TextView label = Ui.tv(a, label(a, i), 10.5f, on ? Ui.C_TEXT : 0xFF7B8496);
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            item.addView(label, Ui.mp(a, 2));
            item.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (tab != active) open(a, tab);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = Ui.dp(a, 2);
            bar.addView(item, lp);
        }
        return bar;
    }

    private static String label(Activity a, int tab) {
        return I18n.english(a) ? EN[tab] : ZH[tab];
    }

    /** 打开另一个根 Tab；旧根页面退出，避免形成“Tab 返回链”。 */
    static void open(Activity from, int tab) {
        if (from == null) return;
        Class<?> target;
        switch (tab) {
            case ENGINE: target = EngineHubActivity.class; break;
            case TOOLBOX: target = ToolboxActivity.class; break;
            case SETTINGS: target = SettingsActivity.class; break;
            case CONSOLE:
            default: target = MainActivity.class; break;
        }
        try {
            Intent i = new Intent(from, target);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            from.startActivity(i);
            from.finish();
        } catch (Throwable t) {
            Ui.toast(from, I18n.t(from, "无法打开页面", "Unable to open page"));
        }
    }
}
