package com.dsh.perf.root;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

/**
 * 供“开源与构建审计”页展示的只读构建信息。
 *
 * <p>不联网、不申请权限、不把 APK 或证书内容写到应用外。APK 哈希读取安装包路径；
 * 签名证书指纹来自 PackageManager，与静态写死用于校验的官方指纹分开显示。</p>
 */
final class BuildAudit {
    static final class Info {
        final String packageName;
        final String versionName;
        final int versionCode;
        final long apkSize;
        final String apkSha256;
        final String signerSha256;
        final String signerSubject;
        final String installedPath;
        final boolean officialSignature;
        final String error;

        Info(String packageName, String versionName, int versionCode, long apkSize,
             String apkSha256, String signerSha256, String signerSubject,
             String installedPath, boolean officialSignature, String error) {
            this.packageName = packageName == null ? "" : packageName;
            this.versionName = versionName == null ? "" : versionName;
            this.versionCode = versionCode;
            this.apkSize = apkSize;
            this.apkSha256 = apkSha256 == null ? "" : apkSha256;
            this.signerSha256 = signerSha256 == null ? "" : signerSha256;
            this.signerSubject = signerSubject == null ? "" : signerSubject;
            this.installedPath = installedPath == null ? "" : installedPath;
            this.officialSignature = officialSignature;
            this.error = error == null ? "" : error;
        }
    }

    private BuildAudit() {}

    static Info collect(Context context) {
        if (context == null) return new Info("", "", -1, -1L, "", "", "", "", false, "缺少 Context");
        Context app = context.getApplicationContext() == null ? context : context.getApplicationContext();
        String pkg = app.getPackageName();
        String installedPath = "";
        String versionName = "";
        int versionCode = -1;
        long size = -1L;
        String apkHash = "";
        String signer = "";
        String subject = "";
        String error = "";
        try {
            PackageManager pm = app.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(pkg, 0);
            if (pi != null) {
                versionName = pi.versionName == null ? "" : pi.versionName;
                versionCode = pi.versionCode;
                installedPath = pi.applicationInfo == null || pi.applicationInfo.sourceDir == null
                        ? "" : pi.applicationInfo.sourceDir;
            }
        } catch (Throwable t) {
            error = "读取包信息失败：" + t.getClass().getSimpleName();
        }
        try {
            signer = AppIntegrity.signatureSha256(app);
        } catch (Throwable ignored) {}
        try {
            PackageInfo pi = app.getPackageManager().getPackageInfo(
                    pkg, PackageManager.GET_SIGNATURES);
            Signature[] sigs = pi == null ? null : pi.signatures;
            if (sigs != null && sigs.length > 0 && sigs[0] != null) {
                CertificateFactory cf = CertificateFactory.getInstance("X.509");
                InputStream in = null;
                try {
                    in = new java.io.ByteArrayInputStream(sigs[0].toByteArray());
                    java.security.cert.Certificate cert = cf.generateCertificate(in);
                    if (cert instanceof X509Certificate) {
                        subject = ((X509Certificate) cert).getSubjectDN().getName();
                    }
                } finally {
                    if (in != null) try { in.close(); } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {
            subject = "";
        }
        if (installedPath.length() > 0) {
            File file = new File(installedPath);
            try {
                size = file.length();
                apkHash = fileSha256(file);
            } catch (Throwable t) {
                error = append(error, "读取 APK 哈希失败：" + t.getClass().getSimpleName());
            }
        }
        return new Info(pkg, versionName, versionCode, size, apkHash, signer, subject,
                installedPath, AppIntegrity.isOfficial(app), error);
    }

    static String fileSha256(File file) throws Exception {
        if (file == null) throw new IllegalArgumentException("file is null");
        FileInputStream in = new FileInputStream(file);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            return hex(md.digest());
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
    }

    static String formatSize(long bytes) {
        if (bytes < 0L) return "未知";
        if (bytes < 1024L) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KiB", kb);
        return String.format(java.util.Locale.US, "%.2f MiB", kb / 1024.0);
    }

    private static String append(String a, String b) {
        if (a == null || a.length() == 0) return b == null ? "" : b;
        if (b == null || b.length() == 0) return a;
        return a + "；" + b;
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b & 0xFF));
        return sb.toString();
    }
}
