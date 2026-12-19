package com.dsh.perf.root;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 启动守卫与“一键恢复本应用状态”页面。
 * 恢复只覆盖本应用自己记录/可控的项，不重启设备、不撤销外部授权。自动禁用模块默认关闭，
 * 需在本页显式开启；开启后只写可撤销的 disable 标记，并可在本页撤销。
 */
public class BootGuardActivity extends Activity {
    private TextView statusView;
    private TextView recordsView;
    private Button recoverButton;
    private Button autoButton;
    private Button undoButton;
    private TextView safetyView;
    private TextView resultView;
    private boolean busy = false;
    private boolean safetyBusy = false;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        if (!AppIntegrity.isOfficial(this)) {
            Ui.toast(this, "非官方签名，已禁用启动恢复");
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

    private View buildPage() {
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        page.addView(back);
        page.addView(Ui.dim(this, "提权tools · 启动守卫与恢复"));
        page.addView(Ui.title(this, "启动守卫 / 一键恢复"));
        page.addView(Ui.dim(this,
                "每次系统成功广播 BOOT_COMPLETED 后记录待定启动，约 2.5 分钟后由本应用自己的非精确闹钟标记稳定。"
                        + "下一次启动若上一条仍待定就计一次失败；连续达到阈值只给“建议安全模式”，不会自动禁用模块或重启。"),
                Ui.mp(this, 2));

        LinearLayout status = Ui.card(this);
        status.addView(Ui.h2(this, "启动状态"));
        statusView = Ui.tv(this, "读取中…", 12.5f, Ui.C_TEXT);
        statusView.setTextIsSelectable(true);
        status.addView(statusView, Ui.mp(this, 4));
        page.addView(status, Ui.mp(this, 12));

        LinearLayout records = Ui.card(this);
        records.addView(Ui.h2(this, "最近启动记录（最多 20 条）"));
        recordsView = Ui.tv(this, "读取中…", 12f, Ui.C_DIM);
        recordsView.setTextIsSelectable(true);
        records.addView(recordsView, Ui.mp(this, 4));
        page.addView(records, Ui.mp(this, 12));

        LinearLayout safety = Ui.card(this);
        safety.addView(Ui.h2(this, "连续失败时的模块保护"));
        safety.addView(Ui.tv(this,
                "默认只建议，不修改模块。开启自动禁用后，连续失败达到阈值、存在最近安装模块记录且当前有 Root 通道时，"
                        + "本应用只会给该模块写入 disable 标记（不删除模块文件），并记录审计，可随时撤销。"
                        + "没有 Root 通道时只记录并提示，不会假报已禁用。", 12.5f, Ui.C_TEXT), Ui.mp(this, 2));
        safetyView = Ui.tv(this, "读取中…", 12f, Ui.C_DIM);
        safetyView.setTextIsSelectable(true);
        safety.addView(safetyView, Ui.mp(this, 4));
        autoButton = Ui.button(this, "开启自动禁用…", false);
        autoButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmToggleAuto(); }
        });
        safety.addView(autoButton, Ui.btnLp(this, 8));
        undoButton = Ui.button(this, "撤销自动禁用…", false);
        undoButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmUndoAuto(); }
        });
        safety.addView(undoButton, Ui.btnLp(this, 8));
        safety.addView(Ui.tv(this,
                "安全模式保护：只在 BootGuard 判定连续失败达到阈值时动作；只处理最近安装记录里的单个模块，"
                        + "核心框架模块拒绝操作；只写/删 disable 标记，不删除数据，不自动重启。"
                        + "真正卡在开机早期、连 BOOT_COMPLETED 都到不了的 bootloop 仍无法由本页处理。",
                11.5f, Ui.C_WARN), Ui.mp(this, 4));
        page.addView(safety, Ui.mp(this, 12));

        LinearLayout recover = Ui.card(this);
        recover.addView(Ui.h2(this, "一键恢复本应用状态"));
        recover.addView(Ui.tv(this,
                "只恢复本应用记录过、可验证的状态：取消限时会话、能力包属性、CPU/GPU 调频快照、"
                        + "SELinux 快照、本应用 Root 状态偏好，最后停止本应用 rootd。"
                        + "不恢复模块、外部授权、未知挂载或分区修改；执行时会逐项报告 ok/fail/skip，"
                        + "没有 Root 通道时相关项会跳过而不是假报成功。", 12.5f, Ui.C_TEXT), Ui.mp(this, 2));
        recoverButton = Ui.button(this, "查看计划并恢复…", true);
        recoverButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmRecover(); }
        });
        recover.addView(recoverButton, Ui.btnLp(this, 8));
        recover.addView(Ui.tv(this,
                "注意：最后一步会停止本应用 rootd，可能使当前临时 Root 会话结束；外部 su/Shizuku 授权不会被撤销。",
                11.5f, Ui.C_WARN), Ui.mp(this, 4));
        page.addView(recover, Ui.mp(this, 12));

        LinearLayout result = Ui.card(this);
        result.addView(Ui.h2(this, "最近一次恢复结果"));
        resultView = Ui.tv(this, "尚未执行。", 12f, Ui.C_DIM);
        resultView.setTextIsSelectable(true);
        result.addView(resultView, Ui.mp(this, 4));
        page.addView(result, Ui.mp(this, 12));

        page.addView(Ui.tv(this,
                "边界：真正卡在系统开机早期、连 BOOT_COMPLETED 都到不了的 bootloop 不会产生记录，"
                        + "本应用无法在那种阶段起作用；它只能在之后某次成功开机时读取并计数。"
                        + "自动禁用默认关闭，需显式开启；它只能降低下一次启动的风险，不能替代 Magisk/系统安全模式。",
                11.5f, Ui.C_DIM), Ui.mp(this, 14));
        return page;
    }

    private void render() {
        if (statusView == null) return;
        statusView.setText(BootGuard.statusText(this));
        recordsView.setText(BootGuard.recentRecordsText(this));
        Ui.setEnabled(recoverButton, !busy);
        recoverButton.setText(busy ? "正在恢复…" : "查看计划并恢复…");
        boolean auto = BootGuard.autoDisableEnabled(this);
        String safetyId = BootGuard.safetyDisabledModule(this);
        if (safetyView != null) {
            StringBuilder sb = new StringBuilder();
            sb.append("自动禁用：").append(auto ? "已开启（仅在有 Root 通道时尝试）" : "关闭（默认）").append('\n');
            if (safetyId.length() > 0) {
                sb.append("最近自动禁用：").append(safetyId)
                        .append("（").append(BootGuard.safetyDisabledAt(this) / 1000L)
                        .append(" 秒时间戳；可撤销）");
            } else {
                sb.append("最近自动禁用：无");
            }
            safetyView.setText(sb.toString());
        }
        if (autoButton != null) {
            Ui.setEnabled(autoButton, !safetyBusy && !busy);
            autoButton.setText(auto ? "关闭自动禁用…" : "开启自动禁用…");
        }
        if (undoButton != null) {
            Ui.setEnabled(undoButton, !safetyBusy && !busy && safetyId.length() > 0);
        }
        if (BootGuard.isSafeModeSuggested(this)) {
            statusView.setTextColor(Ui.C_WARN);
        } else {
            statusView.setTextColor(Ui.C_TEXT);
        }
    }

    private void confirmToggleAuto() {
        if (safetyBusy || busy) return;
        final boolean enable = !BootGuard.autoDisableEnabled(this);
        String detail = enable
                ? "开启后，连续失败达到阈值且存在最近安装模块记录时，若当前有 Root 通道，"
                + "本应用只写入该模块的 disable 标记（不删除模块文件），并记录审计；可在本页撤销。"
                + "没有 Root 通道时只记录并提示。自动禁用不能阻止开机早期 bootloop。"
                : "关闭后不再自动写入 disable 标记；已经写入的标记会保留，可在本页手动撤销。";
        SlideConfirmDialog.show(this, enable ? "开启自动禁用最近安装模块？" : "关闭自动禁用？",
                detail, enable ? "向右滑动开启" : "向右滑动关闭",
                new Runnable() { public void run() { runSafetyAction(enable, true); } },
                null);
    }

    private void confirmUndoAuto() {
        if (safetyBusy || busy) return;
        final String id = BootGuard.safetyDisabledModule(this);
        if (id.length() == 0) {
            Ui.toast(this, "没有可撤销的自动禁用记录");
            return;
        }
        SlideConfirmDialog.show(this, "撤销自动禁用？",
                "将只移除模块 " + id + " 的 disable 标记并回读确认，不删除模块文件。"
                        + "撤销后该模块下次启动会恢复启用。",
                "向右滑动撤销",
                new Runnable() { public void run() { runUndoAuto(); } },
                null);
    }

    private void runSafetyAction(final boolean enable, final boolean toggle) {
        if (safetyBusy) return;
        safetyBusy = true;
        render();
        new Thread(new Runnable() {
            public void run() {
                try {
                    BootGuard.setAutoDisableEnabled(BootGuardActivity.this, enable);
                } catch (Throwable ignored) {}
                runOnUiThread(new Runnable() {
                    public void run() {
                        safetyBusy = false;
                        if (isFinishing() || isDestroyed()) return;
                        render();
                        Ui.toast(BootGuardActivity.this,
                                toggle ? (enable ? "已开启自动禁用（需要有 Root 通道）" : "已关闭自动禁用")
                                        : "设置已保存");
                    }
                });
            }
        }, "bootguard-auto-setting").start();
    }

    private void runUndoAuto() {
        if (safetyBusy) return;
        safetyBusy = true;
        render();
        new Thread(new Runnable() {
            public void run() {
                BootGuard.UndoResult r = null;
                try {
                    r = BootGuard.undoAutoDisable(BootGuardActivity.this, true);
                } catch (Throwable ignored) {}
                final BootGuard.UndoResult fr = r;
                runOnUiThread(new Runnable() {
                    public void run() {
                        safetyBusy = false;
                        if (isFinishing() || isDestroyed()) return;
                        render();
                        if (fr != null) resultView.setText(fr.message);
                        Ui.toast(BootGuardActivity.this, fr == null ? "撤销没有返回结果"
                                : (fr.ok ? "已撤销自动禁用" : "撤销未完成"));
                    }
                });
            }
        }, "bootguard-undo-auto").start();
    }

    private void confirmRecover() {
        if (busy) return;
        SlideConfirmDialog.show(this, "恢复本应用状态？",
                RecoveryCoordinator.describePlan()
                        + "\n\n执行顺序如上。没有可用 Root 通道时会跳过需要 Root 的项，"
                        + "不会绕过授权提示，也不会调用其他提权方式。",
                "向右滑动开始恢复",
                new Runnable() { public void run() { runRecover(); } });
    }

    private void runRecover() {
        if (busy) return;
        busy = true;
        render();
        final long epoch = System.currentTimeMillis();
        new Thread(new Runnable() {
            public void run() {
                RecoveryCoordinator.Result result = null;
                String error = "";
                try {
                    result = RecoveryCoordinator.recover(BootGuardActivity.this);
                } catch (Throwable t) {
                    error = t.getClass().getSimpleName() + ": "
                            + (t.getMessage() == null ? "" : t.getMessage());
                }
                final RecoveryCoordinator.Result fr = result;
                final String ferr = error;
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        render();
                        String text;
                        if (fr != null) {
                            text = fr.text();
                        } else {
                            text = "恢复没有返回结果" + (ferr.length() > 0 ? "：" + ferr : "");
                        }
                        resultView.setTextColor(fr != null && fr.failCount() == 0
                                ? Ui.C_TEXT : Ui.C_WARN);
                        resultView.setText(text);
                        new GlassSheet.Builder(BootGuardActivity.this)
                                .setTitle(fr != null && fr.failCount() == 0
                                        ? "恢复流程已返回" : "恢复未完成/部分完成")
                                .setMessage(text.length() > 6000
                                        ? text.substring(0, 6000) + "…" : text)
                                .setPositiveButton("关闭", null)
                                .show();
                    }
                });
            }
        }, "bootguard-recovery").start();
    }
}
