package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** v0.30 会话伪装的纯 Java 白名单/值校验与预设。禁止 persist.*，只允许临时内存属性。 */
final class SessionSpoofPolicy {
    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    static final class Change {
        final String key;
        final String value;

        Change(String key, String value) {
            this.key = key;
            this.value = value;
        }
    }

    private static final Map<String, String> VALUES = new LinkedHashMap<String, String>();

    static {
        VALUES.put("ro.boot.verifiedbootstate", "green|orange|yellow|red");
        VALUES.put("ro.boot.flash.locked", "0|1");
        VALUES.put("ro.boot.vbmeta.device_state", "locked|unlocked");
        VALUES.put("ro.debuggable", "0|1");
        VALUES.put("ro.secure", "0|1");
        VALUES.put("ro.adb.secure", "0|1");
        VALUES.put("ro.build.type", "user|userdebug|eng");
        VALUES.put("ro.build.tags", "release-keys|test-keys|dev-keys");
        VALUES.put("ro.build.version.security_patch", "DATE");
    }

    private SessionSpoofPolicy() {}

    static boolean isAllowedProp(String key) {
        return key != null && VALUES.containsKey(key);
    }

    static boolean validValue(String key, String value) {
        if (!isAllowedProp(key) || value == null) return false;
        String v = value.trim();
        if (v.length() == 0 || v.length() > 64) return false;
        String spec = VALUES.get(key);
        if ("DATE".equals(spec)) return DATE.matcher(v).matches() && validDate(v);
        for (String allowed : spec.split("\\|")) if (allowed.equals(v)) return true;
        return false;
    }

    private static boolean validDate(String value) {
        try {
            int year = Integer.parseInt(value.substring(0, 4));
            int month = Integer.parseInt(value.substring(5, 7));
            int day = Integer.parseInt(value.substring(8, 10));
            if (year < 2000 || year > 2100 || month < 1 || month > 12 || day < 1) return false;
            int max = (month == 2) ? 29 : ((month == 4 || month == 6 || month == 9 || month == 11) ? 30 : 31);
            return day <= max;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 隐藏临时 Root 的常见特征属性；不包含安全补丁日期。 */
    static List<Change> hideRootPreset() {
        List<Change> out = new ArrayList<Change>();
        out.add(new Change("ro.boot.verifiedbootstate", "green"));
        out.add(new Change("ro.boot.flash.locked", "1"));
        out.add(new Change("ro.boot.vbmeta.device_state", "locked"));
        out.add(new Change("ro.debuggable", "0"));
        out.add(new Change("ro.secure", "1"));
        out.add(new Change("ro.adb.secure", "1"));
        out.add(new Change("ro.build.type", "user"));
        out.add(new Change("ro.build.tags", "release-keys"));
        return out;
    }

    /** 只在用户提供日期时生成补丁伪装项。 */
    static List<Change> patchPreset(String date) {
        List<Change> out = new ArrayList<Change>();
        if (validValue("ro.build.version.security_patch", date)) {
            out.add(new Change("ro.build.version.security_patch", date.trim()));
        }
        return out;
    }

    static String allowedKeysText(boolean en) {
        StringBuilder b = new StringBuilder();
        for (String k : VALUES.keySet()) {
            if (b.length() > 0) b.append(", ");
            b.append(k);
        }
        return b.toString();
    }

    static boolean isOldPatch(String value, long nowMs) {
        if (value == null || !DATE.matcher(value.trim()).matches()) return false;
        try {
            long y = Long.parseLong(value.substring(0, 4));
            long m = Long.parseLong(value.substring(5, 7));
            long d = Long.parseLong(value.substring(8, 10));
            java.util.Calendar cal = java.util.Calendar.getInstance(Locale.US);
            cal.set((int) y, (int) m - 1, (int) d, 0, 0, 0);
            cal.set(java.util.Calendar.MILLISECOND, 0);
            return nowMs - cal.getTimeInMillis() > 90L * 24L * 3600L * 1000L;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
