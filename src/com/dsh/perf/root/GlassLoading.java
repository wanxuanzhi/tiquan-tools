package com.dsh.perf.root;

import android.app.Activity;
import android.content.DialogInterface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * 轻量“正在读取/处理”底部抽屉：替代原生 ProgressDialog，使用 GlassSheet + 平台 ProgressBar。
 * 不申请权限、不联网；show() 返回句柄，完成后必须 dismiss()，Activity 销毁时也会由
 * {@link #dismissAll(Activity)} 统一关闭，避免窗口泄漏。
 */
final class GlassLoading {
    private static final List<WeakReference<GlassLoading>> ACTIVE =
            new ArrayList<WeakReference<GlassLoading>>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private final WeakReference<Activity> activityRef;
    private volatile GlassSheet sheet;
    private volatile boolean dismissed = false;

    private GlassLoading(Activity activity) {
        activityRef = new WeakReference<Activity>(activity);
    }

    /** 显示加载抽屉；立即返回句柄（内部保证在主线程打开）。Activity 已结束时返回空操作句柄。 */
    static GlassLoading show(final Activity activity, final String message) {
        final GlassLoading loading = new GlassLoading(activity);
        if (activity == null) {
            loading.dismissed = true;
            return loading;
        }
        synchronized (ACTIVE) {
            ACTIVE.add(new WeakReference<GlassLoading>(loading));
        }
        loading.runOnMain(new Runnable() {
            public void run() { loading.open(activity, message); }
        });
        return loading;
    }

    /** 关闭该 Activity 上所有仍在登记的加载抽屉；用于 onDestroy 兜底。 */
    static void dismissAll(final Activity activity) {
        if (activity == null) return;
        List<GlassLoading> targets = new ArrayList<GlassLoading>();
        synchronized (ACTIVE) {
            for (int i = ACTIVE.size() - 1; i >= 0; i--) {
                GlassLoading l = ACTIVE.get(i).get();
                if (l == null) {
                    ACTIVE.remove(i);
                    continue;
                }
                if (l.activityRef.get() == activity) {
                    targets.add(l);
                    ACTIVE.remove(i);
                }
            }
        }
        for (int i = 0; i < targets.size(); i++) targets.get(i).dismiss();
    }

    private void open(final Activity activity, final String message) {
        if (dismissed || activity.isFinishing()
                || (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed())) return;
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(Ui.dp(activity, 8), Ui.dp(activity, 6), Ui.dp(activity, 8), Ui.dp(activity, 12));
        ProgressBar bar = new ProgressBar(activity);
        box.addView(bar, new LinearLayout.LayoutParams(Ui.dp(activity, 36), Ui.dp(activity, 36)));
        TextView msg = Ui.tv(activity,
                message == null || message.length() == 0 ? "正在处理…" : message, 13.5f, Ui.C_DIM);
        msg.setGravity(Gravity.CENTER);
        msg.setPadding(0, Ui.dp(activity, 10), 0, 0);
        box.addView(msg, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new GlassSheet.Builder(activity)
                .setTitle("请稍候")
                .setView(box)
                .setCancelable(false)
                .setCanceledOnTouchOutside(false)
                .setOnShowListener(new DialogInterface.OnShowListener() {
                    public void onShow(DialogInterface dialog) {
                        if (dialog instanceof GlassSheet) {
                            sheet = (GlassSheet) dialog;
                            if (dismissed) {
                                try { sheet.dismiss(); } catch (Throwable ignored) {}
                            }
                        }
                    }
                })
                .show();
    }

    /** 线程安全、可重复调用；关闭后不会再次弹出。 */
    void dismiss() {
        if (dismissed) return;
        dismissed = true;
        removeActive(this);
        runOnMain(new Runnable() {
            public void run() {
                GlassSheet s = sheet;
                sheet = null;
                if (s != null) {
                    try { s.dismiss(); } catch (Throwable ignored) {}
                }
            }
        });
    }

    private static void removeActive(GlassLoading target) {
        synchronized (ACTIVE) {
            for (int i = ACTIVE.size() - 1; i >= 0; i--) {
                GlassLoading l = ACTIVE.get(i).get();
                if (l == null || l == target) ACTIVE.remove(i);
            }
        }
    }

    private void runOnMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else MAIN.post(r);
    }
}
