package com.dsh.perf.root;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * “引擎与模块” Tab：功能入口由 FeatureRegistry 注册表生成。新功能增加注册项即可出现在分组/搜索里，
 * 不需要再往控制台首页塞卡片。
 *
 * <p>v0.35.2：顶部增加“实验性能力（极客模式）”总闸与 4 张会话伪装卡；搜索支持
 * OverlayFS / 属性伪装 / 反检测 / SELinux / 实验 关键词直达对应开关或卡片。</p>
 */
public class EngineHubActivity extends Activity {
    private String query = "";
    private final Map<String, Boolean> collapsed = new HashMap<String, Boolean>();
    private LinearLayout listBox;
    private TextView status;
    private EditText search;
    private ScrollView pageScroll;
    private SessionSpoofManager.Capabilities caps;
    private String pendingRoute;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        FeatureBuiltins.registerAll();
        render();
        openRouteFromIntent();
        probeCapabilities();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        query = "";
        collapsed.clear();
        pendingRoute = null;
        render();
        openRouteFromIntent();
        probeCapabilities();
    }

    @Override
    public void onBackPressed() {
        // 从 Tab 直接回到控制台，而不是留下一条空的引擎返回栈。
        TabBar.open(this, TabBar.CONSOLE);
    }

    private void probeCapabilities() {
        new Thread(new Runnable() {
            public void run() {
                SessionSpoofManager.recoverIfNeeded(EngineHubActivity.this);
                final SessionSpoofManager.Capabilities c = SessionSpoofManager.probe(EngineHubActivity.this);
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;
                        caps = c;
                        render();
                        if (pendingRoute != null) {
                            String r = pendingRoute;
                            pendingRoute = null;
                            postOpen(r);
                        }
                    }
                });
            }
        }, "engine-hub-caps").start();
    }

    private void openRouteFromIntent() {
        Intent it = getIntent();
        final String route = it == null ? null : it.getStringExtra("experiment");
        if (route == null || route.length() == 0) return;
        it.removeExtra("experiment");
        openRouteWhenReady(route);
    }

    /** 能力探测完成后再打开卡片抽屉；否则无 Root 时按钮会被置灰，Sel等操作无法点击。 */
    private void openRouteWhenReady(final String route) {
        if (route == null || route.length() == 0) return;
        if (Experimental.isExperimentalId(route) && caps == null) {
            pendingRoute = route;
            return;
        }
        postOpen(route);
    }

    private void postOpen(final String route) {
        if (pageScroll == null) return;
        pageScroll.post(new Runnable() {
            public void run() {
                if (isFinishing()) return;
                if (Experimental.MASTER.equals(route)) {
                    ExperimentalUi.openMasterSheet(EngineHubActivity.this,
                            new Runnable() { public void run() { render(); } });
                } else if (Experimental.isExperimentalId(route)) {
                    ExperimentalUi.openFeature(EngineHubActivity.this, route, caps,
                            new Runnable() { public void run() { render(); } });
                }
            }
        });
    }

    private void render() {
        LinearLayout page = Ui.page(this);

        LinearLayout header = Ui.row(this);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = Ui.title(this, I18n.t(this, "引擎与模块", "Engines & modules"));
        titles.addView(title);
        TextView sub = Ui.tv(this, I18n.t(this,
                        "从注册表读取 · 新功能只增加条目，不撑高控制台",
                        "Loaded from registry · new features do not grow the Console"),
                11.5f, Ui.C_DIM);
        titles.addView(sub, Ui.mp(this, 3));
        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        page.addView(header);

        final Runnable refresh = new Runnable() {
            public void run() { render(); }
        };

        // 顶部实验总闸 + 4 张会话伪装卡（默认全关）。
        page.addView(ExperimentalUi.masterCard(this, refresh), Ui.mp(this, 12));
        List<String> expIds = new ArrayList<String>();
        for (String id : Experimental.IDS) expIds.add(id);
        for (int i = 0; i < expIds.size(); i += 2) {
            LinearLayout row = Ui.row(this);
            row.setGravity(android.view.Gravity.TOP);
            View left = ExperimentalUi.card(this, expIds.get(i), caps, refresh);
            row.addView(left, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            View gap = new View(this);
            row.addView(gap, new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
            if (i + 1 < expIds.size()) {
                View right = ExperimentalUi.card(this, expIds.get(i + 1), caps, refresh);
                row.addView(right, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            } else {
                row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
            }
            page.addView(row, Ui.mp(this, 8));
        }

        LinearLayout summary = Ui.cardStatus(this, GlassDrawable.STYLE_CHIP);
        summary.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        LinearLayout sumRow = Ui.row(this);
        TextView count = Ui.tv(this, FeatureRegistry.INSTANCE.size() + "", 30, Ui.C_ACCENT);
        count.setTypeface(Typeface.DEFAULT_BOLD);
        sumRow.addView(count);
        TextView sumText = Ui.tv(this, I18n.t(this, "个已注册功能 · 可按组折叠 / 全局搜索",
                        " registered features · collapsible groups / global search"),
                11.5f, Ui.C_DIM);
        sumRow.addView(sumText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        summary.addView(sumRow);
        page.addView(summary, Ui.mp(this, 12));

        search = Ui.edit(this, I18n.t(this, "搜索全部功能、风险、权限或分类", "Search features, risk, permissions, categories"), false);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setText(query);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) {
                query = s == null ? "" : s.toString();
                if (query.trim().length() > 0) collapsed.clear();
                renderList();
            }
        });
        page.addView(search, Ui.mp(this, 12));
        // 关键词直达提示：OverlayFS / 属性伪装 / 反检测 / SELinux / 实验。
        page.addView(Ui.tv(this, I18n.t(this,
                        "关键词直达：OverlayFS、属性伪装、反检测、SELinux、实验",
                        "Quick jump: OverlayFS, property spoof, anti-detection, SELinux, experimental"),
                10.5f, Ui.C_DIM), Ui.mp(this, 4));

        status = Ui.tv(this, "", 11f, Ui.C_DIM);
        page.addView(status, Ui.mp(this, 8));

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        page.addView(listBox, Ui.mp(this, 8));
        renderList();

        pageScroll = Ui.scroll(this, page);
        setContentView(Ui.backgroundWrap(this, TabBar.wrap(this, pageScroll, TabBar.ENGINE)));
    }

    private void renderList() {
        if (listBox == null) return;
        final boolean en = I18n.english(this);
        listBox.removeAllViews();
        String q = query == null ? "" : query.trim();
        String route = Experimental.route(q);
        List<FeaturePlugin> all = new ArrayList<FeaturePlugin>();
        for (FeaturePlugin p : FeatureRegistry.INSTANCE.search(query)) {
            // 4 项会话伪装已有顶部专属卡片，不再重复出现在普通列表。
            if (!Experimental.isExperimentalId(p.meta().id)) all.add(p);
        }
        boolean searching = q.length() > 0;
        status.setText(searching
                ? I18n.t(this, "找到 " + all.size() + " 个匹配功能", all.size() + " matching features")
                : I18n.t(this, "点击分组展开；长按卡片设置固定/磁贴/启停",
                "Tap a group to expand; long-press a card for pin/tile/enable"));

        if (route != null) {
            // 搜索直达：点击打开总闸抽屉或对应能力卡片抽屉。
            final String target = route;
            LinearLayout direct = Ui.row(this);
            direct.setBackground(new GlassDrawable(this, 18f, GlassDrawable.STYLE_CHIP, 1f));
            direct.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
            direct.setClickable(true);
            direct.setFocusable(true);
            direct.setContentDescription(I18n.t(this, "实验直达", "Experimental quick jump") + " "
                    + Experimental.routeTitle(en, target));
            Ui.attachPressSpring(direct);
            direct.addView(Ui.iconBadge(this, "⚗", Ui.C_WARN, 32f),
                    new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)));
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = Ui.dp(this, 10);
            direct.addView(texts, tlp);
            TextView dt = Ui.tv(this, I18n.t(this, "实验直达", "Experimental quick jump") + " · "
                    + Experimental.routeTitle(en, target), 13f, Ui.C_TEXT);
            dt.setTypeface(Typeface.DEFAULT_BOLD);
            texts.addView(dt);
            texts.addView(Ui.tv(this, I18n.t(this, "点按直达对应总闸 / 卡片抽屉", "Tap to open the master switch / feature card"),
                    11f, Ui.C_DIM), Ui.mp(this, 2));
            direct.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { openRouteWhenReady(target); }
            });
            listBox.addView(direct, Ui.mp(this, 8));
        }

        if (all.isEmpty()) {
            if (route != null) return;
            TextView empty = Ui.tv(this, I18n.t(this, "没有匹配的功能。",
                    "No matching features."), 13, Ui.C_DIM);
            empty.setGravity(android.view.Gravity.CENTER);
            empty.setPadding(0, Ui.dp(this, 28), 0, Ui.dp(this, 28));
            listBox.addView(empty);
            return;
        }

        // 按分类分组；搜索时命中项自动展开，未搜索时默认折叠以控制首屏高度。
        Map<String, List<FeaturePlugin>> groups = new LinkedHashMap<String, List<FeaturePlugin>>();
        for (FeaturePlugin p : all) {
            String cat = p.meta().category(en);
            List<FeaturePlugin> list = groups.get(cat);
            if (list == null) {
                list = new ArrayList<FeaturePlugin>();
                groups.put(cat, list);
            }
            list.add(p);
        }
        int index = 0;
        for (Map.Entry<String, List<FeaturePlugin>> e : groups.entrySet()) {
            final String cat = e.getKey();
            final List<FeaturePlugin> items = e.getValue();
            boolean open = !Boolean.TRUE.equals(collapsed.get(cat));
            boolean hasPinned = false;
            for (FeaturePlugin p : items) {
                if (FeatureStore.isPinned(this, p.meta().id)) { hasPinned = true; break; }
            }
            LinearLayout head = Ui.row(this);
            head.setBackground(new GlassDrawable(this, 18f, GlassDrawable.STYLE_CHIP, 1f));
            head.setPadding(Ui.dp(this, 12), Ui.dp(this, 11), Ui.dp(this, 12), Ui.dp(this, 11));
            head.setClickable(true);
            head.setFocusable(true);
            head.setContentDescription(cat);
            Ui.attachPressSpring(head);
            TextView arrow = Ui.tv(this, open ? "▾" : "▸", 16, Ui.C_ACCENT);
            head.addView(arrow);
            LinearLayout.LayoutParams catLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            catLp.leftMargin = Ui.dp(this, 8);
            TextView catTitle = Ui.tv(this, cat, 14.5f, Ui.C_TEXT);
            catTitle.setTypeface(Typeface.DEFAULT_BOLD);
            head.addView(catTitle, catLp);
            TextView meta = Ui.tv(this, items.size() + (hasPinned ? " ★" : ""), 11f, Ui.C_DIM);
            head.addView(meta);
            head.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    collapsed.put(cat, !Boolean.TRUE.equals(collapsed.get(cat)));
                    renderList();
                }
            });
            listBox.addView(head, Ui.mp(this, index == 0 ? 0 : 10));
            index++;

            if (!open) continue;
            LinearLayout grid = new LinearLayout(this);
            grid.setOrientation(LinearLayout.VERTICAL);
            for (int i = 0; i < items.size(); i += 2) {
                LinearLayout row = Ui.row(this);
                row.setGravity(android.view.Gravity.TOP);
                final FeaturePlugin left = items.get(i);
                View lc = FeatureUi.card(this, left, new Runnable() { public void run() { render(); } });
                row.addView(lc, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (i + 1 < items.size()) {
                    View gap = new View(this);
                    row.addView(gap, new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
                    FeaturePlugin right = items.get(i + 1);
                    View rc = FeatureUi.card(this, right, new Runnable() { public void run() { render(); } });
                    row.addView(rc, new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                } else {
                    View blank = new View(this);
                    row.addView(blank, new LinearLayout.LayoutParams(0, 1, 1f));
                }
                grid.addView(row, Ui.mp(this, 8));
            }
            listBox.addView(grid, Ui.mp(this, 8));
        }
    }
}
