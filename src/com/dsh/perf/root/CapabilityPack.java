package com.dsh.perf.root;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 声明式能力包的纯本地解析与白名单校验器。
 *
 * <p>只解析 JSON、校验字段和格式，不执行 shell、不读写系统节点、不联网、不写日志。
 * 校验失败时能力包为 null；所有错误都累积在 Result.errors 中（最多 20 条）。</p>
 */
final class CapabilityPack {
    static final int FORMAT = 1;
    static final int MAX_FILE_BYTES = 65536;
    static final int MAX_ACTIONS = 32;

    private static final int MAX_ERRORS = 20;
    private static final String HOSTS_TARGET = "/system/etc/hosts";

    private static final Pattern ID = Pattern.compile("^[a-z][a-z0-9._-]{2,63}$");
    private static final Pattern VERSION = Pattern.compile("^[0-9]+(\\.[0-9]+){0,3}$");
    private static final Pattern PROP_KEY = Pattern.compile(
            "^debug\\.[A-Za-z0-9_][A-Za-z0-9_.-]{0,79}$");
    private static final Pattern PROP_VALUE = Pattern.compile(
            "^[A-Za-z0-9_.,:@/+\\-=]{0,96}$");
    private static final Pattern CPU_PATH = Pattern.compile(
            "^/sys/devices/system/cpu/cpu(?:[0-9]|[12][0-9]|3[01])/cpufreq/"
                    + "(scaling_governor|scaling_min_freq|scaling_max_freq)$");
    private static final Pattern GPU_PATH = Pattern.compile(
            "^/sys/class/kgsl/kgsl-3d0/(max_pwrlevel|min_pwrlevel)$");
    private static final Pattern GOV_VALUE = Pattern.compile("^[a-z][a-z0-9_-]{0,23}$");
    private static final Pattern NUM_VALUE = Pattern.compile("^[0-9]{1,12}$");
    private static final Pattern PWR_VALUE = Pattern.compile("^[0-9]{1,2}$");
    private static final Pattern IPV4 = Pattern.compile(
            "^(?:25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])"
                    + "(?:\\.(?:25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])){3}$");
    private static final Pattern HOST = Pattern.compile(
            "^(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)"
                    + "(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$");
    private static final Pattern MOUNT_REMAINDER = Pattern.compile("^[A-Za-z0-9._/-]+$");
    private static final Pattern PACKAGE = Pattern.compile(
            "^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$");
    private static final Pattern PERMISSION = Pattern.compile(
            "^android\\.permission\\.[A-Z][A-Z0-9_]{1,79}$");

    private static final Set<String> ROOT_FIELDS = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList(
                    "format", "id", "name", "version", "description",
                    "minSdk", "maxSdk", "actions")));

    final int format;
    final int minSdk;
    final int maxSdk;
    final String id;
    final String name;
    final String version;
    final String description;
    final String sha256;
    final List<Action> actions;

    private CapabilityPack(int format, int minSdk, int maxSdk, String id, String name,
                           String version, String description, String sha256,
                           List<Action> actions) {
        this.format = format;
        this.minSdk = minSdk;
        this.maxSdk = maxSdk;
        this.id = id;
        this.name = name;
        this.version = version;
        this.description = description;
        this.sha256 = sha256;
        this.actions = Collections.unmodifiableList(new ArrayList<Action>(actions));
    }

    static final class Action {
        final String type;
        final String target;
        final String value;
        final String extra;

        private Action(String type, String target, String value, String extra) {
            this.type = type == null ? "" : type;
            this.target = target == null ? "" : target;
            this.value = value == null ? "" : value;
            this.extra = extra == null ? "" : extra;
        }

        /** v0.32 起五种声明式动作都由白名单执行器真实执行。 */
        boolean executable() {
            return isKnownType(type);
        }

        /** 一行中文说明；不拼接任何 shell 命令。 */
        String display() {
            if ("prop.set".equals(type)) return "属性 " + target + " = " + value;
            if ("scheduler.set".equals(type)) return "CPU 节点 " + target + " = " + value;
            if ("hosts.add".equals(type)) return "hosts " + target + " → " + value;
            if ("mount.bind".equals(type)) {
                return "绑定路径 " + extra + " → " + target;
            }
            if ("authorize.package".equals(type)) {
                return "授权包 " + target + " → " + value;
            }
            return "未知动作 " + type;
        }

        /**
         * 稳定去重键：prop/scheduler 按目标去重，mount 按 target 去重，
         * hosts 按 ip+host 去重，authorize 按 package+permission 去重。
         */
        String fingerprint() {
            if ("hosts.add".equals(type) || "authorize.package".equals(type)) {
                return type + "|" + target + "|" + value;
            }
            return type + "|" + target;
        }
    }

    static final class Result {
        final CapabilityPack pack;
        final List<String> errors;
        final List<String> warnings;

        Result(CapabilityPack pack, List<String> errors, List<String> warnings) {
            this.pack = pack;
            List<String> e = errors == null
                    ? new ArrayList<String>() : new ArrayList<String>(errors);
            List<String> w = warnings == null
                    ? new ArrayList<String>() : new ArrayList<String>(warnings);
            this.errors = Collections.unmodifiableList(e);
            this.warnings = Collections.unmodifiableList(w);
        }

        boolean isValid() {
            return pack != null && errors.isEmpty();
        }
    }

    static Result parse(String json, int deviceSdk) {
        List<String> errors = new ArrayList<String>();
        try {
            return parseInternal(json, deviceSdk, errors);
        } catch (Throwable t) {
            addError(errors, "校验失败：处理能力包时发生内部错误");
            return new Result(null, errors, Collections.<String>emptyList());
        }
    }

    /** 五种动作均可执行；只有校验通过的实例才会被创建。 */
    boolean isExecutable() {
        for (int i = 0; i < actions.size(); i++) {
            if (!actions.get(i).executable()) return false;
        }
        return true;
    }

    int executableCount() {
        int count = 0;
        for (int i = 0; i < actions.size(); i++) {
            if (actions.get(i).executable()) count++;
        }
        return count;
    }

    private static Result parseInternal(String json, int deviceSdk, List<String> errors) {
        if (json == null) {
            addError(errors, "JSON 内容为空");
            return failure(errors);
        }
        // 每个 UTF-16 字符在 UTF-8 中至少占 1 字节，先挡掉明显超限的输入，避免无谓分配。
        if (json.length() > MAX_FILE_BYTES) {
            addError(errors, "文件过大：UTF-8 编码超过 " + MAX_FILE_BYTES + " 字节");
            return failure(errors);
        }
        byte[] bytes;
        try {
            bytes = json.getBytes(StandardCharsets.UTF_8);
        } catch (Throwable t) {
            addError(errors, "无法按 UTF-8 读取能力包内容");
            return failure(errors);
        }
        if (bytes.length > MAX_FILE_BYTES) {
            addError(errors, "文件过大：UTF-8 编码为 " + bytes.length + " 字节，超过 "
                    + MAX_FILE_BYTES + " 字节");
            return failure(errors);
        }

        // YAML 子集先转成 JSON，再走同一套严格校验；JSON 对象/数组开头的输入先按 JSON 解析，
        // 仅在严格 JSON 解析失败时尝试 YAML（兼容单行流式 YAML），失败保留原 JSON 错误。
        String trimmed = json.trim();
        boolean braceStart = trimmed.startsWith("{") || trimmed.startsWith("[");
        String parseText = json;
        if (!braceStart) {
            CapabilityYaml.Result yaml = CapabilityYaml.toJson(json);
            if (!yaml.isValid() || yaml.json == null) {
                copyYamlErrors(errors, yaml);
                return failure(errors);
            }
            parseText = yaml.json;
        }

        Object parsed;
        try {
            parsed = parseJson(parseText, errors);
        } catch (Throwable t) {
            if (!braceStart) {
                addError(errors, "YAML 转换后的 JSON 解析失败");
                return failure(errors);
            }
            // 可能是单行流式 YAML（例如 {format: 1, id: ...}）；严格 JSON 失败后再尝试转换。
            CapabilityYaml.Result yaml = CapabilityYaml.toJson(json);
            if (!yaml.isValid() || yaml.json == null) {
                addError(errors, "JSON 解析失败：格式不正确");
                return failure(errors);
            }
            try {
                parsed = parseJson(yaml.json, errors);
            } catch (Throwable t2) {
                addError(errors, "YAML 转换后的 JSON 解析失败");
                return failure(errors);
            }
        }
        if (!(parsed instanceof JSONObject)) {
            addError(errors, "顶层必须是 JSON 对象");
            return failure(errors);
        }
        JSONObject root = (JSONObject) parsed;

        Iterator<String> rootKeys = root.keys();
        while (rootKeys.hasNext()) {
            String key = rootKeys.next();
            if (!ROOT_FIELDS.contains(key)) {
                addError(errors, "未知根字段：" + label(key, 48));
            }
        }

        int format = -1;
        int minSdk = 24;
        int maxSdk = 1000;
        String id = "";
        String name = "";
        String version = "";
        String description = "";
        boolean minSdkOk = true;
        boolean maxSdkOk = true;

        if (!root.has("format")) {
            addError(errors, "缺少必填字段：format");
        } else {
            Integer value = strictInt(root.opt("format"));
            if (value == null) {
                addError(errors, "format 必须是整数");
            } else if (value.intValue() != FORMAT) {
                addError(errors, "format 必须为 " + FORMAT);
            } else {
                format = value.intValue();
            }
        }

        if (!root.has("id")) {
            addError(errors, "缺少必填字段：id");
        } else {
            Object value = root.opt("id");
            if (!(value instanceof String)) {
                addError(errors, "id 必须是字符串");
            } else {
                id = (String) value;
                if (!ID.matcher(id).matches()) {
                    addError(errors, "id 格式不合法：需以小写字母开头，3..64 位，"
                            + "仅含小写字母、数字、点、下划线、连字符");
                }
            }
        }

        if (!root.has("name")) {
            addError(errors, "缺少必填字段：name");
        } else {
            Object value = root.opt("name");
            if (!(value instanceof String)) {
                addError(errors, "name 必须是字符串");
            } else {
                name = (String) value;
                if (name.length() < 1 || name.length() > 80) {
                    addError(errors, "name 长度必须为 1..80 个字符");
                }
                if (hasControl(name)) {
                    addError(errors, "name 不得包含控制字符、换行或制表符");
                }
            }
        }

        if (!root.has("version")) {
            addError(errors, "缺少必填字段：version");
        } else {
            Object value = root.opt("version");
            if (!(value instanceof String)) {
                addError(errors, "version 必须是字符串");
            } else {
                version = (String) value;
                if (!VERSION.matcher(version).matches()) {
                    addError(errors, "version 格式不合法：需形如 1、1.0 或 1.0.0，最多四段数字");
                }
            }
        }

        if (root.has("description")) {
            Object value = root.opt("description");
            if (!(value instanceof String)) {
                addError(errors, "description 必须是字符串");
            } else {
                description = (String) value;
                if (description.length() > 300) {
                    addError(errors, "description 最长 300 个字符");
                }
                if (hasControl(description)) {
                    addError(errors, "description 不得包含控制字符、换行或制表符");
                }
            }
        }

        if (root.has("minSdk")) {
            Integer value = strictInt(root.opt("minSdk"));
            if (value == null) {
                addError(errors, "minSdk 必须是整数");
                minSdkOk = false;
            } else if (value.intValue() < 1 || value.intValue() > 1000) {
                addError(errors, "minSdk 必须在 1..1000 之间");
                minSdkOk = false;
            } else {
                minSdk = value.intValue();
            }
        }

        if (root.has("maxSdk")) {
            Integer value = strictInt(root.opt("maxSdk"));
            if (value == null) {
                addError(errors, "maxSdk 必须是整数");
                maxSdkOk = false;
            } else if (value.intValue() < 1 || value.intValue() > 1000) {
                addError(errors, "maxSdk 必须在 1..1000 之间");
                maxSdkOk = false;
            } else {
                maxSdk = value.intValue();
            }
        }

        if (minSdkOk && maxSdkOk) {
            if (minSdk > maxSdk) {
                addError(errors, "minSdk 不能大于 maxSdk");
            } else if (deviceSdk < minSdk || deviceSdk > maxSdk) {
                addError(errors, "需要 Android SDK " + minSdk + ".." + maxSdk
                        + "，当前 " + deviceSdk);
            }
        }

        JSONArray actionArray = null;
        if (!root.has("actions")) {
            addError(errors, "缺少必填字段：actions");
        } else {
            Object value = root.opt("actions");
            if (!(value instanceof JSONArray)) {
                addError(errors, "actions 必须是数组");
            } else {
                actionArray = (JSONArray) value;
                int length = actionArray.length();
                if (length < 1) {
                    addError(errors, "actions 至少需要 1 个动作");
                } else if (length > MAX_ACTIONS) {
                    addError(errors, "actions 最多允许 " + MAX_ACTIONS
                            + " 个动作，当前 " + length);
                }
            }
        }

        List<Action> actions = new ArrayList<Action>();
        Set<String> seen = new HashSet<String>();
        if (actionArray != null) {
            int count = Math.min(actionArray.length(), MAX_ACTIONS);
            for (int i = 0; i < count; i++) {
                Action action = parseAction(actionArray.opt(i), i, id, errors);
                if (action == null) continue;
                actions.add(action);
                String fingerprint = action.fingerprint();
                if (!seen.add(fingerprint)) {
                    addError(errors, duplicateMessage(action));
                }
            }
        }

        if (!errors.isEmpty()) return failure(errors);

        String sha256;
        try {
            sha256 = sha256(bytes);
        } catch (Throwable t) {
            addError(errors, "无法计算能力包内容的 SHA-256");
            return failure(errors);
        }

        List<String> warnings = new ArrayList<String>();
        CapabilityPack pack = new CapabilityPack(format, minSdk, maxSdk, id, name,
                version, description, sha256, actions);
        return new Result(pack, errors, warnings);
    }

    private static Object parseJson(String text, List<String> errors) throws Exception {
        JSONTokener tokener = new JSONTokener(text);
        Object parsed = tokener.nextValue();
        if (tokener.nextClean() != 0) {
            addError(errors, "JSON 末尾有多余内容");
        }
        return parsed;
    }

    private static void copyYamlErrors(List<String> errors, CapabilityYaml.Result yaml) {
        if (yaml != null && yaml.errors != null) {
            for (int i = 0; i < yaml.errors.size(); i++) {
                String e = yaml.errors.get(i);
                addError(errors, e == null || e.length() == 0 ? "YAML 校验失败" : "YAML：" + e);
            }
        }
        if (errors.isEmpty()) addError(errors, "YAML 解析失败：输入格式不受支持或已损坏");
    }

    private static Action parseAction(Object raw, int index, String packId,
                                      List<String> errors) {
        String where = "actions[" + index + "] ";
        if (!(raw instanceof JSONObject)) {
            addError(errors, where + "必须是对象");
            return null;
        }
        JSONObject object = (JSONObject) raw;

        if (!object.has("type")) {
            addError(errors, where + "缺少字段 type");
            return null;
        }
        Object typeValue = object.opt("type");
        if (!(typeValue instanceof String)) {
            addError(errors, where + "type 必须是字符串");
            return null;
        }
        String type = (String) typeValue;
        if (!isKnownType(type)) {
            addError(errors, where + "不支持的动作类型：" + label(type, 32));
            return null;
        }

        Iterator<String> fields = object.keys();
        while (fields.hasNext()) {
            String field = fields.next();
            if (!allowedActionField(type, field)) {
                addError(errors, where + "未知字段：" + label(field, 48));
            }
        }

        String target;
        String value;
        String extra;

        if ("prop.set".equals(type)) {
            String key = actionString(object, "key", where, errors);
            String propValue = actionString(object, "value", where, errors);
            if (key == null || propValue == null) return null;
            if (PROP_KEY.matcher(key).matches()) {
                if (!PROP_VALUE.matcher(propValue).matches()) {
                    addError(errors, where + "属性 value 含不允许的字符、"
                            + "换行/空格，或长度超过 96");
                }
            } else if (SessionSpoofPolicy.isAllowedProp(key)) {
                if (!propValue.equals(propValue.trim())
                        || !SessionSpoofPolicy.validValue(key, propValue)) {
                    addError(errors, where + "只读属性 value 不在该属性的白名单取值内");
                }
            } else {
                addError(errors, where + "属性 key 不在白名单内："
                        + "只允许 debug. 前缀或只读属性白名单（ro.boot.* / ro.debuggable 等 9 项）");
            }
            target = key;
            value = propValue;
            extra = "";
        } else if ("scheduler.set".equals(type)) {
            String path = actionString(object, "path", where, errors);
            String nodeValue = actionString(object, "value", where, errors);
            if (path == null || nodeValue == null) return null;
            String node = schedulerNode(path);
            if (node == null) {
                addError(errors, where + "调度节点路径不在白名单内");
            } else if ("scaling_governor".equals(node)) {
                if (!GOV_VALUE.matcher(nodeValue).matches()) {
                    addError(errors, where + "scaling_governor 的 value 格式不合法");
                }
            } else if ("max_pwrlevel".equals(node) || "min_pwrlevel".equals(node)) {
                if (!PWR_VALUE.matcher(nodeValue).matches()) {
                    addError(errors, where + "pwrlevel 的 value 必须是 1..2 位十进制数字");
                }
            } else {
                if (!NUM_VALUE.matcher(nodeValue).matches()) {
                    addError(errors, where + "频率节点的 value 必须是 1..12 位十进制数字");
                }
            }
            target = path;
            value = nodeValue;
            extra = "";
        } else if ("hosts.add".equals(type)) {
            String ip = actionString(object, "ip", where, errors);
            String host = actionString(object, "host", where, errors);
            if (ip == null || host == null) return null;
            if (!IPV4.matcher(ip).matches()) {
                addError(errors, where + "hosts ip 必须是合法 IPv4 地址，且不允许前导零");
            }
            if (host.length() > 253 || !HOST.matcher(host).matches()) {
                addError(errors, where + "hosts host 必须是 1..253 字符的小写域名，"
                        + "至少含一个点，每个 label 为 1..63 且首尾不能是连字符");
            }
            target = ip;
            value = host;
            extra = "";
        } else if ("mount.bind".equals(type)) {
            String source = actionString(object, "source", where, errors);
            String dest = actionString(object, "target", where, errors);
            if (source == null || dest == null) return null;
            if (!validMountSource(source, packId)) {
                addError(errors, where + "mount source 必须是 "
                        + "/data/adb/capability/<当前 id>/ 下的受限路径，"
                        + "且不能包含 ..");
            }
            if (!HOSTS_TARGET.equals(dest)) {
                addError(errors, where + "mount target 只允许 " + HOSTS_TARGET);
            }
            target = dest;
            value = "";
            extra = source;
        } else {
            String pkg = actionString(object, "package", where, errors);
            String permission = actionString(object, "permission", where, errors);
            if (pkg == null || permission == null) return null;
            if (pkg.length() > 127 || !PACKAGE.matcher(pkg).matches()) {
                addError(errors, where + "authorize package 必须是合法包名，"
                        + "且长度不超过 127");
            }
            if (!PERMISSION.matcher(permission).matches()) {
                addError(errors, where + "authorize permission 必须匹配 "
                        + "android.permission.<大写> 白名单格式");
            }
            target = pkg;
            value = permission;
            extra = "";
        }

        return new Action(type, target, value, extra);
    }

    private static String actionString(JSONObject object, String field, String where,
                                       List<String> errors) {
        if (!object.has(field)) {
            addError(errors, where + "缺少字段 " + field);
            return null;
        }
        Object value = object.opt(field);
        if (!(value instanceof String)) {
            addError(errors, where + field + " 必须是字符串");
            return null;
        }
        return (String) value;
    }

    private static boolean isKnownType(String type) {
        return "prop.set".equals(type)
                || "scheduler.set".equals(type)
                || "hosts.add".equals(type)
                || "mount.bind".equals(type)
                || "authorize.package".equals(type);
    }

    private static boolean allowedActionField(String type, String field) {
        if ("prop.set".equals(type)) {
            return "type".equals(field) || "key".equals(field) || "value".equals(field);
        }
        if ("scheduler.set".equals(type)) {
            return "type".equals(field) || "path".equals(field) || "value".equals(field);
        }
        if ("hosts.add".equals(type)) {
            return "type".equals(field) || "ip".equals(field) || "host".equals(field);
        }
        if ("mount.bind".equals(type)) {
            return "type".equals(field) || "source".equals(field) || "target".equals(field);
        }
        if ("authorize.package".equals(type)) {
            return "type".equals(field) || "package".equals(field)
                    || "permission".equals(field);
        }
        return false;
    }

    private static String schedulerNode(String path) {
        Matcher matcher = CPU_PATH.matcher(path);
        if (matcher.matches()) return matcher.group(1);
        matcher = GPU_PATH.matcher(path);
        if (matcher.matches()) return matcher.group(1);
        return null;
    }

    private static boolean validMountSource(String source, String packId) {
        if (source == null || packId == null || packId.length() == 0) return false;
        String prefix = "/data/adb/capability/" + packId + "/";
        if (!source.startsWith(prefix)) return false;
        String remainder = source.substring(prefix.length());
        if (remainder.length() == 0 || remainder.contains("..")) return false;
        if (!MOUNT_REMAINDER.matcher(remainder).matches()) return false;
        String[] parts = remainder.split("/", -1);
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].length() == 0 || ".".equals(parts[i])) return false;
        }
        return true;
    }

    private static Integer strictInt(Object value) {
        if (value instanceof Integer) return (Integer) value;
        if (value instanceof Short) return Integer.valueOf(((Short) value).intValue());
        if (value instanceof Byte) return Integer.valueOf(((Byte) value).intValue());
        if (value instanceof Long) {
            long number = ((Long) value).longValue();
            if (number >= Integer.MIN_VALUE && number <= Integer.MAX_VALUE) {
                return Integer.valueOf((int) number);
            }
        }
        return null;
    }

    private static boolean hasControl(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x20 || (c >= 0x7f && c <= 0x9f)
                    || c == '\u2028' || c == '\u2029') {
                return true;
            }
        }
        return false;
    }

    /** 错误/日志外的输入片段：去掉控制字符并截断，避免错误文案被注入。 */
    private static String label(String text, int max) {
        if (text == null) return "";
        int limit = Math.min(text.length(), max);
        StringBuilder builder = new StringBuilder(limit + 1);
        for (int i = 0; i < limit; i++) {
            char c = text.charAt(i);
            if (c < 0x20 || (c >= 0x7f && c <= 0x9f)
                    || c == '\u2028' || c == '\u2029') {
                c = '?';
            }
            builder.append(c);
        }
        if (text.length() > limit) builder.append('…');
        return builder.toString();
    }

    private static String duplicateMessage(Action action) {
        StringBuilder builder = new StringBuilder("存在重复动作：");
        builder.append(action.type).append(" 的目标 ").append(label(action.target, 60));
        if (!action.value.isEmpty()) {
            builder.append(" / ").append(label(action.value, 60));
        }
        return builder.toString();
    }

    private static void addError(List<String> errors, String message) {
        if (errors.size() >= MAX_ERRORS) return;
        errors.add(message);
    }

    private static Result failure(List<String> errors) {
        return new Result(null, errors, Collections.<String>emptyList());
    }

    private static String sha256(byte[] bytes) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] hash = digest.digest(bytes);
        StringBuilder builder = new StringBuilder(hash.length * 2);
        for (int i = 0; i < hash.length; i++) {
            int value = hash[i] & 0xff;
            if (value < 0x10) builder.append('0');
            builder.append(Integer.toHexString(value));
        }
        return builder.toString();
    }
}
