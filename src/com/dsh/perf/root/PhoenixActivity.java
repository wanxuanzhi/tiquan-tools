package com.dsh.perf.root;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * “不死鸟”运行中心：显示通道热备/rootd 健康/Phoenix 前台守护开关。
 * 只有用户点击“立即探测”或显式开启守护时才探测 Root 通道；探测可能触发系统或管理器的
 * 正常授权提示。不执行漏洞链、不自动改 SELinux、不卸载模块。
 */
public class PhoenixActivity extends Activity {
    private TextView phoenixState;
    private TextView channelsView;
    private TextView daemonView;
    private TextView eventsView;
    private Button toggle;
    private Button probe;
    private final java.util.List<Button> intervalButtons = new java.util.ArrayList<Button>();
    private boolean busy = false;
    private boolean needIntervalRender = false;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        if (!AppIntegrity.isOfficial(this)) {
            Ui.toast(this, "非官方签名，已禁用运行中心");
            finish();
            return;
        }
        if (!AccessGate.hasDeviceAuth(this)) {
            Ui.toast(this, "请先在主界面完成协议与本机授权");
            finish();
            return;
        }
        RootBridge.init(getApplicationContext());
        ShizukuBridge.init(getApplicationContext());
        setContentView(Ui.backgroundWrapStatic(this, Ui.scroll(this, buildPage())));
        render();
    }

    @Override protected void onResume() {
        super.onResume();
        if (AppIntegrity.isOfficial(this) && PhoenixService.isEnabled(this)
                && AccessGate.notificationsAllowed(this)) {
            // 进程被系统回收后重新打开应用时，按仍打开的开关尝试恢复前台守护。
            PhoenixService.startIfEnabled(this);
        }
        render();
    }

    private View buildPage() {
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        page.addView(back);
        page.addView(Ui.dim(this, "提权tools · Phoenix 运行中心"));
        page.addView(Ui.title(this, "通道热备与守护"));
        page.addView(Ui.dim(this,
                "主通道按 rootd → Shizuku shell su → 直接 su 的顺序选择；Shizuku shell(uid 2000) 只是降级 shell。"
                        + "主通道失效时切换并记录；只有备用 Root 通道可用时才尝试以 daemon-only 方式重启 rootd，"
                        + "不会再次执行漏洞链。"), Ui.mp(this, 2));

        LinearLayout phoenix = Ui.card(this);
        phoenix.addView(Ui.h2(this, "Phoenix 前台守护"));
        phoenixState = Ui.tv(this, "读取中…", 12.5f, Ui.C_DIM);
        phoenixState.setTextIsSelectable(true);
        phoenix.addView(phoenixState, Ui.mp(this, 4));
        toggle = Ui.button(this, "开启 Phoenix 守护", true);
        toggle.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { togglePhoenix(); }
        });
        phoenix.addView(toggle, Ui.btnLp(this, 8));
        phoenix.addView(Ui.tv(this,
                "默认关闭。开启后需通知权限，以低重要性常驻通知运行；每 15–120 秒探测一次。"
                        + "服务不做开机自启、不使用精确闹钟、不保证进程被系统杀死后仍存活；"
                        + "重新打开本应用且开关仍开启时会尝试恢复。", 11.5f, Ui.C_DIM), Ui.mp(this, 4));

        LinearLayout intervalRow = Ui.row(this);
        int[] intervals = {15, 30, 60, 120};
        for (int i = 0; i < intervals.length; i++) {
            final int sec = intervals[i];
            Button b = Ui.smallCapsule(this, sec + " 秒");
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    PhoenixService.setIntervalSeconds(PhoenixActivity.this, sec);
                    render();
                }
            });
            intervalButtons.add(b);
            if (i > 0) intervalRow.addView(new View(this),
                    new LinearLayout.LayoutParams(Ui.dp(this, 5), 1));
            intervalRow.addView(b, Ui.wp(this, 1f, 0));
        }
        phoenix.addView(intervalRow, Ui.mp(this, 6));
        page.addView(phoenix, Ui.mp(this, 12));

        LinearLayout manual = Ui.card(this);
        manual.addView(Ui.h2(this, "立即探测并尝试自愈"));
        manual.addView(Ui.tv(this,
                "只在你点击后执行一次：探测四条通道、切换主通道、检查 rootd 心跳，并在有备用 Root 通道时"
                        + "最多做一次有限重启（失败按退避，不会无限重试）。可能触发 Shizuku/su 授权提示。",
                12, Ui.C_DIM), Ui.mp(this, 2));
        probe = Ui.button(this, "立即探测（可能弹出授权）", false);
        probe.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { probeNow(); }
        });
        manual.addView(probe, Ui.btnLp(this, 8));
        page.addView(manual, Ui.mp(this, 12));

        LinearLayout ch = Ui.card(this);
        ch.addView(Ui.h2(this, "通道状态（最近一次探测）"));
        channelsView = Ui.tv(this, "尚未探测。", 12.5f, Ui.C_TEXT);
        channelsView.setTextIsSelectable(true);
        ch.addView(channelsView, Ui.mp(this, 4));
        page.addView(ch, Ui.mp(this, 12));

        LinearLayout daemon = Ui.card(this);
        daemon.addView(Ui.h2(this, "rootd 健康与死亡原因"));
        daemonView = Ui.tv(this, "读取中…", 12.5f, Ui.C_DIM);
        daemonView.setTextIsSelectable(true);
        daemon.addView(daemonView, Ui.mp(this, 4));
        daemon.addView(Ui.tv(this,
                "“killed-or-oom”表示有 pid/socket/心跳痕迹但没有干净退出标记，可能是被杀、OOM 或突然终止，"
                        + "不是已确认的 OOM 结论；日志证据取不到时不会编造。被杀原因会写入脱敏安全日志，供诊断包使用。",
                11.5f, Ui.C_DIM), Ui.mp(this, 4));
        page.addView(daemon, Ui.mp(this, 12));

        LinearLayout ev = Ui.card(this);
        ev.addView(Ui.h2(this, "最近切换事件"));
        eventsView = Ui.tv(this, "（暂无）", 12, Ui.C_DIM);
        eventsView.setTextIsSelectable(true);
        ev.addView(eventsView, Ui.mp(this, 4));
        page.addView(ev, Ui.mp(this, 12));

        page.addView(Ui.tv(this,
                "边界：不承诺重启后保持 Root；不列出/撤销外部管理器授权；不执行 OverlayFS、属性伪装或 SELinux 策略改写；"
                        + "所有 Root 通道都失效时只复位本应用偏好并尽力按快照恢复 SELinux，不杀进程/卸载模块/改分区。",
                11.5f, Ui.C_DIM), Ui.mp(this, 14));
        return page;
    }

    private void togglePhoenix() {
        if (busy) return;
        boolean on = PhoenixService.isEnabled(this);
        if (on) {
            PhoenixService.setEnabled(this, false);
            Ui.toast(this, "已关闭 Phoenix 守护");
            render();
            return;
        }
        if (!AccessGate.notificationsAllowed(this)) {
            new GlassSheet.Builder(this)
                    .setTitle("需要通知权限")
                    .setMessage("Phoenix 守护以前台服务运行，必须显示一条低重要性常驻通知。"
                            + "请在系统设置中允许本应用通知，再回来开启；拒绝通知不影响其他功能。")
                    .setPositiveButton("去系统设置", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            openNotificationSettings();
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        PhoenixService.setEnabled(this, true);
        boolean started = PhoenixService.startIfEnabled(this);
        if (!started) {
            PhoenixService.setEnabled(this, false);
            Ui.toast(this, "前台服务启动失败；未保持开启");
        } else {
            Ui.toast(this, "Phoenix 守护已开启");
        }
        render();
    }

    private void probeNow() {
        if (busy) return;
        busy = true;
        needIntervalRender = false;
        final boolean wasInService = PhoenixService.isEnabled(this);
        render();
        new Thread(new Runnable() {
            public void run() {
                ChannelSupervisor.Plan plan = null;
                DaemonSupervisor.Outcome outcome = null;
                String error = "";
                try {
                    plan = ChannelRuntime.tick(PhoenixActivity.this);
                    if (plan != null) outcome = DaemonSupervisor.reconcile(PhoenixActivity.this, plan);
                } catch (Throwable t) {
                    error = t.getClass().getSimpleName() + ": "
                            + (t.getMessage() == null ? "" : t.getMessage());
                }
                final ChannelSupervisor.Plan fplan = plan;
                final DaemonSupervisor.Outcome fout = outcome;
                final String ferr = error;
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        render();
                        String msg;
                        if (fplan == null) {
                            msg = "探测没有结果" + (ferr.length() > 0 ? "：" + ferr : "");
                        } else if (fout != null && fout.restarted) {
                            msg = "已切换/探测，并尝试重启 rootd：" + fout.action;
                        } else if (fplan.allRootUnavailable) {
                            msg = "所有 Root 通道不可用；已记录并保留降级通道";
                        } else {
                            msg = "主通道：" + fplan.primary.label()
                                    + (fout == null || fout.action.length() == 0
                                    ? "" : "；" + fout.action);
                        }
                        Ui.toast(PhoenixActivity.this, msg);
                        if (wasInService && !PhoenixService.isEnabled(PhoenixActivity.this)) {
                            // 理论上只会出现在用户关闭服务后；不做自动重开。
                        }
                    }
                });
            }
        }, "phoenix-manual-probe").start();
    }

    private void render() {
        if (toggle == null) return;
        boolean enabled = PhoenixService.isEnabled(this);
        boolean allowed = AccessGate.notificationsAllowed(this);
        int interval = PhoenixService.getIntervalSeconds(this);
        StringBuilder sb = new StringBuilder();
        sb.append("开关：").append(enabled ? "已开启" : "已关闭").append('\n');
        sb.append("通知权限：").append(allowed ? "已允许" : "未允许（前台服务不会启动）").append('\n');
        sb.append("探测间隔：").append(interval).append(" 秒（15–120）\n");
        sb.append("运行方式：可选前台服务；不是开机自启；不使用精确闹钟。\n");
        if (enabled && !allowed) {
            sb.append("当前：开关为开但通知被拒绝，守护未运行；请允许通知后重开。\n");
        }
        phoenixState.setText(sb.toString());
        toggle.setText(enabled ? "关闭 Phoenix 守护" : "开启 Phoenix 守护");
        for (Button b : intervalButtons) {
            String t = b.getText() == null ? "" : b.getText().toString();
            Ui.setEnabled(b, !busy);
            b.setAlpha(t.equals(interval + " 秒") ? 1f : 0.72f);
        }
        Ui.setEnabled(toggle, !busy);
        Ui.setEnabled(probe, !busy);
        probe.setText(busy ? "正在探测…" : "立即探测（可能弹出授权）");
        // 探测忙时不重新读状态，避免和后台 tick 的持久化竞争。
        if (busy) return;
        ChannelSupervisor sup = ChannelRuntime.load(this);
        ChannelSupervisor.Channel primary = sup.primary();
        StringBuilder cb = new StringBuilder();
        for (ChannelSupervisor.Channel channel : ChannelSupervisor.Config.defaultOrder()) {
            ChannelSupervisor.ProbeStatus status = sup.status(channel);
            String detail = sup.detail(channel);
            cb.append(channel == primary ? "● " : "○ ")
                    .append(channel.label()).append("：").append(statusLabel(status));
            long at = sup.lastProbeAt(channel);
            if (at > 0L) cb.append(" · ").append(fmtTime(at));
            cb.append('\n');
            if (detail != null && detail.length() > 0) {
                cb.append("   ").append(shorten(detail, 160)).append('\n');
            }
            if (sup.failures(channel) > 0 || sup.commandFailures(channel) > 0) {
                cb.append("   可用性失败=").append(sup.failures(channel))
                        .append(" 命令失败=").append(sup.commandFailures(channel)).append('\n');
            }
        }
        cb.append("当前主通道：").append(primary == null ? "无" : primary.label());
        channelsView.setText(cb.toString());

        DaemonHealth.Snapshot h = DaemonHealth.inspect(RootBootstrap.selfRootDir(this),
                DaemonHealth.PROC_CHECKER, System.currentTimeMillis());
        daemonView.setText(healthText(h));

        List<String> events = sup.switchEvents();
        if (events == null || events.isEmpty()) {
            eventsView.setText("（暂无切换事件；首次探测/切换后出现）");
        } else {
            StringBuilder eb = new StringBuilder();
            int start = Math.max(0, events.size() - 12);
            for (int i = start; i < events.size(); i++) {
                if (eb.length() > 0) eb.append('\n');
                eb.append("· ").append(shorten(events.get(i), 200));
            }
            eventsView.setText(eb.toString());
        }
    }

    private String healthText(DaemonHealth.Snapshot h) {
        if (h == null) return "健康状态不可用";
        StringBuilder b = new StringBuilder();
        b.append("pid：").append(h.pid > 0 ? String.valueOf(h.pid) : "无").append('\n');
        b.append("进程存活：").append(h.pidAlive ? "是" : "否")
                .append("；socket：").append(h.socketPresent ? "在" : "不在")
                .append("；心跳：").append(h.heartbeatPresent
                        ? (h.heartbeatAgeMs / 1000L) + " 秒前" : "无").append('\n');
        b.append("健康（pid+socket+45s 内心跳）：").append(h.healthy ? "是" : "否").append('\n');
        b.append("退出标记：").append(h.exitReason.length() == 0 ? "无" : h.exitReason);
        if (h.exitTimeMs > 0L) b.append(" · ").append(fmtTime(h.exitTimeMs));
        b.append('\n');
        b.append("判定：").append(causeText(h.cause)).append('\n');
        b.append("说明：判定只依据本应用私有目录中的 pid/socket/心跳/退出标记；")
                .append("日志证据在后台自愈时尽力采集，未采集时不会臆测。");
        return b.toString();
    }

    private String causeText(DaemonHealth.Cause cause) {
        if (cause == null) return "未知";
        switch (cause) {
            case CLEAN: return "正常结束（有 clean 退出标记）";
            case SHUTDOWN: return "主动关闭（有 shutdown/token 变更标记）";
            case KILLED_OR_OOM: return "可能被系统/其他进程终止（并非已确认 OOM）";
            default: return "未知（证据不足）";
        }
    }

    private static String statusLabel(ChannelSupervisor.ProbeStatus s) {
        if (s == null) return "未知";
        switch (s) {
            case AVAILABLE: return "可用";
            case UNAVAILABLE: return "不可用";
            case COMMAND_FAILED: return "命令失败（通道可能仍在）";
            default: return "未探测/未知";
        }
    }

    private static String fmtTime(long t) {
        if (t <= 0L) return "时间未知";
        return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date(t));
    }

    private static String shorten(String s, int n) {
        if (s == null) return "";
        String x = s.replace('\n', ' ').trim();
        return x.length() <= n ? x : x.substring(0, n) + "…";
    }

    private void openNotificationSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            Ui.toast(this, "无法打开系统设置，请手动到应用信息允许通知");
        }
    }
}
