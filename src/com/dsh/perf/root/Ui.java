package com.dsh.perf.root;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.Build;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.WeakHashMap;

/** 提权tools 的代码 UI：液态玻璃深色主题、统一间距、轻量动画与性能友好的背景。 */
final class Ui {
    private static final int DEFAULT_BG = 0xFF06070A;
    private static final int DEFAULT_CARD = 0xCC131B27;
    private static final int DEFAULT_CARD2 = 0xFF1E2938;
    private static final int DEFAULT_TEXT = 0xFFF2F5FA;
    private static final int DEFAULT_DIM = 0xFF8E95A5;
    private static final int DEFAULT_ACCENT = 0xFF5B8CFF;
    private static final int DEFAULT_CYAN = 0xFF38BDF8;
    private static final int DEFAULT_DANGER = 0xFFFF8A8A;
    private static final int DEFAULT_OK = 0xFF34D399;
    private static final int DEFAULT_WARN = 0xFFF5A524;
    private static final int DEFAULT_LINE = 0x24FFFFFF;
    static int C_BG = DEFAULT_BG;
    static int C_CARD = DEFAULT_CARD;
    static int C_CARD2 = DEFAULT_CARD2;
    static int C_TEXT = DEFAULT_TEXT;
    static int C_DIM = DEFAULT_DIM;
    static int C_ACCENT = DEFAULT_ACCENT;
    static int C_CYAN = DEFAULT_CYAN;
    static int C_DANGER = DEFAULT_DANGER;
    static int C_OK = DEFAULT_OK;
    static int C_WARN = DEFAULT_WARN;
    static int C_LINE = DEFAULT_LINE;
    private static volatile boolean oledEnabled = false;
    private static volatile boolean highContrastEnabled = false;
    private static volatile float fontScale = 1f;

    private static final Interpolator PRESS_INTERP = new DecelerateInterpolator(2.2f);
    private static final Interpolator SPRING_INTERP = new OvershootInterpolator(0.7f);
    private static final long IDLE_PAUSE_MS = 30000L;
    private static long lastInteractionAt = SystemClock.uptimeMillis();

    /** 触摸/滚动/页面恢复时调用；空闲 30 秒后暂停大面积光晕和呼吸点，下一次触摸自动恢复。 */
    static void noteTouch() {
        lastInteractionAt = SystemClock.uptimeMillis();
    }

    static boolean animationsAllowed() {
        return SystemClock.uptimeMillis() - lastInteractionAt < IDLE_PAUSE_MS;
    }

    private Ui() {}

    /** 由 Activity/页面在建 UI 前调用；只写本进程的颜色状态，不改系统设置。 */
    static void applyTheme(Context c) {
        if (c == null) return;
        boolean oled = ThemeSettings.oled(c);
        boolean high = ThemeSettings.highContrast(c);
        oledEnabled = oled;
        highContrastEnabled = high;
        fontScale = ThemeSettings.fontScale(c);
        C_BG = oled ? 0xFF000000 : DEFAULT_BG;
        C_CARD = oled ? 0xE6000000 : DEFAULT_CARD;
        C_CARD2 = oled ? 0xFF0A0A0A : DEFAULT_CARD2;
        C_TEXT = high ? 0xFFFFFFFF : DEFAULT_TEXT;
        C_DIM = high ? 0xFFB8C2D4 : DEFAULT_DIM;
        C_ACCENT = high ? 0xFF7AA2FF : DEFAULT_ACCENT;
        C_CYAN = high ? 0xFF5CE1FF : DEFAULT_CYAN;
        C_DANGER = high ? 0xFFFF7B7B : DEFAULT_DANGER;
        C_OK = high ? 0xFF5EE6B5 : DEFAULT_OK;
        C_WARN = high ? 0xFFFFB84D : DEFAULT_WARN;
        C_LINE = high ? 0x55FFFFFF : DEFAULT_LINE;
    }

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

    private static GradientDrawable oval(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    /** 深色状态栏/导航栏，内容仍留在安全区域内；不改变系统权限或窗口层级。 */
    static void applySystemBars(Activity a) {
        if (a == null) return;
        try {
            applyTheme(a);
            Window w = a.getWindow();
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(C_BG);
            w.setNavigationBarColor(C_BG);
        } catch (Throwable ignored) {}
    }

    /** 页面背景：独立 Ambient View + 内容，滚动/渲染只重绘内容，不污染背景层。 */
    static View backgroundWrap(Context c, View content) {
        applyTheme(c);
        FrameLayout root = new FrameLayout(c);
        root.setBackgroundColor(C_BG);
        if (!oledEnabled) {
            LiquidBackgroundView bg = new LiquidBackgroundView(c, true);
            root.addView(bg, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        if (content != null) {
            root.addView(content, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        return root;
    }

    /** 长列表页：保留同一套预渲染玻璃背景，但停止光晕动画，避免列表滚动时整屏合成抖动。 */
    static View backgroundWrapStatic(Context c, View content) {
        applyTheme(c);
        FrameLayout root = new FrameLayout(c);
        root.setBackgroundColor(C_BG);
        if (!oledEnabled) {
            LiquidBackgroundView bg = new LiquidBackgroundView(c, false);
            root.addView(bg, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        if (content != null) {
            root.addView(content, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        return root;
    }

    static LinearLayout page(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(0x00000000);
        l.setPadding(dp(c, 16), dp(c, 20), dp(c, 16), dp(c, 28));
        l.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return l;
    }

    static ScrollView scroll(Context c, View content) {
        ScrollView sv = new ScrollView(c);
        sv.setFillViewport(true);
        sv.setBackgroundColor(0x00000000);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.setClipToPadding(false);
        sv.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    /** 供终端输出等直接创建 TextView 的调用点使用，统一走本地化控件。 */
    static TextView textView(Context c) {
        return new LTextView(c);
    }

    static TextView tv(Context c, CharSequence s, float sp, int color) {
        TextView t = new LTextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * fontScale);
        t.setTextColor(color);
        t.setLineSpacing(dp(c, 2), 1.12f);
        return t;
    }

    static TextView title(Context c, CharSequence s) {
        TextView t = tv(c, s, 27, C_TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static void glowTitle(TextView t, Context c) {
        if (t == null) return;
        try {
            t.setShadowLayer(dp(c, 12), 0, dp(c, 1), 0x805B8CFF);
            if (Build.VERSION.SDK_INT < 28) t.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        } catch (Throwable ignored) {}
    }

    static TextView h2(Context c, CharSequence s) {
        TextView t = tv(c, s, 17, C_TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView dim(Context c, CharSequence s) {
        return tv(c, s, 12.5f, C_DIM);
    }

    static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(new GlassDrawable(c, 26f, GlassDrawable.STYLE_CARD, 1f));
        l.setPadding(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 16));
        l.setClipToOutline(true);
        l.setElevation(dp(c, 2));
        return l;
    }

    static LinearLayout cardStatus(Context c, int style) {
        LinearLayout l = card(c);
        l.setBackground(new GlassDrawable(c, 26f, style, 1f));
        l.setClipToOutline(true);
        return l;
    }

    /** 极客状态胶囊：带颜色圆点/描边的小型状态块。 */
    static LinearLayout stateChip(Context c, String label, String value, int color) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        int stroke = (color & 0x00FFFFFF) | 0x66000000;
        l.setBackground(round(0xCC0B111A, 18, 1, stroke, c));
        l.setPadding(dp(c, 11), dp(c, 8), dp(c, 11), dp(c, 8));
        LinearLayout row = row(c);
        View dot = new View(c);
        dot.setBackground(round(color, 4, 0, 0, c));
        row.addView(dot, new LinearLayout.LayoutParams(dp(c, 6), dp(c, 6)));
        TextView lab = tv(c, label == null ? "" : label, 9.5f, C_DIM);
        lab.setLetterSpacing(0.06f);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.leftMargin = dp(c, 6);
        row.addView(lab, llp);
        l.addView(row);
        TextView val = tv(c, value == null ? "" : value, 12.5f, C_TEXT);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        val.setSingleLine(true);
        val.setEllipsize(TextUtils.TruncateAt.END);
        l.addView(val, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return l;
    }

    /** 2x3 小网格里的玻璃胶囊：上方小标签、下方单行值。 */
    static LinearLayout chip(Context c, String label, String value) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(new GlassDrawable(c, 16f, GlassDrawable.STYLE_CHIP, 1f));
        l.setPadding(dp(c, 12), dp(c, 9), dp(c, 12), dp(c, 9));
        l.setClipToOutline(true);
        TextView lab = tv(c, label == null ? "" : label, 10.5f, C_DIM);
        lab.setLetterSpacing(0.08f);
        l.addView(lab);
        TextView val = tv(c, value == null ? "" : value, 12.5f, C_TEXT);
        val.setSingleLine(true);
        val.setEllipsize(TextUtils.TruncateAt.END);
        l.addView(val, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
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

    static LinearLayout.LayoutParams lpHeight(Context c, int heightDp) {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(c, heightDp));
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
        Button b = new LButton(c);
        int style = fill == C_ACCENT ? GlassDrawable.STYLE_PRIMARY
                : (fill == C_DANGER ? GlassDrawable.STYLE_DANGER : GlassDrawable.STYLE_CARD);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15 * fontScale);
        b.setTextColor(C_TEXT);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setSingleLine(false);
        b.setBackground(new GlassDrawable(c, 26f, style, 1f));
        b.setClipToOutline(true);
        b.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setGravity(Gravity.CENTER);
        try { b.setStateListAnimator(null); } catch (Throwable ignored) {}
        attachPressSpring(b);
        return b;
    }

    static Button dangerButton(Context c, String text) {
        return button(c, text, C_DANGER);
    }

    static Button primaryCapsule(Context c, String text, String subtitle) {
        String textEn = En.t(c, text);
        String subtitleEn = En.t(c, subtitle);
        Button b = button(c, textEn, true);
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append(textEn);
        if (subtitleEn != null && subtitleEn.length() > 0) {
            sb.append("\n").append(subtitleEn);
            sb.setSpan(new RelativeSizeSpan(0.66f), textEn.length(), sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new ForegroundColorSpan(0xD9FFFFFF), textEn.length(), sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        b.setText(sb);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f * fontScale);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 18), dp(c, 9), dp(c, 18), dp(c, 9));
        return b;
    }

    /** 四宫格/小胶囊用：仍是 Button，保留“检测 Root”等原有可访问文本。 */
    static Button smallCapsule(Context c, String title) {
        Button b = button(c, title, false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f * fontScale);
        b.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
        b.setMinHeight(dp(c, 48));
        return b;
    }

    /** 性能监视/工具箱的大号玻璃卡片：图标徽章 + 标题 + 副标题。 */
    static LinearLayout largeAction(Context c, String glyph, String title, String subtitle,
                                    int iconColor, View.OnClickListener click) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(new GlassDrawable(c, 26f, GlassDrawable.STYLE_CARD, 1f));
        l.setClipToOutline(true);
        l.setElevation(dp(c, 3));
        l.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        l.setMinimumHeight(dp(c, 114));
        l.setClickable(true);
        l.setFocusable(true);
        l.setContentDescription(En.t(c, title) + "，" + En.t(c, subtitle));
        l.setOnClickListener(click);
        attachPressSpring(l);

        LinearLayout top = row(c);
        top.addView(iconBadge(c, glyph, iconColor, 38), new LinearLayout.LayoutParams(
                dp(c, 38), dp(c, 38)));
        View spacer = new View(c);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView arrow = tv(c, "›", 22, 0x99FFFFFF);
        top.addView(arrow);
        l.addView(top);

        TextView t = tv(c, title, 16.5f, C_TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        l.addView(t, mp(c, 8));
        TextView s = tv(c, subtitle, 11.5f, C_DIM);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        l.addView(s, mp(c, 2));
        return l;
    }

    static FrameLayout iconBadge(Context c, String glyph, int color, float sizeDp) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(new GlassDrawable(c, sizeDp / 2f, GlassDrawable.STYLE_CHIP, 1f));
        f.setClipToOutline(true);
        TextView g = tv(c, glyph, 18, color);
        g.setGravity(Gravity.CENTER);
        f.addView(g, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return f;
    }

    static void setEnabled(Button b, boolean on) {
        b.setEnabled(on);
        b.setAlpha(on ? 1f : 0.38f);
        if (!on) resetPress(b);
    }

    static void resetPress(View v) {
        if (v == null) return;
        try { v.animate().cancel(); } catch (Throwable ignored) {}
        v.setScaleX(1f);
        v.setScaleY(1f);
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

    static CheckBox check(Context c, String text) {
        CheckBox cb = new LCheckBox(c);
        cb.setText(text);
        cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15 * fontScale);
        cb.setTextColor(C_TEXT);
        cb.setLineSpacing(dp(c, 2), 1.1f);
        cb.setPadding(0, dp(c, 8), 0, dp(c, 8));
        cb.setButtonTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{C_ACCENT, C_DIM}));
        return cb;
    }

    static EditText edit(Context c, String hint, boolean multiline) {
        EditText e = new LEditText(c);
        e.setHint(En.t(c, hint));
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15 * fontScale);
        e.setTextColor(C_TEXT);
        e.setHintTextColor(C_DIM);
        e.setBackground(new GlassDrawable(c, 14f, GlassDrawable.STYLE_CHIP, 1f));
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

    static void toast(Context c, String s) {
        if (c == null || s == null) return;
        s = En.t(c, s);
        Activity a = findActivity(c);
        if (a != null && !a.isFinishing()
                && (Build.VERSION.SDK_INT < 17 || !a.isDestroyed())) {
            // Activity 场景：叠在当前页 content（或正在显示的抽屉）上的毛玻璃胶囊；不再弹系统 Toast。
            GlassSnackbar.show(a, s);
            return;
        }
        // 服务/Application/已结束的 Activity：保留系统 Toast，避免 BadTokenException。
        try { Toast.makeText(c, s, Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) {}
    }

    /** 从 Context / ContextThemeWrapper 里找出 Activity；不是 Activity 上下文时返回 null。 */
    static Activity findActivity(Context c) {
        Context cur = c;
        for (int i = 0; cur != null && i < 8; i++) {
            if (cur instanceof Activity) return (Activity) cur;
            if (!(cur instanceof ContextWrapper)) return null;
            cur = ((ContextWrapper) cur).getBaseContext();
        }
        return null;
    }

    /** 数值微闪：先淡一下再回到完全不透明，不打断正在进行的按压/其它动画。 */
    static void flashValue(TextView t) {
        if (t == null) return;
        try {
            t.animate().cancel();
            t.setAlpha(0.45f);
            t.animate().alpha(1f).setDuration(320)
                    .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        } catch (Throwable ignored) {
            t.setAlpha(1f);
        }
    }

    /** 所有按钮/可点卡片：按下 0.965，松手用 damping≈0.7 的过冲回弹；按压时一次轻触感。 */
    static void attachPressSpring(View v) {
        if (v == null) return;
        // 已经装过就不重复叠加，避免同一次按压触发两次触感/两套动画。
        if (PRESS_WRAPPED.containsKey(v)) return;
        PRESS_WRAPPED.put(v, Boolean.TRUE);
        v.setOnTouchListener(new PressTouch());
    }

    /** 记录已经挂过按压反馈的 View；弱引用，不阻止 View 回收。 */
    private static final WeakHashMap<View, Boolean> PRESS_WRAPPED = new WeakHashMap<View, Boolean>();

    private static final class PressTouch implements View.OnTouchListener {
        @Override public boolean onTouch(View view, MotionEvent event) {
            if (!view.isEnabled()) { resetPress(view); return false; }
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                noteTouch();
                // 只给可点击/有 onClick 的控件触感：纯展示、装饰性 View 不会无意义地振。
                // 通过 View.performHapticFeedback 走系统触感反馈，不需要 VIBRATE 权限，
                // 也遵守系统“触摸时振动”开关；每次按下只触发一次。
                if (view.isClickable() || view.hasOnClickListeners()) {
                    try {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    } catch (Throwable ignored) {}
                }
                view.animate().cancel();
                view.animate().scaleX(0.965f).scaleY(0.965f)
                        .setDuration(120).setInterpolator(PRESS_INTERP).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                view.animate().cancel();
                view.animate().scaleX(1f).scaleY(1f)
                        .setDuration(340).setInterpolator(SPRING_INTERP).start();
            }
            return false;
        }
    }

    /** 小规模错峰入场：最多给顶部信息 + 一组操作按钮用，不在滚动列表里大量使用。 */
    static void staggerIn(Context c, List<View> views) {
        if (views == null) return;
        int index = 0;
        for (int i = 0; i < views.size(); i++) {
            final View v = views.get(i);
            if (v == null) continue;
            final float targetAlpha = v.getAlpha();
            v.setAlpha(0f);
            v.setTranslationY(dp(c, 20));
            final int delay = (index++) * 40;
            v.postDelayed(new Runnable() {
                @Override public void run() {
                    if (!v.isAttachedToWindow()) return;
                    v.animate().alpha(targetAlpha).translationY(0f)
                            .setDuration(440).setStartDelay(0)
                            .setInterpolator(new DecelerateInterpolator(1.4f)).start();
                }
            }, delay);
        }
    }

    /** 横幅/激活态的一次性弹性缩放入场。 */
    static void scaleIn(View v) {
        if (v == null) return;
        v.setAlpha(0f);
        v.setScaleX(0.94f);
        v.setScaleY(0.94f);
        v.postDelayed(new Runnable() {
            @Override public void run() {
                if (!v.isAttachedToWindow()) return;
                v.animate().alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(520).setInterpolator(new OvershootInterpolator(0.7f)).start();
            }
        }, 260);
    }

    /** 单个小圆点呼吸；只在附着、窗口可见且实际可见时运行，页面进后台自动停。 */
    static final class PulseDot extends View {
        private static final long TICK_MS = 80L; // 12.5fps 足以表现很慢的呼吸
        private final boolean active;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private boolean running;
        private final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!running) return;
                if (!isShown()) { running = false; return; }
                boolean animate = animationsAllowed();
                if (animate) {
                    long period = 2400L;
                    float ph = (SystemClock.uptimeMillis() % period) / (float) period;
                    float a = 0.69f + 0.31f * (float) Math.cos(ph * Math.PI * 2f);
                    setAlpha(a);
                } else if (getAlpha() != 1f) {
                    setAlpha(1f);
                }
                handler.postDelayed(this, animate ? TICK_MS : 250L);
            }
        };

        PulseDot(Context c, int color, boolean active) {
            super(c);
            this.active = active;
            setBackground(oval(color));
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            update();
        }

        @Override protected void onDetachedFromWindow() {
            stop();
            super.onDetachedFromWindow();
        }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            update();
        }

        @Override protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            update();
        }

        private void update() {
            if (!active) return;
            boolean visible = isAttachedToWindow() && getWindowVisibility() == VISIBLE && isShown();
            if (visible) start(); else stop();
        }

        private void start() {
            if (running) return;
            running = true;
            handler.postDelayed(tick, TICK_MS);
        }

        private void stop() {
            running = false;
            handler.removeCallbacks(tick);
            setAlpha(1f);
        }
    }
}
