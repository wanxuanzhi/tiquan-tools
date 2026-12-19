package com.dsh.perf.root;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 本机会话与限时清理面板。
 *
 * <p>只列出本应用正在使用的通道/可选功能，并允许设置本应用自己的定时清理。
 * KernelSU/APatch/Shizuku 对其他 App 的授权由外部管理器维护，本应用不冒充、
 * 不列出、也不能撤销。</p>
 */
public class SessionActivity extends Activity {
    private TextView statusView;
    private TextView timerView;
    private Button cancelTimerButton;
    private Button cleanNowButton;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean tickerOn = false;
    private boolean cleanupBusy = false;
    private final Runnable ticker = new Runnable() {
        public void run() {
            if (!tickerOn) return;
            refreshTimer();
            handler.postDelayed(this, 1000L);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        if (!AppIntegrity.isOfficial(this)) {
            Ui.toast(this, "非官方签名，已禁用会话面板");
            finish();
            return;
        }
        RootBridge.init(getApplicationContext());
        ShizukuBridge.init(getApplicationContext());
        setContentView(Ui.backgroundWrap(this, Ui.scroll(this, buildPage())));
        loadStatus();
    }

    @Override protected void onResume() {
        super.onResume();
        tickerOn = true;
        refreshTimer();
        handler.removeCallbacks(ticker);
        handler.postDelayed(ticker, 1000L);
    }

    @Override protected void onPause() {
        tickerOn = false;
        handler.removeCallbacks(ticker);
        super.onPause();
    }

    private View buildPage() {
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        page.addView(back);
        page.addView(Ui.dim(this, "提权tools · 0.35.2"));
        page.addView(Ui.title(this, "会话与限时清理"));
        page.addView(Ui.dim(this,
                "只管理本应用自己的临时 Root 会话。外部 KernelSU/APatch/Shizuku 对其他 App 的授权"
                        + "由各自管理器维护，本应用不能列出或撤销，也不冒充管理器。"), Ui.mp(this, 2));

        LinearLayout statusCard = Ui.card(this);
        statusCard.addView(Ui.h2(this, "本应用当前使用的通道与开关"));
        statusView = Ui.tv(this, "正在读取…", 12.5f, Ui.C_DIM);
        statusView.setTextIsSelectable(true);
        statusCard.addView(statusView, Ui.mp(this, 4));
        page.addView(statusCard, Ui.mp(this, 12));

        LinearLayout timerCard = Ui.card(this);
        timerCard.addView(Ui.h2(this, "限时清理（本应用自己的 Root 会话）"));
        timerCard.addView(Ui.dim(this,
                "到点只做两件事：停止本应用自建 Root 守护、按快照恢复 SELinux。不清模块、不卸载应用、不改分区；"
                        + "已加载的 KernelSU/漏洞链需重启才完全退出。系统省电可能延迟；重启后旧定时失效。"), Ui.mp(this, 2));
        timerView = Ui.tv(this, "未设置自动清理。", 13, Ui.C_DIM);
        timerCard.addView(timerView, Ui.mp(this, 6));

        LinearLayout row = Ui.row(this);
        int[] minutes = {15, 30, 60};
        for (int i = 0; i < minutes.length; i++) {
            final int m = minutes[i];
            Button b = Ui.smallCapsule(this, m + " 分钟");
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (cleanupBusy) return;
                    if (SessionTimer.schedule(SessionActivity.this, m)) {
                        Ui.toast(SessionActivity.this, "已设置 " + m + " 分钟后自动清理");
                    } else {
                        Ui.toast(SessionActivity.this, "无法设置定时（AlarmManager 不可用）");
                    }
                    refreshTimer();
                }
            });
            if (i > 0) row.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 6), 1));
            row.addView(b, Ui.wp(this, 1f, 0));
        }
        timerCard.addView(row, Ui.mp(this, 8));

        LinearLayout row2 = Ui.row(this);
        cancelTimerButton = Ui.button(this, "取消定时", false);
        cancelTimerButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                SessionTimer.cancel(SessionActivity.this);
                Ui.toast(SessionActivity.this, "已取消自动清理定时");
                refreshTimer();
            }
        });
        cleanNowButton = Ui.button(this, "立即清理并退出", true);
        cleanNowButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmCleanNow(); }
        });
        row2.addView(cancelTimerButton, Ui.wp(this, 1f, 0));
        row2.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        row2.addView(cleanNowButton, Ui.wp(this, 1f, 0));
        timerCard.addView(row2, Ui.mp(this, 8));
        page.addView(timerCard, Ui.mp(this, 12));

        page.addView(Ui.dim(this,
                "“立即清理并退出”是本应用能做的一键撤销：停自建守护、恢复 SELinux，并取消本应用的限时清理。"
                        + "它不是 Root 管理器；不能收回本应用没有管理的外部授权，也不能撤销已加载内核模块，后者需重启。"
                        + "若没有可用的 Root/Shizuku 通道，清理会只能部分完成并按下一次状态读数如实反映。"), Ui.mp(this, 14));
        return page;
    }

    private void loadStatus() {
        new Thread(new Runnable() {
            public void run() {
                RootStatusCenter.Snapshot s = null;
                try { s = RootStatusCenter.collect(SessionActivity.this); } catch (Throwable ignored) {}
                String shizuku;
                try {
                    boolean installed = ShizukuBridge.isInstalled(SessionActivity.this);
                    boolean binder = ShizukuBridge.binderAlive();
                    boolean perm = ShizukuBridge.hasPermission();
                    if (!installed) shizuku = "未安装";
                    else if (!binder) shizuku = "服务未运行";
                    else shizuku = perm ? "已授权" : "未授权";
                } catch (Throwable e) {
                    shizuku = "未知";
                }
                boolean notifyEnabled = RootStatusNotifier.isEnabled(SessionActivity.this);
                boolean notifyAllowed = RootStatusNotifier.notificationsAllowed(SessionActivity.this);
                boolean ballEnabled = FloatingBallService.isEnabled(SessionActivity.this);
                boolean aiEnabled = AiSettings.isEnabled(SessionActivity.this);
                AppliedPack applied = null;
                try { applied = CapabilityStore.load(SessionActivity.this); } catch (Throwable ignored) {}
                final String fshizuku = shizuku;
                final boolean fnotify = notifyEnabled, fallowed = notifyAllowed;
                final boolean fball = ballEnabled, fai = aiEnabled;
                final AppliedPack fapplied = applied;
                final RootStatusCenter.Snapshot fs = s;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        StringBuilder sb = new StringBuilder();
                        sb.append("包名：").append(getPackageName())
                                .append(" · UID ").append(android.os.Process.myUid()).append('\n');
                        if (fs != null) {
                            sb.append("Root：").append(fs.rootText).append('\n');
                            sb.append("引擎：").append(fs.engineText).append('\n');
                            sb.append("SELinux：").append(fs.selinuxText).append('\n');
                            sb.append("内存：").append(fs.memoryText).append('\n');
                        } else {
                            sb.append("Root/引擎/SELinux/内存：读取失败\n");
                        }
                        sb.append("Shizuku：").append(fshizuku).append('\n');
                        sb.append("状态通知：").append(fnotify
                                ? (fallowed ? "已开启" : "开关已开，但系统未允许通知")
                                : "未开启").append('\n');
                        sb.append("悬浮球：").append(fball ? "已开启" : "未开启").append('\n');
                        sb.append("AI 增强：").append(fai ? "已开启（每次发送前仍需确认）" : "未开启").append('\n');
                        sb.append("已启用能力包：").append(fapplied == null ? "无"
                                : fapplied.packName + "（v" + fapplied.packVersion + "）").append('\n');
                        sb.append("本面板外部授权范围：不列出/不撤销其他 App 的 Root/Shizuku 授权。");
                        statusView.setText(sb.toString());
                        statusView.setTextColor(Ui.C_TEXT);
                    }
                });
            }
        }, "session-status").start();
    }

    private void refreshTimer() {
        long deadline = SessionTimer.deadline(this);
        long now = System.currentTimeMillis();
        if (deadline <= 0L) {
            timerView.setTextColor(Ui.C_DIM);
            timerView.setText("未设置自动清理。");
        } else {
            String top = new SimpleDateFormat("HH:mm", Locale.US).format(new Date(deadline));
            if (SessionWindow.active(deadline, now)) {
                timerView.setTextColor(Ui.C_WARN);
                timerView.setText("将于 " + top + " 自动清理；剩余 "
                        + SessionWindow.remainingText(deadline, now)
                        + "。到点停自建守护并恢复 SELinux。");
            } else {
                timerView.setTextColor(Ui.C_WARN);
                timerView.setText("定时已到期（" + top + "），可能在等待系统省电调度；"
                        + "可点“立即清理并退出”。");
            }
        }
        if (cancelTimerButton != null) {
            Ui.setEnabled(cancelTimerButton, !cleanupBusy && deadline > 0L);
        }
        if (cleanNowButton != null) Ui.setEnabled(cleanNowButton, !cleanupBusy);
    }

    private void confirmCleanNow() {
        if (cleanupBusy) return;
        SlideConfirmDialog.show(this, "立即清理本应用的会话？",
                "将停止本应用自建 Root 守护、按已保存快照恢复 SELinux，并取消本应用的限时清理。\n\n"
                        + "不会卸载模块，不会撤销 KernelSU/APatch/Shizuku 对其他 App 的授权；"
                        + "已加载的 KernelSU/漏洞链需要重启后才完全退出。",
                "向右滑动立即清理",
                new Runnable() {
                    public void run() { cleanupNow(); }
                });
    }

    private void cleanupNow() {
        cleanupBusy = true;
        refreshTimer();
        if (statusView != null) statusView.setText("正在清理：停自建守护并恢复 SELinux…");
        new Thread(new Runnable() {
            public void run() {
                try {
                    RootBridge.init(getApplicationContext());
                    ShizukuBridge.init(getApplicationContext());
                    RootQuickActions.cleanupAndExit(getApplicationContext(), "session panel immediate cleanup");
                } catch (Throwable ignored) {}
                runOnUiThread(new Runnable() {
                    public void run() {
                        cleanupBusy = false;
                        if (isFinishing() || isDestroyed()) return;
                        refreshTimer();
                        Ui.toast(SessionActivity.this,
                                "已执行清理；KernelSU/漏洞链需重启才完全退出，外部授权未变更");
                        loadStatus();
                    }
                });
            }
        }, "session-cleanup").start();
    }
}
