package com.dsh.perf.root;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 本机安全事件日志：只写应用私有目录，输出前脱敏；支持人工查看与诊断包导出。 */
final class SecurityLog {
    private static final String FILE = "security.log";
    private static final long MAX_BYTES = 256 * 1024L;
    private static final Object LOCK = new Object();

    private SecurityLog() {}

    static void add(Context context, String action, String detail) {
        if (context == null) return;
        synchronized (LOCK) {
            FileOutputStream out = null;
            try {
                File dir = context.getFilesDir();
                if (dir == null) return;
                File f = new File(dir, FILE);
                String line = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                        .format(new Date()) + " | " + PrivacyRedact.redact(action == null ? "" : action)
                        + " | " + PrivacyRedact.redact(detail == null ? "" : detail) + "\n";
                if (f.length() + line.length() > MAX_BYTES) {
                    f.delete();
                }
                out = new FileOutputStream(f, true);
                out.write(line.getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (Throwable ignored) {
            } finally {
                if (out != null) try { out.close(); } catch (Throwable ignored) {}
            }
        }
    }

    static String read(Context context) {
        if (context == null) return "";
        synchronized (LOCK) {
            FileInputStream in = null;
            try {
                File dir = context.getFilesDir();
                if (dir == null) return "";
                File f = new File(dir, FILE);
                if (!f.isFile() || f.length() > MAX_BYTES + 8192L) return "";
                in = new FileInputStream(f);
                byte[] b = new byte[(int) f.length()];
                int off = 0, n;
                while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
                return PrivacyRedact.redact(new String(b, 0, off, StandardCharsets.UTF_8));
            } catch (Throwable e) {
                return "";
            } finally {
                if (in != null) try { in.close(); } catch (Throwable ignored) {}
            }
        }
    }
}
