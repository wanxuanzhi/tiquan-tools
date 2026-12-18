package com.dsh.perf.root;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** 小工具：本应用的所有界面都用代码搭，不依赖 XML 布局和 AndroidX。 */
final class Ui {
    static final int C_BG = 0xFF0C1117;
    static final int C_CARD = 0xFF151C24;
    static final int C_CARD2 = 0xFF202A36;
    static final int C_TEXT = 0xFFE6EDF3;
    static final int C_DIM = 0xFF9BA8B5;
    static final int C_ACCENT = 0xFF2F81F7;
    static final int C_DANGER = 0xFFB62324;
    static final int C_OK = 0xFF3FB950;
    static final int C_WARN = 0xFFD29922;
    static final int C_LINE = 0xFF303A46;

    private Ui() {}

    static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    static GradientDrawable round(int fill, int radiusDp, int strokeDp, int strokeColor, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (strokeDp > 0) g.setStroke(dp(c, strokeDp), strokeColor);
        return g;
    }

    static LinearLayout page(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(C_BG);
        l.setPadding(dp(c, 16), dp(c, 18), dp(c, 16), dp(c, 20));
        l.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return l;
    }

    static ScrollView scroll(Context c, View content) {
        ScrollView sv = new ScrollView(c);
        sv.setFillViewport(true);
        sv.setBackgroundColor(C_BG);
        sv.addView(content, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    static TextView tv(Context c, CharSequence s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setLineSpacing(dp(c, 2), 1.12f);
        return t;
    }

    static TextView title(Context c, CharSequence s) {
        TextView t = tv(c, s, 24, C_TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView h2(Context c, CharSequence s) {
        TextView t = tv(c, s, 17, C_TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView dim(Context c, CharSequence s) {
        return tv(c, s, 13, C_DIM);
    }

    static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(round(C_CARD, 16, 1, C_LINE, c));
        l.setPadding(dp(c, 14), dp(c, 13), dp(c, 14), dp(c, 13));
        return l;
    }

    static LinearLayout.LayoutParams mp(Context c, int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (top > 0) lp.topMargin = dp(c, top);
        return lp;
    }

    static LinearLayout.LayoutParams wp(Context c, float weight, int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        if (top > 0) lp.topMargin = dp(c, top);
        return lp;
    }

    static LinearLayout row(Context c) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    static Button button(Context c, String text, boolean primary) {
        return button(c, text, primary ? C_ACCENT : C_CARD2);
    }

    static Button button(Context c, String text, int fill) {
        Button b = new Button(c);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTextColor(0xFFFFFFFF);
        b.setAllCaps(false);
        b.setBackground(round(fill, 12, 1, 0xFF3A4654, c));
        b.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setGravity(Gravity.CENTER);
        return b;
    }

    static Button dangerButton(Context c, String text) {
        return button(c, text, C_DANGER);
    }

    static CheckBox check(Context c, String text) {
        CheckBox cb = new CheckBox(c);
        cb.setText(text);
        cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        cb.setTextColor(C_TEXT);
        cb.setLineSpacing(dp(c, 2), 1.1f);
        cb.setPadding(0, dp(c, 8), 0, dp(c, 8));
        cb.setButtonTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{C_ACCENT, C_DIM}));
        return cb;
    }

    static EditText edit(Context c, String hint, boolean multiline) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        e.setTextColor(C_TEXT);
        e.setHintTextColor(C_DIM);
        e.setBackground(round(0xFF0F151C, 10, 1, C_LINE, c));
        e.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10));
        if (multiline) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            e.setGravity(Gravity.TOP | Gravity.START);
            e.setMinLines(3);
        } else {
            e.setSingleLine(true);
        }
        return e;
    }

    static EditText password(Context c, String hint) {
        EditText e = edit(c, hint, false);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    static void setEnabled(Button b, boolean on) {
        b.setEnabled(on);
        b.setAlpha(on ? 1f : 0.38f);
    }

    static void setEnabled(CheckBox b, boolean on) {
        b.setEnabled(on);
        b.setAlpha(on ? 1f : 0.45f);
    }

    static LinearLayout.LayoutParams btnLp(Context c, int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (top > 0) lp.topMargin = dp(c, top);
        return lp;
    }

    static void toast(Context c, String s) {
        Toast.makeText(c, s, Toast.LENGTH_SHORT).show();
    }
}
