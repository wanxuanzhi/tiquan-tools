package com.dsh.perf.root;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public class MainActivity extends Activity {
    private static final String PREFS = "rootkit";
    private static final String PHRASE = "我已知晓并承担风险";
    private static final String PHRASE_ALT = "I ACCEPT THE RISK";

    private static final int P_WELCOME = 10;
    private static final int P_DOC = 11;
    private static final int P_FINAL = 12;
    private static final int P_HOME = 13;
    private static final int P_SOLUTIONS = 14;
    private static final int P_MODULES = 15;
    private static final int P_ENGINE = 16;
    private static final int P_CONSENT = 17;
    private static final int P_AUTH = 18;

    private static final String DOC_FOOTER = "\n\n—— 本文档结束 ——";

    private SharedPreferences sp;
    private String docsHash = "";
    private int page = P_WELCOME;
    private int docIdx = 0;
    private DeviceInfo dev;
    private int authBack = P_HOME;

    private boolean rootChecking = false;
    private boolean rootChecked = false;
    private boolean rootOk = false;
    private String rootManager = "";

    private boolean modulesLoading = false;
    private String modulesMessage = "";
    private String procsMessage = "";
    private final List<RootBridge.ModuleInfo> modules = new ArrayList<RootBridge.ModuleInfo>();
    private final List<String> processes = new ArrayList<String>();

    private boolean searching = false;
    private String searchQuery = null;
    private String searchMessage = "";
    private boolean searchJustDone = false;
    private final List<Repo> repos = new ArrayList<Repo>();

    private boolean engineBusy = false;
    private String engineStatus = "";
    private String onlineAnswer = "";
    private String eBase = "";
    private String eModels = "";
    private String eKey = "";
    private String eQuestion = "";
    private boolean onlineConsent = false;

    private static final class Repo {
        String name, desc, url, updated;
        int stars;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        docsHash = LegalDocs.hashDocs(this);
        loadEnginePrefs();
        if (consentValid()) {
            dev = DeviceInfo.collect(this);
            page = P_HOME;
        } else {
            page = P_WELCOME;
        }
        render();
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

    @Override
    public void onBackPressed() {
        if (page == P_WELCOME || page == P_DOC || page == P_FINAL) {
            finishApp();
        } else if (page == P_AUTH) {
            page = authBack;
            render();
        } else if (page == P_HOME) {
            super.onBackPressed();
        } else {
            page = P_HOME;
            render();
        }
    }

    private void render() {
        if (page >= P_HOME && !consentValid()) page = P_WELCOME;
        if (page >= P_HOME && dev == null) dev = DeviceInfo.collect(this);
        View v;
        switch (page) {
            case P_DOC: v = buildDoc(); break;
            case P_FINAL: v = buildFinal(); break;
            case P_HOME: v = buildHome(); break;
            case P_SOLUTIONS: v = buildSolutions(); break;
            case P_MODULES: v = buildModules(); break;
            case P_ENGINE: v = buildEngine(); break;
            case P_CONSENT: v = buildConsent(); break;
            case P_AUTH: v = buildAuth(); break;
            default: v = buildWelcome(); break;
        }
        setContentView(v);
    }

    private void addBack(LinearLayout parent, final int target) {
        TextView t = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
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
        LinearLayout c = Ui.page(this);
        c.addView(Ui.dim(this, "调频·Root · 0.1.0 草案"));
        c.addView(Ui.title(this, "使用前必须阅读"));
        LinearLayout warn = new LinearLayout(this);
        warn.setOrientation(LinearLayout.VERTICAL);
        warn.setBackground(Ui.round(0xFF2B1012, 14, 1, Ui.C_DANGER, this));
        warn.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        warn.addView(Ui.tv(this, "高风险提示", 18, Ui.C_TEXT));
        warn.addView(Ui.tv(this,
                "本应用涉及临时 Root 与内核漏洞方案，可能导致设备损坏、变砖、数据丢失、保修失效与安全风险。"
                        + "只允许在您本人所有，或已取得设备所有人明确授权的设备上使用。",
                14, Ui.C_TEXT), Ui.mp(this, 4));
        warn.addView(Ui.tv(this,
                "在您完成全部同意前，本应用不会读取设备信息、不会联网、不会申请 ADB/Shizuku/Root，"
                        + "也不会启停任何模块或进程。",
                14, Ui.C_TEXT), Ui.mp(this, 6));
        c.addView(warn, Ui.mp(this, 12));

        c.addView(Ui.tv(this,
                "接下来共 7 份文件，必须逐份滚动到末尾并单独勾选同意；随后还要输入一句确认短语。",
                15, Ui.C_TEXT), Ui.mp(this, 14));
        c.addView(Ui.tv(this,
                "当前版本为草案 v0.1：运营主体、联系方式、适用法域等占位符尚未填写，正式发布前必须由律师审核。",
                13, Ui.C_DIM), Ui.mp(this, 6));

        Button start = Ui.button(this, "开始逐份阅读（1/7）", true);
        start.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                docIdx = 0;
                page = P_DOC;
                render();
            }
        });
        c.addView(start, Ui.btnLp(this, 16));

        Button exit = Ui.dangerButton(this, "不同意并退出");
        exit.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finishApp(); }
        });
        c.addView(exit, Ui.btnLp(this, 8));
        return Ui.scroll(this, c);
    }

    private View buildDoc() {
        if (docIdx < 0 || docIdx >= LegalDocs.FILES.length) docIdx = 0;
        final LinearLayout root = Ui.page(this);
        root.addView(Ui.dim(this, "第 " + (docIdx + 1) + " / " + LegalDocs.FILES.length + " 份"));
        root.addView(Ui.title(this, "《" + LegalDocs.TITLES[docIdx] + "》"));
        root.addView(Ui.dim(this, "草案 " + LegalDocs.TERMS_VERSION + " · 占位符待补，正式发布前须律师审核"));

        final ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackground(Ui.round(Ui.C_CARD, 14, 1, Ui.C_LINE, this));
        wrap.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        TextView body = Ui.tv(this, LegalDocs.read(this, docIdx) + DOC_FOOTER, 15, Ui.C_TEXT);
        wrap.addView(body);
        sv.addView(wrap);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        svLp.topMargin = Ui.dp(this, 10);
        root.addView(sv, svLp);

        final TextView hint = Ui.tv(this, "请滚动到本文档末尾，才能勾选同意。", 13, Ui.C_WARN);
        root.addView(hint, Ui.mp(this, 8));
        final CheckBox cb = Ui.check(this, "我已阅读并同意《" + LegalDocs.TITLES[docIdx] + "》");
        cb.setChecked(false);
        Ui.setEnabled(cb, false);
        root.addView(cb, Ui.mp(this, 4));
        final Button next = Ui.button(this, docIdx == LegalDocs.FILES.length - 1 ? "同意并进入最后确认" : "同意并继续", true);
        Ui.setEnabled(next, false);
        root.addView(next, Ui.btnLp(this, 10));
        Button exit = Ui.dangerButton(this, "不同意并退出");
        root.addView(exit, Ui.btnLp(this, 8));

        final boolean[] reached = {false};
        final Runnable markReached = new Runnable() {
            public void run() {
                if (reached[0]) return;
                reached[0] = true;
                Ui.setEnabled(cb, true);
                hint.setTextColor(Ui.C_OK);
                hint.setText("已到末尾。请勾选上方“我已阅读并同意”，再点继续。");
            }
        };
        sv.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            public void onScrollChange(View v, int scrollX, int scrollY, int oldX, int oldY) {
                if (!sv.canScrollVertically(1)) markReached.run();
            }
        });
        sv.post(new Runnable() {
            public void run() {
                if (!sv.canScrollVertically(1)) markReached.run();
            }
        });
        sv.postDelayed(new Runnable() {
            public void run() {
                if (!sv.canScrollVertically(1)) markReached.run();
            }
        }, 600);

        cb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                Ui.setEnabled(next, isChecked);
            }
        });
        next.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!cb.isChecked()) return;
                if (docIdx < LegalDocs.FILES.length - 1) {
                    docIdx++;
                    render();
                } else {
                    page = P_FINAL;
                    render();
                }
            }
        });
        exit.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finishApp(); }
        });
        return root;
    }

    private View buildFinal() {
        LinearLayout c = Ui.page(this);
        c.addView(Ui.title(this, "最后确认"));
        c.addView(Ui.tv(this, "7 份文件已逐份阅读并同意。最后请再确认以下事项，并输入确认短语：",
                15, Ui.C_TEXT), Ui.mp(this, 8));

        final CheckBox cbAge = Ui.check(this, "我已年满 18 周岁，或已取得监护人同意并受其陪同使用");
        final CheckBox cbOwner = Ui.check(this, "我确认该设备归我所有，或已取得设备所有人的明确授权");
        final CheckBox cbRisk = Ui.check(this, "我已知晓设备可能损坏、变砖、数据丢失，并已自行备份");
        final CheckBox cbUse = Ui.check(this, "我同意不将本应用用于未经授权的设备或违法用途");
        c.addView(cbAge, Ui.mp(this, 8));
        c.addView(cbOwner, Ui.mp(this, 2));
        c.addView(cbRisk, Ui.mp(this, 2));
        c.addView(cbUse, Ui.mp(this, 2));

        c.addView(Ui.dim(this, "请输入下面这句话（不含引号；也可输入英文 I ACCEPT THE RISK）："), Ui.mp(this, 12));
        TextView phraseShow = Ui.tv(this, PHRASE, 16, Ui.C_TEXT);
        phraseShow.setBackground(Ui.round(Ui.C_CARD2, 10, 1, Ui.C_LINE, this));
        phraseShow.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        c.addView(phraseShow, Ui.mp(this, 4));
        final EditText phraseEdit = Ui.edit(this, "在此输入确认短语", false);
        c.addView(phraseEdit, Ui.mp(this, 6));

        final Button agree = Ui.button(this, "同意并进入", true);
        Ui.setEnabled(agree, false);
        final Button exit = Ui.dangerButton(this, "不同意并退出");
        c.addView(agree, Ui.btnLp(this, 12));
        c.addView(exit, Ui.btnLp(this, 8));

        final Runnable upd = new Runnable() {
            public void run() {
                String entered = phraseEdit.getText().toString().trim();
                boolean ok = cbAge.isChecked() && cbOwner.isChecked() && cbRisk.isChecked()
                        && cbUse.isChecked() && (PHRASE.equals(entered) || PHRASE_ALT.equalsIgnoreCase(entered));
                Ui.setEnabled(agree, ok);
            }
        };
        CompoundButton.OnCheckedChangeListener cl = new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean checked) { upd.run(); }
        };
        cbAge.setOnCheckedChangeListener(cl);
        cbOwner.setOnCheckedChangeListener(cl);
        cbRisk.setOnCheckedChangeListener(cl);
        cbUse.setOnCheckedChangeListener(cl);
        phraseEdit.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            public void onTextChanged(CharSequence s, int st, int b, int c) {}
            public void afterTextChanged(Editable s) { upd.run(); }
        });
        agree.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String entered = phraseEdit.getText().toString().trim();
                boolean ok = cbAge.isChecked() && cbOwner.isChecked() && cbRisk.isChecked()
                        && cbUse.isChecked() && (PHRASE.equals(entered) || PHRASE_ALT.equalsIgnoreCase(entered));
                if (!ok) return;
                saveConsent(entered);
                loadEnginePrefs();
                dev = DeviceInfo.collect(MainActivity.this);
                page = P_HOME;
                render();
            }
        });
        exit.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finishApp(); }
        });
        return Ui.scroll(this, c);
    }

    private void saveConsent(String enteredPhrase) {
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
            rec.put("phrase_digest", LegalDocs.sha256(enteredPhrase));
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

    private String rootStatusText() {
        if (rootChecking) return "正在检测 Root（如系统弹出授权，请确认）…";
        if (!rootChecked) return "尚未检测";
        if (rootOk) return "已检测到 Root" + (rootManager.length() > 0 ? "（" + rootManager + "）" : "");
        return "未检测到 Root（没有 su 或授权被拒绝）";
    }

    private View buildHome() {
        LinearLayout c = Ui.page(this);
        c.addView(Ui.dim(this, "调频·Root · 0.1.0 草案"));
        c.addView(Ui.title(this, "调频·Root"));
        c.addView(Ui.dim(this, "本机信息、临时 Root 方案检索、模块与引擎入口。"), Ui.mp(this, 2));

        if (!hasDeviceAuth()) {
            LinearLayout warn = Ui.card(this);
            warn.setBackground(Ui.round(0xFF2B1012, 16, 1, Ui.C_DANGER, this));
            warn.addView(Ui.h2(this, "尚未完成本机授权"));
            warn.addView(Ui.tv(this, "首次同意不等于本机授权。在线搜索、检测 Root、模块/进程操作前，需要先完成逐设备授权。",
                    14, Ui.C_TEXT), Ui.mp(this, 4));
            Button auth = Ui.button(this, "授权本机", true);
            auth.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { goAuth(P_HOME); }
            });
            warn.addView(auth, Ui.btnLp(this, 10));
            c.addView(warn, Ui.mp(this, 12));
        }

        LinearLayout devCard = Ui.card(this);
        devCard.addView(Ui.h2(this, "本机"));
        devCard.addView(Ui.tv(this, dev.summary(), 13, Ui.C_TEXT), Ui.mp(this, 6));
        devCard.addView(Ui.tv(this,
                "本机授权：" + (hasDeviceAuth() ? "已授权，可用于 su 检测与联网检索" : "未授权")
                        + "\nRoot：" + rootStatusText(), 13, Ui.C_DIM), Ui.mp(this, 8));
        c.addView(devCard, Ui.mp(this, 12));

        LinearLayout action = Ui.card(this);
        action.addView(Ui.h2(this, "开始"));
        Button find = Ui.button(this, "查找临时 Root 方案", true);
        find.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { page = P_SOLUTIONS; render(); }
        });
        action.addView(find, Ui.btnLp(this, 10));

        LinearLayout r1 = Ui.row(this);
        Button mods = Ui.button(this, "模块与进程", false);
        mods.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { page = P_MODULES; render(); }
        });
        Button eng = Ui.button(this, "引擎", false);
        eng.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { page = P_ENGINE; render(); }
        });
        r1.addView(mods, Ui.wp(this, 1f, 0));
        r1.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        r1.addView(eng, Ui.wp(this, 1f, 0));
        action.addView(r1, Ui.mp(this, 10));

        LinearLayout r2 = Ui.row(this);
        Button check = Ui.button(this, rootChecking ? "检测中…" : "检测 Root", false);
        check.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!hasDeviceAuth()) {
                    Ui.toast(MainActivity.this, "请先完成本机授权");
                    goAuth(P_HOME);
                } else if (!rootChecking) {
                    checkRoot();
                }
            }
        });
        Button consent = Ui.button(this, "协议与授权", false);
        consent.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { page = P_CONSENT; render(); }
        });
        r2.addView(check, Ui.wp(this, 1f, 0));
        r2.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        r2.addView(consent, Ui.wp(this, 1f, 0));
        action.addView(r2, Ui.mp(this, 8));
        c.addView(action, Ui.mp(this, 12));

        c.addView(Ui.tv(this,
                "提示：本应用不内置漏洞利用程序，也不自动下载/执行任何方案；方案列表只是公开链接与检索入口。",
                12, Ui.C_DIM), Ui.mp(this, 12));
        return Ui.scroll(this, c);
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
        w.setBackground(Ui.round(0xFF1B2430, 16, 1, Ui.C_LINE, this));
        w.addView(Ui.tv(this,
                "授权后：\n· 使用 su（由 Root 管理器弹窗授权）检测 Root、读取 /data/adb/modules 与相关进程；\n"
                        + "· 将本机型号、代号、内核版本与查询词发送到 GitHub 公开仓库检索（api.github.com）；\n"
                        + "· 不自动下载/执行漏洞或脚本；每次启停模块仍会单独确认。",
                14, Ui.C_TEXT));
        c.addView(w, Ui.mp(this, 10));

        final CheckBox c1 = Ui.check(this, "我确认这台设备归我所有，或我已取得设备所有人的明确授权");
        final CheckBox c2 = Ui.check(this, "如非本人所有，我已取得设备所有者签署的《设备所有者授权确认书》");
        final CheckBox c3 = Ui.check(this, "我同意把型号、代号、内核版本与查询词发送给 GitHub 公开仓库检索服务（api.github.com）");
        final CheckBox c4 = Ui.check(this, "我理解第三方 Root/漏洞方案可能导致设备损坏、数据丢失或被植入恶意代码，会自行核对来源与校验值");
        c.addView(c1, Ui.mp(this, 8));
        c.addView(c2, Ui.mp(this, 2));
        c.addView(c3, Ui.mp(this, 2));
        c.addView(c4, Ui.mp(this, 2));

        final Button ok = Ui.button(this, "同意并授权本机", true);
        Ui.setEnabled(ok, false);
        c.addView(ok, Ui.btnLp(this, 12));
        Button cancel = Ui.button(this, "取消", false);
        c.addView(cancel, Ui.btnLp(this, 8));

        final Runnable upd = new Runnable() {
            public void run() {
                Ui.setEnabled(ok, c1.isChecked() && c2.isChecked() && c3.isChecked() && c4.isChecked());
            }
        };
        CompoundButton.OnCheckedChangeListener l = new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean checked) { upd.run(); }
        };
        c1.setOnCheckedChangeListener(l);
        c2.setOnCheckedChangeListener(l);
        c3.setOnCheckedChangeListener(l);
        c4.setOnCheckedChangeListener(l);

        ok.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!(c1.isChecked() && c2.isChecked() && c3.isChecked() && c4.isChecked())) return;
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

    private View buildSolutions() {
        LinearLayout c = Ui.page(this);
        addBack(c, P_HOME);
        c.addView(Ui.title(this, "临时 Root 方案"));
        c.addView(Ui.dim(this, "公开项目导航 + GitHub 检索 · 本应用不内置、不自动执行任何漏洞程序"), Ui.mp(this, 2));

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

        LinearLayout search = Ui.card(this);
        search.addView(Ui.h2(this, "在线检索 GitHub"));
        if (!hasDeviceAuth()) {
            search.addView(Ui.tv(this, "需要先完成本机授权，才能把查询发到 GitHub。", 14, Ui.C_TEXT), Ui.mp(this, 4));
            Button auth = Ui.button(this, "授权本机并允许联网", true);
            auth.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { goAuth(P_SOLUTIONS); }
            });
            search.addView(auth, Ui.btnLp(this, 10));
        } else {
            search.addView(Ui.tv(this, "查询将发送到 api.github.com；只检索公开仓库，不会下载或执行任何代码。", 12, Ui.C_DIM), Ui.mp(this, 2));
            if (searchQuery == null) searchQuery = dev.device + " " + dev.model + " root";
            final EditText q = Ui.edit(this, "搜索词，例如：代号 + root / GhostLock / DirtyFrag", false);
            q.setText(searchQuery);
            search.addView(q, Ui.mp(this, 8));
            final Button go = Ui.button(this, searching ? "搜索中…" : "搜索 GitHub", true);
            Ui.setEnabled(go, !searching);
            search.addView(go, Ui.btnLp(this, 8));
            if (searchMessage.length() > 0) {
                search.addView(Ui.tv(this, searchMessage, 13, Ui.C_WARN), Ui.mp(this, 6));
            }
            if (repos.size() > 0) {
                search.addView(Ui.tv(this, "结果（点“打开”查看仓库；不代表适用于本机）", 13, Ui.C_DIM), Ui.mp(this, 8));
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
        if (searchJustDone) {
            searchJustDone = false;
            sv.post(new Runnable() {
                public void run() { sv.fullScroll(View.FOCUS_DOWN); }
            });
        }
        return sv;
    }

    private View buildSolutionsWrap() {
        return buildSolutions();
    }

    private void startSearch() {
        if (searching) return;
        if (!hasDeviceAuth()) {
            goAuth(P_SOLUTIONS);
            return;
        }
        final String q = searchQuery;
        searching = true;
        searchMessage = "搜索中…";
        searchJustDone = false;
        render();
        new Thread(new Runnable() {
            public void run() {
                String url = "https://api.github.com/search/repositories?q=" + Net.urlEncode(q) + "&per_page=10";
                Net.Resp resp = Net.request("GET", url, null, null, "application/vnd.github+json", 22000);
                final List<Repo> found = new ArrayList<Repo>();
                String msg;
                if (!resp.ok()) {
                    String detail = resp.error.length() > 0 ? resp.error : shorten(resp.body, 180);
                    msg = "GitHub 请求失败：HTTP " + resp.code + " " + detail;
                } else {
                    try {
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
                    } catch (Exception e) {
                        msg = "GitHub 响应解析失败：" + e.getClass().getSimpleName();
                    }
                }
                final String fmsg = msg;
                runOnUiThread(new Runnable() {
                    public void run() {
                        searching = false;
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
        if (url == null) return;
        if (!(url.startsWith("https://") || url.startsWith("http://"))) {
            Ui.toast(this, "只允许打开 http/https 链接");
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Ui.toast(this, "无法打开链接");
        }
    }

    // ---------------------------------------------------------------- 模块与进程

    private View buildModules() {
        LinearLayout c = Ui.page(this);
        addBack(c, P_HOME);
        c.addView(Ui.title(this, "模块与进程"));
        c.addView(Ui.dim(this, "需要本机授权 + 可用的 su（Root）。本应用不自动下载或执行提权方案。"), Ui.mp(this, 2));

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
        LinearLayout rr = Ui.row(this);
        Button check = Ui.button(this, rootChecking ? "检测中…" : "检测 Root", true);
        Ui.setEnabled(check, !rootChecking);
        check.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!rootChecking) checkRoot();
            }
        });
        Button refresh = Ui.button(this, "刷新模块/进程", false);
        Ui.setEnabled(refresh, rootOk && !modulesLoading);
        refresh.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (rootOk) loadModulesAsync();
            }
        });
        rr.addView(check, Ui.wp(this, 1f, 0));
        rr.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        rr.addView(refresh, Ui.wp(this, 1f, 0));
        rootCard.addView(rr, Ui.mp(this, 10));
        c.addView(rootCard, Ui.mp(this, 10));

        if (!rootChecked && !rootChecking) {
            c.addView(Ui.tv(this, "点“检测 Root”后，系统可能弹出 Root 管理器的授权框；拒绝也没有关系。",
                    13, Ui.C_DIM), Ui.mp(this, 8));
        }

        if (rootChecked && !rootOk) {
            LinearLayout w = Ui.card(this);
            w.addView(Ui.tv(this, "没有检测到可用的 Root。可以先到“临时 Root 方案”页查找按机型/内核匹配的公开项目；"
                    + "取得临时 Root 后回到本页刷新。", 14, Ui.C_TEXT));
            Button solutions = Ui.button(this, "去方案页", true);
            solutions.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { page = P_SOLUTIONS; render(); }
            });
            w.addView(solutions, Ui.btnLp(this, 10));
            c.addView(w, Ui.mp(this, 10));
        }

        if (rootOk) {
            if (modulesLoading) {
                c.addView(Ui.tv(this, "正在读取模块与相关进程…", 14, Ui.C_TEXT), Ui.mp(this, 12));
            } else {
                c.addView(Ui.tv(this, "模块（" + modules.size() + "）", 17, Ui.C_TEXT), Ui.mp(this, 14));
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

    private void checkRoot() {
        if (rootChecking) return;
        if (!hasDeviceAuth()) { goAuth(authBack); return; }
        rootChecking = true;
        rootChecked = false;
        rootOk = false;
        rootManager = "";
        modules.clear();
        processes.clear();
        modulesMessage = "";
        procsMessage = "";
        render();
        new Thread(new Runnable() {
            public void run() {
                final boolean ok = RootBridge.isRootAvailable();
                final String mgr = ok ? RootBridge.rootManager() : "";
                runOnUiThread(new Runnable() {
                    public void run() {
                        rootChecking = false;
                        rootChecked = true;
                        rootOk = ok;
                        rootManager = mgr;
                        if (page == P_HOME || page == P_MODULES || page == P_ENGINE || page == P_SOLUTIONS) render();
                        if (ok) loadModulesAsync();
                    }
                });
            }
        }).start();
    }

    private void loadModulesAsync() {
        if (modulesLoading) return;
        modulesLoading = true;
        modulesMessage = "";
        procsMessage = "";
        render();
        new Thread(new Runnable() {
            public void run() {
                final List<RootBridge.ModuleInfo> ms = RootBridge.listModules();
                final List<String> ps = RootBridge.listProcesses();
                final String mm = ms.isEmpty() ? "未读取到模块（可能 /data/adb/modules 为空或 su 被拒绝）。" : "";
                final String pm = ps.isEmpty() ? "未发现匹配的相关进程。" : "";
                runOnUiThread(new Runnable() {
                    public void run() {
                        modulesLoading = false;
                        modules.clear();
                        modules.addAll(ms);
                        processes.clear();
                        processes.addAll(ps);
                        modulesMessage = mm;
                        procsMessage = pm;
                        if (page == P_HOME || page == P_MODULES || page == P_ENGINE) render();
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
        new AlertDialog.Builder(this)
                .setTitle((m.enabled ? "停用" : "启用") + "模块？")
                .setMessage("模块：" + m.name + "（" + m.id + "）\n\n"
                        + "· 只写入或移除 disable 文件；通常要重启后才真正生效。\n"
                        + "· 临时 Root 在重启后会失效。\n"
                        + "· 不兼容的模块可能影响系统稳定性；请确认来源可信。\n\n继续？")
                .setPositiveButton("继续", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        modulesMessage = "正在写入…";
                        modulesLoading = true;
                        render();
                        new Thread(new Runnable() {
                            public void run() {
                                final boolean ok = RootBridge.setModuleEnabled(m.id, !m.enabled);
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        modulesLoading = false;
                                        Ui.toast(MainActivity.this, ok ? "已写入，重启后通常生效" : "操作失败（su 被拒绝或模块不存在）");
                                        loadModulesAsync();
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------------------------------------------------------- 引擎

    private void loadEnginePrefs() {
        eBase = sp.getString("engine_base", "http://127.0.0.1:7863/v1");
        eModels = sp.getString("engine_models", "cn:deepseek-v4.1-flash,cn:deepseek-v4-pro");
        eKey = sp.getString("engine_key", "");
        eQuestion = sp.getString("engine_question", "为这台手机判断临时 Root 路线，并说明怎么安全查看/启用模块。");
        onlineConsent = sp.getBoolean("online_consent", false);
    }

    private void saveEnginePrefs() {
        sp.edit()
                .putString("engine_base", eBase)
                .putString("engine_models", eModels)
                .putString("engine_key", eKey)
                .putString("engine_question", eQuestion)
                .apply();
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

    private View buildEngine() {
        LinearLayout c = Ui.page(this);
        addBack(c, P_HOME);
        c.addView(Ui.title(this, "引擎"));
        c.addView(Ui.dim(this, "本地规则（离线） + OpenAI 兼容模型（联网） · 只给建议，不自动执行"), Ui.mp(this, 2));

        LinearLayout local = Ui.card(this);
        local.addView(Ui.h2(this, "本地规则引擎（离线）"));
        TextView offline = Ui.tv(this, Engine.offlinePlan(dev, rootChecked, rootOk, rootManager, modules), 13, Ui.C_TEXT);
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
        online.addView(Ui.tv(this, "API Key（只保存本机应用私有存储，不写入日志）：", 13, Ui.C_DIM), Ui.mp(this, 6));
        final EditText keyEdit = Ui.password(this, "API Key");
        keyEdit.setText(eKey);
        online.addView(keyEdit, Ui.mp(this, 2));
        online.addView(Ui.tv(this, "要问模型的问题：", 13, Ui.C_DIM), Ui.mp(this, 6));
        final EditText qEdit = Ui.edit(this, "例如：这台机器能走哪些路线？", true);
        qEdit.setText(eQuestion);
        online.addView(qEdit, Ui.mp(this, 2));

        final CheckBox consent = Ui.check(this,
                "同意联网：将本机型号、内核、Root/模块状态摘要与上面的问题发送给我配置的模型服务（详见隐私政策/自动化同意书）");
        consent.setChecked(onlineConsent);
        online.addView(consent, Ui.mp(this, 8));

        final Button diag = Ui.button(this, engineBusy ? "诊断中…" : "联网诊断", true);
        Ui.setEnabled(diag, !engineBusy);
        consent.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                saveOnlineConsent(checked);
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
                eKey = keyEdit.getText().toString().trim();
                eQuestion = qEdit.getText().toString().trim();
                if (eBase.length() == 0 || eModels.length() == 0) {
                    Ui.toast(MainActivity.this, "请填写接口地址和模型");
                    return;
                }
                if (eQuestion.length() == 0) {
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
        engineBusy = true;
        engineStatus = "正在请求模型…";
        onlineAnswer = "";
        saveEnginePrefs();
        render();
        final String base = eBase, models = eModels, key = eKey, q = eQuestion;
        new Thread(new Runnable() {
            public void run() {
                final String ans = Engine.onlineDiagnose(dev, rootChecked, rootOk, rootManager, modules, base, models, key, q);
                runOnUiThread(new Runnable() {
                    public void run() {
                        engineBusy = false;
                        engineStatus = "";
                        onlineAnswer = ans;
                        if (page == P_ENGINE) render();
                    }
                });
            }
        }).start();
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

        Button back = Ui.button(this, "返回", false);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { page = P_HOME; render(); }
        });
        c.addView(back, Ui.btnLp(this, 12));
        Button revoke = Ui.dangerButton(this, "撤回全部同意并清除记录");
        c.addView(revoke, Ui.btnLp(this, 8));
        revoke.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("撤回全部同意？")
                        .setMessage("将清除首次同意、逐设备授权、在线同意和本机保存的引擎设置，并返回首次门禁。\n\n"
                                + "已经发生的系统/模块操作不会自动撤销；临时 Root 通常在重启后消失。\n\n继续？")
                        .setPositiveButton("撤回", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                sp.edit().clear().apply();
                                dev = null;
                                rootChecking = false;
                                rootChecked = false;
                                rootOk = false;
                                rootManager = "";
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
