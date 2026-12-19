package com.dsh.perf.root;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析 dumpsys window/activity 的一行焦点信息，只取包名用于与用户配置的包名精确比较。
 * 输出被视为不可信文本；不执行其中任何内容。
 */
final class ForegroundAppParser {
    private static final Pattern PKG = Pattern.compile(
            "([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)/[A-Za-z0-9_.$]+");

    private ForegroundAppParser() {}

    static String extractPackage(String raw) {
        if (raw == null || raw.length() == 0) return "";
        String[] lines = raw.replace("\r", "").split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line == null) continue;
            if (line.indexOf("mCurrentFocus") < 0 && line.indexOf("mFocusedApp") < 0
                    && line.indexOf("topResumedActivity") < 0
                    && line.indexOf("mResumedActivity") < 0) continue;
            String pkg = fromLine(line);
            if (pkg.length() > 0) return pkg;
        }
        // 部分 ROM 的行标签不同；仅在整个输出里找一个看起来像 Activity 的 token。
        Matcher m = PKG.matcher(raw);
        return m.find() ? m.group(1) : "";
    }

    private static String fromLine(String line) {
        int idx = line.indexOf(" u");
        String tail = idx >= 0 ? line.substring(idx) : line;
        Matcher m = PKG.matcher(tail);
        return m.find() ? m.group(1) : "";
    }
}
