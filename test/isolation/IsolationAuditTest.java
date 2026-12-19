package com.dsh.perf.root;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 纯 JVM 测试（不访问设备、不写文件）。
 * 命令：sh test/isolation/run.sh
 */
public final class IsolationAuditTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        testPathMatching();
        testFileFindings();
        testMountInfo();
        testProperties();
        testSelinux();
        testDebugSwitchesAndPackages();
        testFindingsContract();
        testNoWriteOrEvasionApi();
        testSourceHasNoWriteOrNetworkApi();
        System.out.println("IsolationAuditTest OK (" + checks + " checks)");
    }

    private static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError(msg);
    }

    private static void testPathMatching() {
        check(IsolationAudit.isSuPath("/system/bin/su"), "system/bin/su");
        check(IsolationAudit.isSuPath("/system/xbin/su"), "system/xbin/su");
        check(IsolationAudit.isSuPath("/sbin/su"), "sbin/su");
        check(IsolationAudit.isSuPath("/su/bin/su"), "su/bin/su");
        check(IsolationAudit.isSuPath("/data/adb/modules/x/system/bin/su"), "module su path");
        check(!IsolationAudit.isSuPath("/system/bin/suspend"), "suspend is not su");
        check(!IsolationAudit.isSuPath("/system/bin/busybox"), "busybox is not su");
        check(!IsolationAudit.isSuPath("/data/local/tmp/su"), "unrelated tmp su not matched");
        check(!IsolationAudit.isSuPath(null) && !IsolationAudit.isSuPath(""), "null/empty");

        check(IsolationAudit.isMagiskPath("/data/adb/magisk"), "magisk dir");
        check(IsolationAudit.isMagiskPath("/data/adb/magisk/magisk64"), "magisk binary");
        check(IsolationAudit.isMagiskPath("/sbin/.magisk/mirror"), "magisk mirror");
        check(IsolationAudit.isMagiskPath("/system/bin/magisk"), "magisk in system");
        check(!IsolationAudit.isMagiskPath("/data/adb/modules/foo"), "module dir not magisk path");

        check(IsolationAudit.isKernelSuPath("/data/adb/ksu"), "ksu dir");
        check(IsolationAudit.isKernelSuPath("/data/adb/ksu/bin/ksud"), "ksud");
        check(!IsolationAudit.isKernelSuPath("/data/adb/modules/foo"), "module dir not ksu path");

        check(IsolationAudit.isModulePath("/data/adb/modules"), "modules dir");
        check(IsolationAudit.isModulePath("/data/adb/modules/foo/system"), "module child");
        check(!IsolationAudit.isModulePath("/data/adb/modules_update2"), "prefix boundary");
    }

    private static IsolationAudit.Finding find(List<IsolationAudit.Finding> list, String id) {
        for (IsolationAudit.Finding f : list) if (f.id.equals(id)) return f;
        return null;
    }

    private static void testFileFindings() {
        Set<String> none = new HashSet<>();
        List<IsolationAudit.Finding> clean = IsolationAudit.fileFindings(none);
        check(find(clean, "SU_PATH").severity == IsolationAudit.Severity.INFO, "no su is INFO");
        check(find(clean, "MAGISK_PATH").severity == IsolationAudit.Severity.INFO, "no magisk is INFO");
        check(find(clean, "KERNELSU_PATH").severity == IsolationAudit.Severity.INFO, "no ksu is INFO");
        check(find(clean, "MODULE_PATH").severity == IsolationAudit.Severity.INFO, "no modules is INFO");

        Set<String> hits = new HashSet<>(Arrays.asList(
                "/system/bin/su", "/data/adb/magisk", "/data/adb/ksu", "/data/adb/modules/foo"));
        List<IsolationAudit.Finding> found = IsolationAudit.fileFindings(hits);
        IsolationAudit.Finding su = find(found, "SU_PATH");
        check(su.severity == IsolationAudit.Severity.WARN, "su presence WARN");
        check(su.evidence.contains("/system/bin/su"), "su evidence path");
        check(find(found, "MAGISK_PATH").severity == IsolationAudit.Severity.WARN, "magisk WARN");
        check(find(found, "KERNELSU_PATH").severity == IsolationAudit.Severity.WARN, "ksu WARN");
        check(find(found, "MODULE_PATH").severity == IsolationAudit.Severity.WARN, "module WARN");
        check(find(found, "MODULE_PATH").evidence.contains("/data/adb/modules/foo"), "module evidence");
        for (IsolationAudit.Finding f : found) {
            check(f.readOnly, "file finding readOnly");
            check(f.titleZh != null && f.titleZh.length() > 0, "Chinese title");
            check(f.detail != null && f.detail.length() > 0, "Chinese detail");
            check(f.evidence != null && f.evidence.length() > 0, "evidence present");
        }
    }

    private static void testMountInfo() {
        String mount = "36 35 98:0 / / rw,relatime - ext4 /dev/block/dm-0 ro\n"
                + "70 35 0:5 / /system/bin rw,relatime shared:1 - overlay overlay "
                + "rw,lowerdir=/system/bin,upperdir=/data/adb/modules/foo/system/bin\n"
                + "80 35 0:6 / /sbin/.magisk rw,relatime - tmpfs tmpfs rw\n"
                + "90 35 0:7 / /product rw,relatime - overlay overlay "
                + "rw,lowerdir=/product,upperdir=/mnt/expand/foo\n"
                + "malformed line\n";
        List<IsolationAudit.MountEntry> entries = IsolationAudit.parseMountInfo(mount);
        check(entries.size() == 4, "parse 4 valid mountinfo entries, got " + entries.size());
        IsolationAudit.MountEntry first = entries.get(0);
        check("/".equals(first.mountPoint), "mountpoint field");
        check("ext4".equals(first.fsType), "fstype field");
        check("/dev/block/dm-0".equals(first.source), "source field");
        check("rw,relatime".equals(first.options), "options field");
        check(first.raw.length() > 0, "raw preserved");

        List<IsolationAudit.Finding> findings = IsolationAudit.mountFindings(entries);
        IsolationAudit.Finding magisk = find(findings, "MOUNT_MAGISK");
        check(magisk.severity == IsolationAudit.Severity.WARN, "magisk mount WARN");
        check(magisk.evidence.contains("/sbin/.magisk"), "magisk mount evidence");
        IsolationAudit.Finding module = find(findings, "MOUNT_MODULE_OVERLAY");
        check(module.severity == IsolationAudit.Severity.WARN, "module overlay WARN");
        check(module.evidence.contains("/system/bin"), "module overlay evidence");
        check(!module.evidence.contains("/product"), "benign overlay not flagged");
        check(find(findings, "MOUNT_KERNELSU").severity == IsolationAudit.Severity.INFO,
                "no ksu mount in sample");
        for (IsolationAudit.Finding f : findings) check(f.readOnly, "mount finding readOnly");

        String ksuMount = "91 35 0:8 / /vendor rw - overlay overlay "
                + "rw,lowerdir=/vendor,upperdir=/data/adb/ksu/modules/x\n";
        List<IsolationAudit.MountEntry> ksuEntries = IsolationAudit.parseMountInfo(ksuMount);
        List<IsolationAudit.Finding> ksuFindings = IsolationAudit.mountFindings(ksuEntries);
        check(find(ksuFindings, "MOUNT_KERNELSU").severity == IsolationAudit.Severity.WARN,
                "ksu overlay flagged");
        check(find(ksuFindings, "MOUNT_MODULE_OVERLAY").severity == IsolationAudit.Severity.INFO,
                "ksu path not double-counted as module");

        String escaped = "1 2 3:4 /a\\040b /mnt/a\\040b rw - tmpfs tmpfs rw\n";
        List<IsolationAudit.MountEntry> esc = IsolationAudit.parseMountInfo(escaped);
        check(esc.size() == 1 && "/mnt/a b".equals(esc.get(0).mountPoint), "mountinfo octal escape decoded");
        check(IsolationAudit.mountFindings(null).size() == 3, "null mounts still itemised");
        check(IsolationAudit.parseMountInfo(null).isEmpty(), "null mountinfo empty");
    }

    private static Map<String, String> props() {
        Map<String, String> m = new HashMap<>();
        m.put("ro.debuggable", "1");
        m.put("ro.secure", "0");
        m.put("ro.build.version.security_patch", "2024-01-05");
        m.put("ro.boot.flash.locked", "0");
        m.put("ro.boot.verifiedbootstate", "orange");
        m.put("ro.boot.vbmeta.device_state", "unlocked");
        return m;
    }

    private static void testProperties() {
        List<IsolationAudit.Finding> p = IsolationAudit.auditProperties(props());
        check(find(p, "PROP_DEBUGGABLE").severity == IsolationAudit.Severity.WARN, "debuggable=1 WARN");
        check(find(p, "PROP_SECURE").severity == IsolationAudit.Severity.WARN, "secure=0 WARN");
        check(find(p, "PROP_SECURITY_PATCH").severity == IsolationAudit.Severity.INFO, "patch INFO");
        check(find(p, "PROP_BOOT_LOCKED").severity == IsolationAudit.Severity.WARN, "unlocked boot WARN");
        check(find(p, "PROP_VERIFIED_BOOT").severity == IsolationAudit.Severity.WARN, "orange verified boot WARN");
        check(find(p, "PROP_VBMETA_STATE").severity == IsolationAudit.Severity.WARN, "vbmeta unlocked WARN");
        check(find(p, "PROP_VERIFIED_BOOT").evidence.contains("orange"), "verified boot evidence");
        for (IsolationAudit.Finding f : p) check(f.readOnly, "property finding readOnly");

        Map<String, String> good = new HashMap<>();
        good.put("ro.debuggable", "0");
        good.put("ro.secure", "1");
        good.put("ro.build.version.security_patch", "2025-01-01");
        good.put("ro.boot.flash.locked", "1");
        good.put("ro.boot.verifiedbootstate", "green");
        good.put("ro.boot.vbmeta.device_state", "locked");
        List<IsolationAudit.Finding> g = IsolationAudit.auditProperties(good);
        for (IsolationAudit.Finding f : g) {
            check(f.severity == IsolationAudit.Severity.INFO, "healthy property is INFO: " + f.id);
        }

        List<IsolationAudit.Finding> missing = IsolationAudit.auditProperties(Collections.<String, String>emptyMap());
        check(find(missing, "PROP_SECURITY_PATCH").severity == IsolationAudit.Severity.WARN,
                "missing patch WARN/unknown");
        check(find(missing, "PROP_DEBUGGABLE").evidence.contains("不可读"), "missing property says unreadable");
        List<IsolationAudit.Finding> nullProps = IsolationAudit.auditProperties(null);
        check(find(nullProps, "PROP_SECURE").evidence.contains("不可读"), "null props says unreadable");
    }

    private static void testSelinux() {
        check(IsolationAudit.selinuxFinding("1").severity == IsolationAudit.Severity.INFO, "enforce=1 INFO");
        check(IsolationAudit.selinuxFinding("Enforcing").titleZh.contains("强制"), "Enforcing text");
        check(IsolationAudit.selinuxFinding("0").severity == IsolationAudit.Severity.WARN, "permissive WARN");
        check(IsolationAudit.selinuxFinding("Permissive").titleZh.contains("宽容"), "Permissive text");
        check(IsolationAudit.selinuxFinding("").evidence.contains("不可读"), "unknown selinux says unreadable");
        check(IsolationAudit.selinuxFinding(null).severity == IsolationAudit.Severity.INFO, "unknown INFO");
    }

    private static void testDebugSwitchesAndPackages() {
        List<IsolationAudit.Finding> dbg = IsolationAudit.debugSwitchFindings(1, 1);
        for (IsolationAudit.Finding f : dbg) {
            check(f.severity == IsolationAudit.Severity.INFO, "debug switch is not malicious: " + f.id);
            check(f.detail.contains("不等于恶意"), "debug switch wording");
        }
        check(IsolationAudit.debugSwitchFindings(-1, -1).get(0).evidence.contains("不可读"),
                "unknown debug switch says unreadable");

        Set<String> installed = new HashSet<>(Arrays.asList(
                "com.topjohnwu.magisk", "moe.shizuku.privileged.api", "com.example.other"));
        List<IsolationAudit.Finding> pk = IsolationAudit.packageFindings(installed, "com.dsh.perf.root");
        IsolationAudit.Finding rm = find(pk, "PACKAGE_ROOT_MANAGER");
        check(rm != null && rm.severity == IsolationAudit.Severity.WARN, "root manager package WARN");
        check(rm.evidence.contains("com.topjohnwu.magisk"), "root manager evidence");
        IsolationAudit.Finding sh = find(pk, "PACKAGE_SHIZUKU");
        check(sh != null && sh.severity == IsolationAudit.Severity.INFO, "Shizuku is INFO not malicious");
        check(sh.detail.contains("不等于恶意"), "Shizuku wording");
        check(find(pk, "CURRENT_APP").evidence.contains("com.dsh.perf.root"), "current app package");

        List<IsolationAudit.Finding> none = IsolationAudit.packageFindings(
                Collections.<String>emptySet(), "");
        check(find(none, "PACKAGE_ROOT_MANAGER").severity == IsolationAudit.Severity.INFO, "no manager INFO");
        check(find(none, "PACKAGE_SHIZUKU").severity == IsolationAudit.Severity.INFO, "no shizuku INFO");
        check(find(none, "CURRENT_APP") == null, "no current app when unknown");
    }

    private static void testFindingsContract() {
        List<IsolationAudit.Finding> all = new ArrayList<>();
        all.addAll(IsolationAudit.fileFindings(Collections.singleton("/system/bin/su")));
        all.addAll(IsolationAudit.mountFindings(IsolationAudit.parseMountInfo(
                "1 2 3:4 / /sbin/.magisk rw - tmpfs tmpfs rw\n")));
        all.addAll(IsolationAudit.auditProperties(props()));
        all.add(IsolationAudit.selinuxFinding("0"));
        all.addAll(IsolationAudit.packageFindings(
                Collections.singleton("com.topjohnwu.magisk"), "com.dsh.perf.root"));
        all.addAll(IsolationAudit.debugSwitchFindings(1, 1));
        IsolationAudit.AuditReport report = new IsolationAudit.AuditReport(all, "com.dsh.perf.root");
        check(report.readOnly, "report readOnly");
        for (IsolationAudit.Finding f : report.findings) {
            check(f.readOnly, "finding readOnly");
            check(f.title != null && f.title.length() > 0, "English title");
            check(f.titleZh != null && f.titleZh.length() > 0, "Chinese title");
            check(f.detail != null && f.summaryZh().contains("证据"), "summaryZh Chinese + evidence");
            check(f.detailEn != null && f.detailEn.length() > 0, "English detail");
            check(f.severity != null, "severity");
            check(f.evidence != null, "evidence non-null");
        }
        check(report.summaryZh().contains(IsolationAudit.DISCLAIMER_ZH), "summary contains disclaimer");
        check(report.summaryZh().contains("只读自检"), "summary Chinese");
        check(report.summaryEn().contains(IsolationAudit.DISCLAIMER_EN), "summary English");
        check(report.summaryZh().contains("不提供规避检测功能"), "no evasion statement");
        check(IsolationAudit.recommendationsZh().length > 0, "recommendations provided");
        check(IsolationAudit.RECOMMENDATIONS_ZH[0].contains("不提供规避检测功能"), "recommendation disclaimer");
    }

    private static void testNoWriteOrEvasionApi() throws Exception {
        String[] classes = {"com.dsh.perf.root.IsolationAudit", "com.dsh.perf.root.KernelPulse"};
        String[] forbidden = {"write", "hide", "spoof", "bypass", "cloak", "remount", "unmount",
                "delete", "remove", "install", "setprop", "modify", "namespace", "chmod", "rename"};
        for (String cn : classes) {
            Class<?> c = Class.forName(cn);
            for (Method m : c.getDeclaredMethods()) {
                String name = m.getName().toLowerCase(java.util.Locale.ROOT);
                for (String bad : forbidden) {
                    check(!name.contains(bad), "no write/evasion API: " + cn + "." + m.getName());
                }
            }
        }
        // 只读调用的固定命令也不得包含写/杀/隐藏操作。
        for (String cmd : KernelPulse.SOURCE_COMMANDS) {
            String low = cmd.toLowerCase(java.util.Locale.ROOT);
            check(!low.contains("hide") && !low.contains("rename") && !low.contains("rm ")
                    && !low.contains("setprop") && !low.contains("kill "), "read-only command: " + cmd);
        }
        check(IsolationAudit.DISCLAIMER_ZH.contains("不提供规避检测功能"), "audit disclaimer");
        check(IsolationAudit.DISCLAIMER_EN.toLowerCase(java.util.Locale.ROOT).contains("no detection-evasion"),
                "English disclaimer");
    }

    private static void testSourceHasNoWriteOrNetworkApi() {
        String[] paths = {
                "src/com/dsh/perf/root/IsolationAudit.java",
                "src/com/dsh/perf/root/KernelPulse.java"
        };
        String[] tokens = {
                "FileOutputStream", "FileWriter", "RandomAccessFile", "setprop", "setenforce",
                "chmod", "Runtime.getRuntime", "java.net", "http://", "https://", "pm hide",
                "pm disable", "mount -o", "unshare", "setns", "Socket"
        };
        for (String path : paths) {
            File f = new File(path);
            check(f.isFile(), "source file exists: " + path);
            try {
                String src = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                for (String bad : tokens) {
                    check(!src.contains(bad), path + " must not contain write/evasion/network token: " + bad);
                }
            } catch (Exception e) {
                throw new AssertionError("cannot read " + path + ": " + e);
            }
        }
    }
}
