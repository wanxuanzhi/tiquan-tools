package com.dsh.perf.root;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 工具箱：只使用标准 Android API，并能读取、就显示；读不到/没有 root/没有 Shizuku 时明确说明，
 * 不硬编码 Xiaomi/MIUI 私有节点，也不自动修改系统设置或提权。
 */
public class ToolboxActivity extends Activity {
    private static final int REQ_PICK_APK = 4501;
    private static final int SCREEN_HOME = 0;
    private static final int SCREEN_APPS = 1;
    private static final int SCREEN_LOGS = 2;
    private static final int SCREEN_TUNER = 3;
    private static final int SCREEN_TERMINAL = 4;
    private int screen = SCREEN_HOME;
    // ---- 首页重构：搜索 / 分类 / 双列指标卡 ----
    private static final String CAT_ALL = "全部";
    private static final String CAT_BATTERY = "电池与充电";
    private static final String CAT_DISPLAY = "屏幕显示";
    private static final String CAT_CAMERA = "相机传感器";
    private static final String CAT_SYSTEM = "系统属性";
    private static final String CAT_RUN = "运行与工具";
    private static final String CAT_APPS = "应用与安装";
    private static final String CAT_DIAG = "日志诊断";
    private static final String[] CATEGORIES = {
            CAT_ALL, CAT_BATTERY, CAT_DISPLAY, CAT_CAMERA, CAT_SYSTEM, CAT_RUN, CAT_APPS, CAT_DIAG
    };

    private String categoryLabel(String cat) {
        if (!I18n.english(this)) return cat;
        if (CAT_ALL.equals(cat)) return "All";
        if (CAT_BATTERY.equals(cat)) return "Battery & charging";
        if (CAT_DISPLAY.equals(cat)) return "Display";
        if (CAT_CAMERA.equals(cat)) return "Camera & sensors";
        if (CAT_SYSTEM.equals(cat)) return "System properties";
        if (CAT_RUN.equals(cat)) return "Runtime & tools";
        if (CAT_APPS.equals(cat)) return "Apps & install";
        if (CAT_DIAG.equals(cat)) return "Logs & diagnostics";
        return cat;
    }

    private String toolTitle(ToolItem item) {
        if (item == null || !I18n.english(this)) return item == null ? "" : item.title;
        String id = item.id == null ? "" : item.id;
        if ("session".equals(id)) return "Local sessions / timed cleanup";
        if ("phoenix".equals(id)) return "Phoenix channel standby & daemon";
        if ("boot_guard".equals(id)) return "Boot guard / one-tap recovery";
        if ("trigger".equals(id)) return "Charging / thermal triggers";
        if ("isolation".equals(id)) return "Read-only exposure audit";
        if ("about".equals(id)) return "Open source & build audit";
        if ("theme".equals(id)) return "Display theme";
        if ("terminal".equals(id)) return "Terminal (ADB / Root)";
        if ("capability".equals(id)) return "Capability pack (local JSON)";
        if ("persist".equals(id)) return "Persistence orchestrator (contract / simulation)";
        if ("convert".equals(id)) return "Module to capability pack (restricted)";
        if ("tuner".equals(id)) return "CPU / GPU tuning";
        if ("props".equals(id)) return "System properties";
        if ("platform".equals(id)) return "Memory reclaim & IO scheduler";
        if ("battery".equals(id)) return "Battery info";
        if ("thermal".equals(id)) return "Temperature sensors";
        if ("display".equals(id)) return "Display info";
        if ("camera".equals(id)) return "Camera capabilities";
        if ("memory".equals(id)) return "Memory & storage";
        if ("boot_info".equals(id)) return "Boot / shutdown info";
        if ("boot_history".equals(id)) return "Boot history & storm hint";
        if ("apps".equals(id)) return "App manager";
        if ("apk".equals(id)) return "APK install helper";
        if ("capture".equals(id)) return "Capture system logs";
        if ("logs".equals(id)) return "Captured logs";
        if ("diag_summary".equals(id)) return "Diagnostics summary (support pack)";
        if ("local_diag".equals(id)) return "Offline diagnostics (rule matrix)";
        if ("compat".equals(id)) return "Offline compatibility matrix";
        if ("ai".equals(id)) return "AI enhancement";
        return item.title;
    }

    private String riskLabel(RiskTag.Tag tag) {
        if (tag == null || !I18n.english(this)) return tag == null ? "" : tag.label;
        if (RiskTag.READ_ONLY.equals(tag.label)) return "Read-only";
        if (RiskTag.TEMP_ROOT.equals(tag.label)) return "Temporary root";
        if (RiskTag.SYSTEM_MODIFY.equals(tag.label)) return "System modify";
        if (RiskTag.EXPERIMENTAL.equals(tag.label)) return "Experimental";
        if (RiskTag.OPTIONAL_NETWORK.equals(tag.label)) return "Optional network";
        return tag.label;
    }

    private String statusLabel(String status) {
        if (status == null || status.length() == 0 || !I18n.english(this)) return status;
        if ("只读".equals(status)) return "Read-only";
        if ("需 Root".equals(status)) return "Root required";
        if ("实验性".equals(status)) return "Experimental";
        if ("未启用".equals(status)) return "Off";
        if ("82 个 profile".equals(status)) return "82 profiles";
        if ("Camera2 · 只读".equals(status)) return "Camera2 · read-only";
        if ("仅本应用".equals(status)) return "This app only";
        if ("只读 · 依赖机型".equals(status)) return "Read-only · device-dependent";
        if ("只读记录".equals(status)) return "Read-only records";
        if ("可选 · 默认关闭".equals(status)) return "Optional · off by default";
        if ("最多 2000 行".equals(status)) return "Up to 2000 lines";
        if ("未知来源 · 系统确认".equals(status)) return "Unknown sources · system confirm";
        if ("本地汇总".equals(status)) return "Local summary";
        if ("白名单 · 可回滚".equals(status)) return "Allowlist · restorable";
        if ("仅模拟".equals(status)) return "Simulation only";
        if ("受限转换".equals(status)) return "Restricted conversion";
        if ("离线规则".equals(status)) return "Offline rules";
        if ("私有目录".equals(status)) return "Private directory";
        if ("系统 / 用户".equals(status)) return "System / user";
        if ("需 Phoenix 运行".equals(status)) return "Requires Phoenix running";
        if ("默认关闭".equals(status)) return "Off by default";
        return status;
    }
    private static final long HOME_TICK_MS = 2500L;
    private static final long BATTERY_TICK_MS = 1200L;
    private String homeCategory = CAT_ALL;
    private String homeQuery = "";
    private boolean homeReady = false;
    private boolean resumed = false;
    private LinearLayout homeCatalog;
    private LinearLayout homeCategoryRow;
    private EditText homeSearch;
    private final List<TextView> homeCategoryViews = new ArrayList<TextView>();
    private final Map<String, List<TextView>> homeMetricViews = new HashMap<String, List<TextView>>();
    private final Map<String, String> homeMetricValues = new HashMap<String, String>();
    private List<ToolItem> homeTools = new ArrayList<ToolItem>();
    private final List<MetricBus.Token> homeMetricTokens = new ArrayList<MetricBus.Token>();
    private final Handler homeHandler = new Handler(Looper.getMainLooper());
    private final Runnable homeTick = new Runnable() {
        public void run() {
            if (!resumed || !homeReady || screen != SCREEN_HOME) return;
            refreshLiveMetrics();
            homeHandler.postDelayed(this, HOME_TICK_MS);
        }
    };
    private boolean batteryReceiverRegistered = false;
    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        public void onReceive(Context context, Intent intent) {
            if (!resumed) return;
            if (batterySheet != null && batterySheet.isShowing()) refreshBatterySheet();
        }
    };
    // ---- 电池详情底部抽屉 ----
    private GlassSheet batterySheet;
    private Handler batterySheetHandler;
    private Runnable batterySheetTick;
    private BatteryDetailHelper.Snapshot batterySnap;
    private boolean batteryRawExpanded = false;
    private RingGaugeView batteryRing;
    private TextView batteryPctBig;
    private TextView batteryChargeBig;
    private TextView batteryPowerBig;
    private TextView batteryRawToggle;
    private TextView batteryRawText;
    private LinearLayout batteryRawBox;
    private final Map<String, TextView> batteryCells = new LinkedHashMap<String, TextView>();
    private final List<AppInventory.AppInfo> appAll = new ArrayList<AppInventory.AppInfo>();
    private final List<AppInventory.AppInfo> appShown = new ArrayList<AppInventory.AppInfo>();
    private final List<String> appLabels = new ArrayList<String>();
    private ArrayAdapter<String> appAdapter;
    private CheckBox appSystemOnly;
    private EditText appSearch;
    private TextView appStatus;
    private final List<LogTools.LogEntry> logEntries = new ArrayList<LogTools.LogEntry>();
    private final List<String> logLabels = new ArrayList<String>();
    private ArrayAdapter<String> logAdapter;
    private ListView logList;
    private TextView logStatus;
    private Uri pendingApkUri;
    private boolean apkPreparing = false;
    private Tuner.Snapshot tunerSnap;
    private TextView tunerState;
    private LinearLayout tunerBody;
    private Button tunerRefresh;
    private Button tunerRestore;
    private boolean tunerBusy = false;
    private final StringBuilder terminalBuffer = new StringBuilder();
    private final List<String> terminalHistory = new ArrayList<String>();
    private int terminalMode = 1;
    private boolean terminalBusy = false;
    private TextView terminalOutput;
    private ScrollView terminalScroll;
    private EditText terminalInput;
    private TextView terminalStatus;
    private Button terminalRunBtn;
    private Button terminalClearBtn;
    private Button terminalHistoryBtn;
    private Button terminalAdbBtn;
    private Button terminalRootBtn;
    private Button terminalRecordBtn;
    private Button terminalScriptBtn;
    private boolean terminalRecordingOn = false;
    private int terminalRecordingMode = 1;
    private final StringBuilder terminalRecording = new StringBuilder();
    private final ApkInstallHelper.Listener apkListener = new ApkInstallHelper.Listener() {
        public void onStatus(final ApkInstallHelper.Status status) {
            if (status == null) return;
            final String msg;
            if (status.isSuccess()) {
                msg = "APK 安装成功";
            } else if (status.isFailure()) {
                msg = "APK 安装未完成：" + (status.message == null ? "" : status.message);
            } else {
                return;
            }
            runOnUiThread(new Runnable() {
                public void run() {
                    if (!isFinishing() && !isDestroyed()) Ui.toast(ToolboxActivity.this, msg);
                }
            });
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        Ui.noteTouch();
        resumed = true;
        registerBatteryReceiver();
        if (screen == SCREEN_HOME && homeReady) {
            attachBusMetrics();
            if (batterySheet != null && batterySheet.isShowing()) {
                refreshBatterySheet();
                startBatterySheetTicker();
            } else {
                refreshLiveMetrics();
                startHomeTicker();
            }
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        stopHomeTicker();
        stopBatterySheetTicker();
        unregisterBatteryReceiver();
        super.onPause();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        Ui.noteTouch();
        return super.dispatchTouchEvent(ev);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        if (!AppIntegrity.isOfficial(this)) {
            Ui.toast(this, "非官方签名，已禁用工具箱");
            finish();
            return;
        }
        ShizukuBridge.init(getApplicationContext());
        RootBridge.init(getApplicationContext());
        try {
            if (ShizukuBridge.binderAlive() && ShizukuBridge.hasPermission()) {
                ShizukuBridge.bind(getApplicationContext(), null);
            }
        } catch (Throwable ignored) {}
        if (!toolAuthValid()) {
            Ui.toast(this, "请先在主界面完成协议与本机授权");
            finish();
            return;
        }
        ApkInstallHelper.registerListener(apkListener);
        if (getIntent() != null && "terminal".equals(getIntent().getStringExtra("screen"))) {
            showTerminal();
        } else if (getIntent() != null && "scripts".equals(getIntent().getStringExtra("screen"))) {
            showHome();
            showScriptLibrary();
        } else if (getIntent() != null && "tuner".equals(getIntent().getStringExtra("screen"))) {
            showTuner();
        } else {
            showHome();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && "terminal".equals(intent.getStringExtra("screen"))) {
            showTerminal();
        } else if (intent != null && "scripts".equals(intent.getStringExtra("screen"))) {
            showHome();
            showScriptLibrary();
        } else if (intent != null && "tuner".equals(intent.getStringExtra("screen"))) {
            showTuner();
        } else {
            showHome();
        }
    }

    @Override
    protected void onDestroy() {
        if (terminalRecordingOn) stopRecording(true);
        stopHomeTicker();
        stopBatterySheetTicker();
        unregisterBatteryReceiver();
        if (batterySheet != null) {
            try { batterySheet.dismiss(); } catch (Throwable ignored) {}
            batterySheet = null;
        }
        GlassLoading.dismissAll(this);
        try { ApkInstallHelper.unregisterListener(apkListener); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_APK) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) {
                Ui.toast(this, "没有选择 APK");
                return;
            }
            installApkAsync(data.getData());
            return;
        }
        if (requestCode == ApkInstallHelper.REQUEST_INSTALL_PERMISSION) {
            final Uri pending = pendingApkUri;
            pendingApkUri = null;
            if (pending == null) return;
            if (ApkInstallHelper.needsInstallPermission(this)) {
                showTextResult("APK 安装助手", "仍未允许本应用安装未知应用。请再次点击“APK 安装助手”，在设置页允许后重新选择文件。");
            } else {
                installApkAsync(pending);
            }
        }
    }

    private boolean toolAuthValid() {
        try {
            SharedPreferences sp = getSharedPreferences("rootkit", MODE_PRIVATE);
            String docs = LegalDocs.hashDocs(this);
            if (!sp.getBoolean("accepted", false)) return false;
            if (docs.length() == 0
                    || !LegalDocs.TERMS_VERSION.equals(sp.getString("terms_version", ""))
                    || !docs.equals(sp.getString("docs_hash", ""))) return false;
            if (!sp.getBoolean("network_consent", false)) return false;
            DeviceInfo dev = DeviceInfo.collect(this);
            return dev != null && docs.equals(sp.getString("device_auth_terms", ""))
                    && dev.deviceKey().equals(sp.getString("device_auth_key", ""));
        } catch (Throwable e) {
            return false;
        }
    }

    @Override
    public void onBackPressed() {
        if (screen != SCREEN_HOME) {
            showHome();
        } else {
            TabBar.open(this, TabBar.CONSOLE);
        }
    }

    private void showHome() {
        if (screen == SCREEN_TERMINAL && terminalRecordingOn) stopRecording(false);
        stopHomeTicker();
        stopBatterySheetTicker();
        if (batterySheet != null) {
            try { batterySheet.dismiss(); } catch (Throwable ignored) {}
            batterySheet = null;
        }
        screen = SCREEN_HOME;
        homeReady = false;
        Ui.applyTheme(this);
        homeTools = buildTools();
        homeMetricValues.clear();
        homeMetricViews.clear();
        refreshLiveMetrics();
        computeScreenMetrics();
        computeMemoryMetrics();
        computeBootMetric();

        LinearLayout page = Ui.page(this);

        // 顶部：返回 + 标题 + 紧凑信息按钮；大段风险说明收进 ⓘ 抽屉。
        LinearLayout topRow = Ui.row(this);
        TextView back = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
        back.setPadding(0, Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        back.setClickable(true);
        back.setFocusable(true);
        back.setContentDescription("返回");
        Ui.attachPressSpring(back);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { TabBar.open(ToolboxActivity.this, TabBar.CONSOLE); }
        });
        topRow.addView(back);
        View topSpacer = new View(this);
        topRow.addView(topSpacer, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView info = Ui.tv(this, "ⓘ", 20, Ui.C_DIM);
        info.setGravity(Gravity.CENTER);
        info.setMinWidth(Ui.dp(this, 40));
        info.setMinHeight(Ui.dp(this, 40));
        info.setClickable(true);
        info.setFocusable(true);
        info.setContentDescription(I18n.t(this, "说明与风险标签", "Notes and risk labels"));
        Ui.attachPressSpring(info);
        info.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showInfoSheet(); }
        });
        topRow.addView(info);
        page.addView(topRow);

        page.addView(Ui.title(this, I18n.t(this, "工具箱", "Toolbox")), Ui.mp(this, 2));
        page.addView(Ui.tv(this, I18n.t(this, "本地读取 · 不上传 · 提权tools 0.35.2",
                "Read locally · nothing uploaded · Tiquan tools 0.35.2"), 12, Ui.C_DIM), Ui.mp(this, 2));

        // 搜索栏：实时过滤，状态保存在 homeQuery 字段里。
        homeSearch = Ui.edit(this, I18n.t(this, "搜索设备信息、日志、工具",
                "Search device info, logs and tools"), false);
        homeSearch.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        homeSearch.setText(homeQuery);
        if (homeQuery != null && homeQuery.length() > 0) {
            homeSearch.setSelection(homeSearch.getText().length());
        }
        homeSearch.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) {
                String now = s == null ? "" : s.toString();
                if (now.equals(homeQuery)) return;
                homeQuery = now;
                if (homeCatalog != null) {
                    homeCatalog.setAlpha(1f);
                    renderCatalog();
                }
            }
        });
        page.addView(homeSearch, Ui.mp(this, 14));

        // 横向分类胶囊。
        homeCategoryRow = new LinearLayout(this);
        homeCategoryRow.setOrientation(LinearLayout.HORIZONTAL);
        homeCategoryViews.clear();
        for (int i = 0; i < CATEGORIES.length; i++) {
            final String cat = CATEGORIES[i];
            final TextView pill = Ui.tv(this, categoryLabel(cat), 13, Ui.C_DIM);
            pill.setSingleLine(true);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8));
            pill.setClickable(true);
            pill.setFocusable(true);
            pill.setContentDescription(I18n.t(this, "分类：", "Category: ") + categoryLabel(cat));
            Ui.attachPressSpring(pill);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) plp.leftMargin = Ui.dp(this, 8);
            homeCategoryRow.addView(pill, plp);
            homeCategoryViews.add(pill);
            pill.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { selectCategory(cat); }
            });
        }
        android.widget.HorizontalScrollView hsv = new android.widget.HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setClipToPadding(false);
        hsv.addView(homeCategoryRow);
        page.addView(hsv, Ui.mp(this, 12));
        applyCategoryStyles();

        homeCatalog = new LinearLayout(this);
        homeCatalog.setOrientation(LinearLayout.VERTICAL);
        page.addView(homeCatalog, Ui.mp(this, 2));

        renderCatalog();
        page.addView(Ui.tv(this, "长按卡片可复制标题、当前指标与说明。", 11.5f, Ui.C_DIM), Ui.mp(this, 18));

        attachBusMetrics();
        setContentView(Ui.backgroundWrapStatic(this,
                TabBar.wrap(this, Ui.scroll(this, page), TabBar.TOOLBOX)));
        homeReady = true;
        if (resumed) {
            if (batterySheet != null && batterySheet.isShowing()) startBatterySheetTicker();
            else startHomeTicker();
        }
    }

    // ------------------------------------------------------------ 工具模型与目录

    /** 首页工具模型：id、标题、分类、图标、简述、实时指标键、状态、颜色与点击动作。 */
    private static final class ToolItem {
        final String id;
        final String title;
        final String category;
        final String glyph;
        final String desc;
        final String metricKey;
        final String statusKey;
        final String staticStatus;
        final int metricColor;
        final Runnable action;

        ToolItem(String id, String title, String category, String glyph, String desc,
                 String metricKey, String statusKey, String staticStatus, int metricColor,
                 Runnable action) {
            this.id = id;
            this.title = title;
            this.category = category;
            this.glyph = glyph;
            this.desc = desc;
            this.metricKey = metricKey;
            this.statusKey = statusKey;
            this.staticStatus = staticStatus;
            this.metricColor = metricColor;
            this.action = action;
        }
    }

    private List<ToolItem> buildTools() {
        List<ToolItem> tools = new ArrayList<ToolItem>();
        tools.add(new ToolItem("session", "本机会话 / 限时清理", CAT_RUN, "⏱",
                "只列出本应用自己的 Root 通道与可选开关；可设 15/30/60 分钟后自动清理（停自建守护、恢复 SELinux），或立即清理并退出。不能列出或撤销 KernelSU/APatch/Shizuku 对其他 App 的授权。",
                "session", "", "", Ui.C_CYAN,
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(ToolboxActivity.this, SessionActivity.class));
                    }
                }));
        tools.add(new ToolItem("phoenix", "Phoenix 通道热备与守护", CAT_RUN, "🔥",
                "可选的常驻前台守护：按 rootd → Shizuku shell su → 直接 su 顺序探测和切换通道；rootd 心跳与死亡原因分类；备用 Root 通道可用时才尝试 daemon-only 重启 rootd。默认关闭，不执行漏洞链。",
                "phoenix", "", "默认关闭", Ui.C_OK,
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(ToolboxActivity.this, PhoenixActivity.class));
                    }
                }));
        tools.add(new ToolItem("boot_guard", "启动守卫 / 一键恢复", CAT_RUN, "🛡",
                "记录每次启动是否稳定；连续失败只给“建议安全模式”，不自动修改模块。一键恢复只还原本应用记录的 SELinux、CPU/GPU、能力包属性和 Root 偏好，逐项报告成功/失败/跳过。",
                "boot", "", "只读记录", Ui.C_CYAN,
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(ToolboxActivity.this, BootGuardActivity.class));
                    }
                }));
        tools.add(new ToolItem("trigger", "充电 / 过温触发脚本", CAT_BATTERY, "🌡",
                "仅在 Phoenix 前台守护运行时检查：充电/断开或温度达到阈值/冷却时，执行本地脚本库中用户确认过的非高风险脚本。不内置 CPU/GPU 写入，不偷偷申请授权；可全部关闭。",
                "trigger", "", "需 Phoenix 运行", Ui.C_WARN,
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(ToolboxActivity.this, TriggerActivity.class));
                    }
                }));
        tools.add(new ToolItem("isolation", "隔离面只读自检", CAT_SYSTEM, "🔎",
                "逐项检查 su/管理器路径、模块挂载痕迹、系统属性、SELinux、调试开关和包名；本页只读展示暴露面。v0.30 的会话级临时伪装/隐藏需到独立“会话伪装”功能，滑动确认并自动恢复。",
                "isolation", "", "只读", Ui.C_ACCENT,
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(ToolboxActivity.this, IsolationActivity.class));
                    }
                }));
        tools.add(new ToolItem("about", "开源与构建审计", CAT_SYSTEM, "📜",
                "显示本机 APK/签名证书 SHA-256、第三方依赖与许可证入口、可复现构建说明和安全策略。只读；仓库链接由维护者配置，未配置时不会猜测跳转。",
                "about", "", "只读", Ui.C_ACCENT,
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(ToolboxActivity.this, AboutActivity.class));
                    }
                }));
        tools.add(new ToolItem("theme", "显示主题", CAT_DISPLAY, "🎨",
                "只改本应用界面颜色：纯黑背景（关闭动态光晕）与更亮的高对比度文字/描边；不修改系统主题或无障碍设置。默认关闭，其他已打开页面需重新进入后生效。",
                "theme", "", "仅本应用", Ui.C_CYAN,
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(ToolboxActivity.this, ThemeActivity.class));
                    }
                }));
        tools.add(new ToolItem("terminal", "终端（ADB / Root）", CAT_RUN, "⌨",
                "应用内命令终端：Root 默认优先临时 Root（Shizuku shell su / 自建守护 / su），ADB 模式通过 Shizuku（uid 2000）；支持管道、快捷命令、历史、复制输出和清屏。",
                "terminal", "", "ADB · Root", Ui.C_ACCENT,
                new Runnable() {
                    public void run() { showTerminal(); }
                }));
        tools.add(new ToolItem("capability", "能力包（本地 JSON）", CAT_RUN, "📦",
                "解析本地能力包 JSON/YAML：只允许白名单动作（debug 与受限 ro 属性、调度、hosts 合并挂载、白名单 bind 挂载、pm grant 授权），严格校验、哈希展示、环境检查、滑动二次确认后真实执行并回读。应用前强制快照，失败自动回滚、可逐项撤销；不执行任意脚本。",
                "capability", "", "白名单 · 可回滚", Ui.C_ACCENT,
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(ToolboxActivity.this, CapabilityActivity.class));
                    }
                }));
        tools.add(new ToolItem("convert", "模块转能力包（受限）", CAT_RUN, "🧪",
                "只读选择一个模块 ZIP，把它转成受限声明式能力包：识别 system.prop、hosts 与脚本中的白名单 setprop/pm grant；任意脚本只扫描不复制，可疑命令标红。只生成 JSON 预览/导出，不启用、不安装、不执行。",
                "convert", "", "受限转换", Ui.C_CYAN,
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(ToolboxActivity.this, ModuleConvertActivity.class));
                    }
                }));
        tools.add(new ToolItem("persist", "持久化编排器（仅契约/模拟）", CAT_RUN, "🧭",
                "声明式持久化路线：本地导入 JSON、哈希/签名校验、条件检查与 Dry-Run 推演。只做条件匹配与步骤模拟，不执行任何注入；当前本机没有冷启动 Root 载体，真实执行与一键撤销入口仅为占位。",
                "persist", "", "仅模拟", Ui.C_CYAN,
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(ToolboxActivity.this, PersistActivity.class));
                    }
                }));
        tools.add(new ToolItem("tuner", "CPU / GPU 调频", CAT_RUN, "🎛",
                "四档预设 + 每个 CPU 簇的调度器/最小/最大频率 + GPU 上限；需要 Root，写入前自动备份并可一键恢复。检测到其它调频工具时会提示冲突。",
                "tuner", "", "需 Root", Ui.C_WARN,
                new Runnable() {
                    public void run() { showTuner(); }
                }));
        tools.add(new ToolItem("props", "系统属性", CAT_SYSTEM, "🧾",
                "读取 getprop 全量键值，适合排查机型/系统差异。",
                "props", "", "只读", Ui.C_ACCENT,
                new Runnable() {
                    public void run() {
                        loadAsync("系统属性", new Loader() {
                            public List<String> load() { return DeviceTools.systemProperties(); }
                        });
                    }
                }));
        tools.add(new ToolItem("platform", "内存回收与 IO 调度", CAT_SYSTEM, "🧹",
                "只读展示 swappiness、vfs_cache_pressure、ZRAM 与块设备调度器/预读；可应用三档内存模板、切换调度器和预读。需要 Root，首次修改前保存旧值，写入后回读确认，可恢复快照；只影响本次开机。",
                "platform", "", "需 Root", Ui.C_WARN,
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(ToolboxActivity.this, PlatformTuneActivity.class));
                    }
                }));
        tools.add(new ToolItem("battery", "电池信息", CAT_BATTERY, "🔋",
                "电量、电压、温度、健康状态、充电与技术；循环次数/满充容量可用时显示并标注来源。点击打开底部抽屉，实时刷新并可复制全部。",
                "batteryPct", "batteryStatus", "", Ui.C_OK,
                new Runnable() {
                    public void run() { openBatteryDetail(); }
                }));
        tools.add(new ToolItem("thermal", "温度传感器", CAT_BATTERY, "🌡",
                "枚举 thermal_zone 类型与温度；无 Root/Shizuku 时仅尝试本应用可读节点，不保证全部机型。",
                "thermal", "", "只读 · 依赖机型", Ui.C_CYAN,
                new Runnable() {
                    public void run() {
                        loadAsync("温度传感器", new Loader() {
                            public List<String> load() { return DeviceTools.thermal(ToolboxActivity.this); }
                        });
                    }
                }));
        tools.add(new ToolItem("display", "屏幕信息", CAT_DISPLAY, "🖥",
                "分辨率、密度、刷新率、支持的显示模式与可用的 HDR 能力。",
                "screenHz", "screenRes", "", Ui.C_CYAN,
                new Runnable() {
                    public void run() {
                        loadAsync("屏幕信息", new Loader() {
                            public List<String> load() { return DeviceTools.display(ToolboxActivity.this); }
                        });
                    }
                }));
        tools.add(new ToolItem("camera", "相机能力", CAT_CAMERA, "📷",
                "相机 ID、前后朝向、像素阵列、传感器尺寸、焦距、闪光灯等标准 Camera2 字段；部分字段受系统相机权限与机型限制。",
                "camera", "", "Camera2 · 只读", Ui.C_CYAN,
                new Runnable() {
                    public void run() {
                        loadAsync("相机能力", new Loader() {
                            public List<String> load() { return DeviceTools.camera(ToolboxActivity.this); }
                        });
                    }
                }));
        tools.add(new ToolItem("memory", "内存与存储", CAT_SYSTEM, "💾",
                "内存总量/可用量、/proc/meminfo 摘要；内部存储总量/可用量。",
                "memAvail", "memStatus", "", Ui.C_ACCENT,
                new Runnable() {
                    public void run() {
                        loadAsync("内存与存储", new Loader() {
                            public List<String> load() {
                                List<String> out = new ArrayList<String>();
                                out.add("【内存】");
                                out.addAll(DeviceTools.memory(ToolboxActivity.this));
                                out.add("");
                                out.add("【存储】");
                                out.addAll(DeviceTools.storage(ToolboxActivity.this));
                                return out;
                            }
                        });
                    }
                }));
        tools.add(new ToolItem("boot_info", "启动 / 关机信息", CAT_SYSTEM, "⏻",
                "当前开机时间、运行时长、可用的 boot reason 系统属性和构建信息；不同厂商提供的字段不同。",
                "uptime", "", "只读", Ui.C_ACCENT,
                new Runnable() {
                    public void run() {
                        loadAsync("启动 / 关机信息", new Loader() {
                            public List<String> load() { return DeviceTools.bootInfo(ToolboxActivity.this); }
                        });
                    }
                }));
        tools.add(new ToolItem("boot_history", "启动历史与风暴提示", CAT_SYSTEM, "🚩",
                "只读查看本机成功启动记录；最近 20 分钟达到 3 次时给出启动风暴提醒（非诊断）。不能发现卡在开机早期的故障，不会自动禁用模块或重启。",
                "boot", "", "只读", Ui.C_ACCENT,
                new Runnable() {
                    public void run() {
                        loadAsync("启动历史与风暴提示", new Loader() {
                            public List<String> load() {
                                final List<String> out = new ArrayList<String>();
                                List<ModuleSafety.BootRecord> all = BootHistory.load(ToolboxActivity.this);
                                BootStorm.Result r = BootStorm.analyze(all, System.currentTimeMillis());
                                out.add(BootStorm.summary(r));
                                out.add("");
                                out.add("最近成功启动记录（最多 10 条）：");
                                int start = Math.max(0, all.size() - 10);
                                out.add(BootStorm.recordsText(all.subList(start, all.size())));
                                out.add("");
                                out.add("提示：如果怀疑最近安装的模块导致异常，请到模块页查看手工快照与兼容性，按需恢复；本工具不会自动停用模块或重启。");
                                return out;
                            }
                        });
                    }
                }));
        tools.add(new ToolItem("apps", "应用管理", CAT_APPS, "📱",
                "列出全部/系统/用户应用，按名称搜索，查看详情或启动；不申请包管理权限，不提取 APK。",
                "apps", "", "系统 / 用户", Ui.C_ACCENT,
                new Runnable() {
                    public void run() { showAppManager(); }
                }));
        tools.add(new ToolItem("apk", "APK 安装助手", CAT_APPS, "📥",
                "选择 .apk 或微信 .apk.1；应用仅复制并通过系统 PackageInstaller 提交，最终由系统界面确认，不静默安装。首次需要允许“安装未知应用”。",
                "apk", "", "未知来源 · 系统确认", Ui.C_WARN,
                new Runnable() {
                    public void run() { pickApk(); }
                }));
        tools.add(new ToolItem("capture", "抓取系统日志", CAT_DIAG, "🐞",
                "通过已授权的 Shizuku 或 Root 执行系统 logcat，最多 2000 行/512KB；保存前自动脱敏设备标识，没有权限或日志为空会明确报错。",
                "logcat", "", "最多 2000 行", Ui.C_ACCENT,
                new Runnable() {
                    public void run() { captureLog(); }
                }));
        tools.add(new ToolItem("logs", "已抓取的日志", CAT_DIAG, "🗂",
                "查看、复制或删除本工具抓取的日志文件；常见设备标识已自动脱敏，仍建议分享前复核。",
                "logs", "", "私有目录", Ui.C_ACCENT,
                new Runnable() {
                    public void run() { showLogManager(); }
                }));
        tools.add(new ToolItem("diag_summary", "诊断摘要（支持包）", CAT_DIAG, "📋",
                "汇总设备、Shizuku、Root、模块、引擎账本、启动历史和工具箱状态；不联网、不含 API Key/token，可复制给他人排查。",
                "summary", "", "本地汇总", Ui.C_ACCENT,
                new Runnable() {
                    public void run() { showDiagnosticsSummary(); }
                }));
        tools.add(new ToolItem("local_diag", "本地诊断（规则矩阵）", CAT_DIAG, "🧠",
                "粘贴 dmesg/logcat/SELinux/引擎日志，用 APK 内置的规则矩阵离线定位 offset、符号、SELinux、权限、驱动或补丁问题；并按本机成功记忆排序候选 profile。全程不联网，不调用 API。",
                "local_diag", "", "离线规则", Ui.C_CYAN,
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(ToolboxActivity.this, DiagnosticActivity.class));
                    }
                }));
        tools.add(new ToolItem("compat", "离线兼容矩阵", CAT_DIAG, "🧩",
                "展示本机 profile 精确匹配、内置 82 个 profile 的内核族/Android 代际/补丁范围，以及本地设备与 SoC/代号线索；只读、不联网，不把相近 profile 当成支持。",
                "compat", "", "82 个 profile", Ui.C_CYAN,
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(ToolboxActivity.this, CompatActivity.class));
                    }
                }));
        tools.add(new ToolItem("ai", "AI 增强", CAT_DIAG, "✨",
                "使用你自己填写的 OpenAI 兼容接口复核复杂日志、审计能力包摘要、给出候选 profile 核对建议；每次发送前显示将发送内容并需手动确认，支持 token/费用预估与调用日志；失败/断网/未开启时保留本地结果。",
                "ai", "", "可选 · 默认关闭", Ui.C_ACCENT,
                new Runnable() {
                    public void run() {
                        startActivity(new Intent(ToolboxActivity.this, AiSettingsActivity.class));
                    }
                }));
        return tools;
    }

    private void showInfoSheet() {
        String msg = "这里的设备/应用信息读取均在本地展示，不上传；抓取的日志只保存在应用私有目录；APK 安装由你选择文件并交给系统确认。日志会自动隐藏 serial/IMEI/MAC/IP 等，仍建议分享前人工复核。"
                + "\n\n风险标签：只读 / 临时提权 / 系统修改 / 实验性 / 可选联网。标签只是快速提示，具体写入、Root 需求与回滚能力以描述和每个确认框为准。"
                + "\n\n未加入：阻止系统更新、广告开关、SQLite 查看、灵动岛/超级岛胶囊（实验/待办，未实现）、CIT/拨号、5QI/QCI、亮屏时间等。它们依赖厂商私有接口、特殊权限或具有破坏性；不适合为保证通用而默认放进本工具箱。可选悬浮球在首页安全清理卡片中开启。";
        new GlassSheet.Builder(this)
                .setTitle("说明与风险标签")
                .setIconGlyph("ⓘ")
                .setMessage(msg)
                .setCopyable(true)
                .setNegativeButton("关闭", null)
                .show();
    }

    private void selectCategory(String cat) {
        if (cat == null || cat.equals(homeCategory)) return;
        homeCategory = cat;
        applyCategoryStyles();
        renderCatalog();
        if (homeCatalog != null) {
            if (Ui.animationsAllowed()) {
                homeCatalog.setAlpha(0.55f);
                homeCatalog.animate().alpha(1f).setDuration(160).start();
            } else {
                homeCatalog.setAlpha(1f);
            }
        }
    }

    private void applyCategoryStyles() {
        for (int i = 0; i < homeCategoryViews.size() && i < CATEGORIES.length; i++) {
            boolean selected = CATEGORIES[i].equals(homeCategory);
            TextView pill = homeCategoryViews.get(i);
            pill.setTextColor(selected ? 0xFFFFFFFF : Ui.C_DIM);
            pill.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            pill.setBackground(new GlassDrawable(this, 18f,
                    selected ? GlassDrawable.STYLE_PRIMARY : GlassDrawable.STYLE_CHIP, 1f));
            pill.setClipToOutline(true);
            pill.setSelected(selected);
        }
    }

    private boolean matchesTool(ToolItem it, String q) {
        if (q.length() == 0) return true;
        return it.title.toLowerCase(Locale.ROOT).contains(q)
                || toolTitle(it).toLowerCase(Locale.ROOT).contains(q)
                || it.desc.toLowerCase(Locale.ROOT).contains(q)
                || it.category.toLowerCase(Locale.ROOT).contains(q)
                || it.id.toLowerCase(Locale.ROOT).contains(q);
    }

    private void renderCatalog() {
        if (homeCatalog == null) return;
        homeCatalog.removeAllViews();
        homeMetricViews.clear();
        final String q = homeQuery == null ? "" : homeQuery.trim().toLowerCase(Locale.ROOT);
        boolean any = false;
        for (int c = 0; c < CATEGORIES.length; c++) {
            String cat = CATEGORIES[c];
            if (CAT_ALL.equals(cat)) continue;
            if (!CAT_ALL.equals(homeCategory) && !homeCategory.equals(cat)) continue;
            List<ToolItem> matched = new ArrayList<ToolItem>();
            for (int i = 0; i < homeTools.size(); i++) {
                ToolItem it = homeTools.get(i);
                if (!cat.equals(it.category)) continue;
                if (!matchesTool(it, q)) continue;
                matched.add(it);
            }
            if (matched.isEmpty()) continue;
            any = true;
            TextView header = Ui.tv(this, categoryLabel(cat) + " · " + matched.size(), 11.5f, Ui.C_DIM);
            header.setLetterSpacing(0.08f);
            homeCatalog.addView(header, Ui.mp(this, 16));
            for (int i = 0; i < matched.size(); i += 2) {
                LinearLayout row = Ui.row(this);
                row.setBaselineAligned(false);
                View left = buildToolCard(matched.get(i));
                row.addView(left, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (i + 1 < matched.size()) {
                    View right = buildToolCard(matched.get(i + 1));
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    rlp.leftMargin = Ui.dp(this, 12);
                    row.addView(right, rlp);
                } else {
                    View placeholder = new View(this);
                    LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, 1, 1f);
                    plp.leftMargin = Ui.dp(this, 12);
                    row.addView(placeholder, plp);
                }
                homeCatalog.addView(row, Ui.mp(this, 12));
            }
        }
        if (!any) {
            TextView empty = Ui.tv(this, q.length() > 0
                    ? "没有匹配的工具，试试“电池”“日志”或“屏幕”。"
                    : "该分类暂时没有工具。", 13, Ui.C_DIM);
            homeCatalog.addView(empty, Ui.mp(this, 18));
        }
    }

    private View buildToolCard(final ToolItem item) {
        final LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(new GlassDrawable(this, 22f, GlassDrawable.STYLE_CARD, 1f));
        card.setClipToOutline(true);
        card.setElevation(Ui.dp(this, 2));
        card.setPadding(Ui.dp(this, 12), Ui.dp(this, 11), Ui.dp(this, 12), Ui.dp(this, 10));
        card.setMinimumHeight(Ui.dp(this, 132));
        card.setClickable(true);
        card.setFocusable(true);
        Ui.attachPressSpring(card);

        LinearLayout top = Ui.row(this);
        top.addView(Ui.iconBadge(this, item.glyph, item.metricColor, 30f),
                new LinearLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30)));
        View spacer = new View(this);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        RiskTag.Tag tag = RiskTag.forTool(item.title);
        TextView risk = Ui.tv(this, riskLabel(tag), 9.5f, tag.color);
        risk.setSingleLine(true);
        top.addView(risk);
        card.addView(top);

        String displayTitle = toolTitle(item);
        TextView title = Ui.tv(this, displayTitle, 14f, Ui.C_TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(3);
        title.setMinLines(2);
        title.setEllipsize(null);
        card.addView(title, Ui.mp(this, 8));

        String metric = valueFor(item.metricKey);
        TextView metricView = Ui.tv(this, metric, 16.5f, item.metricColor);
        metricView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        metricView.setSingleLine(false);
        metricView.setMaxLines(2);
        metricView.setEllipsize(null);
        card.addView(metricView, Ui.mp(this, 5));
        registerMetricView(item.metricKey, metricView);

        String status = item.statusKey != null && item.statusKey.length() > 0
                ? valueFor(item.statusKey)
                : (item.staticStatus == null ? "" : item.staticStatus);
        status = statusLabel(status);
        LinearLayout bottom = Ui.row(this);
        TextView statusView = Ui.tv(this, status, 10.5f, Ui.C_DIM);
        statusView.setSingleLine(false);
        statusView.setMaxLines(3);
        statusView.setEllipsize(null);
        bottom.addView(statusView, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        registerMetricView(item.statusKey, statusView);
        TextView arrow = Ui.tv(this, "›", 19f, Ui.C_ACCENT);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.leftMargin = Ui.dp(this, 4);
        bottom.addView(arrow, alp);
        card.addView(bottom, Ui.mp(this, 5));

        card.setContentDescription(I18n.t(this, "打开", "Open ") + displayTitle + "，" + metric
                + (status.length() > 0 ? "，" + status : ""));
        card.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { item.action.run(); }
        });
        card.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                String m = valueFor(item.metricKey);
                String s = item.statusKey != null && item.statusKey.length() > 0
                        ? valueFor(item.statusKey)
                        : (item.staticStatus == null ? "" : item.staticStatus);
                String text = item.title + "\n当前：" + m + (s.length() > 0 ? " · " + s : "")
                        + "\n" + item.desc;
                copyToClipboard(item.title, text, "已复制：" + item.title);
                return true;
            }
        });
        return card;
    }

    private void registerMetricView(String key, TextView view) {
        if (key == null || key.length() == 0 || view == null) return;
        List<TextView> list = homeMetricViews.get(key);
        if (list == null) {
            list = new ArrayList<TextView>();
            homeMetricViews.put(key, list);
        }
        list.add(view);
    }

    // ------------------------------------------------------------ 实时微指标

    private void putMetric(String key, String value) {
        if (key == null) return;
        String v = value == null ? "" : value;
        homeMetricValues.put(key, v);
        List<TextView> views = homeMetricViews.get(key);
        if (views == null) return;
        for (int i = 0; i < views.size(); i++) {
            TextView tv = views.get(i);
            if (tv != null && !v.equals(String.valueOf(tv.getText()))) {
                tv.setText(v);
                Ui.flashValue(tv);
            }
        }
    }

    private String valueFor(String key) {
        if (key == null || key.length() == 0) return "";
        String v = homeMetricValues.get(key);
        if (v != null) return v;
        if ("screenHz".equals(key) || "screenRes".equals(key)) computeScreenMetrics();
        else if ("memAvail".equals(key) || "memStatus".equals(key)) computeMemoryMetrics();
        else if ("boot".equals(key)) computeBootMetric();
        else refreshLiveMetrics();
        v = homeMetricValues.get(key);
        return v == null ? "" : v;
    }

    private void refreshBatteryMetrics() {
        BatteryReader.State b = BatteryReader.read(getApplicationContext());
        putMetric("batteryPct", b.available ? b.pct + "%" : "不可用");
        putMetric("batteryStatus", batteryStateLine(b));
    }

    private String batteryStateLine(BatteryReader.State b) {
        StringBuilder sb = new StringBuilder();
        if (b.tempC >= 0f) sb.append(String.format(Locale.US, "%.1f°C", b.tempC));
        String st = b.status >= 0 ? BatteryReader.statusText(b.status) : "";
        if (st.length() > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(st);
        }
        return sb.length() == 0 ? "不可用" : sb.toString();
    }

    private void refreshLiveMetrics() {
        Context app = getApplicationContext();
        putMetric("session", sessionMetric(app));
        boolean phoenix = false;
        try { phoenix = PhoenixService.isEnabled(app); } catch (Throwable ignored) {}
        putMetric("phoenix", phoenix ? "已开启" : "未开启");
        putMetric("trigger", phoenix ? "守护中" : "未启用");
        putMetric("theme", themeMetric(app));
        putMetric("uptime", uptimeMetric());
        putMetric("logs", logsMetric(app));
        boolean ai = false;
        try { ai = AiSettings.isEnabled(app); } catch (Throwable ignored) {}
        putMetric("ai", ai ? "已开启" : "默认关闭");
    }

    private String sessionMetric(Context app) {
        try {
            if (!SessionTimer.isActive(app)) return "未启用";
            long left = SessionTimer.deadline(app) - System.currentTimeMillis();
            if (left <= 0L) return "即将清理";
            long minutes = (left + 59999L) / 60000L;
            return "剩 " + minutes + " 分";
        } catch (Throwable t) {
            return "不可用";
        }
    }

    private String themeMetric(Context app) {
        try {
            boolean oled = ThemeSettings.oled(app);
            boolean high = ThemeSettings.highContrast(app);
            if (oled && high) return "OLED+高对比";
            if (oled) return "OLED";
            if (high) return "高对比";
            return "默认";
        } catch (Throwable t) {
            return "不可用";
        }
    }

    private String uptimeMetric() {
        try {
            long sec = android.os.SystemClock.elapsedRealtime() / 1000L;
            long days = sec / 86400L;
            long hours = (sec % 86400L) / 3600L;
            long minutes = (sec % 3600L) / 60L;
            if (days > 0) return days + "天" + hours + "时";
            if (hours > 0) return hours + "时" + minutes + "分";
            return minutes + "分";
        } catch (Throwable t) {
            return "不可用";
        }
    }

    private String logsMetric(Context app) {
        try {
            int n = LogTools.list(app).size();
            return n == 0 ? "暂无" : n + " 份";
        } catch (Throwable t) {
            return "不可用";
        }
    }

    private void computeScreenMetrics() {
        String hz = "不可用";
        String res = "不可用";
        try {
            DisplayManager dm = (DisplayManager) getApplicationContext()
                    .getSystemService(Context.DISPLAY_SERVICE);
            Display d = dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
            if (d != null) {
                float rate = d.getRefreshRate();
                if (rate > 0f) hz = String.format(Locale.US, "%.0f Hz", rate);
                DisplayMetrics m = new DisplayMetrics();
                d.getRealMetrics(m);
                if (m.widthPixels > 0 && m.heightPixels > 0) {
                    res = m.widthPixels + "×" + m.heightPixels;
                }
            }
        } catch (Throwable ignored) {}
        putMetric("screenHz", hz);
        putMetric("screenRes", res);
    }

    private void computeMemoryMetrics() {
        String mem = "不可用";
        String store = "不可用";
        try {
            ActivityManager am = (ActivityManager) getApplicationContext()
                    .getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                if (mi.totalMem > 0) mem = DeviceTools.formatBytes(mi.availMem);
            }
        } catch (Throwable ignored) {}
        try {
            StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
            store = "存储 " + DeviceTools.formatBytes(fs.getAvailableBytes());
        } catch (Throwable ignored) {}
        putMetric("memAvail", mem);
        putMetric("memStatus", store);
    }

    private void computeBootMetric() {
        String v = "启动 0 次";
        try {
            List<ModuleSafety.BootRecord> all = BootHistory.load(getApplicationContext());
            v = "启动 " + all.size() + " 次";
        } catch (Throwable ignored) {}
        putMetric("boot", v);
    }

    private void startHomeTicker() {
        homeHandler.removeCallbacks(homeTick);
        if (!resumed || !homeReady || screen != SCREEN_HOME) return;
        homeHandler.postDelayed(homeTick, HOME_TICK_MS);
    }

    private void stopHomeTicker() {
        homeHandler.removeCallbacks(homeTick);
        detachBusMetrics();
    }

    /** 电池等高频硬件指标只通过 MetricBus 采样线程更新；页面离开时关闭订阅。 */
    private void attachBusMetrics() {
        detachBusMetrics();
        MetricBus.install(this);
        homeMetricTokens.add(MetricBus.subscribe(MetricBus.BATTERY_PCT, new MetricBus.Listener() {
            public void onMetric(String key, String value) {
                putMetric("batteryPct", value == null || value.length() == 0 ? "不可用" : value);
            }
        }));
        homeMetricTokens.add(MetricBus.subscribe(MetricBus.BATTERY_STATUS, new MetricBus.Listener() {
            public void onMetric(String key, String value) {
                putMetric("batteryStatus", value == null || value.length() == 0 ? "不可用" : value);
            }
        }));
    }

    private void detachBusMetrics() {
        for (MetricBus.Token t : homeMetricTokens) if (t != null) t.close();
        homeMetricTokens.clear();
    }

    private void registerBatteryReceiver() {
        if (batteryReceiverRegistered) return;
        try {
            getApplicationContext().registerReceiver(batteryReceiver,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            batteryReceiverRegistered = true;
        } catch (Throwable ignored) {}
    }

    private void unregisterBatteryReceiver() {
        if (!batteryReceiverRegistered) return;
        batteryReceiverRegistered = false;
        try { getApplicationContext().unregisterReceiver(batteryReceiver); } catch (Throwable ignored) {}
    }

    // ------------------------------------------------------------ 电池详情抽屉

    private void openBatteryDetail() {
        stopHomeTicker();
        final Context app = getApplicationContext();
        batterySnap = BatteryDetailHelper.read(app);
        batteryCells.clear();

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        LinearLayout top = Ui.row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        batteryRing = new RingGaugeView(this);
        top.addView(batteryRing, new LinearLayout.LayoutParams(Ui.dp(this, 112), Ui.dp(this, 112)));
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rlp.leftMargin = Ui.dp(this, 14);
        top.addView(right, rlp);
        batteryPctBig = Ui.tv(this, "—", 31, Ui.C_TEXT);
        batteryPctBig.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        right.addView(batteryPctBig);
        batteryChargeBig = Ui.tv(this, "充电状态不可用", 17, Ui.C_DIM);
        batteryChargeBig.setTypeface(Typeface.DEFAULT_BOLD);
        right.addView(batteryChargeBig, Ui.mp(this, 2));
        batteryPowerBig = Ui.tv(this, "—", 24, Ui.C_CYAN);
        batteryPowerBig.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        right.addView(batteryPowerBig, Ui.mp(this, 4));
        TextView powerNote = Ui.tv(this, "电池端功率 = |电压×电流| 粗算，非 SoC 功耗", 10.5f, Ui.C_DIM);
        right.addView(powerNote, Ui.mp(this, 1));
        box.addView(top);

        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        addBatteryRow(grid, batteryCell("电压", "voltage"), batteryCell("电池温度", "temp"));
        addBatteryRow(grid, batteryCell("健康度", "health"), batteryCell("循环次数", "cycles"));
        addBatteryRow(grid, batteryCell("瞬时电流", "current"), batteryCell("充电计数器", "charge"));
        addBatteryRow(grid, batteryCell("电池技术", "tech"), batteryCell("外接电源", "plugged"));
        box.addView(grid, Ui.mp(this, 12));

        batteryRawToggle = Ui.tv(this, "查看原始数据  ▾", 13, Ui.C_ACCENT);
        batteryRawToggle.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 8));
        batteryRawToggle.setClickable(true);
        batteryRawToggle.setFocusable(true);
        Ui.attachPressSpring(batteryRawToggle);
        batteryRawBox = new LinearLayout(this);
        batteryRawBox.setOrientation(LinearLayout.VERTICAL);
        batteryRawBox.setBackground(Ui.round(0x66000000, 14, 1, Ui.C_LINE, this));
        batteryRawBox.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        batteryRawText = Ui.tv(this, "", 11, Ui.C_DIM);
        batteryRawText.setTypeface(Typeface.MONOSPACE);
        batteryRawText.setTextIsSelectable(true);
        batteryRawBox.addView(batteryRawText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(batteryRawToggle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(batteryRawBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        applyBatteryRawState();
        batteryRawToggle.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                batteryRawExpanded = !batteryRawExpanded;
                applyBatteryRawState();
            }
        });

        applyBatterySnapshot(batterySnap);

        batterySheet = null;
        new GlassSheet.Builder(this)
                .setTitle("电池信息")
                .setIconGlyph("⚡")
                .setView(box)
                .setCopyable(false)
                .setPositiveButton("复制全部", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) { copyBatteryAll(); }
                })
                .setNegativeButton("关闭", null)
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    public void onDismiss(DialogInterface dialog) {
                        stopBatterySheetTicker();
                        batterySheet = null;
                        if (resumed && screen == SCREEN_HOME && homeReady) {
                            attachBusMetrics();
                            refreshLiveMetrics();
                            startHomeTicker();
                        }
                    }
                })
                .setOnShowListener(new DialogInterface.OnShowListener() {
                    public void onShow(DialogInterface dialog) {
                        if (dialog instanceof GlassSheet) {
                            batterySheet = (GlassSheet) dialog;
                            if (resumed) startBatterySheetTicker();
                        }
                    }
                })
                .show();
    }

    private LinearLayout batteryCell(String label, String key) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setBackground(new GlassDrawable(this, 16f, GlassDrawable.STYLE_CHIP, 1f));
        cell.setClipToOutline(true);
        cell.setPadding(Ui.dp(this, 11), Ui.dp(this, 9), Ui.dp(this, 11), Ui.dp(this, 9));
        cell.setMinimumHeight(Ui.dp(this, 58));
        TextView lab = Ui.tv(this, label, 10.5f, Ui.C_DIM);
        lab.setLetterSpacing(0.06f);
        cell.addView(lab);
        TextView val = Ui.tv(this, "—", 14, Ui.C_TEXT);
        val.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        val.setSingleLine(true);
        val.setEllipsize(TextUtils.TruncateAt.END);
        cell.addView(val, Ui.mp(this, 2));
        batteryCells.put(key, val);
        return cell;
    }

    private void addBatteryRow(LinearLayout grid, View left, View right) {
        LinearLayout row = Ui.row(this);
        row.setBaselineAligned(false);
        row.addView(left, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rlp.leftMargin = Ui.dp(this, 10);
        row.addView(right, rlp);
        grid.addView(row, Ui.mp(this, 10));
    }

    private void applyBatteryRawState() {
        if (batteryRawBox == null || batteryRawToggle == null) return;
        batteryRawBox.setVisibility(batteryRawExpanded ? View.VISIBLE : View.GONE);
        batteryRawToggle.setText(batteryRawExpanded ? "收起原始数据  ▴" : "查看原始数据  ▾");
        batteryRawToggle.setContentDescription(batteryRawExpanded ? "收起原始数据" : "展开原始数据");
    }

    private void applyBatterySnapshot(BatteryDetailHelper.Snapshot s) {
        if (s == null) return;
        if (batteryRing != null) {
            if (s.pct >= 0) {
                batteryRing.setPercent(s.pct);
                batteryRing.setSuffix("%");
                batteryRing.setLabel("电量");
                batteryRing.setAlpha(1f);
            } else {
                batteryRing.setPercent(0);
                batteryRing.setSuffix("");
                batteryRing.setLabel("电量不可用");
                batteryRing.setAlpha(0.35f);
            }
        }
        if (batteryPctBig != null) {
            batteryPctBig.setText(s.pct >= 0 ? s.pct + "%" : "—");
        }
        if (batteryChargeBig != null) {
            if (s.status >= 0) {
                batteryChargeBig.setText(BatteryReader.statusText(s.status));
                if (s.status == BatteryManager.BATTERY_STATUS_CHARGING) {
                    batteryChargeBig.setTextColor(Ui.C_OK);
                } else if (s.status == BatteryManager.BATTERY_STATUS_FULL) {
                    batteryChargeBig.setTextColor(Ui.C_CYAN);
                } else {
                    batteryChargeBig.setTextColor(Ui.C_TEXT);
                }
            } else {
                batteryChargeBig.setText("充电状态不可用");
                batteryChargeBig.setTextColor(Ui.C_DIM);
            }
        }
        if (batteryPowerBig != null) {
            batteryPowerBig.setText(s.powerW >= 0f
                    ? String.format(Locale.US, "%.2f W", s.powerW) : "不可用");
        }
        setBatteryCell("voltage", BatteryDetailHelper.voltageText(s));
        setBatteryCell("temp", BatteryDetailHelper.tempText(s));
        setBatteryCell("health", BatteryDetailHelper.healthText(s));
        setBatteryCell("cycles", BatteryDetailHelper.cycleText(s));
        setBatteryCell("current", BatteryDetailHelper.currentText(s));
        setBatteryCell("charge", BatteryDetailHelper.chargeCounterText(s));
        setBatteryCell("tech", BatteryDetailHelper.technologyText(s));
        setBatteryCell("plugged", BatteryDetailHelper.pluggedText(s));
        if (batteryRawText != null) {
            batteryRawText.setText(BatteryDetailHelper.rawText(s));
        }
    }

    private void setBatteryCell(String key, String value) {
        TextView tv = batteryCells.get(key);
        if (tv == null) return;
        String v = value == null ? "不可用" : value;
        if (!v.equals(String.valueOf(tv.getText()))) {
            tv.setText(v);
            Ui.flashValue(tv);
        }
    }

    private void refreshBatterySheet() {
        if (!resumed) return;
        if (batterySheet == null || !batterySheet.isShowing()) return;
        BatteryDetailHelper.Snapshot s = BatteryDetailHelper.read(getApplicationContext());
        batterySnap = s;
        applyBatterySnapshot(s);
    }

    private void startBatterySheetTicker() {
        if (batterySheetHandler == null) batterySheetHandler = new Handler(Looper.getMainLooper());
        if (batterySheetTick == null) {
            batterySheetTick = new Runnable() {
                public void run() {
                    if (!resumed || batterySheet == null || !batterySheet.isShowing()) return;
                    refreshBatterySheet();
                    batterySheetHandler.postDelayed(this, BATTERY_TICK_MS);
                }
            };
        }
        batterySheetHandler.removeCallbacks(batterySheetTick);
        batterySheetHandler.postDelayed(batterySheetTick, BATTERY_TICK_MS);
    }

    private void stopBatterySheetTicker() {
        if (batterySheetHandler != null && batterySheetTick != null) {
            batterySheetHandler.removeCallbacks(batterySheetTick);
        }
    }

    private void copyBatteryAll() {
        BatteryDetailHelper.Snapshot s = batterySnap;
        if (s == null) s = BatteryDetailHelper.read(getApplicationContext());
        copyToClipboard("电池信息", BatteryDetailHelper.formatAll(s), "已复制电池信息");
    }

    private void copyToClipboard(String label, String text, String toast) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) {
                Ui.toast(this, "复制失败");
                return;
            }
            cm.setPrimaryClip(ClipData.newPlainText(label, text == null ? "" : text));
            Ui.toast(this, toast);
        } catch (Throwable e) {
            Ui.toast(this, "复制失败");
        }
    }

    private void showAppManager() {
        stopHomeTicker();
        screen = SCREEN_APPS;
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, "‹ 返回工具箱", 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showHome(); }
        });
        page.addView(back);
        page.addView(Ui.title(this, "应用管理"));
        page.addView(Ui.dim(this, "系统应用/用户应用清单来自本机 PackageManager；点击打开系统应用详情。"), Ui.mp(this, 2));
        appSearch = Ui.edit(this, "搜索应用名或包名", false);
        page.addView(appSearch, Ui.mp(this, 8));
        appSystemOnly = Ui.check(this, "只显示系统/预装应用");
        page.addView(appSystemOnly, Ui.mp(this, 4));
        appStatus = Ui.tv(this, "正在读取应用列表…", 12, Ui.C_DIM);
        page.addView(appStatus, Ui.mp(this, 4));
        ListView lv = new ListView(this);
        lv.setBackgroundColor(0x00000000);
        lv.setDivider(null);
        lv.setDividerHeight(Ui.dp(this, 2));
        appAdapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, appLabels) {
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView t = (TextView) super.getView(position, convertView, parent);
                t.setTextColor(Ui.C_TEXT);
                t.setTextSize(14);
                t.setPadding(Ui.dp(ToolboxActivity.this, 4), Ui.dp(ToolboxActivity.this, 9),
                        Ui.dp(ToolboxActivity.this, 4), Ui.dp(ToolboxActivity.this, 9));
                return t;
            }
        };
        lv.setAdapter(appAdapter);
        lv.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            public void onItemClick(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                if (pos < 0 || pos >= appShown.size()) return;
                AppInventory.AppInfo info = appShown.get(pos);
                Intent intent = AppInventory.detailsIntent(ToolboxActivity.this, info.packageName);
                if (intent == null) {
                    Ui.toast(ToolboxActivity.this, "无法打开应用详情：" + info.packageName);
                    return;
                }
                try {
                    startActivity(intent);
                } catch (Throwable e) {
                    Ui.toast(ToolboxActivity.this, "无法打开应用详情");
                }
            }
        });
        lv.setOnItemLongClickListener(new android.widget.AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                if (pos < 0 || pos >= appShown.size()) return false;
                AppInventory.AppInfo info = appShown.get(pos);
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("package", info.packageName));
                    Ui.toast(ToolboxActivity.this, "已复制包名：" + info.packageName);
                } catch (Throwable e) {
                    Ui.toast(ToolboxActivity.this, "复制失败");
                }
                return true;
            }
        });
        page.addView(lv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(Ui.backgroundWrapStatic(this, page));
        if (appSearch != null) {
            appSearch.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                public void onTextChanged(CharSequence s, int start, int before, int count) {}
                public void afterTextChanged(Editable s) { filterApps(); }
            });
        }
        if (appSystemOnly != null) {
            appSystemOnly.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                    filterApps();
                }
            });
        }
        new Thread(new Runnable() {
            public void run() {
                final AppInventory.Listing listing = AppInventory.listDetailed(ToolboxActivity.this, AppInventory.FILTER_ALL);
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (isFinishing() || isDestroyed() || screen != SCREEN_APPS) return;
                        appAll.clear();
                        if (listing != null && listing.apps != null) appAll.addAll(listing.apps);
                        if (listing != null && listing.error != null) {
                            appStatus.setText("读取失败：" + listing.error);
                        } else {
                            appStatus.setText("共 " + appAll.size() + " 个应用"
                                    + (listing != null && listing.skipped != null && listing.skipped.size() > 0
                                    ? "（" + listing.skipped.size() + " 个读取失败）" : ""));
                        }
                        filterApps();
                    }
                });
            }
        }, "toolbox-apps").start();
    }

    private void filterApps() {
        if (appAdapter == null) return;
        String q = appSearch == null ? "" : appSearch.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
        boolean systemOnly = appSystemOnly != null && appSystemOnly.isChecked();
        appShown.clear();
        appLabels.clear();
        for (int i = 0; i < appAll.size(); i++) {
            AppInventory.AppInfo a = appAll.get(i);
            if (systemOnly && !a.system) continue;
            if (q.length() > 0) {
                String hay = (a.label + " " + a.packageName).toLowerCase(java.util.Locale.ROOT);
                if (!hay.contains(q)) continue;
            }
            appShown.add(a);
            appLabels.add(a.label + "\n" + a.packageName + " · " + a.versionText());
        }
        appAdapter.notifyDataSetChanged();
        if (appStatus != null && !appAll.isEmpty()) {
            appStatus.setText("显示 " + appShown.size() + " / 共 " + appAll.size() + " 个应用");
        }
    }

    private void pickApk() {
        if (apkPreparing) return;
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                    "application/vnd.android.package-archive", "application/octet-stream", "*/*"});
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, REQ_PICK_APK);
        } catch (Throwable e) {
            showTextResult("APK 安装助手", "无法打开文件选择器：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    private void installApkAsync(final Uri uri) {
        if (uri == null) return;
        if (apkPreparing) {
            Ui.toast(this, "正在准备安装，请稍候");
            return;
        }
        apkPreparing = true;
        final GlassLoading loading = GlassLoading.show(this, "正在读取并准备安装所选 APK…");
        ApkInstallHelper.installFromUriAsync(this, uri, new ApkInstallHelper.ResultCallback() {
            public void onResult(final ApkInstallHelper.Result r) {
                runOnUiThread(new Runnable() {
                    public void run() {
                        apkPreparing = false;
                        loading.dismiss();
                        if (isFinishing() || isDestroyed() || r == null) return;
                        if (r.isNeedPermission()) {
                            Intent settingsIntent = r.settingsIntent;
                            if (settingsIntent == null) settingsIntent = ApkInstallHelper.buildInstallPermissionIntent(ToolboxActivity.this);
                            if (settingsIntent == null) {
                                showTextResult("APK 安装助手", "需要在系统设置中允许本应用安装未知应用，但找不到对应设置页。");
                                return;
                            }
                            pendingApkUri = uri;
                            try {
                                startActivityForResult(settingsIntent, ApkInstallHelper.REQUEST_INSTALL_PERMISSION);
                            } catch (Throwable e) {
                                pendingApkUri = null;
                                showTextResult("APK 安装助手", "无法打开“安装未知应用”设置页。");
                            }
                        } else if (r.isError()) {
                            showTextResult("APK 安装助手", r.message);
                        } else if (r.isStarted()) {
                            Ui.toast(ToolboxActivity.this, r.message);
                        }
                    }
                });
            }
        });
    }

    private void captureLog() {
        final GlassLoading loading = GlassLoading.show(this, "正在通过 Shizuku/Root 抓取系统日志…");
        new Thread(new Runnable() {
            public void run() {
                final LogTools.CaptureResult result = LogTools.capture(ToolboxActivity.this);
                runOnUiThread(new Runnable() {
                    public void run() {
                        loading.dismiss();
                        if (isFinishing() || isDestroyed()) return;
                        if (result == null) {
                            showTextResult("系统日志", "抓取失败：没有返回结果");
                        } else if (!result.ok) {
                            showTextResult("系统日志", "抓取失败：" + result.error);
                        } else {
                            String body = result.content;
                            if (body.length() > 60000) body = body.substring(0, 60000) + "\n…（仅显示前 60000 字，完整内容已保存）";
                            body += "\n\n已保存：" + (result.file == null ? "（未知）" : result.file.getAbsolutePath())
                                    + "\n行数：" + result.lines + "，约 " + result.bytes + " 字节"
                                    + (result.truncated ? "（已截断）" : "");
                            showTextResult("系统日志", body);
                        }
                        if (screen == SCREEN_LOGS) loadLogEntries();
                    }
                });
            }
        }, "toolbox-logcat").start();
    }

    private void showDiagnosticsSummary() {
        final GlassLoading loading = GlassLoading.show(this, "正在汇总本机诊断信息…");
        new Thread(new Runnable() {
            public void run() {
                final List<String> lines = DiagnosticsSummary.collect(ToolboxActivity.this);
                runOnUiThread(new Runnable() {
                    public void run() {
                        loading.dismiss();
                        if (isFinishing() || isDestroyed()) return;
                        DataSheet.show(ToolboxActivity.this, "诊断摘要",
                                PrivacyRedact.redact(joinLines(lines)));
                    }
                });
            }
        }, "toolbox-diagnostics").start();
    }

    private void showLogManager() {
        stopHomeTicker();
        screen = SCREEN_LOGS;
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, "‹ 返回工具箱", 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showHome(); }
        });
        page.addView(back);
        page.addView(Ui.title(this, "日志文件"));
        page.addView(Ui.dim(this, "仅列出本应用私有目录 toolbox-logs 内且由本工具生成的日志；不会上传。"), Ui.mp(this, 2));
        LinearLayout row = Ui.row(this);
        Button cap = Ui.button(this, "抓取新日志（Root/Shizuku）", true);
        cap.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { captureLog(); }
        });
        Button clear = Ui.button(this, "清空", false);
        clear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmClearLogs(); }
        });
        row.addView(cap, Ui.wp(this, 1f, 0));
        row.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        row.addView(clear, Ui.wp(this, 0.35f, 0));
        page.addView(row, Ui.btnLp(this, 8));
        logStatus = Ui.tv(this, "正在读取日志记录…", 12, Ui.C_DIM);
        page.addView(logStatus, Ui.mp(this, 6));
        logList = new ListView(this);
        logList.setBackgroundColor(0x00000000);
        logList.setDivider(null);
        logList.setDividerHeight(Ui.dp(this, 2));
        logAdapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, logLabels) {
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView t = (TextView) super.getView(position, convertView, parent);
                t.setTextColor(Ui.C_TEXT);
                t.setTextSize(13);
                t.setPadding(Ui.dp(ToolboxActivity.this, 4), Ui.dp(ToolboxActivity.this, 9),
                        Ui.dp(ToolboxActivity.this, 4), Ui.dp(ToolboxActivity.this, 9));
                return t;
            }
        };
        logList.setAdapter(logAdapter);
        logList.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            public void onItemClick(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                if (pos < 0 || pos >= logEntries.size()) return;
                LogTools.LogEntry e = logEntries.get(pos);
                String txt = LogTools.read(e.file);
                if (txt == null) {
                    showTextResult("日志读取失败", "无法读取或日志文件过大（>2MB）。");
                } else {
                    showTextResult(e.name, txt);
                }
            }
        });
        logList.setOnItemLongClickListener(new android.widget.AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                if (pos < 0 || pos >= logEntries.size()) return false;
                confirmDeleteLog(logEntries.get(pos));
                return true;
            }
        });
        page.addView(logList, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(Ui.backgroundWrapStatic(this, page));
        loadLogEntries();
    }

    private void loadLogEntries() {
        logEntries.clear();
        logLabels.clear();
        try { logEntries.addAll(LogTools.list(this)); } catch (Throwable ignored) {}
        for (int i = 0; i < logEntries.size(); i++) logLabels.add(logEntries.get(i).describe());
        if (logAdapter != null) logAdapter.notifyDataSetChanged();
        if (logStatus != null) {
            logStatus.setText(logEntries.size() == 0 ? "还没有抓取过日志。" : "共 " + logEntries.size() + " 份日志");
        }
    }

    private void confirmDeleteLog(final LogTools.LogEntry entry) {
        if (entry == null) return;
        new GlassSheet.Builder(this)
                .setTitle("删除这份日志？")
                .setMessage(entry.name + "\n" + entry.sizeText)
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        boolean ok = LogTools.delete(entry.file);
                        Ui.toast(ToolboxActivity.this, ok ? "已删除" : "删除失败");
                        loadLogEntries();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmClearLogs() {
        if (logEntries.isEmpty()) {
            Ui.toast(this, "没有日志文件");
            return;
        }
        new GlassSheet.Builder(this)
                .setTitle("清空全部日志？")
                .setMessage("只删除 toolbox-logs 内本工具生成的日志文件；其他文件不受影响。")
                .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        boolean ok = LogTools.clear(ToolboxActivity.this);
                        Ui.toast(ToolboxActivity.this, ok ? "已清空" : "部分删除失败");
                        loadLogEntries();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private interface Loader {
        List<String> load() throws Exception;
    }

    // ---------------------------------------------------------------- CPU / GPU 调频

    private void showTerminal() {
        stopHomeTicker();
        screen = SCREEN_TERMINAL;
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showHome(); }
        });
        page.addView(back);
        page.addView(Ui.dim(this, "提权tools · 0.35.2"));
        page.addView(Ui.title(this, "终端"));
        page.addView(Ui.dim(this, "命令由本机执行；ADB 走 Shizuku（uid 2000），Root 走 su（uid 0）。每条命令独立 shell，输出仅留在本页，不会上传或写日志。"), Ui.mp(this, 2));

        LinearLayout modes = Ui.row(this);
        terminalAdbBtn = Ui.button(this, "ADB (uid 2000)", false);
        terminalRootBtn = Ui.button(this, "Root (临时优先)", false);
        terminalAdbBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { switchTerminalMode(0); }
        });
        terminalRootBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { switchTerminalMode(1); }
        });
        LinearLayout.LayoutParams adbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        adbLp.rightMargin = Ui.dp(this, 8);
        modes.addView(terminalAdbBtn, adbLp);
        modes.addView(terminalRootBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        page.addView(modes, Ui.mp(this, 12));

        LinearLayout scriptRow = Ui.row(this);
        terminalScriptBtn = Ui.button(this, "脚本模板 / 自定义", false);
        terminalScriptBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showScriptLibrary(); }
        });
        terminalRecordBtn = Ui.button(this, "开始录制", false);
        terminalRecordBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleRecording(); }
        });
        scriptRow.addView(terminalScriptBtn, Ui.wp(this, 1f, 0));
        scriptRow.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        scriptRow.addView(terminalRecordBtn, Ui.wp(this, 1f, 0));
        page.addView(scriptRow, Ui.mp(this, 6));

        terminalStatus = Ui.dim(this, "");
        page.addView(terminalStatus, Ui.mp(this, 6));

        LinearLayout quick = Ui.row(this);
        addTerminalQuick(quick, "id", "id");
        addTerminalQuick(quick, "内核", "uname -a");
        addTerminalQuick(quick, "包列表", "pm list packages -3");
        page.addView(quick, Ui.mp(this, 6));

        terminalScroll = new ScrollView(this);
        terminalScroll.setFillViewport(true);
        terminalScroll.setBackground(Ui.round(0xCC05080D, 20, 1, Ui.C_LINE, this));
        terminalScroll.setClipToOutline(true);
        terminalScroll.setVerticalScrollBarEnabled(true);
        terminalOutput = Ui.textView(this);
        terminalOutput.setTypeface(Typeface.MONOSPACE);
        terminalOutput.setTextSize(12.5f);
        terminalOutput.setTextColor(0xFFDCE7FF);
        terminalOutput.setTextIsSelectable(true);
        terminalOutput.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
        terminalScroll.addView(terminalOutput, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.topMargin = Ui.dp(this, 8);
        page.addView(terminalScroll, scrollLp);

        LinearLayout inputRow = Ui.row(this);
        terminalInput = Ui.edit(this, "输入命令，回车执行", false);
        terminalInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        terminalInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        terminalInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEND
                        || (event != null && event.getAction() == KeyEvent.ACTION_DOWN && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                    runTerminalCommand();
                    return true;
                }
                return false;
            }
        });
        terminalRunBtn = Ui.button(this, "执行", true);
        terminalRunBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { runTerminalCommand(); }
        });
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        inputLp.rightMargin = Ui.dp(this, 8);
        inputRow.addView(terminalInput, inputLp);
        inputRow.addView(terminalRunBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(inputRow, Ui.mp(this, 10));

        LinearLayout bottomRow = Ui.row(this);
        terminalHistoryBtn = Ui.button(this, "历史 ↑", false);
        terminalClearBtn = Ui.button(this, "清屏", false);
        Button terminalCopyBtn = Ui.button(this, "复制输出", false);
        terminalCopyBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (terminalBuffer.length() == 0) {
                    Ui.toast(ToolboxActivity.this, "暂无输出");
                    return;
                }
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("terminal", terminalBuffer.toString()));
                    Ui.toast(ToolboxActivity.this, "终端输出已复制");
                } catch (Throwable e) {
                    Ui.toast(ToolboxActivity.this, "复制失败");
                }
            }
        });
        terminalHistoryBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!terminalBusy && !terminalHistory.isEmpty()) {
                    String last = terminalHistory.get(terminalHistory.size() - 1);
                    terminalInput.setText(last);
                    terminalInput.setSelection(last.length());
                }
            }
        });
        terminalClearBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (terminalBusy) return;
                terminalBuffer.setLength(0);
                if (terminalOutput != null) terminalOutput.setText("");
            }
        });
        LinearLayout.LayoutParams histLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        histLp.rightMargin = Ui.dp(this, 8);
        bottomRow.addView(terminalHistoryBtn, histLp);
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clearLp.rightMargin = Ui.dp(this, 8);
        bottomRow.addView(terminalClearBtn, clearLp);
        bottomRow.addView(terminalCopyBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        page.addView(bottomRow, Ui.mp(this, 8));

        setContentView(Ui.backgroundWrap(this, page));
        if (terminalBuffer.length() == 0) {
            appendTerminal("提权tools 终端\nRoot 模式（默认）：临时 Root 优先，Shizuku shell su / 直接 su\nADB 模式：Shizuku shell（uid 2000）\n每条命令独立执行；输出只保存在本页，不会上传或写日志。\n联网下载、安装权限、改系统设置等高风险命令会二次确认。\n\n");
        } else if (terminalOutput != null) {
            terminalOutput.setText(terminalBuffer);
            scrollTerminalToBottom();
        }
        applyTerminalModeUi();
        setTerminalBusy(terminalBusy);
        updateRecordingButton();
    }

    private void addTerminalQuick(LinearLayout row, String label, final String command) {
        Button b = Ui.smallCapsule(this, label);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (terminalInput == null || terminalBusy) return;
                terminalInput.setText(command);
                runTerminalCommand();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (row.getChildCount() > 0) lp.leftMargin = Ui.dp(this, 8);
        row.addView(b, lp);
    }

    private void switchTerminalMode(int mode) {
        if (terminalBusy || mode == terminalMode) return;
        if (terminalRecordingOn) {
            Ui.toast(this, "录制中不能切换模式；请先停止并保存录制");
            return;
        }
        terminalMode = mode;
        applyTerminalModeUi();
        appendTerminal("\n── 已切换到 " + (mode == 0 ? "ADB (Shizuku)" : "Root (su)") + " ──\n");
    }

    private void applyTerminalModeUi() {
        if (terminalAdbBtn == null || terminalRootBtn == null) return;
        terminalAdbBtn.setBackground(new GlassDrawable(this, 26f,
                terminalMode == 0 ? GlassDrawable.STYLE_PRIMARY : GlassDrawable.STYLE_CARD, 1f));
        terminalRootBtn.setBackground(new GlassDrawable(this, 26f,
                terminalMode == 1 ? GlassDrawable.STYLE_PRIMARY : GlassDrawable.STYLE_CARD, 1f));
        if (terminalStatus != null) {
            terminalStatus.setText(terminalMode == 0
                    ? "当前：ADB · uid 2000（Shizuku shell）"
                    : "当前：Root · 临时 Root 优先（Shizuku shell su / 直接 su）");
        }
    }

    private void setTerminalBusy(boolean busy) {
        terminalBusy = busy;
        Ui.setEnabled(terminalRunBtn, !busy);
        Ui.setEnabled(terminalAdbBtn, !busy);
        Ui.setEnabled(terminalRootBtn, !busy);
        Ui.setEnabled(terminalClearBtn, !busy);
        Ui.setEnabled(terminalHistoryBtn, !busy);
        Ui.setEnabled(terminalRecordBtn, !busy);
        Ui.setEnabled(terminalScriptBtn, !busy);
        if (terminalInput != null) {
            terminalInput.setEnabled(!busy);
            terminalInput.setAlpha(busy ? 0.55f : 1f);
        }
    }

    private void appendTerminal(String s) {
        if (s == null) s = "";
        terminalBuffer.append(s);
        if (terminalBuffer.length() > 180000) {
            int cut = terminalBuffer.indexOf("\n", Math.max(0, terminalBuffer.length() - 150000));
            if (cut < 0) cut = terminalBuffer.length() - 150000;
            terminalBuffer.delete(0, cut + 1);
        }
        if (terminalOutput != null) {
            terminalOutput.setText(terminalBuffer);
            scrollTerminalToBottom();
        }
    }

    private void scrollTerminalToBottom() {
        if (terminalScroll == null) return;
        terminalScroll.post(new Runnable() {
            public void run() {
                try { terminalScroll.fullScroll(View.FOCUS_DOWN); } catch (Throwable ignored) {}
            }
        });
    }

    private void runTerminalCommand() {
        if (terminalBusy || terminalInput == null) return;
        final String cmd = terminalInput.getText().toString().trim();
        if (cmd.length() == 0) return;
        final String risks = TerminalGuard.risksFor(cmd);
        if (risks.length() > 0) {
            String shown = cmd.length() > 700 ? cmd.substring(0, 700) + "…" : cmd;
            SlideConfirmDialog.show(this, "高风险命令确认",
                    "命令：\n" + shown + "\n\n检测到：\n" + risks
                            + "\n\n命令会以当前 Root/ADB 权限执行，可能下载或安装程序、修改系统。",
                    "向右滑动仍要执行",
                    new Runnable() {
                        public void run() { executeTerminalCommand(cmd); }
                    });
            return;
        }
        executeTerminalCommand(cmd);
    }

    private void executeTerminalCommand(final String cmd) {
        if (terminalBusy || terminalInput == null) return;
        terminalInput.setText("");
        if (terminalHistory.isEmpty() || !terminalHistory.get(terminalHistory.size() - 1).equals(cmd)) {
            terminalHistory.add(cmd);
            while (terminalHistory.size() > 50) terminalHistory.remove(0);
        }
        final int mode = terminalMode;
        if (terminalRecordingOn && terminalRecordingMode == mode) {
            terminalRecording.append(cmd).append('\n');
            updateRecordingButton();
        }
        SecurityLog.add(this, "terminal", (mode == 0 ? "ADB " : "ROOT ") + cmd);
        appendTerminal((mode == 0 ? "[ADB] $ " : "[ROOT] # ") + cmd + "\n");
        setTerminalBusy(true);
        new Thread(new Runnable() {
            public void run() {
                final RootBridge.CmdResult r;
                try {
                    r = mode == 0
                            ? ShizukuBridge.runShellScriptResult(cmd, 30000)
                            : RootBridge.runRootTerminal(cmd, 30000);
                } catch (Throwable e) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            setTerminalBusy(false);
                            appendTerminal("执行异常: " + e.getClass().getSimpleName() + "\n\n");
                        }
                    });
                    return;
                }
                runOnUiThread(new Runnable() {
                    public void run() {
                        setTerminalBusy(false);
                        if (r == null) {
                            appendTerminal(mode == 0
                                    ? "执行失败：Shizuku 不可用或未授权（请先确认 Shizuku 已运行并授权）。\n\n"
                                    : "执行失败：没有可用的 Root 通道（请确认 su 已授权）。\n\n");
                            return;
                        }
                        String out = r.out == null ? "" : r.out;
                        if (out.length() > 0) appendTerminal(out);
                        if (out.length() == 0 || !out.endsWith("\n")) appendTerminal("\n");
                        appendTerminal("[退出码: " + r.code + (r.timedOut ? " · 超时" : "") + "]\n\n");
                    }
                });
            }
        }).start();
    }

    private void toggleRecording() {
        if (terminalBusy) return;
        if (terminalRecordingOn) stopRecording(false);
        else startRecording();
    }

    private void startRecording() {
        terminalRecordingOn = true;
        terminalRecordingMode = terminalMode;
        terminalRecording.setLength(0);
        updateRecordingButton();
        Ui.toast(this, "开始录制：之后执行的命令会按当前模式保存到脚本库");
    }

    private void stopRecording(boolean quiet) {
        if (!terminalRecordingOn) {
            updateRecordingButton();
            return;
        }
        terminalRecordingOn = false;
        String body = terminalRecording.toString().trim();
        terminalRecording.setLength(0);
        updateRecordingButton();
        if (body.length() == 0) {
            if (!quiet) Ui.toast(this, "录制为空，未保存");
            return;
        }
        String name = "录制 " + new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
                .format(new Date());
        boolean ok = ScriptLibrary.saveCustom(this, name, body,
                terminalRecordingMode == 0 ? 0 : 1);
        if (!quiet || !ok) {
            Ui.toast(this, ok ? "录制已保存到脚本库" : "录制保存失败（脚本库已满或为空）");
        }
    }

    private void updateRecordingButton() {
        if (terminalRecordBtn == null) return;
        if (!terminalRecordingOn) {
            terminalRecordBtn.setText("开始录制");
            return;
        }
        int n = terminalRecording.toString().split("\\n", -1).length;
        if (terminalRecording.length() == 0) n = 0;
        terminalRecordBtn.setText("停止并保存 (" + n + ")");
    }

    private void showScriptLibrary() {
        if (terminalBusy) return;
        if (terminalRecordingOn) {
            Ui.toast(this, "请先停止并保存录制，再运行脚本");
            return;
        }
        final List<ScriptLibrary.Script> all = new ArrayList<ScriptLibrary.Script>();
        all.addAll(ScriptLibrary.templates());
        all.addAll(ScriptLibrary.custom(this));
        String[] labels = new String[all.size() + 2];
        labels[0] = "＋ 新建自定义脚本…";
        labels[1] = "管理自定义脚本（删除）…";
        for (int i = 0; i < all.size(); i++) {
            ScriptLibrary.Script s = all.get(i);
            labels[i + 2] = s.name + (s.custom ? " · 自定义" : " · 模板");
        }
        new GlassSheet.Builder(this)
                .setTitle("脚本库（选中后需确认）")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) showNewScriptDialog();
                        else if (which == 1) showManageScripts();
                        else confirmScript(all.get(which - 2));
                    }
                }).show();
    }

    private void showManageScripts() {
        final List<ScriptLibrary.Script> custom = ScriptLibrary.custom(this);
        if (custom.isEmpty()) {
            Ui.toast(this, "还没有自定义脚本");
            return;
        }
        String[] labels = new String[custom.size()];
        for (int i = 0; i < custom.size(); i++) {
            labels[i] = custom.get(i).name;
        }
        new GlassSheet.Builder(this)
                .setTitle("删除自定义脚本（不影响系统文件）")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        confirmDeleteScript(custom.get(which));
                    }
                }).show();
    }

    private void showNewScriptDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 18);
        box.setPadding(pad, Ui.dp(this, 8), pad, 0);
        final EditText nameEdit = Ui.edit(this, "脚本名（可选）", false);
        nameEdit.setTextSize(13f);
        final EditText bodyEdit = Ui.edit(this, "每行一条命令；会按所选模式执行", true);
        bodyEdit.setTextSize(13f);
        bodyEdit.setMinLines(4);
        final CheckBox rootMode = Ui.check(this, "以 Root 模式执行（默认；取消则用 ADB/Shizuku shell）");
        rootMode.setChecked(true);
        box.addView(nameEdit);
        box.addView(bodyEdit, Ui.mp(this, 6));
        box.addView(rootMode, Ui.mp(this, 6));
        // 保存按钮放在自定义 view 内：校验失败时抽屉保持打开；成功后用 onShow 拿到的句柄关闭。
        final Button save = Ui.button(this, "保存", true);
        box.addView(save, Ui.mp(this, 10));
        final GlassSheet[] sheetRef = new GlassSheet[1];
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String body = bodyEdit.getText() == null ? "" : bodyEdit.getText().toString();
                String name = nameEdit.getText() == null ? "" : nameEdit.getText().toString();
                if (body.trim().length() == 0) {
                    Ui.toast(ToolboxActivity.this, "脚本内容不能为空");
                    return;
                }
                boolean ok = ScriptLibrary.saveCustom(ToolboxActivity.this,
                        name, body, rootMode.isChecked() ? 1 : 0);
                if (!ok) {
                    Ui.toast(ToolboxActivity.this, "保存失败（过长或脚本库已满）");
                    return;
                }
                if (sheetRef[0] != null) sheetRef[0].dismiss();
                Ui.toast(ToolboxActivity.this, "已保存到脚本库");
            }
        });
        new GlassSheet.Builder(this)
                .setTitle("新建自定义脚本")
                .setIconGlyph("✎")
                .setView(box)
                .setNegativeButton("取消", null)
                .setOnShowListener(new DialogInterface.OnShowListener() {
                    public void onShow(DialogInterface d) {
                        if (d instanceof GlassSheet) sheetRef[0] = (GlassSheet) d;
                    }
                })
                .show();
    }

    private void confirmScript(final ScriptLibrary.Script script) {
        if (script == null || terminalBusy) return;
        String body = script.body;
        String shown = body.length() > 2000 ? body.substring(0, 2000) + "\n…（脚本较长，仅显示前 2000 字）" : body;
        String risks = TerminalGuard.risksFor(body);
        if (script.riskNote.length() > 0) {
            risks = risks.length() == 0 ? "· " + script.riskNote : risks + "\n· " + script.riskNote;
        }
        String message = "脚本：" + script.name + "\n"
                + "模式：" + (script.mode == 0 ? "ADB / Shizuku shell (uid 2000)" : "Root (临时 Root 优先)")
                + " · " + script.lineCount() + " 行\n\n"
                + shown
                + (risks.length() > 0 ? "\n\n高风险提示：\n" + risks : "")
                + "\n\n脚本中的命令会按上述模式执行，全部在本次确认后运行；"
                + "不再逐条弹窗。请只运行你信任的脚本。继续？";
        SlideConfirmDialog.show(this, "运行脚本？", message,
                "向右滑动运行脚本",
                new Runnable() { public void run() { runScript(script); } });
    }

    private void confirmDeleteScript(final ScriptLibrary.Script script) {
        new GlassSheet.Builder(this)
                .setTitle("删除自定义脚本？")
                .setMessage("只删除本机保存的脚本：" + script.name
                        + "\n不影响任何系统文件或已执行过的命令。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        boolean ok = ScriptLibrary.delete(ToolboxActivity.this, script.id);
                        Ui.toast(ToolboxActivity.this, ok ? "已删除" : "删除失败");
                    }
                }).show();
    }

    private void runScript(final ScriptLibrary.Script script) {
        if (script == null || terminalBusy) return;
        terminalMode = script.mode == 0 ? 0 : 1;
        applyTerminalModeUi();
        appendTerminal("\n── 脚本：" + script.name + " ──\n");
        executeTerminalCommand(script.body);
    }

    private void showTuner() {
        stopHomeTicker();
        screen = SCREEN_TUNER;
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showHome(); }
        });
        page.addView(back);
        page.addView(Ui.dim(this, "提权tools · 0.35.2"));
        page.addView(Ui.title(this, "CPU / GPU 调频"));
        page.addView(Ui.dim(this, "按设备真实暴露的 cpufreq / kgsl / devfreq 节点工作；不支持的项目自动跳过，写入后立即回读。"), Ui.mp(this, 2));

        LinearLayout warn = Ui.card(this);
        warn.setBackground(Ui.round(0xCC1B2430, 24, 1, Ui.C_WARN, this));
        warn.addView(Ui.tv(this, "这里是直接写内核 sysfs 的高风险功能：需要 Root；写入前自动备份首次修改前的值，可点“恢复原值”回写。频率可能被温控或其它调频模块覆盖；不要把 governor 当成稳频承诺。", 13, Ui.C_TEXT));
        page.addView(warn, Ui.mp(this, 12));

        LinearLayout actions = Ui.row(this);
        tunerRefresh = Ui.button(this, "重新读取", false);
        tunerRefresh.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { reloadTuner(); }
        });
        tunerRestore = Ui.button(this, "恢复原值", false);
        tunerRestore.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmRestore(); }
        });
        actions.addView(tunerRefresh, Ui.wp(this, 1f, 0));
        actions.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 12), 1));
        actions.addView(tunerRestore, Ui.wp(this, 1f, 0));
        page.addView(actions, Ui.mp(this, 12));

        tunerState = Ui.tv(this, "正在读取 CPU/GPU 节点（如弹出 Root 授权请允许）…", 12.5f, Ui.C_DIM);
        page.addView(tunerState, Ui.mp(this, 10));

        tunerBody = new LinearLayout(this);
        tunerBody.setOrientation(LinearLayout.VERTICAL);
        page.addView(tunerBody);

        setContentView(Ui.backgroundWrap(this, Ui.scroll(this, page)));
        reloadTuner();
    }

    private void reloadTuner() {
        if (tunerBusy) return;
        tunerBusy = true;
        if (tunerState != null) {
            tunerState.setText("正在读取 CPU/GPU 节点（如弹出 Root 授权请允许）…");
            tunerState.setTextColor(Ui.C_DIM);
        }
        if (tunerRefresh != null) Ui.setEnabled(tunerRefresh, false);
        if (tunerRestore != null) Ui.setEnabled(tunerRestore, false);
        new Thread(new Runnable() {
            public void run() {
                final Tuner.Snapshot got = Tuner.scan();
                runOnUiThread(new Runnable() {
                    public void run() {
                        tunerBusy = false;
                        if (isFinishing() || isDestroyed() || screen != SCREEN_TUNER) return;
                        tunerSnap = got;
                        if (tunerRefresh != null) Ui.setEnabled(tunerRefresh, true);
                        if (tunerRestore != null) Ui.setEnabled(tunerRestore, Tuner.hasBackup(ToolboxActivity.this) && got != null && got.root);
                        if (tunerState != null) {
                            if (got == null) {
                                tunerState.setText("读取失败");
                                tunerState.setTextColor(Ui.C_DANGER);
                            } else if (!got.root) {
                                tunerState.setText("Root 不可用：只能查看，不能修改");
                                tunerState.setTextColor(Ui.C_WARN);
                            } else {
                                tunerState.setText("Root 可写 · CPU " + got.cpus.size() + " 簇"
                                        + (got.gpu.present ? " · GPU " + (got.gpu.model.length() > 0 ? got.gpu.model : "已发现") : " · 未发现 GPU 节点")
                                        + (got.kst ? (got.kstActive ? " · KernelSU-Tuner 可能正在写频" : " · 检测到 KernelSU-Tuner") : "")
                                        + (got.perfweb ? " · 旧 perfweb 协同" : ""));
                                tunerState.setTextColor(got.kstActive ? Ui.C_DANGER : (got.kst ? Ui.C_WARN : Ui.C_OK));
                            }
                        }
                        renderTuner(got);
                    }
                });
            }
        }).start();
    }

    private void renderTuner(final Tuner.Snapshot s) {
        if (tunerBody == null) return;
        tunerBody.removeAllViews();
        if (s == null) {
            LinearLayout card = Ui.card(this);
            card.addView(Ui.h2(this, "读取失败"));
            card.addView(Ui.tv(this, "没有拿到 CPU/GPU 调频结果。", 13, Ui.C_TEXT), Ui.mp(this, 4));
            tunerBody.addView(card, Ui.mp(this, 12));
            return;
        }
        if (!s.root) {
            LinearLayout card = Ui.cardStatus(this, GlassDrawable.STYLE_DANGER);
            card.addView(Ui.h2(this, "需要 Root"));
            card.addView(Ui.tv(this, s.error.length() > 0 ? s.error : "没有可用的 Root，暂时不能读取或写入调频节点。", 13, Ui.C_TEXT), Ui.mp(this, 4));
            card.addView(Ui.tv(this, "请在 KernelSU / APatch / Magisk 中授权本应用；或确认本机的 Shizuku shell Root 仍可用。授权后点“重新读取”。", 12, Ui.C_DIM), Ui.mp(this, 6));
            tunerBody.addView(card, Ui.mp(this, 12));
            if (!s.cpus.isEmpty()) {
                LinearLayout ro = Ui.card(this);
                ro.addView(Ui.h2(this, "只读快照"));
                for (Tuner.Cpu c : s.cpus) {
                    ro.addView(Ui.tv(this, "CPU " + c.cpus + " · " + Tuner.fmtCpuKhz(c.cur)
                            + " · " + Tuner.fmtCpuKhz(c.min) + "–" + Tuner.fmtCpuKhz(c.max)
                            + " · " + c.governor, 12, Ui.C_DIM), Ui.mp(this, 3));
                }
                tunerBody.addView(ro, Ui.mp(this, 12));
            }
            return;
        }

        if (s.perfweb) {
            LinearLayout pw = Ui.card(this);
            pw.addView(Ui.h2(this, "已发现旧调频后端"));
            pw.addView(Ui.tv(this, "perfweb 锁频守护正在运行。本页的 CPU/GPU 范围会通过它的 profile 写入，并由它维持；不会停止它，也不会与其抢写。若旧后端切换了模式或游戏守护改写 profile，本页回读会显示实际结果。", 12.5f, Ui.C_TEXT), Ui.mp(this, 4));
            tunerBody.addView(pw, Ui.mp(this, 12));
        }

        if (s.kst) {
            LinearLayout card = Ui.card(this);
            card.setBackground(Ui.round(0xCC2B2212, 24, 1, Ui.C_WARN, this));
            card.addView(Ui.h2(this, "检测到其它调频模块"));
            card.addView(Ui.tv(this, (s.kstActive ? "KernelSU-Tuner 的自动/看门狗正在运行，它和本页都会写 CPU/GPU 节点，本页的设置可能被它覆盖。" : "已检测到 KernelSU-Tuner。它和本页都会写 CPU/GPU 节点；若它开启自动/调频，可能覆盖本页设置。") + "建议先在 KernelSU-Tuner 的 WebUI 关闭相关调频/自动模式，或停用该模块后再使用本页；本应用不会自动改它或杀它。", 12.5f, Ui.C_TEXT), Ui.mp(this, 4));
            tunerBody.addView(card, Ui.mp(this, 12));
        }

        // 四档预设
        LinearLayout presetCard = Ui.card(this);
        presetCard.addView(Ui.h2(this, "四档预设"));
        presetCard.addView(Ui.tv(this, "省电 10–45% · 均衡 20–75% · 性能 45–92% · 游戏 60–100%。CPU 按每簇自己的可用频率取最近档；GPU 省电降档、均衡放开上限、性能/游戏拉满；调度器只从设备实际支持列表挑。", 12.5f, Ui.C_DIM), Ui.mp(this, 4));
        LinearLayout pr1 = Ui.row(this);
        Button ps = Ui.smallCapsule(this, "省电");
        ps.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { confirmPreset(Tuner.PRESET_POWERSAVE); } });
        Button pb = Ui.smallCapsule(this, "均衡");
        pb.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { confirmPreset(Tuner.PRESET_BALANCED); } });
        pr1.addView(ps, Ui.wp(this, 1f, 0));
        pr1.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 12), 1));
        pr1.addView(pb, Ui.wp(this, 1f, 0));
        presetCard.addView(pr1, Ui.mp(this, 10));
        LinearLayout pr2 = Ui.row(this);
        Button pp = Ui.smallCapsule(this, "性能");
        pp.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { confirmPreset(Tuner.PRESET_PERFORMANCE); } });
        Button pg = Ui.smallCapsule(this, "游戏");
        pg.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { confirmPreset(Tuner.PRESET_GAMING); } });
        pr2.addView(pp, Ui.wp(this, 1f, 0));
        pr2.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 12), 1));
        pr2.addView(pg, Ui.wp(this, 1f, 0));
        presetCard.addView(pr2, Ui.mp(this, 10));
        tunerBody.addView(presetCard, Ui.mp(this, 12));

        if (s.cpus.isEmpty() && !s.gpu.present) {
            LinearLayout none = Ui.card(this);
            none.addView(Ui.h2(this, "没有可调的调频节点"));
            none.addView(Ui.tv(this, "本机没有暴露 cpufreq policy / GPU kgsl 或 devfreq 节点。", 13, Ui.C_TEXT), Ui.mp(this, 4));
            tunerBody.addView(none, Ui.mp(this, 12));
        }

        // CPU 每个簇
        if (!s.cpus.isEmpty()) {
            LinearLayout cpuHead = Ui.card(this);
            cpuHead.addView(Ui.h2(this, "CPU 频率"));
            cpuHead.addView(Ui.tv(this, "最小/最大频率从本簇 scaling_available_frequencies 中选择；调度器从 scaling_available_governors 中选择。", 12, Ui.C_DIM), Ui.mp(this, 3));
            tunerBody.addView(cpuHead, Ui.mp(this, 12));
        }
        for (int i = 0; i < s.cpus.size(); i++) {
            final int idx = i;
            final Tuner.Cpu c = s.cpus.get(i);
            LinearLayout card = Ui.card(this);
            card.addView(Ui.h2(this, "CPU " + (c.cpus.length() > 0 ? c.cpus.replace(" ", "、") : "簇 " + idx)));
            card.addView(Ui.tv(this, "当前 " + Tuner.fmtCpuKhz(c.cur) + " · 调度器 " + (c.governor.length() > 0 ? c.governor : "未知")
                    + " · " + c.freqs.length + " 档", 12, Ui.C_DIM), Ui.mp(this, 3));
            LinearLayout row = Ui.row(this);
            Button bmin = Ui.smallCapsule(this, "最小 " + Tuner.fmtCpuKhz(c.min));
            bmin.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showCpuFreqDialog(idx, true); } });
            Button bmax = Ui.smallCapsule(this, "最大 " + Tuner.fmtCpuKhz(c.max));
            bmax.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showCpuFreqDialog(idx, false); } });
            row.addView(bmin, Ui.wp(this, 1f, 0));
            row.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 12), 1));
            row.addView(bmax, Ui.wp(this, 1f, 0));
            card.addView(row, Ui.mp(this, 8));
            if (c.governors.length > 1) {
                Button bg = Ui.smallCapsule(this, "调度器：" + (c.governor.length() > 0 ? c.governor : "选择"));
                bg.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showCpuGovDialog(idx); } });
                card.addView(bg, Ui.mp(this, 8));
            }
            tunerBody.addView(card, Ui.mp(this, 10));
        }

        // GPU
        if (s.gpu.present) {
            final Tuner.Gpu g = s.gpu;
            LinearLayout card = Ui.card(this);
            card.addView(Ui.h2(this, "GPU · " + (g.model.length() > 0 ? g.model : "已发现")));
            card.addView(Ui.tv(this, "当前 " + Tuner.fmtGpuHz(g.cur) + " · 最大 " + Tuner.fmtGpuHz(g.max)
                    + " · 调度器 " + (g.governor.length() > 0 ? g.governor : "未知"), 12, Ui.C_DIM), Ui.mp(this, 3));
            if (g.freqs.length > 0) {
                Button gm = Ui.smallCapsule(this, "最大 " + Tuner.fmtGpuHz(g.max));
                gm.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showGpuFreqDialog(); } });
                card.addView(gm, Ui.mp(this, 8));
            } else {
                card.addView(Ui.tv(this, "这个 GPU 节点没有可用频率表；只能调整调度器（如有多个）。", 12, Ui.C_WARN), Ui.mp(this, 6));
            }
            if (g.governors.length > 1) {
                Button gg = Ui.smallCapsule(this, "调度器：" + (g.governor.length() > 0 ? g.governor : "选择"));
                gg.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showGpuGovDialog(); } });
                card.addView(gg, Ui.mp(this, 8));
            }
            tunerBody.addView(card, Ui.mp(this, 12));
        } else {
            LinearLayout card = Ui.card(this);
            card.addView(Ui.h2(this, "GPU"));
            card.addView(Ui.tv(this, "未发现 KGSL / devfreq GPU 节点，本机只提供 CPU 调频。", 13, Ui.C_TEXT), Ui.mp(this, 4));
            tunerBody.addView(card, Ui.mp(this, 12));
        }

        tunerBody.addView(Ui.tv(this, "提示：如果写入后马上被改回，通常是温控 HAL 或其它调频工具在接管；本页会把实际回读结果列在上面。", 11, Ui.C_DIM), Ui.mp(this, 12));
    }

    private void confirmPreset(final Tuner.Preset p) {
        new GlassSheet.Builder(this)
                .setTitle("应用「" + p.label + "」预设？")
                .setMessage("将调整全部 CPU 簇的最小/最大频率" + (p.cpuGov != null ? "和调度器" : "") + "，并调整 GPU 频率上限"
                        + (screen == SCREEN_TUNER && tunerSnap != null && tunerSnap.kst ? "。检测到 KernelSU-Tuner，可能发生覆盖。" : "。")
                        + "\n\n首次修改前会自动备份当前值，之后可点“恢复原值”。")
                .setPositiveButton("应用", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) { applyPreset(p); }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void applyPreset(final Tuner.Preset p) {
        final Tuner.Snapshot s = tunerSnap;
        if (s == null || !s.root) { Ui.toast(this, "需要 Root 才能应用"); return; }
        if (tunerBusy) return;
        tunerBusy = true;
        if (tunerState != null) { tunerState.setText("正在应用「" + p.label + "」预设…"); tunerState.setTextColor(Ui.C_DIM); }
        if (tunerRefresh != null) Ui.setEnabled(tunerRefresh, false);
        if (tunerRestore != null) Ui.setEnabled(tunerRestore, false);
        new Thread(new Runnable() {
            public void run() {
                final Tuner.Result r = Tuner.applyPreset(ToolboxActivity.this, s, p);
                runOnUiThread(new Runnable() {
                    public void run() {
                        tunerBusy = false;
                        if (isFinishing() || isDestroyed() || screen != SCREEN_TUNER) return;
                        if (r.ok) Ui.toast(ToolboxActivity.this, r.message);
                        else showTextResult("调频未完全成功", r.message + (r.output != null && r.output.length() > 0 ? "\n\n" + r.output : ""));
                        reloadTuner();
                    }
                });
            }
        }).start();
    }

    private void showCpuFreqDialog(final int index, final boolean isMin) {
        final Tuner.Snapshot s = tunerSnap;
        if (s == null || index < 0 || index >= s.cpus.size()) return;
        final Tuner.Cpu c = s.cpus.get(index);
        List<Long> vals = new ArrayList<Long>();
        for (long f : c.freqs) {
            if (isMin && f > c.max) continue;
            if (!isMin && f < c.min) continue;
            vals.add(f);
        }
        if (vals.size() == 0) { Ui.toast(this, "没有可选的频率"); return; }
        final long[] arr = new long[vals.size()];
        final String[] labels = new String[vals.size()];
        for (int i = 0; i < vals.size(); i++) {
            arr[i] = vals.get(i);
            labels[i] = Tuner.fmtCpuKhz(arr[i]);
        }
        new GlassSheet.Builder(this)
                .setTitle((isMin ? "最小" : "最大") + "频率 · CPU " + c.cpus)
                .setItems(labels, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        long v = arr[which];
                        if (isMin) confirmCpuRange(index, v, c.max, c.governor, "修改 CPU 最小频率");
                        else confirmCpuRange(index, c.min, v, c.governor, "修改 CPU 最大频率");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmCpuRange(final int index, final long min, final long max, final String gov, final String title) {
        final Tuner.Snapshot s = tunerSnap;
        if (s == null || index >= s.cpus.size()) return;
        final Tuner.Cpu c = s.cpus.get(index);
        long a = Math.min(min, max), b = Math.max(min, max);
        new GlassSheet.Builder(this)
                .setTitle(title + "？")
                .setMessage("CPU " + c.cpus + "：" + Tuner.fmtCpuKhz(a) + " – " + Tuner.fmtCpuKhz(b) + "\n调度器保持 " + (gov.length() > 0 ? gov : "当前") + "。写入会覆盖这个簇原有的最小/最大限制，但会先自动备份。")
                .setPositiveButton("写入", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        final Tuner.Snapshot snap = tunerSnap;
                        if (snap == null || !snap.root) { Ui.toast(ToolboxActivity.this, "需要 Root"); return; }
                        tunerBusy = true;
                        if (tunerState != null) tunerState.setText("正在写入 CPU 频率…");
                        final int idx = index; final long lo = Math.min(min, max), hi = Math.max(min, max);
                        new Thread(new Runnable() {
                            public void run() {
                                final Tuner.Result r = Tuner.applyCpuRange(ToolboxActivity.this, snap, idx, lo, hi, gov);
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        tunerBusy = false;
                                        if (isFinishing() || isDestroyed() || screen != SCREEN_TUNER) return;
                                        if (r.ok) Ui.toast(ToolboxActivity.this, r.message);
                                        else showTextResult("调频未完全成功", r.message + (r.output != null ? "\n\n" + r.output : ""));
                                        reloadTuner();
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showCpuGovDialog(final int index) {
        final Tuner.Snapshot s = tunerSnap;
        if (s == null || index < 0 || index >= s.cpus.size()) return;
        final Tuner.Cpu c = s.cpus.get(index);
        if (c.governors.length == 0) { Ui.toast(this, "这个簇没有可选调度器"); return; }
        new GlassSheet.Builder(this)
                .setTitle("CPU " + c.cpus + " 调度器")
                .setItems(c.governors, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        final String g = c.governors[which];
                        new GlassSheet.Builder(ToolboxActivity.this)
                                .setTitle("切换 CPU 调度器？")
                                .setMessage("CPU " + c.cpus + "：" + c.governor + " → " + g + "。频率上下限保持不变；首次修改会先备份。")
                                .setPositiveButton("切换", new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface dd, int w) {
                                        final Tuner.Snapshot snap = tunerSnap;
                                        if (snap == null || !snap.root) { Ui.toast(ToolboxActivity.this, "需要 Root"); return; }
                                        final Tuner.Cpu cc = snap.cpus.get(index);
                                        tunerBusy = true;
                                        new Thread(new Runnable() {
                                            public void run() {
                                                final Tuner.Result r = Tuner.applyCpuRange(ToolboxActivity.this, snap, index, cc.min, cc.max, g);
                                                runOnUiThread(new Runnable() {
                                                    public void run() {
                                                        tunerBusy = false;
                                                        if (isFinishing() || isDestroyed() || screen != SCREEN_TUNER) return;
                                                        if (r.ok) Ui.toast(ToolboxActivity.this, r.message);
                                                        else showTextResult("调频未完全成功", r.message + (r.output != null ? "\n\n" + r.output : ""));
                                                        reloadTuner();
                                                    }
                                                });
                                            }
                                        }).start();
                                    }
                                })
                                .setNegativeButton("取消", null)
                                .show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showGpuFreqDialog() {
        final Tuner.Snapshot s = tunerSnap;
        if (s == null || !s.gpu.present) return;
        final Tuner.Gpu g = s.gpu;
        if (g.freqs.length == 0) { Ui.toast(this, "GPU 没有可用频率表"); return; }
        final String[] labels = new String[g.freqs.length];
        for (int i = 0; i < labels.length; i++) labels[i] = Tuner.fmtGpuHz(g.freqs[i]);
        new GlassSheet.Builder(this)
                .setTitle("GPU 最大频率")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        final long target = g.freqs[which];
                        new GlassSheet.Builder(ToolboxActivity.this)
                                .setTitle("修改 GPU 最大频率？")
                                .setMessage("GPU 上限改为 " + Tuner.fmtGpuHz(target) + "。高通走 max_pwrlevel，非 KGSL 走 devfreq max_freq；会先备份原值。")
                                .setPositiveButton("写入", new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface dd, int w) {
                                        final Tuner.Snapshot snap = tunerSnap;
                                        if (snap == null || !snap.root) { Ui.toast(ToolboxActivity.this, "需要 Root"); return; }
                                        tunerBusy = true;
                                        new Thread(new Runnable() {
                                            public void run() {
                                                final Tuner.Result r = Tuner.applyGpuMax(ToolboxActivity.this, snap, target, "");
                                                runOnUiThread(new Runnable() {
                                                    public void run() {
                                                        tunerBusy = false;
                                                        if (isFinishing() || isDestroyed() || screen != SCREEN_TUNER) return;
                                                        if (r.ok) Ui.toast(ToolboxActivity.this, r.message);
                                                        else showTextResult("调频未完全成功", r.message + (r.output != null ? "\n\n" + r.output : ""));
                                                        reloadTuner();
                                                    }
                                                });
                                            }
                                        }).start();
                                    }
                                })
                                .setNegativeButton("取消", null)
                                .show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showGpuGovDialog() {
        final Tuner.Snapshot s = tunerSnap;
        if (s == null || !s.gpu.present) return;
        final Tuner.Gpu g = s.gpu;
        if (g.governors.length == 0) { Ui.toast(this, "这个 GPU 没有可选调度器"); return; }
        new GlassSheet.Builder(this)
                .setTitle("GPU 调度器")
                .setItems(g.governors, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        final String gov = g.governors[which];
                        new GlassSheet.Builder(ToolboxActivity.this)
                                .setTitle("切换 GPU 调度器？")
                                .setMessage("GPU：" + g.governor + " → " + gov + "。会先备份原值。")
                                .setPositiveButton("切换", new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface dd, int w) {
                                        final Tuner.Snapshot snap = tunerSnap;
                                        if (snap == null || !snap.root) { Ui.toast(ToolboxActivity.this, "需要 Root"); return; }
                                        tunerBusy = true;
                                        new Thread(new Runnable() {
                                            public void run() {
                                                final Tuner.Result r = Tuner.applyGpuGovernor(ToolboxActivity.this, snap, gov);
                                                runOnUiThread(new Runnable() {
                                                    public void run() {
                                                        tunerBusy = false;
                                                        if (isFinishing() || isDestroyed() || screen != SCREEN_TUNER) return;
                                                        if (r.ok) Ui.toast(ToolboxActivity.this, r.message);
                                                        else showTextResult("调频未完全成功", r.message + (r.output != null ? "\n\n" + r.output : ""));
                                                        reloadTuner();
                                                    }
                                                });
                                            }
                                        }).start();
                                    }
                                })
                                .setNegativeButton("取消", null)
                                .show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmRestore() {
        if (!Tuner.hasBackup(this)) { Ui.toast(this, "还没有备份"); return; }
        new GlassSheet.Builder(this)
                .setTitle("恢复修改前原值？")
                .setMessage("将把 CPU 频率/调度器、GPU 上限/调度器写回第一次修改前的备份值。若被温控或其它模块覆盖，写回后仍可能变化。")
                .setPositiveButton("恢复", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        if (tunerBusy) return;
                        tunerBusy = true;
                        if (tunerState != null) tunerState.setText("正在恢复原值…");
                        new Thread(new Runnable() {
                            public void run() {
                                final Tuner.Result r = Tuner.restore(ToolboxActivity.this);
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        tunerBusy = false;
                                        if (isFinishing() || isDestroyed() || screen != SCREEN_TUNER) return;
                                        if (r.ok) Ui.toast(ToolboxActivity.this, r.message);
                                        else showTextResult("恢复未完全成功", r.message + (r.output != null ? "\n\n" + r.output : ""));
                                        reloadTuner();
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void loadAsync(final String title, final Loader loader) {
        final GlassLoading loading = GlassLoading.show(this, "正在读取" + title + "…");
        new Thread(new Runnable() {
            public void run() {
                final List<String> lines = new ArrayList<String>();
                String error = "";
                try {
                    List<String> got = loader.load();
                    if (got != null) lines.addAll(got);
                } catch (Throwable e) {
                    error = (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                }
                final String ferror = error;
                runOnUiThread(new Runnable() {
                    public void run() {
                        loading.dismiss();
                        if (isFinishing() || isDestroyed()) return;
                        if (ferror.length() > 0) {
                            showTextResult(title, "读取失败：" + ferror);
                        } else {
                            DataSheet.show(ToolboxActivity.this, title, joinLines(lines));
                        }
                    }
                });
            }
        }, "toolbox-" + title).start();
    }

    private static String joinLines(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        if (lines != null) {
            for (int i = 0; i < lines.size(); i++) {
                if (i > 0) sb.append('\n');
                sb.append(lines.get(i) == null ? "" : lines.get(i));
            }
        }
        return sb.length() == 0 ? "没有读到内容。" : sb.toString();
    }

    private void showTextResult(String title, String body) {
        if (body == null) body = "";
        final String full = body;
        String shown = full;
        if (shown.length() > 60000) shown = shown.substring(0, 60000) + "\n…（内容过长，仅显示前 60000 字）";
        TextView tv = Ui.tv(this, shown, 12, Ui.C_TEXT);
        tv.setTextIsSelectable(true);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        ScrollView sv = new ScrollView(this);
        sv.addView(tv, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog.Builder b = new GlassSheet.Builder(this)
                .setTitle(title)
                .setView(sv)
                .setPositiveButton("关闭", null);
        if (full.length() > 0) {
            b.setNeutralButton("复制", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    try {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(ClipData.newPlainText(title, full));
                        Ui.toast(ToolboxActivity.this, "已复制");
                    } catch (Throwable e) {
                        Ui.toast(ToolboxActivity.this, "复制失败");
                    }
                }
            });
        }
        b.show();
    }
}
