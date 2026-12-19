package com.dsh.perf.root;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 通知栏/悬浮球等外部入口需要执行“清理并退出”时，先落到这里进行一次滑动确认。
 * 该 Activity 不导出；只接收应用内 PendingIntent / Service 的明确动作。
 */
public class DangerActionActivity extends Activity {
    static final String EXTRA_ACTION = "danger_action";
    static final String ACTION_CLEANUP = "cleanup";

    @Override
    protected void onResume() {
        super.onResume();
        FloatingBallService.setSuppressed(this, true);
    }

    @Override
    protected void onPause() {
        FloatingBallService.setSuppressed(this, false);
        super.onPause();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        final String action = getIntent() == null ? "" :
                (getIntent().getStringExtra(EXTRA_ACTION) == null ? "" : getIntent().getStringExtra(EXTRA_ACTION));
        if (!AppIntegrity.isOfficial(this) || !AccessGate.hasDeviceAuth(this)) {
            Ui.toast(this, "请先在主界面完成协议与本机授权");
            finish();
            return;
        }

        LinearLayout page = Ui.page(this);
        page.addView(Ui.dim(this, "安全操作确认"));
        page.addView(Ui.title(this, "需要你确认"));
        page.addView(Ui.tv(this, "从通知栏/悬浮球触发的危险动作不会静默执行。请在底部抽屉中滑动确认。",
                13, Ui.C_TEXT), Ui.mp(this, 6));
        setContentView(Ui.backgroundWrap(this, page));

        if (ACTION_CLEANUP.equals(action)) {
            SlideConfirmDialog.show(this,
                    "清理并退出？",
                    "将停止本应用自建 Root 守护、按已保存快照恢复 SELinux，并取消本应用的限时清理。\n\n"
                            + "不会卸载模块，不会撤销 KernelSU/APatch/Shizuku 对其他 App 的授权；"
                            + "已加载的 KernelSU/漏洞链需要重启后才完全退出。",
                    "向右滑动清理并退出",
                    new Runnable() {
                        public void run() {
                            new Thread(new Runnable() {
                                public void run() {
                                    RootQuickActions.cleanupAndExit(DangerActionActivity.this,
                                            "notification/floating quick cleanup confirmed");
                                    runOnUiThread(new Runnable() {
                                        public void run() {
                                            Ui.toast(DangerActionActivity.this,
                                                    "已尝试清理 SELinux/自建守护；KernelSU/漏洞链需重启后完全退出");
                                            finish();
                                        }
                                    });
                                }
                            }, "danger-action-cleanup").start();
                        }
                    },
                    new Runnable() {
                        public void run() { finish(); }
                    });
        } else {
            Ui.toast(this, "未知动作");
            finish();
        }
    }
}
