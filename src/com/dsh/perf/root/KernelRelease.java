package com.dsh.perf.root;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析 Android 内核 release，例如
 * {@code 6.1.138-android14-11-g0c3d559bcd85-ab14529422}。
 *
 * <p>只做字符串拆解，不读取内核、不推断可利用性。</p>
 */
final class KernelRelease {
    private static final Pattern STRUCTURED = Pattern.compile(
            "(\\d+)\\.(\\d+)\\.(\\d+)-android(\\d+)-(\\d+)-g([0-9a-fA-F]+)(?:-ab(\\d+))?");
    private static final Pattern GENERIC = Pattern.compile("(\\d+)\\.(\\d+)\\.(\\d+)");

    final String raw;
    final int major;
    final int minor;
    final int patch;
    final int android;
    final int build;
    final String git;
    final int ab;

    private KernelRelease(String raw, int major, int minor, int patch, int android,
                          int build, String git, int ab) {
        this.raw = raw;
        this.major = major;
        this.minor = minor;
        this.patch = patch;
        this.android = android;
        this.build = build;
        this.git = git;
        this.ab = ab;
    }

    /** 从完整 uname -r / /proc/version 中取第一个内核 release；解析失败返回 null。 */
    static KernelRelease parse(String text) {
        if (text == null) return null;
        String s = text.trim();
        if (s.length() == 0) return null;
        Matcher m = STRUCTURED.matcher(s);
        if (m.find()) {
            try {
                return new KernelRelease(m.group(0),
                        Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                        Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)),
                        Integer.parseInt(m.group(5)), m.group(6).toLowerCase(Locale.ROOT),
                        m.group(7) == null ? -1 : Integer.parseInt(m.group(7)));
            } catch (NumberFormatException ignored) {
                // 落到通用解析，至少保留主次补丁版本。
            }
        }
        m = GENERIC.matcher(s);
        if (m.find()) {
            try {
                return new KernelRelease(m.group(0),
                        Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                        Integer.parseInt(m.group(3)), -1, -1, "", -1);
            } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    boolean structured() { return android >= 0 && git.length() > 0; }

    String shortText() {
        return major + "." + minor + "." + patch
                + (android >= 0 ? " · android" + android : "")
                + (git.length() > 0 ? " · g" + git.substring(0, Math.min(8, git.length())) : "");
    }
}
