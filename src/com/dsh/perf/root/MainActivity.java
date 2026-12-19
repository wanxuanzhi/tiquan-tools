package com.dsh.perf.root;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import rikka.shizuku.Shizuku;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class MainActivity extends Activity {
    private static final String PREFS = "rootkit";
    private static final int P_DETAILS = 9;
    private static final int P_WELCOME = 10;
    private static final int P_HOME = 13;
    private static final int P_SOLUTIONS = 14;
    private static final int P_MODULES = 15;
    private static final int P_ENGINE = 16;
    private static final int P_CONSENT = 17;
    private static final int P_AUTH = 18;
    private static final int P_MONITOR = 20;
    private static final int P_BRAND = 22;
    private static final int P_MORE = 23;
    private static final int P_SECURITY = 24;


    private SharedPreferences sp;
    private String docsHash = "";
    private int page = P_WELCOME;
    private DeviceInfo dev;
    private boolean officialBuild = true;
    private int authBack = P_HOME;
    private int detailsBack = P_WELCOME;
    private long authEpoch = 0;

    private boolean homeIntroPlayed = false;
    private boolean homeRootIntroDone = false;
    private Switch cleanupNotifySwitch;
    private Switch cleanupBallSwitch;
    private boolean rootChecking = false;
    private boolean rootChecked = false;
    private boolean rootOk = false;
    private boolean rootUsable = false;
    private String rootManager = "";
    private boolean rootTemporary = false;
    private String rootTemporaryDetail = "";
    private String rootKsuState = "";
    private String rootManagerPackages = "";
    private boolean rootOwnDaemon = false;
    private boolean rootShellOnly = false;
    private String rootShellOnlyDetail = "";
    private boolean rootWaitingShizuku = false;
    private String selinuxLive = "";
    private boolean tempAutoProbing = false;
    private boolean tempAutoProbeDone = false;
    private boolean rootRecheckAfterShizuku = false;

    private boolean modulesLoading = false;
    private String modulesMessage = "";
    private String procsMessage = "";
    private final List<RootBridge.ModuleInfo> modules = new ArrayList<RootBridge.ModuleInfo>();
    private final List<String> processes = new ArrayList<String>();

    private boolean compatibilityChecking = false;
    private String compatibilityError = "";
    private long compatibilityCheckedAt = 0L;
    private final List<ModuleSafety.Finding> compatibilityFindings = new ArrayList<ModuleSafety.Finding>();

    private boolean searching = false;
    private String searchQuery = null;
    private String searchMessage = "";
    private boolean searchJustDone = false;
    private final List<Repo> repos = new ArrayList<Repo>();

    private String solBrandId = "";
    private String solBrandName = "";
    private final List<Scheme> solSchemes = new ArrayList<Scheme>();
    private boolean solFetching = false;
    private boolean solFetched = false;
    private boolean solLocalLoading = false;
    private boolean solLocalLoaded = false;
    private String solUpdateInfo = "";
    private String solError = "";
    private long solUpdatedAt = 0L;
    private boolean solFromCache = false;
    private boolean solBuiltInReady = false;
    private String solProfileRelease = "";
    private String solSearchQuery = "";
    private final List<Scheme> solSearchResults = new ArrayList<Scheme>();
    private boolean solSearching = false;
    private String solSearchMessage = "";

    private boolean engineBusy = false;
    private String engineStatus = "";
    private String onlineAnswer = "";
    private String eBase = "";
    private String eModels = "";
    private String eKey = "";
    private String eQuestion = "";
    private boolean onlineConsent = false;

    private SparkView cpuSpark, gpuSpark, memSpark, cacheSpark, tempSpark, batterySpark, powerSpark;
    private TextView monitorPowerNote;
    private TextView monitorSwap;
    private MonitorRunner monitorRunner;

    private boolean hotProbing = false;
    private boolean hotActivating = false;
    private boolean moduleAuditBusy = false;
    private boolean zipAuditBusy = false;
    private File pendingModuleZip;
    /** 预检时记录的 ZIP SHA-256；安装前复算并强制比对。 */
    private String pendingModuleZipSha256;
    /** 用户粘贴的预期 SHA-256（可选）；非空时走 auditZipStrict 强制校验。 */
    private String moduleZipExpectedHash = "";
    private EditText moduleZipExpectedView;
    private boolean moduleInstallBusy = false;
    private boolean moduleRestoreBusy = false;
    private boolean moduleUpdateBusy = false;
    private boolean moduleRollbackBusy = false;
    private static final int REQ_PICK_MODULE_ZIP = 4402;
    private HotStartModules.State hotState;
    private String hotMessage = "";
    private String hotLog = "";

    private boolean ghostProbed = false;
    private boolean ghostSupported = false;
    private String ghostSupportReason = "";
    private String ghostKsudPath = "";
    private String ghostRootKsudPath = "";
    private BootStorm.Result bootStormResult;
    private boolean rootEngineRunning = false;
    private String rootEngineMessage = "";
    private boolean ksudDownloading = false;
    private String ksudDownloadMessage = "";
    private String rootEngineLog = "";

    private static final int REQ_SHIZUKU = 4401;
    private static final int REQ_POST_NOTIFICATIONS = 4403;

    private final Shizuku.OnRequestPermissionResultListener shizukuPermissionListener =
            new Shizuku.OnRequestPermissionResultListener() {
                public void onRequestPermissionResult(final int requestCode, final int grantResult) {
                    if (requestCode != REQ_SHIZUKU) return;
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                                Ui.toast(MainActivity.this, "Shizuku 已授权");
                                bindShizuku();
                                tempAutoProbeDone = false;
                                if (rootWaitingShizuku) {
                                    rootWaitingShizuku = false;
                                    if (rootChecking) {
                                        rootRecheckAfterShizuku = true;
                                    } else {
                                        rootChecked = false;
                                        rootUsable = false;
                                        rootOk = false;
                                        rootTemporary = false;
                                        rootShellOnly = false;
                                        RootBridge.setTempRootPreferred(false);
                                        maybeAutoProbeTempRoot();
                                    }
                                } else {
                                    maybeAutoProbeTempRoot();
                                }
                            } else {
                                rootWaitingShizuku = false;
                                Ui.toast(MainActivity.this, "Shizuku 授权被拒绝");
                                if ((page == P_MONITOR || page == P_HOME) && alive()) render();
                            }
                        }
                    });
                }
            };

    private final Shizuku.OnBinderReceivedListener shizukuBinderListener =
            new Shizuku.OnBinderReceivedListener() {
                public void onBinderReceived() {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (page == P_MONITOR && alive()) render();
                            tempAutoProbeDone = false;
                            maybeAutoProbeTempRoot();
                        }
                    });
                }
            };

    private static final class Repo {
        String name, desc, url, updated;
        int stars;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        officialBuild = AppIntegrity.isOfficial(this);
        if (!officialBuild) SecurityLog.add(this, "integrity", "signature mismatch");
        docsHash = LegalDocs.hashDocs(this);
        loadEnginePrefs();
        ShizukuBridge.init(getApplicationContext());
        BootHistory.record(this);
        try {
            bootStormResult = BootStorm.analyze(BootHistory.load(this), System.currentTimeMillis());
        } catch (Throwable ignored) {}
        markInterruptedEngineRunIfNeeded();
        try {
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener);
            Shizuku.addBinderReceivedListenerSticky(shizukuBinderListener);
        } catch (Throwable ignored) {}
        new Thread(new Runnable() {
            public void run() {
                SessionSpoofManager.recoverIfNeeded(getApplicationContext());
            }
        }, "session-spoof-recover").start();
        if (consentValid()) {
            RootBridge.init(getApplicationContext());
            dev = DeviceInfo.collect(this);
            page = P_HOME;
        } else {
            page = P_WELCOME;
        }
        applyPageExtra(getIntent());
        render();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (!consentValid()) {
            page = P_WELCOME;
        } else {
            page = P_HOME;
            applyPageExtra(intent);
        }
        render();
    }

    /** 供注册表、设置页和 Quick Tile 打开的二级入口；不改默认返回栈。 */
    static void openSecondary(Context context, String target) {
        if (context == null || target == null) return;
        try {
            Intent i = new Intent(context, MainActivity.class);
            i.putExtra("page", target);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (!(context instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
        } catch (Throwable ignored) {}
    }

    private void applyPageExtra(Intent intent) {
        if (intent == null) return;
        String target = intent.getStringExtra("page");
        if (target == null) return;
        if ("modules".equals(target)) page = P_MODULES;
        else if ("engine".equals(target)) page = P_ENGINE;
        else if ("monitor".equals(target)) page = P_MONITOR;
        else if ("solutions".equals(target)) page = P_SOLUTIONS;
        else if ("consent".equals(target)) page = P_CONSENT;
        else if ("security".equals(target)) page = P_SECURITY;
        else if ("home".equals(target)) page = P_HOME;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_MODULE_ZIP) return;
        if (resultCode != RESULT_OK || data == null) {
            if (page == P_MODULES) render();
            return;
        }
        Uri uri = data.getData();
        if (uri == null) {
            zipAuditBusy = false;
            Ui.toast(this, "没有选择 ZIP");
            return;
        }
        auditModuleZip(uri);
    }

    private boolean consentValid() {
        if (!sp.getBoolean("accepted", false)) return false;
        if (docsHash.length() == 0) return false;
        return LegalDocs.TERMS_VERSION.equals(sp.getString("terms_version", ""))
                && docsHash.equals(sp.getString("docs_hash", ""));
    }

    private boolean hasDeviceAuth() {
        if (dev == null) return false;
        return sp.getBoolean("network_consent", false)
                && docsHash.equals(sp.getString("device_auth_terms", ""))
                && dev.deviceKey().equals(sp.getString("device_auth_key", ""));
    }

    private static String now() {
        return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(new Date());
    }

    private void finishApp() {
        finishAffinity();
    }

    private boolean alive() {
        return !isFinishing() && !isDestroyed();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopMonitor();
        if (homeBench != null) homeBench.pause();
        if (consentValid()) saveEnginePrefs();
    }

    @Override
    protected void onResume() {
        super.onResume();
        Ui.noteTouch();
        if (page == P_MONITOR && cpuSpark != null) startMonitor();
        if (page == P_HOME && homeBench != null) homeBench.resume();
        if (consentValid() && hasDeviceAuth() && rootUsable) {
            checkCompatibility();
        }
        maybeAutoProbeTempRoot();
        RootStatusNotifier.reconcileBlocked(getApplicationContext());
        RootStatusNotifier.refreshAsync(getApplicationContext());
        boolean ballChanged = FloatingBallService.syncState(getApplicationContext());
        if (FloatingBallService.consumePendingDenied(this)) showOverlayPermissionDenied();
        AutomationService.reconcile(getApplicationContext());
        syncCleanupSwitches();
        if (ballChanged && (page == P_HOME || page == P_SECURITY)) render();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_POST_NOTIFICATIONS) return;
        boolean granted = grantResults != null && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (granted) {
            RootStatusNotifier.setEnabled(MainActivity.this, true);
            Ui.toast(MainActivity.this, "已开启状态通知，正在刷新…");
        } else {
            Ui.toast(MainActivity.this, "权限受限：通知权限被拒绝，状态通知未开启");
        }
        if (page == P_HOME || page == P_SECURITY) render();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        Ui.noteTouch();
        return super.dispatchTouchEvent(ev);
    }

    @Override
    protected void onDestroy() {
        stopMonitor();
        if (homeBench != null) { homeBench.dispose(); homeBench = null; }
        deletePendingModuleZip();
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener);
            Shizuku.removeBinderReceivedListener(shizukuBinderListener);
        } catch (Throwable ignored) {}
        ShizukuBridge.unbind();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (page == P_WELCOME) {
            finishApp();
        } else if (page == P_DETAILS) {
            page = detailsBack;
            render();
        } else if (page == P_AUTH) {
            page = authBack;
            render();
        } else if (page == P_BRAND || page == P_MORE) {
            page = P_SOLUTIONS;
            render();
        } else if (page == P_SECURITY) {
            page = P_HOME;
            render();
        } else if (page == P_HOME) {
            super.onBackPressed();
        } else {
            page = P_HOME;
            render();
        }
    }

    private void render() {
        if (!alive()) return;
        if (page != P_MONITOR) stopMonitor();
        if (page >= P_HOME && !consentValid()) page = P_WELCOME;
        if (page >= P_HOME && dev == null) dev = DeviceInfo.collect(this);
        View v;
        switch (page) {
            case P_DETAILS: v = buildDetails(); break;
            case P_HOME: v = buildHome(); break;
            case P_MONITOR: v = buildMonitor(); break;
            case P_SOLUTIONS: v = buildSolutions(); break;
            case P_BRAND: v = buildBrandSchemes(); break;
            case P_MORE: v = buildMoreNav(); break;
            case P_MODULES: v = buildModules(); break;
            case P_ENGINE: v = buildEngine(); break;
            case P_SECURITY: v = buildSafetyPage(); break;
            case P_CONSENT: v = buildConsent(); break;
            case P_AUTH: v = buildAuth(); break;
            default: v = buildWelcome(); break;
        }
        View shell = page == P_HOME
                ? TabBar.wrap(this, v, TabBar.CONSOLE)
                : v;
        setContentView(Ui.backgroundWrap(this, shell));
        if (page == P_MONITOR) startMonitor();
    }

    private void addBack(LinearLayout parent, final int target) {
        TextView t = Ui.tv(this, I18n.t(this, "‹ 返回", "‹ Back"), 15, Ui.C_ACCENT);
        t.setPadding(0, 0, 0, Ui.dp(this, 8));
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                page = target;
                render();
            }
        });
        parent.addView(t);
    }

    // ---------------------------------------------------------------- 首次门禁

    private View buildWelcome() {
        final LinearLayout root = Ui.page(this);
        root.addView(Ui.dim(this, "提权tools · 0.35.2"));
        root.addView(Ui.title(this, "使用协议"));

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));

        LinearLayout warn = Ui.card(this);
        warn.setBackground(Ui.round(0xCC2B1012, 24, 1, Ui.C_DANGER, this));
        warn.addView(Ui.tv(this,
                "在 ROOT 模式下，本应用提供的一些功能可以被访问，其中也包括一些具有一定危险性的功能。\n"
                        + "例如：执行临时 Root 引擎/方案、查看/启停与热启动模块、检测 Root、读取相关进程等。",
                14, Ui.C_TEXT));
        warn.addView(Ui.tv(this,
                "使用过程中可能会因为操作不当或功能缺陷，导致你无法进入系统界面，或者丢失重要数据。"
                        + "如果你从未听说过刷机、变砖、恢复出厂设置，并且没有备用设备，该模式可能并不适于你！",
                14, Ui.C_TEXT), Ui.mp(this, 8));
        warn.addView(Ui.tv(this,
                "如您愿意接受这些风险，使用时请务必小心谨慎，认真阅读各个功能提示警示信息，不要轻易触动不理解的功能按钮开关！\n"
                        + "务必不要在你[用于工作]或存有[重要数据]的手机上使用 ROOT 模式，以免造成无法挽回的损失！",
                14, Ui.C_TEXT), Ui.mp(this, 8));
        warn.addView(Ui.tv(this,
                "本应用仅限用于您本人所有，或已取得设备所有者明确授权的设备；使用者应年满 16 周岁。无需另签书面授权书。",
                12, Ui.C_DIM), Ui.mp(this, 8));
        warn.addView(Ui.tv(this,
                "数据说明：本机读取设备型号、内核、Root/模块状态等摘要，用于界面与授权记录；方案索引会从公开数据源下载；方案成功时匿名上传方案哈希计数（不含设备/账号信息）；仅在你点击搜索或联网诊断时发送相应数据。API Key 以 Android Keystore 加密保存。",
                12, Ui.C_DIM), Ui.mp(this, 6));
        content.addView(warn);

        TextView details = Ui.tv(this, "查看完整说明（设备授权 · 风险自担）›", 13, Ui.C_ACCENT);
        details.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 4));
        details.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                detailsBack = P_WELCOME;
                page = P_DETAILS;
                render();
            }
        });
        content.addView(details);

        sv.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(sv, svLp);

        final LinearLayout riskRow = Ui.card(this);
        riskRow.setOrientation(LinearLayout.HORIZONTAL);
        riskRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(Ui.tv(this, "接受风险", 16, Ui.C_TEXT));
        left.addView(Ui.tv(this, "我已了解并愿意承担风险", 13, Ui.C_DIM));
        riskRow.addView(left, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final Switch sw = new Switch(this);
        sw.setChecked(false);
        sw.setContentDescription("接受风险");
        riskRow.addView(sw, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        riskRow.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sw.toggle(); }
        });
        root.addView(riskRow, Ui.mp(this, 8));

        LinearLayout buttons = Ui.row(this);
        final Button cancel = Ui.button(this, "取消", false);
        final Button accept = Ui.button(this, "3S", true);
        Ui.setEnabled(accept, false);
        cancel.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        accept.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        buttons.addView(cancel);
        buttons.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        buttons.addView(accept);
        root.addView(buttons, Ui.btnLp(this, 10));

        final boolean[] ready = {false};
        final int[] secondsLeft = {3};
        final Runnable update = new Runnable() {
            public void run() {
                Ui.setEnabled(accept, ready[0] && sw.isChecked());
            }
        };
        final Runnable tick = new Runnable() {
            public void run() {
                if (!alive() || !accept.isAttachedToWindow()) return;
                secondsLeft[0]--;
                if (secondsLeft[0] > 0) {
                    accept.setText(secondsLeft[0] + "S");
                    update.run();
                    accept.postDelayed(this, 1000);
                } else {
                    ready[0] = true;
                    accept.setText("同意并进入");
                    update.run();
                }
            }
        };
        accept.postDelayed(tick, 1000);
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean checked) { update.run(); }
        });
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finishApp(); }
        });
        accept.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!ready[0] || !sw.isChecked()) return;
                saveConsent();
                loadEnginePrefs();
                dev = DeviceInfo.collect(MainActivity.this);
                page = P_HOME;
                render();
            }
        });
        return root;
    }

    private View buildDetails() {
        LinearLayout c = Ui.page(this);
        addBack(c, detailsBack);
        c.addView(Ui.title(this, "完整说明"));
        for (int i = 0; i < LegalDocs.FILES.length; i++) {
            LinearLayout card = Ui.card(this);
            card.addView(Ui.h2(this, LegalDocs.TITLES[i]));
            card.addView(Ui.tv(this, LegalDocs.read(this, i), 13, Ui.C_TEXT), Ui.mp(this, 6));
            c.addView(card, Ui.mp(this, 10));
        }
        c.addView(Ui.tv(this,
                "简版 " + LegalDocs.TERMS_VERSION + " · 运营主体、联系邮箱、适用法域由发布者补齐",
                12, Ui.C_DIM), Ui.mp(this, 10));
        return Ui.scroll(this, c);
    }

    private void saveConsent() {
        authEpoch++;
        onlineConsent = false;
        onlineAnswer = "";
        engineStatus = "";
        engineBusy = false;
        String installId = sp.getString("install_id", null);
        if (installId == null) installId = UUID.randomUUID().toString();
        JSONObject rec = new JSONObject();
        try {
            rec.put("action", "first_consent");
            rec.put("ts", now());
            rec.put("terms_version", LegalDocs.TERMS_VERSION);
            rec.put("docs_hash", docsHash);
            rec.put("install_id", installId);
            rec.put("device_model", Build.MODEL);
            rec.put("accepted_via", "single_toggle");
            rec.put("locale", Locale.getDefault().toString());
        } catch (Exception ignored) {}

        SharedPreferences.Editor e = sp.edit();
        // 文档更新后重新同意时，旧设备/在线授权必须重来；保留引擎地址等偏好。
        e.remove("device_auth_key");
        e.remove("device_auth_terms");
        e.remove("device_auth_ts");
        e.remove("device_record");
        e.remove("network_consent");
        e.remove("online_consent");
        e.remove("online_record");
        e.putBoolean("accepted", true);
        e.putString("terms_version", LegalDocs.TERMS_VERSION);
        e.putString("docs_hash", docsHash);
        e.putString("install_id", installId);
        e.putString("consent_record", rec.toString());
        e.apply();
    }

    // ---------------------------------------------------------------- 主页

    private boolean packageInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private String installedRootManagerPackageForOpen() {
        String[] pkgs = {
                "me.weishu.kernelsu", "com.rifsxd.ksunext", "com.sukisu.ultra",
                "com.sukisu.nova", "com.resukisu.resukisu", "com.kowx712.supermanager",
                "org.bakasu.bakasu", "me.yuki.fina", "me.bmax.apatch", "com.topjohnwu.magisk"
        };
        for (int i = 0; i < pkgs.length; i++) {
            if (packageInstalled(pkgs[i])) return pkgs[i];
        }
        return "";
    }

    private void openRootManagerAuthorization() {
        String pkg = installedRootManagerPackageForOpen();
        if (pkg.length() == 0) {
            Ui.toast(this, "未检测到 Root 管理器");
            return;
        }
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch == null) {
                Ui.toast(this, "无法打开 Root 管理器");
                return;
            }
            startActivity(launch);
        } catch (Throwable e) {
            Ui.toast(this, "无法打开 Root 管理器");
        }
    }

    private String installedRootManagers() {
        String[][] managers = {
                {"me.weishu.kernelsu", "KernelSU"},
                {"com.rifsxd.ksunext", "KernelSU Next"},
                {"com.sukisu.ultra", "SukiSU Ultra"},
                {"com.sukisu.nova", "SukiSU Nova"},
                {"com.resukisu.resukisu", "ReSukiSU"},
                {"com.kowx712.supermanager", "KowSU"},
                {"org.bakasu.bakasu", "BakaSU"},
                {"me.yuki.fina", "FinaSU"},
                {"me.bmax.apatch", "APatch"},
                {"com.topjohnwu.magisk", "Magisk"}
        };
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < managers.length; i++) {
            if (packageInstalled(managers[i][0])) {
                if (sb.length() > 0) sb.append(" / ");
                sb.append(managers[i][1]);
            }
        }
        return sb.toString();
    }

    private static String probeValue(String out, String key) {
        if (out == null || key == null) return "";
        String[] lines = out.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.startsWith(key + "=")) return line.substring(key.length() + 1).trim();
        }
        return "";
    }

    private static int probeInt(String out, String key) {
        try {
            return Integer.parseInt(probeValue(out, key));
        } catch (Exception e) {
            return -1;
        }
    }

    private static final class TempProbe {
        boolean shellSu;
        boolean ownDaemon;
        boolean ksuMod;
        boolean ksuStateReadable;
        boolean ksuLate;
        boolean ksuDir;
        boolean magiskDir;
        boolean apDir;
        boolean managerInstalled;
        boolean ghostLockInstalled;
        boolean temp;
        boolean shellOnly;
        String managerLabels = "";
        String detail = "";
        String raw = "";
        String selinux = "";
    }

    /** 必须从工作线程调用：只用 Shizuku shell 的固定只读 su 探针识别当前开机的临时 Root。 */
    private TempProbe probeTempRoot() {
        TempProbe p = new TempProbe();
        p.managerLabels = installedRootManagers();
        p.managerInstalled = p.managerLabels.length() > 0;
        p.ghostLockInstalled = packageInstalled("com.ghostlock.app");
        String out = "";
        RootDaemonClient daemon = null;
        try {
            if (RootBootstrap.configFile(this).isFile()) {
                daemon = RootDaemonClient.open(this);
                if (daemon != null && daemon.isAlive()) {
                    p.ownDaemon = true;
                    RootDaemonClient.Result dr = daemon.exec(
                            "echo PROBE_SU=$(id -u); "
                                    + "echo PROBE_KSU_MOD=$(grep -c '^kernelsu ' /proc/modules 2>/dev/null); "
                                    + "echo PROBE_KSU_DIR=$(test -d /data/adb/ksu && echo 1 || echo 0); "
                                    + "echo PROBE_MAGISK_DIR=$(test -d /data/adb/magisk && echo 1 || echo 0); "
                                    + "echo PROBE_AP_DIR=$(test -d /data/adb/ap && echo 1 || echo 0); "
                                    + "echo PROBE_KSU_LATE=${KSU_LATE_LOAD:-0}; "
                                    + "echo PROBE_SELINUX=$(getenforce 2>/dev/null);", 10000);
                    if (dr != null) out = dr.combined();
                }
            }
        } catch (Throwable ignored) {
            p.ownDaemon = false;
        } finally {
            if (daemon != null) try { daemon.close(); } catch (Throwable ignored) {}
        }
        if (!p.ownDaemon) out = ShizukuBridge.probeRoot(this, 6000);
        p.raw = out == null ? "" : out;
        if (p.raw.length() > 0) {
            p.shellSu = "0".equals(probeValue(p.raw, "PROBE_SU"));
            String ksuModValue = probeValue(p.raw, "PROBE_KSU_MOD");
            if (ksuModValue.length() > 0) {
                p.ksuStateReadable = true;
                try { p.ksuMod = Integer.parseInt(ksuModValue) > 0; }
                catch (Exception ignored) { p.ksuMod = false; }
            }
            p.ksuLate = "1".equals(probeValue(p.raw, "PROBE_KSU_LATE"));
            p.ksuDir = "1".equals(probeValue(p.raw, "PROBE_KSU_DIR"));
            p.magiskDir = "1".equals(probeValue(p.raw, "PROBE_MAGISK_DIR"));
            p.apDir = "1".equals(probeValue(p.raw, "PROBE_AP_DIR"));
            p.selinux = probeValue(p.raw, "PROBE_SELINUX");
        }
        if (p.ownDaemon) {
            StringBuilder ev = new StringBuilder();
            if (p.ksuMod || p.ksuLate) ev.append("KernelSU late-load");
            else if (p.ksuDir) ev.append("KernelSU 目录");
            else if (p.apDir) ev.append("APatch");
            else if (p.magiskDir) ev.append("Magisk");
            p.temp = true;
            p.detail = "本应用自建 Root 守护（当前开机）"
                    + (ev.length() > 0 ? " / " + ev.toString() : "");
        } else if (p.shellSu) {
            StringBuilder ev = new StringBuilder();
            if (p.ksuMod || p.ksuLate) ev.append("KernelSU late-load");
            else if (p.ksuDir) ev.append("KernelSU");
            else if (p.apDir) ev.append("APatch");
            else if (p.magiskDir) ev.append("Magisk");
            if (p.ghostLockInstalled) {
                if (ev.length() > 0) ev.append(" / ");
                ev.append("GhostLock");
            }
            if (!p.managerInstalled) {
                p.temp = true;
                p.detail = (ev.length() > 0 ? ev.toString() + "；" : "") + "仅 shell 通道可用，当前开机";
            } else {
                p.shellOnly = true;
                p.detail = "shell su 可用，但本应用未获 su（管理器：" + p.managerLabels + "）";
            }
        }
        return p;
    }

    private void maybeRequestShizukuForTempRoot() {
        if (rootOk || rootTemporary || rootShellOnly || rootWaitingShizuku) return;
        if (!ShizukuBridge.isInstalled(this) || !ShizukuBridge.binderAlive()) return;
        if (ShizukuBridge.hasPermission()) return;
        rootWaitingShizuku = true;
        ShizukuBridge.requestPermission(REQ_SHIZUKU);
        if (page == P_HOME || page == P_MODULES) render();
    }

    private static String ksuStateLabel(TempProbe tp) {
        if (tp == null) return "";
        if (!tp.ksuStateReadable) {
            return (tp.raw == null || tp.raw.length() == 0)
                    ? "无法读取（没有可用的 shell 探针）" : "无法读取";
        }
        if (tp.ksuMod) return "已加载（KernelSU late-load）";
        if (tp.ksuDir) return "未加载（检测到 KernelSU 目录）";
        if (tp.apDir) return "非 KernelSU（APatch）";
        if (tp.magiskDir) return "非 KernelSU（Magisk）";
        if (tp.ksuLate) return "未加载";
        return "未加载";
    }

    private static String normalizeSelinux(String raw) {
        String s = raw == null ? "" : raw.trim();
        String l = s.toLowerCase(Locale.ROOT);
        if (l.indexOf("enforc") >= 0) return "强制 (Enforcing)";
        if (l.indexOf("permiss") >= 0) return "宽容 (Permissive)";
        if (l.indexOf("disabled") >= 0) return "禁用";
        if (s.length() == 0 || l.indexOf("unknown") >= 0) return "未知";
        if (s.indexOf("强制") >= 0) return "强制 (Enforcing)";
        if (s.indexOf("宽容") >= 0) return "宽容 (Permissive)";
        return s;
    }

    private String selinuxDisplay() {
        String s = selinuxLive.length() > 0 ? selinuxLive : (dev == null ? "" : dev.selinux);
        return normalizeSelinux(s);
    }

    private String selinuxShort() {
        String s = selinuxDisplay();
        if (s.startsWith("强制")) return "强制";
        if (s.startsWith("宽容")) return "宽容";
        if (s.startsWith("禁用")) return "禁用";
        return "未知";
    }

    private int selinuxColor() {
        String s = selinuxDisplay();
        if (s.startsWith("强制")) return Ui.C_OK;
        if (s.startsWith("宽容")) return Ui.C_WARN;
        if (s.startsWith("禁用")) return Ui.C_DANGER;
        return Ui.C_DIM;
    }

    private String rootShort() {
        if (rootChecking) return "检测中";
        if (tempAutoProbing) return "检测中";
        if (rootOk) return "完整 Root";
        if (rootTemporary) return "临时 Root";
        if (rootShellOnly) return "Shell Root";
        if (rootWaitingShizuku) return "待授权";
        return rootChecked ? "未获取" : "未检测";
    }

    private int rootTone() {
        if (rootOk) return Ui.C_OK;
        if (rootTemporary) return Ui.C_CYAN;
        if (rootShellOnly) return Ui.C_WARN;
        return 0xFF6B7484;
    }

    private String memoryText() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am == null) return "未知";
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            if (info.totalMem <= 0) return "未知";
            double total = info.totalMem / 1073741824.0;
            double free = info.availMem / 1073741824.0;
            return String.format(Locale.US, "%.1f/%.1fG", Math.max(0.0, total - free), total);
        } catch (Throwable e) {
            return "未知";
        }
    }

    private String rootStatusText() {
        if (rootChecking) return "正在检测 Root（如系统弹出授权，请确认）…";
        if (tempAutoProbing) return "正在检测临时 Root（当前开机）…";
        if (!rootChecked) return "尚未检测";
        if (rootOk) return "已检测到完全 Root" + (rootManager.length() > 0 ? "（" + rootManager + "）" : "");
        if (rootTemporary) {
            return "已检测到临时 Root（当前开机）" + (rootTemporaryDetail.length() > 0 ? "：" + rootTemporaryDetail : "");
        }
        if (rootShellOnly) {
            return "已检测到临时/Shell Root（当前开机）" + (rootShellOnlyDetail.length() > 0 ? "：" + rootShellOnlyDetail : "");
        }
        if (rootWaitingShizuku) return "临时 Root 待确认：正在请求 Shizuku 授权…";
        if (rootManagerPackages.length() > 0) {
            return "未获得 Root；检测到 Root 管理器（" + rootManagerPackages + "），本应用未获 su";
        }
        return "未检测到 Root（没有 su 或授权被拒绝）";
    }

    private String deviceReportText() {
        return "提权tools 设备报告\n\n"
                + dev.summary() + "\n"
                + "Root：" + rootStatusText() + "\n"
                + "SELinux（实时）：" + selinuxDisplay() + "\n"
                + "本机授权：" + (hasDeviceAuth() ? "已授权" : "未授权") + "\n";
    }

    private void copyDeviceReport() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("device_report", deviceReportText()));
            Ui.toast(this, "设备指纹/报告已复制");
        } catch (Throwable e) {
            Ui.toast(this, "复制失败");
        }
    }

    private void exportDiagnosticPack() {
        if (!hasDeviceAuth()) {
            Ui.toast(this, "请先完成本机授权");
            goAuth(P_HOME);
            return;
        }
        Ui.toast(this, "正在生成脱敏诊断包…");
        final String summary = rootStatusText() + "\nSELinux：" + selinuxDisplay()
                + "\nRoot 管理器：" + (rootManager.length() == 0 ? "无/未知" : rootManager)
                + "\n本机授权：" + (hasDeviceAuth() ? "已授权" : "未授权");
        new Thread(new Runnable() {
            public void run() {
                File file = null;
                String err = "";
                try { file = DiagnosticPack.build(MainActivity.this, summary); }
                catch (Throwable e) { err = e.getClass().getSimpleName(); }
                final File f = file;
                final String ee = err;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (!alive()) return;
                        if (f == null) {
                            Ui.toast(MainActivity.this, "诊断包生成失败" + (ee.length() > 0 ? "：" + ee : ""));
                        } else {
                            try { DiagnosticPack.share(MainActivity.this, f); }
                            catch (Throwable t) { Ui.toast(MainActivity.this, "无法打开分享面板"); }
                        }
                    }
                });
            }
        }).start();
    }

    private void shareDeviceReport() {
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, "提权tools 设备报告");
            send.putExtra(Intent.EXTRA_TEXT, deviceReportText());
            startActivity(Intent.createChooser(send, "分享设备报告"));
        } catch (Throwable e) {
            Ui.toast(this, "无法打开分享面板");
        }
    }

    private int securityPatchAgeDays() {
        try {
            if (dev == null || dev.securityPatch.length() == 0) return -1;
            Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dev.securityPatch);
            if (d == null) return -1;
            long days = (System.currentTimeMillis() - d.getTime()) / 86400000L;
            return days < 0 ? 0 : (int) Math.min(days, 99999L);
        } catch (Throwable e) {
            return -1;
        }
    }

    private void addEnvLine(LinearLayout card, String label, String value, int color) {
        LinearLayout row = Ui.row(this);
        View dot = new View(this);
        dot.setBackground(Ui.round(color, 4, 0, 0, this));
        row.addView(dot, new LinearLayout.LayoutParams(Ui.dp(this, 6), Ui.dp(this, 6)));
        TextView tv = Ui.tv(this, label + "：" + value, 12, color);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.dp(this, 7);
        row.addView(tv, lp);
        card.addView(row, Ui.mp(this, 5));
    }

    private View buildStatusCenterCard() {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.h2(this, "状态中心"));
        ChannelSupervisor sup = ChannelRuntime.load(this);
        ChannelSupervisor.Channel primary = sup.primary();
        long probeAt = primary == null ? 0L : sup.lastProbeAt(primary);
        String channel;
        if (primary == null || primary == ChannelSupervisor.Channel.NONE) {
            channel = "未探测或无 Root 通道";
        } else {
            ChannelSupervisor.ProbeStatus st = sup.status(primary);
            channel = primary.label() + "（" + (st == null ? "未知" : st.name()) + "）"
                    + (probeAt > 0L ? " · 最近 " + new SimpleDateFormat("MM-dd HH:mm:ss",
                    Locale.US).format(new Date(probeAt)) : " · 尚未探测");
        }
        String engine;
        if (!rootChecked) engine = "尚未检测";
        else if (rootTemporary) {
            if (primary == ChannelSupervisor.Channel.ROOTD) engine = "临时 Root（自建 rootd）";
            else if (primary == ChannelSupervisor.Channel.SHIZUKU_SU) engine = "临时 Root（Shizuku shell su）";
            else if (primary == ChannelSupervisor.Channel.DIRECT_SU) engine = "临时 Root（直接 su）";
            else engine = "临时 Root（" + (rootOwnDaemon ? "自建 rootd" : "Shizuku shell su") + "）";
        }
        else if (rootOk) engine = "外部 su" + (rootManager.length() > 0 ? "（" + rootManager + "）" : "");
        else engine = "未取得 Root";
        String modulesText;
        if (!rootUsable) modulesText = "未读取（需要 Root/Shizuku 通道）";
        else modulesText = (modulesLoading ? "读取中" : modules.size() + " 个（最近一次读取）");
        long deadline = SessionTimer.deadline(this);
        String cleanup;
        if (deadline > 0L) {
            cleanup = SessionWindow.active(deadline, System.currentTimeMillis())
                    ? "限时清理已设至 " + new SimpleDateFormat("HH:mm:ss", Locale.US)
                    .format(new Date(deadline))
                    : "限时清理已到点/等待系统触发";
        } else {
            cleanup = "限时清理未设置";
        }
        cleanup += "；Phoenix " + (PhoenixService.isEnabled(this) ? "已开启" : "关闭");
        DaemonHealth.Snapshot h = DaemonHealth.inspect(RootBootstrap.selfRootDir(this),
                DaemonHealth.PROC_CHECKER, System.currentTimeMillis());
        String daemon = h.healthy ? "健康"
                : (h.pidAlive ? "进程在但心跳/socket 异常" : causeLabel(h.cause));
        StringBuilder sb = new StringBuilder();
        sb.append("通道：").append(channel).append('\n');
        sb.append("引擎：").append(engine).append('\n');
        sb.append("授权：本应用本机授权 1 项；外部管理器授权不读取/不管理\n");
        sb.append("模块：").append(modulesText).append('\n');
        sb.append("清理：").append(cleanup).append('\n');
        sb.append("rootd：").append(daemon).append('\n');
        sb.append("签名校验：").append(AppIntegrity.isOfficial(this) ? "通过" : "未通过").append('\n');
        sb.append("离线主功能：可用；可选 AI 增强：")
                .append(AiSettings.isEnabled(this) ? "开启（只在你确认时联网）" : "关闭");
        TextView tv = Ui.tv(this, sb.toString(), 12.5f, Ui.C_TEXT);
        tv.setTextIsSelectable(true);
        card.addView(tv, Ui.mp(this, 4));
        card.addView(Ui.tv(this,
                "通道/rootd 来自本机最近一次探测记录，可能已经过期；在 Phoenix 页手动探测会刷新。"
                        + "“授权 1 项”只指本应用自己的本机授权，不代表能列出或撤销外部管理器对其他 App 的授权。",
                11.5f, Ui.C_DIM), Ui.mp(this, 4));
        LinearLayout row = Ui.row(this);
        Button phoenix = Ui.smallCapsule(this, "Phoenix 运行中心");
        phoenix.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, PhoenixActivity.class));
            }
        });
        Button guard = Ui.smallCapsule(this, "启动守卫/恢复");
        guard.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, BootGuardActivity.class));
            }
        });
        row.addView(phoenix, Ui.wp(this, 1f, 0));
        row.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        row.addView(guard, Ui.wp(this, 1f, 0));
        card.addView(row, Ui.mp(this, 8));
        return card;
    }

    private static String causeLabel(DaemonHealth.Cause cause) {
        if (cause == null) return "未知";
        switch (cause) {
            case CLEAN: return "正常结束";
            case SHUTDOWN: return "主动关闭";
            case KILLED_OR_OOM: return "可能被终止（非确认 OOM）";
            default: return "未知/未启动";
        }
    }

    private View buildSecurityCleanupCard() {
        LinearLayout card = Ui.card(this);
        LinearLayout header = Ui.row(this);
        header.addView(Ui.h2(this, "安全清理"), Ui.wp(this, 1f, 0));
        TextView info = Ui.tv(this, "ⓘ", 18, Ui.C_DIM);
        info.setGravity(Gravity.CENTER);
        info.setMinWidth(Ui.dp(this, 48));
        info.setMinHeight(Ui.dp(this, 48));
        info.setContentDescription("查看安全清理完整说明");
        info.setClickable(true);
        info.setFocusable(true);
        Ui.attachPressSpring(info);
        info.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showSecurityCleanupInfo(); }
        });
        header.addView(info);
        card.addView(header);

        // 危险操作：红边 + 滑动确认；开关：真实状态 + 原 toggle 逻辑。
        LinearLayout restore = buildCleanupRow("↺", Ui.C_WARN, selinuxColor(), true,
                "恢复 SELinux", "当前 " + selinuxShort() + " · 需滑动确认", true, cleanupArrow());
        restore.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmRestoreSelinux(); }
        });
        card.addView(restore, Ui.mp(this, 8));

        LinearLayout cleanup = buildCleanupRow("⌫", 0xCCFF9A9A, Ui.C_DANGER, true,
                "清理并退出", "停止自建守护 · 需滑动确认", true, cleanupArrow());
        cleanup.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmCleanup(); }
        });
        card.addView(cleanup, Ui.mp(this, 8));

        final boolean notifyOn = RootStatusNotifier.isActuallyEnabled(this);
        final Switch notifySw = buildCleanupSwitch("状态通知", notifyOn);
        cleanupNotifySwitch = notifySw;
        final View.OnClickListener notifyClick = new View.OnClickListener() {
            public void onClick(View v) {
                toggleStatusNotification();
                syncCleanupSwitch(notifySw, RootStatusNotifier.isActuallyEnabled(MainActivity.this));
            }
        };
        notifySw.setOnClickListener(notifyClick);
        LinearLayout notifyRow = buildCleanupRow("◉", 0xFF8AB4F0, notifyOn ? Ui.C_OK : 0xFF5B6474, true,
                "状态通知", notifyOn ? "已开启 · 通知栏常驻" : "已关闭 · 可选", false, notifySw);
        notifyRow.setOnClickListener(notifyClick);
        card.addView(notifyRow, Ui.mp(this, 8));

        final boolean ballOn = FloatingBallService.isEnabled(this) && FloatingBallService.canDraw(this);
        final Switch ballSw = buildCleanupSwitch("悬浮球", ballOn);
        cleanupBallSwitch = ballSw;
        final View.OnClickListener ballClick = new View.OnClickListener() {
            public void onClick(View v) {
                toggleFloatingBall();
                syncCleanupSwitch(ballSw, FloatingBallService.isEnabled(MainActivity.this)
                        && FloatingBallService.canDraw(MainActivity.this));
            }
        };
        ballSw.setOnClickListener(ballClick);
        LinearLayout ballRow = buildCleanupRow("◎", 0xFF7FD0C0, ballOn ? Ui.C_OK : 0xFF5B6474, true,
                "悬浮球", ballOn ? "已开启 · 悬浮显示温度" : "已关闭 · 需悬浮窗权限", false, ballSw);
        ballRow.setOnClickListener(ballClick);
        card.addView(ballRow, Ui.mp(this, 8));

        long deadline = SessionTimer.deadline(this);
        String sessionStatus;
        if (deadline > 0L) {
            sessionStatus = "限时清理 " + new SimpleDateFormat("HH:mm", Locale.US).format(new Date(deadline));
        } else {
            sessionStatus = "未设置限时清理";
        }
        LinearLayout session = buildCleanupRow("◷", 0xFFB7A6E8, deadline > 0L ? Ui.C_CYAN : 0xFF5B6474, true,
                "会话与限时清理", sessionStatus, false, cleanupArrow());
        session.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SessionActivity.class));
            }
        });
        card.addView(session, Ui.mp(this, 8));
        return card;
    }

    /** 紧凑设置行：左图标/状态点 + 标题/可选状态 + 右侧 Switch 或箭头。 */
    private LinearLayout buildCleanupRow(String glyph, int glyphColor, int dotColor, boolean showDot,
                                         String title, String status, boolean danger, View right) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (danger) {
            row.setBackground(Ui.round(0xCC1B1218, 18, 1, 0x99FF8A8A, this));
        } else {
            row.setBackground(new GlassDrawable(this, 18f, GlassDrawable.STYLE_CHIP, 1f));
        }
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 9), Ui.dp(this, 8), Ui.dp(this, 9));
        row.setMinimumHeight(Ui.dp(this, 56));
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(title + (status == null || status.length() == 0 ? "" : "，" + status));
        Ui.attachPressSpring(row);

        FrameLayout iconWrap = new FrameLayout(this);
        iconWrap.addView(Ui.iconBadge(this, glyph, glyphColor, 32f),
                new FrameLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)));
        if (showDot) {
            View dot = new View(this);
            dot.setBackground(Ui.round(dotColor, 4, 0, 0, this));
            iconWrap.addView(dot, new FrameLayout.LayoutParams(
                    Ui.dp(this, 8), Ui.dp(this, 8), Gravity.END | Gravity.TOP));
        }
        row.addView(iconWrap, new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textLp.leftMargin = Ui.dp(this, 10);
        row.addView(texts, textLp);
        TextView titleView = Ui.tv(this, title, 14.5f, Ui.C_TEXT);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(titleView);
        if (status != null && status.length() > 0) {
            TextView statusView = Ui.tv(this, status, 11f, danger ? 0xCCFFB4B4 : Ui.C_DIM);
            statusView.setSingleLine(true);
            statusView.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(statusView, Ui.mp(this, 1));
        }
        if (right != null) {
            LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rightLp.leftMargin = Ui.dp(this, 6);
            row.addView(right, rightLp);
        }
        return row;
    }

    private TextView cleanupArrow() {
        TextView arrow = Ui.tv(this, "›", 20, 0x99FFFFFF);
        arrow.setGravity(Gravity.CENTER);
        arrow.setMinWidth(Ui.dp(this, 28));
        return arrow;
    }

    private Switch buildCleanupSwitch(String description, boolean checked) {
        Switch sw = new Switch(this);
        sw.setChecked(checked);
        sw.setShowText(false);
        sw.setContentDescription(description);
        return sw;
    }

    private void syncCleanupSwitch(Switch sw, boolean on) {
        if (sw != null && sw.isChecked() != on) sw.setChecked(on);
    }

    /** 系统权限/开关被重置后回到首页时，把 Switch 拉回真实状态（不触发 toggle）。 */
    private void syncCleanupSwitches() {
        if (page != P_HOME && page != P_SECURITY) return;
        try {
            syncCleanupSwitch(cleanupNotifySwitch, RootStatusNotifier.isActuallyEnabled(this));
            syncCleanupSwitch(cleanupBallSwitch, FloatingBallService.isEnabled(this)
                    && FloatingBallService.canDraw(this));
        } catch (Throwable ignored) {}
    }

    private void showSecurityCleanupInfo() {
        String msg = "恢复 SELinux 强制模式：将执行 setenforce 1；如果当前没有可用的 Root/shell su 通道，会失败并提示。\n\n"
                + "清理并退出：将停止本应用自建 Root 守护、恢复 SELinux 并按快照还原；已加载的 KernelSU/漏洞链需要重启才能完全退出，本应用不会自动重启设备。\n\n"
                + "状态通知：显示 Root/引擎/SELinux/内存，提供“刷新”和“清理并退出”；应用进程被系统停止后不会自动刷新。通知里的清理只恢复 SELinux 并停自建守护，已加载的内核模块仍需重启才完全退出。\n\n"
                + "悬浮球：需要“显示在其他应用上层”权限；小球显示温度，点按展开 Root/引擎/SELinux/内存与打开/刷新/清理/关闭。它使用前台服务，会在通知栏显示“提权tools 悬浮球”；系统回收进程或你点“关闭悬浮球”后停止。\n\n"
                + "会话与限时清理：打开会话页设置限时清理并查看当前会话；到点后的清理与恢复仍走原有的确认与 Root 边界。";
        try {
            new GlassSheet.Builder(this)
                    .setTitle("安全清理说明")
                    .setMessage(msg)
                    .setPositiveButton("知道了", null)
                    .show();
        } catch (Throwable ignored) {}
    }

    /** 用户从悬浮窗授权页返回但权限仍未获得：明确显示权限受限，而不是静默停住。 */
    private void showOverlayPermissionDenied() {
        new GlassSheet.Builder(this)
                .setTitle("权限受限：未授予悬浮窗权限")
                .setMessage("系统仍不允许提权tools显示在其他应用上层，悬浮球没有开启。\n\n"
                        + "可再次进入系统设置，在“显示在其他应用上层”中允许本应用；"
                        + "不开启悬浮球不影响 Root、诊断、能力包和模块页。")
                .setNegativeButton("关闭", null)
                .setPositiveButton("重新去设置", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        try {
                            FloatingBallService.markPendingEnable(MainActivity.this);
                            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
                            i.setData(Uri.fromParts("package", getPackageName(), null));
                            startActivity(i);
                        } catch (Throwable e) {
                            Ui.toast(MainActivity.this, "无法打开设置，请手动到系统设置允许悬浮窗");
                        }
                    }
                }).show();
    }

    private void toggleFloatingBall() {
        boolean on = FloatingBallService.isEnabled(this);
        if (on) {
            FloatingBallService.setEnabled(this, false);
            FloatingBallService.stop(this);
            Ui.toast(this, "已关闭悬浮球");
            if (page == P_HOME || page == P_SECURITY) render();
            return;
        }
        boolean canDraw = false;
        try { canDraw = Settings.canDrawOverlays(this); } catch (Throwable ignored) {}
        if (!canDraw) {
            new GlassSheet.Builder(this)
                    .setTitle("权限受限：需要悬浮窗权限")
                    .setMessage("悬浮球需要“显示在其他应用上层”权限。\n\n"
                            + "请打开系统的“显示在其他应用上层”设置，允许提权tools；"
                            + "返回本应用后会自动开启，不需要再点一次。\n\n"
                            + "悬浮球是可选的；不开启不影响 Root、诊断、能力包和模块页。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("去设置", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            try {
                                FloatingBallService.markPendingEnable(MainActivity.this);
                                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
                                i.setData(Uri.fromParts("package", getPackageName(), null));
                                startActivity(i);
                            } catch (Throwable e) {
                                Ui.toast(MainActivity.this, "无法打开设置，请手动到系统设置允许悬浮窗");
                            }
                        }
                    }).show();
            return;
        }
        FloatingBallService.setEnabled(this, true);
        FloatingBallService.start(this);
        Ui.toast(this, "正在开启悬浮球…");
        if (page == P_HOME || page == P_SECURITY) render();
    }

    private void toggleStatusNotification() {
        boolean on = RootStatusNotifier.isActuallyEnabled(this);
        if (on) {
            RootStatusNotifier.setEnabled(this, false);
            Ui.toast(this, "已关闭状态通知");
            if (page == P_HOME || page == P_SECURITY) render();
            return;
        }
        if (RootStatusNotifier.isEnabled(this)) {
            // 旧开关还在但通知权限已丢失；先关掉再走授权引导。
            RootStatusNotifier.setEnabled(this, false);
        }
        int targetSdk = 0;
        try { targetSdk = getApplicationInfo().targetSdkVersion; } catch (Throwable ignored) {}
        if (Build.VERSION.SDK_INT >= 33 && targetSdk >= 33) {
            try {
                if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                        != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},
                            REQ_POST_NOTIFICATIONS);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        if (!RootStatusNotifier.notificationsAllowed(this)) {
            showNotificationSettingsDialog();
            return;
        }
        RootStatusNotifier.setEnabled(this, true);
        Ui.toast(this, "已开启状态通知，正在刷新…");
        if (page == P_HOME || page == P_SECURITY) render();
    }

    private void showNotificationSettingsDialog() {
        new GlassSheet.Builder(this)
                .setTitle("权限受限：需要通知权限")
                .setMessage("系统尚未允许本应用发送通知。\n\n"
                        + "请打开系统“应用信息/通知”设置，允许本应用的通知；"
                        + "返回后再点一次“开启状态通知”。\n\n"
                        + "状态通知是可选的，不开启不影响 Root、诊断和能力包功能。")
                .setNegativeButton("取消", null)
                .setPositiveButton("去设置", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        try {
                            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                            i.setData(Uri.fromParts("package", getPackageName(), null));
                            startActivity(i);
                        } catch (Throwable e) {
                            Ui.toast(MainActivity.this, "无法打开设置，请手动到系统设置允许通知");
                        }
                    }
                }).show();
    }

    private void confirmRestoreSelinux() {
        SlideConfirmDialog.show(this, "恢复 SELinux 强制模式？",
                "将执行 setenforce 1；如果当前没有可用的 Root/shell su 通道，会失败并提示。",
                "向右滑动恢复 SELinux",
                new Runnable() {
                    public void run() {
                        SecurityLog.add(MainActivity.this, "cleanup", "restore selinux enforcing");
                        new Thread(new Runnable() {
                            public void run() {
                                EngineGuard.forceEnforcing(MainActivity.this);
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        if (alive()) Ui.toast(MainActivity.this, "已尝试恢复 SELinux 强制模式");
                                    }
                                });
                            }
                        }).start();
                    }
                });
    }

    private void confirmCleanup() {
        SlideConfirmDialog.show(this, "清理痕迹并退出临时 Root？",
                "将停止本应用自建 Root 守护、恢复 SELinux 并按快照还原；已加载的 KernelSU/漏洞链需要重启才能完全退出，本应用不会自动重启设备。",
                "向右滑动清理并退出",
                new Runnable() {
                    public void run() {
                        SecurityLog.add(MainActivity.this, "cleanup", "cleanup and exit requested");
                        new Thread(new Runnable() {
                            public void run() {
                                stopOwnRootDaemon();
                                EngineGuard.restore(MainActivity.this, true);
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        if (alive()) Ui.toast(MainActivity.this, "已清理自建守护/SELinux 痕迹；KernelSU 需重启后完全退出");
                                    }
                                });
                            }
                        }).start();
                    }
                });
    }

    private void stopOwnRootDaemon() {
        RootDaemonClient client = null;
        try {
            if (RootBootstrap.configFile(this).isFile()) {
                client = RootDaemonClient.open(this);
                if (client != null && client.isAlive()) client.shutdownDaemon();
            }
        } catch (Throwable ignored) {
        } finally {
            if (client != null) try { client.close(); } catch (Throwable ignored) {}
        }
    }

    private View buildEnvironmentCard() {
        int score = 0;
        boolean shizuku = false;
        try { shizuku = ShizukuBridge.hasPermission(); } catch (Throwable ignored) {}
        int devOpt = -1;
        try {
            devOpt = Settings.Global.getInt(getContentResolver(),
                    Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0);
        } catch (Throwable ignored) {}
        int patchDays = securityPatchAgeDays();
        String bl = dev.lockedText();
        String sel = selinuxDisplay();

        if (rootOk) score += 25;
        else if (rootTemporary) score += 22;
        else if (rootShellOnly) score += 18;

        boolean blLocked = "锁定".equals(bl);
        boolean blUnlocked = "已解锁".equals(bl);
        if (blLocked) score += 20;
        else if (blUnlocked) score += 0;
        else score += 8;

        if (sel.startsWith("强制")) score += 20;
        else if (sel.startsWith("宽容")) score += 5;
        else if (sel.startsWith("禁用")) score += 5;
        else score += 5;

        if (devOpt == 0) score += 10;
        else score += 5;

        if (patchDays >= 0) {
            if (patchDays <= 90) score += 15;
            else if (patchDays <= 180) score += 8;
            else if (patchDays <= 365) score += 3;
        }
        if (shizuku) score += 10;

        int scoreColor = score >= 80 ? Ui.C_OK : (score >= 55 ? Ui.C_WARN : Ui.C_DANGER);
        LinearLayout card = Ui.cardStatus(this,
                score >= 80 ? GlassDrawable.STYLE_OK : (score >= 55 ? GlassDrawable.STYLE_CHIP : GlassDrawable.STYLE_DANGER));
        card.addView(Ui.h2(this, "环境自检"));
        card.addView(Ui.tv(this, "安全/兼容评分 " + score + "/100", 19, scoreColor), Ui.mp(this, 2));
        card.addView(Ui.tv(this, "只做本机静态检查；分数不是安全保证，Root 与临时 Root 都会降低评分。", 11, Ui.C_DIM), Ui.mp(this, 2));
        addEnvLine(card, "Root", rootShort(), rootTone());
        addEnvLine(card, "Bootloader", bl,
                blLocked ? Ui.C_OK : (blUnlocked ? Ui.C_WARN : Ui.C_DIM));
        addEnvLine(card, "SELinux", sel, selinuxColor());
        String devOptText;
        int devOptColor;
        if (devOpt == 0) { devOptText = "未开启（较安全）"; devOptColor = Ui.C_OK; }
        else if (devOpt == 1) { devOptText = "已开启"; devOptColor = Ui.C_WARN; }
        else { devOptText = "无法读取"; devOptColor = Ui.C_DIM; }
        addEnvLine(card, "开发者选项", devOptText, devOptColor);
        String patchText;
        int patchColor;
        if (patchDays < 0) { patchText = dev.securityPatch.length() == 0 ? "未知" : dev.securityPatch; patchColor = Ui.C_DIM; }
        else {
            patchText = dev.securityPatch + "（约 " + patchDays + " 天前）";
            patchColor = patchDays <= 90 ? Ui.C_OK : (patchDays <= 180 ? Ui.C_WARN : Ui.C_DANGER);
        }
        addEnvLine(card, "安全补丁", patchText, patchColor);
        addEnvLine(card, "Shizuku", shizuku ? "已授权" : "未授权/未运行", shizuku ? Ui.C_OK : Ui.C_DIM);
        return card;
    }

    private CpuGpuBench homeBench;

    /**
     * 控制台首页只保留有限槽位：状态胶囊、CPU/GPU 锁频台、唯一主 CTA、
     * 2x2 核心卡片，以及一条可以横向滚动、不会撑高页面的固定功能条。
     * 设备、环境、清理等细节全部下沉到“安全与清理”二级页。
     */
    private View buildHome() {
        if (homeBench != null) {
            homeBench.dispose();
            homeBench = null;
        }
        LinearLayout c = Ui.page(this);
        List<View> intro = new ArrayList<View>();

        LinearLayout header = Ui.row(this);
        LinearLayout headerText = new LinearLayout(this);
        headerText.setOrientation(LinearLayout.VERTICAL);
        TextView brandTitle = Ui.title(this, I18n.t(this, "提权tools", "Tiquan tools"));
        Ui.glowTitle(brandTitle, this);
        headerText.addView(brandTitle);
        TextView subtitle = Ui.tv(this,
                I18n.t(this, "v0.35.2 · 实验总闸 · 会话伪装 · 边界不变",
                        "v0.35.2 · Experimental gate · Session spoof · Boundaries unchanged"),
                11.5f, 0xAA8E95A5);
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        headerText.addView(subtitle, Ui.mp(this, 2));
        TextView trust = Ui.tv(this,
                officialBuild
                        ? I18n.t(this, "✓ 签名校验通过 · ✓ 离线可用 · ✓ 仅 Root 统计 · ✓ 固定引擎白名单",
                        "✓ Signature OK · ✓ Offline · ✓ Root stats only · ✓ Engine allowlist")
                        : I18n.t(this, "✗ 非官方签名 · 危险功能已禁用",
                        "✗ Unofficial signature · dangerous features disabled"),
                10.5f, officialBuild ? Ui.C_OK : Ui.C_DANGER);
        trust.setSingleLine(true);
        trust.setEllipsize(TextUtils.TruncateAt.END);
        headerText.addView(trust, Ui.mp(this, 2));
        header.addView(headerText, Ui.wp(this, 1f, 0));
        c.addView(header);
        intro.add(header);
        View expBadge = experimentalBadge();
        c.addView(expBadge, Ui.mp(this, 8));
        intro.add(expBadge);

        if (!officialBuild) {
            LinearLayout tampered = Ui.cardStatus(this, GlassDrawable.STYLE_DANGER);
            tampered.addView(Ui.h2(this, "非官方签名"));
            tampered.addView(Ui.tv(this, "当前安装包签名与本应用官方证书不一致，可能被二次打包。危险功能已禁用；请从官方仓库/指定渠道获取安装包。", 13, Ui.C_TEXT), Ui.mp(this, 4));
            c.addView(tampered, Ui.mp(this, 16));
            intro.add(tampered);
        }

        if (!hasDeviceAuth()) {
            LinearLayout warn = Ui.cardStatus(this, GlassDrawable.STYLE_DANGER);
            warn.addView(Ui.h2(this, I18n.t(this, "尚未完成本机授权", "Device authorization required")));
            warn.addView(Ui.tv(this, I18n.t(this,
                            "首次同意不等于本机授权。在线搜索、检测 Root、模块/进程操作前，需要先完成逐设备授权。",
                            "Initial consent is not device authorization. Complete the per-device gate before online search, Root detection, or module/process access."),
                    14, Ui.C_TEXT), Ui.mp(this, 4));
            Button auth = Ui.button(this, I18n.t(this, "授权本机", "Authorize device"), true);
            auth.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { goAuth(P_HOME); }
            });
            warn.addView(auth, Ui.btnLp(this, 10));
            c.addView(warn, Ui.mp(this, 16));
            intro.add(warn);
        } else {
            LinearLayout statusRow = Ui.row(this);
            statusRow.addView(Ui.stateChip(this, "ROOT", rootShort(), rootTone()), Ui.wp(this, 1f, 0));
            statusRow.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
            statusRow.addView(Ui.stateChip(this, "SELinux", selinuxShort(), selinuxColor()), Ui.wp(this, 1f, 0));
            statusRow.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
            statusRow.addView(Ui.stateChip(this, I18n.t(this, "内存", "Memory"), memoryText(), Ui.C_CYAN), Ui.wp(this, 1f, 0));
            statusRow.setClickable(true);
            statusRow.setFocusable(true);
            statusRow.setContentDescription(I18n.t(this, "查看安全、清理与设备环境", "Open safety, cleanup and device environment"));
            Ui.attachPressSpring(statusRow);
            statusRow.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { page = P_SECURITY; render(); }
            });
            c.addView(statusRow, Ui.mp(this, 12));
            intro.add(statusRow);

            if (bootStormResult != null && bootStormResult.suspected) {
                TextView storm = Ui.tv(this, "启动风暴提醒：请到安全与清理查看启动历史。",
                        11.5f, Ui.C_DANGER);
                storm.setPadding(0, Ui.dp(this, 3), 0, Ui.dp(this, 3));
                storm.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) { page = P_SECURITY; render(); }
                });
                c.addView(storm, Ui.mp(this, 6));
                intro.add(storm);
            }

            homeBench = new CpuGpuBench(this, true);
            View benchView = homeBench.build();
            c.addView(benchView, Ui.mp(this, 12));
            intro.add(benchView);

            FeatureBuiltins.registerAll();
            View pinned = FeatureUi.pinnedStrip(this, new Runnable() {
                public void run() { render(); }
            });
            if (pinned != null) {
                c.addView(Ui.tv(this, I18n.t(this, "我的固定", "My pins"), 11f, Ui.C_DIM), Ui.mp(this, 14));
                c.addView(pinned, Ui.mp(this, 6));
                intro.add(pinned);
            }
        }

        // 唯一主 CTA
        LinearLayout action = Ui.card(this);
        action.addView(Ui.h2(this, I18n.t(this, "开始", "Start")));
        final LinearLayout engineCta = buildHomeEngineCta();
        engineCta.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { page = P_SOLUTIONS; render(); }
        });
        LinearLayout.LayoutParams ctaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ctaLp.topMargin = Ui.dp(this, 12);
        action.addView(engineCta, ctaLp);
        intro.add(engineCta);

        // 核心 2×2 卡片；功能更多时进入二级页/注册表，不在此继续堆卡片。
        LinearLayout r1 = Ui.row(this);
        r1.setGravity(Gravity.TOP);
        LinearLayout engine = Ui.largeAction(this, "⚙",
                I18n.t(this, "引擎与模块", "Engines & modules"),
                I18n.t(this, "Root 引擎 / 模块 / 能力包 / 脚本", "Root engine / modules / capability packs / scripts"),
                Ui.C_ACCENT, new View.OnClickListener() {
                    public void onClick(View v) {
                        if (!hasDeviceAuth()) { goAuth(P_HOME); return; }
                        startActivity(new Intent(MainActivity.this, EngineHubActivity.class));
                    }
                });
        LinearLayout toolbox = Ui.largeAction(this, "▦",
                I18n.t(this, "工具箱", "Toolbox"),
                I18n.t(this, "系统硬件 / 日志 / 诊断 / 应用", "Hardware / logs / diagnostics / apps"),
                Ui.C_CYAN, new View.OnClickListener() {
                    public void onClick(View v) {
                        if (!hasDeviceAuth()) {
                            Ui.toast(MainActivity.this, I18n.t(MainActivity.this, "请先完成本机授权", "Complete device authorization first"));
                            goAuth(P_HOME);
                        } else {
                            startActivity(new Intent(MainActivity.this, ToolboxActivity.class));
                        }
                    }
                });
        r1.addView(engine, Ui.wp(this, 1f, 0));
        r1.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 12), 1));
        r1.addView(toolbox, Ui.wp(this, 1f, 0));
        action.addView(r1, Ui.mp(this, 12));
        intro.add(engine);
        intro.add(toolbox);

        LinearLayout r2 = Ui.row(this);
        r2.setGravity(Gravity.TOP);
        LinearLayout safety = Ui.largeAction(this, "🛡",
                I18n.t(this, "安全与清理", "Safety & cleanup"),
                I18n.t(this, "设备指纹 / 环境 / SELinux / 清理", "Device fingerprint / environment / SELinux / cleanup"),
                Ui.C_OK, new View.OnClickListener() {
                    public void onClick(View v) {
                        if (!hasDeviceAuth()) { goAuth(P_HOME); return; }
                        page = P_SECURITY;
                        render();
                    }
                });
        LinearLayout monitor = Ui.largeAction(this, "◔",
                I18n.t(this, "性能监视", "Performance monitor"),
                I18n.t(this, "CPU / GPU / 温度 / 电池趋势", "CPU / GPU / temperature / battery trends"),
                Ui.C_CYAN, new View.OnClickListener() {
                    public void onClick(View v) { page = P_MONITOR; render(); }
                });
        r2.addView(safety, Ui.wp(this, 1f, 0));
        r2.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 12), 1));
        r2.addView(monitor, Ui.wp(this, 1f, 0));
        action.addView(r2, Ui.mp(this, 10));
        intro.add(safety);
        intro.add(monitor);
        c.addView(action, Ui.mp(this, 16));

        TextView foot = Ui.tv(this,
                I18n.t(this, "临时 Root/模块操作可能导致设备损坏、数据丢失或变砖；请只使用来源可信、能核对校验值的方案。",
                        "Temporary root/module operations can damage the device, lose data or brick it; use only trusted schemes with verifiable hashes."),
                11f, Ui.C_DIM);
        foot.setAlpha(0.62f);
        c.addView(foot, Ui.mp(this, 16));

        if (!homeIntroPlayed) {
            homeIntroPlayed = true;
            Ui.staggerIn(this, intro);
        }
        return Ui.scroll(this, c);
    }

    /** 首页只显示摘要；设备指纹、环境自检、状态中心与清理统一收进这个二级页。 */
    private View buildSafetyPage() {
        LinearLayout c = Ui.page(this);
        addBack(c, P_HOME);
        c.addView(Ui.dim(this, I18n.t(this, "本机 · 安全 · 清理", "Device · safety · cleanup")));
        c.addView(Ui.title(this, I18n.t(this, "安全与清理", "Safety & cleanup")));
        c.addView(Ui.tv(this, I18n.t(this,
                        "首页只留高频入口；设备指纹、环境自检和清理操作都放在这里。",
                        "High-frequency entries stay on Console; fingerprint, environment checks and cleanup live here."),
                12, Ui.C_DIM), Ui.mp(this, 2));

        if (!hasDeviceAuth()) {
            LinearLayout warn = Ui.cardStatus(this, GlassDrawable.STYLE_DANGER);
            warn.addView(Ui.h2(this, I18n.t(this, "尚未完成本机授权", "Device authorization required")));
            warn.addView(Ui.tv(this, I18n.t(this,
                            "完成逐设备授权后才能读取环境、检测 Root 与执行清理。",
                            "Complete per-device authorization to read the environment, detect Root and run cleanup."),
                    13, Ui.C_TEXT), Ui.mp(this, 4));
            Button auth = Ui.button(this, I18n.t(this, "授权本机", "Authorize device"), true);
            auth.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { goAuth(P_SECURITY); }
            });
            warn.addView(auth, Ui.btnLp(this, 10));
            c.addView(warn, Ui.mp(this, 14));
        } else {
            LinearLayout devCard = Ui.card(this);
            devCard.addView(Ui.h2(this, I18n.t(this, "设备指纹", "Device fingerprint")));
            TextView summary = Ui.tv(this, dev.summary(), 11.5f, Ui.C_DIM);
            summary.setTextIsSelectable(true);
            devCard.addView(summary, Ui.mp(this, 6));
            devCard.addView(buildReportStrip(), Ui.mp(this, 10));
            c.addView(devCard, Ui.mp(this, 14));
            c.addView(buildEnvironmentCard(), Ui.mp(this, 14));
            c.addView(buildStatusCenterCard(), Ui.mp(this, 14));
            c.addView(buildSecurityCleanupCard(), Ui.mp(this, 14));
        }
        return Ui.scroll(this, c);
    }

    /** 复制、分享、导出诊断包收敛成一条紧凑图标条。 */
    private View buildReportStrip() {
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER);
        row.addView(reportIcon("⧉", I18n.t(this, "复制指纹", "Copy fingerprint"), Ui.C_ACCENT, new Runnable() {
            public void run() { copyDeviceReport(); }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(reportIcon("↗", I18n.t(this, "分享报告", "Share report"), Ui.C_CYAN, new Runnable() {
            public void run() { shareDeviceReport(); }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(reportIcon("⇩", I18n.t(this, "导出脱敏诊断包", "Export redacted pack"), Ui.C_OK, new Runnable() {
            public void run() { exportDiagnosticPack(); }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private View reportIcon(String glyph, final String label, int color, final Runnable click) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setClickable(true);
        box.setFocusable(true);
        box.setContentDescription(label);
        box.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        Ui.attachPressSpring(box);
        box.addView(Ui.iconBadge(this, glyph, color, 40f),
                new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        TextView text = Ui.tv(this, label, 10f, Ui.C_DIM);
        text.setGravity(Gravity.CENTER);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(text, Ui.mp(this, 4));
        box.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { click.run(); }
        });
        return box;
    }

    /**
     * 首页主 CTA：毛玻璃卡片 + 低饱和蓝描边；左侧图标/标题/当前引擎摘要，右侧状态标与箭头。
     * 不整块填充高饱和蓝，点击仍进入 P_SOLUTIONS。
     */
    /** 控制台/引擎页角标：显示当前已启用的实验能力数量，点按直达引擎中心实验总闸。 */
    private TextView experimentalBadge() {
        final int n = Experimental.enabledCount(this);
        final boolean en = I18n.english(this);
        TextView t = Ui.tv(this, I18n.t(this, "实验已开 " + n + "/4", "Experimental on " + n + "/4"),
                10.5f, n > 0 ? Ui.C_WARN : Ui.C_DIM);
        t.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
        t.setBackground(Ui.round(0x22111111, 10, 1, n > 0 ? 0x66FFB74D : 0x335E6E80, this));
        t.setClickable(true);
        t.setFocusable(true);
        t.setContentDescription(I18n.t(this, "实验已开 " + n + "/4，点按打开引擎中心", "Experimental on " + n + "/4, tap to open Engines"));
        Ui.attachPressSpring(t);
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!hasDeviceAuth()) {
                    goAuth(page == P_ENGINE ? P_ENGINE : P_HOME);
                    return;
                }
                startActivity(new Intent(MainActivity.this, EngineHubActivity.class)
                        .putExtra("experiment", "master"));
            }
        });
        return t;
    }

    private LinearLayout buildHomeEngineCta() {
        LinearLayout cta = new LinearLayout(this);
        cta.setOrientation(LinearLayout.HORIZONTAL);
        cta.setGravity(Gravity.CENTER_VERTICAL);
        cta.setBackground(new LayerDrawable(new Drawable[]{
                new GlassDrawable(this, 26f, GlassDrawable.STYLE_CARD, 1f),
                Ui.round(0x00000000, 26, 1, 0x66506E9E, this)}));
        cta.setPadding(Ui.dp(this, 14), Ui.dp(this, 13), Ui.dp(this, 10), Ui.dp(this, 13));
        cta.setMinimumHeight(Ui.dp(this, 76));
        cta.setClickable(true);
        cta.setFocusable(true);
        Ui.attachPressSpring(cta);

        String state = homeEngineState();
        String summary = homeEngineSummary();
        cta.setContentDescription(I18n.t(this, "引擎与方案中心，", "Engines & solutions, ")
                + state + ", " + summary);

        cta.addView(Ui.iconBadge(this, "◇", 0xCC8AB4F0, 44f),
                new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textLp.leftMargin = Ui.dp(this, 12);
        textLp.rightMargin = Ui.dp(this, 8);
        cta.addView(texts, textLp);
        TextView title = Ui.tv(this, I18n.t(this, "引擎与方案中心", "Engines & solutions"),
                16.5f, Ui.C_TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title);
        TextView sub = Ui.tv(this, summary, 11.5f, 0xC0B9C6D8);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(sub, Ui.mp(this, 3));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.END);
        right.setMinimumWidth(Ui.dp(this, 54));
        TextView stateView = Ui.tv(this, state, 10.5f, homeEngineTone());
        stateView.setTypeface(Typeface.DEFAULT_BOLD);
        stateView.setGravity(Gravity.END);
        stateView.setSingleLine(true);
        right.addView(stateView);
        TextView arrow = Ui.tv(this, "›", 22, 0x99FFFFFF);
        arrow.setGravity(Gravity.END);
        right.addView(arrow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        cta.addView(right, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return cta;
    }

    private String homeEngineState() {
        boolean en = I18n.english(this);
        if (rootChecking || tempAutoProbing) return en ? "Checking" : "检测中";
        if (rootWaitingShizuku) return en ? "Awaiting auth" : "待授权";
        if (!rootChecked) return en ? "Not checked" : "未检测";
        if (rootOk) return en ? "Full Root" : "完整 Root";
        if (rootTemporary) return en ? "Temporary Root" : "临时 Root";
        if (rootShellOnly) return "Shell Root";
        if (rootManagerPackages.length() > 0) return en ? "No su" : "无 su";
        return en ? "No Root" : "无 Root";
    }

    private int homeEngineTone() {
        if (rootChecking || tempAutoProbing) return Ui.C_CYAN;
        if (rootWaitingShizuku) return Ui.C_WARN;
        if (!rootChecked) return Ui.C_DIM;
        if (rootOk) return Ui.C_OK;
        if (rootTemporary) return Ui.C_CYAN;
        if (rootShellOnly || rootManagerPackages.length() > 0) return Ui.C_WARN;
        return Ui.C_DIM;
    }

    private String homeEngineSummary() {
        boolean en = I18n.english(this);
        if (rootChecking || tempAutoProbing) return en ? "Checking Root; this card refreshes automatically"
                : "正在检测 Root，结果出来后自动刷新";
        if (rootWaitingShizuku) return en ? "Temporary Root is waiting for Shizuku authorization"
                : "临时 Root 待 Shizuku 授权";
        if (!rootChecked) return en
                ? "Root not checked · GhostLock / self-daemon primary path, KernelSU/APatch/Shizuku compatible"
                : "尚未检测 Root · GhostLock/自建守护主路径，兼容 KernelSU/APatch/Shizuku";
        if (rootOk) {
            return (en ? "Full Root" : "完整 Root")
                    + (rootManager.length() > 0 ? "（" + rootManager + "）" : "")
                    + (en ? " · built-in schemes available" : " · 可执行内置方案");
        }
        if (rootTemporary) return en ? "Temporary Root (current boot) · built-in schemes available"
                : "临时 Root（当前开机）· 可执行内置方案";
        if (rootShellOnly) return en ? "Shell Root (current boot) · limited execution"
                : "Shell Root（当前开机）· 受限执行";
        if (rootManagerPackages.length() > 0) return en ? "No su · detected " + rootManagerPackages
                : "未获得 su · 检测到 " + rootManagerPackages;
        return en ? "Root not obtained · review available schemes and compatibility"
                : "未获取 Root · 查看可用方案与兼容性";
    }

    /** 3 列网格中的单个入口：小图标 + 短标题 + 可选状态点，足够大的点击区与按压反馈。 */
    private LinearLayout buildHomeGridItem(String glyph, String title, int iconColor,
                                           int dotColor, boolean showDot) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        item.setBackground(new GlassDrawable(this, 18f, GlassDrawable.STYLE_CHIP, 1f));
        item.setClipToOutline(true);
        item.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 9));
        item.setMinimumHeight(Ui.dp(this, 76));
        item.setClickable(true);
        item.setFocusable(true);
        item.setContentDescription(title);
        Ui.attachPressSpring(item);

        FrameLayout badgeWrap = new FrameLayout(this);
        badgeWrap.addView(Ui.iconBadge(this, glyph, iconColor, 36f),
                new FrameLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
        if (showDot) {
            View dot = new View(this);
            dot.setBackground(Ui.round(dotColor, 4, 0, 0, this));
            badgeWrap.addView(dot, new FrameLayout.LayoutParams(
                    Ui.dp(this, 8), Ui.dp(this, 8), Gravity.END | Gravity.TOP));
        }
        item.addView(badgeWrap, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));

        TextView label = Ui.tv(this, title, 12.5f, Ui.C_TEXT);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        item.addView(label, Ui.mp(this, 6));
        return item;
    }

    private LinearLayout.LayoutParams homeGridLp() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private View homeGridGap() {
        View gap = new View(this);
        gap.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        return gap;
    }

    private void goAuth(int returnPage) {
        authBack = returnPage;
        page = P_AUTH;
        render();
    }

    // ---------------------------------------------------------------- 逐设备授权

    private View buildAuth() {
        LinearLayout c = Ui.page(this);
        addBack(c, authBack);
        c.addView(Ui.dim(this, "第 2 道门禁 · 逐设备授权"));
        c.addView(Ui.title(this, "授权这台设备"));
        c.addView(Ui.tv(this,
                "完成首次同意后，才能识别本机。下面的授权只在“本机”生效；在线搜索、su 检测 Root、读取模块与进程都依赖它。",
                14, Ui.C_TEXT), Ui.mp(this, 8));

        LinearLayout d = Ui.card(this);
        d.addView(Ui.h2(this, "本机指纹"));
        d.addView(Ui.tv(this, dev.summary(), 12, Ui.C_TEXT), Ui.mp(this, 6));
        c.addView(d, Ui.mp(this, 10));

        LinearLayout w = Ui.card(this);
        w.setBackground(Ui.round(0xCC1B2430, 24, 1, Ui.C_LINE, this));
        w.addView(Ui.tv(this,
                "授权后：\n· 使用 su（由 Root 管理器弹窗授权）检测 Root、读取 /data/adb/modules 与相关进程；\n"
                        + "· 在性能监视页使用 su 读取系统 CPU 等性能数据（首次会请求 Root 管理器授权）；\n"
                        + "· 也可在性能监视页单独申请 Shizuku（ADB）权限读取 CPU；该权限由 Shizuku 管理器弹窗确认，不需要 Root；\n"
                        + "· 方案索引会从公开数据源（如 GitHub）下载方案 Markdown，不会上传设备指纹；仅在你点击“搜索 GitHub”时，把由本机型号/代号/内核组成的可编辑搜索词发送给 GitHub 公开仓库检索（api.github.com）；\n"
                        + "· 某个方案执行成功时，只把该方案的匿名哈希发送到公共计数服务以累加成功次数；不上传设备、账号或安装标识，计数服务仍会看到请求 IP；\n"
                        + "· 按你的点击可运行内置临时 Root 引擎/下载对应公开方案以尝试提权；只处理当前开机内可热启动/热重启的模块，热重启前会确认；执行可能导致设备重启、内核 panic 或变砖，风险自担；\n"
                        + "· 设备不属于您时，需由设备所有者本人知情同意，无需另签书面授权书。",
                14, Ui.C_TEXT));
        c.addView(w, Ui.mp(this, 10));

        final CheckBox c1 = Ui.check(this, "我确认这台设备归我所有，或已取得设备所有者的明确授权");
        final CheckBox c2 = Ui.check(this, "我同意把本机型号/代号/内核（组成可编辑搜索词）发送给 GitHub 公开仓库检索（api.github.com），仅在我点搜索时发送");
        final CheckBox c3 = Ui.check(this, "我理解第三方 Root/漏洞方案可能导致设备损坏、数据丢失或被植入恶意代码，会自行核对来源与校验值");
        c.addView(c1, Ui.mp(this, 8));
        c.addView(c2, Ui.mp(this, 2));
        c.addView(c3, Ui.mp(this, 2));
        c.addView(Ui.tv(this, "方案成功时只匿名上传方案哈希计数，不上传设备、账号或安装标识；详见风险声明。", 12, Ui.C_DIM), Ui.mp(this, 6));

        final Button ok = Ui.button(this, "同意并授权本机", true);
        Ui.setEnabled(ok, false);
        c.addView(ok, Ui.btnLp(this, 12));
        Button cancel = Ui.button(this, "取消", false);
        c.addView(cancel, Ui.btnLp(this, 8));

        final Runnable upd = new Runnable() {
            public void run() {
                Ui.setEnabled(ok, c1.isChecked() && c2.isChecked() && c3.isChecked());
            }
        };
        CompoundButton.OnCheckedChangeListener l = new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean checked) { upd.run(); }
        };
        c1.setOnCheckedChangeListener(l);
        c2.setOnCheckedChangeListener(l);
        c3.setOnCheckedChangeListener(l);

        ok.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!(c1.isChecked() && c2.isChecked() && c3.isChecked())) return;
                JSONObject rec = new JSONObject();
                try {
                    rec.put("action", "device_auth");
                    rec.put("ts", now());
                    rec.put("terms_version", LegalDocs.TERMS_VERSION);
                    rec.put("docs_hash", docsHash);
                    rec.put("install_id", sp.getString("install_id", ""));
                    rec.put("device_model", dev.model);
                    rec.put("device_key", dev.deviceKey());
                    rec.put("network_consent", true);
                } catch (Exception ignored) {}
                sp.edit()
                        .putString("device_auth_key", dev.deviceKey())
                        .putString("device_auth_terms", docsHash)
                        .putString("device_auth_ts", now())
                        .putBoolean("network_consent", true)
                        .putString("device_record", rec.toString())
                        .apply();
                authEpoch++;
                Ui.toast(MainActivity.this, "本机已授权");
                page = authBack;
                render();
            }
        });
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                page = authBack;
                render();
            }
        });
        return Ui.scroll(this, c);
    }

    // ---------------------------------------------------------------- 方案页

    private void openBrand(final SchemeBrand b) {
        if (b == null) return;
        solBrandId = b.id;
        solBrandName = b.name;
        solSchemes.clear();
        solFetching = false;
        solFetched = false;
        solLocalLoading = false;
        solLocalLoaded = false;
        solError = "";
        solUpdateInfo = "";
        solUpdatedAt = 0L;
        solFromCache = false;
        page = P_BRAND;
        render();
    }

    private void fetchBrandSchemes() {
        if (solFetching) return;
        if (!hasDeviceAuth()) {
            solFetched = false;
            solError = "需要先完成本机授权才能联网更新";
            if (page == P_BRAND) render();
            return;
        }
        final String brandId = solBrandId;
        final long epoch = authEpoch;
        solFetching = true;
        solFetched = true;
        solError = "";
        if (page == P_BRAND) render();
        try {
            SchemeIndex.fetch(this, brandId, false, new SchemeIndex.Callback() {
                public void onDone(final SchemeIndex.Result r) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (brandId.equals(solBrandId)) solFetching = false;
                            if (!alive() || epoch != authEpoch || !hasDeviceAuth()) return;
                            if (!brandId.equals(solBrandId)) return;
                            solFetched = true;
                            solSchemes.clear();
                            if (r != null) solSchemes.addAll(r.schemes);
                            solError = r == null ? "读取失败" : (r.error == null ? "" : r.error);
                            solUpdatedAt = r == null ? 0L : r.updatedAt;
                            solFromCache = r != null && r.fromCache;
                            solUpdateInfo = schemeUpdateLabel(solUpdatedAt, solFromCache);
                            if (page == P_BRAND) render();
                        }
                    });
                }
            });
        } catch (Throwable e) {
            solFetching = false;
            solError = "请求失败：" + e.getClass().getSimpleName();
            if (page == P_BRAND) render();
        }
    }

    private void startSchemeSearch() {
        if (solSearching) return;
        final String q = solSearchQuery == null ? "" : solSearchQuery.trim();
        if (q.length() == 0) {
            Ui.toast(this, "请输入机型、代号、内核或 loader");
            return;
        }
        if (!hasDeviceAuth()) {
            goAuth(P_SOLUTIONS);
            return;
        }
        final long epoch = authEpoch;
        solSearching = true;
        solSearchMessage = "正在实时更新全部品牌方案…";
        solSearchResults.clear();
        if (page == P_SOLUTIONS) render();
        new Thread(new Runnable() {
            public void run() {
                final List<Scheme> found = new ArrayList<Scheme>();
                String msg;
                try {
                    List<SchemeIndex.Result> all = SchemeIndex.fetchAllSync(MainActivity.this, true);
                    List<Scheme> pool = new ArrayList<Scheme>();
                    int failed = 0;
                    if (all != null) {
                        for (int i = 0; i < all.size(); i++) {
                            SchemeIndex.Result r = all.get(i);
                            if (r == null) continue;
                            pool.addAll(r.schemes);
                            if (r.error != null && r.error.length() > 0) failed++;
                        }
                    }
                    found.addAll(SchemeIndex.search(pool, q));
                    msg = "已刷新全部品牌，共 " + pool.size() + " 条方案"
                            + (failed > 0 ? "（" + failed + " 个品牌更新失败，使用缓存）" : "")
                            + "；匹配 " + found.size() + " 条";
                } catch (Throwable e) {
                    msg = "搜索失败：" + e.getClass().getSimpleName();
                }
                final String fmsg = msg;
                runOnUiThread(new Runnable() {
                    public void run() {
                        solSearching = false;
                        if (!alive() || epoch != authEpoch || !hasDeviceAuth()) return;
                        solSearchMessage = fmsg;
                        solSearchResults.clear();
                        solSearchResults.addAll(found);
                        if (page == P_SOLUTIONS) render();
                    }
                });
            }
        }, "scheme-live-search").start();
    }

    private static String schemeUpdateLabel(long ms, boolean fromCache) {
        if (ms <= 0L) return "";
        String when = new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(ms));
        return "数据更新于 " + when + (fromCache ? "（本地缓存）" : "");
    }

    private View buildSolutions() {
        solBuiltInReady = GhostRoot.supports(this);
        solProfileRelease = solBuiltInReady ? GhostRoot.currentProfileRelease(this) : "";
        if (solProfileRelease == null) solProfileRelease = "";
        LinearLayout c = Ui.page(this);
        c.addView(Ui.title(this, "引擎与方案中心"));
        c.addView(Ui.dim(this, "内置 GhostLock/自建 Root 守护为主路径；KernelSU/APatch/Shizuku 为可选兼容 · 数据实时更新 · 执行风险自担"), Ui.mp(this, 2));
        c.addView(Ui.dim(this, "本机：" + dev.brand + " " + dev.model + " · 内核 " + dev.kernel), Ui.mp(this, 2));
        addRootEngineStatus(c);
        addRuntimeHubCard(c);

        LinearLayout brandCard = Ui.card(this);
        brandCard.addView(Ui.h2(this, "品牌"));
        brandCard.addView(Ui.tv(this, "先选品牌，再查看该品牌的机型与临时 Root 方案。当前设备品牌置顶。", 12, Ui.C_DIM), Ui.mp(this, 2));
        String pinned = SchemeBrand.idFor(dev.brand, dev.model);
        List<SchemeBrand> brands = SchemeBrand.withPinned(pinned);
        for (int i = 0; i < brands.size(); i++) {
            final SchemeBrand b = brands.get(i);
            Button row = Ui.button(this, b.name + (b.id.equals(pinned) ? "（本机）" : ""), false);
            row.setTextSize(14);
            row.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { openBrand(b); }
            });
            brandCard.addView(row, Ui.btnLp(this, 6));
        }
        c.addView(brandCard, Ui.mp(this, 10));

        LinearLayout searchCard = Ui.card(this);
        searchCard.addView(Ui.h2(this, "实时搜索全部品牌"));
        if (!hasDeviceAuth()) {
            searchCard.addView(Ui.tv(this, "先完成本机授权，才能从公开源实时更新方案索引。", 13, Ui.C_TEXT));
            Button auth = Ui.button(this, "授权本机", true);
            auth.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { goAuth(P_SOLUTIONS); }
            });
            searchCard.addView(auth, Ui.btnLp(this, 10));
        } else {
            searchCard.addView(Ui.tv(this, "输入机型 / 代号 / 内核 / loader。搜索会先从公开源刷新全部品牌索引，再在本机检索匹配。", 12, Ui.C_DIM), Ui.mp(this, 2));
            final EditText q = Ui.edit(this, "例如：Xiaomi 14 / 6.1.138 / GhostLock", false);
            q.setText(solSearchQuery);
            q.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                public void onTextChanged(CharSequence s, int start, int before, int count) {}
                public void afterTextChanged(Editable s) { solSearchQuery = s.toString(); }
            });
            searchCard.addView(q, Ui.mp(this, 6));
            Button go = Ui.button(this, solSearching ? "正在更新全部品牌…" : "实时搜索（刷新全部品牌）", true);
            Ui.setEnabled(go, !solSearching);
            go.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    solSearchQuery = q.getText().toString().trim();
                    startSchemeSearch();
                }
            });
            searchCard.addView(go, Ui.btnLp(this, 8));
            if (solSearchMessage.length() > 0) {
                searchCard.addView(Ui.tv(this, solSearchMessage, 12, Ui.C_WARN), Ui.mp(this, 6));
            }
            if (solSearchResults.size() > 0) {
                searchCard.addView(Ui.tv(this, "匹配结果（" + solSearchResults.size() + "）", 13, Ui.C_DIM), Ui.mp(this, 8));
                int limit = Math.min(solSearchResults.size(), 40);
                for (int i = 0; i < limit; i++) {
                    addSchemeCard(searchCard, solSearchResults.get(i), true);
                }
                if (solSearchResults.size() > limit) {
                    searchCard.addView(Ui.tv(this, "仅显示前 " + limit + " 条；请细化搜索词或进入对应品牌。", 12, Ui.C_DIM), Ui.mp(this, 4));
                }
            }
        }
        c.addView(searchCard, Ui.mp(this, 10));

        Button more = Ui.button(this, "更多导航与检索（Shizuku / KernelSU / GitHub 搜索）", false);
        more.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { page = P_MORE; render(); }
        });
        c.addView(more, Ui.btnLp(this, 10));

        Button src = Ui.button(this, "数据源：awesome-temporary-root", false);
        src.setTextSize(12);
        src.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openUrl(SchemeBrand.REPO_URL); }
        });
        c.addView(src, Ui.btnLp(this, 8));
        c.addView(Ui.tv(this, "方案索引来自公开项目，可能滞后或与本机完整内核不匹配；只对内核精确匹配的方案提供内置引擎执行。执行临时 Root 可能导致设备重启、内核 panic 或变砖，风险自担。", 12, Ui.C_DIM), Ui.mp(this, 6));
        c.addView(Ui.tv(this, "成功时只上传由公开方案信息计算的哈希，用于累加网友自报成功次数；不上传设备、账号或安装标识，计数服务仍会看到请求 IP。自报计数可能重复或误报，不代表已独立验证。", 11, Ui.C_DIM), Ui.mp(this, 4));
        return Ui.scroll(this, c);
    }

    private View buildBrandSchemes() {
        solBuiltInReady = GhostRoot.supports(this);
        solProfileRelease = solBuiltInReady ? GhostRoot.currentProfileRelease(this) : "";
        if (solProfileRelease == null) solProfileRelease = "";
        LinearLayout c = Ui.page(this);
        addBack(c, P_SOLUTIONS);
        final SchemeBrand brand = SchemeBrand.byId(solBrandId);
        c.addView(Ui.title(this, brand != null ? brand.name : solBrandName));
        c.addView(Ui.dim(this, "数据源：awesome-temporary-root · 打开即实时更新，失败回退本地缓存"), Ui.mp(this, 2));
        addRootEngineStatus(c);

        // 先快速展示本地缓存/内置快照，再在后台联网刷新，避免源站不稳时页面长时间空白。
        if (!solLocalLoaded && !solLocalLoading) {
            solLocalLoading = true;
            final String localBrandId = solBrandId;
            new Thread(new Runnable() {
                public void run() {
                    SchemeIndex.Result local = SchemeIndex.cached(MainActivity.this, localBrandId);
                    if (local == null || !local.hasData()) {
                        local = SchemeIndex.seed(MainActivity.this, localBrandId);
                    }
                    final SchemeIndex.Result flocal = local;
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (!localBrandId.equals(solBrandId)) return;
                            solLocalLoading = false;
                            solLocalLoaded = true;
                            if (flocal != null && flocal.hasData() && solSchemes.isEmpty()) {
                                solSchemes.addAll(flocal.schemes);
                                if (solUpdateInfo.length() == 0) {
                                    solUpdateInfo = "已显示本地快照，正在后台更新…";
                                }
                                if (page == P_BRAND) render();
                            }
                        }
                    });
                }
            }, "scheme-local").start();
        }

        if (!hasDeviceAuth()) {
            solFetched = false;
            LinearLayout w = Ui.card(this);
            w.addView(Ui.tv(this, "需要先完成本机授权，才能从公开源更新品牌方案。", 13, Ui.C_TEXT));
            Button auth = Ui.button(this, "授权本机", true);
            auth.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { goAuth(P_BRAND); }
            });
            w.addView(auth, Ui.btnLp(this, 10));
            c.addView(w, Ui.mp(this, 10));
        } else {
            Button refresh = Ui.button(this, solFetching ? "实时更新中…" : "刷新当前品牌", false);
            Ui.setEnabled(refresh, !solFetching);
            refresh.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (!hasDeviceAuth()) { goAuth(P_BRAND); return; }
                    solFetched = false;
                    solError = "";
                    if (!solFetching) fetchBrandSchemes();
                }
            });
            c.addView(refresh, Ui.btnLp(this, 6));
            if (solUpdateInfo.length() > 0) {
                c.addView(Ui.tv(this, solUpdateInfo, 12, Ui.C_DIM), Ui.mp(this, 2));
            }
            if (solFetching) {
                c.addView(Ui.tv(this, "正在实时更新该品牌方案…", 13, Ui.C_WARN), Ui.mp(this, 6));
            }
            if (solError.length() > 0) {
                c.addView(Ui.tv(this, "更新提示：" + solError, 12, Ui.C_WARN), Ui.mp(this, 4));
            }
            if (!solFetching && !solFetched) {
                c.post(new Runnable() {
                    public void run() {
                        if (page == P_BRAND && hasDeviceAuth() && !solFetching && !solFetched) fetchBrandSchemes();
                    }
                });
            }
        }

        if (solSchemes.size() > 0) {
            List<Scheme> ordered = new ArrayList<Scheme>(solSchemes);
            Collections.sort(ordered, new Comparator<Scheme>() {
                public int compare(Scheme a, Scheme b) {
                    int ra = schemeSortRank(a);
                    int rb = schemeSortRank(b);
                    if (ra != rb) return ra < rb ? -1 : 1;
                    String da = a.device == null ? "" : a.device;
                    String db = b.device == null ? "" : b.device;
                    return da.compareToIgnoreCase(db);
                }
            });
            c.addView(Ui.tv(this, "机型与方案（" + ordered.size() + "）", 17, Ui.C_TEXT), Ui.mp(this, 14));
            for (int i = 0; i < ordered.size(); i++) {
                addSchemeCard(c, ordered.get(i), false);
            }
        } else if (!solFetching) {
            c.addView(Ui.tv(this, "没有读到该品牌的方案；可刷新或打开数据源页面查看。",
                    13, Ui.C_DIM), Ui.mp(this, 10));
        }

        if (brand != null && brand.repoUrl.length() > 0) {
            final String repoUrl = brand.repoUrl;
            Button src = Ui.button(this, "打开该品牌数据源", false);
            src.setTextSize(12);
            src.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { openUrl(repoUrl); }
            });
            c.addView(src, Ui.btnLp(this, 10));
        }
        c.addView(Ui.tv(this, "状态是他人报告或上游 profile，不代表本机一定成功。仅与当前内核精确匹配的方案提供“下载并执行”（使用内置适配引擎）；其他方案可查看来源等待适配。执行临时 Root 可能导致设备重启、内核 panic 或变砖，风险自担。", 12, Ui.C_DIM), Ui.mp(this, 6));
        c.addView(Ui.tv(this, "成功时只上传由公开方案信息计算的哈希，用于累加网友自报成功次数；不上传设备、账号或安装标识，计数服务仍会看到请求 IP。自报计数可能重复或误报，不代表已独立验证。", 11, Ui.C_DIM), Ui.mp(this, 4));
        return Ui.scroll(this, c);
    }

    private int schemeSortRank(Scheme s) {
        if (s == null) return 9;
        if (schemeCanRunBuiltIn(s)) return 0;
        if (Scheme.GROUP_HARDWARE.equals(s.statusGroup)) return 1;
        if (Scheme.GROUP_EXPERIMENTAL.equals(s.statusGroup)) return 2;
        if (Scheme.GROUP_PROFILE.equals(s.statusGroup)) return 3;
        if (Scheme.GROUP_UNKNOWN.equals(s.statusGroup)) return 4;
        return 5;
    }

    private boolean schemeCanRunBuiltIn(Scheme s) {
        if (s == null || !solBuiltInReady) return false;
        if (Scheme.GROUP_UNSUPPORTED.equals(s.statusGroup)) return false;
        String rel = solProfileRelease == null ? "" : solProfileRelease.toLowerCase(Locale.US);
        if (rel.length() == 0) return false;
        String build = s.buildKernel == null ? "" : s.buildKernel.toLowerCase(Locale.US);
        String raw = s.rawText == null ? "" : s.rawText.toLowerCase(Locale.US);
        return build.contains(rel) || raw.contains(rel);
    }

    private void addSchemeCard(LinearLayout parent, final Scheme s, boolean showBrand) {
        if (s == null) return;
        boolean executable = schemeCanRunBuiltIn(s);
        LinearLayout card = Ui.card(this);
        String title = (showBrand && s.brandName.length() > 0 ? s.brandName + " · " : "") + s.title();
        if (executable) title += " · 本机内核命中";
        card.addView(Ui.tv(this, title, 15, Ui.C_TEXT));
        String status = s.status;
        if (s.isProfile()) status += " · 上游 profile";
        int sc = Ui.C_DIM;
        if (Scheme.GROUP_HARDWARE.equals(s.statusGroup)) sc = Ui.C_OK;
        else if (Scheme.GROUP_EXPERIMENTAL.equals(s.statusGroup)) sc = Ui.C_WARN;
        else if (Scheme.GROUP_UNSUPPORTED.equals(s.statusGroup)) sc = Ui.C_DANGER;
        card.addView(Ui.tv(this, status, 12, sc), Ui.mp(this, 2));
        if (s.buildKernel.length() > 0) {
            card.addView(Ui.tv(this, "构建 / 内核：" + s.buildKernel, 12, Ui.C_TEXT), Ui.mp(this, 4));
        }
        if (s.loader.length() > 0) {
            card.addView(Ui.tv(this, "Loader：" + s.loader, 12, Ui.C_DIM), Ui.mp(this, 2));
        }
        if (s.isProfile()) {
            card.addView(Ui.tv(this, "上游 profile 仅表示内核候选，不代表已有实机成功证据。", 11, Ui.C_DIM), Ui.mp(this, 2));
        }
        final String countKey = CommunityStats.keyFor(s);
        final TextView countView = Ui.tv(this, "全网匿名自报成功：—（执行成功后显示）", 11, Ui.C_DIM);
        card.addView(countView, Ui.mp(this, 4));
        int cachedCount = CommunityStats.cachedCount(countKey);
        if (cachedCount >= 0) {
            countView.setText(communityCountText(cachedCount));
        }
        if (executable) {
            Button exec = Ui.button(this, rootEngineRunning ? "临时 Root 运行中…" : "下载并执行", true);
            Ui.setEnabled(exec, !rootEngineRunning);
            exec.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { runRootEngine(countKey); }
            });
            card.addView(exec, Ui.btnLp(this, 8));
        }
        LinearLayout links = Ui.row(this);
        if (s.sourceUrl.length() > 0) {
            Button src = Ui.button(this, "来源", false);
            src.setTextSize(12);
            src.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
            src.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { openUrl(s.sourceUrl); }
            });
            links.addView(src, Ui.wp(this, 1f, 0));
        }
        final String mirrorSource = SchemeIndex.mirrorForSource(s.sourceUrl);
        if (mirrorSource != null) {
            Button mirror = Ui.button(this, "镜像", false);
            mirror.setTextSize(12);
            mirror.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
            mirror.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { openUrl(mirrorSource); }
            });
            links.addView(mirror, Ui.wp(this, 0.7f, 0));
        }
        if (s.loaderUrl.length() > 0 && !s.loaderUrl.equals(s.sourceUrl)) {
            Button ld = Ui.button(this, "Loader", false);
            ld.setTextSize(12);
            ld.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
            ld.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { openUrl(s.loaderUrl); }
            });
            links.addView(ld, Ui.wp(this, 1f, 0));
        }
        if (links.getChildCount() > 0) {
            card.addView(links, Ui.mp(this, 6));
        }
        parent.addView(card, Ui.mp(this, 8));
    }

    private static String communityCountText(int count) {
        if (count < 0) return "全网匿名自报成功：暂不可用";
        return "全网匿名自报成功：" + count + " 次";
    }

    private static boolean rootLogLooksSuccessful(String log) {
        if (log == null) return false;
        return log.contains("child is root!")
                || log.contains("temporary root ready")
                || log.contains("KernelSU ready")
                || log.contains("KernelSU module loaded");
    }

    private void addRuntimeHubCard(LinearLayout parent) {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.h2(this, "内置 Runtime 依赖"));
        boolean ghost = GhostRoot.supports(this);
        String reason = GhostRoot.supportReason(this);
        String profile = "";
        try { profile = GhostRoot.currentProfileRelease(this); } catch (Throwable ignored) {}
        if (profile == null) profile = "";
        String ghostText = ghost ? "可用 · profile " + (profile.length() > 0 ? profile : "已匹配") : "不支持：" + (reason == null ? "未知" : reason);
        card.addView(Ui.tv(this, "GhostLock 内核引擎：" + ghostText, 12.5f, ghost ? Ui.C_OK : Ui.C_WARN), Ui.mp(this, 3));

        boolean ksudCached = false;
        try { ksudCached = RootBootstrap.isPinnedKsud(RootBootstrap.defaultKsudFile(this)); } catch (Throwable ignored) {}
        String manager = "";
        try { manager = GhostRoot.findManagerKsud(this); if (manager == null) manager = ""; } catch (Throwable ignored) {}
        String ksudText = (manager.length() > 0 || ksudCached)
                ? (ksudCached ? "官方 ksud 已缓存并校验" : "复用管理器 ksud")
                : "未缓存；向导可联网下载并校验官方 ksud";
        card.addView(Ui.tv(this, "ksud：" + ksudText, 12.5f, (manager.length() > 0 || ksudCached) ? Ui.C_OK : Ui.C_WARN), Ui.mp(this, 3));

        boolean wrapper = false;
        try { wrapper = RootBootstrap.configFile(this).isFile(); } catch (Throwable ignored) {}
        card.addView(Ui.tv(this, "自建 Root 守护：" + (wrapper ? "已准备（当前开机）" : "未准备；向导会在提权前自动准备"), 12.5f, wrapper ? Ui.C_OK : Ui.C_WARN), Ui.mp(this, 3));

        boolean shizuku = false;
        try { shizuku = ShizukuBridge.hasPermission(); } catch (Throwable ignored) {}
        String ext = installedRootManagers();
        card.addView(Ui.tv(this, "外部兼容：Shizuku " + (shizuku ? "已授权" : "未授权/可选")
                + (ext.length() > 0 ? " · 管理器 " + ext : " · 未检测到 KernelSU/APatch 管理器"), 12.5f, Ui.C_DIM), Ui.mp(this, 3));

        Button prepare = Ui.smallCapsule(this, "准备/补齐依赖（ksud + selfroot）");
        prepare.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { prepareRuntimeDependencies(); }
        });
        card.addView(prepare, Ui.mp(this, 8));
        Button wiz = Ui.smallCapsule(this, "打开一键向导");
        wiz.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { startActivity(new Intent(MainActivity.this, EngineWizardActivity.class)); }
        });
        card.addView(wiz, Ui.mp(this, 8));
        parent.addView(card, Ui.mp(this, 10));
    }

    private void prepareRuntimeDependencies() {
        if (!officialBuild) {
            Ui.toast(this, "非官方签名，已禁用依赖准备");
            return;
        }
        Ui.toast(this, "正在准备 ksud / selfroot 依赖…");
        SecurityLog.add(this, "runtime", "prepare dependencies");
        new Thread(new Runnable() {
            public void run() {
                File wrapper = SelfRootSupport.prepare(MainActivity.this, null);
                SecurityLog.add(MainActivity.this, "runtime", wrapper == null ? "dependency prepare failed" : "dependency prepare ok");
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (!alive()) return;
                        Ui.toast(MainActivity.this, wrapper == null
                                ? "依赖未齐全：无法下载或校验 ksud；请检查网络/GitHub 可达性"
                                : "依赖已准备：ksud 已校验，selfroot wrapper 已生成");
                        if (page == P_SOLUTIONS) render();
                    }
                });
            }
        }).start();
    }

    private void addRootEngineStatus(LinearLayout parent) {
        String ledger = engineLedgerSummary();
        if (!rootEngineRunning && rootEngineMessage.length() == 0 && rootEngineLog.length() == 0
                && ledger.length() == 0) return;
        LinearLayout card = Ui.card(this);
        card.addView(Ui.h2(this, "临时 Root 引擎"));
        if (ledger.length() > 0) {
            card.addView(Ui.tv(this, ledger, 11, Ui.C_DIM), Ui.mp(this, 4));
        }
        if (rootEngineRunning) {
            card.addView(Ui.tv(this, "正在运行内置临时 Root 引擎（GhostLock direct）…", 13, Ui.C_WARN), Ui.mp(this, 4));
        }
        if (rootEngineMessage.length() > 0) {
            card.addView(Ui.tv(this, rootEngineMessage, 13, Ui.C_TEXT), Ui.mp(this, 4));
        }
        if (rootEngineLog.length() > 0) {
            String log = rootEngineLog.length() > 2500 ? rootEngineLog.substring(rootEngineLog.length() - 2500) : rootEngineLog;
            TextView lv = Ui.tv(this, log, 11, Ui.C_DIM);
            lv.setBackground(Ui.round(Ui.C_CARD2, 10, 1, Ui.C_LINE, this));
            lv.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
            card.addView(lv, Ui.mp(this, 6));
        }
        parent.addView(card, Ui.mp(this, 10));
    }

    private View buildMoreNav() {
        LinearLayout c = Ui.page(this);
        addBack(c, P_SOLUTIONS);
        c.addView(Ui.title(this, "更多导航与检索"));
        c.addView(Ui.dim(this, "Shizuku / KernelSU 等通用导航与 GitHub 仓库检索；品牌方案在上一级"), Ui.mp(this, 2));

        LinearLayout info = Ui.card(this);
        info.addView(Ui.h2(this, "先核对本机"));
        info.addView(Ui.tv(this,
                "型号：" + dev.brand + " " + dev.model + "\n代号：" + dev.device + "\n内核：" + dev.kernel
                        + "\nBootloader：" + dev.lockedText(), 13, Ui.C_TEXT), Ui.mp(this, 6));
        info.addView(Ui.tv(this, dev.bootloaderUnlocked()
                ? "判断：Bootloader 显示为已解锁，可考虑 Magisk/KernelSU/APatch 等需要改 boot 的路线；解锁通常清数据。"
                : "判断：Bootloader 锁定/未知 —— 不要尝试修补 boot；优先按机型/内核匹配锁定 BL 的临时 Root 项目，或先用 Shizuku（ADB）做免 Root 的 shell 操作。",
                13, Ui.C_WARN), Ui.mp(this, 6));
        c.addView(info, Ui.mp(this, 10));

        LinearLayout list = Ui.card(this);
        list.addView(Ui.h2(this, "公开项目导航（仅供参考）"));
        list.addView(Ui.tv(this, "点击“打开”会在浏览器中打开第三方仓库；请自行核对机型/内核/许可证/校验值。",
                12, Ui.C_DIM), Ui.mp(this, 2));
        for (final Catalog.Entry e : Catalog.all()) {
            LinearLayout row = Ui.row(this);
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView title = Ui.tv(this, e.title, 14, Ui.C_TEXT);
            TextView desc = Ui.tv(this, e.desc + "\n" + e.url, 12, Ui.C_DIM);
            col.addView(title);
            col.addView(desc);
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button open = Ui.button(this, "打开", false);
            open.setTextSize(13);
            open.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
            open.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { openUrl(e.url); }
            });
            row.addView(open, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            list.addView(row, Ui.mp(this, 8));
        }
        c.addView(list, Ui.mp(this, 10));

        final View[] scrollAnchor = new View[1];
        LinearLayout search = Ui.card(this);
        scrollAnchor[0] = search;
        search.addView(Ui.h2(this, "在线检索 GitHub"));
        if (!hasDeviceAuth()) {
            search.addView(Ui.tv(this, "需要先完成本机授权，才能把查询发到 GitHub。", 14, Ui.C_TEXT), Ui.mp(this, 4));
            Button auth = Ui.button(this, "授权本机并允许联网", true);
            auth.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { goAuth(P_MORE); }
            });
            search.addView(auth, Ui.btnLp(this, 10));
        } else {
            search.addView(Ui.tv(this, "搜索词默认由本机代号/型号组成，可编辑；仅在你点“搜索 GitHub”时把查询发送到 api.github.com。只检索公开仓库，不会下载或执行任何代码。", 12, Ui.C_DIM), Ui.mp(this, 2));
            if (searchQuery == null) searchQuery = dev.device + " " + dev.model + " root";
            final EditText q = Ui.edit(this, "搜索词，例如：代号 + root / GhostLock / DirtyFrag", false);
            q.setText(searchQuery);
            q.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                public void onTextChanged(CharSequence s, int start, int before, int count) {}
                public void afterTextChanged(Editable s) { searchQuery = s.toString().trim(); }
            });
            search.addView(q, Ui.mp(this, 8));
            final Button go = Ui.button(this, searching ? "搜索中…" : "搜索 GitHub", true);
            Ui.setEnabled(go, !searching);
            search.addView(go, Ui.btnLp(this, 8));
            if (searchMessage.length() > 0) {
                search.addView(Ui.tv(this, searchMessage, 13, Ui.C_WARN), Ui.mp(this, 6));
            }
            if (repos.size() > 0) {
                TextView resultsHeader = Ui.tv(this, "结果（点“打开”查看仓库；不代表适用于本机）", 13, Ui.C_DIM);
                search.addView(resultsHeader, Ui.mp(this, 8));
                scrollAnchor[0] = resultsHeader;
                for (final Repo r : repos) {
                    LinearLayout row = Ui.row(this);
                    LinearLayout col = new LinearLayout(this);
                    col.setOrientation(LinearLayout.VERTICAL);
                    col.addView(Ui.tv(this, r.name + "  ★" + r.stars, 14, Ui.C_TEXT));
                    if (r.desc.length() > 0) col.addView(Ui.tv(this, r.desc, 12, Ui.C_DIM));
                    col.addView(Ui.tv(this, r.url, 12, Ui.C_ACCENT));
                    row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    Button open = Ui.button(this, "打开", false);
                    open.setTextSize(13);
                    open.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
                    open.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) { openUrl(r.url); }
                    });
                    row.addView(open, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    search.addView(row, Ui.mp(this, 8));
                }
            }
            go.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    searchQuery = q.getText().toString().trim();
                    if (searchQuery.length() == 0) {
                        Ui.toast(MainActivity.this, "请输入搜索词");
                        return;
                    }
                    startSearch();
                }
            });
            // 快捷关键词（只填写，不自动发送）
            if (searchQuery == null) searchQuery = "";
            LinearLayout chips = Ui.row(this);
            String[] quick = {"GhostLock " + dev.device, "DirtyFrag " + dev.device, "CVE-2026-43499 " + dev.device};
            for (int i = 0; i < quick.length; i++) {
                final String qq = quick[i];
                Button chip = Ui.button(this, i == 0 ? "GhostLock" : (i == 1 ? "DirtyFrag" : "CVE-43499"), false);
                chip.setTextSize(12);
                chip.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
                chip.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        searchQuery = qq;
                        q.setText(qq);
                        q.setSelection(qq.length());
                        searchMessage = "";
                        searchJustDone = false;
                    }
                });
                chips.addView(chip, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            search.addView(Ui.tv(this, "快捷关键词（只填入搜索框，还需点“搜索 GitHub”）：", 12, Ui.C_DIM), Ui.mp(this, 8));
            search.addView(chips, Ui.mp(this, 4));
        }
        c.addView(search, Ui.mp(this, 10));

        final ScrollView sv = Ui.scroll(this, c);
        if (searchJustDone && scrollAnchor[0] != null) {
            searchJustDone = false;
            final View target = scrollAnchor[0];
            sv.post(new Runnable() {
                public void run() {
                    View v = target;
                    int top = 0;
                    while (v != null && v != c) {
                        top += v.getTop();
                        if (!(v.getParent() instanceof View)) break;
                        v = (View) v.getParent();
                    }
                    sv.scrollTo(0, Math.max(0, top - Ui.dp(MainActivity.this, 8)));
                }
            });
        }
        return sv;
    }

    private void startSearch() {
        if (searching) return;
        if (!hasDeviceAuth()) {
            goAuth(P_SOLUTIONS);
            return;
        }
        final long epoch = authEpoch;
        final String q = searchQuery;
        searching = true;
        searchMessage = "搜索中…";
        searchJustDone = false;
        if (alive()) render();
        new Thread(new Runnable() {
            public void run() {
                final List<Repo> found = new ArrayList<Repo>();
                String msg;
                try {
                    String url = "https://api.github.com/search/repositories?q=" + Net.urlEncode(q) + "&per_page=10";
                    Net.Resp resp = Net.request("GET", url, null, null, "application/vnd.github+json", 22000);
                    if (!resp.ok()) {
                        String detail = resp.error.length() > 0 ? resp.error : shorten(resp.body, 180);
                        if (resp.code == -1) msg = "GitHub 请求失败：" + detail;
                        else msg = "GitHub 请求失败：HTTP " + resp.code + " " + detail;
                    } else {
                        JSONObject o = new JSONObject(resp.body);
                        JSONArray items = o.optJSONArray("items");
                        if (items != null) {
                            for (int i = 0; i < items.length(); i++) {
                                JSONObject it = items.getJSONObject(i);
                                Repo r = new Repo();
                                r.name = str(it, "full_name");
                                r.desc = str(it, "description");
                                r.url = str(it, "html_url");
                                r.updated = str(it, "updated_at");
                                r.stars = it.optInt("stargazers_count", 0);
                                if (r.url.length() > 0) found.add(r);
                            }
                        }
                        msg = "找到 " + found.size() + " 个公开仓库；结果不代表适用于本机。";
                    }
                } catch (Exception e) {
                    msg = "GitHub 请求/解析失败：" + e.getClass().getSimpleName() + " " + shorten(e.getMessage(), 120);
                }
                final String fmsg = msg;
                runOnUiThread(new Runnable() {
                    public void run() {
                        searching = false;
                        if (!alive() || epoch != authEpoch || !hasDeviceAuth()) return;
                        searchMessage = fmsg;
                        repos.clear();
                        repos.addAll(found);
                        searchJustDone = true;
                        if (page == P_SOLUTIONS) render();
                    }
                });
            }
        }).start();
    }

    private static String str(JSONObject o, String key) {
        try {
            if (o == null || o.isNull(key)) return "";
            return o.optString(key, "");
        } catch (Exception e) {
            return "";
        }
    }

    private static String shorten(String s, int n) {
        if (s == null) return "";
        s = s.replace('\n', ' ').trim();
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }

    private void openUrl(String url) {
        if (url == null || !url.startsWith("https://")) {
            Ui.toast(this, "只允许打开 https 链接");
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Ui.toast(this, "无法打开链接");
        }
    }

    // ---------------------------------------------------------------- 模块与进程

    // ---------------------------------------------------------------- 临时 Root 运行账本

    private int engineLedgerBegin() {
        String boot = BootHistory.currentBootId();
        int attempts = sp == null ? 0 : sp.getInt("engine_attempts", 0);
        String lastBoot = sp == null ? "" : sp.getString("engine_boot", "");
        if (sp != null && boot.length() > 0 && !boot.equals(lastBoot)) attempts = 0;
        attempts++;
        if (sp != null) {
            sp.edit().putString("engine_state", "RUNNING")
                    .putString("engine_boot", boot.length() > 0 ? boot : lastBoot)
                    .putInt("engine_attempts", attempts)
                    .putLong("engine_started", System.currentTimeMillis())
                    .putString("engine_detail", "")
                    .apply();
        }
        return attempts;
    }

    private void engineLedgerFinish(String state, String detail) {
        if (sp == null) return;
        sp.edit().putString("engine_state", state)
                .putString("engine_detail", detail == null ? "" : detail)
                .putLong("engine_finished", System.currentTimeMillis())
                .apply();
    }

    private void engineLedgerVerify(boolean verified) {
        if (sp == null) return;
        if (!"ENGINE_DONE".equals(sp.getString("engine_state", ""))) return;
        String boot = sp.getString("engine_boot", "");
        if (boot.length() > 0 && !boot.equals(BootHistory.currentBootId())) return;
        engineLedgerFinish(verified ? "SUCCESS" : "UNVERIFIED",
                verified ? "Root 已核验可用" : "引擎自报结束，但未核验到可用的 Root 通道");
    }

    /** 上次引擎停在 RUNNING 而进程已重启：标为中断，不能当成成功。 */
    private void markInterruptedEngineRunIfNeeded() {
        if (sp == null) return;
        String state = sp.getString("engine_state", "");
        if ("RUNNING".equals(state) && !rootEngineRunning) {
            engineLedgerFinish("INTERRUPTED", "上次运行未写回结果就被中断（可能重启/崩溃/被杀）");
        }
    }

    private static String rootEngineStateLabel(String state) {
        if (state == null) return "";
        if ("RUNNING".equals(state)) return "运行中";
        if ("ENGINE_DONE".equals(state)) return "引擎结束，待核验 Root";
        if ("SUCCESS".equals(state)) return "成功（Root 已核验）";
        if ("UNVERIFIED".equals(state)) return "引擎自报结束，但未核验到 Root";
        if ("FAILED".equals(state)) return "失败";
        if ("INTERRUPTED".equals(state)) return "上次运行被中断";
        if ("CANCELLED".equals(state)) return "已取消";
        return state;
    }

    private String engineLedgerSummary() {
        if (sp == null) return "";
        String state = sp.getString("engine_state", "");
        if (state == null || state.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("临时 Root 运行账本：");
        String boot = BootHistory.currentBootId();
        String engineBoot = sp.getString("engine_boot", "");
        int attempts = sp.getInt("engine_attempts", 0);
        if (boot.length() > 0 && boot.equals(engineBoot) && attempts > 0) {
            sb.append("本次开机已尝试 ").append(attempts).append(" 次；");
        } else if (attempts > 0 && engineBoot.length() > 0) {
            sb.append("上次开机尝试 ").append(attempts).append(" 次；");
        }
        sb.append("上次：").append(rootEngineStateLabel(state));
        String detail = sp.getString("engine_detail", "");
        if (detail != null && detail.length() > 0) {
            String d = detail.length() > 120 ? detail.substring(0, 120) + "…" : detail;
            sb.append("（").append(d).append("）");
        }
        long ts = sp.getLong("engine_finished", 0L);
        if (ts <= 0L) ts = sp.getLong("engine_started", 0L);
        if (ts > 0L) {
            sb.append(" · ").append(new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(ts)));
        }
        return sb.toString();
    }

    private static String explainExitCode(int code) {
        if (code > 128) {
            int sig = code - 128;
            String name;
            switch (sig) {
                case 6: name = "SIGABRT"; break;
                case 7: name = "SIGBUS"; break;
                case 9: name = "SIGKILL"; break;
                case 11: name = "SIGSEGV"; break;
                case 15: name = "SIGTERM"; break;
                default: name = "信号 " + sig; break;
            }
            return "（" + code + " = 128 + " + sig + "，" + name + "）";
        }
        if (code == 126) return "（126：文件不可执行/权限不足）";
        if (code == 127) return "（127：找不到命令或解释器）";
        if (code == 255) return "（255：工具报告的失败）";
        return "";
    }

    // ---------------------------------------------------------------- 动态证据/启动历史

    private ModuleSafety.RuntimeEvidence collectRuntimeEvidence() {
        List<String> logs = new ArrayList<String>();
        try {
            RootBridge.CmdResult r = RootBridge.runRoot("logcat -d -t 800 -v brief 2>/dev/null", 10000);
            if (r != null && r.ok() && r.out != null && r.out.length() > 0) {
                String[] lines = r.out.split("\n");
                for (int i = 0; i < lines.length; i++) {
                    if (lines[i] != null && lines[i].trim().length() > 0) logs.add(lines[i]);
                }
            }
        } catch (Throwable ignored) {}
        return new ModuleSafety.RuntimeEvidence(BootHistory.load(this), Collections.<String>emptyList(),
                Collections.<String>emptyList(), logs, rootUsable);
    }

    private interface ModuleAuditCallback {
        void onDone(ModuleSafety.AuditReport report, String error);
    }

    /** 只在“运行模块”动作前调用；深读白名单模块脚本，并合并兼容性/运行期证据。 */
    private void runModuleRunAudit(final ModuleAuditCallback cb) {
        if (!hasDeviceAuth() || !rootUsable) {
            if (cb != null) cb.onDone(null, "需要可用的 Root");
            return;
        }
        final long epoch = authEpoch;
        new Thread(new Runnable() {
            public void run() {
                ModuleSafety.AuditReport report = null;
                String err = "";
                try {
                    Set<String> deep = new HashSet<String>(Arrays.asList(
                            HotStartModules.ZYGISK, HotStartModules.VECTOR,
                            HotStartModules.TUNER, HotStartModules.FREEPPS));
                    ModuleProbe.Dump dump = ModuleProbe.load(deep);
                    err = dump.error;
                    saveModuleAutoBackupFromSnapshots(dump.modules);
                    ModuleSafety.Environment env = compatibilityEnvironment();
                    ModuleSafety.RuntimeEvidence runtime = collectRuntimeEvidence();
                    report = ModuleSafety.audit(ModuleSafety.Trigger.MODULE_RUN,
                            dump.modules, env, runtime);
                } catch (Throwable e) {
                    err = "运行前审计失败：" + e.getClass().getSimpleName();
                }
                final ModuleSafety.AuditReport freport = report;
                final String ferr = err;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (!alive() || epoch != authEpoch || !hasDeviceAuth()) return;
                        if (cb != null) cb.onDone(freport, ferr);
                    }
                });
            }
        }, "module-run-audit").start();
    }

    // ---------------------------------------------------------------- 模块开关应急备份

    private static final String MODULE_BACKUP_KEY = "module_state_backup";
    private static final String MODULE_BACKUP_AT = "module_state_backup_at";
    private static final String MODULE_BACKUP_V2_KEY = "module_state_backup_v2";
    private static final String MODULE_BACKUP_V2_AT = "module_state_backup_v2_at";
    private static final String MODULE_BACKUP_AUTO_KEY = "module_state_backup_auto";
    private static final String MODULE_BACKUP_AUTO_AT = "module_state_backup_auto_at";

    private List<ModuleStateSnapshot.Entry> moduleEntries() {
        List<ModuleStateSnapshot.Entry> out = new ArrayList<ModuleStateSnapshot.Entry>();
        for (int i = 0; i < modules.size(); i++) {
            RootBridge.ModuleInfo m = modules.get(i);
            if (m == null || m.id == null || m.id.length() == 0) continue;
            out.add(new ModuleStateSnapshot.Entry(m.id, m.name, m.version, m.enabled));
        }
        return out;
    }

    private String moduleRootChannel() {
        return ModuleStateSnapshot.channelLabel(rootTemporary, rootShellOnly, rootManager);
    }

    /** 只有用户点“备份当前开关”时调用；自动切换只写单独 key，不覆盖本快照。 */
    private void saveModuleStateBackup() {
        if (sp == null) return;
        try {
            long now = System.currentTimeMillis();
            ModuleStateSnapshot.Snapshot snap = ModuleStateSnapshot.capture(now,
                    BootHistory.currentBootId(), moduleRootChannel(), moduleEntries());
            sp.edit().putString(MODULE_BACKUP_V2_KEY, ModuleStateSnapshot.serialize(snap))
                    .putLong(MODULE_BACKUP_V2_AT, now).apply();
        } catch (Throwable ignored) {}
    }

    /** 切换前自动快照：独立 key，保留给将来“撤销本应用最后一次切换”，不会覆盖手工快照。 */
    private void saveModuleAutoBackupFromModules() {
        if (sp == null) return;
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < modules.size(); i++) {
                RootBridge.ModuleInfo m = modules.get(i);
                if (m == null || m.id == null || m.id.length() == 0) continue;
                JSONObject o = new JSONObject();
                o.put("id", m.id);
                o.put("enabled", m.enabled);
                arr.put(o);
            }
            sp.edit().putString(MODULE_BACKUP_AUTO_KEY, arr.toString())
                    .putLong(MODULE_BACKUP_AUTO_AT, System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {}
    }

    private void saveModuleAutoBackupFromSnapshots(List<ModuleSafety.ModuleSnapshot> list) {
        if (sp == null || list == null) return;
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < list.size(); i++) {
                ModuleSafety.ModuleSnapshot m = list.get(i);
                if (m == null) continue;
                String id = m.idOrFolder();
                if (id.length() == 0) continue;
                JSONObject o = new JSONObject();
                o.put("id", id);
                o.put("enabled", m.enabled);
                arr.put(o);
            }
            sp.edit().putString(MODULE_BACKUP_AUTO_KEY, arr.toString())
                    .putLong(MODULE_BACKUP_AUTO_AT, System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {}
    }

    /** 兼容旧版只有 id/enabled 的数组；没有版本元数据，恢复时只做存在性/保护检查。 */
    private ModuleStateSnapshot.Snapshot legacyModuleBackup() {
        if (sp == null) return null;
        try {
            String raw = sp.getString(MODULE_BACKUP_KEY, "");
            if (raw == null || raw.length() == 0) return null;
            JSONArray arr = new JSONArray(raw);
            List<ModuleStateSnapshot.Entry> entries = new ArrayList<ModuleStateSnapshot.Entry>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "");
                if (id.length() == 0) continue;
                entries.add(new ModuleStateSnapshot.Entry(id, o.optString("name", ""),
                        o.optString("version", ""), o.optBoolean("enabled", true)));
            }
            if (entries.isEmpty()) return null;
            return ModuleStateSnapshot.capture(sp.getLong(MODULE_BACKUP_AT, 0L), "",
                    "legacy", entries);
        } catch (Throwable e) {
            return null;
        }
    }

    private void restoreModuleStateBackup() {
        if (!hasDeviceAuth()) {
            Ui.toast(this, "请先完成本机授权");
            return;
        }
        if (sp == null || moduleRestoreBusy) return;
        ModuleStateSnapshot.Snapshot snap = null;
        boolean legacy = false;
        boolean v2Corrupt = false;
        String raw = sp.getString(MODULE_BACKUP_V2_KEY, "");
        if (raw != null && raw.length() > 0) {
            snap = ModuleStateSnapshot.parse(raw);
            if (snap == null) v2Corrupt = true;
        }
        if (snap == null) {
            snap = legacyModuleBackup();
            legacy = snap != null;
        }
        if (snap == null || snap.entries.isEmpty()) {
            Ui.toast(this, "还没有可用的模块开关备份");
            return;
        }
        if (!rootUsable) {
            Ui.toast(this, "当前没有可用的 Root 通道，不能恢复");
            return;
        }
        if (modules.isEmpty()) {
            Ui.toast(this, "先刷新模块列表再恢复");
            return;
        }
        final ModuleStateSnapshot.Snapshot fsnap = snap;
        final boolean flegacy = legacy;
        final ModuleStateSnapshot.Diff diff = ModuleStateSnapshot.preview(fsnap, moduleEntries());
        long ts = fsnap.takenAt;
        String when = ts > 0L ? new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(ts)) : "未知时间";
        String source = flegacy
                ? (v2Corrupt
                ? "旧格式备份（v2 手工快照损坏后回退；不含版本元数据，可能来自旧版自动快照）"
                : "旧格式备份（不含版本元数据，可能来自旧版自动快照）")
                : "手工快照 v2";
        String body = "来源：" + source + "，保存时间：" + when + "。\n"
                + "只写入/移除 disable 标记；不会恢复模块文件；核心模块、已不存在的模块、版本已变化的模块会跳过。\n\n"
                + ModuleStateSnapshot.diffText(diff) + "\n\n"
                + "恢复后通常需要重启或热重启才会生效；临时 Root 冷重启会失效。继续？";
        if (diff.changes.isEmpty()) {
            new GlassSheet.Builder(this)
                    .setTitle("没有可恢复的模块变更")
                    .setMessage(body)
                    .setPositiveButton("关闭", null)
                    .show();
            return;
        }
        final List<ModuleStateSnapshot.Change> plan =
                new ArrayList<ModuleStateSnapshot.Change>(diff.changes);
        final long epoch = authEpoch;
        new GlassSheet.Builder(this)
                .setTitle("恢复模块开关快照？")
                .setMessage(body)
                .setPositiveButton("恢复 " + plan.size() + " 个", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (moduleRestoreBusy) return;
                        moduleRestoreBusy = true;
                        if (page == P_MODULES) render();
                        new Thread(new Runnable() {
                            public void run() {
                                int changed = 0, failed = 0;
                                boolean aborted = false;
                                for (int i = 0; i < plan.size(); i++) {
                                    if (!alive() || epoch != authEpoch || !hasDeviceAuth()) {
                                        aborted = true;
                                        break;
                                    }
                                    ModuleStateSnapshot.Change c = plan.get(i);
                                    if (c == null || c.id.length() == 0
                                            || RootBridge.isProtectedModule(c.id)) continue;
                                    boolean ok;
                                    try {
                                        ok = RootBridge.setModuleEnabled(c.id, c.after);
                                    } catch (Throwable e) {
                                        ok = false;
                                    }
                                    if (ok) changed++;
                                    else failed++;
                                }
                                final int fchanged = changed;
                                final int ffailed = failed;
                                final boolean faborted = aborted;
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        moduleRestoreBusy = false;
                                        if (!alive() || epoch != authEpoch || !hasDeviceAuth()) return;
                                        Ui.toast(MainActivity.this, (faborted ? "恢复被中断：" : "已恢复开关 ")
                                                + fchanged + " 个"
                                                + (ffailed > 0 ? "，失败 " + ffailed + " 个" : ""));
                                        loadModulesAsync();
                                        checkCompatibility();
                                        if (page == P_MODULES) render();
                                    }
                                });
                            }
                        }, "module-backup-restore").start();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void addModuleBackupCard(LinearLayout c) {
        if (!hasDeviceAuth()) return;
        LinearLayout card = Ui.card(this);
        card.addView(Ui.h2(this, "应急配置备份"));
        long v2ts = sp == null ? 0L : sp.getLong(MODULE_BACKUP_V2_AT, 0L);
        long oldts = sp == null ? 0L : sp.getLong(MODULE_BACKUP_AT, 0L);
        long ts = v2ts > 0L ? v2ts : oldts;
        String when = ts > 0L ? new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(ts)) : "";
        String v2raw = sp == null ? "" : sp.getString(MODULE_BACKUP_V2_KEY, "");
        boolean v2ok = v2raw != null && v2raw.length() > 0
                && ModuleStateSnapshot.parse(v2raw) != null;
        String state;
        if (v2ok) state = "上次手工模块开关快照：" + when + "（v2，含版本元数据）";
        else if (v2ts > 0L) state = "v2 手工快照无法解析，建议重新备份；恢复时会回退旧格式备份（若存在，来源以确认框为准）。";
        else if (oldts > 0L) state = "只有旧格式模块开关备份：" + when + "（不含版本，建议重新备份）";
        else state = "还没有备份。备份只记录各模块的启用/停用状态；不会备份或恢复模块文件。";
        card.addView(Ui.tv(this, state, 12, Ui.C_DIM), Ui.mp(this, 2));
        LinearLayout rr = Ui.row(this);
        Button save = Ui.button(this, "备份当前开关", false);
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (modules.isEmpty()) {
                    Ui.toast(MainActivity.this, "先刷新模块列表再备份");
                    return;
                }
                saveModuleStateBackup();
                if (page == P_MODULES) render();
                Ui.toast(MainActivity.this, "已保存手工快照");
            }
        });
        Button restore = Ui.button(this, "恢复上次备份", false);
        Ui.setEnabled(restore, ts > 0L && !modulesLoading && !moduleRestoreBusy && rootUsable);
        restore.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (rootUsable) restoreModuleStateBackup();
            }
        });
        rr.addView(save, Ui.wp(this, 1f, 0));
        rr.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        rr.addView(restore, Ui.wp(this, 1f, 0));
        card.addView(rr, Ui.mp(this, 8));
        card.addView(Ui.tv(this, "手工快照不会被自动切换或运行前快照覆盖；恢复前先显示将修改/跳过清单。核心框架始终跳过；恢复只影响开关标记，不能修复已写坏的文件，也不能保证跨冷重启保留。", 11, Ui.C_DIM), Ui.mp(this, 4));
        c.addView(card, Ui.mp(this, 10));
    }

    private void addModuleUpdateCard(LinearLayout c) {
        if (!hasDeviceAuth()) return;
        LinearLayout card = Ui.card(this);
        card.addView(Ui.h2(this, "模块更新检查（只读）"));
        card.addView(Ui.tv(this, "读取已装模块的 updateJson，只下载小 JSON 并比较 version/versionCode；会访问各模块声明的 HTTPS 主机，显示来源主机/远端版本。不会下载 zipUrl、安装、修改模块或后台轮询。", 12, Ui.C_DIM), Ui.mp(this, 2));
        Button check = Ui.button(this, moduleUpdateBusy ? "正在检查更新…" : "检查已装模块更新（只读）", false);
        Ui.setEnabled(check, !moduleUpdateBusy && rootUsable);
        check.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (rootUsable) runModuleUpdateCheck();
            }
        });
        card.addView(check, Ui.btnLp(this, 6));
        c.addView(card, Ui.mp(this, 10));
    }

    private void addModuleRollbackCard(LinearLayout c) {
        if (!hasDeviceAuth()) return;
        final ModuleRollback.Record rec = ModuleRollback.load(this);
        LinearLayout card = Ui.card(this);
        card.addView(Ui.h2(this, "最近安装回滚（本机记录）"));
        if (rec == null) {
            card.addView(Ui.tv(this,
                    "还没有“唯一新增模块”的成功安装记录。只有安装前后清单恰好新增 1 个 id 时才会记录；"
                            + "更新/重装/不可见或多模块变化不提供猜测式回滚。", 12, Ui.C_DIM), Ui.mp(this, 2));
        } else {
            card.addView(Ui.tv(this,
                    "最近成功安装：" + rec.id + "\n时间："
                            + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                            .format(new Date(rec.installedAt))
                            + "\n只能卸载这个唯一新增的模块；不能恢复被覆盖的旧版本文件，也不能回滚更新。"
                            + "\n回滚后通常需重启才完全生效，本应用不会自动重启。",
                    12.5f, Ui.C_TEXT), Ui.mp(this, 2));
        }
        LinearLayout row = Ui.row(this);
        Button rollback = Ui.button(this, moduleRollbackBusy ? "正在回滚…" : "回滚最近安装", true);
        Ui.setEnabled(rollback, rec != null && rootUsable && !moduleRollbackBusy);
        rollback.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (rec == null) return;
                confirmRollbackLatest(rec);
            }
        });
        Button clear = Ui.button(this, "清空记录", false);
        Ui.setEnabled(clear, rec != null && !moduleRollbackBusy);
        clear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (moduleRollbackBusy) return;
                new GlassSheet.Builder(MainActivity.this)
                        .setTitle("清空回滚记录？")
                        .setMessage("只清除本机保存的“最近安装”记录，不卸载模块，也不影响模块文件。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                ModuleRollback.clear(MainActivity.this);
                                if (page == P_MODULES) render();
                            }
                        }).show();
            }
        });
        row.addView(rollback, Ui.wp(this, 1f, 0));
        row.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        row.addView(clear, Ui.wp(this, 1f, 0));
        card.addView(row, Ui.mp(this, 8));
        c.addView(card, Ui.mp(this, 10));
    }

    private void confirmRollbackLatest(final ModuleRollback.Record rec) {
        if (rec == null || moduleRollbackBusy) return;
        if (!hasDeviceAuth() || !rootUsable) {
            Ui.toast(this, "需要本机授权和可用的 Root/Shizuku 通道");
            return;
        }
        SlideConfirmDialog.show(this, "回滚最近安装？",
                "将调用现有 ksud 卸载最近成功安装的模块：\n" + rec.id
                        + "\n\n· 只卸载这个本应用记录的唯一新增 id；不恢复旧版本文件。"
                        + "\n· 卸载通常不可撤销；核心保护模块会被拒绝。"
                        + "\n· 当前已挂载/进程不保证立刻退出，通常需重启。",
                "向右滑动确认回滚",
                new Runnable() { public void run() { runModuleRollback(rec.id); } });
    }

    private void runModuleRollback(final String expectedId) {
        if (moduleRollbackBusy) return;
        moduleRollbackBusy = true;
        if (page == P_MODULES) render();
        final long epoch = authEpoch;
        new Thread(new Runnable() {
            public void run() {
                final ModuleRollback.Result r =
                        ModuleRollback.rollbackLatest(MainActivity.this, true);
                runOnUiThread(new Runnable() {
                    public void run() {
                        moduleRollbackBusy = false;
                        if (!alive() || epoch != authEpoch || !hasDeviceAuth()) return;
                        new GlassSheet.Builder(MainActivity.this)
                                .setTitle(r != null && r.ok ? "回滚完成" : "回滚未完成")
                                .setMessage(r == null ? "没有返回结果"
                                        : (r.message + (r.id.length() > 0 ? "\n模块：" + r.id : "")))
                                .setPositiveButton("关闭", null).show();
                        if (r != null && r.ok) loadModulesAsync();
                        if (page == P_MODULES) render();
                    }
                });
            }
        }, "module-rollback").start();
    }

    private void addModuleLogCard(LinearLayout c) {
        if (!hasDeviceAuth()) return;
        LinearLayout card = Ui.card(this);
        card.addView(Ui.h2(this, "模块日志聚合（只读）"));
        card.addView(Ui.tv(this,
                "从 logcat（最近 2000 行）或 dmesg 中按模块 id/名称过滤，显示匹配行和少量上下文；"
                        + "不是模块私有日志，也不执行模块脚本。采集失败或没有匹配会明确说明。",
                12, Ui.C_DIM), Ui.mp(this, 2));
        Button pick = Ui.button(this, "选择模块并查看日志", false);
        Ui.setEnabled(pick, rootUsable && modules != null && !modules.isEmpty());
        pick.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showModuleLogPicker(); }
        });
        card.addView(pick, Ui.btnLp(this, 6));
        c.addView(card, Ui.mp(this, 10));
    }

    private void showModuleLogPicker() {
        if (!rootUsable || modules == null || modules.isEmpty()) {
            Ui.toast(this, "先刷新模块列表，并确保有可用 Root 通道");
            return;
        }
        int n = Math.min(modules.size(), 60);
        final String[] labels = new String[n];
        for (int i = 0; i < n; i++) {
            RootBridge.ModuleInfo m = modules.get(i);
            labels[i] = m.name + "（" + m.id + "）";
        }
        new GlassSheet.Builder(this)
                .setTitle("选择模块（只读日志过滤）")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        final RootBridge.ModuleInfo m = modules.get(which);
                        new GlassSheet.Builder(MainActivity.this)
                                .setTitle("日志来源：" + m.id)
                                .setItems(new String[]{"logcat 最近 2000 行", "dmesg"}, new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface dd, int w) {
                                        captureModuleLog(m,
                                                w == 0 ? ModuleLogAggregator.SOURCE_LOGCAT
                                                        : ModuleLogAggregator.SOURCE_DMESG);
                                    }
                                }).show();
                    }
                }).show();
    }

    private void captureModuleLog(final RootBridge.ModuleInfo m, final String source) {
        if (!hasDeviceAuth() || !rootUsable) {
            Ui.toast(this, "需要本机授权和可用的 Root 通道");
            return;
        }
        Ui.toast(this, "正在采集并过滤 " + source + "（固定只读命令）…");
        final long epoch = authEpoch;
        new Thread(new Runnable() {
            public void run() {
                final ModuleLogAggregator.Result r =
                        ModuleLogAggregator.capture(m.id, m.name, source);
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (!alive() || epoch != authEpoch || !hasDeviceAuth()) return;
                        showTextResult("模块日志（只读）", moduleLogText(m, source, r));
                    }
                });
            }
        }, "module-log-capture").start();
    }

    private static String moduleLogText(RootBridge.ModuleInfo m, String source,
                                        ModuleLogAggregator.Result r) {
        StringBuilder sb = new StringBuilder();
        sb.append("模块：").append(m.name).append("（").append(m.id).append("）\n");
        sb.append("来源：").append(source).append('\n');
        if (r == null) {
            sb.append("没有返回结果。");
            return sb.toString();
        }
        sb.append("采集：").append(r.captureOk ? "成功" : "失败").append('\n');
        sb.append("扫描 ").append(r.scannedLines).append(" 行；匹配 ").append(r.matchedLines)
                .append(" 行（去重后 ").append(r.uniqueMatchedLines).append("，重复 ")
                .append(r.duplicatesRemoved).append("）\n");
        sb.append("级别：错误 ").append(r.errorCount).append(" / 警告 ").append(r.warningCount)
                .append(" / 信息 ").append(r.infoCount).append(" / 调试 ").append(r.debugCount)
                .append(" / 未知 ").append(r.unknownCount).append('\n');
        if (r.limited) sb.append("采集受限：结果可能不完整。\n");
        if (r.truncated) sb.append("输出因行数/单行上限被截断。\n");
        if (r.notice.length() > 0) sb.append("说明：").append(r.notice).append('\n');
        sb.append("\n").append(r.found ? r.text()
                : "没有匹配到该模块 id/名称；不表示模块没有问题或没有日志。");
        sb.append("\n\n限制：只过滤 logcat/dmesg 中包含 id 或名称的行；不读取模块私有日志文件，"
                + "不执行模块脚本；上下文窗口最多 ±1 行。");
        return sb.toString();
    }

    private void runModuleUpdateCheck() {
        if (moduleUpdateBusy) return;
        if (!hasDeviceAuth()) {
            Ui.toast(this, "请先完成本机授权");
            return;
        }
        if (!rootUsable) {
            Ui.toast(this, "需要可用的 Root/Shizuku 通道读取模块");
            return;
        }
        moduleUpdateBusy = true;
        if (page == P_MODULES) render();
        Ui.toast(this, "正在读取模块并检查 updateJson（不下载）…");
        final long epoch = authEpoch;
        new Thread(new Runnable() {
            public void run() {
                StringBuilder out = new StringBuilder();
                try {
                    ModuleProbe.Dump dump = ModuleProbe.load(Collections.<String>emptySet());
                    if (dump == null) {
                        out.append("模块读取：无返回");
                    } else {
                        if (dump.error != null && dump.error.length() > 0) {
                            out.append("模块读取提示：").append(dump.error).append("\n");
                        }
                        if (dump.modules == null || dump.modules.isEmpty()) {
                            out.append("模块读取：为空或无法读取（需要已授权的 Root/Shizuku shell su）。");
                        } else {
                            int checked = 0;
                            for (int i = 0; i < dump.modules.size(); i++) {
                                ModuleSafety.ModuleSnapshot m = dump.modules.get(i);
                                if (m == null) continue;
                                String u = m.props == null ? "" : m.props.get("updateJson");
                                if (u == null) u = "";
                                u = u.trim();
                                if (u.length() == 0) continue;
                                if (checked >= 16) {
                                    out.append("\n…已检查 16 个模块，其余含 updateJson 的模块本次省略。");
                                    break;
                                }
                                checked++;
                                String id = m.idOrFolder();
                                String cv = m.props == null ? "" : m.props.get("version");
                                String cc = m.props == null ? "" : m.props.get("versionCode");
                                String nm = m.props == null ? "" : m.props.get("name");
                                out.append("\n【").append(id).append("（")
                                        .append(nm == null || nm.length() == 0 ? id : nm)
                                        .append("）】\n");
                                out.append("当前：version=").append(cv == null ? "" : cv)
                                        .append("，versionCode=").append(cc == null ? "" : cc).append("\n");
                                if (!u.startsWith("https://") || !UrlPolicy.isAllowedEndpoint(u)) {
                                    out.append("无法判断：updateJson 必须是允许的 HTTPS 地址（不访问本机回环/明文地址）。\n");
                                    continue;
                                }
                                Net.Resp resp = Net.request("GET", u, null, null, "application/json", 8000);
                                if (resp == null) {
                                    out.append("无法判断：网络无响应\n");
                                    continue;
                                }
                                if (!resp.ok()) {
                                    out.append("无法判断：HTTP ").append(resp.code)
                                            .append(resp.error.length() > 0 ? "（" + resp.error + "）" : "")
                                            .append("\n");
                                    continue;
                                }
                                if (resp.body.length() > ModuleUpdateCheck.MAX_FETCH_BYTES) {
                                    out.append("无法判断：updateJson 超过 256KB 上限\n");
                                    continue;
                                }
                                ModuleUpdateCheck.Info info = ModuleUpdateCheck.check(resp.body, u, cv, cc);
                                if (!info.ok) {
                                    out.append("无法判断：").append(info.error).append("\n");
                                    continue;
                                }
                                out.append("来源主机：").append(info.sourceHost.length() > 0 ? info.sourceHost : "未知")
                                        .append("；远端版本：").append(info.remoteVersion)
                                        .append("（versionCode=").append(info.remoteCode).append("）\n");
                                if (info.zipHost.length() > 0) {
                                    out.append("zipUrl 主机：").append(info.zipHost);
                                    if (info.zipHost.length() > 0 && !info.zipHost.equals(info.sourceHost)) {
                                        out.append("（与 updateJson 主机不同，请核对）");
                                    }
                                    out.append("\n");
                                }
                                if (!info.comparable) {
                                    out.append("无法比较版本：").append(info.error).append("\n");
                                } else if (info.hasUpdate) {
                                    out.append("发现新版本（比较依据：")
                                            .append(info.comparisonWasVersionCode ? "versionCode" : "version")
                                            .append("）；本工具不会下载/安装。\n");
                                } else {
                                    out.append("未发现更新（比较依据：")
                                            .append(info.comparisonWasVersionCode ? "versionCode" : "version")
                                            .append("）。\n");
                                }
                                if (info.changelog.length() > 0) {
                                    out.append("更新说明（截断）：").append(info.changelog).append("\n");
                                }
                            }
                            if (checked == 0) {
                                out.append("没有模块声明 updateJson；无需检查。");
                            }
                        }
                    }
                    out.append("\n只读检查：不下载 zipUrl、不安装/修改模块、不轮询。更新说明是远端 JSON 文本，不能当作可信指令。");
                } catch (Throwable e) {
                    out.append("\n检查失败：").append(e.getClass().getSimpleName());
                }
                final String text = out.toString();
                runOnUiThread(new Runnable() {
                    public void run() {
                        moduleUpdateBusy = false;
                        if (!alive() || epoch != authEpoch || !hasDeviceAuth()) return;
                        showTextResult("模块更新检查（只读）", text);
                        if (page == P_MODULES) render();
                    }
                });
            }
        }, "module-update-check").start();
    }

    private void showTextResult(String title, String body) {
        String shown = body == null ? "" : body;
        if (shown.length() > 60000) shown = shown.substring(0, 60000) + "\n…（内容过长，仅显示前 60000 字）";
        new GlassSheet.Builder(this)
                .setTitle(title)
                .setMessage(shown)
                .setPositiveButton("关闭", null)
                .show();
    }

    // ---------------------------------------------------------------- 模块 ZIP 预检（不安装）

    private void pickModuleZipForAudit() {
        if (!hasDeviceAuth()) {
            Ui.toast(this, "请先完成本机授权");
            return;
        }
        if (zipAuditBusy) return;
        if (moduleZipExpectedView != null) {
            moduleZipExpectedHash = moduleZipExpectedView.getText() == null
                    ? "" : moduleZipExpectedView.getText().toString().trim();
        }
        if (moduleZipExpectedHash.length() > 0 && !ModuleSafety.isSha256Hex(moduleZipExpectedHash)) {
            Ui.toast(this, "预期 SHA-256 格式错误：需要 64 位十六进制");
            return;
        }
        try {
            getSharedPreferences("module_zip", MODE_PRIVATE).edit()
                    .putString("expected_sha256", moduleZipExpectedHash).commit();
        } catch (Throwable ignored) {}
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/octet-stream", "*/*"});
            startActivityForResult(intent, REQ_PICK_MODULE_ZIP);
        } catch (Throwable e) {
            Ui.toast(this, "无法打开文件选择器：" + e.getClass().getSimpleName());
        }
    }

    private void auditModuleZip(final Uri uri) {
        if (zipAuditBusy) return;
        deletePendingModuleZip();
        final String expectedForAudit = moduleZipExpectedHash;
        zipAuditBusy = true;
        if (page == P_MODULES) render();
        Ui.toast(this, "正在只读审计模块 ZIP（不安装）…");
        new Thread(new Runnable() {
            public void run() {
                final long epoch = authEpoch;
                ModuleSafety.AuditReport report = null;
                String err = "";
                File tmp = null;
                File keep = null;
                try {
                    System.gc();
                    tmp = new File(getCacheDir(), "module-audit-" + System.currentTimeMillis() + ".zip");
                    InputStream in = getContentResolver().openInputStream(uri);
                    if (in == null) throw new IllegalStateException("无法打开 ZIP 内容");
                    FileOutputStream out = new FileOutputStream(tmp);
                    long total = 0L;
                    try {
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            total += n;
                            if (total > ModuleSafety.MAX_ZIP_BYTES) {
                                throw new IllegalStateException("ZIP 超过审计上限");
                            }
                            out.write(buf, 0, n);
                        }
                    } finally {
                        try { in.close(); } catch (Throwable ignored) {}
                        try { out.close(); } catch (Throwable ignored) {}
                    }
                    List<ModuleSafety.ModuleSnapshot> installed = Collections.emptyList();
                    if (rootUsable) {
                        ModuleProbe.Dump dump = ModuleProbe.load(Collections.<String>emptySet());
                        if (dump != null && dump.modules != null) installed = dump.modules;
                        if (dump != null && dump.error != null && dump.error.length() > 0 && err.length() == 0) {
                            err = "已装模块采集提示：" + dump.error;
                        }
                    }
                    report = expectedForAudit.length() > 0
                            ? ModuleSafety.auditZipStrict(tmp, ModuleSafety.Trigger.MODULE_INSTALL,
                                    installed, compatibilityEnvironment(), expectedForAudit)
                            : ModuleSafety.auditZip(tmp, ModuleSafety.Trigger.MODULE_INSTALL,
                                    installed, compatibilityEnvironment());
                    if (report != null) {
                        keep = tmp;
                        tmp = null;
                    }
                } catch (Throwable e) {
                    err = "ZIP 预检失败：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                } finally {
                    if (tmp != null) try { tmp.delete(); } catch (Throwable ignored) {}
                }
                final ModuleSafety.AuditReport freport = report;
                final File fzip = keep;
                String shaTmp = "";
                try { if (keep != null) shaTmp = ModuleSafety.sha256File(keep); } catch (Throwable ignored) {}
                final String fsha = shaTmp;
                final String ferr = err;
                final long fepoch = epoch;
                runOnUiThread(new Runnable() {
                    public void run() {
                        zipAuditBusy = false;
                        if (!alive() || fepoch != authEpoch || !hasDeviceAuth()) {
                            if (fzip != null) try { fzip.delete(); } catch (Throwable ignored) {}
                            return;
                        }
                        if (freport != null && fzip != null) {
                            pendingModuleZip = fzip;
                            pendingModuleZipSha256 = fsha;
                        }
                        showZipAuditDialog(freport, ferr, fzip);
                        if (page == P_MODULES) render();
                    }
                });
            }
        }, "module-zip-audit").start();
    }

    private void showZipAuditDialog(final ModuleSafety.AuditReport report, String error,
                                    final File zip) {
        String body = auditFindingsText(report, error);
        if (zip != null) {
            try {
                body = "ZIP SHA-256：" + ModuleSafety.sha256File(zip)
                        + "\n（安装前会再次复算该值并强制比对；不一致将拒绝安装。）" + "\n"
                        + (moduleZipExpectedHash.length() == 0
                        ? "未填写预期 SHA-256：只做预检哈希展示与安装前复算。"
                        : (report != null && report.hashVerified
                        ? "已填写预期 SHA-256，且与 ZIP 实际哈希一致。"
                        : "已填写预期 SHA-256，但校验未通过；本次不能安装。"))
                        + "\n\n" + body;
            } catch (Throwable ignored) {}
        }
        final boolean canInstall = report != null && zip != null && rootUsable
                && (moduleZipExpectedHash.length() == 0 || report.hashVerified);
        if (report != null) {
            body += "\n本次预检为只读，未安装或执行脚本；结果仍是启发式，不能保证无害或兼容。"
                    + (canInstall
                    ? "\n\n当前有可用的 Root/Shizuku 通道：如继续，点“安装模块”后会再次确认并把该 ZIP 交给 ksud。"
                    : "\n\n当前没有可用的 Root 通道，因此只能预检，不能在本应用安装。");
        }
        AlertDialog.Builder b = new GlassSheet.Builder(this)
                .setTitle(canInstall ? "模块 ZIP 预检 / 安装" : "模块 ZIP 预检")
                .setMessage(body.length() > 6000 ? body.substring(0, 6000) + "…" : body);
        if (canInstall) {
            b.setPositiveButton("安装模块", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    confirmModuleInstall(zip);
                }
            });
            b.setNegativeButton("关闭", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { deletePendingModuleZip(); }
            });
            b.setOnCancelListener(new DialogInterface.OnCancelListener() {
                public void onCancel(DialogInterface d) { deletePendingModuleZip(); }
            });
        } else {
            b.setPositiveButton("关闭", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { deletePendingModuleZip(); }
            });
            b.setOnCancelListener(new DialogInterface.OnCancelListener() {
                public void onCancel(DialogInterface d) { deletePendingModuleZip(); }
            });
        }
        b.show();
    }

    private void confirmModuleInstall(final File zip) {
        if (zip == null || !zip.isFile()) {
            Ui.toast(this, "安装文件已失效，请重新选择 ZIP 预检");
            deletePendingModuleZip();
            return;
        }
        SlideConfirmDialog.show(this, "确认安装模块？",
                "将调用本机 ksud，把刚才审计过的 ZIP 安装为 KernelSU 模块。\n\n"
                        + "· 安装前请确认来源可信；预检/兼容性结果不能保证无害。\n"
                        + "· 安装通常需要重启或按模块要求重启相关进程后生效；本应用不会自动重启。\n"
                        + "· 临时 Root 冷重启后失效，但模块文件和脚本可能留在 /data/adb。",
                "向右滑动确认安装模块",
                new Runnable() { public void run() { installModuleZip(zip); } },
                new Runnable() { public void run() { deletePendingModuleZip(); } });
    }

    private void installModuleZip(final File zip) {
        if (moduleInstallBusy) {
            Ui.toast(this, "已有模块安装在进行");
            return;
        }
        if (!hasDeviceAuth() || !rootUsable) {
            Ui.toast(this, "需要先完成本机授权并获得可用 Root");
            deletePendingModuleZip();
            return;
        }
        final String expectedSha = pendingModuleZipSha256;
        moduleInstallBusy = true;
        Ui.toast(this, "正在通过 ksud 安装模块…");
        if (page == P_MODULES) render();
        final long epoch = authEpoch;
        new Thread(new Runnable() {
            public void run() {
                final ModuleInstaller.Result res =
                        ModuleInstaller.install(MainActivity.this, zip, expectedSha, true);
                deletePendingModuleZip();
                runOnUiThread(new Runnable() {
                    public void run() {
                        moduleInstallBusy = false;
                        if (!alive() || epoch != authEpoch || !hasDeviceAuth()) return;
                        SecurityLog.add(MainActivity.this, "module",
                                "install " + (res != null && res.ok ? "ok" : "failed"));
                        if (res != null && res.ok) {
                            loadModulesAsync();
                            checkCompatibility();
                            new GlassSheet.Builder(MainActivity.this)
                                    .setTitle("模块已安装")
                                    .setMessage(res.message
                                            + (res.output.length() > 0
                                            ? "\n\nksud 输出尾部：\n" + (res.output.length() > 2000
                                            ? res.output.substring(res.output.length() - 2000) : res.output) : ""))
                                    .setPositiveButton("关闭", null).show();
                        } else {
                            new GlassSheet.Builder(MainActivity.this)
                                    .setTitle("模块安装失败")
                                    .setMessage((res == null ? "没有返回结果" : res.message)
                                            + (res != null && res.output.length() > 0
                                            ? "\n\nksud 输出尾部：\n" + (res.output.length() > 2000
                                            ? res.output.substring(res.output.length() - 2000) : res.output) : ""))
                                    .setPositiveButton("关闭", null).show();
                        }
                        if (page == P_MODULES) render();
                    }
                });
            }
        }, "module-install").start();
    }

    private void deletePendingModuleZip() {
        File f = pendingModuleZip;
        pendingModuleZip = null;
        pendingModuleZipSha256 = null;
        if (f != null) try { f.delete(); } catch (Throwable ignored) {}
    }

    private void addModuleZipAuditCard(LinearLayout c) {
        if (!hasDeviceAuth()) return;
        LinearLayout card = Ui.card(this);
        card.addView(Ui.h2(this, "模块 ZIP 预检 / 安装"));
        card.addView(Ui.tv(this, "先选择模块 ZIP 只读审计脚本、结构及与已装模块的兼容冲突；当前有 Root/Shizuku 时，审计后还会二次确认，才可调用 ksud 安装。安全检测只在这个动作触发。", 12, Ui.C_DIM), Ui.mp(this, 2));
        if (moduleZipExpectedHash.length() == 0) {
            try {
                moduleZipExpectedHash = getSharedPreferences("module_zip", MODE_PRIVATE)
                        .getString("expected_sha256", "");
            } catch (Throwable ignored) {}
        }
        final EditText expected = Ui.edit(this, "预期 SHA-256（可选，64 位十六进制）", false);
        expected.setText(moduleZipExpectedHash);
        moduleZipExpectedView = expected;
        expected.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) {
                moduleZipExpectedHash = s == null ? "" : s.toString().trim();
            }
        });
        card.addView(expected, Ui.mp(this, 6));
        card.addView(Ui.tv(this, "留空：只展示并复算预检哈希；填写：安装前必须与来源提供的 SHA-256 一致，不一致会拒绝安装。", 11.5f, Ui.C_DIM), Ui.mp(this, 2));
        Button pick = Ui.button(this, zipAuditBusy ? "正在预检…" : "选择 ZIP 做预检", false);
        Ui.setEnabled(pick, !zipAuditBusy);
        pick.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!zipAuditBusy) pickModuleZipForAudit();
            }
        });
        card.addView(pick, Ui.btnLp(this, 6));
        c.addView(card, Ui.mp(this, 10));
    }

    // ---------------------------------------------------------------- 模块兼容性（常驻）

    private ModuleSafety.Environment compatibilityEnvironment() {
        String manager = rootManager == null ? "" : rootManager;
        String detail = ((rootTemporaryDetail == null ? "" : rootTemporaryDetail) + " "
                + (rootShellOnlyDetail == null ? "" : rootShellOnlyDetail)).toLowerCase(Locale.US);
        if (manager.length() == 0) {
            if (detail.indexOf("kernelsu") >= 0 || detail.indexOf("ghostlock") >= 0) manager = "KernelSU";
            else if (detail.indexOf("apatch") >= 0) manager = "APatch";
            else if (detail.indexOf("magisk") >= 0) manager = "Magisk";
        }
        String mode = rootTemporary ? "late-load" : (rootShellOnly ? "shell" : "su");
        List<String> abis = new ArrayList<String>();
        if (Build.SUPPORTED_ABIS != null) {
            for (int i = 0; i < Build.SUPPORTED_ABIS.length; i++) {
                if (Build.SUPPORTED_ABIS[i] != null) abis.add(Build.SUPPORTED_ABIS[i]);
            }
        }
        return new ModuleSafety.Environment(manager, mode, Build.VERSION.SDK_INT, abis);
    }

    private void checkCompatibility() {
        if (compatibilityChecking || !hasDeviceAuth() || !rootUsable) return;
        final long epoch = authEpoch;
        compatibilityChecking = true;
        if (page == P_MODULES || page == P_ENGINE) render();
        new Thread(new Runnable() {
            public void run() {
                ModuleProbe.Dump dump = null;
                String err = "";
                List<ModuleSafety.Finding> findings = new ArrayList<ModuleSafety.Finding>();
                try {
                    dump = ModuleProbe.load(Collections.<String>emptySet());
                    err = dump.error;
                    if (dump.modules != null && !dump.modules.isEmpty()) {
                        findings.addAll(ModuleSafety.compatibility(dump.modules, compatibilityEnvironment()));
                    } else if (err.length() == 0) {
                        err = "没有读到模块元数据";
                    }
                } catch (Throwable e) {
                    err = "兼容性检查失败：" + e.getClass().getSimpleName();
                }
                final String ferr = err;
                final List<ModuleSafety.Finding> ff = findings;
                runOnUiThread(new Runnable() {
                    public void run() {
                        compatibilityChecking = false;
                        if (!alive() || epoch != authEpoch) return;
                        compatibilityError = ferr == null ? "" : ferr;
                        compatibilityCheckedAt = System.currentTimeMillis();
                        compatibilityFindings.clear();
                        compatibilityFindings.addAll(ff);
                        if (page == P_MODULES || page == P_ENGINE) render();
                    }
                });
            }
        }, "module-compat").start();
    }

    private static String compatibilitySeverityLabel(ModuleSafety.Severity sev) {
        if (sev == null) return "提示";
        switch (sev) {
            case CRITICAL: return "严重";
            case HIGH: return "高";
            case MEDIUM: return "中";
            case LOW: return "低";
            default: return "提示";
        }
    }

    private static int compatibilitySeverityColor(ModuleSafety.Severity sev) {
        if (sev == null) return Ui.C_DIM;
        switch (sev) {
            case CRITICAL:
            case HIGH: return Ui.C_DANGER;
            case MEDIUM: return Ui.C_WARN;
            case LOW: return Ui.C_ACCENT;
            default: return Ui.C_DIM;
        }
    }

    private static String compatibilityModules(ModuleSafety.Finding f) {
        if (f == null || f.modules == null || f.modules.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < f.modules.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(f.modules.get(i));
        }
        return sb.toString();
    }

    private void addCompatibilityCard(LinearLayout c) {
        if (!hasDeviceAuth()) return;
        LinearLayout card = Ui.card(this);
        card.addView(Ui.h2(this, "模块兼容性（常驻检查）"));
        if (!rootUsable) {
            card.addView(Ui.tv(this, "获得可用的 Root 后，会自动读取模块元数据检查 ID、Zygisk/Xposed 提供者、system 覆盖和配置文件冲突。", 12, Ui.C_DIM), Ui.mp(this, 2));
        } else if (compatibilityChecking) {
            card.addView(Ui.tv(this, "正在检查模块兼容性…", 13, Ui.C_WARN), Ui.mp(this, 2));
        } else {
            if (compatibilityFindings.isEmpty()) {
                card.addView(Ui.tv(this, "未发现已知的模块兼容性冲突。", 13, Ui.C_OK), Ui.mp(this, 2));
            } else {
                card.addView(Ui.tv(this, "发现 " + compatibilityFindings.size() + " 条兼容性提示：", 13, Ui.C_TEXT), Ui.mp(this, 2));
                int limit = Math.min(compatibilityFindings.size(), 10);
                for (int i = 0; i < limit; i++) {
                    ModuleSafety.Finding f = compatibilityFindings.get(i);
                    String mods = compatibilityModules(f);
                    card.addView(Ui.tv(this, "[" + compatibilitySeverityLabel(f.severity) + "] "
                            + (mods.length() > 0 ? mods + "：" : "") + f.message, 12,
                            compatibilitySeverityColor(f.severity)), Ui.mp(this, 2));
                }
                if (compatibilityFindings.size() > limit) {
                    card.addView(Ui.tv(this, "仅显示前 " + limit + " 条。", 11, Ui.C_DIM), Ui.mp(this, 2));
                }
            }
            if (compatibilityError.length() > 0) {
                card.addView(Ui.tv(this, "读取提示：" + compatibilityError, 11, Ui.C_WARN), Ui.mp(this, 2));
            }
        }
        card.addView(Ui.tv(this, "兼容性检查会随模块读取和操作前自动运行；它不扫描脚本正文，脚本安全审计只在刷入临时 Root、刷入模块或运行模块时触发。", 11, Ui.C_DIM), Ui.mp(this, 4));
        Button again = Ui.button(this, "重新检测兼容性", false);
        Ui.setEnabled(again, rootUsable && !compatibilityChecking);
        again.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (rootUsable) {
                    checkCompatibility();
                }
            }
        });
        card.addView(again, Ui.btnLp(this, 6));
        c.addView(card, Ui.mp(this, 10));
    }

    private View buildModules() {
        LinearLayout c = Ui.page(this);
        addBack(c, P_HOME);
        c.addView(Ui.title(this, "模块与进程"));
        c.addView(Ui.dim(this, "需要本机授权 + 可用的 Root（直接 su，或已授权的 Shizuku shell su）。这里只处理当前开机内可热启动/热重启的模块；临时 Root 引擎在方案页/超级引擎页按你的点击执行。"), Ui.mp(this, 2));

        if (!hasDeviceAuth()) {
            LinearLayout w = Ui.card(this);
            w.addView(Ui.tv(this, "需要先完成本机授权，才能检测 Root 并读取 /data/adb/modules。", 14, Ui.C_TEXT));
            Button auth = Ui.button(this, "授权本机", true);
            auth.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { goAuth(P_MODULES); }
            });
            w.addView(auth, Ui.btnLp(this, 10));
            c.addView(w, Ui.mp(this, 12));
            return Ui.scroll(this, c);
        }

        LinearLayout rootCard = Ui.card(this);
        rootCard.addView(Ui.h2(this, "Root 状态"));
        rootCard.addView(Ui.tv(this, rootStatusText(), 14, Ui.C_TEXT), Ui.mp(this, 4));
        if (rootKsuState.length() > 0) {
            rootCard.addView(Ui.tv(this, "KernelSU： " + rootKsuState, 12, Ui.C_DIM), Ui.mp(this, 2));
        }
        if (installedRootManagerPackageForOpen().length() > 0) {
            Button openManager = Ui.button(this, "打开 Root 管理器授权", false);
            openManager.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { openRootManagerAuthorization(); }
            });
            rootCard.addView(openManager, Ui.btnLp(this, 6));
        }
        LinearLayout rr = Ui.row(this);
        Button check = Ui.button(this, rootChecking ? "检测中…" : "检测 Root", true);
        Ui.setEnabled(check, !rootChecking);
        check.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!rootChecking) checkRoot();
            }
        });
        Button refresh = Ui.button(this, "刷新模块/进程", false);
        Ui.setEnabled(refresh, rootUsable && !modulesLoading);
        refresh.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (rootUsable) loadModulesAsync();
            }
        });
        rr.addView(check, Ui.wp(this, 1f, 0));
        rr.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        rr.addView(refresh, Ui.wp(this, 1f, 0));
        rootCard.addView(rr, Ui.mp(this, 10));
        c.addView(rootCard, Ui.mp(this, 10));
        addCompatibilityCard(c);
        addModuleZipAuditCard(c);
        addModuleBackupCard(c);
        addModuleUpdateCard(c);
        addModuleRollbackCard(c);
        addModuleLogCard(c);

        if (!rootChecked && !rootChecking) {
            c.addView(Ui.tv(this, "点“检测 Root”后，系统可能弹出 Root 管理器的授权框；拒绝也没有关系。",
                    13, Ui.C_DIM), Ui.mp(this, 8));
        }

        if (rootChecked && rootUsable) {
            if (rootTemporary || rootShellOnly) {
                LinearLayout w = Ui.card(this);
                if (rootOwnDaemon) {
                    w.addView(Ui.tv(this, "当前 Root 由本应用自建 Root 守护提供（当前开机）"
                            + (rootTemporaryDetail.length() > 0 ? "：" + rootTemporaryDetail : ""), 14, Ui.C_TEXT));
                    w.addView(Ui.tv(this, "模块与进程可直接通过该守护读取，不依赖 Shizuku 或外部 Root 管理器；临时 Root 在冷重启后失效。",
                            13, Ui.C_DIM), Ui.mp(this, 6));
                } else {
                    w.addView(Ui.tv(this, "当前 Root 只有 shell 通道可用（当前开机）"
                            + (rootTemporaryDetail.length() > 0 ? "：" + rootTemporaryDetail : (rootShellOnlyDetail.length() > 0 ? "：" + rootShellOnlyDetail : "")),
                            14, Ui.C_TEXT));
                    w.addView(Ui.tv(this, "模块与进程会通过已授权的 Shizuku shell su 读取；临时 Root 在冷重启后失效。",
                            13, Ui.C_DIM), Ui.mp(this, 6));
                }
                c.addView(w, Ui.mp(this, 10));
            }
        } else if (rootChecked && !rootOk) {
            LinearLayout w = Ui.card(this);
            w.addView(Ui.tv(this, "没有检测到可用的 Root。可以先到“临时 Root 方案”页查找按机型/内核匹配的公开项目；"
                    + "取得临时 Root 后回到本页刷新。如果已安装 Shizuku 且已授权，本应用会尝试通过 shell su 识别临时 Root。", 14, Ui.C_TEXT));
            Button solutions = Ui.button(this, "去方案页", true);
            solutions.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { page = P_SOLUTIONS; render(); }
            });
            w.addView(solutions, Ui.btnLp(this, 10));
            c.addView(w, Ui.mp(this, 10));
        }

        if (rootUsable) {
            if (modulesLoading) {
                c.addView(Ui.tv(this, modulesMessage.length() > 0
                        ? modulesMessage : "正在读取模块与相关进程…", 14, Ui.C_TEXT), Ui.mp(this, 12));
            } else {
                c.addView(Ui.tv(this, "模块（" + modules.size() + "）", 17, Ui.C_TEXT), Ui.mp(this, 14));
                Button moduleLog = Ui.smallCapsule(this, "查看模块操作日志");
                moduleLog.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) { showModuleOperationLog(); }
                });
                c.addView(moduleLog, Ui.mp(this, 6));
                if (modules.size() == 0) {
                    c.addView(Ui.tv(this, modulesMessage.length() > 0 ? modulesMessage : "没有读到模块。", 13, Ui.C_DIM), Ui.mp(this, 4));
                }
                for (final RootBridge.ModuleInfo m : modules) {
                    LinearLayout card = Ui.card(this);
                    card.addView(Ui.tv(this, m.name, 15, Ui.C_TEXT));
                    card.addView(Ui.tv(this, m.id + (m.version.length() > 0 ? " · " + m.version : "")
                            + (m.enabled ? " · 已启用" : " · 已停用"), 12, m.enabled ? Ui.C_DIM : Ui.C_WARN), Ui.mp(this, 2));
                    if (RootBridge.isProtectedModule(m.id)) {
                        card.addView(Ui.tv(this, "核心框架模块，已保护，不在本页启停。", 12, Ui.C_WARN), Ui.mp(this, 4));
                    } else {
                        Button b = Ui.button(this, m.enabled ? "停用" : "启用", m.enabled ? 0xFF5A2424 : Ui.C_ACCENT);
                        b.setTextSize(13);
                        b.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
                        b.setLayoutParams(new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                        b.setOnClickListener(new View.OnClickListener() {
                            public void onClick(View v) { confirmToggle(m); }
                        });
                        LinearLayout row = Ui.row(this);
                        row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
                        row.addView(b);
                        Button un = Ui.button(this, "卸载", 0xFF5A2424);
                        un.setTextSize(13);
                        un.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
                        un.setLayoutParams(new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                        un.setOnClickListener(new View.OnClickListener() {
                            public void onClick(View v) { confirmUninstall(m); }
                        });
                        row.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
                        row.addView(un);
                        card.addView(row, Ui.mp(this, 6));
                    }
                    c.addView(card, Ui.mp(this, 8));
                }
                c.addView(Ui.tv(this, "相关进程（只读）", 17, Ui.C_TEXT), Ui.mp(this, 15));
                if (processes.size() == 0) {
                    c.addView(Ui.tv(this, procsMessage.length() > 0 ? procsMessage : "未发现匹配的相关进程。", 13, Ui.C_DIM), Ui.mp(this, 4));
                } else {
                    LinearLayout pc = Ui.card(this);
                    StringBuilder sb = new StringBuilder();
                    for (String p : processes) {
                        if (sb.length() > 0) sb.append("\n");
                        sb.append(p);
                    }
                    pc.addView(Ui.tv(this, sb.toString(), 12, Ui.C_TEXT));
                    c.addView(pc, Ui.mp(this, 8));
                }
            }
        }
        return Ui.scroll(this, c);
    }

    /** 临时 Root 优先：启动/返回首页时自动探测 Shizuku shell su，不让 ROOT 一直停在“尚未检测”。 */
    private void maybeAutoProbeTempRoot() {
        if (!consentValid() || !hasDeviceAuth()) return;
        if (rootChecked || rootChecking || tempAutoProbing || tempAutoProbeDone) return;
        if (!ShizukuBridge.isInstalled(this) || !ShizukuBridge.binderAlive() || !ShizukuBridge.hasPermission()) return;
        tempAutoProbing = true;
        tempAutoProbeDone = true;
        final long epoch = authEpoch;
        new Thread(new Runnable() {
            public void run() {
                TempProbe tp = null;
                try { tp = probeTempRoot(); } catch (Throwable ignored) {}
                final TempProbe f = tp;
                runOnUiThread(new Runnable() {
                    public void run() {
                        tempAutoProbing = false;
                        if (!alive() || epoch != authEpoch || rootChecked || rootChecking || f == null) return;
                        boolean temp = f.temp;
                        if (!temp) return;
                        rootChecked = true;
                        rootOk = false;
                        rootTemporary = true;
                        rootTemporaryDetail = f.detail;
                        rootShellOnly = false;
                        rootShellOnlyDetail = "";
                        rootOwnDaemon = f.ownDaemon;
                        rootKsuState = ksuStateLabel(f);
                        rootManager = f.managerLabels;
                        rootManagerPackages = f.managerLabels;
                        rootUsable = true;
                        selinuxLive = normalizeSelinux(f.selinux);
                        RootBridge.setTempRootPreferred(rootUsable);
                        if (page == P_HOME || page == P_MODULES) render();
                        if (rootUsable) {
                            loadModulesAsync();
                            checkCompatibility();
                        }
                    }
                });
            }
        }).start();
    }

    private void checkRoot() {
        if (rootChecking) return;
        if (!hasDeviceAuth()) { goAuth(authBack); return; }
        final long epoch = authEpoch;
        rootChecking = true;
        rootChecked = false;
        rootOk = false;
        rootUsable = false;
        rootManager = "";
        rootTemporary = false;
        rootTemporaryDetail = "";
        rootKsuState = "";
        rootOwnDaemon = false;
        rootManagerPackages = "";
        rootShellOnly = false;
        rootShellOnlyDetail = "";
        modules.clear();
        processes.clear();
        modulesMessage = "";
        procsMessage = "";
        if (alive()) render();
        new Thread(new Runnable() {
            public void run() {
                boolean ok2;
                String mgr2;
                try {
                    ok2 = RootBridge.isRootAvailable();
                    mgr2 = ok2 ? RootBridge.rootManager() : "";
                } catch (Exception e) {
                    ok2 = false;
                    mgr2 = "";
                }
                TempProbe tp = null;
                if (!ok2) {
                    try {
                        tp = probeTempRoot();
                    } catch (Throwable ignored) {}
                    if (mgr2.length() == 0) mgr2 = installedRootManagers();
                } else if (mgr2.length() == 0) {
                    String pkgs = installedRootManagers();
                    if (pkgs.length() > 0) mgr2 = pkgs;
                }
                final boolean ok = ok2;
                final String mgr = mgr2;
                final boolean temp = tp != null && tp.temp;
                final String tempDetail = tp == null ? "" : tp.detail;
                final boolean shellOnly = tp != null && tp.shellOnly;
                final String shellDetail = tp == null ? "" : tp.detail;
                final String ksuState = ksuStateLabel(tp);
                final boolean ownDaemon = tp != null && tp.ownDaemon;
                final String managerPackages = ok ? "" : mgr2;
                final boolean usable = ok || temp || shellOnly;
                String sel2 = tp == null ? "" : tp.selinux;
                if (sel2.length() == 0 && ok2) {
                    try {
                        RootBridge.CmdResult sr = RootBridge.runRootDirect("getenforce 2>/dev/null", 4000);
                        if (sr != null) sel2 = sr.out.trim();
                    } catch (Throwable ignored) {}
                }
                final String selinux = normalizeSelinux(sel2);
                runOnUiThread(new Runnable() {
                    public void run() {
                        rootChecking = false;
                        if (!alive() || epoch != authEpoch || !hasDeviceAuth()) return;
                        rootChecked = true;
                        rootOk = ok;
                        rootUsable = usable;
                        rootManager = mgr;
                        rootTemporary = temp;
                        rootTemporaryDetail = tempDetail;
                        rootKsuState = ksuState;
                        rootOwnDaemon = ownDaemon;
                        rootManagerPackages = managerPackages;
                        rootShellOnly = shellOnly;
                        rootShellOnlyDetail = shellDetail;
                        if (selinux.length() > 0) selinuxLive = selinux;
                        RootBridge.setTempRootPreferred(temp || shellOnly);
                        if (rootRecheckAfterShizuku) {
                            rootRecheckAfterShizuku = false;
                            rootChecked = false;
                            rootUsable = false;
                            rootOk = false;
                            rootTemporary = false;
                            rootShellOnly = false;
                            RootBridge.setTempRootPreferred(false);
                            tempAutoProbeDone = false;
                            maybeAutoProbeTempRoot();
                            return;
                        }
                        if (page == P_HOME || page == P_MODULES) render();
                        if (usable && hasDeviceAuth() && epoch == authEpoch) {
                            loadModulesAsync();
                            checkCompatibility();
                        } else maybeRequestShizukuForTempRoot();
                    }
                });
            }
        }).start();
    }

    private void loadModulesAsync() {
        if (modulesLoading) return;
        if (!hasDeviceAuth()) return;
        final long epoch = authEpoch;
        modulesLoading = true;
        modulesMessage = "";
        procsMessage = "";
        if (page == P_MODULES) render();
        new Thread(new Runnable() {
            public void run() {
                List<RootBridge.ModuleInfo> ms;
                List<String> ps;
                try {
                    ms = RootBridge.listModules();
                    ps = RootBridge.listProcesses();
                } catch (Exception e) {
                    ms = new ArrayList<RootBridge.ModuleInfo>();
                    ps = new ArrayList<String>();
                }
                final List<RootBridge.ModuleInfo> fms = ms;
                final List<String> fps = ps;
                final String mm = fms.isEmpty() ? "未读取到模块（可能 /data/adb/modules 为空或 su 被拒绝）。" : "";
                final String pm = fps.isEmpty() ? "未发现匹配的相关进程。" : "";
                runOnUiThread(new Runnable() {
                    public void run() {
                        modulesLoading = false;
                        if (!alive() || epoch != authEpoch || !hasDeviceAuth()) return;
                        modules.clear();
                        modules.addAll(fms);
                        processes.clear();
                        processes.addAll(fps);
                        modulesMessage = mm;
                        procsMessage = pm;
                        if (rootUsable && hasDeviceAuth()) checkCompatibility();
                        if (page == P_MODULES) render();
                    }
                });
            }
        }).start();
    }

    private void confirmToggle(final RootBridge.ModuleInfo m) {
        if (RootBridge.isProtectedModule(m.id)) {
            Ui.toast(this, "核心框架模块，已保护");
            return;
        }
        if (!hasDeviceAuth()) {
            Ui.toast(this, "请先完成本机授权");
            return;
        }
        saveModuleAutoBackupFromModules();
        SlideConfirmDialog.show(this,
                (m.enabled ? "停用" : "启用") + "模块？",
                "模块：" + m.name + "（" + m.id + "）\n\n"
                        + "· 只写入或移除 disable 文件；通常要重启后才真正生效。\n"
                        + "· 临时 Root 在重启后会失效。\n"
                        + "· 不兼容的模块可能影响系统稳定性；请确认来源可信。\n\n"
                        + "这是系统修改：写入后本应用会回读当前模块状态并记录日志；"
                        + "若结果异常请在模块页用快照恢复。",
                "向右滑动" + (m.enabled ? "停用" : "启用"),
                new Runnable() {
                    public void run() {
                        final long epoch = authEpoch;
                        modulesLoading = true;
                        modulesMessage = "正在写入…";
                        if (page == P_MODULES) render();
                        new Thread(new Runnable() {
                            public void run() {
                                boolean ok;
                                try {
                                    ok = RootBridge.setModuleEnabled(m.id, !m.enabled);
                                } catch (Exception e) {
                                    ok = false;
                                }
                                final boolean fok = ok;
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        modulesLoading = false;
                                        if (!alive() || epoch != authEpoch || !hasDeviceAuth()) return;
                                        SecurityLog.add(MainActivity.this, "module",
                                                (m.enabled ? "disable " : "enable ") + m.id
                                                        + (fok ? " ok" : " failed"));
                                        Ui.toast(MainActivity.this, fok ? "已写入，重启后通常生效" : "操作失败（su 被拒绝或模块不存在）");
                                        loadModulesAsync();
                                    }
                                });
                            }
                        }).start();
                    }
                });
    }

    private void showModuleOperationLog() {
        String all = SecurityLog.read(this);
        StringBuilder out = new StringBuilder();
        if (all != null) {
            String[] lines = all.split("\n");
            int start = Math.max(0, lines.length - 200);
            for (int i = start; i < lines.length; i++) {
                if (lines[i].contains(" | module | ")) {
                    out.append(lines[i]).append('\n');
                }
            }
        }
        showTextResult("模块操作日志（本机）",
                out.length() == 0 ? "暂无模块操作记录。启停、卸载和安装操作会记录在这里；安装/卸载的详细 ksud 输出在操作完成对话框里。" : out.toString());
    }

    private void confirmUninstall(final RootBridge.ModuleInfo m) {
        if (RootBridge.isProtectedModule(m.id)) {
            Ui.toast(this, "核心框架模块，已保护，不能卸载");
            return;
        }
        if (!hasDeviceAuth()) {
            Ui.toast(this, "请先完成本机授权");
            return;
        }
        if (!rootUsable) {
            Ui.toast(this, "需要可用的 Root/Shizuku 通道");
            return;
        }
        if (m.id == null || !ModuleInstaller.isValidModuleId(m.id)) {
            Ui.toast(this, "模块 id 非法，拒绝卸载");
            return;
        }
        SlideConfirmDialog.show(this, "卸载模块？",
                "模块：" + m.name + "（" + m.id + "）\n\n"
                        + "· 将调用 ksud 删除模块文件/目录，通常会重启后完全生效；如果模块当前已挂载，"
                        + "卸载不保证立刻撤销本开机内的挂载/进程。\n"
                        + "· 卸载通常不可撤销。应急“配置备份”只保存模块开关状态，不保存模块文件。\n"
                        + "· 若这是你唯一的救砖路径，请先确认能重新安装该模块。",
                "向右滑动卸载模块",
                new Runnable() {
                    public void run() { uninstallModule(m); }
                });
    }

    private void uninstallModule(final RootBridge.ModuleInfo m) {
        if (!hasDeviceAuth() || !rootUsable) {
            Ui.toast(this, "需要可用的 Root/Shizuku 通道");
            return;
        }
        final long epoch = authEpoch;
        modulesLoading = true;
        modulesMessage = "正在通过 ksud 卸载模块…";
        if (page == P_MODULES) render();
        new Thread(new Runnable() {
            public void run() {
                final ModuleInstaller.Result res = ModuleInstaller.uninstall(MainActivity.this, m.id);
                runOnUiThread(new Runnable() {
                    public void run() {
                        modulesLoading = false;
                        if (!alive() || epoch != authEpoch || !hasDeviceAuth()) return;
                        boolean ok = res != null && res.ok;
                        SecurityLog.add(MainActivity.this, "module",
                                "uninstall " + m.id + (ok ? " ok" : " failed"));
                        Ui.toast(MainActivity.this, ok ? "卸载命令已成功执行" : "卸载失败");
                        new GlassSheet.Builder(MainActivity.this)
                                .setTitle(ok ? "模块卸载命令成功" : "模块卸载失败")
                                .setMessage((res == null ? "没有返回结果" : res.message)
                                        + (res != null && res.output.length() > 0
                                        ? "\n\nksud 输出尾部：\n" + (res.output.length() > 2000
                                        ? res.output.substring(res.output.length() - 2000) : res.output) : ""))
                                .setPositiveButton("关闭", null).show();
                        if (page == P_MODULES) {
                            modulesMessage = "";
                            render();
                        }
                        loadModulesAsync();
                    }
                });
            }
        }, "module-uninstall").start();
    }

    // ---------------------------------------------------------------- 引擎

    private void loadEnginePrefs() {
        eBase = sp.getString("engine_base", "http://127.0.0.1:7863/v1");
        eModels = sp.getString("engine_models", "cn:deepseek-v4.1-flash,cn:deepseek-v4-pro");
        eKey = SecretStore.loadKey(this);
        eQuestion = sp.getString("engine_question", "为这台手机判断临时 Root 路线，并说明怎么安全查看/启用模块。");
        onlineConsent = sp.getBoolean("online_consent", false);
    }

    private void saveEnginePrefs() {
        sp.edit()
                .putString("engine_base", eBase)
                .putString("engine_models", eModels)
                .putString("engine_question", eQuestion)
                .apply();
        SecretStore.saveKey(this, eKey);
    }

    private TextWatcher engineWatcher(final int which) {
        return new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) {
                String v = s == null ? "" : s.toString();
                if (which == 0) eBase = v.trim();
                else if (which == 1) eModels = v.trim();
                else if (which == 2) eKey = v;
                else eQuestion = v;
            }
        };
    }

    private void saveOnlineConsent(boolean checked) {
        onlineConsent = checked;
        if (checked) {
            JSONObject rec = new JSONObject();
            try {
                rec.put("action", "online_consent");
                rec.put("ts", now());
                rec.put("install_id", sp.getString("install_id", ""));
                rec.put("terms_version", LegalDocs.TERMS_VERSION);
                rec.put("docs_hash", docsHash);
            } catch (Exception ignored) {}
            sp.edit().putBoolean("online_consent", true).putString("online_record", rec.toString()).apply();
        } else {
            sp.edit().putBoolean("online_consent", false).remove("online_record").apply();
        }
    }

    private String installedXposedModules() {
        StringBuilder sb = new StringBuilder();
        if (packageInstalled("me.purainity.miuithemeextension")) {
            sb.append("MIUI 主题扩展（me.purainity.miuithemeextension）");
        }
        if (packageInstalled("com.sevtinge.hyperceiler")) {
            if (sb.length() > 0) sb.append("、");
            sb.append("HyperCeiler");
        }
        return sb.toString();
    }

    private String hotModuleSummary() {
        if (hotState == null) return hotProbing ? "检测中…" : "尚未检测";
        if (!hotState.root) return "需要可用的 Root";
        return "Zygisk Next：" + moduleStateText(hotState.zyInstalled, hotState.zyEnabled,
                hotState.zyRunning, hotState.zyRunning && hotState.zygoteInjected)
                + " · Vector：" + moduleStateText(hotState.vecInstalled, hotState.vecEnabled,
                hotState.vecRunning, hotState.vecRunning && hotState.vectorNamespaceOk && hotState.vectorInjected)
                + " · Tuner：" + tunerStateText(hotState.tunerInstalled, hotState.tunerEnabled,
                hotState.tunerApplied, hotState.tunerRunning)
                + " · FreePPS：" + moduleStateText(hotState.freeppsInstalled, hotState.freeppsEnabled,
                hotState.freeppsRunning, hotState.freeppsRunning);
    }

    private static String moduleStateText(boolean installed, boolean enabled, boolean running, boolean evidence) {
        if (!installed) return "未安装";
        if (!enabled) return "已停用";
        if (running && evidence) return "运行中";
        if (running) return "进程在/证据未确认";
        return "未运行";
    }

    private static String tunerStateText(boolean installed, boolean enabled, boolean applied, boolean running) {
        if (!installed) return "未安装";
        if (!enabled) return "已停用";
        if (applied && running) return "运行中";
        if (running) return "进程在/未应用";
        if (applied) return "已应用/守护未运行";
        return "未运行";
    }

    private String hotPlanSummary() {
        if (hotState == null) return "";
        StringBuilder sb = new StringBuilder();
        String status = hotState.planStatus == null ? "" : hotState.planStatus.trim();
        if (status.length() > 0 && !"IDLE".equals(status)) {
            sb.append("流程状态：").append(status);
            if (hotState.planStep != null && hotState.planStep.trim().length() > 0) {
                sb.append(" / ").append(hotState.planStep.trim());
            }
            if (hotState.planMessage != null && hotState.planMessage.trim().length() > 0) {
                sb.append(" · ").append(hotState.planMessage.trim());
            }
        }
        String[][] steps = {
                {"zygisksu", hotState.stepZygisksu},
                {"zygote", hotState.stepZygote},
                {"zygisk_vector", hotState.stepVector},
                {"KernelSU-Tuner", hotState.stepTuner},
                {"FreePPS", hotState.stepFreepps}
        };
        StringBuilder st = new StringBuilder();
        for (int i = 0; i < steps.length; i++) {
            String v = steps[i][1] == null ? "" : steps[i][1].trim();
            if (v.length() == 0 || "PENDING".equals(v)) continue;
            if (st.length() > 0) st.append(" · ");
            st.append(steps[i][0]).append("=").append(v);
        }
        if (st.length() > 0) {
            if (sb.length() > 0) sb.append("\n");
            sb.append("步骤：").append(st);
        }
        return sb.toString();
    }

    private String hotModuleHint() {
        if (hotState == null) return "正在读取 Root 与模块状态。";
        if (!hotState.root) {
            return "需要可用的 Root（直接 su，或已授权的 Shizuku shell su）。达到 Root 后，超级引擎才会按顺序拉起白名单模块。";
        }
        if (!hotState.installReady()) {
            return "需要已安装且启用的 zygisksu 与 zygisk_vector；KernelSU-Tuner / FreePPS 可选。";
        }
        if (hotState.planActive()) {
            return "后台热启动流程仍在执行中；请等待或重新检测回读，不要重复触发 Zygote 重启。";
        }
        if (hotState.whitelistReady()) {
            return "白名单热启动模块及其必需要素均已通过证据回读，无需重复重启。";
        }
        return "将按顺序：zygisksu →（必要时）一次 Zygote 热重启 → zygisk_vector → KernelSU-Tuner → FreePPS；不会冷重启，临时 Root 保留。";
    }

    private void probeSuperEngine() {
        if (hotProbing || !hasDeviceAuth()) return;
        final long epoch = authEpoch;
        hotProbing = true;
        hotMessage = "";
        if ((page == P_ENGINE || page == P_BRAND || page == P_SOLUTIONS) && alive()) render();
        new Thread(new Runnable() {
            public void run() {
                HotStartModules.State st;
                String mgr = "";
                boolean gs = false;
                String gr = "";
                String gk = "";
                try {
                    st = HotStartModules.inspect();
                    if (st.root) mgr = RootBridge.rootManager();
                } catch (Exception e) {
                    st = new HotStartModules.State();
                    st.rawError = String.valueOf(e.getMessage());
                }
                try {
                    gs = GhostRoot.supports(MainActivity.this);
                    if (!gs) gr = GhostRoot.supportReason(MainActivity.this);
                    gk = GhostRoot.findManagerKsud(MainActivity.this);
                    if (gr == null) gr = "";
                    if (gk == null) gk = "";
                } catch (Throwable e) {
                    gs = false;
                    gr = "Root 引擎不可用：" + e.getClass().getSimpleName();
                    gk = "";
                }
                boolean directRoot = false;
                try {
                    directRoot = RootBridge.isRootAvailable();
                } catch (Throwable ignored) {}
                TempProbe tp = null;
                if (!directRoot) {
                    try {
                        tp = probeTempRoot();
                    } catch (Throwable ignored) {}
                }
                final boolean fdirect = directRoot;
                final String fksuState = fdirect ? "" : ksuStateLabel(tp);
                final String fmanagerPackages = fdirect ? "" : (tp == null ? "" : tp.managerLabels);
                final boolean fownDaemon = tp != null && tp.ownDaemon;
                final HotStartModules.State fst = st;
                final String fmgr = mgr;
                final String flog = st.root ? HotStartModules.logTail() : "";
                final boolean fgs = gs;
                final String fgr = gr;
                final String fgk = gk;
                final TempProbe ftp = tp;
                final boolean fusable = st.root || (ftp != null && (ftp.temp || ftp.shellOnly));
                String rootKsud = "";
                if ((gk == null || gk.length() == 0)
                        && (st.root || directRoot || (ftp != null && (ftp.temp || ftp.shellOnly)))) {
                    try { rootKsud = findRootKsudPath(); } catch (Throwable ignored) {}
                }
                final String frks = rootKsud == null ? "" : rootKsud;
                runOnUiThread(new Runnable() {
                    public void run() {
                        hotProbing = false;
                        if (!alive() || epoch != authEpoch || !hasDeviceAuth()) return;
                        hotState = fst;
                        rootChecked = true;
                        rootOk = fdirect;
                        rootUsable = fusable;
                        rootTemporary = ftp != null && ftp.temp;
                        rootTemporaryDetail = ftp == null ? "" : ftp.detail;
                        rootKsuState = fksuState;
                        rootOwnDaemon = fownDaemon;
                        rootManagerPackages = fmanagerPackages;
                        rootShellOnly = ftp != null && ftp.shellOnly;
                        rootShellOnlyDetail = ftp == null ? "" : ftp.detail;
                        if (fdirect && fmgr.length() > 0) rootManager = fmgr;
                        hotLog = flog;
                        ghostProbed = true;
                        ghostSupported = fgs;
                        ghostSupportReason = fgr;
                        ghostKsudPath = fgk;
                        ghostRootKsudPath = frks;
                        engineLedgerVerify(rootUsable || fdirect || fusable || rootTemporary || rootShellOnly);
                        if ((page == P_ENGINE || page == P_BRAND || page == P_SOLUTIONS) && fusable) {
                            checkCompatibility();
                        }
                        if (page == P_ENGINE || page == P_BRAND || page == P_SOLUTIONS) render();
                    }
                });
            }
        }, "super-engine-probe").start();
    }

    /** 当前开机能否直接使用已存在于 /data/adb 的 ksud（root 可读但 app 未必可 stat）。 */
    private static String findRootKsudPath() {
        try {
            RootBridge.CmdResult r = RootBridge.runRoot(
                    "for p in /data/adb/ksud /data/adb/ksu/bin/ksud; do "
                            + "if [ -x \"$p\" ]; then echo \"$p\"; break; fi; done", 8000);
            if (r == null || r.code != 0 || r.out == null) return "";
            String[] lines = r.out.replace("\r", "").split("\n");
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].trim();
                if ("/data/adb/ksud".equals(line) || "/data/adb/ksu/bin/ksud".equals(line)) return line;
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private void confirmActivateHotModules() {
        if (moduleAuditBusy || hotActivating) return;
        if (!hasDeviceAuth() || hotState == null || !hotState.root) {
            Ui.toast(this, "请先完成本机授权并取得可用的 Root");
            return;
        }
        if (!hotState.installReady()) {
            Ui.toast(this, "需要已安装且启用的 zygisksu 与 zygisk_vector");
            return;
        }
        if (hotState.whitelistReady()) {
            Ui.toast(this, "白名单热启动模块已全部就绪");
            return;
        }
        if (hotState.planActive()) {
            Ui.toast(this, "热启动流程正在运行，请不要重复触发");
            return;
        }
        moduleAuditBusy = true;
        hotMessage = "运行前安全审计中（只读扫描白名单模块脚本/日志）…";
        if (page == P_ENGINE) render();
        runModuleRunAudit(new ModuleAuditCallback() {
            public void onDone(final ModuleSafety.AuditReport report, final String auditError) {
                moduleAuditBusy = false;
                if (!alive() || !hasDeviceAuth()) return;
                if (hotState == null || !hotState.root || !hotState.installReady()
                        || hotState.whitelistReady() || hotState.planActive()) {
                    if (page == P_ENGINE) render();
                    return;
                }
                showHotStartConfirm(report, auditError);
            }
        });
    }

    private String auditFindingsText(ModuleSafety.AuditReport report, String error) {
        StringBuilder sb = new StringBuilder();
        if (error != null && error.length() > 0) {
            sb.append("审计未完整完成：").append(error).append("\n\n");
        }
        if (report == null) {
            sb.append("运行前安全审计未取得结果；继续仍可能运行未审计的脚本。\n\n");
            return sb.toString();
        }
        int high = report.count(ModuleSafety.Severity.CRITICAL) + report.count(ModuleSafety.Severity.HIGH);
        int med = report.count(ModuleSafety.Severity.MEDIUM);
        if (high > 0) {
            sb.append("发现 ").append(high).append(" 条高风险项，请自行判断是否继续。\n");
        } else if (report.findings.size() > 0) {
            sb.append("未发现高风险项；仍有 ").append(report.findings.size()).append(" 条提示。\n");
        } else {
            sb.append("未发现已知风险项。\n");
        }
        int limit = Math.min(report.findings.size(), 8);
        for (int i = 0; i < limit; i++) {
            ModuleSafety.Finding f = report.findings.get(i);
            String mods = compatibilityModules(f);
            sb.append("· [").append(compatibilitySeverityLabel(f.severity)).append("] ");
            if (mods.length() > 0) sb.append(mods).append("：");
            String msg = f.message == null ? "" : f.message;
            if (msg.length() > 160) msg = msg.substring(0, 160) + "…";
            sb.append(msg).append("\n");
        }
        if (report.findings.size() > limit) {
            sb.append("… 其余 ").append(report.findings.size() - limit).append(" 条未显示\n");
        }
        if (med > 0) sb.append("\n");
        return sb.toString();
    }

    private void showHotStartConfirm(final ModuleSafety.AuditReport report, final String auditError) {
        String audit = auditFindingsText(report, auditError);
        String steps = "将按顺序执行：\n"
                + "· Zygisk Next late-load（当前现有入口）\n"
                + "· 必要时单次热重启 zygote（不冷重启）\n"
                + "· Vector daemon（init namespace）\n"
                + "· KernelSU-Tuner\n"
                + "· FreePPS\n\n"
                + "仅处理这四个白名单模块；未知模块、需要冷重启的模块（包括“签证/主题认证”若属此类）不会执行。\n"
                + "热重启会短暂中断系统界面并关闭本应用；临时 Root 不会因此丢失。\n";
        new GlassSheet.Builder(this)
                .setTitle("运行前审计 · 拉起热启动模块？")
                .setMessage(audit + "\n" + steps + "\n继续？")
                .setPositiveButton("继续", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { doActivateHotModules(); }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void doActivateHotModules() {
        if (hotActivating || !hasDeviceAuth()) return;
        final long epoch = authEpoch;
        hotActivating = true;
        hotMessage = "正在启动热重启流程…";
        if (page == P_ENGINE) render();
        new Thread(new Runnable() {
            public void run() {
                RootBridge.CmdResult r;
                try {
                    r = HotStartModules.activate();
                } catch (Exception e) {
                    r = new RootBridge.CmdResult(-1, "启动失败：" + e.getMessage(), false);
                }
                final RootBridge.CmdResult fr = r;
                runOnUiThread(new Runnable() {
                    public void run() {
                        hotActivating = false;
                        if (!alive() || epoch != authEpoch || !hasDeviceAuth()) return;
                        hotMessage = fr.out;
                        if (page == P_ENGINE) render();
                    }
                });
            }
        }, "super-engine-hotstart").start();
    }

    private String ksudSourceReady() {
        try {
            String mgr = GhostRoot.findManagerKsud(this);
            if (mgr != null && mgr.length() > 0 && new File(mgr).isFile()) {
                return "Root 管理器提供的 libksud.so";
            }
            File official = RootBootstrap.defaultKsudFile(this);
            if (RootBootstrap.isPinnedKsud(official)) {
                return "已校验的官方 ksud " + RootBootstrap.KSUD_VERSION;
            }
            if (ghostRootKsudPath != null && ghostRootKsudPath.length() > 0) {
                return "当前开机已有的 ksud（" + ghostRootKsudPath + "）";
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private void confirmKsudDownload() {
        if (!hasDeviceAuth()) {
            Ui.toast(this, "请先完成本机授权");
            return;
        }
        if (ksudDownloading) return;
        new GlassSheet.Builder(this)
                .setTitle("下载官方 KernelSU ksud")
                .setMessage("自建 Root 守护需要官方 KernelSU v3.3.2 的 ksud 可执行文件（" 
                        + RootBootstrap.KSUD_SIZE_BYTES + " 字节）。\n\n"
                        + "来源：" + RootBootstrap.KSUD_URL + "\n"
                        + "源代码：" + RootBootstrap.KSUD_SOURCE + "\n"
                        + "许可证：GPL-3.0\n"
                        + "SHA-256：" + RootBootstrap.KSUD_SHA256 + "\n\n"
                        + "只从 GitHub 官方地址下载，校验大小和 SHA-256；本应用不修改该文件。它只在之后你运行临时 Root 引擎时由自建守护调用，不会自动执行。继续会联网。")
                .setPositiveButton("下载", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { startKsudDownload(); }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void startKsudDownload() {
        startKsudDownload(null);
    }

    private void startKsudDownload(final Runnable onSuccess) {
        if (ksudDownloading) return;
        ksudDownloading = true;
        ksudDownloadMessage = "正在下载官方 ksud…";
        if (page == P_ENGINE) render();
        new Thread(new Runnable() {
            public void run() {
                final long epoch = authEpoch;
                final Runnable successAction = onSuccess;
                boolean ok = false;
                String error = "";
                try {
                    KsudDownloader.download(MainActivity.this, new KsudDownloader.Progress() {
                        public void onProgress(long got, long total, String message) {
                            final int pct = total <= 0 ? 0 : (int) Math.min(100, got * 100 / total);
                            ksudDownloadMessage = message + " " + pct + "%";
                        }
                    });
                    ok = true;
                } catch (Throwable e) {
                    error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
                final boolean fok = ok;
                final String ferr = error;
                final long fepoch = epoch;
                runOnUiThread(new Runnable() {
                    public void run() {
                        ksudDownloading = false;
                        if (!alive() || fepoch != authEpoch || !hasDeviceAuth()) return;
                        ksudDownloadMessage = fok
                                ? "官方 ksud 已下载并通过大小/SHA-256 校验；下次运行临时 Root 引擎会使用自建守护。"
                                : "下载失败：" + ferr;
                        if (page == P_ENGINE) render();
                        if (fok && successAction != null) {
                            successAction.run();
                        }
                        if (!fok) {
                            new GlassSheet.Builder(MainActivity.this)
                                    .setTitle("ksud 下载失败")
                                    .setMessage("下载或校验失败，未替换任何文件。\n"
                                            + "可以稍后重试，或安装 KernelSU 系管理器后使用其 libksud.so。\n\n"
                                            + "原因：" + ferr)
                                    .setPositiveButton("关闭", null)
                                    .show();
                        }
                    }
                });
            }
        }, "ksud-download").start();
    }

    /**
     * 若当前有可执行的 ksud（已装管理器提供的 libksud.so，或已校验的官方 ksud），
     * 生成 selfroot wrapper，让 GhostLock 的 root child 在 late-load 时启动自建 Root 守护。
     * 没有 ksud 时返回 null，保持旧引擎行为，避免假装可加载模块。
     */
    private File prepareSelfRootWrapper() {
        try {
            File ksud = null;
            String managerKsud = GhostRoot.findManagerKsud(this);
            if (managerKsud != null && managerKsud.length() > 0) {
                File f = new File(managerKsud);
                if (f.isFile()) ksud = f;
            }
            if (ksud == null) {
                File official = RootBootstrap.defaultKsudFile(this);
                if (RootBootstrap.isPinnedKsud(official)) ksud = official;
            }
            if (ksud == null && ghostRootKsudPath != null && ghostRootKsudPath.length() > 0) {
                // 路径来自探测；使用前再用 root 校验仍存在且可执行，避免陈旧字段跳过下载提示。
                try {
                    RootBridge.CmdResult chk = RootBridge.runRootOnce(
                            "test -x '" + ghostRootKsudPath.replace("'", "'\\''") + "'", 5000);
                    if (chk != null && chk.ok()) ksud = new File(ghostRootKsudPath);
                } catch (Throwable ignored) {}
            }
            if (ksud == null) return null;
            RootBootstrap.Prepared prepared = RootBootstrap.prepare(this, ksud);
            return prepared == null ? null : prepared.wrapperFile;
        } catch (Throwable e) {
            return null;
        }
    }

    private void runRootEngine() {
        runRootEngine(null);
    }

    private void runRootEngine(final String schemeKey) {
        if (rootEngineRunning || !hasDeviceAuth()) return;
        if (!officialBuild) { Ui.toast(this, "非官方签名，已禁用 Root 注入"); return; }
        String reason = GhostRoot.supportReason(this);
        if (reason != null) {
            Ui.toast(this, reason);
            return;
        }
        final int attempts = currentBootEngineAttempts();
        final boolean alreadyRoot = rootUsable || rootOk || rootTemporary || rootShellOnly
                || (hotState != null && hotState.root);
        if (attempts > 0 || alreadyRoot) {
            String title = attempts > 0 ? "本次开机已运行过临时 Root" : "当前已有可用 Root";
            StringBuilder msg = new StringBuilder();
            if (attempts > 0) {
                msg.append("本次开机已经尝试运行临时 Root 引擎 ").append(attempts).append(" 次。")
                        .append("同一开机周期重复触发内核漏洞链，存在内核崩溃、RCU stall 或硬重启风险（GhostRoot 等工具记录过同类事故）；本应用不会自动重试。\n\n");
            }
            if (alreadyRoot) {
                msg.append("当前已经检测到可用的 Root 通道。通常不需要再次运行漏洞链；重复运行可能破坏当前稳定的内核状态。\n\n");
            }
            String ledger = engineLedgerSummary();
            if (ledger.length() > 0) msg.append(ledger).append("\n\n");
            msg.append("只有在明确需要重新加载/重试且愿意承担重启或数据风险时才继续。仍要运行？");
            new GlassSheet.Builder(this)
                    .setTitle(title)
                    .setMessage(msg.toString())
                    .setPositiveButton("仍要运行", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            proceedRootEngine(schemeKey);
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        proceedRootEngine(schemeKey);
    }

    private int currentBootEngineAttempts() {
        if (sp == null) return 0;
        String boot = BootHistory.currentBootId();
        String last = sp.getString("engine_boot", "");
        if (boot.length() == 0) return sp.getInt("engine_attempts", 0);
        if (last.length() > 0 && !boot.equals(last)) return 0;
        return sp.getInt("engine_attempts", 0);
    }

    private void proceedRootEngine(final String schemeKey) {
        if (rootUsable || rootOk || rootTemporary || rootShellOnly
                || (hotState != null && hotState.root) || ksudSourceReady().length() > 0) {
            startRootEngine(schemeKey);
            return;
        }
        new GlassSheet.Builder(this)
                .setTitle("准备自建 Root 守护")
                .setMessage("当前没有可用的 ksud。直接运行临时 Root 引擎可能只完成内核层提权，本应用仍无法通过自建守护持续管理模块。\n\n"
                        + "官方 KernelSU v3.3.2 ksud（6,976,520 字节，GPL-3.0）只从 GitHub 官方地址下载，校验大小与 SHA-256；下载不会安装任何 App，也不会自动执行。\n\n"
                        + "来源：" + RootBootstrap.KSUD_URL + "\n"
                        + "源码：" + RootBootstrap.KSUD_SOURCE + "\n\n"
                        + "是否下载并继续？也可以选择仍然运行。")
                .setPositiveButton("下载并继续", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        startKsudDownload(new Runnable() {
                            public void run() { startRootEngine(schemeKey); }
                        });
                    }
                })
                .setNeutralButton("仍然运行", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { startRootEngine(schemeKey); }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void startRootEngine(final String schemeKey) {
        if (rootEngineRunning || !hasDeviceAuth()) return;
        if (!officialBuild) { Ui.toast(this, "非官方签名，已禁用 Root 注入"); return; }
        String reason = GhostRoot.supportReason(this);
        if (reason != null) {
            Ui.toast(this, reason);
            return;
        }
        final long epoch = authEpoch;
        int attempt = 1;
        try { attempt = engineLedgerBegin(); } catch (Throwable ignored) {}
        final int attemptNo = attempt;
        SecurityLog.add(this, "root-engine", "start attempt=" + attemptNo + (schemeKey == null ? "" : " scheme=" + schemeKey));
        rootEngineRunning = true;
        rootEngineMessage = "正在运行内置临时 Root 引擎…（本次开机第 " + attemptNo + " 次）";
        rootEngineLog = "";
        if (page == P_ENGINE || page == P_BRAND || page == P_SOLUTIONS) render();
        new Thread(new Runnable() {
            public void run() {
                final StringBuilder collected = new StringBuilder();
                GhostRoot.Result result = null;
                File selfRootWrapper = null;
                try {
                    selfRootWrapper = prepareSelfRootWrapper();
                } catch (Throwable ignored) {}
                try {
                    result = GhostRoot.run(MainActivity.this, selfRootWrapper, new GhostRoot.Listener() {
                        public void onLog(String line) {
                            if (line == null) return;
                            synchronized (collected) {
                                if (collected.length() < 16000) collected.append(line).append('\n');
                            }
                        }
                    });
                } catch (Throwable ignored) {}
                final GhostRoot.Result fr = result;
                final String fcollected = collected.toString();
                // 只在引擎自报结束且拿到 Root 证据时匿名累加一次；不改动、不上传任何本机/账号信息。
                int reportedCloudCount = -1;
                boolean schemeRootSucceeded = false;
                if (schemeKey != null && fr != null && fr.engineReportedSuccess()) {
                    boolean verifiedRoot = false;
                    try {
                        verifiedRoot = RootBridge.isRootAvailable();
                    } catch (Throwable ignored) {
                        verifiedRoot = false;
                    }
                    if (verifiedRoot || rootLogLooksSuccessful(fr.log)) {
                        schemeRootSucceeded = true;
                        reportedCloudCount = CommunityStats.incrementSync(schemeKey);
                    }
                }
                final int fcloudCount = reportedCloudCount;
                final boolean fschemeRootSucceeded = schemeRootSucceeded;
                runOnUiThread(new Runnable() {
                    public void run() {
                        rootEngineRunning = false;
                        if (!alive() || epoch != authEpoch || !hasDeviceAuth()) return;
                        if (fr == null) {
                            engineLedgerFinish("FAILED", "引擎进程异常退出");
                            rootEngineMessage = "临时 Root 引擎异常退出";
                            rootEngineLog = fcollected.length() > 3000 ? fcollected.substring(fcollected.length() - 3000) : fcollected;
                        } else if (!fr.invoked) {
                            engineLedgerFinish("FAILED", "引擎未启动：" + (fr.error.length() > 0 ? fr.error : "未知原因"));
                            rootEngineMessage = "未运行：" + (fr.error.length() > 0 ? fr.error : "引擎未启动");
                            rootEngineLog = fr.log.length() > 3000 ? fr.log.substring(fr.log.length() - 3000) : fr.log;
                        } else if (fr.engineReportedSuccess()) {
                            engineLedgerFinish("ENGINE_DONE", "引擎自报结束，正在核验 Root");
                            rootEngineMessage = "引擎已正常结束；正在核验 Root 状态…";
                            if (fschemeRootSucceeded) {
                                rootEngineMessage += (fcloudCount >= 0
                                        ? " 已匿名记录成功，当前全网 " + fcloudCount + " 次。"
                                        : " 已检测到成功，但云端计数暂不可用。");
                            }
                            String tail = fr.log.length() > 3000 ? fr.log.substring(fr.log.length() - 3000) : fr.log;
                            rootEngineLog = tail.length() > 0 ? tail : fcollected;
                            probeSuperEngine();
                        } else {
                            String why = fr.cancelled ? "已取消" : (fr.timedOut ? "超时" : ("退出码 " + fr.exitCode));
                            why += explainExitCode(fr.exitCode);
                            engineLedgerFinish("FAILED", why + (fr.error.length() > 0 ? "：" + fr.error : ""));
                            rootEngineMessage = "引擎未正常完成：" + why + (fr.error.length() > 0 ? "（" + fr.error + "）" : "")
                                    + "；建议至少等待约 1 分钟再试，或冷重启后重试。";
                            rootEngineLog = fr.log.length() > 3000 ? fr.log.substring(fr.log.length() - 3000) : fr.log;
                        }
                        if (page == P_ENGINE || page == P_BRAND || page == P_SOLUTIONS) render();
                    }
                });
            }
        }, "ghostroot-engine").start();
    }

    private View buildEngine() {
        LinearLayout c = Ui.page(this);
        addBack(c, P_HOME);
        c.addView(Ui.title(this, "超级引擎"));
        c.addView(Ui.dim(this, "自适应流程：探测设备 → 临时 Root → Root 管理器 → 拉起热启动模块。只允许已验证的热启动模块；本机操作前仍需确认。"), Ui.mp(this, 2));
        c.addView(experimentalBadge(), Ui.mp(this, 8));

        LinearLayout auto = Ui.card(this);
        auto.addView(Ui.h2(this, "自组织流程"));
        if (!hasDeviceAuth()) {
            auto.addView(Ui.tv(this, "先完成本机授权，超级引擎才能检测 Root、读取模块并执行热启动。",
                    13, Ui.C_TEXT));
            Button auth = Ui.button(this, "授权本机", true);
            auth.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { goAuth(P_ENGINE); }
            });
            auto.addView(auth, Ui.btnLp(this, 10));
        } else {
            String rootLine;
            if (hotState == null) {
                rootLine = hotProbing ? "检测中…" : "尚未检测";
            } else if (rootTemporary) {
                rootLine = rootOwnDaemon
                        ? "已检测到临时 Root（当前开机，自建 Root 守护；不依赖 Shizuku）"
                        : "已检测到临时 Root（当前开机，仅 shell 可用；模块可通过 Shizuku shell su 操作）";
            } else if (rootShellOnly) {
                rootLine = "仅 shell 通道可用，本应用未获直接 su（模块可通过 Shizuku shell su 操作）";
            } else if (hotState.root) {
                rootLine = "已具备" + (rootManager.length() > 0 ? "（" + rootManager + "）" : "（uid 0）");
            } else {
                rootLine = "未检测到（需要临时 Root）";
            }
            String mgrLine;
            if (hotState == null || !hotState.root) {
                mgrLine = "—";
            } else if (rootOwnDaemon) {
                mgrLine = "自建 Root 守护（当前开机，无 Root 管理器）";
            } else if (rootTemporary || rootShellOnly) {
                mgrLine = "本应用未获直接 su（Shizuku shell su）";
            } else {
                mgrLine = rootManager.length() > 0 ? rootManager : "未知 / 无管理目录";
            }
            auto.addView(Ui.tv(this,
                    "Root 状态：" + rootLine + "\n"
                            + "Root 管理器：" + mgrLine + "\n"
                            + (rootKsuState.length() > 0 ? "KernelSU：" + rootKsuState + "\n" : "")
                            + "热启动模块：" + hotModuleSummary(), 14, Ui.C_TEXT), Ui.mp(this, 4));
            auto.addView(Ui.tv(this, hotModuleHint(), 12, Ui.C_DIM), Ui.mp(this, 5));
            String planSummary = hotPlanSummary();
            if (planSummary.length() > 0) {
                auto.addView(Ui.tv(this, planSummary, 12, Ui.C_WARN), Ui.mp(this, 4));
            }

            String engineLine;
            if (!ghostProbed) engineLine = "临时 Root 引擎：检测中…";
            else if (ghostSupported) engineLine = "临时 Root 引擎：已适配当前内核（GhostLock direct，无需 Shizuku）";
            else engineLine = "临时 Root 引擎：未适配（" + (ghostSupportReason.length() > 0 ? ghostSupportReason : "缺少匹配 profile") + "）";
            auto.addView(Ui.tv(this, engineLine, 12, ghostProbed && !ghostSupported ? Ui.C_WARN : Ui.C_DIM), Ui.mp(this, 4));
            if (ghostProbed && ghostSupported) {
                String ksudSource = ksudSourceReady();
                if (ksudSource.length() > 0) {
                    auto.addView(Ui.tv(this, "自建 Root 守护：ksud 已就绪（" + ksudSource + "）", 12, Ui.C_DIM), Ui.mp(this, 2));
                } else {
                    auto.addView(Ui.tv(this, "自建 Root 守护：尚未找到可用的 ksud。没有外部管理器/Shizuku 的新开机，需要先下载官方 ksud 才能启动本应用自己的 Root 通道；下载不会安装任何 App，也不会自动执行。", 12, Ui.C_WARN), Ui.mp(this, 2));
                    Button dl = Ui.button(this, ksudDownloading ? "正在下载 ksud…" : "下载官方 ksud（GPL-3.0，6.98MB）", false);
                    Ui.setEnabled(dl, !ksudDownloading);
                    dl.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) { confirmKsudDownload(); }
                    });
                    auto.addView(dl, Ui.btnLp(this, 4));
                }
                if (ksudDownloadMessage.length() > 0) {
                    auto.addView(Ui.tv(this, ksudDownloadMessage, 12, Ui.C_WARN), Ui.mp(this, 3));
                }
                auto.addView(Ui.tv(this, "自建通道仍是实验性：app UID 连接已在无 Activity 测试 APK 验证；真实 GhostLock root child 的 SELinux 域、ksud 加载后的守护权限和无管理器新开机尚未在真机验证；失败时会回退到已有的 su/Shizuku 路径（若有）。",
                        11, Ui.C_DIM), Ui.mp(this, 2));
            }
            if (ghostProbed && ghostSupported && hotState != null && !hotState.root) {
                auto.addView(Ui.tv(this, "Root 管理器 ksud：" + (ghostKsudPath.length() > 0 ? "已找到" : "未找到（若引擎自检也找不到，可能仅到 uid 0，无法加载模块）"),
                        12, ghostKsudPath.length() > 0 ? Ui.C_DIM : Ui.C_WARN), Ui.mp(this, 2));
                Button rootBtn = Ui.button(this, rootEngineRunning ? "临时 Root 运行中…" : "运行临时 Root 引擎（无需 Shizuku）", true);
                Ui.setEnabled(rootBtn, !rootEngineRunning && !hotProbing);
                rootBtn.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) { runRootEngine(); }
                });
                auto.addView(rootBtn, Ui.btnLp(this, 10));
            }
            if (rootEngineMessage.length() > 0) {
                auto.addView(Ui.tv(this, rootEngineMessage, 12, Ui.C_WARN), Ui.mp(this, 6));
            }
            if (rootEngineLog.length() > 0) {
                TextView rv = Ui.tv(this, rootEngineLog, 11, Ui.C_DIM);
                rv.setBackground(Ui.round(Ui.C_CARD2, 10, 1, Ui.C_LINE, this));
                rv.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
                auto.addView(rv, Ui.mp(this, 6));
            }
            String engineLedgerText = engineLedgerSummary();
            if (engineLedgerText.length() > 0) {
                auto.addView(Ui.tv(this, engineLedgerText, 11, Ui.C_DIM), Ui.mp(this, 4));
            }
            LinearLayout rr = Ui.row(this);
            Button recheck = Ui.button(this, hotProbing ? "检测中…" : "重新检测", false);
            Ui.setEnabled(recheck, !hotProbing && !hotActivating && !moduleAuditBusy);
            recheck.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { probeSuperEngine(); }
            });
            boolean canStart = hotState != null && hotState.root && hotState.installReady()
                    && !hotState.whitelistReady() && !hotState.planActive()
                    && !hotActivating && !hotProbing && !moduleAuditBusy;
            Button start = Ui.button(this, (hotActivating || moduleAuditBusy) ? "处理中…" : "按顺序拉起热启动模块", true);
            Ui.setEnabled(start, canStart);
            start.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { confirmActivateHotModules(); }
            });
            rr.addView(recheck, Ui.wp(this, 1f, 0));
            rr.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
            rr.addView(start, Ui.wp(this, 1f, 0));
            auto.addView(rr, Ui.btnLp(this, 10));
            if (hotMessage.length() > 0) {
                auto.addView(Ui.tv(this, hotMessage, 12, Ui.C_WARN), Ui.mp(this, 6));
            }
            if (hotLog.length() > 0) {
                TextView lv = Ui.tv(this, hotLog, 11, Ui.C_DIM);
                lv.setBackground(Ui.round(Ui.C_CARD2, 10, 1, Ui.C_LINE, this));
                lv.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
                auto.addView(lv, Ui.mp(this, 6));
            }
            auto.addView(Ui.tv(this, "当前开机内白名单：zygisksu →（必要时一次 Zygote 热重启）→ zygisk_vector → KernelSU-Tuner → FreePPS。未知模块与需要冷重启的模块不执行。热重启不会丢失临时 Root，但会关闭本应用并重启系统界面。",
                    12, Ui.C_DIM), Ui.mp(this, 6));
            String xposedModules = installedXposedModules();
            if (xposedModules.length() > 0) {
                auto.addView(Ui.tv(this, "已安装 Xposed 应用模块：" + xposedModules
                        + "。这类模块由 Vector 在 system_server 重启后加载，不是 KSU 模块，不能排在 Zygisk/Vector 之前。MIUI 主题扩展需先在 Vector 中启用并设置作用域（系统框架、主题壁纸、智能助理、系统桌面），首次启用按其要求重启；后续开关即时生效。",
                        12, Ui.C_DIM), Ui.mp(this, 4));
            }
            if (hotState == null && !hotProbing) {
                c.post(new Runnable() {
                    public void run() {
                        if (page == P_ENGINE && alive()) probeSuperEngine();
                    }
                });
            }
        }
        c.addView(auto, Ui.mp(this, 10));
        addCompatibilityCard(c);

        LinearLayout local = Ui.card(this);
        local.addView(Ui.h2(this, "本地规则引擎（离线）"));
        TextView offline = Ui.tv(this, Engine.offlinePlan(dev, rootChecked, rootUsable, rootManager, modules), 13, Ui.C_TEXT);
        local.addView(offline, Ui.mp(this, 6));
        c.addView(local, Ui.mp(this, 10));

        LinearLayout online = Ui.card(this);
        online.addView(Ui.h2(this, "联网模型诊断"));
        if (!hasDeviceAuth()) {
            online.addView(Ui.tv(this, "先完成本机授权，才能使用联网功能。", 14, Ui.C_TEXT), Ui.mp(this, 4));
            Button auth = Ui.button(this, "授权本机", true);
            auth.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { goAuth(P_ENGINE); }
            });
            online.addView(auth, Ui.btnLp(this, 10));
            c.addView(online, Ui.mp(this, 10));
            return Ui.scroll(this, c);
        }
        online.addView(Ui.tv(this, "接口地址（Base URL）：", 13, Ui.C_DIM), Ui.mp(this, 6));
        final EditText baseEdit = Ui.edit(this, "例：http://127.0.0.1:7863/v1", false);
        baseEdit.setText(eBase);
        online.addView(baseEdit, Ui.mp(this, 2));
        online.addView(Ui.tv(this, "模型（多个用英文逗号分隔，按顺序回退）：", 13, Ui.C_DIM), Ui.mp(this, 6));
        final EditText modelsEdit = Ui.edit(this, "例：cn:deepseek-v4.1-flash,cn:deepseek-v4-pro", false);
        modelsEdit.setText(eModels);
        online.addView(modelsEdit, Ui.mp(this, 2));
        online.addView(Ui.tv(this, "API Key（Android Keystore 加密保存，仅本机，不写入日志）：", 13, Ui.C_DIM), Ui.mp(this, 6));
        final EditText keyEdit = Ui.password(this, "API Key");
        keyEdit.setText(eKey);
        online.addView(keyEdit, Ui.mp(this, 2));
        online.addView(Ui.tv(this, "要问模型的问题：", 13, Ui.C_DIM), Ui.mp(this, 6));
        final EditText qEdit = Ui.edit(this, "例如：这台机器能走哪些路线？", true);
        qEdit.setText(eQuestion);
        online.addView(qEdit, Ui.mp(this, 2));
        baseEdit.addTextChangedListener(engineWatcher(0));
        modelsEdit.addTextChangedListener(engineWatcher(1));
        keyEdit.addTextChangedListener(engineWatcher(2));
        qEdit.addTextChangedListener(engineWatcher(3));

        online.addView(Ui.tv(this,
                "联网时会发送给模型服务：品牌、型号、代号、产品名、Android 版本与 SDK、安全补丁、内核、SoC、ABI、SELinux、Bootloader 状态与 verifiedboot、系统指纹、Root 状态与管理器、模块 id 列表、公开项目清单（名称/链接）以及上面的问题。",
                12, Ui.C_WARN), Ui.mp(this, 6));
        final CheckBox consent = Ui.check(this,
                "我已阅读并同意将上述数据发送给我配置的模型服务；结果仅作建议");
        consent.setChecked(onlineConsent);
        online.addView(consent, Ui.mp(this, 8));

        final Button diag = Ui.button(this, engineBusy ? "诊断中…" : "联网诊断", true);
        Ui.setEnabled(diag, !engineBusy);
        consent.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                saveOnlineConsent(checked);
                if (!checked) {
                    onlineAnswer = "";
                    engineStatus = "";
                    if (page == P_ENGINE) render();
                }
            }
        });
        diag.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!onlineConsent) {
                    Ui.toast(MainActivity.this, "请先勾选上方联网同意");
                    return;
                }
                eBase = baseEdit.getText().toString().trim();
                eModels = modelsEdit.getText().toString().trim();
                eKey = keyEdit.getText().toString();
                eQuestion = qEdit.getText().toString();
                if (eBase.length() == 0 || eModels.length() == 0) {
                    Ui.toast(MainActivity.this, "请填写接口地址和模型");
                    return;
                }
                String urlErr = UrlPolicy.checkBase(eBase);
                if (urlErr != null) {
                    Ui.toast(MainActivity.this, urlErr);
                    return;
                }
                if (eQuestion.trim().length() == 0) {
                    Ui.toast(MainActivity.this, "请填写要问的问题");
                    return;
                }
                doOnlineDiagnose();
            }
        });
        online.addView(diag, Ui.btnLp(this, 10));
        if (engineStatus.length() > 0) {
            online.addView(Ui.tv(this, engineStatus, 13, Ui.C_WARN), Ui.mp(this, 6));
        }
        if (onlineAnswer.length() > 0) {
            TextView ans = Ui.tv(this, onlineAnswer, 13, Ui.C_TEXT);
            ans.setBackground(Ui.round(Ui.C_CARD2, 10, 1, Ui.C_LINE, this));
            ans.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
            online.addView(ans, Ui.mp(this, 8));
        }
        online.addView(Ui.tv(this, "联网结果仅供建议，模型可能出错；它不会自动执行任何操作。", 12, Ui.C_DIM), Ui.mp(this, 8));
        c.addView(online, Ui.mp(this, 10));
        return Ui.scroll(this, c);

        // 下面的代码只会在上面提前 return 时编译检查需要，保持方法简短。
    }

    private void doOnlineDiagnose() {
        if (!hasDeviceAuth() || !onlineConsent) {
            engineBusy = false;
            engineStatus = "需要先完成本机授权并勾选联网同意";
            if (alive() && page == P_ENGINE) render();
            return;
        }
        final long epoch = authEpoch;
        engineBusy = true;
        engineStatus = "正在请求模型…";
        onlineAnswer = "";
        saveEnginePrefs();
        if (alive()) render();
        final String base = eBase, models = eModels, key = eKey, q = eQuestion;
        new Thread(new Runnable() {
            public void run() {
                String ans;
                try {
                    ans = Engine.onlineDiagnose(dev, rootChecked, rootUsable, rootManager, modules, base, models, key, q);
                } catch (Exception e) {
                    ans = "联网诊断失败：" + e.getClass().getSimpleName() + " " + shorten(e.getMessage(), 120);
                }
                final String fans = ans;
                runOnUiThread(new Runnable() {
                    public void run() {
                        engineBusy = false;
                        if (!alive() || epoch != authEpoch || !hasDeviceAuth() || !onlineConsent) return;
                        engineStatus = "";
                        onlineAnswer = fans;
                        if (page == P_ENGINE) render();
                    }
                });
            }
        }).start();
    }

    // ---------------------------------------------------------------- 性能监视

    private void bindShizuku() {
        if (!hasDeviceAuth()) return;
        if (!ShizukuBridge.isInstalled(this) || !ShizukuBridge.binderAlive()
                || !ShizukuBridge.hasPermission()) return;
        ShizukuBridge.bind(this, new Runnable() {
            public void run() {
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (page == P_MONITOR && alive()) render();
                    }
                });
            }
        });
    }

    private void requestShizukuPermission() {
        if (!hasDeviceAuth()) {
            Ui.toast(this, "请先完成本机授权");
            goAuth(P_MONITOR);
            return;
        }
        if (!ShizukuBridge.isInstalled(this)) {
            Ui.toast(this, "未检测到 Shizuku");
            return;
        }
        if (!ShizukuBridge.binderAlive()) {
            Ui.toast(this, "Shizuku 未运行，请先启动 Shizuku");
            return;
        }
        if (ShizukuBridge.hasPermission()) {
            bindShizuku();
            return;
        }
        ShizukuBridge.requestPermission(REQ_SHIZUKU);
    }

    private void openShizukuApp() {
        try {
            Intent intent = getPackageManager().getLaunchIntentForPackage(ShizukuBridge.PACKAGE);
            if (intent != null) {
                startActivity(intent);
            } else {
                Ui.toast(this, "未找到 Shizuku");
            }
        } catch (Exception e) {
            Ui.toast(this, "无法打开 Shizuku");
        }
    }

    private View buildMonitor() {
        LinearLayout c = Ui.page(this);
        addBack(c, P_HOME);
        c.addView(Ui.title(this, "性能监视"));
        c.addView(Ui.dim(this, "每 1 秒采样，曲线显示最近 60 秒；数据来自本机 /proc、/sys 与系统电池广播，不联网。"), Ui.mp(this, 2));
        if (!hasDeviceAuth()) {
            LinearLayout w = Ui.card(this);
            w.addView(Ui.tv(this,
                    "内存、缓存和电池可直接查看。系统 CPU 与 SoC 温度读取需要 ADB（Shizuku）或 Root；本机尚未授权。授权后回到本页可申请 Shizuku 权限，或通过 su 读取。",
                    13, Ui.C_TEXT));
            Button auth = Ui.button(this, "授权本机", true);
            auth.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { goAuth(P_MONITOR); }
            });
            w.addView(auth, Ui.btnLp(this, 10));
            c.addView(w, Ui.mp(this, 10));
        } else {
            final boolean shizukuInstalled = ShizukuBridge.isInstalled(this);
            final boolean shizukuBinder = shizukuInstalled && ShizukuBridge.binderAlive();
            final boolean shizukuPerm = shizukuBinder && ShizukuBridge.hasPermission();
            final boolean shizukuReady = shizukuPerm && ShizukuBridge.isServiceReady();
            if (shizukuInstalled && !shizukuReady) {
                LinearLayout w = Ui.card(this);
                w.addView(Ui.h2(this, "ADB（Shizuku）读取 CPU 与温度"));
                if (!shizukuBinder) {
                    w.addView(Ui.tv(this,
                            "已安装 Shizuku，但服务没有运行。请先在 Shizuku 中启动（ADB / 无线调试）；启动后回到本页即可申请 ADB 权限，不需要 Root。",
                            13, Ui.C_TEXT));
                    Button open = Ui.button(this, "打开 Shizuku", false);
                    open.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) { openShizukuApp(); }
                    });
                    w.addView(open, Ui.btnLp(this, 10));
                } else if (!shizukuPerm) {
                    w.addView(Ui.tv(this,
                            "CPU 与 SoC 温度曲线可通过 ADB（Shizuku）读取，不需要 Root。点击按钮后会由 Shizuku 管理器确认授权；授权后本页会自动使用 Shizuku。",
                            13, Ui.C_TEXT));
                    Button grant = Ui.button(this, "授权 ADB（Shizuku）", true);
                    grant.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) { requestShizukuPermission(); }
                    });
                    w.addView(grant, Ui.btnLp(this, 10));
                } else {
                    w.addView(Ui.tv(this, "Shizuku 已授权，正在连接 shell 服务…", 13, Ui.C_TEXT));
                    Button retry = Ui.button(this, "重试连接", false);
                    retry.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) { bindShizuku(); }
                    });
                    w.addView(retry, Ui.btnLp(this, 10));
                }
                c.addView(w, Ui.mp(this, 10));
            }
            if (shizukuInstalled && shizukuPerm && !shizukuReady) {
                c.post(new Runnable() {
                    public void run() {
                        if (page == P_MONITOR && alive()) bindShizuku();
                    }
                });
            }
        }
        cpuSpark = new SparkView(this, "CPU 使用率", Ui.C_ACCENT);
        gpuSpark = new SparkView(this, "GPU 使用率", Ui.C_OK);
        tempSpark = new SparkView(this, "SoC 温度", 0xFFFF7B72);
        tempSpark.setMax(100f);
        memSpark = new SparkView(this, "内存", Ui.C_WARN);
        cacheSpark = new SparkView(this, "缓存", 0xFFA371F7);
        batterySpark = new SparkView(this, "电池电量", 0xFF56D4DD);
        batterySpark.setMax(100f);
        powerSpark = new SparkView(this, "功耗估算（电池端粗算）", 0xFFF59E0B);
        powerSpark.setMax(30f);
        addChart(c, cpuSpark);
        addChart(c, gpuSpark);
        addChart(c, tempSpark);
        addChart(c, memSpark);
        addChart(c, cacheSpark);
        addChart(c, batterySpark);
        addChart(c, powerSpark);
        monitorSwap = Ui.tv(this, "", 12, Ui.C_DIM);
        c.addView(monitorSwap, Ui.mp(this, 6));
        monitorPowerNote = Ui.tv(this, "", 12, Ui.C_DIM);
        c.addView(monitorPowerNote, Ui.mp(this, 2));
        c.addView(Ui.tv(this,
                "CPU 优先 ADB（Shizuku，无需 Root）或 Root；GPU 直接读 sysfs，读不到会尝试 Shizuku；SoC 温度优先经 Shizuku 读取 /sys/class/thermal，失败时直接读取或 Root；Shizuku 与 Root 读取均需先完成本机授权；电池电量、温度与充电状态来自系统电池广播（BatteryManager），不需要新权限；内存、缓存、Swap 直接读取。本页不联网。",
                12, Ui.C_DIM), Ui.mp(this, 4));
        return Ui.scroll(this, c);
    }

    private void addChart(LinearLayout parent, SparkView view) {
        LinearLayout card = Ui.card(this);
        card.addView(view, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 128)));
        parent.addView(card, Ui.mp(this, 10));
    }

    private void startMonitor() {
        stopMonitor();
        MonitorRunner runner = new MonitorRunner();
        monitorRunner = runner;
        Thread t = new Thread(runner, "root-monitor");
        t.setDaemon(true);
        t.start();
    }

    private void stopMonitor() {
        if (monitorRunner != null) {
            monitorRunner.stop();
            monitorRunner = null;
        }
    }

    private void applyMonitorSample(Monitor.Sample s) {
        if (s == null || cpuSpark == null || gpuSpark == null || memSpark == null
                || cacheSpark == null || tempSpark == null || batterySpark == null
                || powerSpark == null || monitorPowerNote == null) return;
        if (s.cpu >= 0f) {
            cpuSpark.setAvailable(true);
            cpuSpark.add(s.cpu);
            cpuSpark.setValue(Monitor.formatPct(s.cpu));
            cpuSpark.setNote(s.cpuInfo);
        } else if (s.cpuAvailable) {
            cpuSpark.setAvailable(true);
            cpuSpark.setValue("采样中…");
            cpuSpark.setNote(s.cpuInfo);
        } else {
            cpuSpark.setAvailable(false);
            cpuSpark.setValue("不可用");
            cpuSpark.setNote(s.cpuInfo);
        }
        if (s.gpuAvailable) {
            gpuSpark.setAvailable(true);
            gpuSpark.add(s.gpu);
            gpuSpark.setValue(Monitor.formatPct(s.gpu));
            gpuSpark.setNote(s.gpuInfo);
        } else {
            gpuSpark.setAvailable(false);
            gpuSpark.setValue("不可用");
            gpuSpark.setNote(s.gpuInfo);
        }
        if (s.thermal != null && s.thermal.available) {
            tempSpark.setAvailable(true);
            tempSpark.add(s.thermal.socC);
            tempSpark.setValue(ThermalReader.formatC(s.thermal.socC));
            tempSpark.setNote(s.thermal.info);
        } else {
            tempSpark.setAvailable(false);
            tempSpark.setValue("不可用");
            tempSpark.setNote(s.thermal == null ? "" : s.thermal.info);
        }
        if (s.memPct >= 0f) {
            memSpark.setAvailable(true);
            memSpark.add(s.memPct);
            memSpark.setValue(Monitor.formatPct(s.memPct));
            memSpark.setNote("已用 " + Monitor.formatGb(s.memUsedKb) + " / " + Monitor.formatGb(s.memTotalKb));
        } else {
            memSpark.setAvailable(false);
            memSpark.setValue("不可用");
            memSpark.setNote("");
        }
        if (s.cachePct >= 0f) {
            cacheSpark.setAvailable(true);
            cacheSpark.add(s.cachePct);
            cacheSpark.setValue(Monitor.formatPct(s.cachePct));
            cacheSpark.setNote(Monitor.formatGb(s.cacheKb) + "（Cached+Buffers）");
        } else {
            cacheSpark.setAvailable(false);
            cacheSpark.setValue("不可用");
            cacheSpark.setNote("");
        }
        if (s.battery != null && s.battery.available) {
            batterySpark.setAvailable(true);
            batterySpark.add(s.battery.pct);
            batterySpark.setValue(s.battery.pct + "%");
            batterySpark.setNote(s.battery.info);
        } else {
            batterySpark.setAvailable(false);
            batterySpark.setValue("不可用");
            batterySpark.setNote(s.battery == null ? "" : s.battery.info);
        }
        String cpuFreq = s.maxCpuKhz > 0 ? "CPU 最高 " + Tuner.fmtCpuKhz(s.maxCpuKhz) : "CPU 频率未知";
        String thermal = "SoC " + (s.thermal != null && s.thermal.available
                ? ThermalReader.formatC(s.thermal.socC) : "未知")
                + " / 电池 " + (s.battery != null && s.battery.tempC >= 0f
                ? String.format(Locale.US, "%.1f°C", s.battery.tempC) : "未知");
        if (s.powerW >= 0f) {
            powerSpark.setAvailable(true);
            powerSpark.add(s.powerW);
            powerSpark.setValue(String.format(Locale.US, "%.2f W", s.powerW));
            String detail = "电池端粗算";
            if (s.battery != null && s.battery.currentUa != Integer.MIN_VALUE
                    && s.battery.voltageMv > 0) {
                detail += " · " + String.format(Locale.US, "%.0f mA @ %.2f V",
                        Math.abs(s.battery.currentUa) / 1000.0,
                        s.battery.voltageMv / 1000.0);
            }
            powerSpark.setNote(detail + " · " + cpuFreq);
        } else {
            powerSpark.setAvailable(false);
            powerSpark.setValue("不可用");
            powerSpark.setNote("设备未提供电流/电压；不猜测功耗");
        }
        boolean hot = (s.thermal != null && s.thermal.available && s.thermal.socC >= 75f)
                || (s.battery != null && s.battery.tempC >= 42f);
        monitorPowerNote.setText((hot
                ? "温度偏高：可能触发温控降频；这只是本地粗估提示，不能确认实际降频或功耗。 "
                : "功耗为电池端电压×电流的粗算，不是 SoC 瞬时功耗；未计充电效率/双电芯差异。 ")
                + thermal + " · " + cpuFreq);
        if (monitorSwap != null) {
            if (s.swapTotalKb > 0) {
                monitorSwap.setText("Swap / ZRAM：" + Monitor.formatGb(s.swapUsedKb) + " / " + Monitor.formatGb(s.swapTotalKb));
            } else {
                monitorSwap.setText("");
            }
        }
    }

    private final class MonitorRunner implements Runnable {
        private final Monitor sampler = new Monitor(MainActivity.this.getApplicationContext());
        // 采样线程只拿一个门禁快照：未完成本机授权时，即使 Shizuku 服务仍绑定也不读取。
        private final boolean allowPrivileged = hasDeviceAuth();
        private volatile boolean running = true;

        void stop() { running = false; }

        public void run() {
            while (running && alive()) {
                final Monitor.Sample s;
                try {
                    s = sampler.sample(allowPrivileged);
                } catch (Exception e) {
                    return;
                }
                if (!running) return;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (!running || !alive() || page != P_MONITOR) return;
                        applyMonitorSample(s);
                    }
                });
                try {
                    Thread.sleep(1000L);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    // ---------------------------------------------------------------- 同意管理

    private View buildConsent() {
        LinearLayout c = Ui.page(this);
        addBack(c, P_HOME);
        c.addView(Ui.title(this, "协议与授权"));
        c.addView(Ui.dim(this, "协议版本：" + LegalDocs.TERMS_VERSION + "　文档哈希：" + shortHash(docsHash)), Ui.mp(this, 2));

        LinearLayout first = Ui.card(this);
        first.addView(Ui.h2(this, "首次同意记录"));
        String rec1 = sp.getString("consent_record", "");
        first.addView(Ui.tv(this, rec1.length() > 0 ? rec1 : "无", 12, Ui.C_TEXT), Ui.mp(this, 4));
        c.addView(first, Ui.mp(this, 10));

        LinearLayout d = Ui.card(this);
        d.addView(Ui.h2(this, "逐设备授权记录"));
        String rec2 = sp.getString("device_record", "");
        d.addView(Ui.tv(this, rec2.length() > 0 ? rec2 : "无", 12, Ui.C_TEXT), Ui.mp(this, 4));
        c.addView(d, Ui.mp(this, 10));

        LinearLayout o = Ui.card(this);
        o.addView(Ui.h2(this, "在线诊断同意"));
        String rec3 = sp.getString("online_record", "");
        o.addView(Ui.tv(this, rec3.length() > 0 ? rec3 : (onlineConsent ? "已开启" : "未开启"), 12, Ui.C_TEXT), Ui.mp(this, 4));
        c.addView(o, Ui.mp(this, 10));

        Button docs = Ui.button(this, "查看完整说明（设备授权 · 风险自担）", false);
        docs.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                detailsBack = P_CONSENT;
                page = P_DETAILS;
                render();
            }
        });
        c.addView(docs, Ui.btnLp(this, 12));
        Button back = Ui.button(this, "返回", false);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { page = P_HOME; render(); }
        });
        c.addView(back, Ui.btnLp(this, 12));
        Button revoke = Ui.dangerButton(this, "撤回全部同意并清除记录");
        c.addView(revoke, Ui.btnLp(this, 8));
        revoke.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                new GlassSheet.Builder(MainActivity.this)
                        .setTitle("撤回全部同意？")
                        .setMessage("将清除首次同意、逐设备授权、在线同意和本机保存的引擎设置，并返回首次门禁。\n\n"
                                + "已经发生的系统/模块操作不会自动撤销；临时 Root 通常在重启后消失。\n\n继续？")
                        .setPositiveButton("撤回", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                // 撤回即失效：先停采样并释放 Shizuku UserService 绑定，
                                // 避免同一进程内旧绑定在重新同意后继续被使用。
                                stopMonitor();
                                ShizukuBridge.unbind();
                                authEpoch++;
                                sp.edit().clear().apply();
                                SecretStore.clearKey(MainActivity.this);
                                dev = null;
                                rootChecking = false;
                                rootChecked = false;
                                rootOk = false;
                                rootUsable = false;
                                rootTemporary = false;
                                rootTemporaryDetail = "";
                                rootKsuState = "";
                                rootOwnDaemon = false;
                                rootManagerPackages = "";
                                rootShellOnly = false;
                                rootShellOnlyDetail = "";
                                rootManager = "";
                                compatibilityFindings.clear();
                                compatibilityError = "";
                                compatibilityChecking = false;
                                modulesLoading = false;
                                modules.clear();
                                processes.clear();
                                modulesMessage = "";
                                procsMessage = "";
                                searchQuery = null;
                                repos.clear();
                                searchMessage = "";
                                searchJustDone = false;
                                searching = false;
                                engineBusy = false;
                                engineStatus = "";
                                onlineAnswer = "";
                                loadEnginePrefs();
                                page = P_WELCOME;
                                render();
                                Ui.toast(MainActivity.this, "已撤回同意");
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        return Ui.scroll(this, c);
    }

    private static String shortHash(String s) {
        if (s == null) return "";
        return s.length() <= 16 ? s : s.substring(0, 16) + "…";
    }
}
