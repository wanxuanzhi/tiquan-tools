package com.dsh.perf.root;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;

/**
 * 轻量毛玻璃 Snackbar：叠在当前 Activity 的 android.R.id.content（若有本应用 GlassSheet
 * 抽屉正在显示，则叠在抽屉窗口内，避免被抽屉遮住），底部居中、安全边距、圆角胶囊。
 *
 * <p>不依赖 Snackbar 库、不申请权限、不创建独立窗口，也不拦截触摸。
 * 连续调用会立刻替换旧条；自动淡出后移除，不持有 Activity 的强引用。</p>
 */
public final class GlassSnackbar {
    private static final long HOLD_MS = 2400L;

    private static final class Snack {
        View view;
        boolean cancelled;
        Runnable dismiss;
    }

    private static WeakReference<Snack> current;

    private GlassSnackbar() {}

    public static void show(Activity activity, CharSequence text) {
        showInternal(activity, text, null, null);
    }

    /**
     * 带可点击动作的毛玻璃 Snackbar（如“前往启用”）：点击动作先移除提示，再执行回调。
     * 不新增 Activity/通知权限，仍叠在当前 Activity 的 content 或正在显示的抽屉内。
     */
    public static void showAction(Activity activity, CharSequence text,
                                  CharSequence actionLabel, Runnable action) {
        if (actionLabel == null || actionLabel.length() == 0 || action == null) {
            showInternal(activity, text, null, null);
            return;
        }
        showInternal(activity, text, actionLabel, action);
    }

    /**
     * 强制叠在“当前正在显示的本应用抽屉”窗口内部（没有抽屉时等同 {@link #show}）。
     * 用于抽屉里的即时反馈（如复制成功）。
     */
    public static void showAboveSheet(Activity activity, CharSequence text) {
        showInternal(activity, text, null, null);
    }

    private static void showInternal(final Activity activity, final CharSequence text,
                                     final CharSequence actionLabel, final Runnable action) {
        if (activity == null || text == null || text.length() == 0) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            final Activity a = activity;
            final CharSequence t = text;
            final CharSequence l = actionLabel;
            final Runnable r = action;
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override public void run() { showInternal(a, t, l, r); }
            });
            return;
        }
        if (activity.isFinishing()) return;
        if (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed()) return;
        final CharSequence shown = En.t(activity, text);

        // 有本应用抽屉正在显示时优先叠在抽屉窗口里（否则提示会被抽屉遮住）；
        // 抽屉刚关闭/未显示时回到规范宿主 android.R.id.content。
        ViewGroup parent = sheetHost(activity);
        if (parent == null) parent = content(activity);
        if (parent == null) {
            try { Toast.makeText(activity, shown, Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) {}
            return;
        }

        Snack old = current == null ? null : current.get();
        if (old != null) removeNow(old);

        int screenW = activity.getResources().getDisplayMetrics().widthPixels;
        final boolean hasAction = actionLabel != null && actionLabel.length() > 0 && action != null;

        final TextView tv = new LTextView(activity);
        tv.setText(shown);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTextColor(Ui.C_TEXT);
        tv.setTypeface(Typeface.DEFAULT);
        tv.setLineSpacing(Ui.dp(activity, 1), 1.12f);
        tv.setMaxLines(2);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tv.setGravity(Gravity.CENTER_VERTICAL);
        tv.setPadding(Ui.dp(activity, 16), Ui.dp(activity, 11), Ui.dp(activity, 16), Ui.dp(activity, 11));
        tv.setBackground(new GlassDrawable(activity, 22f, GlassDrawable.STYLE_CARD, 1f));
        tv.setClipToOutline(true);
        tv.setElevation(Ui.dp(activity, 8));
        tv.setClickable(false);
        tv.setFocusable(false);
        tv.setLongClickable(false);
        tv.setTextIsSelectable(false);
        tv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tv.setMaxWidth(Math.max(Ui.dp(activity, 160), screenW - Ui.dp(activity, 48)));

        View added;
        final Snack snack = new Snack();
        if (!hasAction) {
            added = tv;
        } else {
            // 消息 + 动作横排；整体仍是同一个毛玻璃胶囊，动作可点、有 44dp 触达高度。
            LinearLayout root = new LinearLayout(activity);
            root.setOrientation(LinearLayout.HORIZONTAL);
            root.setGravity(Gravity.CENTER_VERTICAL);
            root.setBackground(new GlassDrawable(activity, 22f, GlassDrawable.STYLE_CARD, 1f));
            root.setClipToOutline(true);
            root.setElevation(Ui.dp(activity, 8));
            root.setPadding(Ui.dp(activity, 4), Ui.dp(activity, 2), Ui.dp(activity, 4), Ui.dp(activity, 2));
            tv.setPadding(Ui.dp(activity, 12), Ui.dp(activity, 9), Ui.dp(activity, 8), Ui.dp(activity, 9));
            tv.setBackground(null);
            tv.setMaxWidth(Math.max(Ui.dp(activity, 120), screenW - Ui.dp(activity, 48 + 88)));
            root.addView(tv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView act = new LTextView(activity);
            act.setText(actionLabel);
            act.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            act.setTextColor(Ui.C_ACCENT);
            act.setTypeface(Typeface.DEFAULT_BOLD);
            act.setSingleLine(true);
            act.setGravity(Gravity.CENTER);
            act.setMinHeight(Ui.dp(activity, 44));
            act.setMinWidth(Ui.dp(activity, 64));
            act.setPadding(Ui.dp(activity, 10), Ui.dp(activity, 8), Ui.dp(activity, 12), Ui.dp(activity, 8));
            act.setClickable(true);
            act.setFocusable(true);
            act.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    removeNow(snack);
                    try { action.run(); } catch (Throwable ignored) {}
                }
            });
            root.addView(act, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            added = root;
        }

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = Ui.dp(activity, 22);
        lp.leftMargin = Ui.dp(activity, 20);
        lp.rightMargin = Ui.dp(activity, 20);
        try {
            parent.addView(added, lp);
        } catch (Throwable ignored) {
            return;
        }

        snack.view = added;
        current = new WeakReference<Snack>(snack);

        added.setAlpha(0f);
        added.setTranslationY(Ui.dp(activity, 18));
        added.animate().alpha(1f).translationY(0f)
                .setDuration(220).setInterpolator(new DecelerateInterpolator(1.8f)).start();

        final Handler handler = new Handler(Looper.getMainLooper());
        snack.dismiss = new Runnable() {
            @Override public void run() {
                if (snack.cancelled) return;
                View v = snack.view;
                if (v == null) return;
                v.animate().cancel();
                v.animate().alpha(0f).translationY(Ui.dp(v.getContext(), 10))
                        .setDuration(180).setInterpolator(new AccelerateInterpolator(1.4f))
                        .withEndAction(new Runnable() {
                            @Override public void run() {
                                if (!snack.cancelled) removeNow(snack);
                            }
                        }).start();
            }
        };
        handler.postDelayed(snack.dismiss, hasAction ? 4200L : HOLD_MS);
    }

    private static ViewGroup sheetHost(Activity activity) {
        GlassSheet sheet = GlassSheet.activeFor(activity);
        return sheet != null ? sheet.snackHost() : null;
    }

    /** 规范要求的主宿主：当前 Activity 的 android.R.id.content。 */
    private static ViewGroup content(Activity activity) {
        View content = activity.findViewById(android.R.id.content);
        return content instanceof ViewGroup ? (ViewGroup) content : null;
    }

    private static void removeNow(Snack snack) {
        if (snack == null) return;
        snack.cancelled = true;
        View v = snack.view;
        if (v != null) {
            try { v.animate().cancel(); } catch (Throwable ignored) {}
            ViewGroup p = v.getParent() instanceof ViewGroup ? (ViewGroup) v.getParent() : null;
            if (p != null) {
                try { p.removeView(v); } catch (Throwable ignored) {}
            }
        }
        Snack cur = current == null ? null : current.get();
        if (cur == snack) current = null;
    }
}
