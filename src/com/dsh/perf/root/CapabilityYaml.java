package com.dsh.perf.root;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 纯 Java 的安全 YAML 子集解析器：只把受限 YAML 转成 JSON 字符串，交给
 * {@link CapabilityPack} 做与 JSON 完全相同的严格校验。
 *
 * <p>不引入第三方库，不执行任何脚本、命令、表达式或对象构造。只支持能力包
 * schema 需要的块映射/块序列、简单标量、引号字符串、注释和单行流式
 * {@code {...}} / {@code [...]}。不支持的语法一律明确拒绝，错误信息为中文且最多 20 条；
 * 出错时 {@link Result#json} 为 null。</p>
 */
final class CapabilityYaml {
    static final int MAX_BYTES = 65536;
    private static final int MAX_ERRORS = 20;
    private static final int MAX_LABEL = 48;
    private static final int MAX_DEPTH = 48;

    private CapabilityYaml() {}

    static final class Result {
        final String json;
        final List<String> errors;

        Result(String json, List<String> errors) {
            this.json = json;
            List<String> copy = errors == null ? new ArrayList<String>() : new ArrayList<String>(errors);
            this.errors = java.util.Collections.unmodifiableList(copy);
        }

        boolean isValid() {
            return json != null && errors.isEmpty();
        }
    }

    /** 解析入口：成功时 json 非 null 且 errors 为空；失败时 json 为 null。 */
    static Result toJson(String yaml) {
        List<String> errors = new ArrayList<String>();
        try {
            return parseInternal(yaml, errors);
        } catch (YamlException e) {
            addError(errors, e.getMessage());
            return new Result(null, errors);
        } catch (Throwable t) {
            addError(errors, "YAML 解析失败：输入格式不受支持或已损坏");
            return new Result(null, errors);
        }
    }

    private static Result parseInternal(String yaml, List<String> errors) {
        if (yaml == null) {
            addError(errors, "YAML 内容为空");
            return new Result(null, errors);
        }
        byte[] bytes;
        try {
            bytes = yaml.getBytes(StandardCharsets.UTF_8);
        } catch (Throwable t) {
            addError(errors, "无法按 UTF-8 读取 YAML 内容");
            return new Result(null, errors);
        }
        if (bytes.length > MAX_BYTES) {
            addError(errors, "文件过大：UTF-8 编码为 " + bytes.length + " 字节，超过 "
                    + MAX_BYTES + " 字节");
            return new Result(null, errors);
        }

        String text = yaml;
        if (text.length() > 0 && text.charAt(0) == '\uFEFF') text = text.substring(1);
        text = text.replace("\r\n", "\n").replace('\r', '\n');

        String[] raw = text.split("\n", -1);
        List<Line> lines = new ArrayList<Line>();
        boolean sawContent = false;
        boolean sawDocStart = false;
        boolean sawDocEnd = false;

        for (int i = 0; i < raw.length; i++) {
            int no = i + 1;
            String line = raw[i];
            boolean bad = false;
            for (int k = 0; k < line.length(); k++) {
                char c = line.charAt(k);
                if (c == '\t') {
                    addError(errors, "第" + no + "行：不允许使用制表符（缩进只能用空格）");
                    bad = true;
                    break;
                }
                if (c < 0x20 || (c >= 0x7f && c <= 0x9f) || c == '\u2028' || c == '\u2029') {
                    addError(errors, "第" + no + "行：包含非法控制字符");
                    bad = true;
                    break;
                }
            }
            if (bad) continue;

            int indent = 0;
            while (indent < line.length() && line.charAt(indent) == ' ') indent++;
            String content = line.substring(indent);
            if (content.trim().length() == 0) continue;
            if (content.charAt(0) == '#') continue;
            content = rtrim(content);

            if (indent == 0) {
                if (content.equals("---") || content.startsWith("--- ")) {
                    if (content.length() > 3) {
                        String rest = content.substring(3).trim();
                        if (rest.length() > 0 && !rest.startsWith("#")) {
                            addError(errors, "第" + no + "行：不支持在文档标记 --- 后写内容");
                            continue;
                        }
                    }
                    if (sawContent || sawDocStart) {
                        addError(errors, "第" + no + "行：不支持多文档 YAML（只允许一个文档）");
                    } else {
                        sawDocStart = true;
                    }
                    continue;
                }
                if (content.equals("...")) {
                    if (!sawContent) addError(errors, "第" + no + "行：文档结束标记 ... 位置不正确");
                    sawDocEnd = true;
                    continue;
                }
                if (content.charAt(0) == '%') {
                    addError(errors, "第" + no + "行：不支持 YAML 指令（%...）");
                    continue;
                }
            }
            if (sawDocEnd) {
                addError(errors, "第" + no + "行：文档结束标记 ... 之后不能再有内容（不支持多文档）");
                continue;
            }
            sawContent = true;

            // 把“- 内容”展开成“-”加缩进内容，统一由块解析器处理；
            // "- - a" 这类紧凑嵌套序列也会被递归展开。
            int ind = indent;
            String s = content;
            boolean dashDone = false;
            while (s.startsWith("-")) {
                if (s.equals("-")) {
                    lines.add(new Line(ind, "-", no));
                    dashDone = true;
                    break;
                }
                if (s.length() > 1 && s.charAt(1) == ' ') {
                    String rest = s.substring(1);
                    int k = 0;
                    while (k < rest.length() && rest.charAt(k) == ' ') k++;
                    if (k == rest.length() || rest.charAt(k) == '#') {
                        lines.add(new Line(ind, "-", no));
                        dashDone = true;
                        break;
                    }
                    lines.add(new Line(ind, "-", no));
                    ind = ind + 1 + k;
                    s = rest.substring(k);
                    continue;
                }
                break;
            }
            if (!dashDone) lines.add(new Line(ind, s, no));
        }

        if (!errors.isEmpty()) return new Result(null, errors);
        if (lines.isEmpty()) {
            addError(errors, "YAML 内容为空，缺少顶层映射");
            return new Result(null, errors);
        }
        if (lines.get(0).indent != 0) {
            addError(errors, "第" + lines.get(0).number + "行：顶层缩进必须从第 0 列开始");
            return new Result(null, errors);
        }

        Parser parser = new Parser(lines);
        Object root = parser.parseDocument();
        if (!(root instanceof Map)) {
            addError(errors, "顶层必须是映射（key: value）");
            return new Result(null, errors);
        }
        return new Result(writeJson(root), errors);
    }

    private static void addError(List<String> errors, String message) {
        if (errors.size() >= MAX_ERRORS) return;
        errors.add(message);
    }

    private static String rtrim(String s) {
        int end = s.length();
        while (end > 0 && (s.charAt(end - 1) == ' ' || s.charAt(end - 1) == '\t')) end--;
        return s.substring(0, end);
    }

    private static String label(String text) {
        if (text == null) return "";
        int limit = Math.min(text.length(), MAX_LABEL);
        StringBuilder sb = new StringBuilder(limit + 1);
        for (int i = 0; i < limit; i++) {
            char c = text.charAt(i);
            if (c < 0x20 || (c >= 0x7f && c <= 0x9f) || c == '\u2028' || c == '\u2029') c = '?';
            sb.append(c);
        }
        if (text.length() > limit) sb.append('…');
        return sb.toString();
    }

    // ------------------------------------------------------------------ 行模型

    private static final class Line {
        final int indent;
        final String text;
        final int number;

        Line(int indent, String text, int number) {
            this.indent = indent;
            this.text = text;
            this.number = number;
        }
    }

    private static final class YamlException extends RuntimeException {
        YamlException(String message) {
            super(message);
        }
    }

    private static YamlException err(int lineNo, String message) {
        return new YamlException("第" + lineNo + "行：" + message);
    }

    private static YamlException err(Line line, String message) {
        return err(line.number, message);
    }

    // ------------------------------------------------------------------ 块解析

    private static final class Parser {
        private final List<Line> lines;
        private int idx = 0;
        private int depth = 0;

        Parser(List<Line> lines) {
            this.lines = lines;
        }

        Object parseDocument() {
            Object root = parseNode(lines.get(0).indent);
            if (idx < lines.size()) {
                throw err(lines.get(idx), "缩进不一致或存在多余内容");
            }
            return root;
        }

        private Object parseNode(int indent) {
            if (++depth > MAX_DEPTH) {
                depth--;
                throw err(lines.get(Math.min(idx, lines.size() - 1)), "嵌套层级过深（最多 "
                        + MAX_DEPTH + " 层）");
            }
            try {
                if (idx >= lines.size()) throw err(lines.get(lines.size() - 1), "内容意外结束");
                Line line = lines.get(idx);
                if (line.indent != indent) {
                    throw err(line, "缩进不一致：第 " + line.indent + " 列缩进与预期 " + indent + " 列不符");
                }
                if (line.text.equals("-")) return parseSequence(indent);
                if (line.text.startsWith("{") || line.text.startsWith("[")) {
                    idx++;
                    return new Flow(line.text, line.number).parse();
                }
                int sep = findMapSep(line.text);
                if (sep == -2) {
                    if (line.text.startsWith("\"") || line.text.startsWith("'")) {
                        idx++;
                        return parseValueToken(line.text, line.number);
                    }
                    sep = -1;
                }
                if (sep >= 0) return parseMapping(indent);
                idx++;
                return parseValueToken(line.text, line.number);
            } finally {
                depth--;
            }
        }

        private Map<String, Object> parseMapping(int indent) {
            LinkedHashMap<String, Object> map = new LinkedHashMap<String, Object>();
            LinkedHashMap<String, Integer> keyLines = new LinkedHashMap<String, Integer>();
            while (idx < lines.size()) {
                Line line = lines.get(idx);
                if (line.indent < indent) break;
                if (line.indent > indent) {
                    throw err(line, "缩进不一致：多余缩进（映射应为 " + indent + " 列，实际 "
                            + line.indent + " 列）");
                }
                if (line.text.equals("-")) {
                    throw err(line, "缩进不一致：映射位置出现了序列项 “-”");
                }
                int sep = findMapSep(line.text);
                if (sep == -2) throw err(line, "键的引号未闭合");
                if (sep < 0) throw err(line, "缺少 “:” 分隔符，无法解析为映射项");
                String keyPart = line.text.substring(0, sep).trim();
                String valuePart = line.text.substring(sep + 1).trim();
                String key = parseKey(keyPart, line);
                if (keyLines.containsKey(key)) {
                    throw err(line, "重复的键 “" + label(key) + "”（首次出现在第 "
                            + keyLines.get(key).intValue() + " 行）");
                }
                keyLines.put(key, Integer.valueOf(line.number));
                idx++;

                if (valuePart.startsWith("#")) valuePart = "";
                Object value;
                if (valuePart.length() == 0) {
                    if (idx < lines.size()) {
                        Line next = lines.get(idx);
                        if (next.indent > indent) {
                            value = parseNode(next.indent);
                        } else if (next.indent == indent && next.text.equals("-")) {
                            value = parseSequence(indent);
                        } else {
                            value = null;
                        }
                    } else {
                        value = null;
                    }
                } else {
                    value = parseValueToken(valuePart, line.number);
                }
                map.put(key, value);
            }
            return map;
        }

        private List<Object> parseSequence(int indent) {
            List<Object> list = new ArrayList<Object>();
            while (idx < lines.size()) {
                Line line = lines.get(idx);
                if (line.indent < indent) break;
                if (line.indent > indent) {
                    throw err(line, "缩进不一致：序列项前出现多余缩进（序列为 " + indent
                            + " 列，实际 " + line.indent + " 列）");
                }
                if (!line.text.equals("-")) break;
                idx++;
                Object item;
                if (idx < lines.size() && lines.get(idx).indent > indent) {
                    item = parseNode(lines.get(idx).indent);
                } else {
                    item = null;
                }
                list.add(item);
            }
            return list;
        }
    }

    /**
     * 查找映射分隔冒号：返回下标；-1 表示没有；-2 表示键位置的引号未闭合。
     * 只在引号外、流式括号深度为 0、且冒号后是行尾或空格时才算分隔符。
     */
    private static int findMapSep(String text) {
        int depth = 0;
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '#' && (i == 0 || text.charAt(i - 1) == ' ')) return -1;
            if (c == '\'' || c == '"') {
                if (i == 0 || isTokenStart(text.charAt(i - 1))) {
                    int end = scanQuoted(text, i);
                    if (end < 0) return -2;
                    i = end;
                    continue;
                }
            }
            if (c == '{' || c == '[') depth++;
            else if (c == '}' || c == ']') {
                if (depth > 0) depth--;
            } else if (c == ':' && depth == 0) {
                if (i + 1 == text.length() || text.charAt(i + 1) == ' ') return i;
            }
            i++;
        }
        return -1;
    }

    private static boolean isTokenStart(char c) {
        return c == ' ' || c == ':' || c == ',' || c == '[' || c == '{';
    }

    /** 从引号起始位置扫描到闭合引号之后；返回结束下标，未闭合返回 -1。 */
    private static int scanQuoted(String s, int start) {
        char q = s.charAt(start);
        int i = start + 1;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (q == '\'') {
                if (c == '\'') {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '\'') {
                        i += 2;
                        continue;
                    }
                    return i + 1;
                }
                i++;
            } else {
                if (c == '\\') {
                    i += 2;
                    continue;
                }
                if (c == '"') return i + 1;
                i++;
            }
        }
        return -1;
    }

    private static final class Token {
        final String value;
        final int end;

        Token(String value, int end) {
            this.value = value;
            this.end = end;
        }
    }

    private static Token parseQuotedToken(String s, int start, int lineNo) {
        char q = s.charAt(start);
        StringBuilder sb = new StringBuilder();
        int i = start + 1;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (q == '\'') {
                if (c == '\'') {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '\'') {
                        sb.append('\'');
                        i += 2;
                        continue;
                    }
                    return new Token(sb.toString(), i + 1);
                }
                sb.append(c);
                i++;
            } else {
                if (c == '"') return new Token(sb.toString(), i + 1);
                if (c == '\\') {
                    if (i + 1 >= s.length()) {
                        throw err(lineNo, "双引号字符串以未完成的转义结尾");
                    }
                    char e = s.charAt(i + 1);
                    if (e == '"') {
                        sb.append('"');
                        i += 2;
                    } else if (e == '\\') {
                        sb.append('\\');
                        i += 2;
                    } else if (e == '/') {
                        sb.append('/');
                        i += 2;
                    } else if (e == 'b') {
                        sb.append('\b');
                        i += 2;
                    } else if (e == 'f') {
                        sb.append('\f');
                        i += 2;
                    } else if (e == 'n') {
                        sb.append('\n');
                        i += 2;
                    } else if (e == 'r') {
                        sb.append('\r');
                        i += 2;
                    } else if (e == 't') {
                        sb.append('\t');
                        i += 2;
                    } else if (e == '0') {
                        sb.append('\0');
                        i += 2;
                    } else if (e == 'u') {
                        if (i + 6 > s.length()) throw err(lineNo, "\\u 转义不完整");
                        String hex = s.substring(i + 2, i + 6);
                        int code;
                        try {
                            code = Integer.parseInt(hex, 16);
                        } catch (NumberFormatException nfe) {
                            throw err(lineNo, "\\u 转义含非十六进制字符");
                        }
                        if (hex.length() != 4) throw err(lineNo, "\\u 转义必须为 4 位十六进制");
                        if (code >= 0xD800 && code <= 0xDFFF) {
                            throw err(lineNo, "不支持代理项转义，请直接使用 UTF-8 字符");
                        }
                        sb.append((char) code);
                        i += 6;
                    } else {
                        throw err(lineNo, "不支持的转义序列 \\" + e);
                    }
                } else {
                    sb.append(c);
                    i++;
                }
            }
        }
        throw err(lineNo, "字符串引号未闭合");
    }

    private static String parseKey(String keyPart, Line line) {
        if (keyPart.length() == 0) throw err(line, "键不能为空");
        char c = keyPart.charAt(0);
        if (c == '"' || c == '\'') {
            Token t = parseQuotedToken(keyPart, 0, line.number);
            String rest = keyPart.substring(t.end).trim();
            if (rest.length() > 0 && !rest.startsWith("#")) {
                throw err(line, "键的引号后有多余内容");
            }
            if (t.value.length() == 0) throw err(line, "键不能为空");
            return t.value;
        }
        checkPlainUnsafe(keyPart, line.number);
        return keyPart.trim();
    }

    private static void checkPlainUnsafe(String s, int lineNo) {
        if (s.length() == 0) throw err(lineNo, "值为空");
        char c0 = s.charAt(0);
        if (c0 == '&' || c0 == '*') {
            throw err(lineNo, "不支持锚点/别名（& 或 *）；如确需该字符请使用引号字符串");
        }
        if (c0 == '!') {
            throw err(lineNo, "不支持标签或自定义类型（!）；如确需该字符请使用引号字符串");
        }
        if (c0 == '|' || c0 == '>') {
            throw err(lineNo, "不支持块标量（| 或 >）；请使用单行字符串");
        }
        if (c0 == '@' || c0 == '`') {
            throw err(lineNo, "包含不支持的保留字符（@ 或 `）");
        }
        if (c0 == '%') {
            throw err(lineNo, "不支持 YAML 指令或 % 开头的未加引号值");
        }
        if (c0 == '?' && (s.length() == 1 || s.charAt(1) == ' ')) {
            throw err(lineNo, "不支持显式键/复杂键（?）");
        }
        if (c0 == ',' || c0 == ']' || c0 == '}' || c0 == ':' || c0 == '[' || c0 == '{') {
            throw err(lineNo, "值以不支持的保留字符开头");
        }
        if (s.startsWith("- ")) throw err(lineNo, "不支持的序列/标量写法");
        if (s.indexOf('&') >= 0 || s.indexOf('*') >= 0) {
            throw err(lineNo, "不支持锚点/别名（& 或 *）；如确需该字符请使用引号字符串");
        }
    }

    private static Object parseValueToken(String text, int lineNo) {
        String s = text.trim();
        if (s.length() == 0) return null;
        char c0 = s.charAt(0);
        if (c0 == '"' || c0 == '\'') {
            Token t = parseQuotedToken(s, 0, lineNo);
            String rest = s.substring(t.end).trim();
            if (rest.length() > 0 && !rest.startsWith("#")) {
                throw err(lineNo, "引号字符串后有多余内容（多行字符串不受支持）");
            }
            return t.value;
        }
        if (c0 == '{' || c0 == '[') return new Flow(s, lineNo).parse();
        return parsePlain(s, lineNo);
    }

    private static Object parsePlain(String text, int lineNo) {
        String s = text.trim();
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '#' && (i == 0 || s.charAt(i - 1) == ' ')) {
                s = s.substring(0, i).trim();
                break;
            }
        }
        if (s.length() == 0) return null;
        checkPlainUnsafe(s, lineNo);
        if ("null".equals(s)) return null;
        if ("true".equals(s)) return Boolean.TRUE;
        if ("false".equals(s)) return Boolean.FALSE;
        if (s.matches("[+-]?[0-9]+")) {
            try {
                String digits = s.charAt(0) == '+' ? s.substring(1) : s;
                return new BigInteger(digits);
            } catch (NumberFormatException ignored) {
                // 极端异常时按字符串处理，不执行任何转换。
            }
        }
        return s;
    }

    // ------------------------------------------------------------------ 流式解析

    private static final class Flow {
        private final String s;
        private final int lineNo;
        private int i = 0;
        private int depth = 0;

        Flow(String s, int lineNo) {
            this.s = s;
            this.lineNo = lineNo;
        }

        Object parse() {
            skipWs();
            Object value = value();
            skipWs();
            if (i < s.length()) {
                char c = s.charAt(i);
                if (c == '#' && (i == 0 || s.charAt(i - 1) == ' ')) {
                    i = s.length();
                } else {
                    throw err(lineNo, "流式写法末尾有多余内容");
                }
            }
            return value;
        }

        private void skipWs() {
            while (i < s.length() && s.charAt(i) == ' ') i++;
        }

        private Object value() {
            skipWs();
            if (i >= s.length()) throw err(lineNo, "流式写法未闭合");
            char c = s.charAt(i);
            if (c == '{') return map();
            if (c == '[') return list();
            if (c == '"' || c == '\'') {
                Token t = parseQuotedToken(s, i, lineNo);
                i = t.end;
                return t.value;
            }
            int start = i;
            while (i < s.length()) {
                char ch = s.charAt(i);
                if (ch == ',' || ch == ']' || ch == '}' || ch == '[' || ch == '{') break;
                if (ch == '#' && i > start && s.charAt(i - 1) == ' ') break;
                i++;
            }
            String token = s.substring(start, i).trim();
            if (token.length() == 0) throw err(lineNo, "流式写法缺少值");
            return parsePlain(token, lineNo);
        }

        private Map<String, Object> map() {
            if (++depth > MAX_DEPTH) {
                depth--;
                throw err(lineNo, "流式嵌套层级过深（最多 " + MAX_DEPTH + " 层）");
            }
            try {
                return mapBody();
            } finally {
                depth--;
            }
        }

        private Map<String, Object> mapBody() {
            i++; // '{'
            LinkedHashMap<String, Object> map = new LinkedHashMap<String, Object>();
            skipWs();
            if (i < s.length() && s.charAt(i) == '}') {
                i++;
                return map;
            }
            while (true) {
                skipWs();
                if (i >= s.length()) throw err(lineNo, "流式映射未闭合（缺少 }）");
                char c = s.charAt(i);
                if (c == '}') {
                    i++;
                    break;
                }
                String key;
                if (c == '"' || c == '\'') {
                    Token t = parseQuotedToken(s, i, lineNo);
                    key = t.value;
                    i = t.end;
                } else {
                    int start = i;
                    while (i < s.length()) {
                        char ch = s.charAt(i);
                        if (ch == ':' || ch == ',' || ch == '}' || ch == '#' || ch == '[' || ch == '{') break;
                        i++;
                    }
                    key = s.substring(start, i).trim();
                    if (key.length() == 0) throw err(lineNo, "流式映射的键不能为空");
                    checkPlainUnsafe(key, lineNo);
                }
                skipWs();
                if (i >= s.length() || s.charAt(i) != ':') {
                    throw err(lineNo, "流式映射缺少 “:” 分隔符");
                }
                i++;
                Object v = value();
                if (map.containsKey(key)) {
                    throw err(lineNo, "重复的键 “" + label(key) + "”");
                }
                map.put(key, v);
                skipWs();
                if (i >= s.length()) throw err(lineNo, "流式映射未闭合（缺少 }）");
                char n = s.charAt(i);
                if (n == ',') {
                    i++;
                    skipWs();
                    if (i < s.length() && s.charAt(i) == '}') {
                        i++;
                        break;
                    }
                    continue;
                }
                if (n == '}') {
                    i++;
                    break;
                }
                throw err(lineNo, "流式映射格式错误：缺少 “,” 或 “}”");
            }
            return map;
        }

        private List<Object> list() {
            if (++depth > MAX_DEPTH) {
                depth--;
                throw err(lineNo, "流式嵌套层级过深（最多 " + MAX_DEPTH + " 层）");
            }
            try {
                return listBody();
            } finally {
                depth--;
            }
        }

        private List<Object> listBody() {
            i++; // '['
            List<Object> list = new ArrayList<Object>();
            skipWs();
            if (i < s.length() && s.charAt(i) == ']') {
                i++;
                return list;
            }
            while (true) {
                skipWs();
                if (i >= s.length()) throw err(lineNo, "流式序列未闭合（缺少 ]）");
                if (s.charAt(i) == ']') {
                    i++;
                    break;
                }
                list.add(value());
                skipWs();
                if (i >= s.length()) throw err(lineNo, "流式序列未闭合（缺少 ]）");
                char n = s.charAt(i);
                if (n == ',') {
                    i++;
                    skipWs();
                    if (i < s.length() && s.charAt(i) == ']') {
                        i++;
                        break;
                    }
                    continue;
                }
                if (n == ']') {
                    i++;
                    break;
                }
                throw err(lineNo, "流式序列格式错误：缺少 “,” 或 “]”");
            }
            return list;
        }
    }

    // ------------------------------------------------------------------ JSON 输出

    private static String writeJson(Object value) {
        StringBuilder sb = new StringBuilder();
        writeValue(value, sb);
        return sb.toString();
    }

    private static void writeValue(Object value, StringBuilder sb) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof Boolean) {
            sb.append(((Boolean) value).booleanValue() ? "true" : "false");
        } else if (value instanceof BigInteger) {
            sb.append(value.toString());
        } else if (value instanceof String) {
            writeString((String) value, sb);
        } else if (value instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) value;
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                writeString(String.valueOf(entry.getKey()), sb);
                sb.append(':');
                writeValue(entry.getValue(), sb);
            }
            sb.append('}');
        } else if (value instanceof List) {
            List<?> list = (List<?>) value;
            sb.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(',');
                writeValue(list.get(i), sb);
            }
            sb.append(']');
        } else {
            throw new IllegalStateException("不支持的内部值类型");
        }
    }

    private static void writeString(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') sb.append("\\\"");
            else if (c == '\\') sb.append("\\\\");
            else if (c == '\b') sb.append("\\b");
            else if (c == '\f') sb.append("\\f");
            else if (c == '\n') sb.append("\\n");
            else if (c == '\r') sb.append("\\r");
            else if (c == '\t') sb.append("\\t");
            else if (c < 0x20 || (c >= 0x7f && c <= 0x9f) || c == '\u2028' || c == '\u2029') {
                sb.append("\\u");
                String hex = Integer.toHexString(c);
                for (int pad = hex.length(); pad < 4; pad++) sb.append('0');
                sb.append(hex);
            } else {
                sb.append(c);
            }
        }
        sb.append('"');
    }
}
