package com.dsh.perf.root;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 开机与启动稳定广播入口。只做本地记录和 AlarmManager 安排，不启动界面、不联网、
 * 不做任何提权或系统修改。
 *
 * <p>BOOT_COMPLETED / LOCKED_BOOT_COMPLETED 仍只写本地启动历史；BOOT_COMPLETED 另外
 * 交给 BootGuard 记录待定启动并安排稳定广播。稳定广播是本应用 PendingIntent 发出的
 * 显式广播（自定义 action），由同一个接收器处理。接收器 exported=false，无需新权限。</p>
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        final Context app = context.getApplicationContext() == null
                ? context : context.getApplicationContext();

        if (BootGuard.ACTION_BOOT_STABLE.equals(action)) {
            try {
                BootGuard.onStableBroadcast(app);
            } catch (Throwable ignored) {}
            return;
        }

        boolean bootCompleted = Intent.ACTION_BOOT_COMPLETED.equals(action);
        boolean lockedBoot = "android.intent.action.LOCKED_BOOT_COMPLETED".equals(action);
        if (!bootCompleted && !lockedBoot) return;

        // 保留原有本地启动历史（模块/临时 Root 的短时间重复开机审计）。
        try {
            BootHistory.record(app);
        } catch (Throwable ignored) {}

        // 只为正常开机后的可用态记录 Boot Guard；LOCKED_BOOT_COMPLETED 时应用私有
        // 偏好通常不可用，且此时标记“稳定”太早，所以不安排。
        if (bootCompleted) {
            try {
                BootGuard.onBootCompleted(app);
            } catch (Throwable ignored) {}
            try {
                SessionSpoofManager.onBootCompleted(app);
            } catch (Throwable ignored) {}
        }
    }
}
