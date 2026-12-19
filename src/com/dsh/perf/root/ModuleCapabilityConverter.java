package com.dsh.perf.root;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 把已安装/本地模块 ZIP 只读地反向转换为受限的“声明式能力包”JSON。
 *
 * <p>安全边界：只读取固定文本文件（module.prop、system.prop、system/etc/hosts 和
 * *.sh/*.bash/*.ash 脚本文本）用于离线分析；绝不执行脚本、不联网、不依赖 Root、
 * 不复制任何脚本内容到新包。所有识别不了的行为都只进入 Result 的红色清单。</p>
 *
 * <p>输出 JSON 的字段、白名单与 {@link CapabilityPack} 保持一致；是否最终可用仍由
 * 主线接入后的 CapabilityPack 校验决定。</p>
 */
final class ModuleCapabilityConverter {
    static final int MAX_ACTIONS = 32;
    static final int FORMAT = 1;
    static final int MIN_SDK = 24;
    static final int MAX_SDK = 1000;

    private static final String MODULE_PROP = "module.prop";
    private static final String SYSTEM_PROP = "system.prop";
    private static final String HOSTS = "system/etc/hosts";
    private static final int MAX_HOSTS_BYTES = 1024 * 1024;
    private static final int MAX_LIST = 200;
    private static final int MAX_ERRORS = 20;

    // 与 CapabilityPack 保持完全一致的白名单规则；主线扩展 ro.* 后此处无需改动。
    private static final Pattern ID = Pattern.compile("^[a-z][a-z0-9._-]{2,63}$");
    private static final Pattern VERSION = Pattern.compile("^[0-9]+(\\.[0-9]+){0,3}$");
    private static final Pattern PROP_KEY = Pattern.compile(
            "^debug\\.[A-Za-z0-9_][A-Za-z0-9_.-]{0,79}$");
    private static final Pattern PROP_VALUE = Pattern.compile(
            "^[A-Za-z0-9_.,:@/+\\-=]{0,96}$");
    private static final Pattern IPV4 = Pattern.compile(
            "^(?:25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])"
                    + "(?:\\.(?:25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])){3}$");
    private static final Pattern HOST = Pattern.compile(
            "^(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)"
                    + "(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$");
    private static final Pattern PACKAGE = Pattern.compile(
            "^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$");
    private static final Pattern PERMISSION = Pattern.compile(
            "^android\\.permission\\.[A-Z][A-Z0-9_]{1,79}$");

    private ModuleCapabilityConverter() {}

    /** 转换结果；json 为 null 表示存在阻塞错误，未生成任何可导出内容。 */
    static final class Result {
        final String json;
        final boolean canGenerateExecutablePack;
        final String id;
        final String originalId;
        final String name;
        final String version;
        final String description;
        final List<String> actions;
        final List<String> red;
        final List<String> ignored;
        final List<String> warnings;
        final List<String> errors;
        final String sourceZipName;
        final String sourceZipSha256;
        final int droppedActionCount;

        Result(String json, boolean canGenerateExecutablePack, String id, String originalId,
               String name, String version, String description, List<String> actions,
               List<String> red, List<String> ignored, List<String> warnings, List<String> errors,
               String sourceZipName, String sourceZipSha256, int droppedActionCount) {
            this.json = json;
            this.canGenerateExecutablePack = canGenerateExecutablePack;
            this.id = id;
            this.originalId = originalId;
            this.name = name;
            this.version = version;
            this.description = description;
            this.actions = Collections.unmodifiableList(new ArrayList<String>(actions));
            this.red = Collections.unmodifiableList(new ArrayList<String>(red));
            this.ignored = Collections.unmodifiableList(new ArrayList<String>(ignored));
            this.warnings = Collections.unmodifiableList(new ArrayList<String>(warnings));
            this.errors = Collections.unmodifiableList(new ArrayList<String>(errors));
            this.sourceZipName = sourceZipName == null ? "" : sourceZipName;
            this.sourceZipSha256 = sourceZipSha256 == null ? "" : sourceZipSha256;
            this.droppedActionCount = droppedActionCount;
        }
    }

    private static final class Ctx {
        final String zipName;
        final String zipSha;
        String id = "";
        String originalId = "";
        String name = "";
        String version = "";
        String description = "";
        final List<String> actions = new ArrayList<String>();
        final List<JSONObject> actionObjects = new ArrayList<JSONObject>();
        final Set<String> actionKeys = new HashSet<String>();
        final List<String> red = new ArrayList<String>();
        final List<String> ignored = new ArrayList<String>();
        final List<String> warnings = new ArrayList<String>();
        final List<String> errors = new ArrayList<String>();
        int droppedActions = 0;
        boolean limitReported = false;
        boolean redTruncated = false;
        boolean ignoredTruncated = false;
        boolean warningsTruncated = false;
        final Set<String> seenIgnored = new HashSet<String>();

        Ctx(String zipName, String zipSha) {
            this.zipName = zipName == null ? "" : zipName;
            this.zipSha = zipSha == null ? "" : zipSha;
        }
    }

    private static final class ScriptLineException extends Exception {
        ScriptLineException(String message) {
            super(message);
        }
    }

    // ------------------------------------------------------------------ 入口

    /** 只读分析一个模块 ZIP 文件；所有异常都转成结果里的中文错误。 */
    static Result convert(File zip) {
        return convert(zip, zip == null ? "" : zip.getName());
    }

    static Result convert(File zip, String displayName) {
        if (zip == null) {
            Ctx c = new Ctx(displayName, "");
            addError(c, "没有提供模块 ZIP 文件");
            return finish(c);
        }
        ModuleSafety.ModuleSnapshot snapshot;
        try {
            snapshot = ModuleSafety.readZip(zip);
        } catch (Throwable t) {
            Ctx c = new Ctx(displayName == null ? zip.getName() : displayName, "");
            addError(c, "读取模块 ZIP 失败：" + reason(t));
            return finish(c);
        }
        String zipName = displayName == null || displayName.length() == 0 ? zip.getName() : displayName;
        Ctx c = new Ctx(zipName, snapshot.zipSha256);
        String hostsText = null;
        if (snapshot.texts.containsKey(HOSTS)) {
            hostsText = snapshot.texts.get(HOSTS);
        } else {
            // ModuleSafety.readZip 只保存已知脚本文本，system/etc/hosts 不在其文本清单里；
            // 这里只按精确路径读取该固定文件，限长且只读，不执行任何内容。
            try {
                hostsText = readHostsFromZip(zip);
            } catch (Throwable t) {
                addWarning(c, "读取 system/etc/hosts 失败：" + reason(t));
            }
        }
        return convertInternal(c, snapshot, hostsText);
    }

    /** 从已采集的离线快照转换（测试/主线复用）；不读取设备、不执行脚本。 */
    static Result fromSnapshot(ModuleSafety.ModuleSnapshot snapshot) {
        if (snapshot == null) {
            Ctx c = new Ctx("", "");
            addError(c, "模块快照为空");
            return finish(c);
        }
        Ctx c = new Ctx(snapshot.folder, snapshot.zipSha256);
        return convertInternal(c, snapshot, snapshot.texts.get(HOSTS));
    }

    private static Result convertInternal(Ctx c, ModuleSafety.ModuleSnapshot snapshot,
                                          String hostsText) {
        // ZIP 结构审计的严重问题只作为提示；不执行、不解压、不信任包内路径。
        int shown = 0;
        int high = 0;
        if (snapshot.structuralFindings != null) {
            for (ModuleSafety.Finding f : snapshot.structuralFindings) {
                if (f != null && f.isHighOrCritical()) {
                    high++;
                    if (shown < 5) {
                        addWarning(c, "ZIP 结构提示：" + label(String.valueOf(f.message), 160));
                        shown++;
                    }
                }
            }
        }
        if (high > shown) addWarning(c, "另有 " + (high - shown) + " 条 ZIP 结构问题未展开，请先人工确认来源。");

        if (!readModuleProp(c, snapshot)) return finish(c);

        String systemProp = snapshot.texts.get(SYSTEM_PROP);
        if (systemProp != null) convertSystemProp(c, systemProp);
        else if (snapshot.hasFile(SYSTEM_PROP)) addWarning(c, "system.prop 存在但文本未读取（超限或不可读），未转换任何属性。");

        String hosts = hostsText;
        if (hosts == null && snapshot.texts.containsKey(HOSTS)) hosts = snapshot.texts.get(HOSTS);
        if (hosts != null) convertHosts(c, hosts);
        else if (snapshot.hasFile(HOSTS)) addWarning(c, "system/etc/hosts 存在但未能读取，未转换任何 hosts 条目。");

        convertScripts(c, snapshot);
        summarizeUnsupportedFiles(c, snapshot);

        if (c.droppedActions > 0) {
            String msg = "识别到超过 " + MAX_ACTIONS + " 个不重复动作，已截断为 " + MAX_ACTIONS
                    + " 个，丢弃 " + c.droppedActions + " 个";
            addRed(c, msg);
            addWarning(c, msg);
        }
        if (c.actions.isEmpty() && c.errors.isEmpty()) {
            addWarning(c, "未识别到任何白名单动作：不能生成可执行能力包，仅可预览空的 actions 列表，是否导出请由主线决定。");
        }
        return finish(c);
    }

    private static Result finish(Ctx c) {
        if (!c.errors.isEmpty()) {
            return new Result(null, false, c.id, c.originalId, c.name, c.version, c.description,
                    c.actions, c.red, c.ignored, c.warnings, c.errors, c.zipName, c.zipSha,
                    c.droppedActions);
        }
        String json = null;
        try {
            JSONObject root = new JSONObject();
            root.put("format", FORMAT);
            root.put("id", c.id);
            root.put("name", c.name);
            root.put("version", c.version);
            if (c.description != null && c.description.length() > 0) {
                root.put("description", c.description);
            }
            root.put("minSdk", MIN_SDK);
            root.put("maxSdk", MAX_SDK);
            JSONArray array = new JSONArray();
            for (int i = 0; i < c.actionObjects.size(); i++) array.put(c.actionObjects.get(i));
            root.put("actions", array);
            json = root.toString(2);
        } catch (Throwable t) {
            addError(c, "生成能力包 JSON 失败：" + reason(t));
            return new Result(null, false, c.id, c.originalId, c.name, c.version, c.description,
                    c.actions, c.red, c.ignored, c.warnings, c.errors, c.zipName, c.zipSha,
                    c.droppedActions);
        }
        boolean executable = c.actions.size() > 0 && c.errors.isEmpty();
        return new Result(json, executable, c.id, c.originalId, c.name, c.version, c.description,
                c.actions, c.red, c.ignored, c.warnings, c.errors, c.zipName, c.zipSha,
                c.droppedActions);
    }

    // ------------------------------------------------------------------ module.prop

    private static boolean readModuleProp(Ctx c, ModuleSafety.ModuleSnapshot snapshot) {
        Map<String, String> props = snapshot.props == null
                ? Collections.<String, String>emptyMap() : snapshot.props;
        String rawId = props.get("id");
        c.originalId = rawId == null ? "" : rawId.trim();
        if (c.originalId.length() == 0) {
            addError(c, "module.prop 缺少 id，无法生成能力包标识");
            return false;
        }
        c.id = sanitizeId(c.originalId);
        if (!c.id.equals(c.originalId)) {
            addWarning(c, "模块 id 原值 “" + label(c.originalId, 80) + "” 不符合能力包格式，已清洗为 “"
                    + c.id + "”");
        }

        String rawName = props.get("name");
        c.name = sanitizeText(rawName, 80);
        if (c.name.length() == 0) {
            c.name = c.id;
            addWarning(c, "module.prop 缺少可用的 name，已使用能力包 id 作为名称");
        } else if (rawName != null && !c.name.equals(rawName.trim())) {
            addWarning(c, "模块 name 含控制字符或超过 80 字符，已清洗/截断");
        }

        String rawVersion = props.get("version");
        String version = rawVersion == null ? "" : rawVersion.trim();
        if (VERSION.matcher(version).matches()) {
            c.version = version;
        } else {
            c.version = "1";
            addWarning(c, "模块 version “" + label(version, 40)
                    + "” 不符合 1..4 段数字格式，已回退为 1");
        }

        String rawDesc = props.get("description");
        c.description = sanitizeText(rawDesc, 300);
        if (rawDesc != null && c.description.length() != rawDesc.trim().length()) {
            addWarning(c, "模块 description 含控制字符或超过 300 字符，已清洗/截断");
        }
        return true;
    }

    private static String sanitizeId(String raw) {
        if (ID.matcher(raw).matches()) return raw;
        String lower = raw.toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')
                    || ch == '.' || ch == '_' || ch == '-';
            if (ok) {
                sb.append(ch);
            } else if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '-') {
                sb.append('-');
            }
        }
        String cleaned = sb.toString();
        while (cleaned.length() > 0 && isTrimChar(cleaned.charAt(0))) {
            cleaned = cleaned.substring(1);
        }
        while (cleaned.length() > 0 && isTrimChar(cleaned.charAt(cleaned.length() - 1))) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        if (cleaned.length() == 0) cleaned = "module";
        String result = "mod-" + cleaned;
        if (result.length() > 64) result = result.substring(0, 64);
        if (!ID.matcher(result).matches()) result = "mod-module";
        return result;
    }

    private static boolean isTrimChar(char ch) {
        return ch == '-' || ch == '.' || ch == '_';
    }

    private static String sanitizeText(String raw, int max) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder();
        boolean lastSpace = false;
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (isControl(ch)) ch = ' ';
            if (ch == ' ' || ch == '\n' || ch == '\r' || ch == '\t') {
                if (!lastSpace && sb.length() > 0) {
                    sb.append(' ');
                    lastSpace = true;
                }
                continue;
            }
            lastSpace = false;
            sb.append(ch);
            if (sb.length() >= max) break;
        }
        while (sb.length() > 0 && sb.charAt(sb.length() - 1) == ' ') {
            sb.setLength(sb.length() - 1);
        }
        return sb.toString();
    }

    private static boolean isControl(char ch) {
        return ch < 0x20 || (ch >= 0x7f && ch <= 0x9f) || ch == '\u2028' || ch == '\u2029';
    }

    // ------------------------------------------------------------------ system.prop

    private static void convertSystemProp(Ctx c, String text) {
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            int lineNo = i + 1;
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.length() == 0 || trimmed.startsWith("#")) continue;
            int eq = line.indexOf('=');
            if (eq <= 0) {
                addRed(c, "system.prop:" + lineNo + "：无法解析的行（缺少 key=value），未转换");
                continue;
            }
            String key = line.substring(0, eq).trim();
            String value = line.substring(eq + 1).trim();
            if (key.length() == 0) {
                addRed(c, "system.prop:" + lineNo + "：属性名为空，未转换");
                continue;
            }
            String why = propRejectReason(key, value);
            if (why != null) {
                addRed(c, "system.prop:" + lineNo + "：属性未转换（" + why + "）：" + label(key, 80));
                continue;
            }
            addPropAction(c, key, value);
        }
    }

    /** 返回 null 表示允许；否则返回中文原因。规则与 CapabilityPack 的白名单等价。 */
    private static String propRejectReason(String key, String value) {
        if (PROP_KEY.matcher(key).matches()) {
            if (PROP_VALUE.matcher(value).matches()) return null;
            return "值含不允许的字符、空格或超过 96 字符";
        }
        if (SessionSpoofPolicy.isAllowedProp(key)) {
            if (SessionSpoofPolicy.validValue(key, value)) return null;
            return "值不在该 ro.* 属性的白名单内";
        }
        return "属性不在白名单（只允许 debug.* 与受限 ro.*）";
    }

    private static void addPropAction(Ctx c, String key, String value) {
        JSONObject obj = actionObject("type", "prop.set", "key", key, "value", value);
        if (obj == null) {
            addError(c, "生成 prop.set 动作失败");
            return;
        }
        addAction(c, "prop.set|" + key, obj, "属性 " + key + " = " + value);
    }

    // ------------------------------------------------------------------ hosts

    private static void convertHosts(Ctx c, String text) {
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            int lineNo = i + 1;
            String line = lines[i].trim();
            if (line.length() == 0 || line.startsWith("#")) continue;
            int hash = line.indexOf('#');
            if (hash >= 0) line = line.substring(0, hash).trim();
            if (line.length() == 0) continue;
            String[] parts = line.split("\\s+");
            String ip = parts[0];
            if (!IPV4.matcher(ip).matches()) {
                addIgnored(c, "hosts:" + lineNo + "：不是合法 IPv4（或为 IPv6），已忽略");
                continue;
            }
            if (parts.length < 2) {
                addIgnored(c, "hosts:" + lineNo + "：缺少 host，已忽略");
                continue;
            }
            for (int k = 1; k < parts.length; k++) {
                String host = parts[k].toLowerCase(Locale.ROOT);
                if (host.length() > 253 || !HOST.matcher(host).matches()) {
                    addIgnored(c, "hosts:" + lineNo + "：host 不合法（需为含点的小写域名），已忽略："
                            + label(host, 80));
                    continue;
                }
                JSONObject obj = actionObject("type", "hosts.add", "ip", ip, "host", host);
                if (obj == null) {
                    addError(c, "生成 hosts.add 动作失败");
                    continue;
                }
                addAction(c, "hosts.add|" + ip + "|" + host, obj, "hosts " + ip + " → " + host);
            }
        }
    }

    // ------------------------------------------------------------------ 脚本

    private static boolean isScriptPath(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith(".sh") || lower.endsWith(".bash") || lower.endsWith(".ash");
    }

    private static void convertScripts(Ctx c, ModuleSafety.ModuleSnapshot snapshot) {
        for (String path : snapshot.files) {
            if (!isScriptPath(path)) continue;
            String text = snapshot.texts.get(path);
            if (text == null) {
                addRed(c, "脚本 " + label(path, 120)
                        + "：文本未读取（超限、二进制或不可读），内容未转换，按可疑处理");
                continue;
            }
            convertScript(c, path, text);
        }
    }

    private static void convertScript(Ctx c, String path, String text) {
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            int lineNo = i + 1;
            String line = lines[i].trim();
            if (line.length() == 0 || line.startsWith("#")) continue;
            String stripped;
            try {
                stripped = stripComment(line).trim();
            } catch (ScriptLineException e) {
                addRed(c, path + ":" + lineNo + "：可疑/未识别行为，未转换：" + label(line, 160)
                        + "（" + e.getMessage() + "）");
                continue;
            }
            if (stripped.length() == 0) continue;
            try {
                convertScriptLine(c, stripped, path, lineNo);
            } catch (ScriptLineException e) {
                addRed(c, path + ":" + lineNo + "：可疑/未识别行为，未转换：" + label(line, 160)
                        + "（" + e.getMessage() + "）");
            }
        }
    }

    /** 去掉 shell 行内注释（引号内的 # 保留）；未闭合引号抛出异常进入红名单。 */
    private static String stripComment(String line) throws ScriptLineException {
        boolean single = false;
        boolean dbl = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (single) {
                if (ch == '\'') single = false;
            } else if (dbl) {
                if (ch == '"') dbl = false;
                else if (ch == '\\') throw new ScriptLineException("双引号内不支持反斜杠转义");
            } else {
                if (ch == '\'') single = true;
                else if (ch == '"') dbl = true;
                else if (ch == '\\') throw new ScriptLineException("不支持反斜杠续行或转义");
                else if (ch == '#' && (i == 0 || isShellSpace(line.charAt(i - 1)))) {
                    return line.substring(0, i);
                }
            }
        }
        if (single || dbl) throw new ScriptLineException("引号未闭合");
        return line;
    }

    private static void convertScriptLine(Ctx c, String line, String path, int lineNo)
            throws ScriptLineException {
        // 任何 shell 元字符/变量展开/命令替换都不属于“极简单行”，直接进红名单。
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == ';' || ch == '|' || ch == '&' || ch == '>' || ch == '<' || ch == '`'
                    || ch == '$' || ch == '\\' || ch == '(' || ch == ')' || ch == '*'
                    || ch == '?' || ch == '[' || ch == ']' || ch == '{' || ch == '}') {
                throw new ScriptLineException("包含 shell 元字符、通配符或变量/命令展开");
            }
        }
        List<String> tokens = tokenizeShell(line);
        if (tokens.isEmpty()) return;
        String cmd = tokens.get(0);
        if ("setprop".equals(cmd)) {
            if (tokens.size() != 3) {
                throw new ScriptLineException("setprop 仅支持“setprop key value”两个参数");
            }
            handleScriptProp(c, tokens.get(1), tokens.get(2));
        } else if ("resetprop".equals(cmd)) {
            if (tokens.size() != 4 || !"-n".equals(tokens.get(1))) {
                throw new ScriptLineException("resetprop 仅支持“resetprop -n key value”");
            }
            handleScriptProp(c, tokens.get(2), tokens.get(3));
        } else if ("pm".equals(cmd)) {
            if (tokens.size() != 4 || !"grant".equals(tokens.get(1))) {
                throw new ScriptLineException("pm 仅支持“pm grant package permission”");
            }
            String pkg = tokens.get(2);
            String perm = tokens.get(3);
            if (pkg.length() > 127 || !PACKAGE.matcher(pkg).matches()) {
                throw new ScriptLineException("包名不合法");
            }
            if (!PERMISSION.matcher(perm).matches()) {
                throw new ScriptLineException("权限名不合法（仅允许 android.permission.<大写>）");
            }
            JSONObject obj = actionObject("type", "authorize.package", "package", pkg,
                    "permission", perm);
            if (obj == null) {
                addError(c, "生成 authorize.package 动作失败");
                return;
            }
            addAction(c, "authorize.package|" + pkg + "|" + perm, obj,
                    "授权包 " + pkg + " → " + perm);
        } else {
            throw new ScriptLineException("只识别 setprop / resetprop -n / pm grant 单行");
        }
    }

    private static void handleScriptProp(Ctx c, String key, String value)
            throws ScriptLineException {
        String why = propRejectReason(key, value);
        if (why != null) throw new ScriptLineException("属性未转换：" + why);
        addPropAction(c, key, value);
    }

    private static boolean isShellSpace(char ch) {
        return ch == ' ' || ch == '\t';
    }

    /** 极简分词：只处理空白分隔与单/双引号包裹，不展开变量、不执行命令。 */
    private static List<String> tokenizeShell(String line) throws ScriptLineException {
        List<String> out = new ArrayList<String>();
        StringBuilder cur = new StringBuilder();
        boolean single = false;
        boolean dbl = false;
        boolean hasToken = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (single) {
                if (ch == '\'') single = false;
                else cur.append(ch);
            } else if (dbl) {
                if (ch == '"') dbl = false;
                else cur.append(ch);
            } else if (isShellSpace(ch)) {
                if (hasToken) {
                    out.add(cur.toString());
                    cur.setLength(0);
                    hasToken = false;
                }
            } else if (ch == '\'') {
                single = true;
                hasToken = true;
            } else if (ch == '"') {
                dbl = true;
                hasToken = true;
            } else {
                cur.append(ch);
                hasToken = true;
            }
        }
        if (single || dbl) throw new ScriptLineException("引号未闭合");
        if (hasToken) out.add(cur.toString());
        return out;
    }

    // ------------------------------------------------------------------ 其它文件/工具

    private static void summarizeUnsupportedFiles(Ctx c, ModuleSafety.ModuleSnapshot snapshot) {
        int other = 0;
        List<String> sample = new ArrayList<String>();
        for (String path : snapshot.files) {
            if (MODULE_PROP.equals(path) || SYSTEM_PROP.equals(path) || HOSTS.equals(path)
                    || isScriptPath(path)) {
                continue;
            }
            other++;
            if (sample.size() < 20) sample.add(path);
            addIgnored(c, "未转换的文件（不在支持范围，未读取内容、未执行）：" + label(path, 160));
        }
        if (other > 0) {
            addWarning(c, "模块还包含 " + other + " 个不在支持范围内的文件"
                    + (sample.isEmpty() ? "" : "（如 " + label(sample.get(0), 80) + "）")
                    + "，全部未复制、未转换、未执行；转换结果不等于模块完整行为。");
        }
        if (snapshot.symlinks != null && !snapshot.symlinks.isEmpty()) {
            addWarning(c, "模块包含 " + snapshot.symlinks.size() + " 个符号链接，未转换、未解引用。");
        }
    }

    private static JSONObject actionObject(String... kv) {
        try {
            JSONObject obj = new JSONObject();
            for (int i = 0; i + 1 < kv.length; i += 2) obj.put(kv[i], kv[i + 1]);
            return obj;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void addAction(Ctx c, String fingerprint, JSONObject action, String summary) {
        if (c.actionKeys.contains(fingerprint)) {
            addIgnored(c, "重复动作已合并（保留首次出现）：" + summary);
            return;
        }
        if (c.actionObjects.size() >= MAX_ACTIONS) {
            c.droppedActions++;
            return;
        }
        c.actionKeys.add(fingerprint);
        c.actionObjects.add(action);
        c.actions.add(summary);
    }

    private static void addRed(Ctx c, String message) {
        if (c.red.size() < MAX_LIST) {
            c.red.add(message);
        } else if (!c.redTruncated) {
            c.redTruncated = true;
            c.red.add("……可疑/未转换项超过 " + MAX_LIST + " 条，后续已省略（请直接审查原模块）");
        }
    }

    private static void addIgnored(Ctx c, String message) {
        if (c.ignored.size() >= MAX_LIST) {
            if (!c.ignoredTruncated) {
                c.ignoredTruncated = true;
                c.ignored.add("……忽略项超过 " + MAX_LIST + " 条，后续已省略");
            }
            return;
        }
        if (c.seenIgnored.add(message)) c.ignored.add(message);
    }

    private static void addWarning(Ctx c, String message) {
        if (c.warnings.size() >= MAX_LIST) {
            if (!c.warningsTruncated) {
                c.warningsTruncated = true;
                c.warnings.add("……警告超过 " + MAX_LIST + " 条，后续已省略");
            }
            return;
        }
        c.warnings.add(message);
    }

    private static void addError(Ctx c, String message) {
        if (c.errors.size() >= MAX_ERRORS) return;
        c.errors.add(message);
    }

    private static String reason(Throwable t) {
        if (t == null) return "未知错误";
        String m = t.getMessage();
        if (m == null || m.length() == 0) return t.getClass().getSimpleName();
        return label(m, 160);
    }

    private static String label(String text, int max) {
        if (text == null) return "";
        int limit = Math.min(text.length(), max);
        StringBuilder sb = new StringBuilder(limit + 1);
        for (int i = 0; i < limit; i++) {
            char ch = text.charAt(i);
            if (isControl(ch)) ch = '?';
            sb.append(ch);
        }
        if (text.length() > limit) sb.append('…');
        return sb.toString();
    }

    private static String readHostsFromZip(File zip) throws IOException {
        ZipFile zf = null;
        try {
            zf = new ZipFile(zip);
            ZipEntry target = null;
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                String name = e.getName().replace('\\', '/');
                while (name.startsWith("./")) name = name.substring(2);
                if (HOSTS.equals(name)) {
                    target = e;
                    break;
                }
            }
            if (target == null) return null;
            InputStream in = zf.getInputStream(target);
            try {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                int total = 0;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > MAX_HOSTS_BYTES) {
                        throw new IOException("hosts 超过 " + MAX_HOSTS_BYTES + " 字节上限");
                    }
                    bos.write(buf, 0, n);
                }
                byte[] data = bos.toByteArray();
                for (int i = 0; i < data.length; i++) {
                    if (data[i] == 0) throw new IOException("hosts 含 NUL 字节");
                }
                CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT);
                return decoder.decode(ByteBuffer.wrap(data)).toString();
            } finally {
                try { in.close(); } catch (IOException ignored) {}
            }
        } finally {
            if (zf != null) {
                try { zf.close(); } catch (IOException ignored) {}
            }
        }
    }
}
