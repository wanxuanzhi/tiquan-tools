package com.dsh.perf.root;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 工具箱：通过本应用 RootBridge 抓取 logcat，保存到 filesDir/toolbox-logs。
 *
 * <p>不申请任何权限、不调用 Shizuku 授权、不新增 FileProvider。只有已有 Root 或已授权
 * Shizuku 时 RootBridge 才能执行；抓取失败/为空都会通过 CaptureResult.ok=false 与
 * error 明确反馈，不会假装成功。单次最多 2000 行 / 512KB，执行超时 20 秒。
 * 所有 Android API 调用都 catch Throwable，文件读写失败不崩溃。</p>
 */
final class LogTools {
    static final int MAX_LINES = 2000;
    static final int MAX_BYTES = 512 * 1024;
    static final int MAX_READ_BYTES = 2 * 1024 * 1024;
    static final String DIR_NAME = "toolbox-logs";
    private static final int CAPTURE_TIMEOUT_MS = 20000;

    /** 抓取结果状态；EMPTY 表示已获得 Root/Shizuku 通道但 logcat 本身没有输出。 */
    public enum Status { OK, EMPTY, NO_PRIVILEGE, TIMEOUT, NO_LOGCAT, SAVE_FAILED, ERROR }

    /** 一次抓取的结果。字段公开，方便上层直接判断与展示。 */
    public static final class CaptureResult {
        /** 仅当日志成功抓到并写入私有目录时为 true。 */
        public final boolean ok;
        /** 失败/为空时的可读原因；成功为 null。 */
        public final String error;
        /** 保存后的文件；未保存为 null。 */
        public final File file;
        /** 抓到的日志文本；失败时为空串。 */
        public final String content;
        /** 保存内容行数。 */
        public final int lines;
        public final Status status;
        /** 是否因行数/字节/输出上限截断了较早内容。 */
        public final boolean truncated;
        /** 保存内容的 UTF-8 字节数。 */
        public final long bytes;

        CaptureResult(boolean ok, String error, File file, String content, int lines,
                      Status status, boolean truncated, long bytes) {
            this.ok = ok;
            this.error = error;
            this.file = file;
            this.content = content == null ? "" : content;
            this.lines = lines;
            this.status = status;
            this.truncated = truncated;
            this.bytes = bytes;
        }
    }

    /** 私有目录里的一条日志记录。字段公开。 */
    public static final class LogEntry implements Comparable<LogEntry> {
        public final File file;
        public final String name;
        public final long size;
        /** 文件最后修改时间（毫秒）。 */
        public final long time;
        public final String sizeText;
        public final String timeText;

        public LogEntry(File file) {
            this.file = file;
            this.name = file == null ? "" : file.getName();
            long len = 0;
            long modified = 0;
            try {
                if (file != null) {
                    len = file.length();
                    modified = file.lastModified();
                }
            } catch (Throwable ignored) {}
            this.size = len < 0 ? 0 : len;
            this.time = modified < 0 ? 0 : modified;
            this.sizeText = Pure.formatSize(this.size);
            this.timeText = Pure.formatTime(this.time);
        }

        public String describe() {
            return name + " (" + sizeText + ", " + timeText + ")";
        }

        /** 新记录在前；同一时间按文件名倒序。 */
        public int compareTo(LogEntry other) {
            if (other == null) return -1;
            if (time != other.time) return time > other.time ? -1 : 1;
            return other.name.compareTo(name);
        }

        @Override
        public String toString() {
            return describe();
        }
    }

    private LogTools() {}

    /** 抓取一份系统日志并保存；默认最多 2000 行 / 512KB。不会抛出未处理异常。 */
    static CaptureResult capture(Context context) {
        return capture(context, MAX_LINES, MAX_BYTES);
    }

    static CaptureResult capture(Context context, int maxLines, int maxBytes) {
        try {
            if (context == null) return failure(Status.ERROR, "缺少 Context，无法抓取或保存日志");
            int linesLimit = clamp(maxLines, 1, MAX_LINES);
            int bytesLimit = clamp(maxBytes, 1, MAX_BYTES);
            try {
                RootBridge.init(context);
            } catch (Throwable ignored) {}
            RootBridge.CmdResult rootResult;
            try {
                rootResult = RootBridge.runRoot(Pure.logcatScript(linesLimit), CAPTURE_TIMEOUT_MS);
            } catch (Throwable t) {
                return failure(Status.ERROR, "调用 RootBridge 失败: "
                        + Pure.snippet(String.valueOf(t), 160));
            }
            if (rootResult == null) {
                return failure(Status.NO_PRIVILEGE,
                        "没有可用的 Root 或已授权的 Shizuku 通道（RootBridge 返回空）");
            }
            Pure.Parsed parsed = Pure.parseBridgeOutput(rootResult.out);
            Status status = Pure.classify(parsed, rootResult.code, rootResult.timedOut);
            String detail = Pure.snippet(parsed.beginFound
                    ? parsed.body : (rootResult.out == null ? "" : rootResult.out), 200);
            switch (status) {
                case TIMEOUT:
                    return failure(Status.TIMEOUT,
                            "抓取日志超时（" + CAPTURE_TIMEOUT_MS + "ms），已放弃本次抓取，未保存");
                case NO_LOGCAT:
                    return failure(Status.NO_LOGCAT,
                            "Root/Shizuku 通道可用，但找不到 logcat 命令");
                case NO_PRIVILEGE:
                    return failure(Status.NO_PRIVILEGE,
                            joinDetail("没有可用的 Root 或已授权的 Shizuku 权限（su 不可用、被拒绝或 Shizuku 未授权），无法读取系统日志", detail));
                case EMPTY:
                    return failure(Status.EMPTY,
                            "Root/Shizuku 通道正常，但 logcat -d -t " + linesLimit
                                    + " -v threadtime 输出为空（可能日志缓冲区已清空，或当前身份读不到日志）");
                case ERROR:
                    return failure(Status.ERROR,
                            joinDetail("读取系统日志失败", detail.length() == 0
                                    ? ("退出码 " + rootResult.code) : detail));
                case OK:
                    break;
                default:
                    return failure(Status.ERROR, "读取系统日志失败");
            }
            Pure.Body body = Pure.limitLog(parsed.body, linesLimit, bytesLimit);
            if (body.text.length() == 0) {
                return failure(Status.ERROR, "日志内容在单次限制内无法保留（maxLines="
                        + linesLimit + ", maxBytes=" + bytesLimit + "）");
            }
            boolean truncated = body.truncated || parsed.truncatedOutput;
            String redacted = PrivacyRedact.redact(body.text);
            String fileName = Pure.logFileName(System.currentTimeMillis());
            SaveResult saved = save(context, fileName, redacted);
            if (!saved.ok) {
                return new CaptureResult(false,
                        "已抓到日志，但写入私有目录失败: " + saved.error, null,
                        redacted, body.lines, Status.SAVE_FAILED, truncated,
                        redacted.getBytes(StandardCharsets.UTF_8).length);
            }
            return new CaptureResult(true, null, saved.file, redacted, body.lines,
                    Status.OK, truncated, redacted.getBytes(StandardCharsets.UTF_8).length);
        } catch (Throwable t) {
            return failure(Status.ERROR, "抓取日志失败: " + Pure.snippet(String.valueOf(t), 160));
        }
    }

    /** 列出 toolbox-logs 下的日志记录，新记录在前；失败返回空清单。 */
    static List<LogEntry> list(Context context) {
        List<LogEntry> out = new ArrayList<LogEntry>();
        try {
            if (context == null) return out;
            File dir = logsDir(context);
            if (!dir.isDirectory()) return out;
            File[] files = dir.listFiles();
            if (files == null) return out;
            for (File f : files) {
                try {
                    if (f != null && f.isFile() && Pure.isValidLogName(f.getName())) {
                        out.add(new LogEntry(f));
                    }
                } catch (Throwable ignored) {}
            }
            Collections.sort(out);
        } catch (Throwable ignored) {}
        return out;
    }

    /** 读取一条日志；文件缺失、文件名不合法、过大或读写异常时返回 null，不抛异常。 */
    static String read(File file) {
        try {
            if (file == null || !file.isFile() || !Pure.isValidLogName(file.getName())) return null;
            long len = file.length();
            if (len > MAX_READ_BYTES) return null;
            ByteArrayOutputStream bos = new ByteArrayOutputStream(
                    (int) Math.min(len < 0 ? 0 : len, 64 * 1024));
            FileInputStream in = new FileInputStream(file);
            try {
                byte[] buf = new byte[8192];
                int n;
                long total = 0;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > MAX_READ_BYTES) return null;
                    bos.write(buf, 0, n);
                }
            } finally {
                try {
                    in.close();
                } catch (Throwable ignored) {}
            }
            return PrivacyRedact.redact(new String(bos.toByteArray(), StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return null;
        }
    }

    /** 删除一条日志；只接受本工具生成的文件名格式。 */
    static boolean delete(File file) {
        try {
            if (file == null || !Pure.isValidLogName(file.getName())) return false;
            return file.isFile() && file.delete();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 清空 toolbox-logs 下的日志记录；目录不存在视为成功。 */
    static boolean clear(Context context) {
        try {
            if (context == null) return false;
            File dir = logsDir(context);
            if (!dir.isDirectory()) return true;
            File[] files = dir.listFiles();
            if (files == null) return false;
            boolean all = true;
            for (File f : files) {
                try {
                    if (f != null && f.isFile() && Pure.isValidLogName(f.getName())) {
                        if (!f.delete()) all = false;
                    }
                } catch (Throwable t) {
                    all = false;
                }
            }
            return all;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 返回可直接分享的纯文本（带文件名头）；失败返回 null。不创建 FileProvider。 */
    static String shareText(File file) {
        try {
            String content = read(file);
            if (content == null) return null;
            return "日志文件：" + (file == null ? "" : file.getName()) + "\n\n" + content;
        } catch (Throwable t) {
            return null;
        }
    }

    /** ACTION_SEND 纯文本分享 Intent；失败返回 null。 */
    static Intent buildShareIntent(Context context, File file) {
        try {
            String text = shareText(file);
            if (text == null) return null;
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_SUBJECT, file == null ? "系统日志" : file.getName());
            intent.putExtra(Intent.EXTRA_TEXT, text);
            if (context != null && !(context instanceof Activity)) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            return intent;
        } catch (Throwable t) {
            return null;
        }
    }

    private static CaptureResult failure(Status status, String error) {
        return new CaptureResult(false, error, null, "", 0, status, false, 0);
    }

    private static String joinDetail(String message, String detail) {
        if (detail == null || detail.length() == 0) return message;
        return message + "：" + detail;
    }

    private static File logsDir(Context context) throws IOException {
        File base = context.getFilesDir();
        if (base == null) throw new IOException("filesDir 为空");
        return new File(base, DIR_NAME);
    }

    private static SaveResult save(Context context, String fileName, String text) {
        FileOutputStream fos = null;
        File outFile = null;
        try {
            File dir = logsDir(context);
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
                return new SaveResult(false, null, "无法创建 " + DIR_NAME + " 目录");
            }
            outFile = new File(dir, fileName);
            byte[] data = text.getBytes(StandardCharsets.UTF_8);
            fos = new FileOutputStream(outFile);
            fos.write(data);
            fos.flush();
            return new SaveResult(true, outFile, null);
        } catch (Throwable t) {
            if (outFile != null) {
                try {
                    outFile.delete();
                } catch (Throwable ignored) {}
            }
            return new SaveResult(false, null, Pure.snippet(String.valueOf(t), 160));
        } finally {
            if (fos != null) {
                try {
                    fos.close();
                } catch (Throwable ignored) {}
            }
        }
    }

    private static int clamp(int value, int min, int max) {
        return value < min ? min : (value > max ? max : value);
    }

    private static final class SaveResult {
        final boolean ok;
        final File file;
        final String error;

        SaveResult(boolean ok, File file, String error) {
            this.ok = ok;
            this.file = file;
            this.error = error;
        }
    }

    /** 无 Android 依赖的纯 JVM 辅助逻辑，主机测试直接覆盖。 */
    static final class Pure {
        static final String BEGIN_MARKER = "__DSH_LOGCAT_BEGIN_7f3a__";
        static final String END_MARKER = "__DSH_LOGCAT_END_7f3a__";
        static final String NO_LOGCAT_MARKER = "__DSH_LOGCAT_MISSING_7f3a__";
        private static final Pattern LOG_NAME = Pattern.compile(
                "log-[0-9]{8}-[0-9]{6}-[0-9]{3}\\.txt");

        private Pure() {}

        static final class Parsed {
            boolean noLogcat;
            boolean beginFound;
            boolean endFound;
            int rc = -1;
            String body = "";
            boolean truncatedOutput;
        }

        static final class Body {
            final String text;
            final int lines;
            final int bytes;
            final boolean truncated;

            Body(String text, int lines, int bytes, boolean truncated) {
                this.text = text == null ? "" : text;
                this.lines = lines;
                this.bytes = bytes;
                this.truncated = truncated;
            }
        }

        static String logcatScript(int maxLines) {
            int n = maxLines < 1 ? 1 : (maxLines > MAX_LINES ? MAX_LINES : maxLines);
            return "LC=$(command -v logcat 2>/dev/null); "
                    + "if [ -z \"$LC\" ] && [ -x /system/bin/logcat ]; then LC=/system/bin/logcat; fi; "
                    + "if [ -z \"$LC\" ]; then echo " + NO_LOGCAT_MARKER + "; exit 127; fi; "
                    + "echo " + BEGIN_MARKER + "; "
                    + "\"$LC\" -d -t " + n + " -v threadtime 2>&1; rc=$?; "
                    + "echo \"" + END_MARKER + " rc=$rc\"; exit $rc";
        }

        static String logFileName(long millis) {
            try {
                return "log-" + new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US)
                        .format(new Date(millis)) + ".txt";
            } catch (Throwable t) {
                return "log-00000000-000000-000.txt";
            }
        }

        static boolean isValidLogName(String name) {
            if (name == null) return false;
            try {
                return LOG_NAME.matcher(name).matches();
            } catch (Throwable t) {
                return false;
            }
        }

        static Parsed parseBridgeOutput(String output) {
            Parsed p = new Parsed();
            String out = output == null ? "" : output;
            out = out.replace("\r\n", "\n").replace('\r', '\n');
            if (out.contains(NO_LOGCAT_MARKER)) {
                p.noLogcat = true;
                return p;
            }
            int begin = out.indexOf(BEGIN_MARKER);
            if (begin < 0) return p;
            p.beginFound = true;
            int start = begin + BEGIN_MARKER.length();
            if (start < out.length() && out.charAt(start) == '\n') start++;
            int end = out.indexOf(END_MARKER, start);
            if (end < 0) {
                p.body = out.substring(start);
                p.truncatedOutput = true;
                return p;
            }
            p.endFound = true;
            p.body = out.substring(start, end);
            int after = end + END_MARKER.length();
            int nl = out.indexOf('\n', after);
            String tail = nl < 0 ? out.substring(after) : out.substring(after, nl);
            p.rc = parseRc(tail);
            return p;
        }

        static Status classify(Parsed p, int bridgeCode, boolean timedOut) {
            if (timedOut) return Status.TIMEOUT;
            if (p == null) return Status.ERROR;
            if (p.noLogcat) return Status.NO_LOGCAT;
            if (!p.beginFound) {
                return bridgeCode != 0 ? Status.NO_PRIVILEGE : Status.ERROR;
            }
            int rc = p.endFound ? (p.rc >= 0 ? p.rc : bridgeCode) : bridgeCode;
            if (rc != 0) {
                return looksLikePermissionDenied(p.body) ? Status.NO_PRIVILEGE : Status.ERROR;
            }
            if (p.body == null || p.body.trim().length() == 0) return Status.EMPTY;
            return Status.OK;
        }

        static boolean looksLikePermissionDenied(String text) {
            if (text == null) return false;
            String s = text.toLowerCase(Locale.US);
            return s.contains("permission denied")
                    || s.contains("not allowed")
                    || s.contains("operation not permitted")
                    || s.contains("requires permission")
                    || s.contains("requires root");
        }

        static String snippet(String text, int maxChars) {
            if (text == null || maxChars <= 0) return "";
            String s = text.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
            if (s.length() > maxChars) s = s.substring(0, maxChars);
            return s;
        }

        static Body limitLog(String input, int maxLines, int maxBytes) {
            String s = input == null ? "" : input;
            s = s.replace("\r\n", "\n").replace('\r', '\n');
            int end = s.length();
            while (end > 0 && s.charAt(end - 1) == '\n') end--;
            s = s.substring(0, end);
            if (s.length() == 0) return new Body("", 0, 0, false);
            if (maxLines <= 0 || maxBytes <= 0) return new Body("", 0, 0, true);
            String[] parts = s.split("\n", -1);
            List<String> lines = new ArrayList<String>(parts.length);
            Collections.addAll(lines, parts);
            boolean truncated = false;
            if (lines.size() > maxLines) {
                lines = new ArrayList<String>(
                        lines.subList(lines.size() - maxLines, lines.size()));
                truncated = true;
            }
            long total = joinBytes(lines);
            while (total > maxBytes && lines.size() > 1) {
                String first = lines.remove(0);
                total -= utf8Len(first) + 1L;
                truncated = true;
            }
            if (!lines.isEmpty()) {
                String first = lines.get(0);
                if (utf8Len(first) > maxBytes) {
                    lines.set(0, tailUtf8(first, maxBytes));
                    truncated = true;
                }
            }
            String out = join(lines);
            if (out.length() == 0) return new Body("", 0, 0, truncated);
            return new Body(out, lines.size(), utf8Len(out), truncated);
        }

        static String formatSize(long bytes) {
            if (bytes < 0) bytes = 0;
            if (bytes < 1024) return bytes + " B";
            if (bytes < 1024L * 1024L) {
                return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
            }
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }

        static String formatTime(long millis) {
            if (millis <= 0) return "";
            try {
                return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                        .format(new Date(millis));
            } catch (Throwable t) {
                return "";
            }
        }

        private static int parseRc(String tail) {
            if (tail == null) return -1;
            int at = tail.indexOf("rc=");
            if (at < 0) return -1;
            int i = at + 3;
            int sign = 1;
            if (i < tail.length() && tail.charAt(i) == '-') {
                sign = -1;
                i++;
            }
            int start = i;
            while (i < tail.length() && tail.charAt(i) >= '0' && tail.charAt(i) <= '9') i++;
            if (i == start) return -1;
            try {
                return sign * Integer.parseInt(tail.substring(start, i));
            } catch (Throwable t) {
                return -1;
            }
        }

        private static long joinBytes(List<String> lines) {
            long total = 0;
            for (int i = 0; i < lines.size(); i++) {
                if (i > 0) total++;
                total += utf8Len(lines.get(i));
            }
            return total;
        }

        private static String join(List<String> lines) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < lines.size(); i++) {
                if (i > 0) sb.append('\n');
                sb.append(lines.get(i));
            }
            return sb.toString();
        }

        private static int utf8Len(String s) {
            if (s == null || s.length() == 0) return 0;
            try {
                return s.getBytes(StandardCharsets.UTF_8).length;
            } catch (Throwable t) {
                return s.length();
            }
        }

        private static int utf8Len(int cp) {
            if (cp <= 0x7F) return 1;
            if (cp <= 0x7FF) return 2;
            if (cp <= 0xFFFF) return 3;
            return 4;
        }

        private static String tailUtf8(String s, int maxBytes) {
            if (s == null || s.length() == 0 || maxBytes <= 0) return "";
            if (utf8Len(s) <= maxBytes) return s;
            int bytes = 0;
            int i = s.length();
            while (i > 0) {
                int cp = s.codePointBefore(i);
                int n = utf8Len(cp);
                if (bytes + n > maxBytes) break;
                bytes += n;
                i -= Character.charCount(cp);
            }
            return s.substring(i);
        }
    }
}
