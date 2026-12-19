package com.dsh.perf.root;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 接收 PackageInstaller.Session.commit 的状态广播。
 *
 * 必须在 AndroidManifest 的 application 内声明：
 *   &lt;receiver android:name=".InstallResultReceiver" android:exported="false" /&gt;
 * 不需要 intent-filter：PendingIntent 使用显式组件。
 */
public class InstallResultReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        ApkInstallHelper.handleInstallStatus(context, intent);
    }
}
