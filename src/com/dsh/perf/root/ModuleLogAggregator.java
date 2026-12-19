package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 纯本地的模块日志过滤与聚合：给定模块 id/名称和一段原始 logcat/dmesg 文本，
 * 按行匹配、去重、附少量上下文，并输出简单计数与严重级别。
 *
 * <p>运行时采集只执行两条固定只读命令：{@code logcat -d -t 2000} 或 {@code dmesg}，
 * 经现有 RootBridge 逻辑通道执行；不会执行任何模块脚本，也不读取模块私有日志文件。</p>
 *
 * <p>这只是对“本次采集到的一段文本”的过滤结果，不代表能读到模块的全部日志；
 * 采集命令本身、输入行数、输出行数或单行长度超限时都会在 notice 中标注“采集受限”，
 * 没有匹配行时会明确标注“未发现”。对外展示/导出的 text()/exportText() 会通过
 * PrivacyRedact 隐藏常见设备标识，但不保证覆盖全部敏感信息。</p>
 */
final class ModuleLogAggregator {
    static final int MAX_INPUT_LINES = 5000;
    static final int MAX_OUTPUT_LINES = 400;
    static final int MAX_LINE_CHARS = 1000;
    static final int MAX_CONTEXT = 3;
    static final int DEFAULT_CONTEXT = 1;
    static final int LOGCAT_TAIL_LINES = 2000;
    static final int ROOT_OUTPUT_LIMIT = 512 * 1024;

    static final String SOURCE_LOGCAT = "logcat";
    static final String SOURCE_DMESG = "dmesg";

    private static final String[] ERROR_TOKENS = {
            " fatal", " error", "error:", " e/", " e ", "exception", "failed", "failure",
            "denied", "panic", "oops", "segfault", "crash", "anr in", "bug:"
    };
    private static final String[] WARN_TOKENS = {
            " warn", "warning", " w/", " w ", "deprecated"
    };
    private static final String[] INFO_TOKENS = {
            " info", " i/", " i "
    };
    private static final String[] DEBUG_TOKENS = {
            " debug", " d/", " d ", "verbose", " v/", " v "
    };

    private ModuleLogAggregator() {}

    /** 一条输出行；上下文行的 severity 为 "context"。 */
    static final class Hit {
        final int lineNumber;
        final String text;
        final boolean matched;
        final String severity;

        Hit(int lineNumber, String text, boolean matched, String severity) {
            this.lineNumber = lineNumber;
            this.text = text == null ? "" : text;
            this.matched = matched;
            this.severity = severity == null ? "unknown" : severity;
        }
    }

    /** 聚合结果；所有字段都不能被调用方修改。 */
    static final class Result {
        final String moduleId;
        final String moduleName;
        final String source;
        final boolean captureOk;
        final boolean found;
        /** 采集命令、输入/输出/单行上限导致结果不完整时为 true。 */
        final boolean limited;
        /** 输出行数或单行因上限被截断时为 true。 */
        final boolean truncated;
        final String notice;
        final int scannedLines;
        final int matchedLines;
        final int uniqueMatchedLines;
        final int duplicatesRemoved;
        final int returnedLines;
        final int errorCount;
        final int warningCount;
        final int infoCount;
        final int debugCount;
        final int unknownCount;
        final List<Hit> hits;

        Result(String moduleId, String moduleName, String source, boolean captureOk,
               boolean found, boolean limited, boolean truncated, String notice,
               int scannedLines, int matchedLines, int uniqueMatchedLines,
               int duplicatesRemoved, int returnedLines, int errorCount, int warningCount,
               int infoCount, int debugCount, int unknownCount, List<Hit> hits) {
            this.moduleId = moduleId == null ? "" : moduleId;
            this.moduleName = moduleName == null ? "" : moduleName;
            this.source = source == null ? "" : source;
            this.captureOk = captureOk;
            this.found = found;
            this.limited = limited;
            this.truncated = truncated;
            this.notice = notice == null ? "" : notice;
            this.scannedLines = scannedLines;
            this.matchedLines = matchedLines;
            this.uniqueMatchedLines = uniqueMatchedLines;
            this.duplicatesRemoved = duplicatesRemoved;
            this.returnedLines = returnedLines;
            this.errorCount = errorCount;
            this.warningCount = warningCount;
            this.infoCount = infoCount;
            this.debugCount = debugCount;
            this.unknownCount = unknownCount;
            this.hits = Collections.unmodifiableList(new ArrayList<Hit>(hits));
        }

        /** 按行输出（含上下文）的原始文本；仅用于内部处理，对外展示/导出请用 {@link #text()}。 */
        String rawText() {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < hits.size(); i++) {
                if (i > 0) b.append('\n');
                b.append(hits.get(i).text);
            }
            return b.toString();
        }

        /** 按行输出（含上下文），已用 PrivacyRedact 隐藏常见设备标识；不含额外标记。 */
        String text() {
            return PrivacyRedact.redact(rawText());
        }

        /** 可直接复制/导出的脱敏文本：带模块、来源、范围说明。 */
        String exportText() {
            StringBuilder b = new StringBuilder();
            b.append("模块日志（已脱敏，不能保证覆盖全部敏感信息）\n");
            b.append("模块：").append(moduleId);
            if (moduleName.length() > 0) b.append(" / ").append(moduleName);
            b.append("\n来源：").append(source).append('\n');
            b.append("范围：").append(notice).append('\n');
            b.append("---\n");
            b.append(text());
            return b.toString();
        }
    }

    static boolean isSupportedSource(String source) {
        return SOURCE_LOGCAT.equals(source) || SOURCE_DMESG.equals(source);
    }

    /** 默认上限：扫描 5000 行、前后各 1 行上下文、最多输出 400 行。 */
    static Result aggregate(String moduleId, String moduleName, String source, String raw) {
        return aggregate(moduleId, moduleName, source, raw,
                MAX_INPUT_LINES, DEFAULT_CONTEXT, MAX_OUTPUT_LINES);
    }

    /** 纯本地过滤入口；不执行任何命令、不访问设备。 */
    static Result aggregate(String moduleId, String moduleName, String source, String raw,
                            int maxInputLines, int context, int maxOutputLines) {
        return analyze(moduleId, moduleName, source, raw, maxInputLines, context,
                maxOutputLines, true, "");
    }

    /**
     * 运行时采集入口。只执行固定只读命令（logcat -d -t 2000 或 dmesg），
     * 再交给本地过滤；执行失败时 captureOk=false，不会谎称“未发现”。
     */
    static Result capture(String moduleId, String moduleName, String source) {
        String src = source == null ? "" : source;
        if (!isSupportedSource(src)) {
            return failure(moduleId, moduleName, src,
                    "不支持的日志来源；只允许 logcat 或 dmesg。未执行任何命令。", false);
        }
        if (isEmpty(moduleId) && isEmpty(moduleName)) {
            return failure(moduleId, moduleName, src,
                    "缺少模块 id 或名称，拒绝在无过滤条件下扫描日志；未执行任何命令。", false);
        }
        String command;
        String captureWarning;
        if (SOURCE_LOGCAT.equals(src)) {
            command = "logcat -d -t " + LOGCAT_TAIL_LINES;
            captureWarning = "logcat 仅采集末尾 " + LOGCAT_TAIL_LINES + " 行";
        } else {
            command = "dmesg";
            captureWarning = "dmesg 受内核环形缓冲与现有 Root 通道输出上限约束";
        }
        RootBridge.CmdResult r;
        try {
            r = RootBridge.runRoot(command, 30000);
        } catch (Throwable e) {
            return failure(moduleId, moduleName, src, "采集失败（" + command + " 执行异常："
                    + e.getClass().getSimpleName() + "）；无法判断模块是否有日志。", false);
        }
        if (r == null) {
            return failure(moduleId, moduleName, src,
                    "采集失败（没有可用的 Root 通道，未执行其他命令）；无法判断模块是否有日志。", false);
        }
        if (r.timedOut) {
            return failure(moduleId, moduleName, src,
                    "采集失败（" + command + " 超时）；无法判断模块是否有日志。", false);
        }
        if (r.code != 0) {
            return failure(moduleId, moduleName, src,
                    "采集失败（" + command + " 退出码 " + r.code + "）；无法判断模块是否有日志。", false);
        }
        String output = r.out == null ? "" : r.out;
        if (output.length() >= ROOT_OUTPUT_LIMIT) {
            captureWarning += "；Root 通道输出达到 " + ROOT_OUTPUT_LIMIT + " 字符上限";
        }
        return analyze(moduleId, moduleName, src, output,
                MAX_INPUT_LINES, DEFAULT_CONTEXT, MAX_OUTPUT_LINES, true, captureWarning);
    }

    private static Result analyze(String moduleId, String moduleName, String source, String raw,
                                  int maxInputLines, int context, int maxOutputLines,
                                  boolean captureOk, String captureWarning) {
        String src = source == null ? "" : source;
        if (!isSupportedSource(src)) {
            return failure(moduleId, moduleName, src,
                    "不支持的日志来源；只允许 logcat 或 dmesg。未执行任何命令。", false);
        }
        if (isEmpty(moduleId) && isEmpty(moduleName)) {
            return failure(moduleId, moduleName, src,
                    "缺少模块 id 或名称，拒绝在无过滤条件下扫描日志。", false);
        }
        int inLimit = clamp(maxInputLines, 1, MAX_INPUT_LINES);
        int outLimit = clamp(maxOutputLines, 1, MAX_OUTPUT_LINES);
        int ctx = clamp(context, 0, MAX_CONTEXT);

        List<String> terms = terms(moduleId, moduleName);
        boolean shortTerm = false;
        for (int i = 0; i < terms.size(); i++) {
            if (terms.get(i).length() < 2) shortTerm = true;
        }

        String[] all = splitLines(raw);
        int start = 0;
        boolean inputCut = false;
        if (all.length > inLimit) {
            start = all.length - inLimit;
            inputCut = true;
        }
        int scanned = all.length - start;

        Set<Integer> matched = new HashSet<Integer>();
        Set<String> matchedTexts = new HashSet<String>();
        Map<Integer, String> severityByIndex = new TreeMap<Integer, String>();
        Set<String> seen = new HashSet<String>();
        int matchedLines = 0;
        int duplicates = 0;
        int errors = 0, warnings = 0, infos = 0, debugs = 0, unknowns = 0;

        for (int i = 0; i < scanned; i++) {
            String line = all[start + i];
            if (!matches(line, terms)) continue;
            matchedLines++;
            if (!seen.add(line)) {
                duplicates++;
                continue;
            }
            matched.add(i);
            matchedTexts.add(line);
            String sev = classify(line);
            severityByIndex.put(i, sev);
            if ("error".equals(sev)) errors++;
            else if ("warning".equals(sev)) warnings++;
            else if ("info".equals(sev)) infos++;
            else if ("debug".equals(sev)) debugs++;
            else unknowns++;
        }

        TreeSet<Integer> indices = new TreeSet<Integer>();
        for (Integer i : matched) {
            int from = Math.max(0, i - ctx);
            int to = Math.min(scanned - 1, i + ctx);
            for (int j = from; j <= to; j++) indices.add(j);
        }

        List<Hit> hits = new ArrayList<Hit>();
        Set<String> emittedTexts = new HashSet<String>();
        boolean outputCut = false;
        boolean lineCut = false;
        for (Integer idx : indices) {
            if (hits.size() >= outLimit) {
                outputCut = true;
                break;
            }
            String rawLine = all[start + idx];
            boolean isMatch = matched.contains(idx);
            // 去重：匹配行只保留首次出现；上下文行若与任一匹配行正文相同则不再重复输出。
            if (!isMatch && (matchedTexts.contains(rawLine) || emittedTexts.contains(rawLine))) {
                continue;
            }
            String text = rawLine;
            if (text.length() > MAX_LINE_CHARS) {
                text = text.substring(0, MAX_LINE_CHARS) + "…";
                lineCut = true;
            }
            String sev = isMatch ? severityByIndex.get(idx) : "context";
            if (sev == null) sev = "unknown";
            emittedTexts.add(rawLine);
            hits.add(new Hit(start + idx + 1, text, isMatch, sev));
        }

        boolean limited = !captureOk || inputCut || outputCut || lineCut
                || (captureWarning != null && captureWarning.length() > 0);
        boolean truncated = outputCut || lineCut;
        boolean found = matchedLines > 0;

        List<String> notes = new ArrayList<String>();
        if (!found) {
            notes.add("未发现与模块 id/名称匹配的日志行");
        }
        if (captureWarning != null && captureWarning.length() > 0) {
            notes.add("采集受限：" + captureWarning);
        }
        if (inputCut) {
            notes.add("采集受限：输入共 " + all.length + " 行，仅扫描末尾 " + scanned + " 行");
        }
        if (outputCut) {
            notes.add("采集受限：输出超过 " + outLimit + " 行，已截断");
        }
        if (lineCut) {
            notes.add("采集受限：部分行超过 " + MAX_LINE_CHARS + " 字符，已截断");
        }
        if (shortTerm) {
            notes.add("过滤词过短（少于 2 字符），结果可能包含较多无关行");
        }
        notes.add("范围：仅基于本次提供的 " + src + " 文本按模块 id/名称过滤，"
                + "不代表该模块的全部日志。");
        String notice = join(notes, "；");

        return new Result(moduleId, moduleName, src, captureOk, found, limited, truncated,
                notice, scanned, matchedLines, matchedLines - duplicates, duplicates,
                hits.size(), errors, warnings, infos, debugs, unknowns, hits);
    }

    private static Result failure(String moduleId, String moduleName, String source,
                                  String notice, boolean captureOk) {
        return new Result(moduleId, moduleName, source, captureOk, false, true, false,
                notice + "；范围：仅支持本次固定只读采集的 logcat/dmesg 文本。",
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                Collections.<Hit>emptyList());
    }

    private static List<String> terms(String moduleId, String moduleName) {
        List<String> list = new ArrayList<String>();
        addTerm(list, moduleId);
        addTerm(list, moduleName);
        return list;
    }

    private static void addTerm(List<String> list, String value) {
        if (value == null) return;
        String t = value.trim().toLowerCase(Locale.ROOT);
        if (t.length() > 0 && !list.contains(t)) list.add(t);
    }

    private static boolean matches(String line, List<String> terms) {
        if (line == null) return false;
        String lower = line.toLowerCase(Locale.ROOT);
        for (int i = 0; i < terms.size(); i++) {
            if (lower.contains(terms.get(i))) return true;
        }
        return false;
    }

    static String classify(String line) {
        if (line == null) return "unknown";
        String lower = line.toLowerCase(Locale.ROOT);
        if (containsAny(lower, ERROR_TOKENS)) return "error";
        if (containsAny(lower, WARN_TOKENS)) return "warning";
        if (containsAny(lower, INFO_TOKENS)) return "info";
        if (containsAny(lower, DEBUG_TOKENS)) return "debug";
        return "unknown";
    }

    private static boolean containsAny(String text, String[] tokens) {
        for (int i = 0; i < tokens.length; i++) {
            if (text.contains(tokens[i])) return true;
        }
        return false;
    }

    private static String[] splitLines(String raw) {
        if (raw == null || raw.length() == 0) return new String[0];
        String s = raw.replace("\r\n", "\n").replace('\r', '\n');
        String[] parts = s.split("\n", -1);
        int length = parts.length;
        if (length > 0 && parts[length - 1].length() == 0) length--;
        String[] out = new String[length];
        System.arraycopy(parts, 0, out, 0, length);
        return out;
    }

    private static String join(List<String> items, String sep) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) b.append(sep);
            b.append(items.get(i));
        }
        return b.toString();
    }

    private static boolean isEmpty(String s) {
        return s == null || s.trim().length() == 0;
    }

    private static int clamp(int value, int min, int max) {
        if (value < min) return min;
        if (value > max) return max;
        return value;
    }
}
