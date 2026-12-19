package com.dsh.perf.root;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** 注册表驱动的统一毛玻璃卡片、双列详情抽屉、固定条和 Quick Tile 操作。 */
final class FeatureUi {
    private FeatureUi() {}

    static LinearLayout card(final Activity a, final FeaturePlugin p, final Runnable onChanged) {
        final FeatureMeta m = p.meta();
        boolean en = I18n.english(a);
        boolean enabled = FeatureStore.enabled(a, m.id);
        boolean available;
        try { available = p.available(a); } catch (Throwable t) { available = false; }
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(new GlassDrawable(a, 20f, GlassDrawable.STYLE_CHIP, 1f));
        card.setClipToOutline(true);
        card.setPadding(Ui.dp(a, 12), Ui.dp(a, 11), Ui.dp(a, 12), Ui.dp(a, 11));
        card.setMinimumHeight(Ui.dp(a, 108));
        card.setClickable(true);
        card.setFocusable(true);
        card.setAlpha(enabled && available ? 1f : 0.52f);
        card.setContentDescription(m.title(en));
        Ui.attachPressSpring(card);

        LinearLayout top = Ui.row(a);
        top.addView(Ui.iconBadge(a, m.glyph, riskColor(m.risk), 34f),
                new LinearLayout.LayoutParams(Ui.dp(a, 34), Ui.dp(a, 34)));
        View sp = new View(a);
        top.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));
        if (!enabled) {
            top.addView(tag(a, I18n.t(a, "已停用", "Off"), Ui.C_DIM));
        } else if (!available) {
            top.addView(tag(a, I18n.t(a, "不可用", "N/A"), Ui.C_WARN));
        } else {
            top.addView(tag(a, m.risk.label(en), riskColor(m.risk)));
        }
        card.addView(top);

        TextView title = Ui.tv(a, m.title(en), 13.5f, Ui.C_TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(title, Ui.mp(a, 8));
        TextView sub = Ui.tv(a, m.summary(en), 11f, Ui.C_DIM);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(sub, Ui.mp(a, 2));

        LinearLayout foot = Ui.row(a);
        TextView state = Ui.tv(a, m.requiresRoot ? "ROOT" : (m.category(en)), 9.5f, Ui.C_DIM);
        state.setLetterSpacing(0.08f);
        foot.addView(state, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (FeatureStore.isPinned(a, m.id)) {
            TextView pin = Ui.tv(a, "★", 12, Ui.C_WARN);
            foot.addView(pin);
        }
        card.addView(foot, Ui.mp(a, 6));

        card.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { open(a, p); }
        });
        card.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                showDetails(a, p, onChanged);
                return true;
            }
        });
        return card;
    }

    private static TextView tag(Activity a, String text, int color) {
        TextView t = Ui.tv(a, text, 9.5f, color);
        t.setBackground(Ui.round(0x26111111, 10, 1, (color & 0x00FFFFFF) | 0x55000000, a));
        t.setPadding(Ui.dp(a, 7), Ui.dp(a, 3), Ui.dp(a, 7), Ui.dp(a, 3));
        return t;
    }

    static int riskColor(FeatureMeta.Risk risk) {
        if (risk == FeatureMeta.Risk.READ_ONLY) return Ui.C_CYAN;
        if (risk == FeatureMeta.Risk.TEMP_ROOT) return Ui.C_WARN;
        if (risk == FeatureMeta.Risk.SYSTEM_WRITE) return Ui.C_DANGER;
        return Ui.C_DANGER;
    }

    static void open(Activity a, FeaturePlugin p) {
        if (a == null || p == null) return;
        FeatureMeta m = p.meta();
        boolean en = I18n.english(a);
        if (!AppIntegrity.isOfficial(a)) {
            Ui.toast(a, I18n.t(a, "非官方签名，已禁用该功能", "Unofficial build: feature disabled"));
            return;
        }
        if (!FeatureStore.enabled(a, m.id)) {
            Ui.toast(a, I18n.t(a, "该功能已停用，可在引擎中心启用", "Feature is off; enable it in Engines"));
            return;
        }
        if (m.authorizationRequired && !AccessGate.canUseRootTools(a)) {
            Ui.toast(a, I18n.t(a, "请先完成协议与本机授权", "Complete consent and device authorization first"));
            return;
        }
        try {
            if (!p.available(a)) {
                Ui.toast(a, I18n.t(a, "当前设备不可用", "Not available on this device"));
                return;
            }
            p.open(a);
        } catch (Throwable t) {
            String msg = t.getMessage();
            Ui.toast(a, I18n.t(a, "打开失败", "Open failed")
                    + (msg == null || msg.length() == 0 ? "" : "：" + msg));
        }
    }

    static void openById(Context c, String id) {
        FeatureBuiltins.registerAll();
        FeaturePlugin p = FeatureRegistry.INSTANCE.find(id);
        if (p == null) return;
        Activity a = c instanceof Activity ? (Activity) c : Ui.findActivity(c);
        if (a != null) open(a, p);
    }

    static View pinnedStrip(final Activity a, final Runnable onChanged) {
        FeatureBuiltins.registerAll();
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        boolean any = false;
        for (String id : FeatureStore.pinned(a)) {
            final FeaturePlugin p = FeatureRegistry.INSTANCE.find(id);
            if (p == null || !FeatureStore.enabled(a, id)) continue;
            boolean available;
            try { available = p.available(a); } catch (Throwable t) { available = false; }
            if (!available) continue;
            any = true;
            LinearLayout chip = new LinearLayout(a);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setBackground(new GlassDrawable(a, 18f, GlassDrawable.STYLE_CHIP, 1f));
            chip.setPadding(Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 10), Ui.dp(a, 8));
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setContentDescription(p.meta().title(I18n.english(a)));
            Ui.attachPressSpring(chip);
            TextView glyph = Ui.tv(a, p.meta().glyph, 13, riskColor(p.meta().risk));
            chip.addView(glyph);
            TextView title = Ui.tv(a, p.meta().title(I18n.english(a)), 12, Ui.C_TEXT);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = Ui.dp(a, 5);
            chip.addView(title, lp);
            chip.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { open(a, p); }
            });
            chip.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) {
                    showDetails(a, p, onChanged);
                    return true;
                }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (row.getChildCount() > 0) clp.leftMargin = Ui.dp(a, 8);
            row.addView(chip, clp);
        }
        if (!any) return null;
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setFillViewport(false);
        hs.addView(row, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return hs;
    }

    static void showDetails(final Activity a, final FeaturePlugin p, final Runnable onChanged) {
        FeatureBuiltins.registerAll();
        final FeatureMeta m = p.meta();
        final boolean en = I18n.english(a);
        FeatureData data;
        try { data = p.data(a); } catch (Throwable t) { data = FeatureData.empty(); }
        final FeatureData fd = data;

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(a, 18);
        box.setPadding(pad, Ui.dp(a, 4), pad, Ui.dp(a, 4));

        LinearLayout meta = Ui.row(a);
        meta.addView(Ui.iconBadge(a, m.glyph, riskColor(m.risk), 40f),
                new LinearLayout.LayoutParams(Ui.dp(a, 40), Ui.dp(a, 40)));
        TextView summary = Ui.tv(a, m.summary(en), 12, Ui.C_DIM);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        slp.leftMargin = Ui.dp(a, 10);
        meta.addView(summary, slp);
        box.addView(meta);

        LinearLayout tags = Ui.row(a);
        tags.addView(tag(a, m.risk.label(en), riskColor(m.risk)));
        View gap = new View(a);
        tags.addView(gap, new LinearLayout.LayoutParams(Ui.dp(a, 6), 1));
        tags.addView(tag(a, m.requiresRoot ? "ROOT" : I18n.t(a, "无需 Root", "No root"), m.requiresRoot ? Ui.C_WARN : Ui.C_CYAN));
        if (m.experimental) {
            tags.addView(new View(a), new LinearLayout.LayoutParams(Ui.dp(a, 6), 1));
            tags.addView(tag(a, I18n.t(a, "实验性", "Experimental"), Ui.C_DANGER));
        }
        box.addView(tags, Ui.mp(a, 10));

        LinearLayout rows = new LinearLayout(a);
        rows.setOrientation(LinearLayout.VERTICAL);
        addRow(a, rows, I18n.t(a, "权限", "Permissions"),
                join(m.permissions), false);
        addRow(a, rows, I18n.t(a, "依赖", "Dependencies"),
                join(m.dependencies), false);
        addRow(a, rows, I18n.t(a, "安全", "Safety"),
                m.writesSystem()
                        ? I18n.t(a, "执行前快照 · 写后校验 · 失败回滚", "Snapshot · verify · rollback")
                        : I18n.t(a, "只读/无系统写入", "Read-only / no system write"), false);
        addRow(a, rows, I18n.t(a, "固定", "Pin"),
                FeatureStore.isPinned(a, m.id)
                        ? I18n.t(a, "已固定到首页", "Pinned to Console")
                        : I18n.t(a, "未固定，自动收纳", "Not pinned"), false);
        for (FeatureData.Row r : fd.rows) addRow(a, rows, r.label, r.value, r.warn);
        box.addView(rows, Ui.mp(a, 10));

        final String rawText = raw(m, fd, en);
        final TextView raw = Ui.tv(a, rawText, 11f, Ui.C_DIM);
        raw.setTypeface(Typeface.MONOSPACE);
        raw.setTextIsSelectable(true);
        raw.setVisibility(View.GONE);
        final TextView toggle = Ui.tv(a, I18n.t(a, "查看原始数据", "Show raw data"), 12, Ui.C_ACCENT);
        toggle.setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 8));
        toggle.setMinHeight(Ui.dp(a, 44));
        toggle.setGravity(Gravity.CENTER_VERTICAL);
        toggle.setClickable(true);
        toggle.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                boolean show = raw.getVisibility() != View.VISIBLE;
                raw.setVisibility(show ? View.VISIBLE : View.GONE);
                toggle.setText(show ? I18n.t(a, "收起原始数据", "Hide raw data")
                        : I18n.t(a, "查看原始数据", "Show raw data"));
            }
        });
        box.addView(toggle);
        box.addView(raw);

        final GlassSheet[] holder = new GlassSheet[1];
        final boolean pinned = FeatureStore.isPinned(a, m.id);
        LinearLayout actions = Ui.row(a);
        android.widget.Button pin = Ui.smallCapsule(a, pinned
                ? I18n.t(a, "取消固定", "Unpin") : I18n.t(a, "固定到首页", "Pin to Console"));
        pin.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                FeatureStore.setPinned(a, m.id, !pinned);
                if (holder[0] != null) holder[0].dismiss();
                if (onChanged != null) onChanged.run();
                Ui.toast(a, !pinned ? I18n.t(a, "已固定到首页", "Pinned to Console")
                        : I18n.t(a, "已取消固定", "Unpinned"));
            }
        });
        actions.addView(pin, Ui.wp(a, 1f, 0));

        final boolean isTile = m.id.equals(FeatureStore.tileFeature(a));
        android.widget.Button tile = Ui.smallCapsule(a,
                isTile ? I18n.t(a, "取消快捷固定", "Clear pinned")
                        : I18n.t(a, "固定到快捷面板", "Pin to quick panel"));
        tile.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                FeatureStore.setTileFeature(a, isTile ? "" : m.id);
                if (holder[0] != null) holder[0].dismiss();
                Ui.toast(a, isTile ? I18n.t(a, "已取消快捷固定", "Quick panel pin cleared")
                        : I18n.t(a, "已固定到快捷面板", "Pinned to the quick panel"));
            }
        });
        LinearLayout.LayoutParams tlp = Ui.wp(a, 1f, 0);
        tlp.leftMargin = Ui.dp(a, 8);
        actions.addView(tile, tlp);
        box.addView(actions, Ui.mp(a, 8));

        final boolean enabled = FeatureStore.enabled(a, m.id);
        android.widget.Button power = Ui.smallCapsule(a,
                enabled ? I18n.t(a, "停用这个功能", "Disable feature")
                        : I18n.t(a, "启用这个功能", "Enable feature"));
        power.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (enabled) {
                    SlideConfirmDialog.show(a, I18n.t(a, "停用功能？", "Disable feature?"),
                            I18n.t(a, "只会从首页固定条/引擎中心隐藏该功能，不会自动撤销已写入的系统设置。",
                                    "This only hides the feature from Console/Engines; it does not undo system changes already applied."),
                            I18n.t(a, "向右滑动停用", "Slide to disable"),
                            new Runnable() {
                                public void run() {
                                    FeatureStore.setEnabled(a, m.id, false);
                                    try { p.onEnabledChanged(a, false); } catch (Throwable ignored) {}
                                    if (holder[0] != null) holder[0].dismiss();
                                    if (onChanged != null) onChanged.run();
                                }
                            });
                } else {
                    FeatureStore.setEnabled(a, m.id, true);
                    try { p.onEnabledChanged(a, true); } catch (Throwable ignored) {}
                    if (holder[0] != null) holder[0].dismiss();
                    if (onChanged != null) onChanged.run();
                }
            }
        });
        box.addView(power, Ui.mp(a, 8));

        GlassSheet.Builder b = new GlassSheet.Builder(a)
                .setTitle(m.title(en))
                .setIconGlyph(m.glyph)
                .setView(box)
                .setNegativeButton(I18n.t(a, "关闭", "Close"), null)
                .setOnShowListener(new DialogInterface.OnShowListener() {
                    public void onShow(DialogInterface d) {
                        if (d instanceof GlassSheet) holder[0] = (GlassSheet) d;
                    }
                });
        b.show();
    }

    private static String raw(FeatureMeta m, FeatureData d, boolean en) {
        StringBuilder b = new StringBuilder();
        b.append("id=").append(m.id).append('\n');
        b.append("risk=").append(m.risk.name()).append('\n');
        b.append("requiresRoot=").append(m.requiresRoot).append('\n');
        b.append("permissions=").append(join(m.permissions)).append('\n');
        b.append("dependencies=").append(join(m.dependencies)).append('\n');
        b.append("snapshot=").append(m.snapshotRequired)
                .append(" verify=").append(m.verifyRequired)
                .append(" rollback=").append(m.rollbackRequired).append('\n');
        if (d.raw.length() > 0) b.append('\n').append(d.raw);
        return b.toString();
    }

    private static void addRow(Activity a, LinearLayout parent, String label, String value, boolean warn) {
        LinearLayout row = Ui.row(a);
        TextView l = Ui.tv(a, label, 11.5f, Ui.C_DIM);
        row.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.42f));
        TextView v = Ui.tv(a, value == null || value.length() == 0 ? "—" : value,
                12f, warn ? Ui.C_WARN : Ui.C_TEXT);
        v.setTypeface(Typeface.MONOSPACE);
        row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.58f));
        parent.addView(row, Ui.mp(a, 6));
    }

    private static String join(List<String> values) {
        if (values == null || values.isEmpty()) return "—";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) b.append(" · ");
            b.append(values.get(i));
        }
        return b.toString();
    }
}
