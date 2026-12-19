package com.dsh.perf.root;

import android.content.Context;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Android 侧只读事实采集：只读文件、系统属性和进程内缓存，不执行任何 Root
 * 命令、不触发通道重探、不写文件。
 *
 * <p>通道状态来自 {@link ChannelRuntime#load(Context)} 已缓存的探测结果，
 * 并明确不重新探测；没有探测过就显示 UNKNOWN，由 Dry-Run 标 WAIT。</p>
 */
final class PersistFacts {
    private static final Pattern KERNEL_MAJOR_MINOR =
            Pattern.compile("^(\\d+)\\.(\\d+)");
    private static final Pattern KERNEL_ANDROID_TAG =
            Pattern.compile("-android(\\d+)-");
    private static final Pattern LEADING_DIGITS =
            Pattern.compile("^(\\d+)");

    private PersistFacts() {}

    static PersistDryRun.Facts collect(Context context, PersistRoute.Route route) {
        PersistDryRun.Facts f = new PersistDryRun.Facts();
        Context app = context == null ? null : context.getApplicationContext();
        f.collectedAt = String.valueOf(System.currentTimeMillis());

        f.bootId = readBootId();
        f.kernelRelease = safe(System.getProperty("os.version", ""));
        f.kmi = deriveKmi(f.kernelRelease, Build.VERSION.RELEASE);
        f.soc = firstNonEmpty(prop("ro.soc.model"), prop("ro.board.platform"),
                Build.BOARD, Build.HARDWARE, "UNKNOWN");
        String bl = prop("ro.boot.verifiedbootstate");
        f.blState = bl.length() == 0 ? "UNKNOWN" : bl.toLowerCase(Locale.ROOT);
        // 这两个字段没有可靠的只读来源，严格按“未知”处理，不猜。
        f.patchState = "UNKNOWN";
        f.gki = "UNKNOWN";

        if (app != null) {
            try {
                f.bootGuardState = BootGuard.isSafeModeSuggested(app) ? "SAFE_MODE" : "CLEAN";
            } catch (Throwable t) {
                f.bootGuardState = "UNKNOWN";
            }
            try {
                // 仅读取 ChannelSupervisor 的缓存状态；load() 不探测、不执行命令。
                ChannelSupervisor supervisor = ChannelRuntime.load(app);
                for (ChannelSupervisor.Channel c : ChannelSupervisor.Channel.values()) {
                    if (c == ChannelSupervisor.Channel.NONE) continue;
                    f.channelStatus.put(c.name(), supervisor.status(c).name());
                    String d = supervisor.detail(c);
                    if (d != null && d.length() > 0) {
                        f.channelDetail.put(c.name(),
                                d.length() > 160 ? d.substring(0, 160) + "…" : d);
                    }
                }
            } catch (Throwable ignored) {
                // 保持缺省：Dry-Run 会把这些通道当作 UNKNOWN/WAIT。
            }
        }

        try {
            File dir = new File("/data/adb/modules");
            File[] children = dir.listFiles();
            if (children == null) {
                f.modulesReadable = false;
            } else {
                f.modulesReadable = true;
                for (File child : children) {
                    try {
                        if (child != null && child.isDirectory()) f.modules.add(child.getName());
                    } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable t) {
            f.modulesReadable = false;
        }

        if (route != null) {
            for (PersistRoute.Precondition p : route.preconditions) {
                if (!"FILE_EXISTS".equals(p.type)) continue;
                try {
                    if (new File(p.arg).exists()) f.fileExists.add(p.arg);
                } catch (Throwable ignored) {}
            }
        }
        return f;
    }

    /** 读取 /proc/sys/kernel/random/boot_id；失败或格式不像 UUID 时返回空串。 */
    private static String readBootId() {
        FileInputStream in = null;
        try {
            File file = new File("/proc/sys/kernel/random/boot_id");
            if (!file.isFile()) return "";
            in = new FileInputStream(file);
            byte[] buf = new byte[128];
            int n = in.read(buf);
            if (n <= 0) return "";
            String s = new String(buf, 0, n, "US-ASCII").trim();
            int nl = s.indexOf('\n');
            if (nl >= 0) s = s.substring(0, nl).trim();
            // boot_id 一般是不带连字符的 32 位 hex 或 8-4-4-4-12 UUID。
            String compact = s.replace("-", "");
            if (compact.length() < 8 || compact.length() > 64) return "";
            for (int i = 0; i < compact.length(); i++) {
                if (Character.digit(compact.charAt(i), 16) < 0) return "";
            }
            return s;
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    /**
     * KMI 形如 {@code android14-6.1}：优先使用内核 release 里的
     * {@code -androidN-} 标记；没有时用 Android 版本号 + 内核主次版本推导。
     * 两者都拿不到时返回空串（Dry-Run 标 WAIT）。
     */
    static String deriveKmi(String kernelRelease, String androidRelease) {
        String release = safe(kernelRelease);
        if (release.length() == 0) return "";
        Matcher mm = KERNEL_MAJOR_MINOR.matcher(release);
        if (!mm.find()) return "";
        String majorMinor = mm.group(1) + "." + mm.group(2);
        Matcher tag = KERNEL_ANDROID_TAG.matcher(release);
        if (tag.find()) {
            return "android" + tag.group(1) + "-" + majorMinor;
        }
        String rel = safe(androidRelease);
        Matcher major = LEADING_DIGITS.matcher(rel);
        if (major.find()) {
            return "android" + major.group(1) + "-" + majorMinor;
        }
        return "";
    }

    /** 反射读取系统属性；失败返回空串（调用方按未知处理）。 */
    private static String prop(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getMethod("get", String.class, String.class);
            Object v = get.invoke(null, key, "");
            return v == null ? "" : String.valueOf(v).trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String firstNonEmpty(String... values) {
        if (values != null) {
            for (String v : values) {
                if (v != null && v.trim().length() > 0) return v.trim();
            }
        }
        return "";
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }
}
