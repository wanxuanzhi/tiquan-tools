package com.dsh.perf.root;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

/** 协议文件（assets/legal）的读取、哈希与版本。 */
final class LegalDocs {
    static final String TERMS_VERSION = "0.1-draft";

    static final String[] FILES = {
            "01-terms.md",
            "02-root-risk.md",
            "03-owner-auth.md",
            "04-permissions.md",
            "05-privacy.md",
            "06-third-party.md",
            "07-automation.md"
    };

    static final String[] TITLES = {
            "用户服务总协议",
            "临时 Root 风险告知与专项授权书",
            "设备所有者授权确认书",
            "设备权限与数据操作授权书",
            "隐私与数据安全政策",
            "第三方开源组件与漏洞方案声明",
            "自动化诊断与人工接管同意书"
    };

    private LegalDocs() {}

    static String read(Context c, int index) {
        return readAsset(c, "legal/" + FILES[index]);
    }

    static String readAsset(Context c, String path) {
        InputStream in = null;
        try {
            in = c.getAssets().open(path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "（协议文件读取失败：" + path + "）";
        } finally {
            if (in != null) {
                try { in.close(); } catch (Exception ignored) {}
            }
        }
    }

    /** 7 份协议文件的整体哈希；文件被替换或改动后，已保存的同意自动失效。 */
    static String hashDocs(Context c) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (String f : FILES) {
                md.update(f.getBytes(StandardCharsets.UTF_8));
                md.update((byte) 0);
                InputStream in = c.getAssets().open("legal/" + f);
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
                in.close();
                md.update((byte) 0);
            }
            return hex(md.digest());
        } catch (Exception e) {
            return "";
        }
    }

    static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return hex(md.digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "";
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }
}
