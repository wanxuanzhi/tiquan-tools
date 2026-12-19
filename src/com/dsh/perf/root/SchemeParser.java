package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析 awesome-temporary-root 的 docs/devices/&lt;brand&gt;.md（纯 JVM，可单测）。
 *
 * 规则刻意保守：
 * - 只解析 Markdown 表格（表头 + 分隔行），普通说明段落一律跳过；
 * - 忽略 YAML frontmatter 和围栏代码块中的表格；
 * - 表格第一列表头必须是 Device/Model/机型/设备/型号，避免把 “Status | Meaning”
 *   之类的说明表当成方案；
 * - 兼容 “Device / status | Model or codename | Build or kernel / loader”、
 *   “Model / status | Supported build | KMI”、“Device / status | Model | Kernel / loader”等；
 * - “Upstream kernel profiles” 表（Device | Kernel (uname -r)）也会解析成
 *   kind=profile、status=Upstream profile 的方案，绝不把它当成实测成功。
 */
public final class SchemeParser {
    /** Upstream kernel profiles 表的虚拟状态。 */
    public static final String STATUS_UPSTREAM_PROFILE = "Upstream profile";

    private static final Pattern MD_LINK_RE = Pattern.compile(
            "!?\\[([^\\]]*)\\]\\(\\s*([^)\\s]+)(?:\\s+\"[^\"]*\")?\\s*\\)");
    private static final Pattern AUTOLINK_RE = Pattern.compile("<((?:https?|ftp)://[^>\\s]+)>");
    private static final Pattern BR_RE = Pattern.compile("(?i)<br\\s*/?>");
    private static final Pattern KBD_BLOCK_RE = Pattern.compile("(?is)<kbd[^>]*>.*?</kbd>");
    private static final Pattern KBD_OPEN_RE = Pattern.compile("(?is)<kbd[^>]*>");
    private static final Pattern KBD_CLOSE_RE = Pattern.compile("(?is)</kbd>");
    private static final Pattern TAG_RE = Pattern.compile("</?[A-Za-z][^>]*>");
    private static final Pattern KBD_FIRST_RE = Pattern.compile("(?is)<kbd[^>]*>(.*?)</kbd>");
    private static final Pattern LOADER_RE = Pattern.compile("(?i)\\bLoaders?\\s*:");
    private static final Pattern SOURCE_LINK_RE = Pattern.compile("(?i)\\[(?:source|来源)[^\\]]*\\]\\([^)]*\\)");
    private static final Pattern SEP_CELL_RE = Pattern.compile("^:?-+:?$");
    private static final Pattern BOLD_RE = Pattern.compile("\\*\\*([^*]+)\\*\\*");
    private static final Pattern MD_ESCAPE_RE = Pattern.compile("\\\\([\\\\`*_{}\\[\\]()#+\\-.!|>])");
    private static final Pattern MULTI_SPACE_RE = Pattern.compile("[ \\t]+");

    private SchemeParser() {}

    /**
     * 解析一份品牌文档。
     *
     * @param brandId    品牌 id（如 xiaomi）
     * @param brandName  品牌显示名（如 小米 / Redmi / POCO）
     * @param pageUrl    该文档的来源 URL，会写入每个 Scheme.sourceUrl
     * @param markdown   文档 Markdown 原文
     * @return 文档顺序的方案列表；解析不到表格时返回空列表
     */
    public static List<Scheme> parse(String brandId, String brandName, String pageUrl, String markdown) {
        List<Scheme> out = new ArrayList<Scheme>();
        if (markdown == null || markdown.trim().length() == 0) return out;
        String text = markdown.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = text.split("\n", -1);

        int start = 0;
        // 跳过 YAML frontmatter（避免把 description 里的内容当正文段落）。
        if (lines.length > 0 && lines[0].trim().equals("---")) {
            for (int j = 1; j < lines.length; j++) {
                if (lines[j].trim().equals("---")) {
                    start = j + 1;
                    break;
                }
            }
        }

        String section = "";
        String lastParagraph = "";
        StringBuilder para = new StringBuilder();
        String fence = null; // 围栏代码块标记，如 ``` 或 ~~~
        int i = start;
        while (i < lines.length) {
            String line = lines[i];
            String trimmed = line.trim();

            if (fence == null) {
                String f = fenceOf(trimmed);
                if (f != null) {
                    fence = f;
                    para.setLength(0);
                    i++;
                    continue;
                }
            } else {
                if (trimmed.startsWith(fence)) fence = null;
                i++;
                continue;
            }

            if (trimmed.length() == 0) {
                if (para.length() > 0) {
                    lastParagraph = para.toString().trim();
                    para.setLength(0);
                }
                i++;
                continue;
            }

            if (trimmed.startsWith("#")) {
                if (para.length() > 0) {
                    lastParagraph = para.toString().trim();
                    para.setLength(0);
                }
                section = headingText(trimmed);
                lastParagraph = "";
                i++;
                continue;
            }

            // 表格：当前行 + 下一行必须是分隔行。
            if (trimmed.startsWith("|") && i + 1 < lines.length && isSeparatorLine(lines[i + 1])) {
                if (para.length() > 0) {
                    lastParagraph = para.toString().trim();
                    para.setLength(0);
                }
                List<String> header = splitRow(trimmed);
                int j = i + 2;
                List<String> rowLines = new ArrayList<String>();
                while (j < lines.length) {
                    String rt = lines[j].trim();
                    if (!rt.startsWith("|")) break;
                    rowLines.add(rt);
                    j++;
                }
                i = j;
                if (header.size() >= 2) {
                    List<Scheme> part = parseTable(brandId, brandName, pageUrl, header,
                            rowLines, section, lastParagraph, out.size());
                    out.addAll(part);
                }
                continue;
            }

            // 普通段落（用于识别 profile 表前的 loader 项目说明，例如 GhostLock App）。
            if (!trimmed.startsWith("|")) {
                para.append(line).append('\n');
            }
            i++;
        }
        return out;
    }

    private static List<Scheme> parseTable(String brandId, String brandName, String pageUrl,
                                           List<String> header, List<String> rowLines,
                                           String section, String lastParagraph, int baseIndex) {
        List<Scheme> out = new ArrayList<Scheme>();
        String h0 = normalizeHeader(header.get(0));
        boolean anchor = contains(h0, "device") || contains(h0, "model")
                || contains(h0, "机型") || contains(h0, "设备") || contains(h0, "型号");
        if (!anchor) return out;

        boolean headerHasStatus = contains(h0, "status") || contains(h0, "状态");
        boolean headerHasBuild = false;
        boolean headerHasKernel = false;
        boolean headerHasLoader = false;
        boolean anyKernel = false;
        int modelCol = -1;
        int statusCol = -1;
        List<Integer> buildCols = new ArrayList<Integer>();
        List<Integer> loaderOnlyCols = new ArrayList<Integer>();

        for (int j = 1; j < header.size(); j++) {
            String h = normalizeHeader(header.get(j));
            boolean isStatus = contains(h, "status") || contains(h, "状态");
            boolean isModel = contains(h, "model") || contains(h, "codename")
                    || contains(h, "代号") || contains(h, "型号");
            boolean isBuild = contains(h, "build") || contains(h, "构建");
            boolean isKernel = contains(h, "kernel") || contains(h, "kmi") || contains(h, "内核");
            boolean isLoader = contains(h, "loader") || contains(h, "加载");
            if (isStatus) {
                headerHasStatus = true;
                if (statusCol < 0) statusCol = j;
            }
            if (isModel && !isStatus) {
                if (modelCol < 0) modelCol = j;
            }
            if (isBuild) headerHasBuild = true;
            if (isKernel) headerHasKernel = true;
            if (isLoader) headerHasLoader = true;
            if (isKernel) anyKernel = true;
            if (isBuild || isKernel || isLoader) buildCols.add(j);
            if (isLoader && !isBuild && !isKernel) loaderOnlyCols.add(j);
        }
        if (!headerHasStatus && modelCol < 0 && buildCols.isEmpty()) return out;

        boolean anyKbd = false;
        for (int r = 0; r < rowLines.size(); r++) {
            if (rowLines.get(r).toLowerCase(Locale.ROOT).contains("<kbd")) {
                anyKbd = true;
                break;
            }
        }
        String lowerSection = section == null ? "" : section.toLowerCase(Locale.ROOT);
        boolean profileTable = !headerHasStatus && !anyKbd
                && (lowerSection.contains("profile")
                    || (anyKernel && !headerHasBuild && !headerHasLoader));
        String kind = profileTable ? Scheme.KIND_PROFILE : Scheme.KIND_BUILD;

        // profile 表本身没有链接列，loader 取表前说明段落里的第一个链接（如 GhostLock App）。
        String profileLoader = "";
        String profileLoaderUrl = "";
        if (profileTable) {
            List<Scheme.Link> introLinks = extractLinks(lastParagraph);
            if (!introLinks.isEmpty()) {
                profileLoader = introLinks.get(0).label;
                if (profileLoader.length() == 0) profileLoader = introLinks.get(0).url;
                profileLoaderUrl = introLinks.get(0).url;
            }
        }

        for (int r = 0; r < rowLines.size(); r++) {
            String rawRow = rowLines.get(r);
            List<String> cells = splitRow(rawRow);
            if (cells.isEmpty()) continue;
            if (isSeparatorCells(cells)) continue;

            String status;
            if (profileTable) {
                status = STATUS_UPSTREAM_PROFILE;
            } else {
                status = extractKbdStatus(rawRow);
                if (status.length() == 0 && statusCol >= 0 && statusCol < cells.size()) {
                    status = cleanText(cells.get(statusCol));
                    status = firstLine(status);
                }
            }

            String device = extractDevice(cells.get(0));
            String model = "";
            if (modelCol >= 0 && modelCol < cells.size()) {
                model = cleanText(cells.get(modelCol));
                model = firstLine(model);
            }

            List<String> buildParts = new ArrayList<String>();
            StringBuilder rawBuildForLoader = new StringBuilder();
            for (int b = 0; b < buildCols.size(); b++) {
                int col = buildCols.get(b);
                if (col >= cells.size()) continue;
                String rawCell = cells.get(col);
                rawBuildForLoader.append(rawCell).append('\n');
                String h = normalizeHeader(header.get(col));
                String clean = cleanText(rawCell);
                if (clean.length() == 0) continue;
                if (contains(h, "kmi")) clean = "KMI: " + clean;
                buildParts.add(clean);
            }
            String buildKernel = joinLines(buildParts);

            String loader = "";
            String loaderUrl = "";
            if (profileTable) {
                loader = profileLoader;
                loaderUrl = profileLoaderUrl;
            } else {
                String rawBuild = BR_RE.matcher(rawBuildForLoader.toString()).replaceAll("\n");
                int markerEnd = findLoaderMarker(rawBuild);
                if (markerEnd >= 0) {
                    String segment = loaderSegment(rawBuild, markerEnd);
                    List<Scheme.Link> segLinks = extractLinks(segment);
                    if (!segLinks.isEmpty()) loaderUrl = segLinks.get(0).url;
                    loader = cleanText(segment);
                } else if (!loaderOnlyCols.isEmpty()) {
                    StringBuilder raw = new StringBuilder();
                    for (int b = 0; b < loaderOnlyCols.size(); b++) {
                        int col = loaderOnlyCols.get(b);
                        if (col < cells.size()) raw.append(cells.get(col)).append('\n');
                    }
                    List<Scheme.Link> segLinks = extractLinks(raw.toString());
                    if (!segLinks.isEmpty()) loaderUrl = segLinks.get(0).url;
                    loader = cleanText(raw.toString());
                }
            }
            loader = firstLine(loader);

            if (device.length() == 0) device = model;
            if (device.length() == 0 && buildKernel.length() == 0) continue;

            List<Scheme.Link> links = extractLinks(rawRow);
            String id = (brandId == null ? "" : brandId) + "#" + (baseIndex + out.size());
            out.add(new Scheme(id, brandId, brandName, section, kind,
                    device, model, status, Scheme.groupOfStatus(status),
                    buildKernel, loader, loaderUrl, pageUrl, rawRow, links));
        }
        return out;
    }

    /** 从第一列提取机型：去掉状态 <kbd>、Source 链接和 <br> 之后的来源/备注行。 */
    private static String extractDevice(String cell) {
        if (cell == null) return "";
        String s = SOURCE_LINK_RE.matcher(cell).replaceAll("");
        s = KBD_BLOCK_RE.matcher(s).replaceAll("");
        s = cleanText(s);
        return firstLine(s);
    }

    private static String extractKbdStatus(String rawRow) {
        Matcher m = KBD_FIRST_RE.matcher(rawRow);
        if (!m.find()) return "";
        return firstLine(cleanText(m.group(1)));
    }

    private static int findLoaderMarker(String s) {
        Matcher m = LOADER_RE.matcher(s);
        if (m.find()) return m.end();
        return -1;
    }

    /** 取 “Loader:” 后到行尾/顶层分号前的文字，避免把后面的说明也塞进 loader。 */
    private static String loaderSegment(String s, int start) {
        int end = s.indexOf('\n', start);
        if (end < 0) end = s.length();
        int depth = 0;
        int cut = end;
        for (int i = start; i < end; i++) {
            char ch = s.charAt(i);
            if (ch == '(' || ch == '[') depth++;
            else if (ch == ')' || ch == ']') { if (depth > 0) depth--; }
            else if (ch == ';' && depth == 0) { cut = i; break; }
        }
        return s.substring(start, cut).trim();
    }

    private static List<Scheme.Link> extractLinks(String raw) {
        List<Scheme.Link> links = new ArrayList<Scheme.Link>();
        if (raw == null || raw.length() == 0) return links;
        Set<String> seen = new HashSet<String>();
        Matcher m = MD_LINK_RE.matcher(raw);
        while (m.find()) {
            String url = m.group(2) == null ? "" : m.group(2).trim();
            if (url.startsWith("<") && url.endsWith(">")) url = url.substring(1, url.length() - 1);
            if (url.length() == 0) continue;
            String label = cleanText(m.group(1));
            if (label.length() == 0) label = url;
            addLink(links, seen, label, url);
        }
        Matcher a = AUTOLINK_RE.matcher(raw);
        while (a.find()) {
            String url = a.group(1) == null ? "" : a.group(1).trim();
            if (url.length() == 0) continue;
            addLink(links, seen, url, url);
        }
        return links;
    }

    private static void addLink(List<Scheme.Link> links, Set<String> seen, String label, String url) {
        if (seen.contains(url)) return;
        seen.add(url);
        links.add(new Scheme.Link(label, url));
    }

    /** Markdown/HTML 可读化：保留链接文字，去掉标签与反引号，<br> 变换行。 */
    static String cleanText(String raw) {
        if (raw == null) return "";
        String s = raw;
        s = BR_RE.matcher(s).replaceAll("\n");
        s = AUTOLINK_RE.matcher(s).replaceAll("$1");
        s = KBD_OPEN_RE.matcher(s).replaceAll("");
        s = KBD_CLOSE_RE.matcher(s).replaceAll("");
        s = TAG_RE.matcher(s).replaceAll("");
        s = replaceMarkdownLinks(s);
        s = BOLD_RE.matcher(s).replaceAll("$1");
        s = s.replace("`", "");
        s = unescapeHtml(s);
        s = MD_ESCAPE_RE.matcher(s).replaceAll("$1");

        String[] ls = s.split("\n", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ls.length; i++) {
            String line = ls[i].replace('\u00a0', ' ').trim();
            if (line.length() == 0) continue;
            line = MULTI_SPACE_RE.matcher(line).replaceAll(" ");
            if (sb.length() > 0) sb.append('\n');
            sb.append(line);
        }
        return sb.toString();
    }

    private static String replaceMarkdownLinks(String s) {
        Matcher m = MD_LINK_RE.matcher(s);
        if (!m.find()) return s;
        m.reset();
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String label = m.group(1) == null ? "" : m.group(1);
            String url = m.group(2) == null ? "" : m.group(2);
            if (label.trim().length() == 0) label = url;
            m.appendReplacement(sb, Matcher.quoteReplacement(label));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String unescapeHtml(String s) {
        return s.replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&#x27;", "'")
                .replace("&mdash;", "—")
                .replace("&ndash;", "–")
                .replace("&hellip;", "…");
    }

    private static boolean isSeparatorLine(String line) {
        String t = line == null ? "" : line.trim();
        if (!t.startsWith("|")) return false;
        List<String> cells = splitRow(t);
        return isSeparatorCells(cells);
    }

    private static boolean isSeparatorCells(List<String> cells) {
        if (cells == null || cells.isEmpty()) return false;
        for (int i = 0; i < cells.size(); i++) {
            String c = cells.get(i).trim();
            if (c.length() == 0 || !SEP_CELL_RE.matcher(c).matches()) return false;
        }
        return true;
    }

    /**
     * 按未转义、非行内代码中的 | 切分表格行；去掉行首/行尾的管道产生的空单元。
     */
    static List<String> splitRow(String line) {
        String s = line == null ? "" : line.trim();
        List<String> cells = new ArrayList<String>();
        StringBuilder cur = new StringBuilder();
        boolean code = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\' && i + 1 < s.length()) {
                char nx = s.charAt(i + 1);
                if (nx == '|') {
                    cur.append('|');
                    i++;
                    continue;
                }
                cur.append(ch);
                continue;
            }
            if (ch == '`') {
                code = !code;
                cur.append(ch);
                continue;
            }
            if (ch == '|' && !code) {
                cells.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        cells.add(cur.toString());
        if (s.startsWith("|") && !cells.isEmpty() && cells.get(0).trim().length() == 0) {
            cells.remove(0);
        }
        if (s.endsWith("|") && !cells.isEmpty()
                && cells.get(cells.size() - 1).trim().length() == 0) {
            cells.remove(cells.size() - 1);
        }
        for (int i = 0; i < cells.size(); i++) cells.set(i, cells.get(i).trim());
        return cells;
    }

    private static String normalizeHeader(String cell) {
        return cleanText(cell).toLowerCase(Locale.ROOT);
    }

    private static String headingText(String line) {
        String s = line.trim();
        int i = 0;
        while (i < s.length() && s.charAt(i) == '#') i++;
        s = s.substring(i).trim();
        while (s.endsWith("#")) s = s.substring(0, s.length() - 1).trim();
        return s;
    }

    private static String fenceOf(String trimmed) {
        if (trimmed.startsWith("```")) return "```";
        if (trimmed.startsWith("~~~")) return "~~~";
        return null;
    }

    private static String firstLine(String s) {
        if (s == null) return "";
        String[] ls = s.split("\n");
        for (int i = 0; i < ls.length; i++) {
            String l = ls[i].trim();
            if (l.length() > 0) return l;
        }
        return "";
    }

    private static String joinLines(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            String p = parts.get(i);
            if (p == null || p.length() == 0) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(p);
        }
        return sb.toString();
    }

    private static boolean contains(String haystack, String needle) {
        return haystack != null && haystack.contains(needle);
    }
}
