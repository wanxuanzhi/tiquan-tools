package com.dsh.perf.root;

import android.content.Context;

import java.io.File;

/** 自包含运行时依赖：优先复用管理器 ksud，否则校验本机缓存，再否则下载官方 ksud 并准备 selfroot wrapper。 */
final class SelfRootSupport {
    private SelfRootSupport() {}

    static File prepare(Context context, RootEngine.Listener listener) {
        File ksud = null;
        try {
            String manager = GhostRoot.findManagerKsud(context);
            if (manager != null && manager.length() > 0) {
                File f = new File(manager);
                if (f.isFile()) ksud = f;
            }
        } catch (Throwable ignored) {}
        if (ksud == null) {
            try {
                File local = RootBootstrap.defaultKsudFile(context);
                if (RootBootstrap.isPinnedKsud(local)) ksud = local;
            } catch (Throwable ignored) {}
        }
        if (ksud == null) {
            if (listener != null) listener.onStep("准备", 18, "缺少内嵌 ksud，联网下载并校验官方组件…");
            try {
                ksud = KsudDownloader.download(context, new KsudDownloader.Progress() {
                    public void onProgress(long got, long total, String message) {
                        if (listener != null && message != null) listener.onLog("[ksud] " + message);
                    }
                });
            } catch (Throwable e) {
                if (listener != null) listener.onLog("[ksud] 下载/校验失败：" + e.getClass().getSimpleName());
            }
        }
        try {
            if (ksud != null && ksud.isFile()) {
                RootBootstrap.Prepared p = RootBootstrap.prepare(context, ksud);
                if (p != null) return p.wrapperFile;
            }
        } catch (Throwable e) {
            if (listener != null) listener.onLog("[selfroot] 准备失败：" + e.getClass().getSimpleName());
        }
        return null;
    }
}
