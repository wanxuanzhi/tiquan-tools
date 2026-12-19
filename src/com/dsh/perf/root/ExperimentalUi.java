package com.dsh.perf.root;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * v0.35.2 实验性能力（极客模式）的 UI 组装：总闸、4 张会话伪装卡、详情抽屉与可点击 Snackbar。
 * 写操作全部委托 SessionSpoofManager（快照/回读/失败回滚/停用或退出恢复）；本类不直接执行
 * Root 命令，不改 SELinux 策略，也不修改本应用自身权限。
 */
final class ExperimentalUi {
    private ExperimentalUi() {}

    static boolean available(SessionSpoofManager.Capabilities cap, String id) {
        if (cap == null) return false;
        SessionProfile.Info prof = cap.profile;
        if (Experimental.SELINUX.equals(id)) {
            return cap.root && cap.ksudSepolicy;
        }
        if (Experimental.OVERLAY.equals(id)) {
            return cap.canMount() && prof != null && prof.overlayExact;
        }
        if (Experimental.PROP.equals(id)) {
            return cap.canProps() && prof != null && prof.propExact;
        }
        if (Experimental.ANTI.equals(id)) {
            return cap.canMount() && cap.canProps() && prof != null
                    && prof.overlayExact && prof.propExact;
        }
        return false;
    }

    static String unavailableReason(SessionSpoofManager.Capabilities cap, String id, boolean en) {
        if (cap == null) return en ? "probing device capabilities…" : "正在探测本机能力…";
        if (!cap.root) return en ? "no root channel (su)" : "无 Root 通道（su）";
        SessionProfile.Info prof = cap.profile;
        if (Experimental.SELINUX.equals(id)) {
            if (!cap.ksudSepolicy) return en ? "ksud sepolicy check unavailable" : "ksud sepolicy check 不可用";
            return en ? "capability unavailable" : "能力不可用";
        }
        if (Experimental.OVERLAY.equals(id) || Experimental.ANTI.equals(id)) {
            if (!cap.overlayfs) return en ? "OverlayFS unavailable" : "缺少 OverlayFS";
            if (!cap.mountNs) return en ? "unshare/nsenter unavailable" : "缺少 unshare/nsenter";
            if (!cap.busybox) return en ? "busybox unavailable" : "缺少 busybox";
        }
        if (Experimental.PROP.equals(id) || Experimental.ANTI.equals(id)) {
            if (!cap.canProps()) return en ? "resetprop unavailable or SELinux not Enforcing"
                    : "resetprop 不可用或 SELinux 不是 Enforcing";
        }
        if (prof == null || !prof.exact) {
            return en ? "no exact device profile; experimental only, not executed on this device"
                    : "未匹配精确设备 profile；仅实验性，本机不执行";
        }
        return en ? "capability unavailable" : "能力不可用";
    }

    static String featureTitle(Activity a, String id) {
        FeatureBuiltins.registerAll();
        FeaturePlugin p = FeatureRegistry.INSTANCE.find(id);
        boolean en = I18n.english(a);
        if (p != null) return p.meta().title(en);
        return Experimental.routeTitle(en, id);
    }

    static String featureSummary(Activity a, String id) {
        FeatureBuiltins.registerAll();
        FeaturePlugin p = FeatureRegistry.INSTANCE.find(id);
        boolean en = I18n.english(a);
        if (p != null) return p.meta().summary(en);
        return Experimental.scope(a, id, en);
    }

    /** 从搜索框/设置页直达抽屉时收起输入法，避免键盘遮住抽屉底部按钮。 */
    private static void hideIme(Activity a) {
        try {
            InputMethodManager imm = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm == null) return;
            View f = a.getCurrentFocus();
            if (f != null) imm.hideSoftInputFromWindow(f.getWindowToken(), 0);
            imm.hideSoftInputFromWindow(a.getWindow().getDecorView().getWindowToken(), 0);
        } catch (Throwable ignored) {}
    }

    // ------------------------------------------------------------ 总闸 UI

    static LinearLayout masterCard(final Activity a, final Runnable onChanged) {
        final boolean en = I18n.english(a);
        boolean on = Experimental.masterOn(a);
        int n = Experimental.enabledCount(a);
        LinearLayout card = Ui.cardStatus(a, GlassDrawable.STYLE_DANGER);

        TextView title = Ui.tv(a, I18n.t(a, "实验性能力（极客模式）", "Experimental capabilities (geek mode)"),
                15, Ui.C_TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title);

        LinearLayout row = Ui.row(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = Ui.tv(a, I18n.t(a, "总闸（默认关闭）", "Master switch (off by default)"),
                13, Ui.C_TEXT);
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final Switch sw = new Switch(a);
        sw.setChecked(on);
        sw.setContentDescription(I18n.t(a, "实验性能力总闸", "Experimental master switch"));
        Ui.attachPressSpring(sw);
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                if (checked == Experimental.masterOn(a)) return;
                try { b.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) {}
                // 先还原，等待用户完成滑动确认后再真正写入。
                b.setChecked(Experimental.masterOn(a));
                if (checked) confirmMasterOn(a, onChanged, null);
                else confirmMasterOff(a, onChanged);
            }
        });
        row.addView(sw);
        card.addView(row, Ui.mp(a, 4));

        TextView count = Ui.tv(a, I18n.t(a, "已启用 " + n + "/4", "Enabled " + n + "/4"),
                13, n > 0 ? Ui.C_WARN : Ui.C_DIM);
        count.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(count, Ui.mp(a, 4));

        Button cleanup = Ui.smallCapsule(a, I18n.t(a, "一键全部停用并清理还原", "Disable all & clean up"));
        cleanup.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try { v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) {}
                confirmCleanupAll(a, onChanged);
            }
        });
        card.addView(cleanup, Ui.mp(a, 8));

        card.addView(Ui.tv(a, I18n.t(a,
                        "范围仅限：会话级 / 私有 mount namespace / 白名单目录 / 本地检查或模拟。不承诺冷启动持久化，不全局关闭或修改 SELinux，不改本应用自身权限。停用、退出或超时自动清理还原；所有写入逐一滑动确认。",
                        "Scope is limited to session-level / private mount namespace / allowlisted dirs / local checks or simulation. No cold-boot persistence, no global SELinux change, no change to this app's own permissions. Disable, exit or timeout restores; every write uses slide confirmation."),
                11.5f, Ui.C_DIM), Ui.mp(a, 6));
        return card;
    }

    static LinearLayout card(final Activity a, final String id,
                             final SessionSpoofManager.Capabilities cap, final Runnable onChanged) {
        final boolean en = I18n.english(a);
        boolean on = Experimental.featureOn(a, id);
        boolean master = Experimental.masterOn(a);
        boolean avail = available(cap, id);
        String titleText = featureTitle(a, id);
        String summaryText = featureSummary(a, id);
        String stateText = Experimental.stateLabel(master, FeatureStore.enabled(a, id), id, en);
        int tone = !Experimental.featureOn(a, id) ? Ui.C_DIM
                : (Experimental.SELINUX.equals(id) ? Ui.C_CYAN : Ui.C_WARN);

        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(new GlassDrawable(a, 20f, GlassDrawable.STYLE_CHIP, 1f));
        card.setClipToOutline(true);
        card.setPadding(Ui.dp(a, 12), Ui.dp(a, 11), Ui.dp(a, 12), Ui.dp(a, 11));
        card.setMinimumHeight(Ui.dp(a, 108));
        card.setClickable(true);
        card.setFocusable(true);
        card.setAlpha(avail ? 1f : 0.55f);
        card.setContentDescription(titleText);
        Ui.attachPressSpring(card);

        LinearLayout top = Ui.row(a);
        top.addView(Ui.iconBadge(a, "◇", tone == Ui.C_DIM ? Ui.C_CYAN : tone, 34f),
                new LinearLayout.LayoutParams(Ui.dp(a, 34), Ui.dp(a, 34)));
        View sp = new View(a);
        top.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView tag = Ui.tv(a, stateText, 10f, tone);
        tag.setBackground(Ui.round(0x26111111, 10, 1, (tone & 0x00FFFFFF) | 0x55000000, a));
        tag.setPadding(Ui.dp(a, 7), Ui.dp(a, 3), Ui.dp(a, 7), Ui.dp(a, 3));
        top.addView(tag);
        card.addView(top);

        TextView title = Ui.tv(a, titleText, 13.5f, Ui.C_TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(title, Ui.mp(a, 8));
        TextView sub = Ui.tv(a, summaryText, 11f, Ui.C_DIM);
        sub.setMaxLines(2);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(sub, Ui.mp(a, 2));

        LinearLayout foot = Ui.row(a);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        String infoText = !avail
                ? I18n.t(a, "不可用：", "Unavailable: ") + unavailableReason(cap, id, en)
                : (!master
                    ? I18n.t(a, "总闸未开启 · 点按引导开启", "Master off · tap to enable")
                    : Experimental.scope(a, id, en));
        TextView info = Ui.tv(a, infoText, 10f, !avail ? Ui.C_WARN : Ui.C_DIM);
        info.setMaxLines(2);
        info.setEllipsize(TextUtils.TruncateAt.END);
        foot.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Switch sw = new Switch(a);
        sw.setChecked(on);
        sw.setEnabled(avail || on);
        sw.setContentDescription(titleText + " " + stateText);
        Ui.attachPressSpring(sw);
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                if (checked == Experimental.featureOn(a, id)) return;
                try { b.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) {}
                b.setChecked(Experimental.featureOn(a, id));
                if (checked) requestEnable(a, id, cap, onChanged);
                else requestDisable(a, id, onChanged);
            }
        });
        foot.addView(sw);
        card.addView(foot, Ui.mp(a, 6));

        card.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openFeature(a, id, cap, onChanged); }
        });
        return card;
    }

    // ------------------------------------------------------------ 门禁与确认

    static void requestEnable(final Activity a, final String id,
                              final SessionSpoofManager.Capabilities cap, final Runnable onChanged) {
        boolean en = I18n.english(a);
        boolean avail = available(cap, id);
        int plan = Experimental.gatePlan(Experimental.masterOn(a), true, avail);
        if (plan == Experimental.GATE_UNAVAILABLE) {
            GlassSnackbar.show(a, I18n.t(a, "不可用：", "Unavailable: ")
                    + unavailableReason(cap, id, en));
            return;
        }
        if (plan == Experimental.GATE_MASTER_FIRST) {
            // 不用普通 Toast：可点击 Snackbar 直达总闸，确认后继续本卡片的启用确认。
            GlassSnackbar.showAction(a,
                    I18n.t(a, "实验总闸未开启，请先开启总闸", "Experimental master switch is off; turn it on first"),
                    I18n.t(a, "前往启用", "Turn on"),
                    new Runnable() {
                        public void run() {
                            confirmMasterOn(a, onChanged, new Runnable() {
                                public void run() { confirmEnableFeature(a, id, onChanged); }
                            });
                        }
                    });
            return;
        }
        confirmEnableFeature(a, id, onChanged);
    }

    static void confirmMasterOn(final Activity a, final Runnable onChanged, final Runnable afterOn) {
        SlideConfirmDialog.show(a,
                I18n.t(a, "开启实验性能力（极客模式）？", "Enable experimental capabilities (geek mode)?"),
                I18n.t(a,
                        "仅用于会话级 / 私有 mount namespace / 白名单目录 / 本地检查或模拟。不承诺冷启动持久化，不全局关闭或修改 SELinux，不改本应用自身权限。所有写入仍逐项滑动确认，失败自动回滚，停用、退出或超时自动清理还原。",
                        "For session-level / private mount namespace / allowlisted dirs / local checks or simulation only. No cold-boot persistence, no global SELinux change, no change to this app's own permissions. Every write still uses slide confirmation, failure rolls back, and disable, exit or timeout cleans up."),
                I18n.t(a, "向右滑动开启", "Slide to enable"),
                new Runnable() {
                    public void run() {
                        Experimental.setMasterOn(a, true);
                        try { GlassSnackbar.show(a, I18n.t(a, "实验总闸已开启，请逐项确认启用",
                                "Experimental master switch is on; confirm each feature to enable")); } catch (Throwable ignored) {}
                        if (onChanged != null) onChanged.run();
                        if (afterOn != null) afterOn.run();
                    }
                });
    }

    static void confirmMasterOff(final Activity a, final Runnable onChanged) {
        SlideConfirmDialog.show(a,
                I18n.t(a, "停用实验总闸并清理还原？", "Disable experimental master switch and clean up?"),
                I18n.t(a,
                        "将停用全部 4 项实验能力，结束本会话的私有挂载/隐藏 helper，恢复全部临时内存属性；不会修改持久分区或全局 SELinux 策略。",
                        "Disables all 4 experimental features, ends this session's private mounts/hide helper and restores all temporary memory properties. Persistent partitions and global SELinux policy are untouched."),
                I18n.t(a, "向右滑动停用并还原", "Slide to disable & restore"),
                new Runnable() {
                    public void run() { performMasterOff(a, onChanged); }
                });
    }

    static void confirmCleanupAll(final Activity a, final Runnable onChanged) {
        final boolean en = I18n.english(a);
        boolean any = Experimental.masterOn(a) || Experimental.enabledCount(a) > 0;
        SlideConfirmDialog.show(a,
                I18n.t(a, "一键全部停用并清理还原？", "Disable all and clean up?"),
                I18n.t(a,
                        "将停用 4 项实验能力，结束本会话的私有挂载/隐藏 helper 并恢复全部临时内存属性；随后核验属性恢复结果。不会修改持久分区或全局 SELinux 策略。"
                                + (any ? "" : "\n当前总闸未开启，本操作只检查并清理可能残留的会话。"),
                        "Disables the 4 experimental features, ends this session's private mounts/hide helper and restores all temporary memory properties, then verifies restoration. Persistent partitions and global SELinux policy are untouched."
                                + (any ? "" : "\nMaster is already off; this only checks and cleans any leftover session.")),
                I18n.t(a, "向右滑动清理还原", "Slide to clean up"),
                new Runnable() {
                    public void run() { performMasterOff(a, onChanged); }
                });
    }

    private static void performMasterOff(final Activity a, final Runnable onChanged) {
        final GlassLoading loading = GlassLoading.show(a, I18n.t(a, "正在停止实验能力并恢复会话…",
                "Stopping experimental features and restoring session…"));
        new Thread(new Runnable() {
            public void run() {
                final SessionSpoofManager.Result r = SessionSpoofManager.restoreAll(a);
                a.runOnUiThread(new Runnable() {
                    public void run() {
                        loading.dismiss();
                        if (a.isFinishing()) return;
                        if (r.ok) {
                            Experimental.setMasterOn(a, false);
                            GlassSnackbar.show(a, I18n.t(a, "已全部停用并清理还原：", "All disabled and cleaned up: ")
                                    + r.message);
                        } else {
                            GlassSnackbar.show(a, I18n.t(a, "清理还原失败，已保留状态供重试：", "Cleanup failed; state kept for retry: ")
                                    + r.message);
                        }
                        if (onChanged != null) onChanged.run();
                    }
                });
            }
        }, "experimental-cleanup").start();
    }

    static void confirmEnableFeature(final Activity a, final String id, final Runnable onChanged) {
        final boolean en = I18n.english(a);
        if (Experimental.SELINUX.equals(id)) {
            SlideConfirmDialog.show(a,
                    I18n.t(a, "启用 SELinux 本地检查（仅检查）？", "Enable SELinux local check (check only)?"),
                    Experimental.scope(a, id, en) + "\n" + Experimental.safety(a, id, en) + "\n"
                            + I18n.t(a, "不会修改或 apply 全局策略，保持当前 SELinux 状态。",
                            "Never modifies or applies global policy; current SELinux state stays unchanged."),
                    I18n.t(a, "向右滑动启用", "Slide to enable"),
                    new Runnable() {
                        public void run() {
                            FeatureStore.setEnabled(a, id, true);
                            GlassSnackbar.show(a, I18n.t(a, "已启用：只读·检查（不 apply SELinux）",
                                    "Enabled: check only (SELinux policy untouched)"));
                            if (onChanged != null) onChanged.run();
                        }
                    });
            return;
        }
        String titleText = featureTitle(a, id);
        SlideConfirmDialog.show(a,
                I18n.t(a, "启用「" + titleText + "」？", "Enable \"" + titleText + "\"?"),
                Experimental.scope(a, id, en) + "\n" + Experimental.preconditions(a, id, en) + "\n"
                        + Experimental.action(a, id, en) + "\n" + Experimental.safety(a, id, en),
                I18n.t(a, "向右滑动启用", "Slide to enable"),
                new Runnable() {
                    public void run() { performEnable(a, id, onChanged); }
                });
    }

    private static void performEnable(final Activity a, final String id, final Runnable onChanged) {
        final GlassLoading loading = GlassLoading.show(a, I18n.t(a, "正在应用并校验实验能力…",
                "Applying and verifying experimental capability…"));
        new Thread(new Runnable() {
            public void run() {
                SessionSpoofManager.Result r;
                String extra = "";
                if (Experimental.OVERLAY.equals(id)) {
                    r = SessionSpoofManager.applyMounts(a, true, false, false, null);
                } else if (Experimental.PROP.equals(id)) {
                    r = SessionSpoofManager.applyProps(a, propChanges());
                } else if (Experimental.ANTI.equals(id)) {
                    // 反检测：先在本地跑一次自检，再在 helper 私有 namespace 内真实隐藏并复测。
                    AntiDetect.Result before = AntiDetect.run(a);
                    r = SessionSpoofManager.applyAntiHide(a, propChanges());
                    if (r.ok) {
                        SessionSpoofManager.State st = SessionSpoofManager.current(a);
                        AntiDetect.Result after = st.hidePid > 0
                                ? AntiDetect.runInNamespace(a, st.hidePid) : null;
                        if (after != null && after.ok) {
                            if (before != null && before.ok) {
                                AntiDetect.rememberHide(a, before.score, after.score,
                                        "helper private mount namespace (nsenter only)",
                                        "overlay whiteout su/data + resetprop -n");
                                extra = " · " + (I18n.english(a) ? "local score " : "本地暴露分 ")
                                        + before.score + " → " + after.score;
                                MetricBus.publish(MetricBus.DETECT_SCORE, String.valueOf(after.score));
                            } else {
                                AntiDetect.remember(a, -1, after.score, -1);
                                extra = " · " + (I18n.english(a) ? "local score " : "本地暴露分 ")
                                        + after.score;
                                MetricBus.publish(MetricBus.DETECT_SCORE, String.valueOf(after.score));
                            }
                        }
                    }
                } else {
                    r = new SessionSpoofManager.Result(false, "unknown experimental feature");
                }
                final SessionSpoofManager.Result fr = r;
                final String fextra = extra;
                a.runOnUiThread(new Runnable() {
                    public void run() {
                        loading.dismiss();
                        if (a.isFinishing()) return;
                        if (fr.ok) {
                            FeatureStore.setEnabled(a, id, true);
                            GlassSnackbar.show(a, I18n.t(a, "已启用：", "Enabled: ")
                                    + featureTitle(a, id) + " · " + fr.message + fextra);
                        } else {
                            GlassSnackbar.show(a, I18n.t(a, "未启用（失败已回滚）：", "Not enabled (rolled back): ")
                                    + fr.message);
                        }
                        if (onChanged != null) onChanged.run();
                    }
                });
            }
        }, "experimental-enable").start();
    }

    static void requestDisable(final Activity a, final String id, final Runnable onChanged) {
        final boolean en = I18n.english(a);
        if (Experimental.SELINUX.equals(id)) {
            SlideConfirmDialog.show(a,
                    I18n.t(a, "停用 SELinux 只读检查？", "Disable SELinux check-only?"),
                    I18n.t(a, "仅关闭本地检查标记，不修改 SELinux 策略或状态。",
                            "Only clears the local check flag; SELinux policy and state are untouched."),
                    I18n.t(a, "向右滑动停用", "Slide to disable"),
                    new Runnable() {
                        public void run() {
                            FeatureStore.setEnabled(a, id, false);
                            GlassSnackbar.show(a, I18n.t(a, "已停用只读检查", "Check-only disabled"));
                            if (onChanged != null) onChanged.run();
                        }
                    });
            return;
        }
        SlideConfirmDialog.show(a,
                I18n.t(a, "停用并清理还原？", "Disable and clean up?"),
                I18n.t(a,
                        "会话级能力共享同一会话：将结束私有挂载/隐藏 helper 并恢复全部临时内存属性（写前已保存旧值并校验）。不会修改持久分区或全局 SELinux 策略。",
                        "Session-level capabilities share one session: ends the private mounts/hide helper and restores all temporary memory properties (old values were saved and verified). Persistent partitions and global SELinux policy are untouched."),
                I18n.t(a, "向右滑动停用并还原", "Slide to disable & restore"),
                new Runnable() {
                    public void run() {
                        final GlassLoading loading = GlassLoading.show(a,
                                I18n.t(a, "正在停用并恢复会话…", "Disabling and restoring session…"));
                        new Thread(new Runnable() {
                            public void run() {
                                final SessionSpoofManager.Result r = SessionSpoofManager.restoreAll(a);
                                a.runOnUiThread(new Runnable() {
                                    public void run() {
                                        loading.dismiss();
                                        if (a.isFinishing()) return;
                                        if (r.ok) {
                                            FeatureStore.setEnabled(a, id, false);
                                            // restoreAll 结束共享会话；其余会话级能力同步置为未启用。
                                            FeatureStore.setEnabled(a, Experimental.OVERLAY, false);
                                            FeatureStore.setEnabled(a, Experimental.PROP, false);
                                            FeatureStore.setEnabled(a, Experimental.ANTI, false);
                                            GlassSnackbar.show(a, I18n.t(a, "已停用并清理还原：",
                                                    "Disabled and cleaned up: ") + r.message);
                                        } else {
                                            GlassSnackbar.show(a, I18n.t(a, "停用失败，已保留状态供重试：",
                                                    "Disable failed; state kept for retry: ") + r.message);
                                        }
                                        if (onChanged != null) onChanged.run();
                                    }
                                });
                            }
                        }, "experimental-disable").start();
                    }
                });
    }

    // ------------------------------------------------------------ 抽屉

    static void openMasterSheet(final Activity a, final Runnable onChanged) {
        hideIme(a);
        final boolean en = I18n.english(a);
        boolean on = Experimental.masterOn(a);
        int n = Experimental.enabledCount(a);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(a, 18);
        box.setPadding(pad, Ui.dp(a, 4), pad, Ui.dp(a, 4));
        TextView count = Ui.tv(a, I18n.t(a, "已启用 " + n + "/4", "Enabled " + n + "/4"),
                14, n > 0 ? Ui.C_WARN : Ui.C_DIM);
        count.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(count);
        box.addView(Ui.tv(a, I18n.t(a, "默认关闭。总闸只控制实验能力的启用入口；每项写入仍需滑动确认，失败自动回滚，停用/退出/超时恢复。",
                        "Off by default. The master only gates the experimental entry points; every write still uses slide confirmation, rolls back on failure, and restores on disable/exit/timeout."),
                12, Ui.C_DIM), Ui.mp(a, 6));
        final GlassSheet[] holder = new GlassSheet[1];
        Button action = Ui.smallCapsule(a, on
                ? I18n.t(a, "全部停用并清理还原（滑动确认）", "Disable all & clean up (slide)")
                : I18n.t(a, "开启总闸（滑动确认）", "Turn on master switch (slide)"));
        action.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (holder[0] != null) holder[0].dismiss();
                if (Experimental.masterOn(a)) confirmCleanupAll(a, onChanged);
                else confirmMasterOn(a, onChanged, null);
            }
        });
        box.addView(action, Ui.mp(a, 10));
        new GlassSheet.Builder(a)
                .setTitle(I18n.t(a, "实验性能力（极客模式）总闸", "Experimental master switch"))
                .setIconGlyph("!")
                .setView(box)
                .setNegativeButton(I18n.t(a, "关闭", "Close"), null)
                .setOnShowListener(new DialogInterface.OnShowListener() {
                    public void onShow(DialogInterface d) {
                        if (d instanceof GlassSheet) holder[0] = (GlassSheet) d;
                    }
                }).show();
    }

    static void openFeature(final Activity a, final String id,
                            final SessionSpoofManager.Capabilities cap, final Runnable onChanged) {
        hideIme(a);
        final boolean en = I18n.english(a);
        final boolean avail = available(cap, id);
        final boolean master = Experimental.masterOn(a);
        final boolean on = Experimental.featureOn(a, id);

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(a, 18);
        box.setPadding(pad, Ui.dp(a, 4), pad, Ui.dp(a, 4));

        LinearLayout stateRow = Ui.row(a);
        stateRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView state = Ui.tv(a, Experimental.stateLabel(master, FeatureStore.enabled(a, id), id, en),
                13, !on ? Ui.C_DIM : (Experimental.SELINUX.equals(id) ? Ui.C_CYAN : Ui.C_WARN));
        state.setTypeface(Typeface.DEFAULT_BOLD);
        stateRow.addView(state, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        stateRow.addView(Ui.tv(a, I18n.t(a, "实验性", "Experimental"), 10.5f, Ui.C_DANGER));
        box.addView(stateRow);

        if (!avail) {
            TextView why = Ui.tv(a, I18n.t(a, "不可用：", "Unavailable: ")
                    + unavailableReason(cap, id, en), 12, Ui.C_WARN);
            box.addView(why, Ui.mp(a, 6));
        }

        addRow(a, box, I18n.t(a, "作用域", "Scope"), Experimental.scope(a, id, en));
        addRow(a, box, I18n.t(a, "前置条件", "Preconditions"), Experimental.preconditions(a, id, en));
        addRow(a, box, I18n.t(a, "动作", "Action"), Experimental.action(a, id, en));
        addRow(a, box, I18n.t(a, "快照/回滚", "Snapshot / rollback"), Experimental.safety(a, id, en));
        addRow(a, box, I18n.t(a, "当前状态", "Current state"), ExperimentalUi.liveState(a, id, en));

        if (Experimental.ANTI.equals(id)) {
            addRow(a, box, I18n.t(a, "前后对比", "Before / after"),
                    AntiDetect.comparison(a, en));
        }

        final GlassSheet[] holder = new GlassSheet[1];

        if (Experimental.SELINUX.equals(id)) {
            // 只读检查：可输入规则并做语法检查，绝不 apply。
            final EditText rules = Ui.edit(a, I18n.t(a,
                            "例如 allow system_server zygote unix_stream_socket connectto（每条一行）",
                            "e.g. allow system_server zygote unix_stream_socket connectto (one per line)"), true);
            rules.setMinLines(2);
            box.addView(rules, Ui.mp(a, 6));
            final TextView result = Ui.tv(a, "", 11.5f, Ui.C_DIM);
            Button check = Ui.smallCapsule(a, I18n.t(a, "仅检查规则（不改策略）", "Check rules only (no policy change)"));
            check.setOnClickListener(new View.OnClickListener() {
                public void onClick(final View v) {
                    final String text = rules.getText() == null ? "" : rules.getText().toString();
                    v.setEnabled(false);
                    result.setText(I18n.t(a, "正在检查 SEPolicy 语法…", "Checking SEPolicy syntax…"));
                    new Thread(new Runnable() {
                        public void run() {
                            final String out = SessionSpoofManager.selinuxCheck(a, text);
                            a.runOnUiThread(new Runnable() {
                                public void run() {
                                    v.setEnabled(true);
                                    result.setText(out);
                                }
                            });
                        }
                    }, "experimental-sepolicy-check").start();
                }
            });
            box.addView(check, Ui.mp(a, 8));
            box.addView(result, Ui.mp(a, 4));
        }

        Button primary = Ui.smallCapsule(a, on
                ? I18n.t(a, "停用并清理（滑动确认）", "Disable & clean up (slide)")
                : (!master
                    ? I18n.t(a, "先开启总闸并启用", "Turn on master & enable")
                    : I18n.t(a, "启用（滑动确认）", "Enable (slide)")));
        Ui.setEnabled(primary, avail || on);
        primary.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try { v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) {}
                if (holder[0] != null) holder[0].dismiss();
                if (on) requestDisable(a, id, onChanged);
                else requestEnable(a, id, cap, onChanged);
            }
        });
        box.addView(primary, Ui.mp(a, 10));

        Button cleanup = Ui.smallCapsule(a, I18n.t(a, "一键清理并还原", "Clean up and restore"));
        cleanup.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (holder[0] != null) holder[0].dismiss();
                confirmCleanupAll(a, onChanged);
            }
        });
        box.addView(cleanup, Ui.mp(a, 8));

        Button full = Ui.smallCapsule(a, I18n.t(a, "打开完整会话面板", "Open full session panel"));
        full.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (holder[0] != null) holder[0].dismiss();
                a.startActivity(new Intent(a, SessionSpoofActivity.class));
            }
        });
        box.addView(full, Ui.mp(a, 8));

        new GlassSheet.Builder(a)
                .setTitle(featureTitle(a, id))
                .setMessage(featureSummary(a, id))
                .setIconGlyph("◇")
                .setView(box)
                .setNegativeButton(I18n.t(a, "关闭", "Close"), null)
                .setOnShowListener(new DialogInterface.OnShowListener() {
                    public void onShow(DialogInterface d) {
                        if (d instanceof GlassSheet) holder[0] = (GlassSheet) d;
                    }
                }).show();
    }

    private static void addRow(Activity a, LinearLayout parent, String label, String value) {
        LinearLayout row = Ui.row(a);
        row.setGravity(Gravity.TOP);
        TextView l = Ui.tv(a, label, 11.5f, Ui.C_DIM);
        row.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.34f));
        TextView v = Ui.tv(a, value == null || value.length() == 0 ? "—" : value, 11.5f, Ui.C_TEXT);
        v.setLineSpacing(Ui.dp(a, 1), 1.1f);
        row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.66f));
        parent.addView(row, Ui.mp(a, 7));
    }

    // ------------------------------------------------------------ 状态与数据（来自旧管理器）

    /** 默认白名单属性预设，与现有 v0.30.1 会话页一致。 */
    static List<SessionSpoofPolicy.Change> propChanges() {
        List<SessionSpoofPolicy.Change> out = new ArrayList<SessionSpoofPolicy.Change>();
        out.addAll(SessionSpoofPolicy.hideRootPreset());
        out.addAll(SessionSpoofPolicy.patchPreset(defaultPatchDate()));
        return out;
    }

    static String defaultPatchDate() {
        Calendar cal = Calendar.getInstance();
        int y = cal.get(Calendar.YEAR);
        int m = cal.get(Calendar.MONTH) + 1;
        return y + "-" + (m < 10 ? "0" : "") + m + "-05";
    }

    static String liveState(Context c, String id, boolean en) {
        SessionSpoofManager.State s = SessionSpoofManager.current(c);
        if (Experimental.SELINUX.equals(id)) {
            return en ? "check only · no policy apply · SELinux state read locally"
                    : "只读·检查 · 不 apply 策略 · 本地读取 SELinux 状态";
        }
        if (Experimental.OVERLAY.equals(id)) {
            return en ? "session " + (s.active ? "active" : "none") + " · mounts: "
                    + (s.targets.length() == 0 ? "none" : s.targets)
                    + (s.helperPid > 0 ? " · helper " + s.helperPid : "")
                    : "会话" + (s.active ? "活动" : "无") + " · 挂载："
                    + (s.targets.length() == 0 ? "无" : s.targets)
                    + (s.helperPid > 0 ? " · helper " + s.helperPid : "");
        }
        if (Experimental.PROP.equals(id)) {
            return en ? "session " + (s.active ? "active" : "none") + " · temporary props: " + s.propCount
                    : "会话" + (s.active ? "活动" : "无") + " · 临时属性：" + s.propCount + " 项";
        }
        return en ? "session " + (s.active ? "active" : "none")
                + (s.hidePid > 0 ? " · hide helper " + s.hidePid : " · no hide")
                : "会话" + (s.active ? "活动" : "无")
                + (s.hidePid > 0 ? " · 隐藏 helper " + s.hidePid : " · 未隐藏");
    }
}
