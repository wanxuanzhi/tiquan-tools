package com.dsh.perf.root;

import android.content.Context;
import java.util.Locale;

/** 已存在的临时 Root（Shizuku shell su / 自建守护）适配；不重复注入。 */
final class TempRootEngine implements RootEngine {
    @Override public String id() { return "temp-root"; }
    @Override public String displayName() { return "已有临时 Root 通道"; }
    @Override public String summary() { return "当前开机已经可用；只做探测与校验，不重复执行漏洞链。"; }

    @Override public Probe probe(Context context) {
        if (!ShizukuBridge.isInstalled(context) || !ShizukuBridge.binderAlive()) {
            return new Probe(id(), displayName(), false, false, "临时 Root", 1, "Shizuku 未运行", "");
        }
        if (!ShizukuBridge.hasPermission()) {
            return new Probe(id(), displayName(), false, false, "临时 Root", 1, "未授权 Shizuku", "");
        }
        String raw = "";
        try { raw = ShizukuBridge.probeRoot(context, 6000); } catch (Throwable ignored) {}
        boolean su = raw != null && raw.contains("PROBE_SU=0");
        String detail = su ? "shell su 可用，当前开机" : "未检测到 shell su";
        return new Probe(id(), displayName(), su, su, "临时 Root", 1, detail, "");
    }

    @Override public boolean prepare(Context context) { return true; }
    @Override public Result inject(Context context, Listener listener) {
        if (listener != null) listener.onLog("[temp-root] 当前已有临时 Root，不重复执行注入。");
        return new Result(false, false, false, false, 0, "当前已有临时 Root，无需注入", "", 0L);
    }

    @Override public boolean verify(Context context) {
        try {
            String raw = ShizukuBridge.probeRoot(context, 6000);
            return raw != null && raw.contains("PROBE_SU=0");
        } catch (Throwable e) { return false; }
    }
    @Override public void recover(Context context, Result result) {}
    @Override public void cleanup(Context context, Result result) {}
}
