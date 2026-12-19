package com.dsh.perf.root;

import android.content.Context;

/** Shizuku / ADB shell 通道的统一适配；不执行内核注入，只作为降级通道。 */
final class ShizukuEngine implements RootEngine {
    @Override public String id() { return "shizuku"; }

    @Override public String displayName() { return "Shizuku / ADB shell"; }

    @Override public String summary() {
        return "免内核注入的 shell/ADB 通道；可降级使用模块读取、终端和日志，不是完整 Root。";
    }

    @Override public Probe probe(Context context) {
        boolean installed = ShizukuBridge.isInstalled(context);
        boolean binder = ShizukuBridge.binderAlive();
        boolean perm = ShizukuBridge.hasPermission();
        String detail;
        if (!installed) detail = "未安装 Shizuku";
        else if (!binder) detail = "Shizuku 服务未运行";
        else if (!perm) detail = "本应用未授权 Shizuku";
        else detail = "已授权，uid 2000 shell 通道可用";
        return new Probe(id(), displayName(), perm, false, "Shell Root", 1, detail, "");
    }

    @Override public boolean prepare(Context context) { return true; }

    @Override public Result inject(Context context, Listener listener) {
        if (listener != null) listener.onLog("[shizuku] 该引擎不执行内核注入，仅作为降级通道。");
        return new Result(false, false, false, false, 0,
                "Shizuku/ADB 是降级通道，不执行内核注入", "", 0L);
    }

    @Override public boolean verify(Context context) {
        try { return ShizukuBridge.hasPermission(); } catch (Throwable e) { return false; }
    }

    @Override public void recover(Context context, Result result) {}
    @Override public void cleanup(Context context, Result result) {}
}
