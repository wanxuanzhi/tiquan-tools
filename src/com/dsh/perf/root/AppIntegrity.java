package com.dsh.perf.root;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import java.security.MessageDigest;

/** 官方 APK 签名证书指纹校验；非官方签名时由 UI 禁用危险入口。 */
final class AppIntegrity {
    /** 官方发布证书 SHA-256；该指纹会写入 SECURITY.md 与发布清单。 */
    static final String OFFICIAL_CERT_SHA256 =
            "c5b6f8c22d70a8578a631722466c63b64a70c86f55e55bc367bc56bc54ae8301";
    private static volatile Boolean cached;

    private AppIntegrity() {}

    static boolean isOfficial(Context context) {
        Boolean c = cached;
        if (c != null) return c;
        boolean ok = false;
        try {
            if (context != null) ok = OFFICIAL_CERT_SHA256.equals(signatureSha256(context));
        } catch (Throwable ignored) {}
        cached = ok;
        return ok;
    }

    static String signatureSha256(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES);
            Signature[] sigs = pi == null ? null : pi.signatures;
            if (sigs == null || sigs.length != 1 || sigs[0] == null) return "";
            byte[] d = MessageDigest.getInstance("SHA-256").digest(sigs[0].toByteArray());
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b & 0xFF));
            return sb.toString();
        } catch (Throwable e) {
            return "";
        }
    }

    static String certFingerprintColon() {
        String s = OFFICIAL_CERT_SHA256;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i + 1 < s.length(); i += 2) {
            if (sb.length() > 0) sb.append(':');
            sb.append(s, i, i + 2);
        }
        return sb.toString().toUpperCase(java.util.Locale.ROOT);
    }
}
