package com.dsh.perf.root;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;

import java.util.List;

/** 一键复制脱敏本机诊断。收集放到后台线程，复制和 Snackbar 回到主线程。 */
final class DiagnosticClipboard {
    private static boolean busy;

    private DiagnosticClipboard() {}

    static void copyRedacted(final Activity activity) {
        if (activity == null) return;
        synchronized (DiagnosticClipboard.class) {
            if (busy) return;
            busy = true;
        }
        final boolean en = I18n.english(activity);
        new Thread(new Runnable() {
            public void run() {
                String text = "";
                String error = "";
                try {
                    List<String> lines = DiagnosticsSummary.collect(activity);
                    StringBuilder b = new StringBuilder();
                    for (int i = 0; i < lines.size(); i++) {
                        if (i > 0) b.append('\n');
                        b.append(lines.get(i));
                    }
                    text = PrivacyRedact.redact(b.toString());
                } catch (Throwable t) {
                    error = t.getClass().getSimpleName();
                }
                final String out = text;
                final String err = error;
                activity.runOnUiThread(new Runnable() {
                    public void run() {
                        synchronized (DiagnosticClipboard.class) { busy = false; }
                        if (activity.isFinishing()) return;
                        if (err.length() > 0 || out.length() == 0) {
                            GlassSnackbar.show(activity, I18n.t(activity,
                                    "复制诊断失败", "Could not copy diagnostics"));
                            return;
                        }
                        try {
                            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                            if (cm == null) {
                                GlassSnackbar.show(activity, I18n.t(activity,
                                        "复制诊断失败", "Could not copy diagnostics"));
                                return;
                            }
                            cm.setPrimaryClip(ClipData.newPlainText("redacted_diagnostics", out));
                            GlassSnackbar.show(activity, I18n.t(activity,
                                    "已复制脱敏诊断", "Redacted diagnostics copied"));
                        } catch (Throwable t) {
                            GlassSnackbar.show(activity, I18n.t(activity,
                                    "复制诊断失败", "Could not copy diagnostics"));
                        }
                    }
                });
            }
        }, "diagnostics-copy").start();
    }
}
