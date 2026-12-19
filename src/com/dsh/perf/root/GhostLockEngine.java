package com.dsh.perf.root;

import android.content.Context;

import java.io.File;

/** 现有 GhostLock 内置临时 Root 引擎的统一适配。 */
final class GhostLockEngine implements RootEngine, InjectionControl {
    private volatile GhostRoot.Cancel activeCancel;

    @Override public String id() { return "ghostlock"; }

    @Override public String displayName() { return "GhostLock / KernelSU late-load"; }

    @Override public String summary() {
        return "内置 GLK1 profile 精确匹配；仅当前开机有效，不写分区，重启失效。";
    }

    @Override public Probe probe(Context context) {
        String reason = GhostRoot.supportReason(context);
        String profile = "";
        try { profile = GhostRoot.currentProfileRelease(context); } catch (Throwable ignored) {}
        boolean ok = reason == null;
        return new Probe(id(), displayName(), ok, ok, "临时 Root", 3,
                ok ? "当前内核已精确匹配内置 profile" : reason, profile);
    }

    @Override public boolean prepare(Context context) {
        return EngineGuard.capture(context);
    }

    @Override public Result inject(Context context, final Listener listener) {
        if (listener != null) listener.onStep("注入", 35, "启动 GhostLock 内核引擎…");
        File wrapper = SelfRootSupport.prepare(context, listener);
        File ksudFile = wrapper;
        if (ksudFile == null) {
            try {
                String ksud = GhostRoot.findManagerKsud(context);
                if (ksud != null) ksudFile = new File(ksud);
            } catch (Throwable ignored) {}
        }
        GhostRoot.Cancel cancel = new GhostRoot.Cancel();
        activeCancel = cancel;
        GhostRoot.Result r;
        try {
            r = GhostRoot.run(context, ksudFile, new GhostRoot.Listener() {
                @Override public void onLog(String line) {
                    if (listener != null) listener.onLog(line);
                }
            }, cancel, 0L);
        } finally {
            if (activeCancel == cancel) activeCancel = null;
        }
        boolean ok = r != null && r.engineReportedSuccess();
        String msg;
        if (r == null) msg = "引擎异常退出";
        else if (!r.invoked) msg = "引擎未启动：" + r.error;
        else if (r.cancelled) msg = "已取消";
        else if (r.timedOut) msg = "引擎超时";
        else if (ok) msg = "引擎自报完成，正在校验 Root";
        else msg = "引擎退出码 " + r.exitCode + (r.error.length() > 0 ? "：" + r.error : "");
        if (listener != null) listener.onStep("注入", 65, msg);
        return new Result(r != null && r.invoked, ok,
                r != null && r.timedOut, r != null && r.cancelled,
                r == null ? -1 : r.exitCode, msg, r == null ? "" : r.log,
                r == null ? 0L : r.elapsedMs);
    }

    @Override public boolean verify(Context context) {
        try { return RootBridge.isRootAvailable(); } catch (Throwable e) { return false; }
    }

    @Override public void recover(Context context, Result result) {
        EngineGuard.restore(context, true);
    }

    @Override public void cleanup(Context context, Result result) {
        EngineGuard.restore(context, false);
    }

    @Override public boolean cancelInjection() {
        GhostRoot.Cancel c = activeCancel;
        if (c == null) return false;
        c.cancel();
        return true;
    }
}
