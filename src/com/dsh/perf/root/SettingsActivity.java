package com.dsh.perf.root;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * 设置 Tab：原本散在工具箱里的主题、AI、安全、诊断与合规入口集中到这里。
 * 这里不直接申请或修改系统安全设置；所有危险动作仍由对应功能的滑动确认处理。
 */
public class SettingsActivity extends Activity {
    // 设置页自己的间距标尺；不改 Ui/TabBar，避免影响其它 Tab。
    private static final int PAGE_H = 16;
    private static final int PAGE_TOP = 20;
    private static final int PAGE_BOTTOM = 24;
    private static final int GROUP_GAP = 18;
    private static final int GROUP_RADIUS = 26;
    private static final int CARD_PAD = 16;
    private static final int HEAD_GAP = 10;
    private static final int ROW_GAP = 9;
    private static final int ITEM_RADIUS = 15;
    private static final int ITEM_MIN_H = 68;
    private static final int ITEM_PAD_H = 14;
    private static final int ITEM_PAD_V = 12;
    private static final int ITEM_TITLE_SUB_GAP = 4;

    private TextView fontValue;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        render();
    }

    @Override
    public void onBackPressed() { TabBar.open(this, TabBar.CONSOLE); }

    private void render() {
        final boolean en = I18n.english(this);
        LinearLayout page = Ui.page(this);
        page.setPadding(Ui.dp(this, PAGE_H), Ui.dp(this, PAGE_TOP),
                Ui.dp(this, PAGE_H), Ui.dp(this, PAGE_BOTTOM));
        page.addView(Ui.title(this, I18n.t(this, "设置", "Settings")));
        page.addView(Ui.tv(this, I18n.t(this, "安全 · 主题 · AI · 合规", "Safety · theme · AI · compliance"),
                11.5f, Ui.C_DIM), Ui.mp(this, 3));

        // v0.35.2：实验能力关键词直达（OverlayFS / 属性伪装 / 反检测 / SELinux / 实验）。
        final EditText expSearch = Ui.edit(this, I18n.t(this,
                        "搜索：实验 / OverlayFS / 属性伪装 / 反检测 / SELinux",
                        "Search: experimental / OverlayFS / property spoof / anti-detection / SELinux"), false);
        expSearch.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        page.addView(expSearch, Ui.mp(this, 12));
        final LinearLayout expResult = new LinearLayout(this);
        expResult.setOrientation(LinearLayout.VERTICAL);
        page.addView(expResult, Ui.mp(this, 6));
        expSearch.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) {
                updateExperimentalSearch(expResult, s == null ? "" : s.toString());
            }
        });

        // 显示与语言
        LinearLayout look = card();
        look.addView(Ui.h2(this, I18n.t(this, "显示与语言", "Display & language")));
        addInfoRow(look, I18n.t(this, "当前主题", "Theme"),
                (ThemeSettings.oled(this) ? "OLED" : I18n.t(this, "默认", "Default"))
                        + " · " + (ThemeSettings.highContrast(this)
                        ? I18n.t(this, "高对比", "High contrast") : I18n.t(this, "普通文字", "Normal text")));
        Button theme = Ui.smallCapsule(this, I18n.t(this, "打开主题设置", "Open theme settings"));
        theme.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { startActivity(new Intent(SettingsActivity.this, ThemeActivity.class)); }
        });
        look.addView(theme, Ui.mp(this, ROW_GAP));

        LinearLayout fontRow = Ui.row(this);
        Button minus = Ui.smallCapsule(this, "A−");
        minus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { changeFont(-0.05f); }
        });
        Button plus = Ui.smallCapsule(this, "A+");
        plus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { changeFont(0.05f); }
        });
        fontValue = Ui.tv(this, String.format(Locale.US, "%.0f%%",
                ThemeSettings.fontScale(this) * 100f), 14, Ui.C_TEXT);
        fontValue.setGravity(Gravity.CENTER);
        fontValue.setTypeface(Typeface.DEFAULT_BOLD);
        fontRow.addView(minus, new LinearLayout.LayoutParams(Ui.dp(this, 64),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        fontRow.addView(fontValue, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        fontRow.addView(plus, new LinearLayout.LayoutParams(Ui.dp(this, 64),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        look.addView(fontRow, Ui.mp(this, ROW_GAP));
        look.addView(Ui.tv(this, I18n.t(this, "应用内字号 85%–135%，不改系统显示设置。",
                        "In-app font scale 85%–135%; system display settings are untouched."),
                10.5f, Ui.C_DIM), Ui.mp(this, 4));

        Button lang = Ui.smallCapsule(this, en
                ? I18n.t(SettingsActivity.this, "Switch language: English", "Switch language: 简体中文")
                        : "切换应用语言：English");
        lang.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                ThemeSettings.setLanguage(SettingsActivity.this, en ? "zh" : "en");
                recreate();
            }
        });
        look.addView(lang, Ui.mp(this, ROW_GAP));
        look.addView(Ui.tv(this, I18n.t(this,
                        "已补齐旧工具页英文资源；切换后全应用界面使用英文，系统命令/用户输入等原始数据保持原文。",
                        "All tool pages now have English resources; after switching, the whole app UI is in English. System commands and user input remain verbatim."),
                10.5f, Ui.C_DIM), Ui.mp(this, 4));
        page.addView(look, Ui.mp(this, GROUP_GAP));

        // 安全
        LinearLayout safety = card();
        safety.addView(Ui.h2(this, I18n.t(this, "安全与授权", "Safety & authorization")));
        addItem(safety, I18n.t(this, "快捷控制中心", "Quick control center"),
                I18n.t(this, "磁贴/悬浮球共用的预设、锁频台与清理面板", "Tile/floating-ball panel for presets, tuner, cleanup"),
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(SettingsActivity.this, QuickCenterActivity.class));
                    }
                });
        addItem(safety, I18n.t(this, "本地自动化", "Local automation"),
                I18n.t(this, "息屏/游戏/高温/充电时自动切换频率", "Auto-switch presets for screen/game/heat/charging"),
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(SettingsActivity.this, AutomationActivity.class));
                    }
                });
        addItem(safety, I18n.t(this, "协议与本机授权", "Consent & device authorization"),
                I18n.t(this, "查看/重新完成两道门禁", "Review or redo the two gates"),
                new Runnable() {
                    public void run() { MainActivity.openSecondary(SettingsActivity.this, "consent"); }
                });
        addItem(safety, I18n.t(this, "安全清理中心", "Safety & cleanup"),
                I18n.t(this, "SELinux、清理并退出、通知与悬浮球", "SELinux, cleanup, notification, floating ball"),
                new Runnable() {
                    public void run() { MainActivity.openSecondary(SettingsActivity.this, "security"); }
                });
        addItem(safety, I18n.t(this, "会话与限时清理", "Session & timed cleanup"),
                I18n.t(this, "只列出本应用拥有的会话", "Only sessions owned by this app"),
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(SettingsActivity.this, SessionActivity.class));
                    }
                });
        addItem(safety, I18n.t(this, "启动守卫与一键恢复", "Boot guard & safe mode"),
                I18n.t(this, "只还原本应用记录的状态", "Only app-recorded state is restored"),
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(SettingsActivity.this, BootGuardActivity.class));
                    }
                });
        addItem(safety, I18n.t(this, "Phoenix 通道热备", "Phoenix hot standby"),
                I18n.t(this, "默认关闭 · 不执行漏洞链", "Off by default · no exploit chain"),
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(SettingsActivity.this, PhoenixActivity.class));
                    }
                });
        page.addView(safety, Ui.mp(this, GROUP_GAP));

        // AI & diagnostics
        LinearLayout ai = card();
        ai.addView(Ui.h2(this, I18n.t(this, "AI 与诊断", "AI & diagnostics")));
        addItem(ai, I18n.t(this, "AI 诊断增强", "AI diagnosis enhancer"),
                I18n.t(this, "可选联网 · 默认关闭", "Optional network · off by default"),
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(SettingsActivity.this, AiSettingsActivity.class));
                    }
                });
        addItem(ai, I18n.t(this, "离线诊断矩阵", "Offline diagnostics"),
                I18n.t(this, "粘贴日志，用内置规则定位", "Paste logs; built-in rules"),
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(SettingsActivity.this, DiagnosticActivity.class));
                    }
                });
        addItem(ai, I18n.t(this, "离线兼容矩阵", "Offline compatibility"),
                I18n.t(this, "只读匹配内核/profile", "Read-only kernel/profile matching"),
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(SettingsActivity.this, CompatActivity.class));
                    }
                });
        addItem(ai, I18n.t(this, "隔离面只读自检", "Read-only exposure audit"),
                I18n.t(this, "只读展示 · 临时伪装另开", "Read-only · temporary spoof is separate"),
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(SettingsActivity.this, IsolationActivity.class));
                    }
                });
        page.addView(ai, Ui.mp(this, GROUP_GAP));

        // Compliance
        LinearLayout legal = card();
        legal.addView(Ui.h2(this, I18n.t(this, "开源与合规", "Open source & compliance")));
        addItem(legal, I18n.t(this, "构建审计与许可证", "Build audit & licenses"),
                I18n.t(this, "APK/证书哈希、第三方许可证、SECURITY", "APK/certificate hashes, licenses, SECURITY"),
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(SettingsActivity.this, AboutActivity.class));
                    }
                });
        addItem(legal, I18n.t(this, "安全策略", "Security policy"),
                I18n.t(this, "边界、报告流程与不实现的能力", "Scope, reporting, explicitly unsupported"),
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(SettingsActivity.this, TextAssetActivity.class)
                                .putExtra("asset", "security/SECURITY.md")
                                .putExtra("title", I18n.t(SettingsActivity.this, "安全策略", "Security policy")));
                    }
                });
        page.addView(legal, Ui.mp(this, GROUP_GAP));

        page.addView(Ui.tv(this, I18n.t(this,
                        "v0.30 起提供默认关闭的实验性会话伪装：仅私有挂载命名空间/内存属性，SELinux 不 apply；不持久化改分区、不静默安装、不自动关闭安全机制。",
                        "v0.30 adds an optional experimental session-spoof feature (private mount namespace / memory properties only; no SELinux apply). No persistent partition changes, silent installs, or automatic safety disabling."),
                10.5f, Ui.C_DIM), Ui.mp(this, 16));

        setContentView(Ui.backgroundWrap(this, TabBar.wrap(this,
                Ui.scroll(this, page), TabBar.SETTINGS)));
    }

    private void updateExperimentalSearch(LinearLayout box, String query) {
        box.removeAllViews();
        String q = query == null ? "" : query.trim();
        if (q.length() == 0) return;
        final String route = Experimental.route(q);
        if (route == null) {
            TextView none = Ui.tv(this, I18n.t(this, "未匹配实验关键词；全部功能请在引擎中心搜索。",
                    "No experimental keyword match; search all features in Engines."), 11.5f, Ui.C_DIM);
            box.addView(none, Ui.mp(this, 4));
            return;
        }
        final boolean en = I18n.english(this);
        addItem(box, I18n.t(this, "实验直达 · ", "Experimental quick jump · ")
                        + Experimental.routeTitle(en, route),
                I18n.t(this, "点按打开引擎中心对应总闸 / 卡片抽屉", "Open the matching master switch / feature card"),
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(SettingsActivity.this, EngineHubActivity.class)
                                .putExtra("experiment", route));
                    }
                });
    }

    private void changeFont(float delta) {
        float v = ThemeSettings.fontScale(this) + delta;
        ThemeSettings.setFontScale(this, v);
        fontValue.setText(String.format(Locale.US, "%.0f%%", ThemeSettings.fontScale(this) * 100f));
        Ui.applyTheme(this);
        recreate();
    }

    /** 设置页的分组卡片：比内层条目更低明度，保留独立的圆角与描边。 */
    private LinearLayout card() {
        LinearLayout card = Ui.card(this);
        card.setPadding(Ui.dp(this, CARD_PAD), Ui.dp(this, CARD_PAD),
                Ui.dp(this, CARD_PAD), Ui.dp(this, CARD_PAD));
        card.setBackground(new GlassDrawable(this, GROUP_RADIUS,
                GlassDrawable.STYLE_CARD, 0.80f));
        card.setClipToOutline(true);
        return card;
    }

    /** 第一行与分组标题留 10dp，其余行之间留 9dp；全部走同一套 token。 */
    private void addItem(LinearLayout card, String title, String sub, Runnable click) {
        boolean first = card.getChildCount() <= 1;
        card.addView(item(this, title, sub, click),
                Ui.mp(this, first ? HEAD_GAP : ROW_GAP));
    }

    private View item(final Activity a, String title, String sub, final Runnable click) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.RECTANGLE);
        mask.setCornerRadius(Ui.dp(a, ITEM_RADIUS));
        mask.setColor(0xFFFFFFFF);
        box.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x40FFFFFF),
                new GlassDrawable(a, ITEM_RADIUS, GlassDrawable.STYLE_CHIP, 1f),
                mask));
        box.setClipToOutline(true);
        box.setPadding(Ui.dp(a, ITEM_PAD_H), Ui.dp(a, ITEM_PAD_V),
                Ui.dp(a, ITEM_PAD_H), Ui.dp(a, ITEM_PAD_V));
        box.setMinimumHeight(Ui.dp(a, ITEM_MIN_H));
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setClickable(true);
        box.setFocusable(true);
        box.setContentDescription(title);
        Ui.attachPressSpring(box);
        TextView t = Ui.tv(a, title, 15.5f, Ui.C_TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(t);
        TextView s = Ui.tv(a, sub, 12.5f, Ui.C_DIM);
        box.addView(s, Ui.mp(a, ITEM_TITLE_SUB_GAP));
        box.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { click.run(); }
        });
        return box;
    }

    private void addInfoRow(LinearLayout parent, String label, String value) {
        LinearLayout row = Ui.row(this);
        TextView l = Ui.tv(this, label, 11.5f, Ui.C_DIM);
        row.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.4f));
        TextView v = Ui.tv(this, value, 12f, Ui.C_TEXT);
        row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.6f));
        parent.addView(row, Ui.mp(this, HEAD_GAP));
    }
}
