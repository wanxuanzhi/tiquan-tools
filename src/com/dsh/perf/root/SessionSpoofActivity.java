package com.dsh.perf.root;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * v0.30 会话级伪装与反检测的独立控制页。它只把写操作交给 SessionSpoofManager；
 * 页面本身不拼接任意 sysfs 路径，选择项固定为白名单。默认离线。
 */
public class SessionSpoofActivity extends Activity {
    private final List<MetricBus.Token> tokens = new ArrayList<MetricBus.Token>();
    private final List<MetricBus.Listener> listenerRefs = new ArrayList<MetricBus.Listener>();
    private SessionSpoofManager.Capabilities caps;
    private boolean probing;
    private TextView sessionBadge;
    private TextView capView;
    private TextView detectSummary;
    private TextView detectList;
    private TextView compareView;
    private TextView mountStatus;
    private TextView propStatus;
    private TextView selinuxResult;
    private Switch hostSw;
    private Switch systemSw;
    private Switch vendorSw;
    private EditText hostsEdit;
    private Switch hideRootSw;
    private Switch patchSw;
    private EditText patchEdit;
    private EditText customKey;
    private EditText customValue;
    private EditText sepolicyEdit;
    private String lastDetectScope = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        setContentView(Ui.backgroundWrap(this, Ui.scroll(this, buildPage())));
        new Thread(new Runnable() {
            public void run() {
                SessionSpoofManager.recoverIfNeeded(SessionSpoofActivity.this);
                final SessionSpoofManager.Capabilities c = SessionSpoofManager.probe(SessionSpoofActivity.this);
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;
                        caps = c;
                        refreshUi();
                    }
                });
            }
        }, "session-spoof-init").start();
        refreshUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        SessionSpoofManager.consumeEndedIfNeeded(this);
        MetricBus.install(this);
        MetricBus.Listener activeListener = new MetricBus.Listener() {
            public void onMetric(String key, String value) { refreshBadge(); }
        };
        MetricBus.Listener scoreListener = new MetricBus.Listener() {
            public void onMetric(String key, String value) { refreshBadge(); }
        };
        MetricBus.Listener hideListener = new MetricBus.Listener() {
            public void onMetric(String key, String value) { refreshBadge(); }
        };
        listenerRefs.add(activeListener);
        listenerRefs.add(scoreListener);
        listenerRefs.add(hideListener);
        tokens.add(MetricBus.subscribe(MetricBus.SESSION_ACTIVE, activeListener));
        tokens.add(MetricBus.subscribe(MetricBus.DETECT_SCORE, scoreListener));
        tokens.add(MetricBus.subscribe(MetricBus.SESSION_HIDE, hideListener));
        refreshBadge();
    }

    @Override
    protected void onPause() {
        for (MetricBus.Token t : tokens) if (t != null) t.close();
        tokens.clear();
        listenerRefs.clear();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        for (MetricBus.Token t : tokens) if (t != null) t.close();
        tokens.clear();
        listenerRefs.clear();
        if (!isChangingConfigurations()) {
            final Activity a = this;
            new Thread(new Runnable() {
                public void run() { SessionSpoofManager.restoreAll(a); }
            }, "session-spoof-exit").start();
        }
        super.onDestroy();
    }

    private View buildPage() {
        final boolean en = I18n.english(this);
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, I18n.t(this, "‹ 返回", "‹ Back"), 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        page.addView(back);
        page.addView(Ui.dim(this, I18n.t(this, "实验性 · v0.35.2 · 仅会话/隔离命名空间",
                "Experimental · v0.30 · session / private namespace")));
        page.addView(Ui.title(this, I18n.t(this, "会话级伪装与反检测", "Session spoof & anti-detection")));
        sessionBadge = Ui.tv(this, "会话：未探测", 12, Ui.C_CYAN);
        page.addView(sessionBadge, Ui.mp(this, 3));

        LinearLayout warn = Ui.cardStatus(this, GlassDrawable.STYLE_DANGER);
        warn.addView(Ui.h2(this, I18n.t(this, "先读边界", "Read the boundary first")));
        warn.addView(Ui.tv(this, I18n.t(this,
                        "属性通过 resetprop -n 改内存值，退出/超时自动恢复；挂载/白化只在独立 root helper 的私有 mount namespace，其他应用和本应用进程都看不到。SELinux 只做语法检查，不 apply。包名和全局挂载不隐藏；反检测隐藏需通过 nsenter 在 helper 内复测。所有写入需滑动确认，失败自动回滚。",
                        "Properties use resetprop -n in memory only and auto-restore on exit/timeout. Mounts/whiteouts live only in a separate root helper's private mount namespace, invisible to other apps and this app's own process. SELinux is syntax-check only; no apply. Package names and global mounts are not hidden; the anti-detect test enters that helper via nsenter. Every write uses slide confirmation and automatic rollback."),
                12, Ui.C_TEXT), Ui.mp(this, 4));
        page.addView(warn, Ui.mp(this, 10));

        LinearLayout capCard = Ui.card(this);
        capCard.addView(Ui.h2(this, I18n.t(this, "能力与 profile", "Capabilities & profile")));
        capView = Ui.tv(this, "能力未探测…", 12, Ui.C_TEXT);
        capView.setTypeface(android.graphics.Typeface.MONOSPACE);
        capCard.addView(capView, Ui.mp(this, 4));
        Button probe = Ui.smallCapsule(this, I18n.t(this, "重新探测（只读）", "Re-probe (read-only)"));
        probe.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { probeAsync(); }
        });
        capCard.addView(probe, Ui.mp(this, 8));
        page.addView(capCard, Ui.mp(this, 12));

        LinearLayout mountCard = Ui.card(this);
        mountCard.addView(Ui.h2(this, I18n.t(this, "会话挂载 / OverlayFS", "Session mounts / OverlayFS")));
        mountCard.addView(Ui.tv(this, I18n.t(this,
                        "只允许 /system/etc/hosts（bind）与 /system/etc、/vendor/etc（overlay，tmpfs upperdir）。全部在独立 root helper 的私有 mount namespace 内，只有该 helper 及 nsenter 子进程可见；结束会话、应用退出或 30 分钟内无心跳即消失。",
                        "Only /system/etc/hosts (bind) and /system/etc, /vendor/etc (overlay with tmpfs upperdir). All inside a separate root helper's private mount namespace, visible only to that helper and nsenter children; sessions disappear on exit or after 30 minutes without heartbeat."),
                11.5f, Ui.C_DIM), Ui.mp(this, 4));
        hostSw = switchRow(mountCard, I18n.t(this, "hosts 覆盖（bind，私有命名空间）",
                "hosts override (bind, private namespace)"), true);
        systemSw = switchRow(mountCard, I18n.t(this, "/system/etc 可写 overlay", "/system/etc writable overlay"), false);
        vendorSw = switchRow(mountCard, I18n.t(this, "/vendor/etc 可写 overlay", "/vendor/etc writable overlay"), false);
        hostsEdit = Ui.edit(this, I18n.t(this, "127.0.0.1 localhost", "127.0.0.1 localhost"), true);
        hostsEdit.setText("127.0.0.1 localhost\n::1 ip6-localhost\n");
        hostsEdit.setMinLines(2);
        mountCard.addView(hostsEdit, Ui.mp(this, 6));
        mountStatus = Ui.tv(this, "", 11.5f, Ui.C_DIM);
        mountCard.addView(mountStatus, Ui.mp(this, 4));
        Button mount = Ui.smallCapsule(this, I18n.t(this, "应用隔离挂载（滑动确认）", "Apply private mounts (slide)"));
        mount.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { applyMounts(); }
        });
        mountCard.addView(mount, Ui.mp(this, 8));
        page.addView(mountCard, Ui.mp(this, 12));

        LinearLayout propCard = Ui.card(this);
        propCard.addView(Ui.h2(this, I18n.t(this, "ro.* / 内存属性伪装", "ro.* / runtime property spoof")));
        propCard.addView(Ui.tv(this, I18n.t(this,
                        "只允许白名单属性；禁止 persist.*，不传 -p。隐藏预设覆盖 verified boot、bootloader、debuggable、secure、ADB、build.type/tags；补丁日期由你确认。su 路径/包名/挂载不会被本项隐藏。",
                        "Only allowlisted properties; persist.* and -p are forbidden. The hide preset covers verified boot, bootloader, debuggable, secure, ADB and build.type/tags; you choose the security-patch date. su paths, package names and mounts are not hidden by this item."),
                11.5f, Ui.C_DIM), Ui.mp(this, 4));
        hideRootSw = switchRow(propCard, I18n.t(this, "应用隐藏临时 Root 预设", "Apply hide-temporary-root preset"), true);
        patchSw = switchRow(propCard, I18n.t(this, "同时伪装安全补丁日期", "Also spoof security patch date"), true);
        patchEdit = Ui.edit(this, "2026-12-05", false);
        patchEdit.setInputType(InputType.TYPE_CLASS_TEXT);
        patchEdit.setText(defaultPatchDate());
        propCard.addView(patchEdit, Ui.mp(this, 4));
        propCard.addView(Ui.tv(this, I18n.t(this, "自定义白名单属性（可选，键必须在下述列表内）",
                "Custom allowlisted property (optional; key must be in the list below)"), 10.5f, Ui.C_DIM), Ui.mp(this, 8));
        customKey = Ui.edit(this, "ro.*", false);
        propCard.addView(customKey, Ui.mp(this, 3));
        customValue = Ui.edit(this, I18n.t(this, "值", "value"), false);
        propCard.addView(customValue, Ui.mp(this, 3));
        propCard.addView(Ui.tv(this, SessionSpoofPolicy.allowedKeysText(en), 10.5f, Ui.C_DIM), Ui.mp(this, 4));
        propStatus = Ui.tv(this, "", 11.5f, Ui.C_DIM);
        propCard.addView(propStatus, Ui.mp(this, 4));
        Button applyProp = Ui.smallCapsule(this, I18n.t(this, "应用属性（滑动确认）", "Apply properties (slide)"));
        applyProp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { applyProperties(); }
        });
        propCard.addView(applyProp, Ui.mp(this, 8));
        page.addView(propCard, Ui.mp(this, 12));

        LinearLayout selinuxCard = Ui.card(this);
        selinuxCard.addView(Ui.h2(this, I18n.t(this, "SELinux 策略微调（仅检查）", "SELinux micro-policy (check only)")));
        selinuxCard.addView(Ui.tv(this, I18n.t(this,
                        "本机 KernelSU 的 sepolicy patch/apply 会立即修改全局策略，无法可靠按会话撤销；v0.30.1 经实测后仍只调用 sepolicy check 做语法解析，不校验类型/权限是否存在，也不执行 apply。",
                        "KernelSU sepolicy patch/apply changes the global policy immediately and cannot be reliably reverted per session. After testing, v0.30.1 still only runs sepolicy check for syntax; it does not validate types/permissions and never applies a rule."),
                11.5f, Ui.C_DIM), Ui.mp(this, 4));
        sepolicyEdit = Ui.edit(this, I18n.t(this, "例如 allow system_server zygote unix_stream_socket connectto（每条一行，分号可省）",
                "e.g. allow system_server zygote unix_stream_socket connectto (one per line; semicolons optional)"), true);
        sepolicyEdit.setMinLines(2);
        selinuxCard.addView(sepolicyEdit, Ui.mp(this, 6));
        Button check = Ui.smallCapsule(this, I18n.t(this, "仅检查规则（不改策略）", "Check rules only (no policy change)"));
        check.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { checkSepolicy(); }
        });
        selinuxCard.addView(check, Ui.mp(this, 8));
        selinuxResult = Ui.tv(this, "", 11.5f, Ui.C_DIM);
        selinuxCard.addView(selinuxResult, Ui.mp(this, 4));
        page.addView(selinuxCard, Ui.mp(this, 12));

        LinearLayout detectCard = Ui.card(this);
        detectCard.addView(Ui.h2(this, I18n.t(this, "反检测自检（本地）", "Anti-detection self-test (local)")));
        detectCard.addView(Ui.tv(this, I18n.t(this,
                        "只读检查 su 路径、KernelSU/Magisk/模块目录、挂载痕迹、属性、管理器包名和本应用包名。分数仅代表本地暴露面，不等同于第三方检测结果。一键真实隐藏会在会话 helper 的私有 namespace 内白化 su 路径与 /data/adb，并应用临时属性；包名和全局挂载不隐藏，该 namespace 对其他应用及本应用进程不可见。",
                        "Read-only checks for su paths, KernelSU/Magisk/module dirs, mounts, properties, manager packages and this app's package name. The score reflects local exposure only, not a third-party detector. One-tap real hide whiteouts su paths and /data/adb inside the session helper's private namespace and applies temporary properties; package names and global mounts are not hidden, and that namespace is invisible to other apps and this app's own process."),
                11.5f, Ui.C_DIM), Ui.mp(this, 4));
        detectSummary = Ui.tv(this, "", 13, Ui.C_TEXT);
        detectCard.addView(detectSummary, Ui.mp(this, 6));
        detectList = Ui.tv(this, "", 11.5f, Ui.C_DIM);
        detectList.setTypeface(android.graphics.Typeface.MONOSPACE);
        detectCard.addView(detectList, Ui.mp(this, 4));
        compareView = Ui.tv(this, "", 11.5f, Ui.C_CYAN);
        detectCard.addView(compareView, Ui.mp(this, 4));
        LinearLayout detectButtons = Ui.row(this);
        Button run = Ui.smallCapsule(this, I18n.t(this, "运行自检", "Run self-test"));
        run.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { runDetection(false); }
        });
        detectButtons.addView(run, Ui.wp(this, 1f, 0));
        Button hide = Ui.smallCapsule(this, I18n.t(this, "一键真实隐藏（滑动）", "Real hide (slide)"));
        hide.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { hideOneClick(); }
        });
        detectButtons.addView(hide, Ui.wp(this, 1f, 0));
        detectCard.addView(detectButtons, Ui.mp(this, 8));
        Button restore = Ui.smallCapsule(this, I18n.t(this, "结束会话并恢复", "End session & restore"));
        restore.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { restoreWithConfirm(true); }
        });
        detectCard.addView(restore, Ui.mp(this, 8));
        page.addView(detectCard, Ui.mp(this, 12));

        Button copy = Ui.smallCapsule(this, I18n.t(this, "复制脱敏诊断", "Copy redacted diagnostics"));
        copy.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { DiagnosticClipboard.copyRedacted(SessionSpoofActivity.this); }
        });
        page.addView(copy, Ui.mp(this, 12));
        page.addView(Ui.tv(this, I18n.t(this, "本功能默认离线；所有写操作只走本页与滑动确认。没有精确 profile 时会明确显示“仅实验性”。",
                "Offline by default; all writes happen only here with slide confirmation. If no exact profile matches, the UI clearly says experimental only."),
                11, Ui.C_DIM), Ui.mp(this, 10));
        return page;
    }

    private String defaultPatchDate() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int y = cal.get(java.util.Calendar.YEAR);
        int m = cal.get(java.util.Calendar.MONTH) + 1;
        return y + "-" + (m < 10 ? "0" : "") + m + "-05";
    }

    private Switch switchRow(LinearLayout card, String label, boolean checked) {
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = Ui.tv(this, label, 12.5f, Ui.C_TEXT);
        row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(this);
        sw.setChecked(checked);
        row.addView(sw);
        card.addView(row, Ui.mp(this, 6));
        return sw;
    }

    private void probeAsync() {
        if (probing) return;
        probing = true;
        final GlassLoading loading = GlassLoading.show(this, I18n.t(this, "正在读取挂载/resetprop/sepolicy 能力…",
                "Probing mounts, resetprop and sepolicy…"));
        new Thread(new Runnable() {
            public void run() {
                SessionSpoofManager.recoverIfNeeded(SessionSpoofActivity.this);
                final SessionSpoofManager.Capabilities c = SessionSpoofManager.probe(SessionSpoofActivity.this);
                runOnUiThread(new Runnable() {
                    public void run() {
                        probing = false;
                        loading.dismiss();
                        if (isFinishing()) return;
                        caps = c;
                        refreshUi();
                    }
                });
            }
        }, "session-spoof-probe").start();
    }

    private void refreshUi() {
        if (capView == null) return;
        SessionSpoofManager.consumeEndedIfNeeded(this);
        SessionSpoofManager.Capabilities c = caps;
        SessionSpoofManager.State s = SessionSpoofManager.current(this);
        StringBuilder b = new StringBuilder();
        if (c == null) {
            b.append(I18n.t(this, "能力未探测", "Capabilities not probed"));
        } else {
            b.append("root=").append(c.root).append("  overlay=").append(c.overlayfs)
                    .append("  ns=").append(c.mountNs).append("  tmpfs=/dev:").append(c.tmpfsDev).append('\n');
            b.append("resetprop=").append(c.resetprop).append("  busybox=").append(c.busybox)
                    .append("  ksud=").append(c.ksudSepolicy).append("  SELinux=").append(c.selinux).append('\n');
            b.append("profile=").append(c.profile == null ? "?" : (c.profile.exact ? c.profile.id : "unknown / experimental only")).append('\n');
            b.append("policy=").append(c.policyHash.length() > 16 ? c.policyHash.substring(0, 16) + "…" : c.policyHash);
        }
        capView.setText(b.toString());
        String targets = s.targets.length() == 0 ? I18n.t(this, "无", "none") : s.targets;
        mountStatus.setText(I18n.t(this, "当前挂载：", "Current mounts: ") + targets
                + (s.helperPid > 0 ? "  (helper " + s.helperPid + ")" : ""));
        propStatus.setText(I18n.t(this, "当前临时属性：", "Current temporary props: ")
                + (s.propCount == 0 ? I18n.t(this, "无", "none") : s.propCount + " 项"));
        compareView.setText(AntiDetect.comparison(this, I18n.english(this)));
        sessionBadge.setText(I18n.t(this, "会话：", "Session: ") + (s.active ? I18n.t(this, "活动", "active") : I18n.t(this, "无", "none"))
                + " · " + I18n.t(this, "隐藏 ", "hide ") + (s.hidePid > 0 ? "helper-ns" : "0")
                + " · " + I18n.t(this, "临时属性 ", "props ") + s.propCount
                + " · " + I18n.t(this, "私有挂载 ", "mounts ") + (s.targets.length() == 0 ? "0" : s.targets));
    }

    private void refreshBadge() {
        if (sessionBadge == null) return;
        String active = MetricBus.latest(MetricBus.SESSION_ACTIVE);
        if (active.length() == 0) return;
        String score = MetricBus.latest(MetricBus.DETECT_SCORE);
        String hide = MetricBus.latest(MetricBus.SESSION_HIDE);
        sessionBadge.setText(I18n.t(this, "会话：", "Session: ")
                + ("1".equals(active) ? I18n.t(this, "活动", "active") : I18n.t(this, "无", "none"))
                + (hide.length() == 0 || "off".equals(hide) ? "" : " · " + I18n.t(this, "隐藏 ", "hide ") + hide)
                + (score.length() == 0 ? "" : " · " + I18n.t(this, "暴露分 ", "exposure ") + score));
    }

    private void runDetection(final boolean rememberBefore) {
        final GlassLoading loading = GlassLoading.show(this, I18n.t(this, "正在本地自检…", "Running local self-test…"));
        new Thread(new Runnable() {
            public void run() {
                SessionSpoofManager.consumeEndedIfNeeded(SessionSpoofActivity.this);
                SessionSpoofManager.State st = SessionSpoofManager.current(SessionSpoofActivity.this);
                final boolean inNs = st.hidePid > 0;
                final String scope = inNs ? "本会话隐藏 helper 私有 namespace" : "";
                final AntiDetect.Result r = inNs
                        ? AntiDetect.runInNamespace(SessionSpoofActivity.this, st.hidePid)
                        : AntiDetect.run(SessionSpoofActivity.this);
                if (r.ok) {
                    SessionSpoofManager.publishState(SessionSpoofActivity.this);
                    MetricBus.publish(MetricBus.DETECT_SCORE, String.valueOf(r.score));
                    if (rememberBefore) AntiDetect.remember(SessionSpoofActivity.this, r.score, -1, -1);
                }
                runOnUiThread(new Runnable() {
                    public void run() {
                        loading.dismiss();
                        if (isFinishing()) return;
                        lastDetectScope = scope;
                        renderDetection(r);
                        refreshUi();
                    }
                });
            }
        }, "session-spoof-detect").start();
    }

    private void renderDetection(AntiDetect.Result r) {
        if (r == null || !r.ok) {
            detectSummary.setText(I18n.t(this, "自检失败：", "Self-test failed: ") + (r == null ? "?" : r.error));
            detectList.setText("");
            return;
        }
        detectSummary.setText(I18n.t(this, "暴露分 ", "Exposure ") + r.score + "/100 · "
                + I18n.t(this, "发现 ", "found ") + r.foundCount() + "/" + r.checks.size()
                + (lastDetectScope.length() == 0 ? "" : " · " + lastDetectScope));
        StringBuilder b = new StringBuilder();
        for (AntiDetect.Check c : r.checks) {
            b.append(c.found ? "⚠ " : "✓ ").append(c.label).append("  +").append(c.found ? c.weight : 0);
            if (c.found && c.evidence.length() > 0) {
                String ev = c.evidence.replace('\n', ' ');
                if (ev.length() > 140) ev = ev.substring(0, 140) + "…";
                b.append("\n    ").append(ev);
            }
            b.append('\n');
        }
        detectList.setText(b.toString());
    }

    private List<SessionSpoofPolicy.Change> selectedPropChanges() {
        List<SessionSpoofPolicy.Change> out = new ArrayList<SessionSpoofPolicy.Change>();
        if (hideRootSw.isChecked()) out.addAll(SessionSpoofPolicy.hideRootPreset());
        if (patchSw.isChecked()) out.addAll(SessionSpoofPolicy.patchPreset(patchEdit.getText().toString()));
        String k = customKey.getText() == null ? "" : customKey.getText().toString().trim();
        String v = customValue.getText() == null ? "" : customValue.getText().toString().trim();
        if (k.length() > 0 || v.length() > 0) {
            if (!SessionSpoofPolicy.isAllowedProp(k)) return null;
            if (!SessionSpoofPolicy.validValue(k, v)) return null;
            out.add(new SessionSpoofPolicy.Change(k, v));
        }
        return out;
    }

    private void hideOneClick() {
        final List<SessionSpoofPolicy.Change> changes = selectedPropChanges();
        if (changes == null) {
            Ui.toast(this, I18n.t(this, "自定义属性不在白名单或值非法", "Custom property is not allowlisted or has an invalid value"));
            return;
        }
        if (changes.isEmpty()) {
            Ui.toast(this, I18n.t(this, "没有选中的属性", "No properties selected"));
            return;
        }
        SlideConfirmDialog.show(this, I18n.t(this, "真实临时隐藏？", "Real temporary hide?"),
                I18n.t(this, "会在会话 helper 的私有 mount namespace 内用 overlay 白化 su 路径和 /data/adb，并用 resetprop -n 修改内存属性。退出、结束会话、看门狗或心跳超时后恢复；其他应用和本应用进程看不到该 namespace，包名与全局挂载不隐藏。",
                        "Whiteouts su paths and /data/adb inside the session helper's private mount namespace, and uses resetprop -n for memory properties. Exit, end session, watchdog or heartbeat timeout restores; other apps and this app's own process do not see that namespace. Package names and global mounts are not hidden."),
                I18n.t(this, "向右滑动应用", "Slide to apply"),
                new Runnable() {
                    public void run() {
                        final GlassLoading loading = GlassLoading.show(SessionSpoofActivity.this,
                                I18n.t(SessionSpoofActivity.this, "正在应用真实隐藏…", "Applying real hide…"));
                        new Thread(new Runnable() {
                            public void run() {
                                final AntiDetect.Result before = AntiDetect.run(SessionSpoofActivity.this);
                                final SessionSpoofManager.Result r = SessionSpoofManager.applyAntiHide(SessionSpoofActivity.this, changes);
                                SessionSpoofManager.State st = SessionSpoofManager.current(SessionSpoofActivity.this);
                                final AntiDetect.Result after = (r.ok && st.hidePid > 0)
                                        ? AntiDetect.runInNamespace(SessionSpoofActivity.this, st.hidePid) : null;
                                if (r.ok && after != null && after.ok) {
                                    if (before != null && before.ok) {
                                        AntiDetect.rememberHide(SessionSpoofActivity.this,
                                                before.score, after.score,
                                                "独立 root helper 私有 mount namespace（仅该 helper/nsenter 可见） + 全局内存属性",
                                                "overlay 白化 su 路径与 /data/adb；resetprop -n 临时属性");
                                    } else {
                                        AntiDetect.remember(SessionSpoofActivity.this, -1, after.score, -1);
                                    }
                                    MetricBus.publish(MetricBus.DETECT_SCORE, String.valueOf(after.score));
                                }
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        loading.dismiss();
                                        if (isFinishing()) return;
                                        Ui.toast(SessionSpoofActivity.this, r.message);
                                        if (before != null && before.ok) {
                                            lastDetectScope = "";
                                            renderDetection(before);
                                        }
                                        if (after != null && after.ok) {
                                            lastDetectScope = "本会话隐藏 helper 私有 namespace";
                                            renderDetection(after);
                                        }
                                        refreshUi();
                                    }
                                });
                            }
                        }, "session-spoof-hide").start();
                    }
                });
    }

    private void applyProperties() {
        final List<SessionSpoofPolicy.Change> changes = selectedPropChanges();
        if (changes == null) {
            Ui.toast(this, I18n.t(this, "自定义属性不在白名单或值非法", "Custom property is not allowlisted or has an invalid value"));
            return;
        }
        if (changes.isEmpty()) {
            Ui.toast(this, I18n.t(this, "没有选中的属性", "No properties selected"));
            return;
        }
        SlideConfirmDialog.show(this, I18n.t(this, "应用临时属性？", "Apply temporary properties?"),
                I18n.t(this, "仅 resetprop -n 内存属性；不使用 -p，不写 persist.*；退出/超时自动恢复。每步写前保存旧值并回读校验。",
                        "Only resetprop -n memory properties; no -p and no persist.*. Old values are saved and read back; exit/timeout restores. "),
                I18n.t(this, "向右滑动应用", "Slide to apply"),
                new Runnable() {
                    public void run() {
                        final GlassLoading loading = GlassLoading.show(SessionSpoofActivity.this,
                                I18n.t(SessionSpoofActivity.this, "正在应用临时属性…", "Applying temporary properties…"));
                        new Thread(new Runnable() {
                            public void run() {
                                final SessionSpoofManager.Result r = SessionSpoofManager.applyProps(SessionSpoofActivity.this, changes);
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        loading.dismiss();
                                        if (isFinishing()) return;
                                        Ui.toast(SessionSpoofActivity.this, r.message);
                                        refreshUi();
                                    }
                                });
                            }
                        }, "session-spoof-props").start();
                    }
                });
    }

    private void applyMounts() {
        final boolean hosts = hostSw.isChecked();
        final boolean system = systemSw.isChecked();
        final boolean vendor = vendorSw.isChecked();
        if (!hosts && !system && !vendor) {
            Ui.toast(this, I18n.t(this, "请选择至少一个白名单目标", "Select at least one allowlisted target"));
            return;
        }
        final String content = hostsEdit.getText() == null ? "" : hostsEdit.getText().toString();
        SlideConfirmDialog.show(this, I18n.t(this, "应用隔离挂载？", "Apply private mounts?"),
                I18n.t(this, "只在应用私有 mount namespace 中挂载，其他应用不可见；当前会话可能已存在属性伪装。结束会话/退出自动卸载。",
                        "Mounts only inside a separate root helper's private mount namespace, visible only to that helper and nsenter children; other apps and this app's process do not see them. A property spoof may be active. Ending the session or exiting unmounts."),
                I18n.t(this, "向右滑动应用", "Slide to apply"),
                new Runnable() {
                    public void run() {
                        final GlassLoading loading = GlassLoading.show(SessionSpoofActivity.this,
                                I18n.t(SessionSpoofActivity.this, "正在建立隔离挂载…", "Starting private mounts…"));
                        new Thread(new Runnable() {
                            public void run() {
                                final SessionSpoofManager.Result r = SessionSpoofManager.applyMounts(
                                        SessionSpoofActivity.this, hosts, system, vendor, content);
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        loading.dismiss();
                                        if (isFinishing()) return;
                                        Ui.toast(SessionSpoofActivity.this, r.message);
                                        refreshUi();
                                    }
                                });
                            }
                        }, "session-spoof-mount").start();
                    }
                });
    }

    private void checkSepolicy() {
        final String rules = sepolicyEdit.getText() == null ? "" : sepolicyEdit.getText().toString();
        final GlassLoading loading = GlassLoading.show(this, I18n.t(this, "正在检查 SEPolicy 语法…", "Checking SEPolicy syntax…"));
        new Thread(new Runnable() {
            public void run() {
                final String result = SessionSpoofManager.selinuxCheck(SessionSpoofActivity.this, rules);
                runOnUiThread(new Runnable() {
                    public void run() {
                        loading.dismiss();
                        if (isFinishing()) return;
                        selinuxResult.setText(result);
                    }
                });
            }
        }, "session-spoof-sepolicy").start();
    }

    private void restoreWithConfirm(boolean detectAfter) {
        SlideConfirmDialog.show(this, I18n.t(this, "结束会话并恢复？", "End session and restore?"),
                I18n.t(this, "会恢复所有临时属性、结束私有挂载命名空间并删除会话快照；不会修改持久属性或分区。",
                        "Restores all temporary properties, ends the private mount namespace and removes session snapshots. Persistent properties and partitions are not changed."),
                I18n.t(this, "向右滑动恢复", "Slide to restore"),
                new Runnable() {
                    public void run() {
                        final GlassLoading loading = GlassLoading.show(SessionSpoofActivity.this,
                                I18n.t(SessionSpoofActivity.this, "正在恢复会话…", "Restoring session…"));
                        new Thread(new Runnable() {
                            public void run() {
                                final SessionSpoofManager.Result r = SessionSpoofManager.restoreAll(SessionSpoofActivity.this);
                                final AntiDetect.Result after = AntiDetect.run(SessionSpoofActivity.this);
                                if (r.ok && after != null && after.ok) {
                                    AntiDetect.remember(SessionSpoofActivity.this, -1, -1, after.score);
                                    MetricBus.publish(MetricBus.DETECT_SCORE, String.valueOf(after.score));
                                }
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        loading.dismiss();
                                        if (isFinishing()) return;
                                        Ui.toast(SessionSpoofActivity.this, r.message);
                                        if (after != null && after.ok) {
                                            lastDetectScope = "";
                                            renderDetection(after);
                                        }
                                        refreshUi();
                                    }
                                });
                            }
                        }, "session-spoof-restore").start();
                    }
                });
    }
}
