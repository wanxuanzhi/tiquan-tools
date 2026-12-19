package com.dsh.perf.root;

import android.app.Activity;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 带滑动确认的危险操作对话框：标准消息区（可滚动）+ 红色边框滑轨 + 取消。
 * 没有“确认”按钮可点；必须滑到底才会回调 onConfirmed。
 */
final class SlideConfirmDialog {
    private SlideConfirmDialog() {}

    static void show(Activity activity, String title, String message,
                     String slideLabel, final Runnable onConfirmed) {
        show(activity, title, message, slideLabel, onConfirmed, null);
    }

    static void show(Activity activity, String title, String message,
                     String slideLabel, final Runnable onConfirmed,
                     final Runnable onCanceled) {
        if (activity == null || onConfirmed == null) return;
        final SlideConfirmView slide = new SlideConfirmView(activity, slideLabel);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(activity, 18);
        box.setPadding(pad, Ui.dp(activity, 4), pad, Ui.dp(activity, 4));
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView hint = Ui.tv(activity, "危险操作：请按住圆点向右滑动到底；松手前可随时取消。",
                11.5f, Ui.C_DANGER);
        hint.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(hint);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(activity, 66));
        lp.topMargin = Ui.dp(activity, 8);
        box.addView(slide, lp);
        GlassSheet.Builder b = new GlassSheet.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .setIconGlyph("!")
                .setView(box)
                .setCopyable(false)
                .setDanger(true)
                .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (onCanceled != null) onCanceled.run();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    public void onCancel(DialogInterface d) {
                        if (onCanceled != null) onCanceled.run();
                    }
                })
                .setOnShowListener(new DialogInterface.OnShowListener() {
                    public void onShow(DialogInterface d) {
                        if (!(d instanceof GlassSheet)) return;
                        final GlassSheet sheet = (GlassSheet) d;
                        slide.setListener(new SlideConfirmView.Listener() {
                            public void onConfirmed() {
                                try { sheet.dismiss(); } catch (Throwable ignored) {}
                                onConfirmed.run();
                            }
                        });
                    }
                });
        b.show();
    }
}
