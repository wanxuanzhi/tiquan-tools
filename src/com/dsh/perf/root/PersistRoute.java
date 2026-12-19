package com.dsh.perf.root;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * v0.31 持久化路线的声明式契约（只解析、只校验、不执行）。
 *
 * <p>本类是一个独立的严格 JSON 解析/校验器：不依赖 org.json，不执行 shell，
 * 不联网，不写文件。任何结构、枚举、参数或签名校验失败都让 {@code route=null}。
 * 错误最多累积 {@link #MAX_ERRORS} 条。</p>
 */
public final class PersistRoute {
    public static final int FORMAT = 1;
    /** 原始 UTF-8 文件上限。 */
    public static final int MAX_FILE_BYTES = 65536;
    /** 错误条数上限；任何失败 route=null。 */
    public static final int MAX_ERRORS = 20;

    public static final int MAX_STEPS = 32;
    public static final int MAX_PRECONDITIONS = 24;
    public static final int MAX_ROLLBACK = 16;
    public static final int MAX_SOURCES = 8;
    public static final int MAX_SNAPSHOT = 12;
    public static final int MAX_MONITOR = 8;

    public static final String SIG_PASS = "PASS";
    public static final String SIG_NONE = "NONE";
    public static final String SIG_FAIL = "FAIL";
    public static final String SIG_UNKNOWN = "UNKNOWN";

    public static final String VERIFIED_MESSAGE =
            "本版没有真机验证载体/公钥，不能声明 VERIFIED";

    private static final Set<String> TOP_KEYS = keySet(
            "format", "id", "version", "title", "summary", "scope", "carrier",
            "evidenceLevel", "risk", "requiresRoot", "requiresReboot", "kernel",
            "sources", "preconditions", "steps", "snapshot", "rollback", "monitor",
            "signature");
    private static final Set<String> KERNEL_KEYS = keySet(
            "release", "kmi", "patch", "soc", "bl", "gki");
    private static final Set<String> SOURCE_KEYS = keySet("repo", "ref", "sha256", "license");
    private static final Set<String> CONDITION_KEYS = keySet("type", "arg", "detail");
    private static final Set<String> STEP_KEYS = keySet("adapter", "label", "note");
    private static final Set<String> SIGNATURE_KEYS = keySet("alg", "keyId", "sig");
    private static final Set<String> CONDITION_TYPES = keySet(
            "CHANNEL_AVAILABLE", "BOOT_ID_MATCH", "FILE_EXISTS", "MODULE_PRESENT",
            "BOOT_GUARD_STATE", "USER_CONFIRM");
    private static final Set<String> CHANNEL_ARGS = keySet(
            "ROOT", "ROOTD", "SHIZUKU_SU", "DIRECT_SU", "SHIZUKU_SHELL");
    private static final Set<String> BOOT_GUARD_ARGS = keySet("CLEAN", "SAFE_MODE", "ANY");
    private static final Set<String> ADAPTERS = keySet(
            "CHANNEL_PROBE", "BOOT_STATE_READ", "MODULE_LIST_READ", "MODULE_PROBE_READ",
            "SELINUX_SNAPSHOT_READ", "CURRENT_BOOT_VERIFY", "CAPABILITY_APPLY",
            "CAPABILITY_ROLLBACK");

    private static final Pattern ID_PATTERN =
            Pattern.compile("^[a-z0-9](?:[a-z0-9._-]{0,62}[a-z0-9])?$");
    private static final Pattern RELEASE_PATTERN =
            Pattern.compile("^(?:ANY|\\d+\\.\\d+(?:\\.(?:\\d+|\\*))?)$");
    private static final Pattern KMI_PATTERN =
            Pattern.compile("^(?:ANY|android\\d+-\\d+\\.\\d+)$");
    private static final Pattern PATCH_PATTERN =
            Pattern.compile("^(?:ANY|UNPATCHED|PATCHED)$");
    private static final Pattern SOC_PATTERN =
            Pattern.compile("^(?:ANY|SM\\d{4,5})$", Pattern.CASE_INSENSITIVE);
    private static final Pattern BL_PATTERN =
            Pattern.compile("^(?:ANY|green|orange|yellow|red)$");
    private static final Pattern GKI_PATTERN =
            Pattern.compile("^(?:ANY|TRUE|FALSE)$");
    private static final Pattern BOOT_ID_PATTERN =
            Pattern.compile("^(?:ANY|[0-9a-fA-F]{8,64})$");
    private static final Pattern MODULE_ID_PATTERN =
            Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$");
    private static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-fA-F]{64}$");

    private PersistRoute() {}

    public enum Scope { CURRENT_BOOT, WARM_REBOOT, COLD_BOOT }

    public enum Carrier { NONE, MANAGER, KERNEL_MODULE, SYSTEM_UID_APP, EXTERNAL }

    public enum EvidenceLevel { DOCUMENTED, TEMPLATE, BLOCKED }

    public enum Risk { LOW, MEDIUM, HIGH, CRITICAL }

    public static final class Kernel {
        public final String release;
        public final String kmi;
        public final String patch;
        public final String soc;
        public final String bl;
        public final String gki;

        Kernel(String release, String kmi, String patch, String soc, String bl, String gki) {
            this.release = release;
            this.kmi = kmi;
            this.patch = patch;
            this.soc = soc;
            this.bl = bl;
            this.gki = gki;
        }
    }

    public static final class Source {
        public final String repo;
        public final String ref;
        public final String sha256;
        public final String license;

        Source(String repo, String ref, String sha256, String license) {
            this.repo = repo;
            this.ref = ref;
            this.sha256 = sha256;
            this.license = license;
        }
    }

    public static final class Precondition {
        public final String type;
        public final String arg;
        public final String detail;

        Precondition(String type, String arg, String detail) {
            this.type = type;
            this.arg = arg;
            this.detail = detail;
        }
    }

    public static final class Step {
        public final String adapter;
        public final String label;
        public final String note;

        Step(String adapter, String label, String note) {
            this.adapter = adapter;
            this.label = label;
            this.note = note == null ? "" : note;
        }
    }

    public static final class SignatureInfo {
        public final String alg;
        public final String keyId;
        public final String sig;

        SignatureInfo(String alg, String keyId, String sig) {
            this.alg = alg;
            this.keyId = keyId;
            this.sig = sig;
        }
    }

    public static final class Route {
        public final int format;
        public final String id;
        public final int version;
        public final String titleZh;
        public final String titleEn;
        public final String summary;
        public final Scope scope;
        public final Carrier carrier;
        public final EvidenceLevel evidenceLevel;
        public final Risk risk;
        public final boolean requiresRoot;
        public final boolean requiresReboot;
        public final Kernel kernel;
        public final List<Source> sources;
        public final List<Precondition> preconditions;
        public final List<Step> steps;
        public final List<String> snapshot;
        public final List<Step> rollback;
        public final List<String> monitor;
        public final SignatureInfo signature;

        Route(int format, String id, int version, String titleZh, String titleEn, String summary,
              Scope scope, Carrier carrier, EvidenceLevel evidenceLevel, Risk risk,
              boolean requiresRoot, boolean requiresReboot, Kernel kernel, List<Source> sources,
              List<Precondition> preconditions, List<Step> steps, List<String> snapshot,
              List<Step> rollback, List<String> monitor, SignatureInfo signature) {
            this.format = format;
            this.id = id;
            this.version = version;
            this.titleZh = titleZh;
            this.titleEn = titleEn;
            this.summary = summary;
            this.scope = scope;
            this.carrier = carrier;
            this.evidenceLevel = evidenceLevel;
            this.risk = risk;
            this.requiresRoot = requiresRoot;
            this.requiresReboot = requiresReboot;
            this.kernel = kernel;
            this.sources = Collections.unmodifiableList(sources);
            this.preconditions = Collections.unmodifiableList(preconditions);
            this.steps = Collections.unmodifiableList(steps);
            this.snapshot = Collections.unmodifiableList(snapshot);
            this.rollback = Collections.unmodifiableList(rollback);
            this.monitor = Collections.unmodifiableList(monitor);
            this.signature = signature;
        }

        public boolean signed() {
            return signature != null;
        }
    }

    public static final class Result {
        public final Route route;
        public final List<String> errors;
        public final List<String> warnings;
        /** 原始文件字节的 SHA-256；输入不可读时为空串。 */
        public final String rawSha256;
        /** canonical（去掉 signature、键排序、无空白）的 SHA-256；无法规范化时为 null。 */
        public final String canonicalSha256;
        /** 去掉 signature 后的 canonical JSON；无法规范化时为 null。 */
        public final String canonicalJson;
        /** PASS / NONE / FAIL / UNKNOWN。 */
        public final String signatureStatus;

        Result(Route route, List<String> errors, List<String> warnings, String rawSha256,
               String canonicalSha256, String canonicalJson, String signatureStatus) {
            this.route = route;
            this.errors = Collections.unmodifiableList(errors);
            this.warnings = Collections.unmodifiableList(warnings);
            this.rawSha256 = rawSha256 == null ? "" : rawSha256;
            this.canonicalSha256 = canonicalSha256;
            this.canonicalJson = canonicalJson;
            this.signatureStatus = signatureStatus == null ? SIG_UNKNOWN : signatureStatus;
        }

        public boolean isValid() {
            return route != null && errors.isEmpty();
        }

        public boolean signed() {
            return SIG_PASS.equals(signatureStatus);
        }
    }

    public static Result parse(String json) {
        return parse(json == null ? null : json.getBytes(StandardCharsets.UTF_8));
    }

    public static Result parse(byte[] raw) {
        Errors errors = new Errors();
        List<String> warnings = new ArrayList<String>();
        String rawSha = raw == null ? "" : sha256Hex(raw);
        if (raw == null) {
            errors.add("输入为空");
            return new Result(null, errors.list, warnings, rawSha, null, null, SIG_UNKNOWN);
        }
        if (raw.length > MAX_FILE_BYTES) {
            errors.add("文件超过 " + MAX_FILE_BYTES + " 字节上限（实际 " + raw.length + " 字节）");
            return new Result(null, errors.list, warnings, rawSha, null, null, SIG_UNKNOWN);
        }
        String text;
        try {
            text = decodeUtf8(raw);
        } catch (CharacterCodingException e) {
            errors.add("不是合法的 UTF-8 文本");
            return new Result(null, errors.list, warnings, rawSha, null, null, SIG_UNKNOWN);
        }
        if (text.length() > 0 && text.charAt(0) == '\uFEFF') {
            errors.add("不允许 UTF-8 BOM");
            return new Result(null, errors.list, warnings, rawSha, null, null, SIG_UNKNOWN);
        }

        Object parsed;
        try {
            parsed = new JsonParser(text).parse();
        } catch (JsonException e) {
            errors.add("JSON 解析失败：" + e.getMessage());
            return new Result(null, errors.list, warnings, rawSha, null, null, SIG_UNKNOWN);
        }
        if (!(parsed instanceof Map)) {
            errors.add("顶层必须是 JSON 对象");
            return new Result(null, errors.list, warnings, rawSha, null, null, SIG_UNKNOWN);
        }
        Map<String, Object> root = castMap(parsed);
        String canonicalJson = canonicalizeWithoutSignature(root);
        String canonicalSha = sha256Hex(canonicalJson.getBytes(StandardCharsets.UTF_8));

        onlyKeys(root, "顶层", errors, TOP_KEYS);

        // ---- 基本字段 ----
        Integer format = reqInt(root, "format", "顶层", errors);
        if (format != null && format.intValue() != FORMAT) {
            errors.add("format 必须为 " + FORMAT + "（实际 " + format + "）");
        }
        String id = reqString(root, "id", "顶层", errors);
        if (id != null && !ID_PATTERN.matcher(id).matches()) {
            errors.add("id 必须为 1-64 位小写字母/数字/._-，以字母或数字开头和结尾");
        }
        Integer version = reqInt(root, "version", "顶层", errors);
        if (version != null && version.intValue() < 1) {
            errors.add("version 必须为正整数");
        }
        String titleZh = null;
        String titleEn = null;
        Map<String, Object> title = reqObject(root, "title", "顶层", errors);
        if (title != null) {
            onlyKeys(title, "title", errors, "zh", "en");
            titleZh = reqString(title, "zh", "title", errors);
            titleEn = reqString(title, "en", "title", errors);
        }
        String summary = reqString(root, "summary", "顶层", errors);

        Scope scope = parseEnum(Scope.class, reqString(root, "scope", "顶层", errors),
                "scope", errors);
        Carrier carrier = parseEnum(Carrier.class, reqString(root, "carrier", "顶层", errors),
                "carrier", errors);
        String evidenceRaw = reqString(root, "evidenceLevel", "顶层", errors);
        EvidenceLevel evidenceLevel = null;
        if (evidenceRaw != null) {
            if ("VERIFIED".equals(evidenceRaw)) {
                errors.add("evidenceLevel=" + VERIFIED_MESSAGE);
            } else {
                try {
                    evidenceLevel = EvidenceLevel.valueOf(evidenceRaw);
                } catch (IllegalArgumentException e) {
                    errors.add("evidenceLevel 只允许 DOCUMENTED|TEMPLATE|BLOCKED（实际 "
                            + evidenceRaw + "）");
                }
            }
        }
        Risk risk = parseEnum(Risk.class, reqString(root, "risk", "顶层", errors), "risk", errors);
        Boolean requiresRoot = reqBool(root, "requiresRoot", "顶层", errors);
        Boolean requiresReboot = reqBool(root, "requiresReboot", "顶层", errors);

        Kernel kernel = parseKernel(root, errors);
        List<Source> sources = parseSources(root, errors);
        List<Precondition> preconditions = parsePreconditions(root, errors);
        List<Step> steps = parseSteps(root, "steps", MAX_STEPS, errors);
        List<String> snapshot = parseStringList(root, "snapshot", MAX_SNAPSHOT, errors);
        List<Step> rollback = parseSteps(root, "rollback", MAX_ROLLBACK, errors);
        List<String> monitor = parseStringList(root, "monitor", MAX_MONITOR, errors);

        // ---- 签名 ----
        SignatureInfo signature = null;
        String sigStatus = SIG_NONE;
        if (!root.containsKey("signature")) {
            errors.add("缺少字段 signature（可为 null）");
            sigStatus = SIG_UNKNOWN;
        } else if (root.get("signature") == null) {
            warnings.add("无签名：仅模板/契约，不能作为可信来源。");
            sigStatus = SIG_NONE;
        } else {
            sigStatus = SIG_FAIL;
            Object sv = root.get("signature");
            if (!(sv instanceof Map)) {
                errors.add("signature 必须是 null 或对象");
            } else {
                Map<String, Object> sm = castMap(sv);
                onlyKeys(sm, "signature", errors, SIGNATURE_KEYS);
                String alg = reqString(sm, "alg", "signature", errors);
                String keyId = reqString(sm, "keyId", "signature", errors);
                String sig = reqString(sm, "sig", "signature", errors);
                boolean shapeOk = alg != null && keyId != null && sig != null;
                if (alg != null && !PersistSignature.ALG.equals(alg)) {
                    errors.add("signature.alg 只支持 " + PersistSignature.ALG + "（实际 "
                            + alg + "）");
                    shapeOk = false;
                }
                if (keyId != null && !PersistSignature.isKnownKeyId(keyId)) {
                    errors.add("签名 keyId 不受信任：" + keyId + "；已拒绝导入");
                    shapeOk = false;
                }
                if (sig != null && !isHex(sig, -1)) {
                    errors.add("signature.sig 必须是十六进制 DER");
                    shapeOk = false;
                }
                if (shapeOk) {
                    if (PersistSignature.verify(keyId, canonicalSha, sig)) {
                        sigStatus = SIG_PASS;
                    } else {
                        errors.add("签名校验失败：公钥不匹配或签名内容被改动");
                    }
                    signature = new SignatureInfo(alg, keyId, sig);
                }
            }
        }

        if (!errors.isEmpty()) {
            return new Result(null, errors.list, warnings, rawSha, canonicalSha, canonicalJson,
                    sigStatus);
        }

        Route route = new Route(format.intValue(), id, version.intValue(), titleZh, titleEn,
                summary, scope, carrier, evidenceLevel, risk, requiresRoot.booleanValue(),
                requiresReboot.booleanValue(), kernel, sources, preconditions, steps, snapshot,
                rollback, monitor, signature);
        return new Result(route, errors.list, warnings, rawSha, canonicalSha, canonicalJson,
                sigStatus);
    }

    // ------------------------------------------------------------------
    // 字段解析
    // ------------------------------------------------------------------

    private static Kernel parseKernel(Map<String, Object> root, Errors errors) {
        Map<String, Object> k = reqObject(root, "kernel", "顶层", errors);
        if (k == null) return null;
        onlyKeys(k, "kernel", errors, KERNEL_KEYS);
        String release = reqString(k, "release", "kernel", errors);
        String kmi = reqString(k, "kmi", "kernel", errors);
        String patch = reqString(k, "patch", "kernel", errors);
        String soc = reqString(k, "soc", "kernel", errors);
        String bl = reqString(k, "bl", "kernel", errors);
        String gki = reqString(k, "gki", "kernel", errors);
        if (release != null && !RELEASE_PATTERN.matcher(release).matches()) {
            errors.add("kernel.release 只允许 ANY 或形如 6.1.* / 6.1.145");
        }
        if (kmi != null && !KMI_PATTERN.matcher(kmi).matches()) {
            errors.add("kernel.kmi 只允许 ANY 或形如 android14-6.1");
        }
        if (patch != null && !PATCH_PATTERN.matcher(patch).matches()) {
            errors.add("kernel.patch 只允许 ANY|UNPATCHED|PATCHED");
        }
        if (soc != null && !SOC_PATTERN.matcher(soc).matches()) {
            errors.add("kernel.soc 只允许 ANY 或形如 SM8650");
        }
        if (bl != null && !BL_PATTERN.matcher(bl).matches()) {
            errors.add("kernel.bl 只允许 ANY|green|orange|yellow|red");
        }
        if (gki != null && !GKI_PATTERN.matcher(gki).matches()) {
            errors.add("kernel.gki 只允许 ANY|TRUE|FALSE");
        }
        return new Kernel(release, kmi, patch, soc, bl, gki);
    }

    private static List<Source> parseSources(Map<String, Object> root, Errors errors) {
        List<Source> out = new ArrayList<Source>();
        Object v = root.get("sources");
        if (!(v instanceof List)) {
            errors.add("sources 必须是数组");
            return out;
        }
        List<?> arr = (List<?>) v;
        if (arr.size() > MAX_SOURCES) {
            errors.add("sources 超过 " + MAX_SOURCES + " 条上限（实际 " + arr.size() + "）");
        }
        for (int i = 0; i < arr.size(); i++) {
            String p = "sources[" + i + "]";
            Object o = arr.get(i);
            if (!(o instanceof Map)) {
                errors.add(p + " 必须是对象");
                continue;
            }
            Map<String, Object> m = castMap(o);
            onlyKeys(m, p, errors, SOURCE_KEYS);
            String repo = reqString(m, "repo", p, errors);
            String ref = reqAnyString(m, "ref", p, errors);
            String sha = reqAnyString(m, "sha256", p, errors);
            String license = reqString(m, "license", p, errors);
            if (sha != null && sha.length() > 0 && !SHA256_PATTERN.matcher(sha).matches()) {
                errors.add(p + ".sha256 必须是空串或 64 位十六进制");
            }
            out.add(new Source(repo, ref, sha, license));
        }
        return out;
    }

    private static List<Precondition> parsePreconditions(Map<String, Object> root, Errors errors) {
        List<Precondition> out = new ArrayList<Precondition>();
        Object v = root.get("preconditions");
        if (!(v instanceof List)) {
            errors.add("preconditions 必须是数组");
            return out;
        }
        List<?> arr = (List<?>) v;
        if (arr.size() > MAX_PRECONDITIONS) {
            errors.add("preconditions 超过 " + MAX_PRECONDITIONS + " 条上限（实际 "
                    + arr.size() + "）");
        }
        for (int i = 0; i < arr.size(); i++) {
            String p = "preconditions[" + i + "]";
            Object o = arr.get(i);
            if (!(o instanceof Map)) {
                errors.add(p + " 必须是对象");
                continue;
            }
            Map<String, Object> m = castMap(o);
            onlyKeys(m, p, errors, CONDITION_KEYS);
            String type = reqString(m, "type", p, errors);
            String arg = reqString(m, "arg", p, errors);
            String detail = reqString(m, "detail", p, errors);
            if (type != null) {
                if (!CONDITION_TYPES.contains(type)) {
                    errors.add(p + ".type 不支持：" + type);
                } else if (arg != null) {
                    validateConditionArg(type, arg, p + ".arg", errors);
                }
            }
            out.add(new Precondition(type, arg, detail));
        }
        return out;
    }

    private static List<Step> parseSteps(Map<String, Object> root, String field, int max,
                                         Errors errors) {
        List<Step> out = new ArrayList<Step>();
        Object v = root.get(field);
        if (!(v instanceof List)) {
            errors.add(field + " 必须是数组");
            return out;
        }
        List<?> arr = (List<?>) v;
        if (arr.size() > max) {
            errors.add(field + " 超过 " + max + " 条上限（实际 " + arr.size() + "）");
        }
        for (int i = 0; i < arr.size(); i++) {
            String p = field + "[" + i + "]";
            Object o = arr.get(i);
            if (!(o instanceof Map)) {
                errors.add(p + " 必须是对象");
                continue;
            }
            Map<String, Object> m = castMap(o);
            onlyKeys(m, p, errors, STEP_KEYS);
            String adapter = reqString(m, "adapter", p, errors);
            if (adapter != null && !ADAPTERS.contains(adapter)) {
                errors.add(p + ".adapter 不支持：" + adapter);
            }
            String label = reqString(m, "label", p, errors);
            String note = optNonEmptyString(m, "note", p, errors);
            out.add(new Step(adapter, label, note));
        }
        return out;
    }

    private static List<String> parseStringList(Map<String, Object> root, String field, int max,
                                                Errors errors) {
        List<String> out = new ArrayList<String>();
        Object v = root.get(field);
        if (!(v instanceof List)) {
            errors.add(field + " 必须是数组");
            return out;
        }
        List<?> arr = (List<?>) v;
        if (arr.size() > max) {
            errors.add(field + " 超过 " + max + " 条上限（实际 " + arr.size() + "）");
        }
        for (int i = 0; i < arr.size(); i++) {
            Object o = arr.get(i);
            if (!(o instanceof String)) {
                errors.add(field + "[" + i + "] 必须是字符串");
                continue;
            }
            String s = (String) o;
            if (s.trim().length() == 0) {
                errors.add(field + "[" + i + "] 不能为空");
            }
            out.add(s);
        }
        return out;
    }

    private static void validateConditionArg(String type, String arg, String path, Errors errors) {
        if ("CHANNEL_AVAILABLE".equals(type)) {
            if (!CHANNEL_ARGS.contains(arg)) {
                errors.add(path + "（" + type + "）只允许 ROOT|ROOTD|SHIZUKU_SU|DIRECT_SU|SHIZUKU_SHELL");
            }
        } else if ("BOOT_ID_MATCH".equals(type)) {
            if (!BOOT_ID_PATTERN.matcher(arg).matches()) {
                errors.add(path + "（" + type + "）只允许 ANY 或 8-64 位十六进制");
            }
        } else if ("FILE_EXISTS".equals(type)) {
            if (!safeAbsolutePath(arg)) {
                errors.add(path + "（" + type + "）必须是绝对安全路径（禁止 ..、//、反斜杠与控制字符）");
            }
        } else if ("MODULE_PRESENT".equals(type)) {
            if (!MODULE_ID_PATTERN.matcher(arg).matches()) {
                errors.add(path + "（" + type + "）必须是合法模块 id（1-64 位字母数字._-）");
            }
        } else if ("BOOT_GUARD_STATE".equals(type)) {
            if (!BOOT_GUARD_ARGS.contains(arg)) {
                errors.add(path + "（" + type + "）只允许 CLEAN|SAFE_MODE|ANY");
            }
        } else if ("USER_CONFIRM".equals(type)) {
            if (!"REQUIRED".equals(arg)) {
                errors.add(path + "（" + type + "）只允许 REQUIRED");
            }
        }
    }

    private static boolean safeAbsolutePath(String p) {
        if (p == null || p.length() < 2 || p.length() > 256) return false;
        if (p.charAt(0) != '/') return false;
        if (p.charAt(p.length() - 1) == '/') return false;
        if (p.contains("..") || p.contains("//") || p.indexOf('\\') >= 0) return false;
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '/' || c == '.' || c == '_'
                    || c == '-' || c == '+';
            if (!ok) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------
    // 基础校验辅助
    // ------------------------------------------------------------------

    private static void onlyKeys(Map<String, Object> o, String path, Errors errors, Set<String> allowed) {
        for (String k : o.keySet()) {
            if (!allowed.contains(k)) errors.add(path + " 包含未知字段：" + k);
        }
    }

    private static void onlyKeys(Map<String, Object> o, String path, Errors errors, String... allowed) {
        onlyKeys(o, path, errors, keySet(allowed));
    }

    private static Map<String, Object> reqObject(Map<String, Object> o, String key, String path,
                                                 Errors errors) {
        Object v = o.get(key);
        if (!(v instanceof Map)) {
            errors.add(path + "." + key + " 必须是对象");
            return null;
        }
        return castMap(v);
    }

    private static String reqString(Map<String, Object> o, String key, String path, Errors errors) {
        Object v = o.get(key);
        if (!(v instanceof String)) {
            errors.add(path + "." + key + " 必须是字符串");
            return null;
        }
        String s = (String) v;
        if (s.trim().length() == 0) {
            errors.add(path + "." + key + " 不能为空");
            return null;
        }
        return s;
    }

    private static String reqAnyString(Map<String, Object> o, String key, String path,
                                       Errors errors) {
        Object v = o.get(key);
        if (!(v instanceof String)) {
            errors.add(path + "." + key + " 必须是字符串");
            return null;
        }
        return (String) v;
    }

    private static String optNonEmptyString(Map<String, Object> o, String key, String path,
                                            Errors errors) {
        if (!o.containsKey(key)) return "";
        Object v = o.get(key);
        if (!(v instanceof String)) {
            errors.add(path + "." + key + " 必须是字符串");
            return null;
        }
        String s = (String) v;
        if (s.trim().length() == 0) {
            errors.add(path + "." + key + " 不能为空");
            return null;
        }
        return s;
    }

    private static Boolean reqBool(Map<String, Object> o, String key, String path, Errors errors) {
        Object v = o.get(key);
        if (!(v instanceof Boolean)) {
            errors.add(path + "." + key + " 必须是布尔值 true/false");
            return null;
        }
        return (Boolean) v;
    }

    private static Integer reqInt(Map<String, Object> o, String key, String path, Errors errors) {
        Object v = o.get(key);
        if (!(v instanceof BigDecimal)) {
            errors.add(path + "." + key + " 必须是整数");
            return null;
        }
        try {
            return Integer.valueOf(((BigDecimal) v).intValueExact());
        } catch (ArithmeticException e) {
            errors.add(path + "." + key + " 必须是整数");
            return null;
        }
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> cls, String raw, String path,
                                                   Errors errors) {
        if (raw == null) return null;
        try {
            return Enum.valueOf(cls, raw);
        } catch (IllegalArgumentException e) {
            errors.add(path + " 不支持：" + raw);
            return null;
        }
    }

    private static boolean isHex(String s, int expectedLength) {
        if (s == null) return false;
        if (expectedLength > 0 && s.length() != expectedLength) return false;
        if (expectedLength < 0 && (s.length() == 0 || (s.length() & 1) != 0)) return false;
        for (int i = 0; i < s.length(); i++) {
            if (Character.digit(s.charAt(i), 16) < 0) return false;
        }
        return true;
    }

    private static Set<String> keySet(String... keys) {
        return Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(keys)));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object o) {
        return (Map<String, Object>) o;
    }

    private static final class Errors {
        final List<String> list = new ArrayList<String>();

        void add(String message) {
            if (message != null && list.size() < MAX_ERRORS) list.add(message);
        }

        boolean isEmpty() {
            return list.isEmpty();
        }
    }

    // ------------------------------------------------------------------
    // 规范化与哈希
    // ------------------------------------------------------------------

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return PersistSignature.bytesToHex(md.digest(data));
        } catch (Throwable e) {
            return "";
        }
    }

    public static String sha256Hex(String text) {
        return sha256Hex(text == null ? new byte[0] : text.getBytes(StandardCharsets.UTF_8));
    }

    /** 去掉顶层 signature，递归按键排序，输出无空白的 JSON。 */
    static String canonicalizeWithoutSignature(Map<String, Object> root) {
        TreeMap<String, Object> copy = new TreeMap<String, Object>();
        for (Map.Entry<String, Object> e : root.entrySet()) {
            if ("signature".equals(e.getKey())) continue;
            copy.put(e.getKey(), e.getValue());
        }
        StringBuilder sb = new StringBuilder();
        writeCanonical(copy, sb);
        return sb.toString();
    }

    private static void writeCanonical(Object v, StringBuilder sb) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof String) {
            writeJsonString((String) v, sb);
        } else if (v instanceof Boolean) {
            sb.append(((Boolean) v).booleanValue() ? "true" : "false");
        } else if (v instanceof BigDecimal) {
            BigDecimal bd = (BigDecimal) v;
            if (bd.scale() <= 0) {
                sb.append(bd.toBigInteger().toString());
            } else {
                sb.append(bd.stripTrailingZeros().toPlainString());
            }
        } else if (v instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) v;
            TreeMap<String, Object> sorted = new TreeMap<String, Object>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                sorted.put(String.valueOf(e.getKey()), e.getValue());
            }
            sb.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> e : sorted.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                writeJsonString(e.getKey(), sb);
                sb.append(':');
                writeCanonical(e.getValue(), sb);
            }
            sb.append('}');
        } else if (v instanceof List) {
            List<?> l = (List<?>) v;
            sb.append('[');
            for (int i = 0; i < l.size(); i++) {
                if (i > 0) sb.append(',');
                writeCanonical(l.get(i), sb);
            }
            sb.append(']');
        } else {
            sb.append("null");
        }
    }

    private static void writeJsonString(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }

    private static String decodeUtf8(byte[] raw) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(raw)).toString();
    }

    // ------------------------------------------------------------------
    // 严格 JSON 解析器（RFC 8259 子集：完整 JSON，拒绝重复键/注释/尾逗号/非整数形式错误）
    // ------------------------------------------------------------------

    private static final class JsonException extends Exception {
        JsonException(String message) {
            super(message);
        }
    }

    private static final class JsonParser {
        private static final int MAX_DEPTH = 32;
        private final String s;
        private int pos;
        private int depth;

        JsonParser(String s) {
            this.s = s;
        }

        Object parse() throws JsonException {
            skipWs();
            Object v = value();
            skipWs();
            if (pos != s.length()) throw new JsonException("根值后存在多余字符（位置 " + pos + "）");
            return v;
        }

        private Object value() throws JsonException {
            if (pos >= s.length()) throw new JsonException("意外结束");
            char c = s.charAt(pos);
            switch (c) {
                case '{': return object();
                case '[': return array();
                case '"': return string();
                case 't': expectWord("true"); return Boolean.TRUE;
                case 'f': expectWord("false"); return Boolean.FALSE;
                case 'n': expectWord("null"); return null;
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) return number();
                    throw new JsonException("非法字符 '" + printable(c) + "'（位置 " + pos + "）");
            }
        }

        private Map<String, Object> object() throws JsonException {
            enter();
            pos++; // {
            LinkedHashMap<String, Object> map = new LinkedHashMap<String, Object>();
            skipWs();
            if (peek('}')) {
                pos++;
                depth--;
                return map;
            }
            while (true) {
                skipWs();
                if (!peek('"')) throw new JsonException("对象键必须是字符串（位置 " + pos + "）");
                String key = string();
                skipWs();
                if (!peek(':')) throw new JsonException("缺少 ':'（位置 " + pos + "）");
                pos++;
                skipWs();
                Object val = value();
                if (map.containsKey(key)) {
                    throw new JsonException("重复的对象键：" + key);
                }
                map.put(key, val);
                skipWs();
                if (peek(',')) {
                    pos++;
                    continue;
                }
                if (peek('}')) {
                    pos++;
                    depth--;
                    return map;
                }
                throw new JsonException("对象中缺少 ',' 或 '}'（位置 " + pos + "）");
            }
        }

        private List<Object> array() throws JsonException {
            enter();
            pos++; // [
            ArrayList<Object> list = new ArrayList<Object>();
            skipWs();
            if (peek(']')) {
                pos++;
                depth--;
                return list;
            }
            while (true) {
                skipWs();
                Object val = value();
                list.add(val);
                skipWs();
                if (peek(',')) {
                    pos++;
                    continue;
                }
                if (peek(']')) {
                    pos++;
                    depth--;
                    return list;
                }
                throw new JsonException("数组中缺少 ',' 或 ']'（位置 " + pos + "）");
            }
        }

        private String string() throws JsonException {
            pos++; // opening quote
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') {
                    String out = sb.toString();
                    if (!validSurrogates(out)) {
                        throw new JsonException("字符串包含不成对的 UTF-16 代理项");
                    }
                    return out;
                }
                if (c == '\\') {
                    if (pos >= s.length()) throw new JsonException("字符串转义不完整");
                    char e = s.charAt(pos++);
                    switch (e) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u':
                            if (pos + 4 > s.length()) throw new JsonException("\\u 转义不完整");
                            int cp = 0;
                            for (int i = 0; i < 4; i++) {
                                int d = Character.digit(s.charAt(pos + i), 16);
                                if (d < 0) throw new JsonException("\\u 转义不是十六进制");
                                cp = (cp << 4) | d;
                            }
                            pos += 4;
                            sb.append((char) cp);
                            break;
                        default:
                            throw new JsonException("不支持的转义 \\" + e);
                    }
                } else if (c < 0x20) {
                    throw new JsonException("字符串包含未转义控制字符");
                } else {
                    sb.append(c);
                }
            }
            throw new JsonException("字符串未闭合");
        }

        private Object number() throws JsonException {
            int start = pos;
            if (peek('-')) pos++;
            if (pos >= s.length()) throw new JsonException("数字不完整");
            char c = s.charAt(pos);
            if (c == '0') {
                pos++;
                if (pos < s.length() && s.charAt(pos) >= '0' && s.charAt(pos) <= '9') {
                    throw new JsonException("数字不允许前导零");
                }
            } else if (c >= '1' && c <= '9') {
                while (pos < s.length() && isDigit(s.charAt(pos))) pos++;
            } else {
                throw new JsonException("数字格式非法");
            }
            if (peek('.')) {
                pos++;
                int fracStart = pos;
                while (pos < s.length() && isDigit(s.charAt(pos))) pos++;
                if (pos == fracStart) throw new JsonException("小数点后缺少数字");
            }
            if (peek('e') || peek('E')) {
                pos++;
                if (peek('+') || peek('-')) pos++;
                int expStart = pos;
                while (pos < s.length() && isDigit(s.charAt(pos))) pos++;
                if (pos == expStart) throw new JsonException("指数缺少数字");
            }
            String raw = s.substring(start, pos);
            try {
                BigDecimal bd = new BigDecimal(raw);
                // schema 只用小整数；限制长度/指数，避免规范化时构造超大 BigInteger。
                if (raw.length() > 64 || bd.precision() > 64
                        || Math.abs((long) bd.scale()) > 200) {
                    throw new JsonException("数字过长或指数过大");
                }
                return bd;
            } catch (NumberFormatException e) {
                throw new JsonException("数字超出范围：" + raw);
            }
        }

        private void expectWord(String word) throws JsonException {
            if (!s.startsWith(word, pos)) throw new JsonException("非法字面量（位置 " + pos + "）");
            pos += word.length();
        }

        private void enter() throws JsonException {
            depth++;
            if (depth > MAX_DEPTH) throw new JsonException("JSON 嵌套超过 " + MAX_DEPTH + " 层");
        }

        private void skipWs() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
                else break;
            }
        }

        private boolean peek(char c) {
            return pos < s.length() && s.charAt(pos) == c;
        }

        private static boolean isDigit(char c) {
            return c >= '0' && c <= '9';
        }

        private static String printable(char c) {
            return c < 0x20 || c > 0x7E ? String.format("\\u%04x", (int) c) : String.valueOf(c);
        }

        private static boolean validSurrogates(String s) {
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (Character.isHighSurrogate(c)) {
                    if (i + 1 >= s.length() || !Character.isLowSurrogate(s.charAt(i + 1))) {
                        return false;
                    }
                    i++;
                } else if (Character.isLowSurrogate(c)) {
                    return false;
                }
            }
            return true;
        }
    }
}
