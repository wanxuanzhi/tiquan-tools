package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.List;

/** 内存/IO 调校的纯校验与解析逻辑，便于 JVM 测试；不含任何 Android 或 Root 调用。 */
final class PlatformPolicy {
    private PlatformPolicy() {}

    static boolean validDevice(String d) {
        return d != null && d.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,31}")
                && !d.contains("..");
    }

    static boolean validScheduler(String s) {
        return s != null && s.matches("[A-Za-z0-9_-]{1,32}");
    }

    static int clampReadAhead(int kb) {
        if (kb < 16) return 16;
        if (kb > 8192) return 8192;
        return kb;
    }

    static String parseActiveScheduler(String raw) {
        if (raw == null) return "";
        int a = raw.indexOf('[');
        int b = raw.indexOf(']', a + 1);
        if (a >= 0 && b > a + 1) return raw.substring(a + 1, b).trim();
        String t = raw.trim();
        int sp = t.indexOf(' ');
        if (sp > 0) t = t.substring(0, sp);
        return t;
    }

    static String[] parseSchedulers(String raw) {
        if (raw == null) return new String[0];
        String cleaned = raw.replace("[", "").replace("]", " ");
        String[] parts = cleaned.trim().split("\\s+");
        List<String> out = new ArrayList<String>();
        for (String s : parts) {
            if (validScheduler(s) && !out.contains(s)) out.add(s);
        }
        return out.toArray(new String[0]);
    }
}
