package com.dsh.perf.root;

import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 隔离面只读自检：只读取本机文件、属性、SELinux 模式、包名与调试开关，逐项给出证据。
 *
 * <p>它只帮助机主识别“本机有哪些可被本地检测到的暴露面”，本类自身不执行隐藏、
 * 不修改挂载命名空间、属性、SELinux 或系统设置。v0.30 的会话级临时伪装/隐藏是
 * 独立功能，默认关闭、需滑动确认并自动恢复；不要把本页当作那种能力。
 * Shizuku、USB 调试等调试开关本身不等于恶意，只按暴露面提示。权限不足的项目
 * 明确标为“不可读”，不会假装检查成功。</p>
 */
final class IsolationAudit {
    private IsolationAudit() {}

    static final String DISCLAIMER_ZH =
            "本页只读展示暴露面，不提供规避检测功能；v0.30 的会话级临时属性/隔离挂载在“会话伪装”功能中单独操作，需滑动确认并自动恢复。";
    static final String DISCLAIMER_EN =
            "This read-only page has no detection-evasion capability. v0.30 temporary properties/private mounts live in the separate Session spoof feature with slide confirmation and automatic restore.";

    static final String[] RECOMMENDATIONS_ZH = {
            "本页只读展示本机暴露面，不提供规避检测功能；临时伪装/隐藏在“会话伪装”独立功能中，需滑动确认并自动恢复。",
            "若这是本应用自己的调试场景，可以保留 Shizuku / USB 调试并理解它会扩大本机暴露面；是否关闭由用户自行在系统设置中决定，本页不执行任何设置修改。",
            "若不需要调试，用户可自行关闭 USB 调试和开发者选项；本页不会代改属性或设置。",
            "root、Magisk、KernelSU、模块目录属于本机状态，这里只读展示。v0.30 的会话级临时隐藏只覆盖私有挂载命名空间/内存属性，不伪装 SELinux 全局策略。"
    };

    static final String[] ROOT_MANAGER_PACKAGES = {
            "com.topjohnwu.magisk",
            "io.github.vvb2060.magisk",
            "me.weishu.kernelsu",
            "com.kingroot.kinguser",
            "com.kingouser.com",
            "eu.chainfire.supersu",
            "com.koushikdutta.superuser",
            "com.noshufou.android.su",
            "com.thirdparty.superuser"
    };

    static final String[] SHIZUKU_PACKAGES = {"moe.shizuku.privileged.api"};

    static final String[] SU_BINARIES = {
            "/system/bin/su", "/system/xbin/su", "/system/sbin/su", "/sbin/su",
            "/su/bin/su", "/su/xbin/su", "/vendor/bin/su", "/data/adb/su"
    };

    static final String[] MAGISK_PATHS = {
            "/data/adb/magisk", "/data/adb/magisk/magisk", "/data/adb/magisk/magisk64",
            "/sbin/.magisk", "/magisk", "/debug_ramdisk/.magisk", "/cache/.disable_magisk"
    };

    static final String[] KERNELSU_PATHS = {
            "/data/adb/ksu", "/data/adb/ksu/bin/ksud", "/data/adb/ksud"
    };

    static final String[] MODULE_PATHS = {
            "/data/adb/modules", "/data/adb/modules_update"
    };

    static final String[] PROP_KEYS = {
            "ro.debuggable",
            "ro.secure",
            "ro.build.version.security_patch",
            "ro.boot.flash.locked",
            "ro.boot.verifiedbootstate",
            "ro.boot.vbmeta.device_state"
    };

    enum Severity { INFO, WARN, HIGH }

    /** 每条发现都固定 readOnly=true；结构上不提供修改或隐藏的字段。 */
    static final class Finding {
        final String id;
        final String title;
        final String titleZh;
        final String detail;
        final String detailEn;
        final Severity severity;
        final String evidence;
        final boolean readOnly = true;

        Finding(String id, String title, String titleZh, String detail, String detailEn,
                Severity severity, String evidence) {
            this.id = id == null ? "" : id;
            this.title = title == null ? "" : title;
            this.titleZh = titleZh == null ? "" : titleZh;
            this.detail = detail == null ? "" : detail;
            this.detailEn = detailEn == null ? "" : detailEn;
            this.severity = severity == null ? Severity.INFO : severity;
            this.evidence = evidence == null ? "" : evidence;
        }

        String summaryZh() {
            return "[" + severity + "] " + titleZh + "：" + detail + "（证据：" + evidence + "）";
        }

        String summaryEn() {
            return "[" + severity + "] " + title + ": " + detailEn + " (evidence: " + evidence + ")";
        }
    }

    static final class AuditReport {
        final List<Finding> findings;
        final String packageName;
        final boolean readOnly = true;

        AuditReport(List<Finding> findings, String packageName) {
            List<Finding> copy = new ArrayList<>();
            if (findings != null) for (Finding f : findings) if (f != null) copy.add(f);
            this.findings = Collections.unmodifiableList(copy);
            this.packageName = packageName == null ? "" : packageName;
        }

        Finding find(String id) {
            for (Finding f : findings) if (f.id.equals(id)) return f;
            return null;
        }

        boolean hasWarnings() {
            for (Finding f : findings) if (f.severity != Severity.INFO) return true;
            return false;
        }

        String summaryZh() {
            int high = 0, warn = 0, info = 0;
            StringBuilder titles = new StringBuilder();
            for (Finding f : findings) {
                if (f.severity == Severity.HIGH) high++;
                else if (f.severity == Severity.WARN) warn++;
                else info++;
                if (f.severity != Severity.INFO) {
                    if (titles.length() > 0) titles.append("、");
                    titles.append(f.titleZh);
                }
            }
            StringBuilder sb = new StringBuilder();
            sb.append("只读自检：共 ").append(findings.size()).append(" 项（HIGH ").append(high)
                    .append(" / WARN ").append(warn).append(" / INFO ").append(info).append("）");
            if (packageName.length() > 0) sb.append("；本应用包名 ").append(packageName);
            if (titles.length() > 0) sb.append("。需关注：").append(titles);
            sb.append("。\n").append(DISCLAIMER_ZH);
            return sb.toString();
        }

        String summaryEn() {
            int high = 0, warn = 0, info = 0;
            for (Finding f : findings) {
                if (f.severity == Severity.HIGH) high++;
                else if (f.severity == Severity.WARN) warn++;
                else info++;
            }
            return "Read-only self-audit: " + findings.size() + " findings (HIGH " + high
                    + " / WARN " + warn + " / INFO " + info + "). " + DISCLAIMER_EN;
        }
    }

    static String[] recommendationsZh() {
        return RECOMMENDATIONS_ZH.clone();
    }

    // ------------------------------------------------------------------ 路径匹配

    private static String normalize(String path) {
        return path == null ? "" : path.trim();
    }

    static boolean isSuPath(String path) {
        String p = normalize(path);
        if (p.length() == 0) return false;
        for (String s : SU_BINARIES) if (p.equals(s)) return true;
        return p.matches("^/(?:system|sbin|su|vendor|data/adb)/(?:.*/)?su$");
    }

    static boolean isMagiskPath(String path) {
        String p = normalize(path);
        if (p.length() == 0) return false;
        for (String s : MAGISK_PATHS) if (p.equals(s) || p.startsWith(s + "/")) return true;
        return p.matches("^/(?:system|sbin|vendor)/(?:.*/)?magisk(?:32|64)?$");
    }

    static boolean isKernelSuPath(String path) {
        String p = normalize(path);
        if (p.length() == 0) return false;
        for (String s : KERNELSU_PATHS) if (p.equals(s) || p.startsWith(s + "/")) return true;
        return p.matches("^/(?:system|sbin|vendor)/(?:.*/)?ksud$");
    }

    static boolean isModulePath(String path) {
        String p = normalize(path);
        if (p.length() == 0) return false;
        for (String s : MODULE_PATHS) if (p.equals(s) || p.startsWith(s + "/")) return true;
        return false;
    }

    /** 只对“已存在路径集合”做纯匹配，不访问文件系统。 */
    static List<Finding> fileFindings(Set<String> existingPaths) {
        List<Finding> out = new ArrayList<>();
        Set<String> paths = new LinkedHashSet<>();
        if (existingPaths != null) {
            for (String p : existingPaths) if (p != null && p.trim().length() > 0) paths.add(normalize(p));
        }
        List<String> suHits = new ArrayList<>();
        List<String> magiskHits = new ArrayList<>();
        List<String> ksuHits = new ArrayList<>();
        List<String> moduleHits = new ArrayList<>();
        for (String p : paths) {
            if (isSuPath(p)) suHits.add(p);
            if (isMagiskPath(p)) magiskHits.add(p);
            if (isKernelSuPath(p)) ksuHits.add(p);
            if (isModulePath(p)) moduleHits.add(p);
        }
        out.add(hitOrMiss("SU_PATH", "su binary paths", "su 二进制路径", suHits, joinArr(SU_BINARIES, ","),
                "发现可被本地检测到的 su 二进制：", "属于 root 暴露面，本身不代表恶意。",
                "未在可检查的常见 su 路径中发现 su 二进制；应用无权限或存在隐藏机制时可能看不到，未发现不代表不存在。",
                "checked=") );
        out.add(hitOrMiss("MAGISK_PATH", "Magisk paths", "Magisk 目录或二进制痕迹", magiskHits, joinArr(MAGISK_PATHS, ","),
                "发现 Magisk 相关目录或二进制：", "属于本机 root 暴露面，本身不代表恶意。",
                "未在可检查的路径中发现 Magisk 目录或二进制；应用可能因权限看不到 /data/adb，未发现不代表不存在。",
                "checked="));
        out.add(hitOrMiss("KERNELSU_PATH", "KernelSU paths", "KernelSU 目录或二进制痕迹", ksuHits, joinArr(KERNELSU_PATHS, ","),
                "发现 KernelSU 相关目录或二进制：", "属于本机 root 暴露面，本身不代表恶意。",
                "未在可检查的路径中发现 KernelSU 目录或二进制；应用可能因权限看不到 /data/adb，未发现不代表不存在。",
                "checked="));
        out.add(hitOrMiss("MODULE_PATH", "Module directories", "模块目录痕迹", moduleHits, joinArr(MODULE_PATHS, ","),
                "发现模块目录痕迹：", "可能有 Magisk/KernelSU 模块被加载，本身不代表恶意。",
                "未在可检查的路径中发现模块目录；应用可能因权限看不到 /data/adb，未发现不代表不存在。",
                "checked="));
        return out;
    }

    private static Finding hitOrMiss(String id, String title, String titleZh, List<String> hits,
                                     String checkedPaths, String hitPrefix, String hitTail,
                                     String missDetail, String evidencePrefix) {
        if (!hits.isEmpty()) {
            String ev = join(hits, ", ");
            return new Finding(id, title, titleZh,
                    hitPrefix + ev + "；" + hitTail,
                    hitPrefix + ev + "; this is local exposure evidence, not proof of malicious behavior.",
                    Severity.WARN, ev);
        }
        return new Finding(id, title, titleZh, missDetail,
                "Not found in the checked paths; unreadable/hidden locations may still contain it.",
                Severity.INFO, evidencePrefix + checkedPaths);
    }

    // ------------------------------------------------------------------ mountinfo 解析

    static final class MountEntry {
        final String mountPoint;
        final String root;
        final String fsType;
        final String source;
        final String options;
        final String optionalFields;
        final String superOptions;
        final String raw;

        MountEntry(String mountPoint, String root, String fsType, String source, String options,
                   String optionalFields, String superOptions, String raw) {
            this.mountPoint = mountPoint == null ? "" : mountPoint;
            this.root = root == null ? "" : root;
            this.fsType = fsType == null ? "" : fsType;
            this.source = source == null ? "" : source;
            this.options = options == null ? "" : options;
            this.optionalFields = optionalFields == null ? "" : optionalFields;
            this.superOptions = superOptions == null ? "" : superOptions;
            this.raw = raw == null ? "" : raw;
        }
    }

    static List<MountEntry> parseMountInfo(String text) {
        List<MountEntry> out = new ArrayList<>();
        if (text == null) return out;
        String[] lines = text.split("\\r?\\n");
        for (String rawLine : lines) {
            String line = rawLine == null ? "" : rawLine.trim();
            if (line.length() == 0) continue;
            String[] f = line.split("\\s+");
            if (f.length < 10) continue;
            int sep = -1;
            for (int i = 6; i < f.length; i++) {
                if ("-".equals(f[i])) {
                    sep = i;
                    break;
                }
            }
            if (sep < 0 || sep + 2 >= f.length) continue;
            String optional = joinRange(f, 6, sep);
            String superOpts = sep + 3 < f.length ? joinRange(f, sep + 3, f.length) : "";
            out.add(new MountEntry(decode(f[4]), decode(f[3]), f[sep + 1], decode(f[sep + 2]),
                    f[5], optional, superOpts, line));
        }
        return out;
    }

    private static String decode(String s) {
        if (s == null) return "";
        return s.replace("\\040", " ")
                .replace("\\011", "\t")
                .replace("\\012", "\n")
                .replace("\\134", "\\");
    }

    private static String joinRange(String[] a, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to && i < a.length; i++) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(a[i]);
        }
        return sb.toString();
    }

    /**
     * 只标记能指向 Magisk/KernelSU/模块挂载的 overlay 或私有挂载点；
     * 普通系统 overlay（无 magisk/ksu/data/adb 痕迹）不误报。
     */
    static List<Finding> mountFindings(List<MountEntry> mounts) {
        List<String> magisk = new ArrayList<>();
        List<String> ksu = new ArrayList<>();
        List<String> moduleOverlay = new ArrayList<>();
        int total = mounts == null ? 0 : mounts.size();
        if (mounts != null) {
            for (MountEntry m : mounts) {
                if (m == null) continue;
                String hay = (m.mountPoint + " " + m.root + " " + m.fsType + " " + m.source + " "
                        + m.options + " " + m.superOptions).toLowerCase(Locale.ROOT);
                boolean overlay = "overlay".equalsIgnoreCase(m.fsType);
                boolean magiskHit = hay.contains("magisk");
                boolean ksuHit = hay.contains("ksu");
                boolean moduleHit = overlay
                        && (hay.contains("/data/adb/modules") || hay.contains("/data/adb/modules_update"));
                boolean overlayData = overlay
                        && (hay.contains("/data/adb/") || hay.contains("/data/adb"));
                if (magiskHit) addUnique(magisk, m.raw);
                if (ksuHit) addUnique(ksu, m.raw);
                if (moduleHit || (overlayData && !magiskHit && !ksuHit)) addUnique(moduleOverlay, m.raw);
            }
        }
        List<Finding> out = new ArrayList<>();
        out.add(mountFound("MOUNT_MAGISK", "Magisk mount entries", "Magisk 挂载项", magisk, total,
                "在 /proc/self/mountinfo 中发现 Magisk 相关挂载项：",
                "未在 /proc/self/mountinfo 中发现 Magisk 相关挂载项。"));
        out.add(mountFound("MOUNT_KERNELSU", "KernelSU mount entries", "KernelSU 挂载项", ksu, total,
                "在 /proc/self/mountinfo 中发现 KernelSU 相关挂载项：",
                "未在 /proc/self/mountinfo 中发现 KernelSU 相关挂载项。"));
        out.add(mountFound("MOUNT_MODULE_OVERLAY", "Module overlay entries", "overlay 模块挂载异常项", moduleOverlay, total,
                "在 /proc/self/mountinfo 中发现引用 /data/adb 或模块目录的 overlay 挂载项：",
                "未在 /proc/self/mountinfo 中发现引用 /data/adb 或模块目录的 overlay 异常项。"));
        return out;
    }

    private static void addUnique(List<String> list, String s) {
        if (s != null && s.length() > 0 && !list.contains(s)) list.add(s);
    }

    private static Finding mountFound(String id, String title, String titleZh, List<String> hits,
                                      int total, String hitPrefix, String missDetail) {
        if (!hits.isEmpty()) {
            String ev = join(hits, " || ");
            if (ev.length() > 600) ev = ev.substring(0, 600) + "…";
            return new Finding(id, title, titleZh,
                    hitPrefix + ev + "；这属于本机挂载暴露面，不代表恶意。",
                    "Found suspicious mount entry: " + ev,
                    Severity.WARN, ev);
        }
        return new Finding(id, title, titleZh, missDetail,
                "No such mount entry found in /proc/self/mountinfo.",
                Severity.INFO, "mountinfo entries=" + total);
    }

    // ------------------------------------------------------------------ 属性 / SELinux / 调试开关 / 包名

    private static String prop(Map<String, String> props, String key) {
        if (props == null) return null;
        String v = props.get(key);
        if (v == null) return null;
        v = v.trim();
        return v.length() == 0 ? null : v;
    }

    static List<Finding> auditProperties(Map<String, String> props) {
        List<Finding> out = new ArrayList<>();

        String deb = prop(props, "ro.debuggable");
        if ("1".equals(deb)) {
            out.add(new Finding("PROP_DEBUGGABLE", "ro.debuggable=1", "ro.debuggable=1（可调试构建）",
                    "系统报告为可调试构建，可能开放更多调试通道，暴露面较大；这是构建属性，本身不等于恶意。",
                    "System reports a debuggable build; larger exposure, not proof of malicious behavior.",
                    Severity.WARN, "ro.debuggable=1"));
        } else if ("0".equals(deb)) {
            out.add(new Finding("PROP_DEBUGGABLE", "ro.debuggable=0", "ro.debuggable=0（正常）",
                    "未开启系统级可调试标记。", "ro.debuggable is 0.", Severity.INFO, "ro.debuggable=0"));
        } else {
            out.add(new Finding("PROP_DEBUGGABLE", "ro.debuggable unreadable", "ro.debuggable 不可读",
                    "ro.debuggable 未读取到（未设置或不可读），无法据此判断构建类型。",
                    "ro.debuggable was not read (unset or unreadable).", Severity.INFO,
                    "ro.debuggable=不可读"));
        }

        String secure = prop(props, "ro.secure");
        if ("0".equals(secure)) {
            out.add(new Finding("PROP_SECURE", "ro.secure=0", "ro.secure=0（常规保护关闭）",
                    "ro.secure=0：adbd 等可能以 root 运行，暴露面较大；本身不等于恶意。",
                    "ro.secure=0; adbd may run as root; larger exposure, not proof of malicious behavior.",
                    Severity.WARN, "ro.secure=0"));
        } else if ("1".equals(secure)) {
            out.add(new Finding("PROP_SECURE", "ro.secure=1", "ro.secure=1（常规安全设置）",
                    "adbd 等按常规安全设置运行。", "ro.secure is 1.", Severity.INFO, "ro.secure=1"));
        } else {
            out.add(new Finding("PROP_SECURE", "ro.secure unreadable", "ro.secure 不可读",
                    "ro.secure 未读取到（未设置或不可读）。", "ro.secure was not read.",
                    Severity.INFO, "ro.secure=不可读"));
        }

        String patch = prop(props, "ro.build.version.security_patch");
        if (patch == null) {
            out.add(new Finding("PROP_SECURITY_PATCH", "Security patch unreadable", "安全补丁级别不可读/缺失",
                    "ro.build.version.security_patch 未读取到或为空（不可读或未设置），无法判断系统补丁状态。",
                    "Security patch level is unreadable or missing.",
                    Severity.WARN, "ro.build.version.security_patch=不可读"));
        } else {
            out.add(new Finding("PROP_SECURITY_PATCH", "Security patch " + patch, "安全补丁级别",
                    "安全补丁级别为 " + patch + "（只读展示，未判断是否落后）。",
                    "Security patch level is " + patch + " (read-only, not compared to a reference date).",
                    Severity.INFO, "ro.build.version.security_patch=" + patch));
        }

        String locked = prop(props, "ro.boot.flash.locked");
        if ("0".equals(locked)) {
            out.add(new Finding("PROP_BOOT_LOCKED", "Bootloader unlocked", "Bootloader 锁状态：已解锁",
                    "ro.boot.flash.locked=0：Bootloader 处于解锁状态，可刷写分区；这是本机状态，本身不等于恶意。",
                    "Bootloader is unlocked; this is a device state, not proof of malicious behavior.",
                    Severity.WARN, "ro.boot.flash.locked=0"));
        } else if ("1".equals(locked)) {
            out.add(new Finding("PROP_BOOT_LOCKED", "Bootloader locked", "Bootloader 锁状态：锁定",
                    "ro.boot.flash.locked=1：Bootloader 锁定。", "Bootloader is locked.",
                    Severity.INFO, "ro.boot.flash.locked=1"));
        } else {
            out.add(new Finding("PROP_BOOT_LOCKED", "Boot lock unreadable", "Bootloader 锁状态不可读",
                    "ro.boot.flash.locked 未读取到（未设置或不可读）。", "ro.boot.flash.locked was not read.",
                    Severity.INFO, "ro.boot.flash.locked=不可读"));
        }

        String vb = prop(props, "ro.boot.verifiedbootstate");
        if ("green".equalsIgnoreCase(vb)) {
            out.add(new Finding("PROP_VERIFIED_BOOT", "Verified boot green", "verified boot：green",
                    "verified boot 状态 green（已校验通过）。", "verified boot state is green.",
                    Severity.INFO, "ro.boot.verifiedbootstate=green"));
        } else if ("orange".equalsIgnoreCase(vb)) {
            out.add(new Finding("PROP_VERIFIED_BOOT", "Verified boot orange", "verified boot：orange（已解锁/自定义签名）",
                    "verified boot 状态 orange：Bootloader 已解锁或使用自定义签名，校验链不完整；这是本机状态，本身不等于恶意。",
                    "verified boot state is orange; boot chain is not fully verified.",
                    Severity.WARN, "ro.boot.verifiedbootstate=orange"));
        } else if ("yellow".equalsIgnoreCase(vb)) {
            out.add(new Finding("PROP_VERIFIED_BOOT", "Verified boot yellow", "verified boot：yellow（自定义密钥）",
                    "verified boot 状态 yellow：使用自定义密钥，未校验官方签名。",
                    "verified boot state is yellow; custom key, official signature not verified.",
                    Severity.WARN, "ro.boot.verifiedbootstate=yellow"));
        } else if ("red".equalsIgnoreCase(vb)) {
            out.add(new Finding("PROP_VERIFIED_BOOT", "Verified boot red", "verified boot：red（校验失败）",
                    "verified boot 状态 red：校验失败或镜像损坏。",
                    "verified boot state is red; verification failed or image is corrupt.",
                    Severity.WARN, "ro.boot.verifiedbootstate=red"));
        } else {
            out.add(new Finding("PROP_VERIFIED_BOOT", "Verified boot unreadable", "verified boot 状态不可读",
                    "ro.boot.verifiedbootstate 未读取到（未设置或不可读）。",
                    "ro.boot.verifiedbootstate was not read.", Severity.INFO,
                    "ro.boot.verifiedbootstate=不可读"));
        }

        String vbmeta = prop(props, "ro.boot.vbmeta.device_state");
        if ("unlocked".equalsIgnoreCase(vbmeta)) {
            out.add(new Finding("PROP_VBMETA_STATE", "vbmeta unlocked", "vbmeta 设备状态：已解锁",
                    "ro.boot.vbmeta.device_state=unlocked：vbmeta 设备状态为已解锁。",
                    "vbmeta device state is unlocked.", Severity.WARN,
                    "ro.boot.vbmeta.device_state=unlocked"));
        } else if ("locked".equalsIgnoreCase(vbmeta)) {
            out.add(new Finding("PROP_VBMETA_STATE", "vbmeta locked", "vbmeta 设备状态：锁定",
                    "ro.boot.vbmeta.device_state=locked：vbmeta 设备状态为锁定。",
                    "vbmeta device state is locked.", Severity.INFO,
                    "ro.boot.vbmeta.device_state=locked"));
        } else {
            out.add(new Finding("PROP_VBMETA_STATE", "vbmeta unreadable", "vbmeta 设备状态不可读",
                    "ro.boot.vbmeta.device_state 未读取到（未设置或不可读）。",
                    "ro.boot.vbmeta.device_state was not read.", Severity.INFO,
                    "ro.boot.vbmeta.device_state=不可读"));
        }

        return out;
    }

    static Finding selinuxFinding(String raw) {
        String s = raw == null ? "" : raw.trim();
        String low = s.toLowerCase(Locale.ROOT);
        boolean enforcing = "1".equals(s) || low.contains("enforc") || s.contains("强制");
        boolean permissive = "0".equals(s) || low.contains("permiss") || s.contains("宽容");
        if (enforcing) {
            return new Finding("SELINUX_MODE", "SELinux enforcing", "SELinux 当前模式：强制",
                    "SELinux 当前为强制模式 (Enforcing)，内核访问控制生效。",
                    "SELinux is enforcing.", Severity.INFO, "enforce=" + s);
        }
        if (permissive) {
            return new Finding("SELINUX_MODE", "SELinux permissive", "SELinux 当前模式：宽容",
                    "SELinux 当前为宽容模式 (Permissive)：拒绝会被记录但不阻止，会降低系统防护；这属于本机状态，本身不等于恶意。",
                    "SELinux is permissive; denials are logged but not enforced. This is a device state, not proof of malicious behavior.",
                    Severity.WARN, "enforce=" + s);
        }
        return new Finding("SELINUX_MODE", "SELinux mode unreadable", "SELinux 当前模式不可读/未知",
                "SELinux 当前模式不可读或未知（权限不足、文件不存在或属性未设置）。",
                "SELinux mode is unreadable or unknown.", Severity.INFO,
                "enforce=不可读");
    }

    static List<Finding> debugSwitchFindings(int adbEnabled, int developmentEnabled) {
        List<Finding> out = new ArrayList<>();
        out.add(debugSwitch("ADB_ENABLED", "USB debugging (ADB)", "USB 调试 (ADB)", adbEnabled,
                "USB 调试开启后可通过 ADB / Shizuku 等通道调试或提权，常见于本应用自己的调试场景；本身不等于恶意，但会扩大本机暴露面。",
                "USB debugging is enabled; common in development and Shizuku scenarios; not inherently malicious, but increases local exposure."));
        out.add(debugSwitch("DEVELOPMENT_SETTINGS", "Developer options", "开发者选项", developmentEnabled,
                "开发者选项开启后提供更多调试能力，常见于开发场景；本身不等于恶意，但会扩大本机暴露面。",
                "Developer options are enabled; common in development scenarios; not inherently malicious, but increases local exposure."));
        return out;
    }

    private static Finding debugSwitch(String id, String title, String titleZh, int value,
                                       String onDetail, String onDetailEn) {
        if (value == 1) {
            return new Finding(id, title + " enabled", titleZh + "：已开启", onDetail, onDetailEn,
                    Severity.INFO, id.toLowerCase(Locale.ROOT) + "=1");
        }
        if (value == 0) {
            return new Finding(id, title + " disabled", titleZh + "：未开启",
                    titleZh + "当前未开启。", title + " is disabled.",
                    Severity.INFO, id.toLowerCase(Locale.ROOT) + "=0");
        }
        return new Finding(id, title + " unreadable", titleZh + "不可读",
                titleZh + "状态不可读（权限不足或设置项不存在），无法据此判断；不等于恶意。",
                title + " state is unreadable.", Severity.INFO,
                id.toLowerCase(Locale.ROOT) + "=不可读");
    }

    static List<Finding> packageFindings(Set<String> installedPackages, String currentPackage) {
        List<Finding> out = new ArrayList<>();
        Set<String> installed = new LinkedHashSet<>();
        if (installedPackages != null) {
            for (String p : installedPackages) if (p != null && p.trim().length() > 0) installed.add(p.trim());
        }
        String current = currentPackage == null ? "" : currentPackage.trim();
        if (current.length() > 0) {
            out.add(new Finding("CURRENT_APP", "Current application package", "本应用包名",
                    "本应用包名为 " + current + "；自检只读取本机包名，不向其他应用隐藏或改名。",
                    "Current application package is " + current + "; this audit never hides or renames packages.",
                    Severity.INFO, "package=" + current));
        }
        int rootFound = 0;
        for (String pkg : ROOT_MANAGER_PACKAGES) {
            if (!installed.contains(pkg)) continue;
            rootFound++;
            out.add(new Finding("PACKAGE_ROOT_MANAGER", "Root manager package", "常见 Root 管理器包名",
                    "检测到常见 Root 管理器包名：" + pkg + "；仅基于本地包名检查，改名或系统包可见性限制可能使其不可见，本身不等于恶意。",
                    "Common root manager package detected: " + pkg + "; package-name check only, not proof of malicious behavior.",
                    Severity.WARN, "package=" + pkg));
        }
        if (rootFound == 0) {
            out.add(new Finding("PACKAGE_ROOT_MANAGER", "No root manager package found", "常见 Root 管理器包名",
                    "未在常见 Root 管理器包名中发现已安装项；受系统包可见性限制或改名影响，未发现不代表不存在。",
                    "No common root manager package found; package visibility limits or renaming may hide it.",
                    Severity.INFO, "checked=" + ROOT_MANAGER_PACKAGES.length + " packages"));
        }
        int shizukuFound = 0;
        for (String pkg : SHIZUKU_PACKAGES) {
            if (!installed.contains(pkg)) continue;
            shizukuFound++;
            out.add(new Finding("PACKAGE_SHIZUKU", "Shizuku package", "Shizuku 包名",
                    "检测到 Shizuku 包名：" + pkg + "；Shizuku 是受控的特权代理/调试工具，本身不等于恶意，仅提示暴露面。",
                    "Shizuku package detected: " + pkg + "; Shizuku is a privileged debugging proxy, not inherently malicious.",
                    Severity.INFO, "package=" + pkg));
        }
        if (shizukuFound == 0) {
            out.add(new Finding("PACKAGE_SHIZUKU", "No Shizuku package found", "Shizuku 包名",
                    "未发现 Shizuku 包名；受系统包可见性限制影响，未发现不代表不存在。",
                    "No Shizuku package found; package visibility limits may hide it.",
                    Severity.INFO, "checked=" + SHIZUKU_PACKAGES.length + " packages"));
        }
        return out;
    }

    // ------------------------------------------------------------------ 运行时只读采集（Android）

    private static Set<String> existingPaths() {
        Set<String> found = new LinkedHashSet<>();
        addExisting(found, SU_BINARIES);
        addExisting(found, MAGISK_PATHS);
        addExisting(found, KERNELSU_PATHS);
        addExisting(found, MODULE_PATHS);
        return found;
    }

    private static void addExisting(Set<String> found, String[] paths) {
        for (String p : paths) {
            try {
                if (new File(p).exists()) found.add(p);
            } catch (Throwable ignored) {}
        }
    }

    private static String readText(String path, int max) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0 && out.size() < max) {
                out.write(buf, 0, Math.min(n, max - out.size()));
            }
            return new String(out.toByteArray(), "UTF-8");
        } catch (Throwable e) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    /** 只运行 getprop 读取属性；返回 null 表示不可读。 */
    private static String readProp(String key) {
        Process p = null;
        try {
            p = new ProcessBuilder("/system/bin/getprop", key).redirectErrorStream(true).start();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
            String line = r.readLine();
            r.close();
            int code = p.waitFor();
            if (code != 0) return null;
            return line == null ? "" : line.trim();
        } catch (Throwable e) {
            return null;
        } finally {
            if (p != null) try { p.destroy(); } catch (Throwable ignored) {}
        }
    }

    private static String runReadOnly(String[] cmd) {
        Process p = null;
        try {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
            String line = r.readLine();
            r.close();
            int code = p.waitFor();
            if (code != 0) return null;
            return line == null ? "" : line.trim();
        } catch (Throwable e) {
            return null;
        } finally {
            if (p != null) try { p.destroy(); } catch (Throwable ignored) {}
        }
    }

    private static String readSelinux() {
        String enf = readText("/sys/fs/selinux/enforce", 64);
        if (enf != null && enf.trim().length() > 0) return enf.trim();
        String ge = runReadOnly(new String[]{"/system/bin/getenforce"});
        if (ge != null && ge.trim().length() > 0) return ge.trim();
        String prop = readProp("ro.boot.selinux");
        if (prop != null && prop.trim().length() > 0) return prop.trim();
        return "";
    }

    /**
     * Android 运行时入口：只读文件/属性/包名/Settings.Global；不联网、不写任何设置。
     * 权限不足的项目返回“不可读”对应的 Finding，不会声称检查成功。
     */
    static AuditReport collect(Context context) {
        List<Finding> out = new ArrayList<>();
        String current = "";
        if (context != null) {
            try {
                current = context.getPackageName();
            } catch (Throwable ignored) {}
        }

        out.addAll(fileFindings(existingPaths()));

        String mountText = readText("/proc/self/mountinfo", 2 * 1024 * 1024);
        if (mountText == null) {
            out.add(new Finding("MOUNTINFO_UNREADABLE", "Mount table unreadable",
                    "/proc/self/mountinfo 不可读",
                    "无法读取 /proc/self/mountinfo（权限不足或文件不存在），不能据此判断挂载暴露面。",
                    "Cannot read /proc/self/mountinfo; mount exposure cannot be assessed.",
                    Severity.INFO, "/proc/self/mountinfo=不可读"));
        } else {
            out.addAll(mountFindings(parseMountInfo(mountText)));
        }

        Map<String, String> props = new LinkedHashMap<>();
        List<String> failedProps = new ArrayList<>();
        for (String key : PROP_KEYS) {
            String v = readProp(key);
            if (v == null) failedProps.add(key);
            else props.put(key, v);
        }
        out.addAll(auditProperties(props));
        if (!failedProps.isEmpty()) {
            String ev = join(failedProps, ", ");
            out.add(new Finding("PROPS_UNREADABLE", "Some properties unreadable",
                    "部分系统属性不可读",
                    "以下属性无法经 getprop 读取（权限不足或命令不可用）：" + ev + "；对应结论按未读取到处理。",
                    "getprop failed for: " + ev + "; related findings are treated as unreadable.",
                    Severity.INFO, ev + "=不可读"));
        }

        out.add(selinuxFinding(readSelinux()));

        PackageManager pm = null;
        if (context != null) {
            try {
                pm = context.getPackageManager();
            } catch (Throwable ignored) {}
        }
        if (pm == null) {
            out.add(new Finding("PACKAGE_UNREADABLE", "Package manager unreadable",
                    "包名检查不可读",
                    "无法访问 PackageManager（权限不足或系统不可用），不能判断常见管理器包名。",
                    "PackageManager is unavailable; package exposure cannot be assessed.",
                    Severity.INFO, "PackageManager=不可读"));
        } else {
            Set<String> installed = new LinkedHashSet<>();
            List<String> candidates = new ArrayList<>();
            for (String p : ROOT_MANAGER_PACKAGES) candidates.add(p);
            for (String p : SHIZUKU_PACKAGES) candidates.add(p);
            List<String> failed = new ArrayList<>();
            for (String pkg : candidates) {
                try {
                    pm.getPackageInfo(pkg, 0);
                    installed.add(pkg);
                } catch (PackageManager.NameNotFoundException e) {
                    // 未安装属正常情况；系统包可见性限制也可能走到这里。
                } catch (Throwable t) {
                    failed.add(pkg);
                }
            }
            if (!failed.isEmpty()) {
                String ev = join(failed, ", ");
                out.add(new Finding("PACKAGE_READ_FAILED", "Some package queries failed",
                        "部分包名查询失败",
                        "以下包名查询异常（权限不足或系统限制）：" + ev + "；未发现不代表不存在。",
                        "Package query failed for: " + ev,
                        Severity.INFO, ev + "=不可读"));
            }
            out.addAll(packageFindings(installed, current));
        }

        int adb = -1;
        int development = -1;
        if (context != null) {
            try {
                adb = Settings.Global.getInt(context.getContentResolver(),
                        Settings.Global.ADB_ENABLED, -1);
            } catch (Throwable ignored) {}
            try {
                development = Settings.Global.getInt(context.getContentResolver(),
                        Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, -1);
            } catch (Throwable ignored) {}
        }
        out.addAll(debugSwitchFindings(adb, development));

        return new AuditReport(out, current);
    }


    private static String joinArr(String[] items, String sep) {
        StringBuilder sb = new StringBuilder();
        if (items != null) {
            for (String s : items) {
                if (s == null || s.length() == 0) continue;
                if (sb.length() > 0) sb.append(sep);
                sb.append(s);
            }
        }
        return sb.toString();
    }

    private static String join(List<String> items, String sep) {
        StringBuilder sb = new StringBuilder();
        if (items != null) {
            for (String s : items) {
                if (s == null || s.length() == 0) continue;
                if (sb.length() > 0) sb.append(sep);
                sb.append(s);
            }
        }
        return sb.toString();
    }
}
