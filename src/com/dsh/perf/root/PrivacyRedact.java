package com.dsh.perf.root;

import java.util.regex.Pattern;

/** 导出/保存日志前隐藏常见设备标识；只是降低泄露面，不替代人工复核。 */
final class PrivacyRedact {
    private static final Pattern SERIAL = Pattern.compile(
            "(?i)(\\b(?:ro\\.serialno|serialno|serial(?:[_ ]?no|[_ ]?number)?|android\\.serial)\\b\\s*[=:]\\s*)([A-Za-z0-9._:-]{4,})");
    private static final Pattern IMEI = Pattern.compile(
            "(?i)(\\b(?:imei|meid)\\b\\s*[=:]?\\s*)(\\d{14,16})");
    private static final Pattern ANDROID_ID = Pattern.compile(
            "(?i)(\\bandroid[ _]?id\\b\\s*[=:]\\s*)([0-9a-f]{8,16})");
    private static final Pattern MAC = Pattern.compile(
            "(?i)(?<![0-9a-f])(?:[0-9a-f]{2}:){5}[0-9a-f]{2}(?![0-9a-f])");
    private static final Pattern IPV4 = Pattern.compile(
            "(?<!\\d)(?:\\d{1,3}\\.){3}\\d{1,3}(?!\\d)");

    private PrivacyRedact() {}

    static String redact(String text) {
        if (text == null || text.length() == 0) return "";
        String s = text;
        s = SERIAL.matcher(s).replaceAll("$1[REDACTED]");
        s = IMEI.matcher(s).replaceAll("$1[REDACTED]");
        s = ANDROID_ID.matcher(s).replaceAll("$1[REDACTED]");
        s = MAC.matcher(s).replaceAll("[MAC]");
        s = IPV4.matcher(s).replaceAll("[IP]");
        return s;
    }
}
