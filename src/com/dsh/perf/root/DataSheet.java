package com.dsh.perf.root;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 通用数据抽屉：把读取结果拆成双列键值，原文默认折叠。日志/异常仍走文本抽屉，
 * 避免为了“统一”把长日志塞进两列造成误读。
 */
final class DataSheet {
    private static final int MAX_ROWS = 70;

    private DataSheet() {}

    static void show(final Activity a, String title, String raw) {
        if (a == null) return;
        final String full = raw == null ? "" : raw;
        final List<FeatureData.Row> rows = parse(full);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(a, 16);
        box.setPadding(pad, Ui.dp(a, 4), pad, Ui.dp(a, 4));

        if (rows.size() < 2) {
            TextView text = Ui.tv(a, shorten(full, 60000), 12, Ui.C_TEXT);
            text.setTextIsSelectable(true);
            text.setTypeface(Typeface.MONOSPACE);
            box.addView(text);
        } else {
            for (int i = 0; i < rows.size(); i++) {
                FeatureData.Row r = rows.get(i);
                if (r.label.length() == 0) {
                    TextView note = Ui.tv(a, r.value, 12, Ui.C_TEXT);
                    if (r.value.startsWith("【")) {
                        note.setTypeface(Typeface.DEFAULT_BOLD);
                    } else {
                        note.setTypeface(Typeface.MONOSPACE);
                        note.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,
                                11.5f * ThemeSettings.fontScale(a));
                    }
                    note.setPadding(0, Ui.dp(a, 6), 0, Ui.dp(a, 2));
                    box.addView(note);
                } else {
                    LinearLayout row = Ui.row(a);
                    row.setGravity(Gravity.TOP);
                    TextView label = Ui.tv(a, r.label, 11.5f, Ui.C_DIM);
                    row.addView(label, new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 0.40f));
                    TextView value = Ui.tv(a, r.value, 12f, r.warn ? Ui.C_WARN : Ui.C_TEXT);
                    value.setTypeface(Typeface.MONOSPACE);
                    row.addView(value, new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 0.60f));
                    box.addView(row, Ui.mp(a, 6));
                }
            }
        }

        final TextView rawView = Ui.tv(a, shorten(full, 60000), 11, Ui.C_DIM);
        rawView.setTypeface(Typeface.MONOSPACE);
        rawView.setTextIsSelectable(true);
        rawView.setVisibility(View.GONE);
        final TextView toggle = Ui.tv(a, "查看原始数据", 12, Ui.C_ACCENT);
        toggle.setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 8));
        toggle.setMinHeight(Ui.dp(a, 44));
        toggle.setGravity(Gravity.CENTER_VERTICAL);
        toggle.setClickable(true);
        toggle.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                boolean show = rawView.getVisibility() != View.VISIBLE;
                rawView.setVisibility(show ? View.VISIBLE : View.GONE);
                toggle.setText(show ? "收起原始数据" : "查看原始数据");
            }
        });
        box.addView(toggle);
        box.addView(rawView);

        GlassSheet.Builder b = new GlassSheet.Builder(a)
                .setTitle(title == null || title.length() == 0 ? "数据" : title)
                .setIconGlyph("▤")
                .setView(box)
                .setNegativeButton("关闭", null);
        if (full.length() > 0) {
            b.setPositiveButton("复制原文", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    try {
                        ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(ClipData.newPlainText(title, full));
                        Ui.toast(a, "已复制");
                    } catch (Throwable t) {
                        Ui.toast(a, "复制失败");
                    }
                }
            });
        }
        b.show();
    }

    private static List<FeatureData.Row> parse(String raw) {
        List<FeatureData.Row> rows = new ArrayList<FeatureData.Row>();
        if (raw == null || raw.length() == 0) return rows;
        String[] lines = raw.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        for (int i = 0; i < lines.length && rows.size() < MAX_ROWS; i++) {
            String line = lines[i] == null ? "" : lines[i].trim();
            if (line.length() == 0) continue;
            if (line.startsWith("【") && line.endsWith("】")) {
                rows.add(new FeatureData.Row("", line, false));
                continue;
            }
            int cut = -1;
            char delim = 0;
            int colon = line.indexOf('：');
            int eq = line.indexOf('=');
            int tab = line.indexOf('\t');
            int asciiColon = line.indexOf(": ");
            if (colon > 0 && (cut < 0 || colon < cut)) { cut = colon; delim = '：'; }
            if (eq > 0 && (cut < 0 || eq < cut)) { cut = eq; delim = '='; }
            if (tab > 0 && (cut < 0 || tab < cut)) { cut = tab; delim = '\t'; }
            if (asciiColon > 0 && (cut < 0 || asciiColon < cut)) { cut = asciiColon; delim = ':'; }
            if (cut > 0 && cut <= 18) {
                String key = line.substring(0, cut).trim();
                String value = line.substring(cut + (delim == '\t' || delim == '=' || delim == '：' ? 1 : 2)).trim();
                if (key.length() > 0 && value.length() > 0) {
                    boolean warn = value.indexOf("失败") >= 0 || value.indexOf("错误") >= 0
                            || value.indexOf("不可用") >= 0;
                    rows.add(new FeatureData.Row(key, value, warn));
                    continue;
                }
            }
            rows.add(new FeatureData.Row("", line, false));
        }
        return rows;
    }

    private static String shorten(String s, int max) {
        if (s == null) return "";
        if (s.length() <= max) return s;
        return s.substring(0, max) + "\n…（内容过长，仅显示前 " + max + " 字）";
    }
}
