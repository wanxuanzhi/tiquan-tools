package com.dsh.perf.root;

import com.dsh.perf.root.AppInventory.AppInfo;
import com.dsh.perf.root.LogTools.CaptureResult;
import com.dsh.perf.root.LogTools.LogEntry;
import com.dsh.perf.root.LogTools.Pure;
import com.dsh.perf.root.LogTools.Status;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 纯 JVM 主机测试（无 Android 运行时依赖）。运行：sh test/tools/run.sh
 */
public final class ToolboxTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        testAppInfoSorting();
        testAppInfoFieldsAndFilter();
        testLogNamesAndScript();
        testLimitLogByLines();
        testLimitLogByBytes();
        testParseAndClassify();
        testPermissionHeuristic();
        testLogEntrySorting();
        testReadShareDelete();
        testNullContextFailures();
        System.out.println("ToolboxTest OK (" + checks + " checks)");
    }

    private static void testAppInfoSorting() {
        List<AppInfo> list = new ArrayList<AppInfo>(Arrays.asList(
                app("微信", "com.tencent.mm", "8.0", 1, false, true, 0),
                app("Alpha", "com.example.z", "1.0", 2, false, true, 0),
                app("alpha", "com.example.a", "1.0", 2, false, true, 0),
                app("Beta", "com.example.beta", "2.0", 3, true, true, 0),
                app("", "com.example.nolabel", "3.0", 4, false, false, 0)));
        Collections.sort(list);
        check("Alpha".equals(list.get(0).label), "case-insensitive label order (Alpha)");
        check("alpha".equals(list.get(1).label), "tie case ties label order (alpha)");
        check("Beta".equals(list.get(2).label), "label order (Beta)");
        check("com.example.nolabel".equals(list.get(3).packageName), "empty label falls back to package");
        check("微信".equals(list.get(4).label), "CJK label sorts after ASCII");
        List<AppInfo> ties = new ArrayList<AppInfo>(Arrays.asList(
                app("Same", "com.example.b", "1", 1, false, true, 0),
                app("Same", "com.example.a", "1", 1, false, true, 0)));
        Collections.sort(ties);
        check("com.example.a".equals(ties.get(0).packageName), "same label uses package order 1");
        check("com.example.b".equals(ties.get(1).packageName), "same label uses package order 2");
    }

    private static void testAppInfoFieldsAndFilter() {
        AppInfo user = app("User App", "com.example.user", "1.2.3", 45, false, true, 1700000000000L);
        AppInfo system = app("System App", "com.android.system", "9", 9, true, false, 0);
        check("1.2.3 (45)".equals(user.versionText()), "versionText with code");
        check("User App".equals(user.label), "label field");
        check("com.example.user".equals(user.packageName), "package field");
        check("1.2.3".equals(user.versionName), "versionName field");
        check(user.enabled && !user.system, "enabled/system fields for user app");
        check(!system.enabled && system.system, "enabled/system fields for system app");
        check(user.firstInstallTime == 1700000000000L, "firstInstallTime kept");
        check(user.firstInstallTimeText.length() > 0, "firstInstallTimeText filled");
        check(system.firstInstallTime == 0 && system.firstInstallTimeText.length() == 0,
                "unknown install time renders empty");
        check(user.matchesFilter(AppInventory.FILTER_ALL), "user matches all");
        check(user.matchesFilter(AppInventory.FILTER_USER), "user matches user filter");
        check(!user.matchesFilter(AppInventory.FILTER_SYSTEM), "user excluded by system filter");
        check(system.matchesFilter(AppInventory.FILTER_SYSTEM), "system matches system filter");
        check(!system.matchesFilter(AppInventory.FILTER_USER), "system excluded by user filter");
        AppInfo fallback = app(null, null, null, 0, false, false, -5);
        check("".equals(fallback.label) && "".equals(fallback.packageName), "null label/package normalized");
        check("".equals(fallback.versionName), "null versionName normalized");
        check(fallback.firstInstallTime == 0, "negative install time normalized to 0");
        check("版本未知".equals(fallback.versionText()), "unknown version text");
    }

    private static void testLogNamesAndScript() {
        String name = Pure.logFileName(1700000000123L);
        check(Pattern.matches("log-\\d{8}-\\d{6}-\\d{3}\\.txt", name), "log file name pattern");
        check(Pure.isValidLogName(name), "generated log name accepted");
        check(!name.contains("/") && !name.contains(".."), "log name has no path parts");
        check(!Pure.isValidLogName("../" + name), "path traversal rejected");
        check(!Pure.isValidLogName("log-20260101-000000.txt"), "old name format rejected");
        check(!Pure.isValidLogName("notes.txt"), "foreign file rejected");
        check(!Pure.isValidLogName(null), "null name rejected");
        check(!Pure.isValidLogName(name + "/x"), "suffix after name rejected");

        String script = Pure.logcatScript(5000);
        check(script.contains("-d -t 2000 -v threadtime"), "script clamps to 2000 lines");
        check(Pure.logcatScript(500).contains("-d -t 500 -v threadtime"), "script honours lower line limit");
        check(script.contains(Pure.BEGIN_MARKER) && script.contains(Pure.END_MARKER),
                "script emits start/end markers");
        check(script.contains("rc=$?"), "script records logcat exit code");
        check(Pure.logcatScript(0).contains("-t 1 "), "script clamps minimum to 1");
    }

    private static void testLimitLogByLines() {
        Pure.Body b = Pure.limitLog("1\n2\n3\n4\n5", 3, 1024);
        check("3\n4\n5".equals(b.text), "line limit keeps newest lines");
        check(b.lines == 3, "line count after line limit");
        check(b.truncated, "line limit marks truncated");
        check(b.bytes == bytes("3\n4\n5"), "byte count after line limit");

        Pure.Body same = Pure.limitLog("a\r\nb\r\n", 5, 1024);
        check("a\nb".equals(same.text), "CRLF normalized and trailing newline stripped");
        check(!same.truncated && same.lines == 2, "unchanged log not truncated");

        Pure.Body empty = Pure.limitLog("", 5, 1024);
        check(empty.text.length() == 0 && empty.lines == 0 && !empty.truncated, "empty log");
        Pure.Body zero = Pure.limitLog("x", 0, 1024);
        check(zero.text.length() == 0 && zero.truncated, "zero line limit gives empty");
    }

    private static void testLimitLogByBytes() {
        String cn = "第一行\n第二行\n第三行";
        int lastTwo = bytes("第二行\n第三行");
        Pure.Body b = Pure.limitLog(cn, 10, lastTwo);
        check("第二行\n第三行".equals(b.text), "byte limit drops oldest lines");
        check(b.truncated && b.bytes <= lastTwo, "byte limit marks truncated and fits");
        check(b.lines == 2, "byte limited line count");

        Pure.Body ascii = Pure.limitLog("abcdef", 10, 3);
        check("def".equals(ascii.text), "single long line keeps tail");
        check(ascii.truncated, "long line marks truncated");

        Pure.Body cjk = Pure.limitLog("中文", 10, 4);
        check("文".equals(cjk.text), "UTF-8 tail does not split code point");
        check(cjk.bytes == 3 && cjk.bytes <= 4, "UTF-8 tail byte count");

        Pure.Body emoji = Pure.limitLog("\uD83D\uDE00", 10, 3);
        check(emoji.text.length() == 0 && emoji.lines == 0 && emoji.truncated,
                "4-byte rune cannot fit 3 bytes");

        Pure.Body exact = Pure.limitLog("abc", 10, 3);
        check("abc".equals(exact.text) && !exact.truncated, "exact byte boundary");
    }

    private static void testParseAndClassify() {
        String success = Pure.BEGIN_MARKER + "\n"
                + "12-18 23:00:00.000  123  456 I Tag: hello\n"
                + Pure.END_MARKER + " rc=0\n";
        Pure.Parsed p = Pure.parseBridgeOutput(success);
        check(p.beginFound && p.endFound && p.rc == 0, "successful parse markers/rc");
        check(p.body.contains("hello"), "successful parse body");
        check(Pure.classify(p, 0, false) == Status.OK, "success classifies OK");

        String empty = Pure.BEGIN_MARKER + "\n" + Pure.END_MARKER + " rc=0\n";
        check(Pure.classify(Pure.parseBridgeOutput(empty), 0, false) == Status.EMPTY,
                "markers + rc0 + no lines is EMPTY");
        String spaces = Pure.BEGIN_MARKER + "\n  \n" + Pure.END_MARKER + " rc=0";
        check(Pure.classify(Pure.parseBridgeOutput(spaces), 0, false) == Status.EMPTY,
                "whitespace-only body is EMPTY");

        String denied = Pure.BEGIN_MARKER + "\nlogcat: Permission denied\n"
                + Pure.END_MARKER + " rc=1\n";
        check(Pure.classify(Pure.parseBridgeOutput(denied), 1, false) == Status.NO_PRIVILEGE,
                "permission denied classifies NO_PRIVILEGE");

        String bad = Pure.BEGIN_MARKER + "\nlogcat: Unknown option -z\n"
                + Pure.END_MARKER + " rc=64\n";
        check(Pure.classify(Pure.parseBridgeOutput(bad), 64, false) == Status.ERROR,
                "non-permission logcat failure classifies ERROR");

        Pure.Parsed noPrivilege = Pure.parseBridgeOutput(
                "启动失败: Cannot run program \"su\": error=2, No such file or directory");
        check(Pure.classify(noPrivilege, -1, false) == Status.NO_PRIVILEGE,
                "missing su/no markers classifies NO_PRIVILEGE");
        check(Pure.classify(Pure.parseBridgeOutput(Pure.NO_LOGCAT_MARKER + "\n"), 127, false)
                == Status.NO_LOGCAT, "missing logcat marker classifies NO_LOGCAT");
        check(Pure.classify(p, 0, true) == Status.TIMEOUT, "timed out classifies TIMEOUT");
        check(Pure.classify(null, 0, false) == Status.ERROR, "null parse classifies ERROR");
        check(Pure.classify(Pure.parseBridgeOutput("no markers here"), 0, false) == Status.ERROR,
                "successful exit without markers classifies ERROR");

        Pure.Parsed cut = Pure.parseBridgeOutput(Pure.BEGIN_MARKER + "\nline1\nline2");
        check(cut.beginFound && !cut.endFound && cut.truncatedOutput, "cut output records truncation");
        check(Pure.classify(cut, 0, false) == Status.OK, "cut successful output classifies OK");

        Pure.Parsed missingRc = Pure.parseBridgeOutput(
                Pure.BEGIN_MARKER + "\nline\n" + Pure.END_MARKER);
        check(missingRc.endFound && missingRc.rc == -1, "missing rc parsed as unknown");
        check(Pure.classify(missingRc, 0, false) == Status.OK, "missing rc falls back to bridge code");
    }

    private static void testPermissionHeuristic() {
        check(Pure.looksLikePermissionDenied("logcat: Permission denied"), "permission denied heuristic");
        check(Pure.looksLikePermissionDenied("Operation not permitted"), "operation not permitted heuristic");
        check(!Pure.looksLikePermissionDenied("Unknown option -z"), "unrelated error not permission");
        check(!Pure.looksLikePermissionDenied(null), "null text not permission");
        check(Pure.snippet("a\nb\tc", 100).equals("a b c"), "snippet flattens whitespace");
        check(Pure.snippet("abcdef", 3).equals("abc"), "snippet truncates");
        check(Pure.formatSize(0).equals("0 B"), "formatSize bytes");
        check(Pure.formatSize(1024).equals("1.0 KB"), "formatSize KB");
        check(Pure.formatSize(512 * 1024).equals("512.0 KB"), "formatSize 512KB");
        check(Pure.formatSize(1024 * 1024).equals("1.0 MB"), "formatSize MB");
    }

    private static void testLogEntrySorting() throws Exception {
        File dir = Files.createTempDirectory("toolbox-logs-test").toFile();
        File old = new File(dir, "log-20260101-000000-001.txt");
        File mid = new File(dir, "log-20260101-000000-002.txt");
        File recent = new File(dir, "log-20260101-000000-003.txt");
        write(old, "a");
        write(mid, "bb");
        write(recent, "ccc");
        old.setLastModified(1000000000000L);
        mid.setLastModified(1100000000000L);
        recent.setLastModified(1200000000000L);
        List<LogEntry> entries = new ArrayList<LogEntry>(Arrays.asList(
                new LogEntry(old), new LogEntry(mid), new LogEntry(recent)));
        Collections.sort(entries);
        check(recent.getName().equals(entries.get(0).name), "log entries newest first");
        check(mid.getName().equals(entries.get(1).name), "log entries middle");
        check(old.getName().equals(entries.get(2).name), "log entries oldest last");
        check(entries.get(0).size == 3, "log entry size");
        check(entries.get(0).sizeText.length() > 0, "log entry sizeText");
        check(entries.get(0).timeText.length() > 0, "log entry timeText");
        deleteTree(dir);
    }

    private static void testReadShareDelete() throws Exception {
        File dir = Files.createTempDirectory("toolbox-read-test").toFile();
        File valid = new File(dir, "log-20260101-000000-123.txt");
        String content = "line1\n中文\n";
        write(valid, content);
        check(content.equals(LogTools.read(valid)), "read returns file content");
        String shared = LogTools.shareText(valid);
        check(shared != null && shared.contains(content) && shared.contains(valid.getName()),
                "shareText contains name and content");
        check(LogTools.delete(valid), "delete valid log file");
        check(!valid.exists(), "valid log file removed");
        check(LogTools.read(valid) == null, "read missing file returns null");
        check(!LogTools.delete(valid), "delete missing file returns false");

        File foreign = new File(dir, "notes.txt");
        write(foreign, "keep");
        check(LogTools.read(foreign) == null, "read foreign file returns null");
        check(!LogTools.delete(foreign), "delete foreign file returns false");
        check(foreign.exists(), "foreign file untouched");
        check(LogTools.read(null) == null && !LogTools.delete(null), "null file handled");
        check(LogTools.shareText(foreign) == null, "share foreign file returns null");
        deleteTree(dir);
    }

    private static void testNullContextFailures() {
        CaptureResult result = LogTools.capture(null);
        check(!result.ok && result.error != null && result.status == Status.ERROR,
                "capture(null) returns readable failure");
        check(result.content.length() == 0 && result.file == null && result.lines == 0,
                "capture(null) empty fields");
        check(AppInventory.list(null) != null && AppInventory.list(null).isEmpty(),
                "AppInventory.list(null) returns empty list");
        check(AppInventory.detailsIntent(null, "com.example") == null,
                "detailsIntent null context returns null");
        check(AppInventory.launchIntent(null, "com.example") == null,
                "launchIntent null context returns null");
        check(AppInventory.launchFailureReason(null, "com.example") != null,
                "launchFailureReason null context readable");
        check(AppInventory.detailsIntent(null, null) == null, "detailsIntent invalid package returns null");
    }

    private static AppInfo app(String label, String pkg, String version, long code,
                               boolean system, boolean enabled, long installTime) {
        return new AppInfo(label, pkg, version, code, system, enabled, installTime);
    }

    private static int bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    private static void write(File file, String text) throws Exception {
        FileOutputStream out = new FileOutputStream(file);
        try {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } finally {
            out.close();
        }
    }

    private static void deleteTree(File dir) {
        try {
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) f.delete();
            }
            dir.delete();
        } catch (Throwable ignored) {}
    }

    private static void check(boolean condition, String name) {
        checks++;
        if (!condition) throw new AssertionError("FAIL: " + name);
    }
}
