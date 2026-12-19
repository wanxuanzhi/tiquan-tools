package com.dsh.perf.root;

import android.content.Context;
import android.os.Build;
import android.system.Os;
import android.system.OsConstants;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.InputStreamReader;

/** 只读的本机指纹；只在用户完成同意门禁之后调用。 */
final class DeviceInfo {
    final String model, brand, device, product, hardware;
    final String androidVersion, sdk, securityPatch, kernel, abis;
    final String soc, selinux, bootLocked, verifiedBoot;
    final String fingerprint;
    final String pageSize, display;

    private DeviceInfo(String model, String brand, String device, String product, String hardware,
                       String androidVersion, String sdk, String securityPatch, String kernel, String abis,
                       String soc, String selinux, String bootLocked, String verifiedBoot, String fingerprint,
                       String pageSize, String display) {
        this.model = model;
        this.brand = brand;
        this.device = device;
        this.product = product;
        this.hardware = hardware;
        this.androidVersion = androidVersion;
        this.sdk = sdk;
        this.securityPatch = securityPatch;
        this.kernel = kernel;
        this.abis = abis;
        this.soc = soc;
        this.selinux = selinux;
        this.bootLocked = bootLocked;
        this.verifiedBoot = verifiedBoot;
        this.fingerprint = fingerprint;
        this.pageSize = pageSize;
        this.display = display;
    }

    static DeviceInfo collect(Context c) {
        String kernel = System.getProperty("os.version", "");
        if (kernel == null || kernel.length() == 0) {
            String proc = readFirstLine("/proc/version");
            kernel = proc.length() > 0 ? proc : "未知";
        }
        String sel = "";
        String enf = readFirstLine("/sys/fs/selinux/enforce");
        if ("1".equals(enf)) sel = "强制 (Enforcing)";
        else if ("0".equals(enf)) sel = "宽容 (Permissive)";
        else {
            String prop = getProp("ro.boot.selinux");
            sel = prop.length() > 0 ? prop : "未知";
        }
        String locked = getProp("ro.boot.flash.locked");
        String boot = getProp("ro.boot.verifiedbootstate");
        String soc = getProp("ro.board.platform");
        if (soc.length() == 0) soc = getProp("ro.soc.model");
        if (soc.length() == 0) soc = Build.HARDWARE == null ? "未知" : Build.HARDWARE;
        String abis = "未知";
        if (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Build.SUPPORTED_ABIS.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append(Build.SUPPORTED_ABIS[i]);
            }
            abis = sb.toString();
        }
        String page = "";
        try {
            page = String.valueOf(Os.sysconf(OsConstants._SC_PAGESIZE));
        } catch (Throwable ignored) {}
        if (page.length() == 0 || "0".equals(page) || "-1".equals(page)) page = "未知";
        return new DeviceInfo(
                nz(Build.MODEL), nz(Build.BRAND), nz(Build.DEVICE), nz(Build.PRODUCT),
                nz(Build.HARDWARE), nz(Build.VERSION.RELEASE), String.valueOf(Build.VERSION.SDK_INT),
                nz(Build.VERSION.SECURITY_PATCH), nz(kernel), abis, nz(soc), nz(sel),
                nz(locked), nz(boot), nz(Build.FINGERPRINT), page, nz(Build.DISPLAY));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** 逐设备授权的键：同型号、同代号、同指纹视为同一台设备。 */
    String deviceKey() {
        return LegalDocs.sha256(model + "|" + device + "|" + product + "|" + fingerprint);
    }

    String lockedText() {
        if ("1".equals(bootLocked)) return "锁定";
        if ("0".equals(bootLocked)) return "已解锁";
        if (bootLocked.length() > 0) return "未知(" + bootLocked + ")";
        return "未知";
    }

    boolean bootloaderUnlocked() {
        if ("0".equals(bootLocked)) return true;
        if ("1".equals(bootLocked)) return false;
        return "orange".equalsIgnoreCase(verifiedBoot);
    }

    String summary() {
        return "品牌/型号：" + brand + " " + model + "\n"
                + "代号/产品：" + device + " / " + product + "\n"
                + "Android：" + androidVersion + "（SDK " + sdk + "）\n"
                + "安全补丁：" + (securityPatch.length() == 0 ? "未知" : securityPatch) + "\n"
                + "内核：" + kernel + "\n"
                + "SoC：" + soc + "　ABI：" + abis + "\n"
                + "页大小：" + pageSize + " B　构建显示：" + display + "\n"
                + "SELinux：" + selinux + "\n"
                + "Bootloader：" + lockedText()
                + (verifiedBoot.length() > 0 ? "（verifiedboot=" + verifiedBoot + "）" : "") + "\n"
                + "系统指纹：" + fingerprint;
    }

    static String getProp(String key) {
        String v = "";
        try {
            Process p = new ProcessBuilder("/system/bin/getprop", key).redirectErrorStream(true).start();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
            v = r.readLine();
            r.close();
            try { p.waitFor(); } catch (Exception ignored) {}
        } catch (Exception ignored) {}
        if (v == null) v = "";
        if (v.trim().length() == 0) {
            try {
                Class<?> c = Class.forName("android.os.SystemProperties");
                Object r = c.getMethod("get", String.class, String.class).invoke(null, key, "");
                if (r instanceof String) v = (String) r;
            } catch (Exception ignored) {}
        }
        return v == null ? "" : v.trim();
    }

    static String readFirstLine(String path) {
        try {
            BufferedReader r = new BufferedReader(new FileReader(path));
            String line = r.readLine();
            r.close();
            return line == null ? "" : line.trim();
        } catch (Exception e) {
            return "";
        }
    }
}
