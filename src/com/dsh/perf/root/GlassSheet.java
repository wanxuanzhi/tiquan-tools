package com.dsh.perf.root;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;

/**
 * 从底部升起的毛玻璃抽屉对话框（不使用新的 R.style / R.anim 常量，动画样式用 getIdentifier 获取）。
 *
 * <p>窗口透明、无标题栏、底部对齐、宽度占满、高度自适应；背景由系统 dim 压暗，
 * 点击抽屉外或按返回键等价于 {@link #cancel()}。面板顶部 28dp 圆角、细高光描边、
 * 36×4dp 拖拽条；正文用 {@link SheetScrollView} 限制高度；可拖动面板/顶部下滑关闭，
 * 未超过阈值或速度不够时回弹。</p>
 *
 * <p>所有样式、字号、颜色沿用 {@link Ui} 现有的语义色，不依赖 AndroidX / Material。</p>
 */
public final class GlassSheet extends Dialog {
    private static final ArrayList<WeakReference<GlassSheet>> STACK = new ArrayList<WeakReference<GlassSheet>>();

    private final Activity activity;
    private final Builder spec;
    private final int touchSlop;
    private FrameLayout root;
    private LinearLayout card;
    private SheetScrollView scroll;
    private boolean closing;
    private boolean windowAnim;
    private CharSequence copyText;
    private DragTouch dragTouch;

    /** 正文会随采样变化时，用它在点击复制时重新取值，避免复制到旧的 GPU/CPU 数字。 */
    interface CopyProvider {
        CharSequence getCopyText();
    }

    private GlassSheet(Activity a, Builder spec) {
        super(a, android.R.style.Theme_Material_Dialog_NoActionBar);
        this.activity = a;
        this.spec = spec;
        touchSlop = ViewConfiguration.get(a).getScaledTouchSlop();
        Ui.applyTheme(a);

        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setCancelable(spec.cancelable);
        setCanceledOnTouchOutside(spec.cancelable && spec.canceledOnTouchOutside);
        if (spec.cancelListener != null) setOnCancelListener(spec.cancelListener);
        setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface dialog) {
                unregister();
                if (spec.dismissListener != null) {
                    try { spec.dismissListener.onDismiss(dialog); } catch (Throwable ignored) {}
                }
            }
        });

        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.64f);
            // API 31+：尝试真正的背景模糊（反射以兼容 android-23 编译 SDK）。
            // 厂商/窗口策略不支持时静默回退到半透明玻璃 + dim，不改变交互与安全边界。
            if (Build.VERSION.SDK_INT >= 31) {
                try {
                    WindowManager.LayoutParams lp = w.getAttributes();
                    lp.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
                    WindowManager.LayoutParams.class
                            .getMethod("setBlurBehindRadius", int.class)
                            .invoke(lp, Math.max(1, Ui.dp(activity, 18)));
                    w.setAttributes(lp);
                    w.setDimAmount(0.46f);
                } catch (Throwable ignored) {}
            }
            try {
                w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            } catch (Throwable ignored) {}
            int animStyle = 0;
            try {
                animStyle = a.getResources().getIdentifier("GlassSheetAnim", "style", a.getPackageName());
            } catch (Throwable ignored) {}
            if (animStyle != 0) {
                w.setWindowAnimations(animStyle);
                windowAnim = true;
            } else {
                // 资源缺失时至少保留系统对话框的淡入淡出，避免完全硬切。
                try { w.setWindowAnimations(android.R.style.Animation_Dialog); } catch (Throwable ignored) {}
            }
        }

        buildContent();
    }

    // ---------------------------------------------------------------- 构建内容

    private void buildContent() {
        root = new FrameLayout(activity);
        root.setBackgroundColor(Color.TRANSPARENT);

        card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(new SheetGlassDrawable(activity, 28f));
        card.setClickable(true);
        card.setFocusable(true);
        int padH = Ui.dp(activity, 20);
        card.setPadding(padH, 0, padH, 0);
        dragTouch = new DragTouch();
        card.setOnTouchListener(dragTouch);

        root.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        setContentView(root);

        // 顶部拖拽条：36×4dp。
        FrameLayout handleBox = new FrameLayout(activity);
        View handle = new View(activity);
        handle.setBackground(Ui.round(0x55FFFFFF, 2, 0, 0, activity));
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                Ui.dp(activity, 36), Ui.dp(activity, 4), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        hlp.topMargin = Ui.dp(activity, 10);
        handleBox.addView(handle, hlp);
        card.addView(handleBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(activity, 20)));

        // 标题行：图标 + 标题 + 复制 + 关闭。
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, Ui.dp(activity, 4), 0, Ui.dp(activity, 12));

        CharSequence glyph = spec.iconGlyph;
        if (glyph != null && glyph.length() > 0) {
            View badge = Ui.iconBadge(activity, glyph.toString(), Ui.C_CYAN, 40f);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    Ui.dp(activity, 40), Ui.dp(activity, 40));
            blp.rightMargin = Ui.dp(activity, 12);
            header.addView(badge, blp);
        }

        TextView titleView = Ui.tv(activity, spec.title != null ? spec.title : "", 20f, Ui.C_TEXT);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setSingleLine(false);
        titleView.setMaxLines(3);
        titleView.setEllipsize(null);
        header.addView(titleView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        copyText = spec.copyProvider != null ? spec.copyProvider.getCopyText() : collectCopyText();
        boolean showCopy = copyText != null && copyText.length() > 0
                && (spec.copyable || copyText.length() > 180);
        if (showCopy) {
            TextView copy = glyphButton("⧉", I18n.t(activity, "复制正文", "Copy text"));
            copy.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { copyToClipboard(); }
            });
            header.addView(copy, new LinearLayout.LayoutParams(Ui.dp(activity, 40), Ui.dp(activity, 40)));
        }

        TextView close = glyphButton("×", I18n.t(activity, "关闭", "Close"));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (spec.cancelable) cancel(); else dismiss();
            }
        });
        header.addView(close, new LinearLayout.LayoutParams(Ui.dp(activity, 40), Ui.dp(activity, 40)));

        card.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 正文：消息 / 列表 / 自定义 View，统一放进限高滚动区。
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        boolean hasBody = false;

        if (spec.message != null && spec.message.length() > 0) {
            TextView msg = Ui.tv(activity, spec.message, 15f, Ui.C_TEXT);
            msg.setTextIsSelectable(spec.copyable);
            body.addView(msg, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            hasBody = true;
        }

        if (spec.items != null && spec.items.length > 0) {
            for (int i = 0; i < spec.items.length; i++) {
                View row = glassRow(i, spec.items[i]);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = Ui.dp(activity, i == 0 && !hasBody ? 2 : 8);
                body.addView(row, rlp);
            }
            hasBody = true;
        }

        if (spec.customView != null) {
            View cv = spec.customView;
            if (cv.getParent() instanceof ViewGroup) {
                try { ((ViewGroup) cv.getParent()).removeView(cv); } catch (Throwable ignored) {}
            }
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (hasBody) clp.topMargin = Ui.dp(activity, 10);
            body.addView(cv, clp);
            hasBody = true;
        }

        if (hasBody) {
            scroll = new SheetScrollView(activity);
            scroll.setMaxHeightFraction(0.58f);
            scroll.setPullListener(new SheetScrollView.PullListener() {
                @Override public void onPullStart() {
                    if (!closing) card.animate().cancel();
                }
                @Override public void onPull(float distancePx) {
                    if (!closing) card.setTranslationY(Math.max(0f, distancePx));
                }
                @Override public void onPullRelease(float velocityY) {
                    releaseDrag(velocityY);
                }
            });
            body.setPadding(0, 0, 0, Ui.dp(activity, 2));
            scroll.addView(body, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            card.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        // 底部按钮：主操作高亮，次操作低对比；没有显式按钮且可关闭时补一个“关闭”。
        ArrayList<Btn> buttons = new ArrayList<Btn>();
        if (spec.neutralText != null && spec.neutralText.length() > 0) {
            buttons.add(new Btn(spec.neutralText, spec.neutralListener, DialogInterface.BUTTON_NEUTRAL, false));
        }
        if (spec.negativeText != null && spec.negativeText.length() > 0) {
            buttons.add(new Btn(spec.negativeText, spec.negativeListener, DialogInterface.BUTTON_NEGATIVE, false));
        }
        if (spec.positiveText != null && spec.positiveText.length() > 0) {
            buttons.add(new Btn(spec.positiveText, spec.positiveListener, DialogInterface.BUTTON_POSITIVE, true));
        }
        if (buttons.isEmpty() && spec.cancelable) {
            buttons.add(new Btn("关闭", null, DialogInterface.BUTTON_POSITIVE, true));
        }

        if (!buttons.isEmpty()) {
            LinearLayout footer = new LinearLayout(activity);
            footer.setOrientation(LinearLayout.HORIZONTAL);
            footer.setGravity(Gravity.CENTER);
            footer.setPadding(0, Ui.dp(activity, 14), 0, Ui.dp(activity, 18));
            for (int i = 0; i < buttons.size(); i++) {
                Btn specBtn = buttons.get(i);
                Button b;
                boolean danger = spec.danger || (specBtn.primary
                        && (looksDangerous(spec.title) || looksDangerous(specBtn.text)));
                if (danger && specBtn.primary) b = Ui.dangerButton(activity, specBtn.text.toString());
                else b = Ui.button(activity, specBtn.text.toString(), specBtn.primary);
                b.setAllCaps(false);
                b.setSingleLine(false);
                b.setMaxLines(2);
                b.setEllipsize(null);
                b.setMinHeight(Ui.dp(activity, 48));
                b.setMinimumHeight(Ui.dp(activity, 48));
                b.setGravity(Gravity.CENTER);
                final Btn target = specBtn;
                b.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { onButtonClicked(target); }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (i > 0) lp.leftMargin = Ui.dp(activity, 10);
                footer.addView(b, lp);
            }
            card.addView(footer, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private static final class Btn {
        final CharSequence text;
        final DialogInterface.OnClickListener listener;
        final int which;
        final boolean primary;
        Btn(CharSequence text, DialogInterface.OnClickListener listener, int which, boolean primary) {
            this.text = text;
            this.listener = listener;
            this.which = which;
            this.primary = primary;
        }
    }

    private TextView glyphButton(String glyph, String description) {
        TextView t = Ui.tv(activity, glyph, 22f, 0xD9FFFFFF);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.DEFAULT);
        t.setClickable(true);
        t.setFocusable(true);
        t.setContentDescription(description);
        t.setMinWidth(Ui.dp(activity, 40));
        t.setMinHeight(Ui.dp(activity, 40));
        Ui.attachPressSpring(t);
        return t;
    }

    private View glassRow(final int index, CharSequence label) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(new GlassDrawable(activity, 16f, GlassDrawable.STYLE_CHIP, 1f));
        row.setClipToOutline(true);
        row.setPadding(Ui.dp(activity, 14), Ui.dp(activity, 12), Ui.dp(activity, 12), Ui.dp(activity, 12));
        row.setMinimumHeight(Ui.dp(activity, 48));
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(label == null ? "" : label.toString());
        TextView t = Ui.tv(activity, label == null ? "" : label, 15f, Ui.C_TEXT);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(t, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView arrow = Ui.tv(activity, "›", 20f, Ui.C_DIM);
        row.addView(arrow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onItemClicked(index); }
        });
        Ui.attachPressSpring(row);
        return row;
    }

    private static boolean looksDangerous(CharSequence title) {
        if (title == null) return false;
        String s = title.toString();
        return s.contains("删除") || s.contains("清空") || s.contains("卸载") || s.contains("移除")
                || s.contains("永久") || s.contains("重置") || s.contains("退出");
    }

    // ---------------------------------------------------------------- 交互

    private void onItemClicked(int index) {
        // 先关闭再回调：这样回调里的 Ui.toast 会落到 Activity 的 content 层（而不是
        // 即将关闭的抽屉窗口里随窗口一起消失），也避免“列表项打开下一个确认抽屉”时两层窗口重叠。
        if (isShowing()) dismiss();
        if (spec.itemsListener != null) spec.itemsListener.onClick(GlassSheet.this, index);
    }

    private void onButtonClicked(Btn btn) {
        if (isShowing()) {
            if (btn.which == DialogInterface.BUTTON_POSITIVE
                    && spec.positiveText == null && spec.negativeText == null
                    && spec.neutralText == null) {
                // 自动补的“关闭”按钮：走 cancel()，保留原 AlertDialog“点外面/返回”会触发
                // OnCancelListener 的清理语义，也避免调用方漏掉取消回调。
                cancel();
            } else {
                dismiss();
            }
        }
        if (btn.listener != null) btn.listener.onClick(GlassSheet.this, btn.which);
    }

    private void copyToClipboard() {
        CharSequence text = spec.copyProvider != null ? spec.copyProvider.getCopyText() : copyText;
        if (text == null || text.length() == 0) return;
        try {
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return;
            cm.setPrimaryClip(ClipData.newPlainText("抽屉正文", text));
            GlassSnackbar.showAboveSheet(activity,
                    I18n.t(activity, "已复制到剪贴板", "Copied to clipboard"));
        } catch (Throwable ignored) {}
    }

    private CharSequence collectCopyText() {
        if (spec.message != null && spec.message.length() > 0) return spec.message;
        if (spec.customView != null) {
            StringBuilder sb = new StringBuilder();
            collectText(spec.customView, sb);
            if (sb.length() > 0) return sb.toString();
        }
        if (spec.items != null && spec.items.length > 0) {
            StringBuilder sb = new StringBuilder();
            for (CharSequence it : spec.items) {
                if (it == null) continue;
                if (sb.length() > 0) sb.append('\n');
                sb.append(it);
            }
            if (sb.length() > 0) return sb.toString();
        }
        return null;
    }

    private static void collectText(View v, StringBuilder sb) {
        if (v == null) return;
        if (v instanceof TextView) {
            CharSequence t = ((TextView) v).getText();
            if (t != null && t.length() > 0) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(t);
            }
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collectText(g.getChildAt(i), sb);
        }
    }

    // ---------------------------------------------------------------- 拖拽关闭

    private void releaseDrag(float velocityY) {
        if (closing) return;
        float dist = card.getTranslationY();
        float threshold = Math.max(Ui.dp(activity, 56),
                Math.min(Ui.dp(activity, 132), card.getHeight() * 0.25f));
        if (dist > threshold || velocityY > Ui.dp(activity, 800)) {
            try { card.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) {}
            animateCardOut();
        } else {
            springBack();
        }
    }

    private void springBack() {
        closing = false;
        card.animate().cancel();
        card.animate().translationY(0f).alpha(1f)
                .setDuration(240).setInterpolator(new DecelerateInterpolator(2f)).start();
    }

    private void animateCardOut() {
        if (closing) return;
        closing = true;
        float end = Math.max(card.getHeight() + Ui.dp(activity, 24),
                card.getTranslationY() + Ui.dp(activity, 120));
        card.animate().cancel();
        card.animate().translationY(end).alpha(0f)
                .setDuration(200).setInterpolator(new AccelerateInterpolator(1.5f))
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        // 已经手动滑出，跳过窗口退场动画避免二次下滑。
                        try {
                            Window w = getWindow();
                            if (w != null) w.setWindowAnimations(0);
                        } catch (Throwable ignored) {}
                        if (isShowing()) GlassSheet.super.dismiss();
                    }
                }).start();
    }

    private final class DragTouch implements View.OnTouchListener {
        private float downY;
        private boolean dragging;
        private VelocityTracker tracker;

        @Override public boolean onTouch(View v, MotionEvent ev) {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                if (closing) return false;
                downY = ev.getRawY();
                dragging = false;
                recycle();
                tracker = VelocityTracker.obtain();
                tracker.addMovement(ev);
                return false;
            }
            if (tracker != null) tracker.addMovement(ev);
            if (action == MotionEvent.ACTION_MOVE) {
                float dy = ev.getRawY() - downY;
                if (!dragging && dy > touchSlop) {
                    dragging = true;
                    card.animate().cancel();
                }
                if (dragging) {
                    card.setTranslationY(Math.max(0f, dy));
                    return true;
                }
                return false;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (dragging) {
                    dragging = false;
                    float velocity = 0f;
                    if (tracker != null) {
                        try {
                            tracker.computeCurrentVelocity(1000);
                            velocity = action == MotionEvent.ACTION_UP ? tracker.getYVelocity() : 0f;
                        } catch (Throwable ignored) {}
                    }
                    recycle();
                    releaseDrag(velocity);
                    return true;
                }
                recycle();
                return false;
            }
            return false;
        }

        private void recycle() {
            if (tracker != null) {
                try { tracker.recycle(); } catch (Throwable ignored) {}
                tracker = null;
            }
        }
    }

    // ---------------------------------------------------------------- Dialog 生命周期

    @Override protected void onStart() {
        super.onStart();
        Window w = getWindow();
        if (w != null) {
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
        }
        register();
    }

    private void register() {
        synchronized (STACK) {
            prune();
            STACK.add(new WeakReference<GlassSheet>(this));
        }
    }

    private void unregister() {
        synchronized (STACK) {
            for (int i = STACK.size() - 1; i >= 0; i--) {
                GlassSheet s = STACK.get(i).get();
                if (s == null || s == this) STACK.remove(i);
            }
        }
    }

    private static void prune() {
        for (int i = STACK.size() - 1; i >= 0; i--) {
            if (STACK.get(i).get() == null) STACK.remove(i);
        }
    }

    /** 当前正在显示、且属于该 Activity 的最上层抽屉；没有则返回 null。 */
    static GlassSheet activeFor(Activity activity) {
        synchronized (STACK) {
            prune();
            for (int i = STACK.size() - 1; i >= 0; i--) {
                GlassSheet s = STACK.get(i).get();
                // 正在关闭动画中的抽屉不再作为宿主：否则 Snackbar 会被放进即将消失的
                // 抽屉窗口，用户看不到“前往启用/已启用”等反馈。
                if (s != null && s.activity == activity && s.isShowing() && !s.closing) return s;
            }
        }
        return null;
    }

    /** 供 GlassSnackbar 叠加的根布局（屏幕底部对齐的整张抽屉窗口内容）。 */
    ViewGroup snackHost() {
        return root;
    }

    // ---------------------------------------------------------------- Builder

    /**
     * 兼容 android.app.AlertDialog.Builder 的玻璃抽屉构建器。
     *
     * <p>支持全局把 {@code new AlertDialog.Builder(...)} 直接替换为
     * {@code new GlassSheet.Builder(...)}：覆盖过的 setter 全部返回 {@code GlassSheet.Builder}，
     * {@link #show()} 打开底部抽屉。{@link #create()} 不再受支持（会抛出
     * UnsupportedOperationException），因为 AlertDialog 无法承载本抽屉的窗口与拖拽手势。</p>
     */
    public static final class Builder extends AlertDialog.Builder {
        final Context context;
        CharSequence title;
        CharSequence message;
        CharSequence[] items;
        DialogInterface.OnClickListener itemsListener;
        CharSequence positiveText, negativeText, neutralText;
        DialogInterface.OnClickListener positiveListener, negativeListener, neutralListener;
        View customView;
        DialogInterface.OnCancelListener cancelListener;
        DialogInterface.OnDismissListener dismissListener;
        DialogInterface.OnShowListener onShowListener;
        boolean cancelable = true;
        boolean canceledOnTouchOutside = true;
        String iconGlyph;
        boolean copyable;
        boolean danger;
        CopyProvider copyProvider;

        public Builder(Context context) {
            super(context);
            this.context = context;
            this.iconGlyph = "◆";
        }

        public Builder(Context context, int themeResId) {
            super(context, themeResId);
            this.context = context;
            this.iconGlyph = "◆";
        }

        private CharSequence resolve(int resId) {
            try { return context.getText(resId); } catch (Throwable ignored) { return ""; }
        }

        @Override public Builder setTitle(CharSequence title) {
            title = En.t(context, title);
            this.title = title;
            try { super.setTitle(title); } catch (Throwable ignored) {}
            return this;
        }

        @Override public Builder setTitle(int titleId) {
            return setTitle(resolve(titleId));
        }

        @Override public Builder setMessage(CharSequence message) {
            message = En.t(context, message);
            this.message = message;
            try { super.setMessage(message); } catch (Throwable ignored) {}
            return this;
        }

        @Override public Builder setMessage(int messageId) {
            return setMessage(resolve(messageId));
        }

        @Override public Builder setItems(CharSequence[] items, DialogInterface.OnClickListener listener) {
            if (items != null) {
                CharSequence[] localized = new CharSequence[items.length];
                for (int i = 0; i < items.length; i++) localized[i] = En.t(context, items[i]);
                items = localized;
            }
            this.items = items;
            this.itemsListener = listener;
            try { super.setItems(items, listener); } catch (Throwable ignored) {}
            return this;
        }

        @Override public Builder setItems(int itemsId, DialogInterface.OnClickListener listener) {
            CharSequence[] arr = null;
            try {
                CharSequence[] src = context.getResources().getTextArray(itemsId);
                if (src != null) {
                    arr = new CharSequence[src.length];
                    System.arraycopy(src, 0, arr, 0, src.length);
                }
            } catch (Throwable ignored) {}
            return setItems(arr, listener);
        }

        @Override public Builder setPositiveButton(CharSequence text, DialogInterface.OnClickListener listener) {
            text = En.t(context, text);
            this.positiveText = text;
            this.positiveListener = listener;
            try { super.setPositiveButton(text, listener); } catch (Throwable ignored) {}
            return this;
        }

        @Override public Builder setPositiveButton(int textId, DialogInterface.OnClickListener listener) {
            return setPositiveButton(resolve(textId), listener);
        }

        @Override public Builder setNegativeButton(CharSequence text, DialogInterface.OnClickListener listener) {
            text = En.t(context, text);
            this.negativeText = text;
            this.negativeListener = listener;
            try { super.setNegativeButton(text, listener); } catch (Throwable ignored) {}
            return this;
        }

        @Override public Builder setNegativeButton(int textId, DialogInterface.OnClickListener listener) {
            return setNegativeButton(resolve(textId), listener);
        }

        @Override public Builder setNeutralButton(CharSequence text, DialogInterface.OnClickListener listener) {
            text = En.t(context, text);
            this.neutralText = text;
            this.neutralListener = listener;
            try { super.setNeutralButton(text, listener); } catch (Throwable ignored) {}
            return this;
        }

        @Override public Builder setNeutralButton(int textId, DialogInterface.OnClickListener listener) {
            return setNeutralButton(resolve(textId), listener);
        }

        @Override public Builder setOnCancelListener(DialogInterface.OnCancelListener listener) {
            this.cancelListener = listener;
            try { super.setOnCancelListener(listener); } catch (Throwable ignored) {}
            return this;
        }

        @Override public Builder setOnDismissListener(DialogInterface.OnDismissListener listener) {
            this.dismissListener = listener;
            try { super.setOnDismissListener(listener); } catch (Throwable ignored) {}
            return this;
        }

        /** API 23 的 AlertDialog.Builder 没有 setOnShowListener，这里作为兼容扩展提供。 */
        public Builder setOnShowListener(DialogInterface.OnShowListener listener) {
            this.onShowListener = listener;
            return this;
        }

        @Override public Builder setCancelable(boolean cancelable) {
            this.cancelable = cancelable;
            try { super.setCancelable(cancelable); } catch (Throwable ignored) {}
            return this;
        }

        /** API 23 的 AlertDialog.Builder 没有 setCanceledOnTouchOutside，这里作为兼容扩展提供。 */
        public Builder setCanceledOnTouchOutside(boolean cancel) {
            this.canceledOnTouchOutside = cancel;
            return this;
        }

        @Override public Builder setView(View view) {
            this.customView = view;
            try { super.setView(view); } catch (Throwable ignored) {}
            return this;
        }

        @Override public Builder setView(int layoutResId) {
            throw new UnsupportedOperationException(
                    "GlassSheet.Builder.setView(int) 暂不支持，请先 inflate 成 View 再 setView(View)");
        }

        /** 可选：标题左侧的图标字形（单个字符/emoji 均可）；不设置则不显示图标。 */
        public Builder setIconGlyph(String glyph) {
            this.iconGlyph = glyph;
            return this;
        }

        /** 可选：标题右侧显示复制按钮；正文较长时也会自动显示。 */
        public Builder setCopyable(boolean copyable) {
            this.copyable = copyable;
            return this;
        }

        /** 可选：动态复制文本提供器；点击复制按钮时重新取值。 */
        public Builder setCopyProvider(CopyProvider provider) {
            this.copyProvider = provider;
            return this;
        }

        /** 可选：主按钮使用危险红色描边样式；标题包含“删除/清空/移除”等词时也会自动使用。 */
        public Builder setDanger(boolean danger) {
            this.danger = danger;
            return this;
        }

        @Override public AlertDialog show() {
            Activity a = Ui.findActivity(context);
            if (a == null || a.isFinishing() || (Build.VERSION.SDK_INT >= 17 && a.isDestroyed())) {
                return null;
            }
            GlassSheet sheet = new GlassSheet(a, this);
            sheet.show();
            if (onShowListener != null) {
                try { onShowListener.onShow(sheet); } catch (Throwable ignored) {}
            }
            // AlertDialog.Builder.show() 的返回类型是 AlertDialog，本抽屉不是 AlertDialog；
            // 当前调用方都只看副作用，不接收返回值。
            return null;
        }

        @Override public AlertDialog create() {
            throw new UnsupportedOperationException(
                    "GlassSheet.Builder 不支持 create()：请直接把 create() 改为 show()，按旧代码取按钮的逻辑需另行调整");
        }
    }
}
