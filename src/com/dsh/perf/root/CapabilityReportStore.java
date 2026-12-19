package com.dsh.perf.root;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 能力包执行/回滚报告的本机存储：应用私有目录 capability-reports/，只保留最近 20 次。
 * 只写脱敏文本（不含 hosts 原始字节、属性原值、token），供诊断包 capability-report.txt 读取。
 */
final class CapabilityReportStore {
    static final int MAX_REPORTS = 20;
    static final String DIR = "capability-reports";
    private static final int MAX_TOTAL_CHARS = 160000;
    private static final int MAX_ONE_FILE = 48000;

    private CapabilityReportStore() {}

    static void append(Context context, CapabilityReport report) {
        if (context == null || report == null) return;
        try {
            appendTo(new File(context.getFilesDir(), DIR), report, System.currentTimeMillis());
        } catch (Throwable ignored) {}
    }

    static String diagnosticText(Context context) {
        if (context == null) return "尚无能力包执行/回滚报告。\n";
        try {
            return readFrom(new File(context.getFilesDir(), DIR));
        } catch (Throwable e) {
            return "能力包报告读取失败：" + e.getClass().getSimpleName() + "\n";
        }
    }

    /** 纯文件实现，便于 JVM 单测；写入最近一次报告的脱敏文本并按文件名滚动保留。 */
    static void appendTo(File dir, CapabilityReport report, long now) throws Exception {
        if (report == null) return;
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new Exception("无法创建能力包报告目录");
        }
        String op = report.operation.replaceAll("[^A-Za-z0-9._-]", "_");
        if (op.length() > 24) op = op.substring(0, 24);
        if (op.length() == 0) op = "report";
        String name = String.format(Locale.US, "r-%013d-%s.txt", now, op);
        File target = new File(dir, name);
        writeLimited(target, report.toDiagnosticText());
        List<File> files = reports(dir);
        Collections.sort(files, new Comparator<File>() {
            public int compare(File a, File b) {
                return a.getName().compareTo(b.getName());
            }
        });
        while (files.size() > MAX_REPORTS) {
            File old = files.remove(0);
            try { old.delete(); } catch (Throwable ignored) {}
        }
    }

    static String readFrom(File dir) throws Exception {
        if (dir == null || !dir.isDirectory()) return "尚无能力包执行/回滚报告。\n";
        List<File> files = reports(dir);
        Collections.sort(files, new Comparator<File>() {
            public int compare(File a, File b) {
                return b.getName().compareTo(a.getName());
            }
        });
        if (files.isEmpty()) return "尚无能力包执行/回滚报告。\n";
        StringBuilder sb = new StringBuilder();
        sb.append("能力包最近执行/回滚报告（最新在前，最多 ").append(MAX_REPORTS)
                .append(" 条；均为脱敏文本）\n\n");
        for (File f : files) {
            if (sb.length() > MAX_TOTAL_CHARS) break;
            String text = readLimited(f, MAX_ONE_FILE);
            if (text == null || text.length() == 0) continue;
            sb.append("==== ").append(f.getName()).append(" ====\n").append(text).append('\n');
        }
        if (sb.length() > MAX_TOTAL_CHARS) sb.setLength(MAX_TOTAL_CHARS);
        return sb.toString();
    }

    private static List<File> reports(File dir) {
        List<File> out = new ArrayList<File>();
        File[] all;
        try { all = dir.listFiles(); } catch (Throwable e) { all = null; }
        if (all == null) return out;
        for (File f : all) {
            if (f != null && f.isFile() && f.getName().startsWith("r-")
                    && f.getName().endsWith(".txt")) out.add(f);
        }
        return out;
    }

    private static void writeLimited(File file, String text) throws Exception {
        String t = text == null ? "" : text;
        if (t.length() > MAX_ONE_FILE) t = t.substring(0, MAX_ONE_FILE);
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(file);
            out.write(t.getBytes("UTF-8"));
            out.flush();
        } finally {
            if (out != null) try { out.close(); } catch (Throwable ignored) {}
        }
    }

    private static String readLimited(File file, int max) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (out.size() + n > max) {
                    out.write(buf, 0, Math.max(0, max - out.size()));
                    break;
                }
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), "UTF-8");
        } catch (Throwable e) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }
}
