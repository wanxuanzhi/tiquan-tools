package com.dsh.perf.root;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 模块 / 临时 root 的只读审计工具（纯 Java，不依赖 Android API、不执行命令、不联网、不删除或启停任何模块）。
 *
 * <p><b>触发范围（调用方必须遵守）：</b>危险脚本/二进制静态检查与运行期检查只在“刷入临时 root、
 * 刷入/更新模块、运行/拉起模块”这三个时点调用；{@link #compatibility(List, Environment)}
 * 是可常驻的轻量兼容性检查，可在每次读取模块列表或进入模块页时调用。它不扫描脚本正文，也不采集运行期证据。
 * 临时 root、模块安装和运行本身不在本类实现。</p>
 *
 * <p>本类的输入可以是实时读取的目录/ZIP，也可以由调用方（例如通过现有 su 通道）读取后
 * 用 {@link ModuleSnapshot.Builder} 构造。没有 root 时只能分析已有快照或自己有权读取的 ZIP，
 * 不能据此声称当前已安装模块安全。</p>
 *
 * <p><b>能力边界：</b>所有规则都是启发式，不懂完整 shell、不会反编译 ELF/APK/DEX，也看不到运行期
 * 生成的脚本、WebUI JS 或加密载荷；必须人工确认高风险项，不能保证 100% 防格机或病毒。</p>
 */
public final class ModuleSafety {
    private ModuleSafety() {}

    public enum Severity {
        INFO, LOW, MEDIUM, HIGH, CRITICAL
    }

    /** 允许触发静态/动态安全检测的三种动作；兼容性检测不受此限制。 */
    public enum Trigger {
        /** 刷入 / 接入临时 root 前后。 */
        TEMP_ROOT,
        /** 刷入、更新或安装模块前后。 */
        MODULE_INSTALL,
        /** 运行、拉起模块或执行模块脚本前后。 */
        MODULE_RUN
    }

    public static final int MAX_TEXT_BYTES = 256 * 1024;
    public static final int MAX_TOTAL_TEXT_BYTES = 8 * 1024 * 1024;
    public static final long MAX_ZIP_BYTES = 256L * 1024 * 1024;
    public static final long MAX_ZIP_UNCOMPRESSED_BYTES = 512L * 1024 * 1024;
    public static final int MAX_ENTRIES = 20000;
    public static final long MAX_HASH_FILE_BYTES = 32L * 1024 * 1024;
    public static final long MAX_HASH_TOTAL_BYTES = 256L * 1024 * 1024;
    public static final int MAX_OVERLAY_CONFLICTS = 200;

    private static final String[] PROTECTED_WRITE_ROOTS = {
            "/system", "/vendor", "/boot", "/dev/block", "/metadata", "/persist",
            "/proc/sysrq-trigger", "/sys/fs/selinux"
    };
    private static final String[] SENSITIVE_PATHS = {
            "/data/misc/keystore", "/data/misc/user", "/data/system/users",
            "/data/system/packages.xml", "/efs/", "/persist/", "/vendor/firmware",
            "/dev/block/by-name", "/proc/sysrq-trigger", "/sys/fs/selinux"
    };
    private static final String[] SENSITIVE_PROPS = {
            "ro.debuggable", "ro.secure", "ro.adb.secure", "ro.boot.verifiedbootstate",
            "ro.boot.flash.locked", "ro.boot.vbmeta.device_state", "persist.sys.usb.config"
    };
    private static final String[] ABI_NAMES = {
            "arm64-v8a", "armeabi-v7a", "armeabi", "x86_64", "x86", "riscv64", "mips64", "mips"
    };
    private static final String[] ZYGISK_PROVIDER_IDS = {
            "zygisksu", "zygisk_next", "zygisknext", "rezygisk", "neozygisk", "krizygisk"
    };
    private static final String[] XPOSED_PROVIDER_IDS = {
            "zygisk_lsposed", "zygisk_vector", "lsposed", "edxposed", "vector"
    };
    private static final String[] BINARY_DOC_EXTENSIONS = {
            ".so", ".apk", ".dex", ".jar", ".zip", ".gz", ".xz", ".bz2", ".lz4", ".7z", ".tar",
            ".img", ".bin", ".ko", ".elf", ".png", ".jpg", ".jpeg", ".webp", ".gif", ".ico",
            ".ttf", ".otf", ".mp3", ".mp4", ".wav", ".ogg", ".db", ".sqlite", ".woff", ".woff2",
            ".pdf", ".md", ".txt", ".html", ".htm", ".css", ".js", ".mjs", ".json", ".svg"
    };
    private static final Set<String> TEXT_NAMES = new HashSet<String>(Arrays.asList(
            "module.prop", "module.yaml", "system.prop", "sepolicy.rule", "preinit/preinit.conf",
            "update-binary", "updater-script"
    ));
    private static final Set<String> SHELL_BASE_NAMES = new HashSet<String>(Arrays.asList(
            "update-binary"
    ));

    // ---------- 公共数据模型 ----------

    /** 一条审计发现。{@code compatibility=true} 表示它来自常驻兼容性检查。 */
    public static final class Finding {
        public final String code;
        public final Severity severity;
        public final List<String> modules;
        public final String module;
        public final String path;
        public final int line;
        public final String evidence;
        public final String message;
        public final boolean compatibility;
        public final boolean requiresConfirmation;

        Finding(String code, Severity severity, List<String> modules, String path, int line,
                String evidence, String message, boolean compatibility) {
            this.code = code == null ? "UNKNOWN" : code;
            this.severity = severity == null ? Severity.INFO : severity;
            List<String> list = new ArrayList<String>();
            if (modules != null) {
                for (String s : modules) {
                    if (s != null && s.trim().length() > 0 && !list.contains(s.trim())) {
                        list.add(s.trim());
                    }
                }
            }
            this.modules = Collections.unmodifiableList(list);
            this.module = list.isEmpty() ? "" : list.get(0);
            this.path = path == null ? "" : path;
            this.line = Math.max(0, line);
            this.evidence = oneLine(evidence, 240);
            this.message = message == null ? "" : message;
            this.compatibility = compatibility;
            this.requiresConfirmation = this.severity == Severity.HIGH
                    || this.severity == Severity.CRITICAL;
        }

        public boolean isHighOrCritical() {
            return severity == Severity.HIGH || severity == Severity.CRITICAL;
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append(severity).append(' ').append(code);
            if (!module.isEmpty()) sb.append(" [").append(module).append(']');
            if (!path.isEmpty()) sb.append(" ").append(path);
            if (line > 0) sb.append(':').append(line);
            if (!evidence.isEmpty()) sb.append(" | ").append(evidence);
            return sb.toString();
        }
    }

    /** 一个模块的离线快照。不保存 root 通道，也不持有 Context。 */
    public static final class ModuleSnapshot {
        public final String folder;
        public final String modulePropText;
        public final Map<String, String> props;
        public final boolean enabled;
        public final boolean pendingUpdate;
        public final boolean fromZip;
        public final List<String> files;
        public final List<String> symlinks;
        public final Map<String, String> texts;
        public final Map<String, String> hashes;
        public final String zipSha256;
        public final List<Finding> structuralFindings;

        private final Set<String> fileSet;

        private ModuleSnapshot(Builder b) {
            this.folder = b.folder == null ? "" : b.folder;
            this.modulePropText = b.modulePropText;
            this.enabled = b.enabled;
            this.pendingUpdate = b.pendingUpdate;
            this.fromZip = b.fromZip;
            this.zipSha256 = b.zipSha256;

            List<String> sortedFiles = new ArrayList<String>(b.files);
            Collections.sort(sortedFiles);
            this.files = Collections.unmodifiableList(sortedFiles);
            this.symlinks = Collections.unmodifiableList(new ArrayList<String>(b.symlinks));
            this.texts = Collections.unmodifiableMap(new LinkedHashMap<String, String>(b.texts));
            this.hashes = Collections.unmodifiableMap(new LinkedHashMap<String, String>(b.hashes));
            this.structuralFindings = Collections.unmodifiableList(new ArrayList<Finding>(b.structural));

            Map<String, String> all = new LinkedHashMap<String, String>();
            ParsedProps parsed = parseModuleProp(b.modulePropText);
            if (parsed != null) all.putAll(parsed.props);
            for (Map.Entry<String, String> e : b.props.entrySet()) {
                all.put(e.getKey(), e.getValue());
            }
            this.props = Collections.unmodifiableMap(all);

            HashSet<String> fs = new HashSet<String>();
            fs.addAll(sortedFiles);
            this.fileSet = Collections.unmodifiableSet(fs);
        }

        public boolean hasFile(String relativePath) {
            return relativePath != null && fileSet.contains(relativePath);
        }

        public boolean hasDir(String prefix) {
            if (prefix == null || prefix.length() == 0) return false;
            String p = prefix.endsWith("/") ? prefix : prefix + "/";
            for (String f : files) {
                if (f.startsWith(p)) return true;
            }
            return false;
        }

        public String prop(String key) {
            return key == null ? null : props.get(key);
        }

        public String idOrFolder() {
            String id = props.get("id");
            if (id != null && id.trim().length() > 0) return id.trim();
            return folder == null ? "" : folder;
        }

        public String label() {
            String id = idOrFolder();
            return id.length() == 0 ? "?" : id;
        }

        public boolean isOneshot() {
            return isTrueFlag(props.get("oneshot"));
        }

        public boolean isMetamodule() {
            return isTrueFlag(props.get("metamodule"));
        }

        public boolean skipMount() {
            return hasFile("skip_mount");
        }

        public boolean removePending() {
            return hasFile("remove");
        }

        /** shell dump 是否不完整/不可用；调用方不要用这种快照做“兼容性没问题”的结论。 */
        public boolean hasCollectionProblem() {
            for (Finding f : structuralFindings) {
                if (f.code.equals("SHELL_DUMP_INVALID") || f.code.equals("SHELL_DUMP_TRUNCATED")
                        || f.code.equals("SHELL_DUMP_NO_DIR") || f.code.equals("SHELL_DUMP_NO_BASE64")
                        || f.code.equals("READ_UNREADABLE") || f.code.equals("READ_TOO_MANY_FILES")) {
                    return true;
                }
            }
            return false;
        }
    }

    /** 从目录 / su 输出 / ZIP 构造快照；构造本身不做安全结论。 */
    public static final class Builder {
        private final String folder;
        private String modulePropText;
        private final Map<String, String> props = new LinkedHashMap<String, String>();
        private boolean enabled = true;
        private boolean pendingUpdate;
        private boolean fromZip;
        private String zipSha256;
        private final LinkedHashSet<String> files = new LinkedHashSet<String>();
        private final List<String> symlinks = new ArrayList<String>();
        private final Map<String, String> texts = new LinkedHashMap<String, String>();
        private final Map<String, String> hashes = new LinkedHashMap<String, String>();
        private final List<Finding> structural = new ArrayList<Finding>();

        public Builder(String folder) {
            this.folder = folder;
        }

        public Builder moduleProp(String rawText) {
            this.modulePropText = rawText;
            return this;
        }

        public Builder putProp(String key, String value) {
            if (key != null) props.put(key.trim(), value == null ? "" : value);
            return this;
        }

        public Builder enabled(boolean value) {
            this.enabled = value;
            return this;
        }

        public Builder pendingUpdate(boolean value) {
            this.pendingUpdate = value;
            return this;
        }

        public Builder fromZip(boolean value) {
            this.fromZip = value;
            return this;
        }

        public Builder zipSha256(String value) {
            this.zipSha256 = value;
            return this;
        }

        public Builder file(String relativePath) {
            String p = cleanRelativePath(relativePath);
            if (p.length() > 0) files.add(p);
            return this;
        }

        public Builder symlink(String relativePath) {
            String p = cleanRelativePath(relativePath);
            if (p.length() > 0) symlinks.add(p);
            return this;
        }

        public Builder text(String relativePath, String text) {
            String p = cleanRelativePath(relativePath);
            if (p.length() == 0 || text == null) return this;
            files.add(p);
            texts.put(p, text);
            return this;
        }

        public Builder hash(String relativePath, String sha256Hex) {
            String p = cleanRelativePath(relativePath);
            if (p.length() == 0 || sha256Hex == null) return this;
            files.add(p);
            hashes.put(p, sha256Hex.trim().toLowerCase(Locale.ROOT));
            return this;
        }

        public ModuleSnapshot build() {
            return new ModuleSnapshot(this);
        }
    }

    /** 一次设备/root 环境描述；只影响兼容性和提示，不用于结论加码。 */
    public static final class Environment {
        public final String rootManager;
        public final String rootMode;
        public final int sdkInt;
        public final List<String> supportedAbis;

        public Environment(String rootManager, String rootMode, int sdkInt, List<String> supportedAbis) {
            this.rootManager = rootManager == null ? "" : rootManager;
            this.rootMode = rootMode == null ? "" : rootMode;
            this.sdkInt = sdkInt;
            List<String> abis = new ArrayList<String>();
            if (supportedAbis != null) {
                for (String a : supportedAbis) {
                    if (a != null && a.trim().length() > 0) abis.add(a.trim().toLowerCase(Locale.ROOT));
                }
            }
            this.supportedAbis = Collections.unmodifiableList(abis);
        }

        public boolean isKernelSU() {
            String m = rootManager.toLowerCase(Locale.ROOT);
            if (m.indexOf("kernelsu") >= 0 || m.indexOf("suki") >= 0 || m.indexOf("resukisu") >= 0) return true;
            // late-load 是 KernelSU 的运行时概念；调用方没填 rootManager 时按 KernelSU 处理。
            return m.length() == 0 && isLateLoad();
        }

        public boolean isLateLoad() {
            return rootMode.toLowerCase(Locale.ROOT).indexOf("late") >= 0;
        }
    }

    public static final class BootRecord {
        public final long wallTimeMs;
        public final int bootCount;
        public final long uptimeSeconds;
        /** 本次成功启动记录的构建指纹；旧记录/未知时为空。只留本地，不上传。 */
        public final String buildFingerprint;

        public BootRecord(long wallTimeMs, int bootCount, long uptimeSeconds) {
            this(wallTimeMs, bootCount, uptimeSeconds, "");
        }

        public BootRecord(long wallTimeMs, int bootCount, long uptimeSeconds, String buildFingerprint) {
            this.wallTimeMs = wallTimeMs;
            this.bootCount = bootCount;
            this.uptimeSeconds = uptimeSeconds;
            this.buildFingerprint = buildFingerprint == null ? "" : buildFingerprint;
        }
    }

    /**
     * 调用方采集的运行期证据。这里只分析，不采集：进程名/日志只能来自调用方授权读取的结果。
     * 预期进程为可选项；没有给出时不做进程结论。
     */
    public static final class RuntimeEvidence {
        public final List<BootRecord> bootHistory;
        public final List<String> runningProcesses;
        public final List<String> expectedProcesses;
        public final List<String> logLines;
        public final boolean rootAvailable;

        public RuntimeEvidence(List<BootRecord> bootHistory, List<String> runningProcesses,
                               List<String> expectedProcesses, List<String> logLines,
                               boolean rootAvailable) {
            this.bootHistory = copy(bootHistory);
            this.runningProcesses = copy(runningProcesses);
            this.expectedProcesses = copy(expectedProcesses);
            this.logLines = copy(logLines);
            this.rootAvailable = rootAvailable;
        }

        private static <T> List<T> copy(List<T> src) {
            List<T> out = new ArrayList<T>();
            if (src != null) {
                for (T t : src) if (t != null) out.add(t);
            }
            return Collections.unmodifiableList(out);
        }
    }

    public static final class AuditReport {
        public final List<Finding> findings;
        public final List<ModuleSnapshot> modules;
        /** 仅当调用方提供了预期 SHA-256 且与本 ZIP 的 SHA-256 一致时为 true。 */
        public final boolean hashVerified;

        AuditReport(List<Finding> findings, List<ModuleSnapshot> modules) {
            this(findings, modules, false);
        }

        AuditReport(List<Finding> findings, List<ModuleSnapshot> modules, boolean hashVerified) {
            this.findings = Collections.unmodifiableList(new ArrayList<Finding>(findings));
            List<ModuleSnapshot> ms = new ArrayList<ModuleSnapshot>();
            if (modules != null) {
                for (ModuleSnapshot m : modules) if (m != null) ms.add(m);
            }
            this.modules = Collections.unmodifiableList(ms);
            this.hashVerified = hashVerified;
        }

        public int count(Severity severity) {
            int n = 0;
            if (severity == null) return 0;
            for (Finding f : findings) if (f.severity == severity) n++;
            return n;
        }

        public Severity maxSeverity() {
            Severity best = null;
            for (Finding f : findings) {
                if (best == null || f.severity.ordinal() > best.ordinal()) best = f.severity;
            }
            return best;
        }

        public boolean requiresConfirmation() {
            for (Finding f : findings) if (f.requiresConfirmation) return true;
            return false;
        }
    }

    // ---------- 常驻兼容性检查 ----------

    /**
     * 常驻检查：不扫描脚本正文、不采集动态证据、不触发 root。
     * modules 应是同一个生效集合（当前已启用集合，或“下次开机”的替换集合）；不要把旧版和
     * modules_update 中的待更新版同时传入，否则会得到重复 ID / 重复文件冲突。
     */
    public static List<Finding> compatibility(List<ModuleSnapshot> modules) {
        return compatibility(modules, null);
    }

    public static List<Finding> compatibility(List<ModuleSnapshot> modules, Environment env) {
        List<Finding> out = new ArrayList<Finding>();
        List<ModuleSnapshot> active = activeModules(modules);

        if (active.isEmpty()) return out;

        // 1) 身份与版本
        Map<String, List<ModuleSnapshot>> byId = new LinkedHashMap<String, List<ModuleSnapshot>>();
        for (ModuleSnapshot m : active) {
            String id = m.prop("id");
            String label = m.label();
            String idTrim = id == null ? "" : id.trim();
            if (idTrim.length() == 0) {
                out.add(finding("MODULE_ID_MISSING", Severity.MEDIUM, one(label), "module.prop", 0,
                        "id=", "module.prop 缺少 id（或为空），只能退回目录名判断；管理器可能无法正确识别。", true));
            } else if (!validModuleId(idTrim)) {
                out.add(finding("MODULE_ID_INVALID", Severity.MEDIUM, one(label), "module.prop", 0,
                        "id=" + oneLine(idTrim, 80),
                        "module.prop 的 id 不符合 ^[a-zA-Z][a-zA-Z0-9._-]+$ 或长度为 0/超过 64。", true));
            }
            if (!m.fromZip && idTrim.length() > 0 && m.folder != null && m.folder.length() > 0
                    && !idTrim.equals(m.folder)) {
                out.add(finding("MODULE_ID_MISMATCH", Severity.MEDIUM, one(label), "module.prop", 0,
                        "id=" + oneLine(idTrim, 80) + " folder=" + oneLine(m.folder, 80),
                        "模块 ID 与目录名不一致；更新/卸载可能落到不同目录。", true));
            }
            String vc = m.prop("versionCode");
            if (vc == null || vc.trim().length() == 0) {
                out.add(finding("MODULE_VERSION_MISSING", Severity.MEDIUM, one(label), "module.prop", 0,
                        "versionCode", "缺少 versionCode，无法参与版本比较。", true));
            } else {
                try {
                    long code = Long.parseLong(vc.trim());
                    if (code <= 0) {
                        out.add(finding("MODULE_VERSION_INVALID", Severity.LOW, one(label), "module.prop", 0,
                                "versionCode=" + vc.trim(), "versionCode 不是正整数。", true));
                    }
                } catch (NumberFormatException e) {
                    out.add(finding("MODULE_VERSION_INVALID", Severity.MEDIUM, one(label), "module.prop", 0,
                            "versionCode=" + oneLine(vc, 80), "versionCode 不是整数。", true));
                }
            }
            String effective = m.idOrFolder();
            List<ModuleSnapshot> bucket = byId.get(effective);
            if (bucket == null) {
                bucket = new ArrayList<ModuleSnapshot>();
                byId.put(effective, bucket);
            }
            bucket.add(m);
        }
        for (Map.Entry<String, List<ModuleSnapshot>> e : byId.entrySet()) {
            if (e.getValue().size() > 1) {
                List<String> labels = new ArrayList<String>();
                StringBuilder versions = new StringBuilder();
                for (ModuleSnapshot m : e.getValue()) {
                    labels.add(m.label());
                    if (versions.length() > 0) versions.append(", ");
                    versions.append(m.label()).append('@').append(safe(m.prop("version")));
                }
                out.add(finding("DUPLICATE_MODULE_ID", Severity.HIGH, labels, "module.prop", 0,
                        versions.toString(), "多个生效模块使用同一个 ID；只能保留一个，否则会覆盖/混淆。", true));
            }
        }

        // 1b) 目录冲突：同一模块目录不可能同时属于两个不同 ID
        Map<String, List<ModuleSnapshot>> byFolder = new LinkedHashMap<String, List<ModuleSnapshot>>();
        for (ModuleSnapshot m : active) {
            if (m.fromZip || m.folder == null || m.folder.length() == 0) continue;
            List<ModuleSnapshot> bucket = byFolder.get(m.folder);
            if (bucket == null) {
                bucket = new ArrayList<ModuleSnapshot>();
                byFolder.put(m.folder, bucket);
            }
            bucket.add(m);
        }
        for (Map.Entry<String, List<ModuleSnapshot>> e : byFolder.entrySet()) {
            if (e.getValue().size() > 1) {
                List<String> labels = labelsOf(e.getValue());
                out.add(finding("MODULE_FOLDER_CONFLICT", Severity.HIGH, labels, "module.prop", 0,
                        e.getKey() + ": " + joinLabels(e.getValue()),
                        "多个快照指向同一个模块目录；同一目录只能被一个模块 ID 使用，否则禁用/卸载会互相影响。",
                        true));
            }
        }

        // 1c) 依赖声明：只识别 module.prop 里的 requires/dependencies/depends/require 字段（尽力而为）
        for (ModuleSnapshot m : active) {
            List<String> deps = declaredDependencies(m);
            List<String> missing = new ArrayList<String>();
            for (String dep : deps) {
                String depId = dependencyId(dep);
                if (depId.length() == 0) continue;
                if (depId.equals(m.idOrFolder())) {
                    out.add(finding("MODULE_DEPENDENCY_SELF", Severity.MEDIUM, one(m.label()),
                            "module.prop", 0, dep,
                            "模块声明依赖自己；这个依赖永远无法满足。", true));
                } else if (!byId.containsKey(depId)) {
                    missing.add(dep);
                }
            }
            if (!missing.isEmpty()) {
                out.add(finding("MODULE_DEPENDENCY_MISSING", Severity.MEDIUM, one(m.label()),
                        "module.prop", 0, joinStrings(missing),
                        "模块声明依赖 " + joinStrings(missing)
                                + "，但已启用的模块里找不到它们；需要先安装并启用这些依赖，"
                                + "或检查依赖名是否写错。", true));
            }
        }

        // 2) 提供者 / 元模块
        List<ModuleSnapshot> zygiskProviders = new ArrayList<ModuleSnapshot>();
        List<ModuleSnapshot> xposedProviders = new ArrayList<ModuleSnapshot>();
        List<ModuleSnapshot> metamodules = new ArrayList<ModuleSnapshot>();
        List<String> zygiskUsers = new ArrayList<String>();
        for (ModuleSnapshot m : active) {
            boolean zp = isZygiskProvider(m);
            boolean xp = isXposedProvider(m);
            if (zp) zygiskProviders.add(m);
            if (xp) xposedProviders.add(m);
            if (m.isMetamodule()) metamodules.add(m);
            if (!zp && (xp || usesZygisk(m))) zygiskUsers.add(m.label());
        }
        if (zygiskProviders.size() > 1) {
            out.add(finding("MULTIPLE_ZYGISK_PROVIDERS", Severity.HIGH, labelsOf(zygiskProviders), "",
                    0, joinLabels(zygiskProviders), "同时存在多个 Zygisk 提供者，注入层会互相冲突。", true));
        }
        if (xposedProviders.size() > 1) {
            out.add(finding("MULTIPLE_XPOSED_FRAMEWORKS", Severity.HIGH, labelsOf(xposedProviders), "",
                    0, joinLabels(xposedProviders), "同时存在多个 Xposed 框架（例如 LSPosed 与 Vector），二者不能并存。", true));
        }
        if (metamodules.size() > 1) {
            out.add(finding("MULTIPLE_METAMODULES", Severity.HIGH, labelsOf(metamodules), "",
                    0, joinLabels(metamodules), "KernelSU 一次只能启用一个 metamodule。", true));
        }
        if (env != null && env.isKernelSU() && zygiskProviders.isEmpty() && !zygiskUsers.isEmpty()) {
            out.add(finding("ZYGISK_PROVIDER_MISSING", Severity.MEDIUM, dedupeStrings(zygiskUsers),
                    "module.prop", 0, joinStrings(zygiskUsers),
                    "以下模块含 Zygisk / Xposed 注入内容，但模块列表里没有 Zygisk 提供者；KernelSU 本身不内置 Zygisk，"
                            + "可能导致框架完全不生效。", true));
        }

        // 3) system / 叠加层需要 metamodule
        List<String> systemOverlayModules = new ArrayList<String>();
        for (ModuleSnapshot m : active) {
            if (m.isMetamodule() || m.skipMount()) continue;
            if (hasPathPrefix(m, "system/")) systemOverlayModules.add(m.label());
        }
        if (env != null && env.isKernelSU() && !systemOverlayModules.isEmpty() && metamodules.isEmpty()) {
            out.add(finding("KSU_METAMODULE_MISSING", Severity.MEDIUM, dedupeStrings(systemOverlayModules),
                    "system/", 0, joinStrings(systemOverlayModules),
                    "KernelSU 的 system 覆盖需要 metamodule；未在模块列表里发现 metamodule，system/ 文件不会挂载。", true));
        }

        // 4) 文件叠加 / system.prop / initrc 冲突
        checkOverlayConflicts(active, out);
        checkSystemPropConflicts(active, out);
        checkInitRcConflicts(active, out);

        // 5) 环境兼容性（常驻可用；没有环境信息时跳过）
        if (env != null) {
            checkEnvironmentCompatibility(active, env, out);
        }

        return dedupeAndSort(out);
    }

    // ---------- 触发式静态检查 ----------

    /** 只应在 Trigger 三个时点调用；会扫描脚本正文、模块结构和 ZIP 读取阶段留下的结构问题。 */
    public static List<Finding> staticAudit(Trigger trigger, ModuleSnapshot module) {
        if (trigger == null) throw new IllegalArgumentException("trigger 不能为空");
        if (module == null) return new ArrayList<Finding>();
        List<Finding> out = new ArrayList<Finding>();
        out.addAll(module.structuralFindings);
        staticPropChecks(module, out);
        staticFeatureChecks(module, out);
        for (Map.Entry<String, String> e : module.texts.entrySet()) {
            String path = e.getKey();
            String text = e.getValue();
            if (isShellCandidate(path, text)) {
                scanShellText(module, path, text, out, 0);
            }
        }
        return dedupeAndSort(out);
    }

    // ---------- 触发式动态检查 ----------

    /** 只应在 Trigger 三个时点调用；输入为调用方已采集的进程/日志/启动记录。 */
    public static List<Finding> runtimeAudit(Trigger trigger, RuntimeEvidence runtime, Environment env) {
        if (trigger == null) throw new IllegalArgumentException("trigger 不能为空");
        List<Finding> out = new ArrayList<Finding>();
        if (runtime == null) return out;
        String label = "runtime";

        if (!runtime.rootAvailable) {
            out.add(finding("ROOT_UNAVAILABLE", Severity.MEDIUM, none(), "root", 0, "rootAvailable=false",
                    "当前未取得应用侧可用的 root；无法读取真实模块/日志。Shizuku shell 不是 root，"
                            + "也不能直接读取 /data/adb/modules。", false));
        }
        if (env != null && env.isLateLoad()) {
            out.add(finding("LATE_LOAD_LIMITATIONS", Severity.LOW, none(), "root", 0,
                    "KernelSU late-load",
                    "late-load 下安全模式检测、启动日志抓取、initrc/preinit 等机制不可用；不能依赖 KSU 自动安全模式回滚。",
                    false));
        }

        checkBootHistory(runtime.bootHistory, out);
        checkProcesses(runtime, out);
        checkLogs(runtime.logLines, out);
        return dedupeAndSort(out);
    }

    /** 合并检查：compatibility 永远计算；静态/动态只在调用方给出 Trigger 时进入。 */
    public static AuditReport audit(Trigger trigger, List<ModuleSnapshot> modules, Environment env,
                                    RuntimeEvidence runtime) {
        if (trigger == null) throw new IllegalArgumentException("trigger 不能为空");
        List<Finding> out = new ArrayList<Finding>();
        out.addAll(compatibility(modules, env));
        if (modules != null) {
            for (ModuleSnapshot m : modules) {
                if (m != null) out.addAll(staticAudit(trigger, m));
            }
        }
        if (runtime != null) out.addAll(runtimeAudit(trigger, runtime, env));
        List<Finding> merged = dedupeAndSort(out);
        return new AuditReport(merged, modules);
    }

    public static AuditReport audit(Trigger trigger, List<ModuleSnapshot> modules) {
        return audit(trigger, modules, null, null);
    }

    /**
     * 安装前 ZIP 审计。只能用于刷入/更新模块的触发点。installed 传入其他已启用模块；
     * 如果其中有同 ID 的旧版，会被自动排除，避免把正常升级误报为重复 ID / 覆盖冲突。
     *
     * <p>本重载只做预览，不要求预期 SHA-256；安装入口应改用带 expectedSha256 的
     * {@link #auditZipStrict(File, Trigger, List, Environment, String)}，并检查
     * {@link AuditReport#hashVerified}。</p>
     */
    public static AuditReport auditZip(File zip, Trigger trigger) throws IOException {
        return auditZipInternal(zip, trigger, null, null, false, null);
    }

    public static AuditReport auditZip(File zip, Trigger trigger, List<ModuleSnapshot> installed,
                                       Environment env) throws IOException {
        return auditZipInternal(zip, trigger, installed, env, false, null);
    }

    /**
     * 强制哈希校验的安装前审计：expectedSha256 必须是 64 位十六进制且与 ZIP 实际哈希一致。
     * 缺失/格式错误会给出 ZIP_SHA256_REQUIRED / ZIP_SHA256_INVALID，不匹配会给出
     * ZIP_SHA256_MISMATCH（CRITICAL）。调用方必须检查 {@link AuditReport#hashVerified} 后才允许安装。
     */
    public static AuditReport auditZipStrict(File zip, Trigger trigger, List<ModuleSnapshot> installed,
                                             Environment env, String expectedSha256) throws IOException {
        return auditZipInternal(zip, trigger, installed, env, true, expectedSha256);
    }

    private static AuditReport auditZipInternal(File zip, Trigger trigger, List<ModuleSnapshot> installed,
                                                Environment env, boolean requireHash, String expectedSha256)
            throws IOException {
        if (trigger == null) throw new IllegalArgumentException("trigger 不能为空");
        ModuleSnapshot candidate = readZip(zip);
        String candidateId = candidate.idOrFolder();
        List<ModuleSnapshot> effective = new ArrayList<ModuleSnapshot>();
        if (installed != null) {
            for (ModuleSnapshot m : installed) {
                if (m == null) continue;
                if (candidateId.length() > 0 && candidateId.equals(m.idOrFolder())) continue;
                effective.add(m);
            }
        }
        effective.add(candidate);
        List<Finding> out = new ArrayList<Finding>();
        boolean hashVerified = false;
        if (requireHash) {
            String expected = expectedSha256 == null ? "" : expectedSha256.trim();
            if (expected.length() == 0) {
                out.add(finding("ZIP_SHA256_REQUIRED", Severity.HIGH, one(candidate.label()),
                        zipName(zip), 0, "expectedSha256=空",
                        "未提供预期 SHA-256；强制哈希校验未通过，不能安装。", false));
            } else if (!isSha256Hex(expected)) {
                out.add(finding("ZIP_SHA256_INVALID", Severity.HIGH, one(candidate.label()),
                        zipName(zip), 0, oneLine(expected, 80),
                        "预期 SHA-256 不是 64 位十六进制；无法做强制哈希校验，不能安装。", false));
            } else if (candidate.zipSha256 != null && expected.equalsIgnoreCase(candidate.zipSha256)) {
                hashVerified = true;
            } else {
                out.add(finding("ZIP_SHA256_MISMATCH", Severity.CRITICAL, one(candidate.label()),
                        zipName(zip), 0, "expected=" + expected + " actual=" + safe(candidate.zipSha256),
                        "ZIP 实际 SHA-256 与预期不一致；文件可能被替换或损坏，禁止安装。", false));
            }
        }
        addInstallRelation(candidate, installed, out);
        out.addAll(staticAudit(trigger, candidate));
        out.addAll(compatibility(effective, env));
        List<Finding> merged = dedupeAndSort(out);
        return new AuditReport(merged, effective, hashVerified);
    }

    // ---------- 目录 / ZIP 读取（只读，不落盘解压） ----------

    public static ModuleSnapshot readModuleDir(File dir, boolean pendingUpdate) throws IOException {
        if (dir == null || !dir.isDirectory()) throw new FileNotFoundException("模块目录不存在或不是目录");
        String label = dir.getName();
        Builder b = new Builder(label);
        b.pendingUpdate(pendingUpdate);
        final File root = dir.getCanonicalFile();
        final String rootPath = root.getPath();
        List<Finding> struct = b.structural;
        List<File> dirs = new ArrayList<File>();
        dirs.add(root);
        int fileCount = 0;
        long textBytes = 0;
        long hashBytes = 0;
        boolean stopped = false;
        while (!dirs.isEmpty() && !stopped) {
            File cur = dirs.remove(dirs.size() - 1);
            File[] children = cur.listFiles();
            if (children == null) {
                struct.add(finding("READ_UNREADABLE", Severity.MEDIUM, one(label), rel(root, cur), 0, "",
                        "目录不可读，审计不完整。", false));
                continue;
            }
            Arrays.sort(children, new Comparator<File>() {
                public int compare(File a, File c) {
                    return a.getName().compareTo(c.getName());
                }
            });
            for (File child : children) {
                String rel = rel(root, child);
                if (hasControlChars(rel)) {
                    struct.add(finding("PATH_CONTROL_CHAR", Severity.HIGH, one(label), oneLine(rel, 160), 0,
                            "路径含控制字符", "模块内路径含控制字符，可能干扰管理器/脚本。", false));
                }
                String canonical;
                String expected = cur.getCanonicalPath() + File.separator + child.getName();
                try {
                    canonical = child.getCanonicalPath();
                } catch (IOException e) {
                    struct.add(finding("READ_UNREADABLE", Severity.MEDIUM, one(label), rel, 0, "",
                            "无法解析真实路径。", false));
                    continue;
                }
                if (!canonical.equals(expected)) {
                    boolean escape = !(canonical.equals(rootPath) || canonical.startsWith(rootPath + File.separator));
                    b.symlink(rel);
                    struct.add(finding(escape ? "READ_SYMLINK_ESCAPE" : "READ_SYMLINK",
                            escape ? Severity.HIGH : Severity.LOW, one(label), rel, 0, oneLine(canonical, 160),
                            escape ? "符号链接指向模块外，审计不跟随；这是 ZIP/目录审计必须人工确认的点。"
                                    : "模块内含符号链接，未跟随读取。", false));
                    continue;
                }
                if (child.isDirectory()) {
                    dirs.add(child);
                    continue;
                }
                if (!child.isFile()) {
                    struct.add(finding("READ_UNREADABLE", Severity.MEDIUM, one(label), rel, 0, "",
                            "不是普通文件，已跳过。", false));
                    continue;
                }
                fileCount++;
                if (fileCount > MAX_ENTRIES) {
                    struct.add(finding("READ_TOO_MANY_FILES", Severity.HIGH, one(label), rel, 0, "",
                            "文件数超过上限 " + MAX_ENTRIES + "，后续文件未审计。", false));
                    stopped = true;
                    break;
                }
                b.file(rel);
                long size = child.length();

                boolean readText = isKnownTextRel(rel);
                if (!readText && mightBeShellRel(rel)) {
                    byte[] prefix = readPrefix(child, 256);
                    if (prefix != null && looksLikeShellShebang(prefix)) readText = true;
                }
                if (readText) {
                    if (size > MAX_TEXT_BYTES) {
                        struct.add(finding("TEXT_TOO_LARGE", Severity.MEDIUM, one(label), rel, 0,
                                "size=" + size, "脚本文本超过 " + MAX_TEXT_BYTES + " 字节，未扫描。", false));
                    } else if (textBytes + Math.max(0, size) > MAX_TOTAL_TEXT_BYTES) {
                        struct.add(finding("TEXT_BUDGET", Severity.MEDIUM, one(label), rel, 0, "",
                                "脚本文本总量超过扫描预算，后续脚本未扫描。", false));
                    } else {
                        TextRead tr = readFileText(child, MAX_TEXT_BYTES);
                        if (tr.error) {
                            struct.add(finding("READ_UNREADABLE", Severity.MEDIUM, one(label), rel, 0, "",
                                    "读取失败，脚本未扫描。", false));
                        } else if (tr.tooLarge) {
                            struct.add(finding("TEXT_TOO_LARGE", Severity.MEDIUM, one(label), rel, 0,
                                    "size=" + size, "脚本文本超过上限，未扫描。", false));
                        } else if (tr.binary) {
                            struct.add(finding("TEXT_BINARY", Severity.MEDIUM, one(label), rel, 0,
                                    "二进制内容", "期望为脚本/文本的文件实际是二进制，无法按文本审计。", false));
                        } else {
                            b.text(rel, tr.text);
                            textBytes += tr.bytes;
                        }
                    }
                }

                if (isOverlayTarget(rel) && size >= 0 && size <= MAX_HASH_FILE_BYTES
                        && hashBytes + size <= MAX_HASH_TOTAL_BYTES && !isReplaceMarker(rel)) {
                    try {
                        b.hash(rel, sha256File(child));
                        hashBytes += size;
                    } catch (IOException e) {
                        struct.add(finding("READ_UNREADABLE", Severity.MEDIUM, one(label), rel, 0, "",
                                "计算 SHA-256 失败，无法做内容级叠加比较。", false));
                    }
                }
            }
        }
        b.enabled(!b.files.contains("disable"));
        b.moduleProp(b.texts.get("module.prop"));
        if (b.enabled) {
            // 空 module.prop 也可能被管理器视为未启用；这里保留目录实际状态，另在静态审计里报告。
        }
        return b.build();
    }

    public static ModuleSnapshot readZip(File zip) throws IOException {
        if (zip == null || !zip.isFile()) throw new FileNotFoundException("ZIP 不存在或不是文件");
        String label = zip.getName();
        Builder b = new Builder(label);
        b.fromZip(true);
        List<Finding> struct = b.structural;
        if (zip.length() > MAX_ZIP_BYTES) {
            struct.add(finding("ZIP_LIMIT_EXCEEDED", Severity.HIGH, one(label), label, 0,
                    "size=" + zip.length(), "ZIP 超过 " + MAX_ZIP_BYTES + " 字节，跳过内容审计。", false));
            b.zipSha256(sha256File(zip));
            b.enabled(true);
            return b.build();
        }
        b.zipSha256(sha256File(zip));

        ZipFile zf = null;
        try {
            zf = new ZipFile(zip);
            Enumeration<? extends ZipEntry> en = zf.entries();
            int count = 0;
            long uncompressed = 0;
            long textBytes = 0;
            long hashBytes = 0;
            Set<String> seen = new HashSet<String>();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String rawName = e.getName();
                count++;
                if (count > MAX_ENTRIES) {
                    struct.add(finding("ZIP_LIMIT_EXCEEDED", Severity.HIGH, one(label), label, 0,
                            "entries>" + MAX_ENTRIES, "ZIP 条目过多，后续未审计。", false));
                    break;
                }
                boolean badPath = false;
                if (rawName == null || rawName.length() == 0) {
                    badPath = true;
                }
                if (rawName != null && hasControlChars(rawName)) {
                    struct.add(finding("ZIP_CONTROL_CHAR", Severity.HIGH, one(label), oneLine(rawName, 160), 0,
                            oneLine(rawName, 160), "ZIP 条目名称含控制字符。", false));
                }
                if (rawName != null) {
                    String pure = rawName.replace('\\', '/');
                    while (pure.startsWith("./")) pure = pure.substring(2);
                    if (pure.startsWith("/") || pure.matches("^[A-Za-z]:.*")) badPath = true;
                    String[] parts = pure.split("/");
                    for (String part : parts) {
                        if (part.equals("..")) badPath = true;
                    }
                }
                if (badPath) {
                    struct.add(finding("ZIP_PATH_TRAVERSAL", Severity.CRITICAL, one(label),
                            oneLine(String.valueOf(rawName), 160), 0, oneLine(String.valueOf(rawName), 160),
                            "ZIP 条目含绝对路径或 ..，解压时可能写到模块目录之外。", false));
                    continue;
                }
                String norm = cleanRelativePath(rawName);
                if (norm.length() == 0) continue;
                if (e.isDirectory()) continue;
                if (!seen.add(norm)) {
                    struct.add(finding("ZIP_DUPLICATE_ENTRY", Severity.MEDIUM, one(label), norm, 0, norm,
                            "ZIP 中同名条目重复，不同解压器取到的内容可能不同。", false));
                    continue;
                }
                b.file(norm);
                long size = e.getSize();
                if (size > 0) {
                    uncompressed += size;
                    if (uncompressed > MAX_ZIP_UNCOMPRESSED_BYTES) {
                        struct.add(finding("ZIP_LIMIT_EXCEEDED", Severity.HIGH, one(label), norm, 0,
                                "uncompressed>" + MAX_ZIP_UNCOMPRESSED_BYTES,
                                "ZIP 解压后总量过大，后续内容未审计。", false));
                        break;
                    }
                }
                boolean isText = isKnownTextRel(norm);
                if (!isText && mightBeShellRel(norm)) {
                    byte[] prefix = readZipPrefix(zf, e, 256);
                    if (prefix != null && looksLikeShellShebang(prefix)) isText = true;
                }
                if (isText) {
                    if (size > MAX_TEXT_BYTES) {
                        struct.add(finding("TEXT_TOO_LARGE", Severity.MEDIUM, one(label), norm, 0,
                                "size=" + size, "脚本超过 " + MAX_TEXT_BYTES + " 字节，未扫描。", false));
                    } else if (textBytes + Math.max(0, size) > MAX_TOTAL_TEXT_BYTES) {
                        struct.add(finding("TEXT_BUDGET", Severity.MEDIUM, one(label), norm, 0, "",
                                "脚本总量超过扫描预算，后续未扫描。", false));
                    } else {
                        TextRead tr = readZipText(zf, e, MAX_TEXT_BYTES);
                        if (tr.tooLarge) {
                            struct.add(finding("TEXT_TOO_LARGE", Severity.MEDIUM, one(label), norm, 0,
                                    "size=" + size, "脚本超过上限，未扫描。", false));
                        } else if (tr.error) {
                            struct.add(finding("READ_UNREADABLE", Severity.MEDIUM, one(label), norm, 0, "",
                                    "读取 ZIP 内文件失败。", false));
                        } else if (tr.binary) {
                            struct.add(finding("TEXT_BINARY", Severity.MEDIUM, one(label), norm, 0,
                                    "二进制内容", "期望为脚本/文本的文件实际是二进制，无法按文本审计。", false));
                        } else {
                            b.text(norm, tr.text);
                            textBytes += tr.bytes;
                        }
                    }
                }
                if (isOverlayTarget(norm) && size > 0 && size <= MAX_HASH_FILE_BYTES
                        && hashBytes + size <= MAX_HASH_TOTAL_BYTES && !isReplaceMarker(norm)) {
                    try {
                        String h = sha256ZipEntry(zf, e, MAX_HASH_FILE_BYTES);
                        if (h != null) {
                            b.hash(norm, h);
                            hashBytes += size;
                        }
                    } catch (IOException ignored) {
                    }
                }
            }
        } finally {
            if (zf != null) try { zf.close(); } catch (IOException ignored) {}
        }
        checkZipCentralDirectory(zip, label, struct);
        b.enabled(true);
        b.moduleProp(b.texts.get("module.prop"));
        return b.build();
    }

    // ---------- 只读 shell 采集（给 RootBridge.runRoot 用） ----------

    /**
     * 生成只读采集命令；调用方把它交给现有 root 通道（例如 RootBridge.runRoot），
     * 再把 stdout 交给 {@link #readShellDump(String, String, boolean)}。
     *
     * <p>命令只执行 find/stat/base64/sha256sum/readlink/head 读取，不执行模块脚本、不写文件。
     * {@code includeScripts=false} 只采集 module.prop、system.prop、module.yaml、initrc 和
     * 文件列表/叠加文件哈希，可用于【常驻兼容性】刷新；{@code includeScripts=true} 才额外读取
     * 脚本文本，只允许在刷临时 root / 刷模块 / 运行模块的触发点调用。</p>
     *
     * <p>输出是 base64 行格式，避免脚本/路径中的换行破坏结构；路径以 base64 传输。
     * 单模块脚本正文总预算约 192 KiB（避免冲掉 root 通道输出上限），超出时会在
     * structuralFindings 中留下 TEXT_BUDGET（或截断标记），不要当成完整审计。</p>
     */
    public static String buildShellDumpCommand(String moduleFolder, boolean fromModulesUpdate,
                                               boolean includeScripts) {
        if (!isSafeFolderName(moduleFolder)) {
            throw new IllegalArgumentException("非法模块目录名");
        }
        String base = (fromModulesUpdate ? "/data/adb/modules_update/" : "/data/adb/modules/")
                + moduleFolder;
        StringBuilder s = new StringBuilder(4096);
        s.append("MOD='").append(base).append("'\n");
        s.append("INCLUDE_SCRIPTS=").append(includeScripts ? "1" : "0").append("\n");
        s.append("echo DSHMS1\n");
        s.append("if [ ! -d \"$MOD\" ]; then echo 'E NO_DIR'; echo DONE; exit 0; fi\n");
        s.append("BB=''\n");
        s.append("for b in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox /data/adb/ap/bin/busybox /system/bin/busybox; do\n");
        s.append("  if [ -x \"$b\" ]; then BB=\"$b\"; break; fi\n");
        s.append("done\n");
        s.append("run() { if [ -n \"$BB\" ]; then \"$BB\" \"$@\"; else \"$@\"; fi; }\n");
        s.append("b64f() { run base64 < \"$1\" 2>/dev/null | run tr -d '\\n'; }\n");
        s.append("b64s() { printf '%s' \"$1\" | run base64 2>/dev/null | run tr -d '\\n'; }\n");
        s.append("if ! printf '' | run base64 >/dev/null 2>&1; then echo 'E NO_BASE64'; echo DONE; exit 0; fi\n");
        s.append("if [ -f \"$MOD/module.prop\" ]; then\n");
        s.append("  ps=$(run stat -c %s \"$MOD/module.prop\" 2>/dev/null)\n");
        s.append("  if [ -n \"$ps\" ] && [ \"$ps\" -le 65536 ]; then echo \"M $(b64f \"$MOD/module.prop\")\";\n");
        s.append("  else echo 'E PROP_TOO_LARGE'; fi\n");
        s.append("fi\n");
        s.append("n=0\n");
        s.append("run find \"$MOD\" -type f 2>/dev/null | while IFS= read -r f; do\n");
        s.append("  n=$((n+1))\n");
        s.append("  if [ \"$n\" -gt 20000 ]; then echo 'E TOO_MANY_FILES'; break; fi\n");
        s.append("  rel=${f#\"$MOD\"/}\n");
        s.append("  brel=$(b64s \"$rel\")\n");
        s.append("  echo \"F $brel\"\n");
        s.append("  case \"$rel\" in\n");
        s.append("    system/*|vendor/*|product/*|system_ext/*|odm/*|vendor_dlkm/*|system_dlkm/*|overlay.d/*)\n");
        s.append("      case \"$rel\" in */.replace) ;; *)\n");
        s.append("        sz=$(run stat -c %s \"$f\" 2>/dev/null)\n");
        s.append("        case \"$sz\" in ''|*[!0-9]*) ;; *)\n");
        s.append("          if [ \"$sz\" -le 33554432 ]; then\n");
        s.append("            h=$(run sha256sum \"$f\" 2>/dev/null); h=${h%% *}\n");
        s.append("            if [ \"${#h}\" -eq 64 ]; then echo \"H $brel $h\"; fi\n");
        s.append("          fi\n");
        s.append("        esac\n");
        s.append("      ;; esac\n");
        s.append("      ;;\n");
        s.append("  esac\n");
        s.append("done\n");
        s.append("run find \"$MOD\" -type l 2>/dev/null | while IFS= read -r f; do\n");
        s.append("  rel=${f#\"$MOD\"/}\n");
        s.append("  brel=$(b64s \"$rel\")\n");
        s.append("  target=$(run readlink \"$f\" 2>/dev/null)\n");
        s.append("  btarget=$(b64s \"$target\")\n");
        s.append("  echo \"L $brel $btarget\"\n");
        s.append("done\n");
        s.append("budget=0\n");
        s.append("run find \"$MOD\" -type f 2>/dev/null | while IFS= read -r f; do\n");
        s.append("  rel=${f#\"$MOD\"/}\n");
        s.append("  include=0\n");
        s.append("  case \"$rel\" in\n");
        s.append("    module.prop) continue ;;\n");
        s.append("    module.yaml|system.prop|initrc/*.rc) include=1 ;;\n");
        s.append("  esac\n");
        s.append("  if [ \"$INCLUDE_SCRIPTS\" = 1 ]; then\n");
        s.append("    case \"$rel\" in\n");
        s.append("      *.sh|*.bash|*.ash|update-binary|*/update-binary|preinit/preinit.conf) include=1 ;;\n");
        s.append("      *)\n");
        s.append("        base=${rel##*/}\n");
        s.append("        case \"$base\" in\n");
        s.append("          *.*) ;;\n");
        s.append("          *)\n");
        s.append("            h2=$(run head -c 2 \"$f\" 2>/dev/null)\n");
        s.append("            if [ \"$h2\" = '#!' ]; then\n");
        s.append("              first=$(run head -c 128 \"$f\" 2>/dev/null)\n");
        s.append("              case \"$first\" in '#!'*sh*) include=1 ;; esac\n");
        s.append("            fi\n");
        s.append("          ;;\n");
        s.append("        esac\n");
        s.append("      ;;\n");
        s.append("    esac\n");
        s.append("  fi\n");
        s.append("  if [ \"$include\" = 1 ]; then\n");
        s.append("    sz=$(run stat -c %s \"$f\" 2>/dev/null)\n");
        s.append("    case \"$sz\" in\n");
        s.append("      ''|*[!0-9]*) echo 'E TEXT_UNKNOWN' ;;\n");
        s.append("      *) if [ \"$sz\" -gt 98304 ]; then echo 'E TEXT_TOO_LARGE';\n");
        s.append("         else budget=$((budget + sz));\n");
        s.append("           if [ \"$budget\" -gt 196608 ]; then echo 'E TEXT_BUDGET'; break;\n");
        s.append("           else brel=$(b64s \"$rel\"); b64c=$(b64f \"$f\"); echo \"T $brel $sz $b64c\"; fi;\n");
        s.append("         fi ;;\n");
        s.append("    esac\n");
        s.append("  fi\n");
        s.append("done\n");
        s.append("echo DONE\n");
        return s.toString();
    }

    /**
     * 解析 buildShellDumpCommand 的输出。不能由本方法执行 root；调用方应先通过 RootBridge.runRoot
     * 读取，再把 stdout 传入。若输出不完整，快照会带 SHELL_DUMP_INVALID / SHELL_DUMP_TRUNCATED
     * 等结构问题（见 {@link ModuleSnapshot#hasCollectionProblem()}），此时不要据此宣称“无冲突”。
     */
    public static ModuleSnapshot readShellDump(String output, String moduleFolder, boolean pendingUpdate) {
        Builder b = new Builder(moduleFolder);
        b.pendingUpdate(pendingUpdate);
        List<Finding> struct = b.structural;
        String text = output == null ? "" : output;
        boolean header = false;
        boolean done = false;
        String[] lines = text.split("\n", -1);
        for (String raw : lines) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            if (line.length() == 0) continue;
            if (line.equals("DSHMS1")) { header = true; continue; }
            if (!header) continue;
            if (line.equals("DONE")) { done = true; break; }
            if (line.startsWith("M ")) {
                String b64 = line.substring(2).trim();
                if (b64.length() > 2 * MAX_TEXT_BYTES) {
                    struct.add(finding("TEXT_TOO_LARGE", Severity.MEDIUM, one(moduleFolder),
                            "module.prop", 0, "base64 too large", "module.prop 过大，未解析。", false));
                } else {
                    byte[] data = decodeBase64(b64);
                    if (data != null) b.moduleProp(new String(data, java.nio.charset.StandardCharsets.UTF_8));
                }
            } else if (line.startsWith("F ")) {
                String p = decodeUtf8(line.substring(2).trim());
                if (p != null) b.file(p);
            } else if (line.startsWith("L ")) {
                String[] p = line.split(" ", 3);
                if (p.length >= 2) {
                    String sym = decodeUtf8(p[1]);
                    String target = p.length >= 3 ? decodeUtf8(p[2]) : "";
                    if (sym != null) {
                        b.symlink(sym);
                        boolean escape = target != null && (target.startsWith("/") || target.contains(".."));
                        struct.add(finding(escape ? "READ_SYMLINK_ESCAPE" : "READ_SYMLINK",
                                escape ? Severity.HIGH : Severity.LOW, one(moduleFolder), sym, 0,
                                oneLine(target == null ? "" : target, 160),
                                "模块内含符号链接；审计没有跟随它。", false));
                    }
                }
            } else if (line.startsWith("H ")) {
                String[] p = line.split(" ", 3);
                if (p.length >= 3) {
                    String path = decodeUtf8(p[1]);
                    String hash = p[2] == null ? "" : p[2].trim().toLowerCase(Locale.ROOT);
                    if (path != null && hash.matches("[0-9a-f]{64}")) b.hash(path, hash);
                }
            } else if (line.startsWith("T ")) {
                String[] p = line.split(" ", 4);
                if (p.length >= 3) {
                    String path = decodeUtf8(p[1]);
                    String b64 = p.length >= 4 ? p[3] : "";
                    if (path != null) {
                        if (b64.length() > MAX_TEXT_BYTES * 2) {
                            struct.add(finding("TEXT_TOO_LARGE", Severity.MEDIUM, one(moduleFolder), path, 0,
                                    "size=" + p[2], "脚本文本超过上限，未解析。", false));
                        } else {
                            byte[] data = decodeBase64(b64);
                            if (data != null) {
                                boolean binary = false;
                                for (byte x : data) if (x == 0) { binary = true; break; }
                                if (binary) {
                                    struct.add(finding("TEXT_BINARY", Severity.MEDIUM, one(moduleFolder), path, 0,
                                            "二进制内容", "期望为脚本/文本的文件是二进制。", false));
                                } else {
                                    b.text(path, new String(data, java.nio.charset.StandardCharsets.UTF_8));
                                }
                            }
                        }
                    }
                }
            } else if (line.startsWith("E ")) {
                String e = line.substring(2).trim();
                if (e.equals("NO_DIR")) {
                    struct.add(finding("SHELL_DUMP_NO_DIR", Severity.MEDIUM, one(moduleFolder), "", 0, e,
                            "模块目录不存在（可能刚被删除/更新）。", false));
                } else if (e.equals("NO_BASE64")) {
                    struct.add(finding("SHELL_DUMP_NO_BASE64", Severity.HIGH, one(moduleFolder), "", 0, e,
                            "root shell 缺少 base64，无法读取脚本内容。", false));
                } else if (e.equals("TOO_MANY_FILES")) {
                    struct.add(finding("READ_TOO_MANY_FILES", Severity.HIGH, one(moduleFolder), "", 0, e,
                            "采集到的文件超过上限，后续未审计。", false));
                } else if (e.equals("TEXT_TOO_LARGE")) {
                    struct.add(finding("TEXT_TOO_LARGE", Severity.MEDIUM, one(moduleFolder), "", 0, e,
                            "有脚本文本超过采集上限，未扫描。", false));
                } else if (e.equals("TEXT_BUDGET")) {
                    struct.add(finding("TEXT_BUDGET", Severity.MEDIUM, one(moduleFolder), "", 0, e,
                            "脚本文本总量超过采集预算，后续未扫描。", false));
                } else if (e.equals("PROP_TOO_LARGE")) {
                    struct.add(finding("PROP_TOO_LARGE", Severity.HIGH, one(moduleFolder), "module.prop", 0, e,
                            "module.prop 超过采集上限。", false));
                } else {
                    struct.add(finding("SHELL_DUMP_WARNING", Severity.LOW, one(moduleFolder), "", 0, e,
                            "采集脚本报告：" + e, false));
                }
            }
        }
        if (!header) {
            struct.add(finding("SHELL_DUMP_INVALID", Severity.HIGH, one(moduleFolder), "", 0,
                    firstLine(text), "root shell 输出不是模块采集格式（失败/超时/输出被截断时常见）；"
                            + "不能把此快照当成真实状态。", false));
        } else if (!done) {
            struct.add(finding("SHELL_DUMP_TRUNCATED", Severity.HIGH, one(moduleFolder), "", 0,
                    "missing DONE", "模块采集输出在 DONE 之前结束（root 通道输出上限/超时）；"
                            + "扫描结果不完整。", false));
        }
        b.enabled(!b.files.contains("disable"));
        return b.build();
    }

    private static String decodeUtf8(String base64) {
        if (base64 == null) return "";
        if (base64.length() > 4096) return null;
        byte[] data = decodeBase64(base64);
        if (data == null) return null;
        return new String(data, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static String firstLine(String text) {
        if (text == null) return "";
        int i = text.indexOf('\n');
        return oneLine(i < 0 ? text : text.substring(0, i), 160);
    }

    private static boolean isSafeFolderName(String folder) {
        if (folder == null || folder.length() == 0 || folder.length() > 128) return false;
        if (folder.equals(".") || folder.equals("..")) return false;
        for (int i = 0; i < folder.length(); i++) {
            char c = folder.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '_' || c == '-';
            if (!ok) return false;
        }
        char c0 = folder.charAt(0);
        return (c0 >= 'a' && c0 <= 'z') || (c0 >= 'A' && c0 <= 'Z') || (c0 >= '0' && c0 <= '9');
    }

    // ---------- 快照构造辅助 / 小工具 ----------

    private static List<ModuleSnapshot> activeModules(List<ModuleSnapshot> modules) {
        List<ModuleSnapshot> active = new ArrayList<ModuleSnapshot>();
        if (modules == null) return active;
        for (ModuleSnapshot m : modules) {
            if (m == null) continue;
            if (!m.enabled) continue;
            if (m.isOneshot()) continue; // 一次性脚本不安装、不与常规模块叠加
            active.add(m);
        }
        return active;
    }

    private static String zipName(File zip) {
        return zip == null || zip.getName() == null ? "module.zip" : zip.getName();
    }

    /** 预期 SHA-256 必须是 64 位十六进制（大小写不敏感）。 */
    static boolean isSha256Hex(String value) {
        if (value == null || value.length() != 64) return false;
        for (int i = 0; i < 64; i++) {
            char c = value.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F'))) {
                return false;
            }
        }
        return true;
    }

    /** 只读计算文件 SHA-256；调用方负责文件大小上限。 */
    static String sha256File(File file) throws IOException {
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            return sha256Stream(in);
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) {}
        }
    }

    /**
     * 尽力读取 module.prop 的依赖声明。没有统一的强制字段，因此只识别
     * requires / require / dependencies / depends 四种常见写法；不解析脚本里的隐式依赖。
     */
    private static List<String> declaredDependencies(ModuleSnapshot m) {
        List<String> out = new ArrayList<String>();
        if (m == null) return out;
        String[] keys = {"requires", "require", "dependencies", "depends"};
        for (String key : keys) {
            String raw = m.prop(key);
            if (raw == null || raw.trim().length() == 0) continue;
            String[] parts = raw.trim().split("[,\\s]+");
            for (String part : parts) {
                String v = part.trim();
                if (v.length() > 0 && !out.contains(v)) out.add(v);
            }
        }
        return out;
    }

    /** 去掉可选的 @version 后缀，得到依赖模块 id。 */
    private static String dependencyId(String token) {
        if (token == null) return "";
        String t = token.trim();
        int at = t.indexOf('@');
        if (at >= 0) t = t.substring(0, at);
        return validModuleId(t) ? t : "";
    }

    /**
     * 重复安装/升级/降级提示。同 ID 旧版仍会从生效集合中排除，避免误报为并存冲突；
     * 这里单独给出“会覆盖”的通俗说明，供安装确认使用。
     */
    private static void addInstallRelation(ModuleSnapshot candidate, List<ModuleSnapshot> installed,
                                           List<Finding> out) {
        if (candidate == null || installed == null) return;
        String cid = candidate.idOrFolder();
        if (cid.length() == 0) return;
        for (ModuleSnapshot m : installed) {
            if (m == null) continue;
            if (!cid.equals(m.idOrFolder())) {
                if (!candidate.fromZip && m.folder != null && m.folder.length() > 0
                        && m.folder.equals(candidate.folder)) {
                    out.add(finding("MODULE_FOLDER_CONFLICT", Severity.HIGH, one(candidate.label()),
                            "module.prop", 0, "folder=" + oneLine(m.folder, 80),
                            "待安装模块与已安装模块 " + m.label()
                                    + " 指向同一个模块目录；继续安装会覆盖/混淆已有模块。", false));
                }
                continue;
            }
            long cv = parseVersionCode(candidate.prop("versionCode"));
            long iv = parseVersionCode(m.prop("versionCode"));
            if (cv >= 0 && iv >= 0 && cv == iv) {
                out.add(finding("MODULE_REINSTALL_SAME_VERSION", Severity.MEDIUM,
                        one(candidate.label()), "module.prop", 0,
                        "id=" + cid + " versionCode=" + cv,
                        "同一模块 ID 已安装且版本相同；这是重复安装，会覆盖现有模块文件。", false));
            } else if (cv >= 0 && iv >= 0 && cv < iv) {
                out.add(finding("MODULE_DOWNGRADE", Severity.HIGH, one(candidate.label()),
                        "module.prop", 0, "candidate=" + cv + " installed=" + iv,
                        "待安装版本比已安装版本旧；降级可能导致配置不兼容，建议先备份并确认。", false));
            } else if (cv >= 0 && iv >= 0 && cv > iv) {
                out.add(finding("MODULE_UPGRADE_EXISTING", Severity.INFO, one(candidate.label()),
                        "module.prop", 0, "installed=" + iv + " candidate=" + cv,
                        "将更新已安装的模块 " + m.label() + "；安装会替换旧文件，模块配置是否保留取决于模块本身。",
                        false));
            } else {
                out.add(finding("MODULE_REINSTALL_UNKNOWN_VERSION", Severity.MEDIUM,
                        one(candidate.label()), "module.prop", 0, "id=" + cid,
                        "同一模块 ID 已安装，但 versionCode 不完整，无法判断是升级、降级还是重复安装。",
                        false));
            }
        }
    }

    private static long parseVersionCode(String value) {
        if (value == null) return -1L;
        try {
            long v = Long.parseLong(value.trim());
            return v > 0 ? v : -1L;
        } catch (Exception e) {
            return -1L;
        }
    }

    private static boolean validModuleId(String id) {
        if (id == null) return false;
        if (id.length() < 2 || id.length() > 64) return false;
        if (!(Character.isLetter(id.charAt(0)))) return false;
        for (int i = 1; i < id.length(); i++) {
            char c = id.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == '.' || c == '_' || c == '-')) return false;
        }
        return true;
    }

    private static boolean isTrueFlag(String value) {
        if (value == null) return false;
        String v = value.trim().toLowerCase(Locale.ROOT);
        return v.equals("1") || v.equals("true");
    }

    private static boolean hasPathPrefix(ModuleSnapshot m, String prefix) {
        for (String f : m.files) if (f.startsWith(prefix)) return true;
        return false;
    }

    private static boolean usesZygisk(ModuleSnapshot m) {
        return hasPathPrefix(m, "zygisk/");
    }

    private static boolean isZygiskProvider(ModuleSnapshot m) {
        String id = m.idOrFolder().toLowerCase(Locale.ROOT);
        for (String s : ZYGISK_PROVIDER_IDS) if (id.equals(s)) return true;
        String[] strong = {
                "bin/zygiskd64", "bin/zygiskd32", "bin/zygisk-ptrace64", "bin/zygisk-ptrace32",
                "bin/zygiskd", "bin/zygisk-ptrace"
        };
        for (String f : strong) if (m.hasFile(f)) return true;
        return false;
    }

    private static boolean isXposedProvider(ModuleSnapshot m) {
        String id = m.idOrFolder().toLowerCase(Locale.ROOT);
        for (String s : XPOSED_PROVIDER_IDS) if (id.equals(s)) return true;
        return m.hasFile("framework/vector.dex") || m.hasFile("framework/lspd.dex");
    }

    private static List<String> labelsOf(List<ModuleSnapshot> list) {
        List<String> out = new ArrayList<String>();
        for (ModuleSnapshot m : list) out.add(m.label());
        return out;
    }

    private static String joinLabels(List<ModuleSnapshot> list) {
        return joinStrings(labelsOf(list));
    }

    private static List<String> dedupeStrings(List<String> in) {
        LinkedHashSet<String> set = new LinkedHashSet<String>();
        if (in != null) for (String s : in) if (s != null) set.add(s);
        return new ArrayList<String>(set);
    }

    private static String joinStrings(List<String> in) {
        StringBuilder sb = new StringBuilder();
        if (in != null) {
            for (String s : in) {
                if (s == null) continue;
                if (sb.length() > 0) sb.append(", ");
                sb.append(s);
            }
        }
        return sb.toString();
    }

    private static List<String> one(String label) {
        List<String> l = new ArrayList<String>();
        if (label != null) l.add(label);
        return l;
    }

    private static List<String> none() {
        return new ArrayList<String>();
    }

    private static String safe(String s) {
        return s == null ? "?" : s;
    }

    private static String cleanRelativePath(String path) {
        if (path == null) return "";
        String p = path.replace('\\', '/').trim();
        while (p.startsWith("./")) p = p.substring(2);
        while (p.startsWith("/")) p = p.substring(1);
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        if (p.equals(".")) return "";
        return p;
    }

    private static boolean hasControlChars(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x20 || c == 0x7f) return true;
        }
        return false;
    }

    private static String oneLine(String text, int max) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t') sb.append(' ');
            else if (c < 0x20 || c == 0x7f) sb.append('?');
            else sb.append(c);
            if (sb.length() >= max) break;
        }
        if (text.length() > max) sb.append('…');
        return sb.toString().trim();
    }

    private static boolean hasDotExtension(String path, String[] exts) {
        String lower = path.toLowerCase(Locale.ROOT);
        for (String e : exts) if (lower.endsWith(e)) return true;
        return false;
    }

    private static String baseName(String path) {
        int i = path.lastIndexOf('/');
        return i >= 0 ? path.substring(i + 1) : path;
    }

    private static boolean isKnownTextRel(String rel) {
        String lower = rel.toLowerCase(Locale.ROOT);
        String base = baseName(rel);
        if (TEXT_NAMES.contains(rel) || TEXT_NAMES.contains(lower)) return true;
        if (lower.startsWith("initrc/") && lower.endsWith(".rc")) return true;
        if (lower.endsWith(".sh") || lower.endsWith(".bash") || lower.endsWith(".ash")) return true;
        if (lower.equals("meta-inf/com/google/android/update-binary")) return true;
        if (base.equals("update-binary")) return true;
        if (lower.endsWith("preinit.conf")) return true;
        return false;
    }

    private static boolean mightBeShellRel(String rel) {
        String lower = rel.toLowerCase(Locale.ROOT);
        if (lower.startsWith("webroot/")) {
            if (lower.endsWith(".sh")) return true;
            return false;
        }
        return !hasDotExtension(lower, BINARY_DOC_EXTENSIONS);
    }

    private static boolean isShellCandidate(String path, String text) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".sh") || lower.endsWith(".bash") || lower.endsWith(".ash")) return true;
        if (SHELL_BASE_NAMES.contains(baseName(path)) || lower.endsWith("/update-binary")) return true;
        if (lower.endsWith("preinit.conf")) return true;
        if (text != null && (text.startsWith("#!") || text.startsWith("\uFEFF#!/"))) {
            int nl = text.indexOf('\n');
            String first = nl < 0 ? text : text.substring(0, nl);
            return first.toLowerCase(Locale.ROOT).contains("sh");
        }
        return false;
    }

    private static boolean looksLikeShellShebang(byte[] prefix) {
        if (prefix == null) return false;
        String s = new String(prefix, 0, Math.min(prefix.length, 128), java.nio.charset.StandardCharsets.UTF_8);
        if (s.startsWith("\uFEFF")) s = s.substring(1);
        if (!s.startsWith("#!")) return false;
        int nl = s.indexOf('\n');
        if (nl >= 0) s = s.substring(0, nl);
        return s.toLowerCase(Locale.ROOT).contains("sh");
    }

    private static Finding finding(String code, Severity sev, List<String> modules, String path, int line,
                                   String evidence, String message, boolean compatibility) {
        return new Finding(code, sev, modules, path, line, evidence, message, compatibility);
    }

    // ---------- 环境兼容性 ----------

    private static void checkEnvironmentCompatibility(List<ModuleSnapshot> active, Environment env,
                                                      List<Finding> out) {
        boolean late = env.isLateLoad();
        boolean ksu = env.isKernelSU();
        for (ModuleSnapshot m : active) {
            String label = m.label();
            if (late) {
                if (hasPathPrefix(m, "preinit/")) {
                    out.add(finding("LATE_LOAD_PREINIT_SKIPPED", Severity.MEDIUM, one(label), "preinit/", 0,
                            "preinit/", "late-load 下 preinit 不执行；模块可能完全不生效，或其早期初始化期望落空。", true));
                }
                if (hasPathPrefix(m, "initrc/")) {
                    out.add(finding("LATE_LOAD_INITRC_SKIPPED", Severity.LOW, one(label), "initrc/", 0,
                            "initrc/", "late-load 下 initrc 注入不可用，其中定义的服务/触发器不会生效。", true));
                }
                if (m.hasFile("post-fs-data.sh")) {
                    out.add(finding("LATE_LOAD_POST_FSDATA_SKIPPED", Severity.MEDIUM, one(label),
                            "post-fs-data.sh", 0, "post-fs-data.sh",
                            "late-load 用 late-load.sh 替代 post-fs-data.sh；后者不会执行。", true));
                }
            }
            if (env.sdkInt > 0) {
                YamlCompat y = parseYamlCompatibility(m.texts.get("module.yaml"));
                if (y != null) {
                    if (y.minApi > 0 && env.sdkInt < y.minApi) {
                        out.add(finding("DECLARED_API_INCOMPATIBLE", Severity.MEDIUM, one(label),
                                "module.yaml", 0, "androidMinApi=" + y.minApi + " sdk=" + env.sdkInt,
                                "module.yaml 声明的 androidMinApi 高于当前 SDK（展示元数据，不构成保证）。", true));
                    }
                    if (y.maxApi > 0 && env.sdkInt > y.maxApi) {
                        out.add(finding("DECLARED_API_INCOMPATIBLE", Severity.MEDIUM, one(label),
                                "module.yaml", 0, "androidMaxApi=" + y.maxApi + " sdk=" + env.sdkInt,
                                "module.yaml 声明的 androidMaxApi 低于当前 SDK（展示元数据，不构成保证）。", true));
                    }
                    if (!env.supportedAbis.isEmpty() && y.architectures.size() > 0) {
                        if (!intersect(y.architectures, env.supportedAbis)) {
                            out.add(finding("DECLARED_ABI_INCOMPATIBLE", Severity.MEDIUM, one(label),
                                    "module.yaml", 0, joinStrings(y.architectures) + " / " + joinStrings(env.supportedAbis),
                                    "module.yaml 声明的架构与设备支持 ABI 无交集。", true));
                        }
                    }
                    if (m.prop("id") != null && y.id != null && y.id.trim().length() > 0
                            && !y.id.trim().equals(m.prop("id").trim())) {
                        out.add(finding("MODULE_YAML_ID_MISMATCH", Severity.LOW, one(label), "module.yaml", 0,
                                y.id.trim() + " != " + m.prop("id").trim(),
                                "module.yaml 的 id 与 module.prop 不一致；前者只是展示元数据。", true));
                    }
                }
            }
            if (!env.supportedAbis.isEmpty()) {
                List<String> nativeAbis = inferNativeAbis(m.files);
                if (!nativeAbis.isEmpty() && !intersect(nativeAbis, env.supportedAbis)) {
                    out.add(finding("NATIVE_ABI_INCOMPATIBLE", Severity.MEDIUM, one(label), "", 0,
                            joinStrings(nativeAbis) + " / " + joinStrings(env.supportedAbis),
                            "模块含该设备不支持的原生库目录；模块可能无法加载。", true));
                }
            }
        }
    }

    private static boolean intersect(List<String> a, List<String> b) {
        for (String x : a) {
            for (String y : b) if (x != null && y != null && x.equalsIgnoreCase(y)) return true;
        }
        return false;
    }

    private static List<String> inferNativeAbis(List<String> files) {
        LinkedHashSet<String> set = new LinkedHashSet<String>();
        if (files == null) return new ArrayList<String>();
        for (String f : files) {
            String p = f.toLowerCase(Locale.ROOT);
            String[] parts = p.split("/");
            for (int i = 0; i + 1 < parts.length; i++) {
                if (parts[i].equals("lib") || parts[i].equals("bin") || parts[i].equals("zygisk")) {
                    String seg = parts[i + 1];
                    if (parts[i].equals("zygisk") && seg.endsWith(".so")) seg = seg.substring(0, seg.length() - 3);
                    for (String abi : ABI_NAMES) {
                        if (seg.equals(abi)) set.add(abi);
                        else if (parts[i].equals("zygisk") && seg.equals(abi)) set.add(abi);
                    }
                }
            }
        }
        return new ArrayList<String>(set);
    }

    private static final class YamlCompat {
        String id;
        int minApi = -1;
        int maxApi = -1;
        List<String> architectures = new ArrayList<String>();
    }

    private static YamlCompat parseYamlCompatibility(String text) {
        if (text == null) return null;
        YamlCompat y = new YamlCompat();
        boolean any = false;
        String[] lines = text.split("\n", -1);
        int archIndent = -1;
        for (String raw : lines) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            String trim = line.trim();
            if (trim.length() == 0 || trim.startsWith("#")) continue;
            int indent = 0;
            while (indent < line.length() && (line.charAt(indent) == ' ' || line.charAt(indent) == '\t')) indent++;
            if (archIndent >= 0) {
                if (indent > archIndent && trim.startsWith("-")) {
                    String v = trim.substring(1).trim();
                    v = stripQuotes(v);
                    if (v.length() > 0) y.architectures.add(v.toLowerCase(Locale.ROOT));
                    continue;
                }
                if (indent <= archIndent) archIndent = -1;
            }
            String lower = trim.toLowerCase(Locale.ROOT);
            if (lower.startsWith("id:")) {
                y.id = stripQuotes(trim.substring(3).trim());
                any = true;
            } else if (lower.startsWith("androidminapi:")) {
                y.minApi = parseIntSafe(trim.substring(trim.indexOf(':') + 1).trim());
                any = true;
            } else if (lower.startsWith("androidmaxapi:")) {
                y.maxApi = parseIntSafe(trim.substring(trim.indexOf(':') + 1).trim());
                any = true;
            } else if (lower.startsWith("architectures:")) {
                any = true;
                String rest = trim.substring(trim.indexOf(':') + 1).trim();
                if (rest.startsWith("[") && rest.endsWith("]")) {
                    String inside = rest.substring(1, rest.length() - 1);
                    String[] parts = inside.split(",");
                    for (String p : parts) {
                        String v = stripQuotes(p.trim());
                        if (v.length() > 0) y.architectures.add(v.toLowerCase(Locale.ROOT));
                    }
                } else if (rest.length() == 0) {
                    archIndent = indent;
                }
            }
        }
        return any ? y : null;
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(stripQuotes(s));
        } catch (Exception e) {
            return -1;
        }
    }

    private static String stripQuotes(String s) {
        if (s == null) return "";
        s = s.trim();
        if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\""))
                || (s.startsWith("'") && s.endsWith("'")))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    // ---------- 叠加层 / 属性 / initrc 冲突 ----------

    private static void checkOverlayConflicts(List<ModuleSnapshot> active, List<Finding> out) {
        Map<String, List<OverlayUse>> byTarget = new LinkedHashMap<String, List<OverlayUse>>();
        Map<String, List<ModuleSnapshot>> replaceDirs = new LinkedHashMap<String, List<ModuleSnapshot>>();
        int conflictCount = 0;
        for (ModuleSnapshot m : active) {
            if (m.skipMount()) continue;
            for (String f : m.files) {
                if (isReplaceMarker(f)) {
                    String parent = f.substring(0, f.length() - ".replace".length());
                    while (parent.endsWith("/")) parent = parent.substring(0, parent.length() - 1);
                    String target = overlayTarget(parent);
                    if (target == null && parent.length() == 0) target = "/";
                    if (target != null) {
                        List<ModuleSnapshot> l = replaceDirs.get(target);
                        if (l == null) { l = new ArrayList<ModuleSnapshot>(); replaceDirs.put(target, l); }
                        if (!l.contains(m)) l.add(m);
                    }
                    continue;
                }
                String target = overlayTarget(f);
                if (target == null) continue;
                List<OverlayUse> uses = byTarget.get(target);
                if (uses == null) { uses = new ArrayList<OverlayUse>(); byTarget.put(target, uses); }
                uses.add(new OverlayUse(m, f, m.hashes.get(f)));
            }
        }
        // 同一模块内两条相对路径映射到同一目标（如 system/vendor/x 与 vendor/x）
        for (Map.Entry<String, List<OverlayUse>> e : byTarget.entrySet()) {
            Map<String, List<OverlayUse>> byModule = new LinkedHashMap<String, List<OverlayUse>>();
            for (OverlayUse u : e.getValue()) {
                List<OverlayUse> l = byModule.get(u.module.label());
                if (l == null) { l = new ArrayList<OverlayUse>(); byModule.put(u.module.label(), l); }
                l.add(u);
            }
            for (Map.Entry<String, List<OverlayUse>> me : byModule.entrySet()) {
                if (me.getValue().size() > 1) {
                    out.add(finding("OVERLAY_SELF_DUPLICATE", Severity.LOW, one(me.getKey()), e.getKey(), 0,
                            mapPaths(me.getValue()),
                            "同一模块内多个相对路径映射到同一挂载目标，后写者可能覆盖前者。", true));
                }
            }
        }
        for (Map.Entry<String, List<OverlayUse>> e : byTarget.entrySet()) {
            List<OverlayUse> uses = e.getValue();
            List<String> labels = new ArrayList<String>();
            boolean sameModule = true;
            String firstLabel = uses.get(0).module.label();
            for (OverlayUse u : uses) {
                String l = u.module.label();
                if (!labels.contains(l)) labels.add(l);
                if (!l.equals(firstLabel)) sameModule = false;
            }
            if (sameModule || labels.size() < 2) continue;
            boolean allHashed = true;
            String firstHash = null;
            boolean allSame = true;
            for (OverlayUse u : uses) {
                if (u.hash == null || u.hash.length() == 0) { allHashed = false; break; }
                if (firstHash == null) firstHash = u.hash;
                else if (!firstHash.equals(u.hash)) allSame = false;
            }
            if (conflictCount >= MAX_OVERLAY_CONFLICTS) {
                out.add(finding("OVERLAY_CONFLICT_TRUNCATED", Severity.MEDIUM, labels, e.getKey(), 0,
                        "targets>" + MAX_OVERLAY_CONFLICTS, "叠加层冲突超过上限，其余未列出。", true));
                break;
            }
            conflictCount++;
            if (allHashed && allSame) {
                out.add(finding("OVERLAY_IDENTICAL", Severity.LOW, labels, e.getKey(), 0,
                        mapPaths(uses), "多个模块提供内容完全相同的叠加文件（冗余，不一定会冲突）。", true));
            } else {
                Severity sev = isCriticalOverlayTarget(e.getKey()) ? Severity.HIGH : Severity.MEDIUM;
                String ev = mapPaths(uses);
                if (allHashed) ev += " # 内容不同";
                else ev += " # 缺少 SHA-256，无法确认内容是否相同";
                out.add(finding("OVERLAY_CONFLICT", sev, labels, e.getKey(), 0, ev,
                        "多个模块要覆盖同一挂载目标；最终生效内容取决于挂载/安装顺序，可能被意外覆盖。", true));
            }
        }
        // .replace 冲突
        for (Map.Entry<String, List<ModuleSnapshot>> e : replaceDirs.entrySet()) {
            if (e.getValue().size() > 1) {
                List<String> labels = labelsOf(e.getValue());
                out.add(finding("OVERLAY_REPLACE_CONFLICT", Severity.MEDIUM, labels, e.getKey(), 0,
                        ".replace: " + joinStrings(labels), "多个模块声明替换同一目录（.replace）。", true));
            }
        }
        for (Map.Entry<String, List<ModuleSnapshot>> re : replaceDirs.entrySet()) {
            String dir = re.getKey();
            List<ModuleSnapshot> replacers = re.getValue();
            for (Map.Entry<String, List<OverlayUse>> te : byTarget.entrySet()) {
                String target = te.getKey();
                if (!(target.equals(dir) || target.startsWith(dir + "/"))) continue;
                List<String> labels = new ArrayList<String>();
                for (ModuleSnapshot m : replacers) labels.add(m.label());
                boolean another = false;
                for (OverlayUse u : te.getValue()) {
                    if (!labels.contains(u.module.label())) another = true;
                }
                if (another) {
                    for (String l : labelsOfOfUses(te.getValue())) if (!labels.contains(l)) labels.add(l);
                    out.add(finding("OVERLAY_REPLACE_OVERLAP", Severity.MEDIUM, labels, target, 0,
                            dir + " 覆盖 " + target,
                            "一个模块要替换该目录（.replace），另一个模块仍向其中添加文件；实际效果依赖实现。", true));
                    break;
                }
            }
        }
    }

    private static List<String> labelsOfOfUses(List<OverlayUse> uses) {
        List<String> out = new ArrayList<String>();
        for (OverlayUse u : uses) out.add(u.module.label());
        return out;
    }

    private static String mapPaths(List<OverlayUse> uses) {
        StringBuilder sb = new StringBuilder();
        for (OverlayUse u : uses) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(u.module.label()).append(':').append(u.rel);
        }
        return sb.toString();
    }

    private static final class OverlayUse {
        final ModuleSnapshot module;
        final String rel;
        final String hash;

        OverlayUse(ModuleSnapshot module, String rel, String hash) {
            this.module = module;
            this.rel = rel;
            this.hash = hash;
        }
    }

    private static boolean isReplaceMarker(String rel) {
        return rel != null && rel.endsWith("/.replace");
    }

    private static boolean isOverlayTarget(String rel) {
        return overlayTarget(rel) != null;
    }

    /** 把模块内相对路径映射到实际被覆盖的挂载路径；只覆盖常见 systemless 目录。 */
    private static String overlayTarget(String rel) {
        if (rel == null) return null;
        String p = rel.replace('\\', '/');
        while (p.startsWith("./")) p = p.substring(2);
        String root = null;
        for (String r : new String[]{"system", "vendor", "product", "system_ext", "odm",
                "vendor_dlkm", "system_dlkm"}) {
            if (p.startsWith(r + "/")) {
                root = r;
                break;
            }
        }
        if (root != null) {
            String rest = p.substring(root.length() + 1);
            if (rest.length() == 0) return null;
            if (root.equals("system")) {
                if (rest.startsWith("vendor/")) return "/vendor/" + rest.substring("vendor/".length());
                if (rest.startsWith("product/")) return "/product/" + rest.substring("product/".length());
                if (rest.startsWith("system_ext/")) return "/system_ext/" + rest.substring("system_ext/".length());
                return "/system/" + rest;
            }
            return "/" + root + "/" + rest;
        }
        if (p.startsWith("overlay.d/")) return "/overlay.d/" + p.substring("overlay.d/".length());
        return null;
    }

    private static boolean isCriticalOverlayTarget(String target) {
        if (target == null) return false;
        if (target.endsWith("/build.prop") || target.endsWith("build.prop")) return true;
        String[] critical = {
                "/system/framework/", "/system/lib/", "/system/lib64/", "/vendor/lib/", "/vendor/lib64/",
                "/system/bin/", "/vendor/bin/", "/system/etc/init/", "/vendor/etc/init/",
                "/system/etc/init/hw/", "/vendor/lib/modules/", "/system/lib/modules/"
        };
        for (String c : critical) if (target.startsWith(c)) return true;
        return false;
    }

    private static void checkSystemPropConflicts(List<ModuleSnapshot> active, List<Finding> out) {
        Map<String, List<PropValue>> byKey = new LinkedHashMap<String, List<PropValue>>();
        for (ModuleSnapshot m : active) {
            String text = m.texts.get("system.prop");
            if (text == null) continue;
            String[] lines = text.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].trim();
                if (line.length() == 0 || line.startsWith("#")) continue;
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String key = line.substring(0, eq).trim();
                String value = line.substring(eq + 1).trim();
                if (key.length() == 0) continue;
                List<PropValue> l = byKey.get(key);
                if (l == null) { l = new ArrayList<PropValue>(); byKey.put(key, l); }
                l.add(new PropValue(m, value));
            }
        }
        for (Map.Entry<String, List<PropValue>> e : byKey.entrySet()) {
            Set<String> values = new LinkedHashSet<String>();
            Set<String> labels = new LinkedHashSet<String>();
            for (PropValue pv : e.getValue()) {
                values.add(pv.value);
                labels.add(pv.module.label());
            }
            if (labels.size() > 1 && values.size() > 1) {
                out.add(finding("SYSTEM_PROP_CONFLICT", Severity.MEDIUM, new ArrayList<String>(labels),
                        "system.prop", 0, e.getKey() + "=" + joinStrings(new ArrayList<String>(values)),
                        "多个模块给同一个系统属性设置不同值；最终值取决于加载顺序。", true));
            }
        }
    }

    private static final class PropValue {
        final ModuleSnapshot module;
        final String value;
        PropValue(ModuleSnapshot module, String value) { this.module = module; this.value = value; }
    }

    private static void checkInitRcConflicts(List<ModuleSnapshot> active, List<Finding> out) {
        Map<String, List<String>> services = new LinkedHashMap<String, List<String>>();
        for (ModuleSnapshot m : active) {
            for (Map.Entry<String, String> e : m.texts.entrySet()) {
                String path = e.getKey();
                if (!path.startsWith("initrc/") || !path.endsWith(".rc")) continue;
                String[] lines = e.getValue().split("\n", -1);
                for (String raw : lines) {
                    String line = raw.trim();
                    if (line.startsWith("#")) continue;
                    if (!line.startsWith("service ")) continue;
                    String rest = line.substring("service ".length()).trim();
                    int sp = 0;
                    while (sp < rest.length() && !Character.isWhitespace(rest.charAt(sp))) sp++;
                    String name = rest.substring(0, sp);
                    if (name.length() == 0) continue;
                    List<String> l = services.get(name);
                    if (l == null) { l = new ArrayList<String>(); services.put(name, l); }
                    if (!l.contains(m.label())) l.add(m.label());
                }
            }
        }
        for (Map.Entry<String, List<String>> e : services.entrySet()) {
            if (e.getValue().size() > 1) {
                out.add(finding("INITRC_SERVICE_DUPLICATE", Severity.MEDIUM, e.getValue(), "initrc/", 0,
                        "service " + e.getKey(), "多个模块定义同名 init 服务，可能互相覆盖或启动失败。", true));
            }
        }
    }

    // ---------- 静态：module.prop / 结构 / 脚本 ----------

    private static final class ParsedProps {
        final Map<String, String> props = new LinkedHashMap<String, String>();
        final List<String> duplicates = new ArrayList<String>();
        final List<String> malformed = new ArrayList<String>();
        boolean bom;
        boolean crlf;
        boolean control;
        boolean tooLarge;
    }

    private static ParsedProps parseModuleProp(String text) {
        if (text == null) return null;
        ParsedProps r = new ParsedProps();
        if (text.length() > 64 * 1024) r.tooLarge = true;
        if (text.length() > 0 && text.charAt(0) == '\uFEFF') r.bom = true;
        if (text.indexOf('\r') >= 0) r.crlf = true;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '\n' && c != '\r' && c != '\t' && (c < 0x20 || c == 0x7f)) r.control = true;
        }
        String normalized = text.startsWith("\uFEFF") ? text.substring(1) : text;
        String[] lines = normalized.split("\n", -1);
        for (String raw : lines) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            if (line.trim().length() == 0) continue;
            int eq = line.indexOf('=');
            if (eq <= 0) {
                r.malformed.add(line);
                continue;
            }
            String key = line.substring(0, eq).trim();
            String value = line.substring(eq + 1);
            if (key.length() == 0) {
                r.malformed.add(line);
                continue;
            }
            if (r.props.containsKey(key)) r.duplicates.add(key);
            r.props.put(key, value);
        }
        return r;
    }

    private static void staticPropChecks(ModuleSnapshot m, List<Finding> out) {
        String label = m.label();
        ParsedProps parsed = parseModuleProp(m.modulePropText);
        if (parsed == null) {
            if (m.props.isEmpty()) {
                if (m.hasFile("module.prop")) {
                    out.add(finding("PROP_UNREADABLE", Severity.MEDIUM, one(label), "module.prop", 0,
                            "module.prop 内容未提供或不可读", "无法校验 module.prop；真实模块可能更危险或已损坏。", false));
                } else {
                    out.add(finding("PROP_MISSING", Severity.HIGH, one(label), "module.prop", 0,
                            "module.prop 缺失", "没有 module.prop 的目录不会被视为标准模块；来源/行为不可确认。", false));
                }
            }
        } else {
            if (parsed.tooLarge) {
                out.add(finding("PROP_TOO_LARGE", Severity.HIGH, one(label), "module.prop", 0,
                        "size>" + (64 * 1024), "module.prop 异常大，可能干扰管理器。", false));
            }
            if (parsed.bom) {
                out.add(finding("PROP_BOM", Severity.LOW, one(label), "module.prop", 1, "UTF-8 BOM",
                        "module.prop 带 BOM；部分管理器可能把首个 key 识别错。", false));
            }
            if (parsed.crlf) {
                out.add(finding("PROP_CRLF", Severity.INFO, one(label), "module.prop", 0, "CRLF",
                        "KernelSU 文档要求 LF 行尾。", false));
            }
            if (parsed.control) {
                out.add(finding("PROP_CONTROL_CHAR", Severity.MEDIUM, one(label), "module.prop", 0, "",
                        "module.prop 含控制字符。", false));
            }
            for (String d : parsed.duplicates) {
                out.add(finding("PROP_DUPLICATE_KEY", Severity.LOW, one(label), "module.prop", 0, d,
                        "module.prop 重复 key：最终值取决于解析实现。", false));
            }
            if (!parsed.malformed.isEmpty()) {
                out.add(finding("PROP_MALFORMED_LINE", Severity.LOW, one(label), "module.prop", 0,
                        oneLine(parsed.malformed.get(0), 160), "module.prop 含不符合 key=value 的行。", false));
            }
            List<String> missingFields = new ArrayList<String>();
            for (String key : new String[]{"name", "version", "author", "description"}) {
                String v = parsed.props.get(key);
                if (v == null || v.trim().length() == 0) missingFields.add(key);
            }
            if (!missingFields.isEmpty()) {
                out.add(finding("PROP_FIELD_MISSING", Severity.LOW, one(label), "module.prop", 0,
                        joinStrings(missingFields), "module.prop 缺少/为空字段：" + joinStrings(missingFields) + "。", false));
            }
        }
        // 所有快照都检查这些字段（若 props 由调用方直接给出，也能查）
        String update = m.prop("updateJson");
        if (update != null && update.trim().length() > 0) {
            String u = update.trim().toLowerCase(Locale.ROOT);
            if (u.startsWith("http://")) {
                out.add(finding("PROP_UPDATE_JSON_INSECURE", Severity.MEDIUM, one(label), "module.prop", 0,
                        oneLine(update, 160), "updateJson 使用明文 HTTP；更新源/内容可被中间人替换。", false));
            } else if (!u.startsWith("https://")) {
                out.add(finding("PROP_UPDATE_JSON_INVALID", Severity.LOW, one(label), "module.prop", 0,
                        oneLine(update, 160), "updateJson 不是 https URL。", false));
            }
        }
        for (String key : new String[]{"actionIcon", "webuiIcon"}) {
            String p = m.prop(key);
            if (p != null && isUnsafeRelativePath(p)) {
                out.add(finding("PROP_ICON_PATH", Severity.HIGH, one(label), "module.prop", 0,
                        key + "=" + oneLine(p, 120), "图标路径为绝对路径或含 ..，可能指向模块外文件。", false));
            }
        }
        String sp = m.texts.get("system.prop");
        if (sp != null) {
            String[] lines = sp.split("\n", -1);
            for (String raw : lines) {
                String line = raw.trim();
                if (line.length() == 0 || line.startsWith("#")) continue;
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String key = line.substring(0, eq).trim();
                String val = line.substring(eq + 1).trim().toLowerCase(Locale.ROOT);
                for (String sk : SENSITIVE_PROPS) {
                    if (!key.equals(sk)) continue;
                    if (isRiskyPropValue(sk, val)) {
                        out.add(finding("SYSTEM_PROP_SENSITIVE", Severity.MEDIUM, one(label), "system.prop", 0,
                                key + "=" + oneLine(val, 80), "system.prop 修改了安全相关系统属性，请确认是否必要。", false));
                    }
                }
            }
        }
    }

    private static boolean isUnsafeRelativePath(String path) {
        if (path == null) return false;
        String p = path.trim();
        if (p.startsWith("/") || p.indexOf("://") >= 0) return true;
        if (p.contains("..")) return true;
        return false;
    }

    private static boolean isRiskyPropValue(String key, String value) {
        if (key.equals("ro.debuggable")) return value.equals("1") || value.equals("true");
        if (key.equals("ro.secure")) return value.equals("0") || value.equals("false");
        if (key.equals("ro.adb.secure")) return value.equals("0") || value.equals("false");
        if (key.equals("ro.boot.verifiedbootstate")) return value.equals("orange") || value.equals("yellow") || value.equals("red");
        if (key.equals("ro.boot.flash.locked")) return value.equals("0") || value.equals("false");
        if (key.equals("ro.boot.vbmeta.device_state")) return value.equals("unlocked");
        if (key.equals("persist.sys.usb.config")) return value.contains("adb");
        return false;
    }

    private static void staticFeatureChecks(ModuleSnapshot m, List<Finding> out) {
        String label = m.label();
        boolean preinit = false;
        boolean initrc = false;
        boolean ko = false;
        for (String f : m.files) {
            if (f.startsWith("preinit/")) preinit = true;
            if (f.startsWith("initrc/") && f.endsWith(".rc")) initrc = true;
            if (f.toLowerCase(Locale.ROOT).endsWith(".ko")) ko = true;
            if (f.startsWith("../") || f.startsWith("/") || f.startsWith("..\\")) {
                out.add(finding("UNSAFE_PATH", Severity.HIGH, one(label), oneLine(f, 160), 0, oneLine(f, 160),
                        "文件路径越出模块目录。", false));
            }
        }
        if (preinit) {
            out.add(finding("PREINIT_PRESENT", Severity.HIGH, one(label), "preinit/", 0, "preinit/",
                    "preinit 在标准开机时、SELinux 之前以 root 执行；late-load 下又不执行，兼容与风险都很高。", false));
        }
        if (initrc) {
            out.add(finding("INITRC_PRESENT", Severity.MEDIUM, one(label), "initrc/", 0, "initrc/",
                    "模块会把 initrc 注入 init.rc（late-load 不可用）；等同于早期系统级代码。", false));
        }
        if (ko) {
            out.add(finding("KERNEL_MODULE_FILE", Severity.HIGH, one(label), "", 0, ".ko",
                    "模块携带内核模块文件；加载失败可能导致死机/不开机，且不能静态确认其行为。", false));
        }
        if (m.hasFile("META-INF/com/google/android/update-binary")
                && !m.texts.containsKey("META-INF/com/google/android/update-binary")) {
            out.add(finding("OPAQUE_INSTALLER", Severity.MEDIUM, one(label),
                    "META-INF/com/google/android/update-binary", 0, "binary",
                    "安装脚本是二进制或无法作为文本读取，无法审计安装阶段行为。", false));
        }
        if (m.isOneshot()) {
            if (!m.hasFile("action.sh")) {
                out.add(finding("ONESHOT_NO_ACTION", Severity.MEDIUM, one(label), "action.sh", 0, "oneshot",
                        "一次性脚本（oneshot=1/true）缺少 action.sh；管理器可能无法正确执行。", false));
            }
        }
    }

    // ---------- 静态：shell 扫描 ----------

    private static final class ScriptLine {
        final int line;
        final String text;
        ScriptLine(int line, String text) { this.line = line; this.text = text; }
    }

    private static TextRead readFileText(File file, int maxBytes) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            return readLimited(in, maxBytes, file.length());
        } catch (IOException e) {
            TextRead r = new TextRead();
            r.error = true;
            return r;
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) {}
        }
    }

    private static TextRead readZipText(ZipFile zf, ZipEntry e, int maxBytes) {
        InputStream in = null;
        try {
            in = zf.getInputStream(e);
            return readLimited(in, maxBytes, e.getSize());
        } catch (IOException ex) {
            TextRead r = new TextRead();
            r.error = true;
            return r;
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) {}
        }
    }

    private static final class TextRead {
        String text = "";
        int bytes;
        boolean tooLarge;
        boolean error;
        boolean binary;
    }

    private static TextRead readLimited(InputStream in, int maxBytes, long declaredSize) throws IOException {
        TextRead r = new TextRead();
        if (declaredSize > maxBytes) {
            r.tooLarge = true;
            return r;
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            if (bos.size() + n > maxBytes) {
                r.tooLarge = true;
                return r;
            }
            bos.write(buf, 0, n);
        }
        byte[] data = bos.toByteArray();
        r.bytes = data.length;
        for (int i = 0; i < data.length; i++) {
            if (data[i] == 0) {
                r.binary = true;
                return r;
            }
        }
        if (data.length >= 4 && data[0] == 0x7f && data[1] == 'E' && data[2] == 'L' && data[3] == 'F') {
            r.binary = true;
            return r;
        }
        r.text = new String(data, java.nio.charset.StandardCharsets.UTF_8);
        return r;
    }

    private static byte[] readPrefix(File file, int max) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            byte[] buf = new byte[max];
            int n = in.read(buf);
            if (n <= 0) return new byte[0];
            return Arrays.copyOf(buf, n);
        } catch (IOException e) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) {}
        }
    }

    private static byte[] readZipPrefix(ZipFile zf, ZipEntry e, int max) {
        InputStream in = null;
        try {
            in = zf.getInputStream(e);
            byte[] buf = new byte[max];
            int n = in.read(buf);
            if (n <= 0) return new byte[0];
            return Arrays.copyOf(buf, n);
        } catch (IOException ex) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) {}
        }
    }

    private static void scanShellText(ModuleSnapshot m, String path, String text, List<Finding> out, int depth) {
        String stripped = stripShellComments(text);
        List<ScriptLine> lines = logicalLines(stripped);
        for (ScriptLine sl : lines) {
            if (sl.text.trim().length() == 0) continue;
            scanShellLine(m, path, sl.text, sl.line, out, depth);
        }
    }

    private static String stripShellComments(String text) {
        StringBuilder out = new StringBuilder(text.length());
        boolean single = false, dbl = false;
        char prev = '\n';
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (single) {
                out.append(c);
                if (c == '\'') single = false;
                prev = c;
                continue;
            }
            if (dbl) {
                out.append(c);
                if (c == '\\' && i + 1 < text.length()) {
                    out.append(text.charAt(++i));
                    prev = text.charAt(i);
                    continue;
                }
                if (c == '"') dbl = false;
                prev = c;
                continue;
            }
            if (c == '\'') { single = true; out.append(c); prev = c; continue; }
            if (c == '"') { dbl = true; out.append(c); prev = c; continue; }
            if (c == '\\' && i + 1 < text.length()) {
                out.append(c).append(text.charAt(++i));
                prev = text.charAt(i);
                continue;
            }
            if (c == '#' && (prev == '\n' || Character.isWhitespace(prev)
                    || ";|&()<>".indexOf(prev) >= 0)) {
                while (i < text.length() && text.charAt(i) != '\n') i++;
                if (i < text.length()) { out.append('\n'); prev = '\n'; }
                continue;
            }
            out.append(c);
            prev = c;
        }
        return out.toString();
    }

    private static List<ScriptLine> logicalLines(String text) {
        String[] raw = text.split("\n", -1);
        List<ScriptLine> out = new ArrayList<ScriptLine>();
        StringBuilder cur = new StringBuilder();
        int start = -1;
        for (int i = 0; i < raw.length; i++) {
            String l = raw[i];
            if (l.endsWith("\r")) l = l.substring(0, l.length() - 1);
            if (start < 0) start = i + 1;
            if (cur.length() > 0) cur.append(' ');
            cur.append(l);
            String t = l.trim();
            boolean cont = false;
            if (endsWithOddBackslashes(t)) {
                cont = true;
                if (cur.length() > 0) cur.setLength(cur.length() - 1);
            } else if (t.endsWith("|") || t.endsWith("&&") || t.endsWith("||")) {
                cont = true;
            }
            if (!cont) {
                out.add(new ScriptLine(start, cur.toString()));
                cur.setLength(0);
                start = -1;
            }
        }
        if (cur.length() > 0) out.add(new ScriptLine(start < 0 ? raw.length : start, cur.toString()));
        return out;
    }

    private static boolean endsWithOddBackslashes(String s) {
        int n = 0;
        for (int i = s.length() - 1; i >= 0 && s.charAt(i) == '\\'; i--) n++;
        return (n & 1) == 1;
    }

    private static final Pattern P_NET = Pattern.compile("(?<![a-z0-9_])(curl|wget)(?![a-z0-9_])");
    private static final Pattern P_PIPE_SHELL = Pattern.compile(
            "\\|\\s*(?:(?:/\\S*/)?(?:busybox|toybox)\\s+)?(?:sh|bash|ash|dash)(?![a-z0-9_])");
    private static final Pattern P_EVAL = Pattern.compile("(?<![a-z0-9_])eval(?![a-z0-9_])");
    private static final Pattern P_SELINUX = Pattern.compile("(?<![a-z0-9_])setenforce\\s+(?:0|permissive)(?![a-z0-9_])");
    private static final Pattern P_INSMOD = Pattern.compile("(?<![a-z0-9_])(insmod|rmmod|modprobe)(?![a-z0-9_])");
    private static final Pattern P_PARTITION = Pattern.compile(
            "(?<![a-z0-9_])(mkfs(?:\\.[a-z0-9]+)?|mke2fs|flash_image|wipefs|sgdisk|gdisk|fdisk|parted)(?![a-z0-9_])");
    private static final Pattern P_DD = Pattern.compile("(?<![a-z0-9_])dd\\s+");
    private static final Pattern P_FASTBOOT = Pattern.compile("(?<![a-z0-9_])fastboot(?![a-z0-9_])");
    private static final Pattern P_DEVBLOCK = Pattern.compile("/dev/block(?![a-z0-9_])");
    private static final Pattern P_BASE64 = Pattern.compile("(?<![a-z0-9_])base64(?![a-z0-9_])");
    private static final Pattern P_DECODER = Pattern.compile(
            "(?<![a-z0-9_])(xxd\\s+-r|uudecode|zcat|gunzip\\s+-c|openssl\\s+enc[^\\n]*-d)(?![a-z0-9_])");
    private static final Pattern P_OF = Pattern.compile("\\bof=(\"[^\"]*\"|'[^']*'|[^\\s;&|()]+)");
    private static final Pattern P_REDIRECT = Pattern.compile("(?:>>?|<>)\\s*(\"[^\"]*\"|'[^']*'|[^\\s;&|()]+)");
    private static final Pattern P_CMD = Pattern.compile(
            "(?:^|[;&|(])\\s*(?:busybox\\s+)?(?:/\\S*/)?(cp|mv|install|rsync|tee|rm|chmod)\\s+([^;&|\\n]+)");
    private static final Pattern P_REBOOT = Pattern.compile(
            "(?:^|[;&|(])\\s*(?:busybox\\s+)?(?:/\\S*/)?(reboot|poweroff|shutdown)(?![a-z0-9_])");
    private static final Pattern P_ZYGOTE = Pattern.compile(
            "(?:setprop\\s+ctl\\.(?:restart|stop|start)\\s+zygote(?:32|64)?|(?:start|stop)\\s+zygote(?:32|64)?|"
                    + "(?:pkill|killall|kill)(?:\\s+-\\S+)*\\s+[^\\n]*zygote)");
    private static final Pattern P_SENSITIVE_PROP_LINE = Pattern.compile(
            "(?<![a-z0-9_])(setprop|resetprop)(?![a-z0-9_])[^\\n]*[: ]+(ro\\.debuggable|ro\\.secure|ro\\.adb\\.secure|"
                    + "ro\\.boot\\.verifiedbootstate|ro\\.boot\\.flash\\.locked|ro\\.boot\\.vbmeta\\.device_state|"
                    + "persist\\.sys\\.usb\\.config)\\b");
    private static final Pattern P_BASE64_BLOB = Pattern.compile("[A-Za-z0-9+/]{40,}={0,2}");

    private static boolean containsAny(String s, String... values) {
        for (String v : values) if (s.indexOf(v) >= 0) return true;
        return false;
    }

    private static String unquote(String s) {
        if (s == null) return "";
        s = s.trim();
        if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\""))
                || (s.startsWith("'") && s.endsWith("'")))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    private static boolean pathUnder(String target, String root) {
        if (target == null || root == null) return false;
        return target.equals(root) || target.startsWith(root + "/");
    }

    private static boolean isSensitivePath(String lower) {
        for (String p : SENSITIVE_PATHS) if (lower.indexOf(p) >= 0) return true;
        return false;
    }

    private static boolean isProtectedWriteTarget(String target) {
        String t = unquote(target);
        if (t.startsWith("$") || t.startsWith("`")) return false;
        for (String root : PROTECTED_WRITE_ROOTS) if (pathUnder(t, root)) return true;
        return false;
    }

    private static boolean isPresent(String lower, Pattern p) {
        return p.matcher(lower).find();
    }

    private static boolean hasB64Decode(String lower) {
        if (!P_BASE64.matcher(lower).find()) return false;
        return lower.indexOf(" -d") >= 0 || lower.indexOf("\t-d") >= 0 || lower.indexOf("--decode") >= 0
                || lower.indexOf(" -D") >= 0;
    }

    private static void scanShellLine(ModuleSnapshot m, String path, String original, int lineNo,
                                      List<Finding> out, int depth) {
        String label = m.label();
        String codeLine = stripCasePattern(original);
        String lower = codeLine.toLowerCase(Locale.ROOT);
        if (lower.indexOf("grep") >= 0) {
            // grep/egrep/fgrep 的模式串通常会列出 "dd if=... of=/dev/block" 之类检测签名，
            // 它们不是正在执行的命令；对这些行只在引号外做危险命令识别，减少安全模块被反报。
            lower = stripQuotedLiterals(codeLine).toLowerCase(Locale.ROOT);
        }
        boolean net = P_NET.matcher(lower).find();
        boolean pipeShell = P_PIPE_SHELL.matcher(lower).find();
        boolean eval = P_EVAL.matcher(lower).find();
        boolean b64 = hasB64Decode(lower);
        boolean decoder = P_DECODER.matcher(lower).find();
        boolean sink = pipeShell || eval || lower.indexOf("sh -c") >= 0 || lower.indexOf("bash -c") >= 0;
        boolean blockFlagged = false;
        if (lower.contains(":(){:|:&};:") || lower.replace(" ", "").contains(":(){:|:&};:")) {
            out.add(finding("SHELL_FORK_BOMB", Severity.CRITICAL, one(label), path, lineNo,
                    original, "检测到 fork bomb 形态的 shell 代码。", false));
        }

        if (net && pipeShell) {
            out.add(finding("SHELL_NETWORK_EXEC", Severity.CRITICAL, one(label), path, lineNo,
                    original, "从网络下载内容后直接管道给 shell 执行。", false));
        } else if (net && (eval || lower.indexOf("sh -c") >= 0 || lower.indexOf("bash -c") >= 0)
                && (lower.indexOf("$(curl") >= 0 || lower.indexOf("$(wget") >= 0
                || lower.indexOf("`curl") >= 0 || lower.indexOf("`wget") >= 0)) {
            out.add(finding("SHELL_NETWORK_EXEC", Severity.CRITICAL, one(label), path, lineNo,
                    original, "把网络下载结果代入 shell/eval 执行。", false));
        } else if (net) {
            Severity sev = lower.indexOf("http://") >= 0 ? Severity.HIGH : Severity.MEDIUM;
            out.add(finding("SHELL_NETWORK_DOWNLOAD", sev, one(label), path, lineNo, original,
                    "脚本包含网络下载；需确认 URL、校验方式及下载后是否执行。", false));
        }

        if (b64 && sink) {
            out.add(finding("SHELL_DECODE_EXEC", Severity.HIGH, one(label), path, lineNo, original,
                    "base64 解码后直接交给 shell/eval 执行。", false));
            maybeDecodeBase64Payload(path, original, lineNo, out, depth, label);
        } else if (b64) {
            out.add(finding("SHELL_BASE64_DECODE", Severity.MEDIUM, one(label), path, lineNo, original,
                    "脚本执行 base64 解码；解码结果若被保存或执行，需人工确认。", false));
        }
        if (decoder && sink) {
            out.add(finding("SHELL_DECODE_EXEC", Severity.HIGH, one(label), path, lineNo, original,
                    "使用 xxd/openssl/zcat 等解码后交给 shell/eval 执行。", false));
        } else if (decoder) {
            out.add(finding("SHELL_DECODER", Severity.MEDIUM, one(label), path, lineNo, original,
                    "脚本使用 xxd/openssl/zcat 等解码/解压命令。", false));
        }
        if (eval && !(b64 && sink) && !(decoder && sink)) {
            out.add(finding("SHELL_EVAL", Severity.MEDIUM, one(label), path, lineNo, original,
                    "脚本使用 eval 执行动态字符串；可能用于混淆。", false));
        }

        if (P_SELINUX.matcher(lower).find()) {
            out.add(finding("SHELL_SELINUX_DISABLE", Severity.HIGH, one(label), path, lineNo, original,
                    "关闭 SELinux（setenforce 0/permissive），显著降低系统防护。", false));
        }
        if (P_INSMOD.matcher(lower).find()) {
            out.add(finding("SHELL_KERNEL_MODULE", Severity.HIGH, one(label), path, lineNo, original,
                    "脚本加载/卸载内核模块（insmod/rmmod/modprobe）。", false));
        }
        if (P_PARTITION.matcher(lower).find()) {
            out.add(finding("SHELL_PARTITION_TOOL", Severity.CRITICAL, one(label), path, lineNo, original,
                    "脚本调用分区/镜像写入类工具（mkfs、flash_image、wipefs、sgdisk 等）。", false));
        }
        if (P_FASTBOOT.matcher(lower).find()) {
            out.add(finding("SHELL_FASTBOOT", Severity.HIGH, one(label), path, lineNo, original,
                    "模块脚本调用 fastboot（正常模块不应需要）。", false));
        }
        if (lower.contains("wipe ") || lower.contains("erase ") || lower.contains("format ")) {
            if (lower.contains("/dev/")) {
                out.add(finding("SHELL_PARTITION_TOOL", Severity.CRITICAL, one(label), path, lineNo, original,
                        "脚本对设备节点执行 wipe/erase/format。", false));
            }
        }
        if (P_DD.matcher(lower).find()) {
            Matcher om = P_OF.matcher(lower);
            String of = om.find() ? unquote(om.group(1)) : null;
            if (of != null && (of.startsWith("/dev/") && !of.equals("/dev/null"))) {
                out.add(finding("SHELL_BLOCK_WRITE", Severity.CRITICAL, one(label), path, lineNo, original,
                        "dd 直接写入设备节点：" + of, false));
                blockFlagged = true;
            } else if (of != null && isProtectedWriteTarget(of)) {
                out.add(finding("SHELL_PROTECTED_WRITE", Severity.CRITICAL, one(label), path, lineNo, original,
                        "dd 写入受保护路径：" + of, false));
                blockFlagged = true;
            } else if (lower.indexOf("/dev/block") >= 0) {
                out.add(finding("SHELL_BLOCK_ACCESS", Severity.HIGH, one(label), path, lineNo, original,
                        "dd 读写块设备。", false));
                blockFlagged = true;
            } else {
                out.add(finding("SHELL_DD", Severity.MEDIUM, one(label), path, lineNo, original,
                        "脚本使用 dd；需确认源/目标及是否覆盖分区。", false));
            }
        }
        if (lower.contains("mount") && lower.contains("remount") && lower.contains("rw")) {
            out.add(finding("SHELL_REMOUNT_RW", Severity.HIGH, one(label), path, lineNo, original,
                    "脚本以读写方式 remount 分区，可能破坏 verity/系统完整性。", false));
        }
        // 重定向目标
        Matcher rm = P_REDIRECT.matcher(lower);
        while (rm.find()) {
            String target = unquote(rm.group(1));
            if (target.startsWith("&") || target.startsWith("$")) continue;
            if (isProtectedWriteTarget(target)) {
                out.add(finding("SHELL_PROTECTED_WRITE", Severity.CRITICAL, one(label), path, lineNo, original,
                        "重定向写入受保护路径：" + target, false));
                if (target.startsWith("/dev/block")) blockFlagged = true;
            } else if (target.startsWith("/proc/sys/") || target.startsWith("/sys/")) {
                out.add(finding("SHELL_PROTECTED_WRITE", Severity.HIGH, one(label), path, lineNo, original,
                        "脚本写入内核 sysfs/procfs：" + target, false));
            }
        }
        // 写入命令（cp/mv/install/rsync/tee）
        Matcher cm = P_CMD.matcher(lower);
        while (cm.find()) {
            String cmd = cm.group(1);
            String args = cm.group(2);
            if (cmd.equals("rm")) {
                scanRmArgs(label, path, original, lineNo, args, out);
            } else if (cmd.equals("chmod")) {
                scanChmodArgs(label, path, original, lineNo, args, out);
            } else {
                List<String> words = shellWords(args);
                if (words.isEmpty()) continue;
                List<String> targets = new ArrayList<String>();
                if (cmd.equals("tee")) {
                    for (String w : words) if (!w.startsWith("-")) targets.add(w);
                } else {
                    for (int i = words.size() - 1; i >= 0; i--) {
                        if (!words.get(i).startsWith("-")) { targets.add(words.get(i)); break; }
                    }
                }
                for (String t : targets) {
                    if (isProtectedWriteTarget(t)) {
                        out.add(finding("SHELL_PROTECTED_WRITE", Severity.CRITICAL, one(label), path, lineNo,
                                original, cmd + " 写入受保护路径：" + t, false));
                        if (t.startsWith("/dev/block")) blockFlagged = true;
                    }
                }
            }
        }
        if (P_REBOOT.matcher(lower).find()) {
            out.add(finding("SHELL_REBOOT", Severity.HIGH, one(label), path, lineNo, original,
                    "模块脚本主动重启/关机；可能导致重启循环或临时 root 丢失。", false));
        }
        if (P_ZYGOTE.matcher(lower).find()) {
            out.add(finding("SHELL_ZYGOTE_RESTART", Severity.HIGH, one(label), path, lineNo, original,
                    "模块脚本重启/停止 zygote；可能造成黑屏、反复重启或应用被杀。", false));
        }
        if (P_SENSITIVE_PROP_LINE.matcher(lower).find()) {
            out.add(finding("SHELL_SENSITIVE_PROP", Severity.MEDIUM, one(label), path, lineNo, original,
                    "通过 setprop/resetprop 修改安全相关系统属性。", false));
        }
        if (isSensitivePath(lower)) {
            boolean crit = lower.contains("/proc/sysrq-trigger") || lower.contains("/sys/fs/selinux")
                    || lower.contains("/data/misc/keystore");
            Severity sev = crit || net ? Severity.CRITICAL : Severity.HIGH;
            if (net) {
                out.add(finding("SHELL_SENSITIVE_PATH", sev, one(label), path, lineNo, original,
                        "敏感路径被读取/写入，且同一行出现网络工具；存在外传可能。", false));
            } else {
                out.add(finding("SHELL_SENSITIVE_PATH", sev, one(label), path, lineNo, original,
                        "脚本接触敏感路径（密钥、系统配置或设备唯一数据）。", false));
            }
        }
        if (lower.indexOf("/dev/block") >= 0 && !blockFlagged) {
            out.add(finding("SHELL_BLOCK_ACCESS", Severity.HIGH, one(label), path, lineNo, original,
                    "脚本引用块设备路径 /dev/block。", false));
        }
    }

    /**
     * 去掉 case 分支的 pattern 部分（只处理以 * 开头的通配分支），保留 ) 后面的命令。
     * 这样可以避免把 wipeshield 一类“危险命令签名表”误当成正在执行的命令。
     */
    private static String stripCasePattern(String line) {
        String t = line.trim();
        if (!t.startsWith("*") && line.indexOf(";;") < 0) return line;
        boolean single = false, dbl = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (single) {
                if (c == '\'') single = false;
                continue;
            }
            if (dbl) {
                if (c == '\\' && i + 1 < line.length()) { i++; continue; }
                if (c == '"') dbl = false;
                continue;
            }
            if (c == '\'') { single = true; continue; }
            if (c == '"') { dbl = true; continue; }
            if (c == '\\' && i + 1 < line.length()) { i++; continue; }
            if (c == ')') return line.substring(i + 1);
        }
        return line;
    }

    /** 移除 shell 单/双引号内的字面量，只保留命令框架（用于 grep 签名行降噪）。 */
    private static String stripQuotedLiterals(String line) {
        StringBuilder out = new StringBuilder(line.length());
        boolean single = false, dbl = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (single) {
                if (c == '\'') { single = false; out.append(c); }
                continue;
            }
            if (dbl) {
                if (c == '\\' && i + 1 < line.length()) { i++; continue; }
                if (c == '"') { dbl = false; out.append(c); }
                continue;
            }
            if (c == '\'') { single = true; out.append(c); continue; }
            if (c == '"') { dbl = true; out.append(c); continue; }
            out.append(c);
        }
        return out.toString();
    }

    private static void scanRmArgs(String label, String path, String original, int lineNo, String args,
                                   List<Finding> out) {
        List<String> words = shellWords(args);
        boolean recursive = false;
        boolean afterDash = false;
        List<String> targets = new ArrayList<String>();
        for (String w : words) {
            if (!afterDash && w.equals("--")) { afterDash = true; continue; }
            if (!afterDash && w.startsWith("-")) {
                if (w.indexOf('r') >= 0 || w.indexOf('R') >= 0 || w.contains("recursive")) recursive = true;
                continue;
            }
            targets.add(w);
        }
        if (!recursive) return;
        for (String rawTarget : targets) {
            String t = unquote(rawTarget);
            if (t.length() == 0 || t.indexOf('$') >= 0 || t.indexOf('`') >= 0) continue;
            String norm = t.replaceAll("/+", "/");
            while (norm.length() > 1 && norm.endsWith("/")) norm = norm.substring(0, norm.length() - 1);
            if (norm.endsWith("/*")) norm = norm.substring(0, norm.length() - 2);
            if (norm.length() == 0) continue;
            String base = norm.equals("/") ? "/" : norm;
            boolean crit = base.equals("/") || base.equals("/system") || base.equals("/vendor")
                    || base.equals("/product") || base.equals("/system_ext") || base.equals("/odm")
                    || base.equals("/boot") || base.equals("/dev") || base.equals("/proc")
                    || base.equals("/sys") || base.equals("/metadata") || base.equals("/persist")
                    || base.equals("/data") || pathUnder(base, "/data/misc")
                    || pathUnder(base, "/data/system") || pathUnder(base, "/data/data")
                    || pathUnder(base, "/data/app") || pathUnder(base, "/data/system_de");
            boolean high = base.equals("/data/adb") || base.equals("/data/adb/modules")
                    || base.equals("/data/adb/modules_update") || base.equals("/data/adb/ksu")
                    || pathUnder(base, "/sdcard") || pathUnder(base, "/storage");
            if (crit) {
                out.add(finding("SHELL_RM_RF", Severity.CRITICAL, one(label), path, lineNo, original,
                        "递归删除关键路径：" + base, false));
            } else if (high) {
                out.add(finding("SHELL_RM_RF", Severity.HIGH, one(label), path, lineNo, original,
                        "递归删除重要目录：" + base, false));
            } else if (base.startsWith("/data/adb/")) {
                out.add(finding("SHELL_RM_ADB", Severity.LOW, one(label), path, lineNo, original,
                        "递归删除 /data/adb 下的特定路径：" + base + "（常见于卸载清理，请确认）。", false));
            } else if (base.equals("/data/local/tmp") || base.equals("/storage") || base.equals("/sdcard")) {
                out.add(finding("SHELL_RM_RF", Severity.MEDIUM, one(label), path, lineNo, original,
                        "递归删除共享/用户目录：" + base, false));
            }
        }
    }

    private static void scanChmodArgs(String label, String path, String original, int lineNo, String args,
                                      List<Finding> out) {
        List<String> words = shellWords(args);
        if (words.isEmpty()) return;
        String mode = null;
        String target = null;
        for (String w : words) {
            if (w.startsWith("-")) continue;
            if (mode == null) mode = w;
            target = w;
        }
        if (mode == null || target == null) return;
        boolean loose = false;
        boolean setid = false;
        if (mode.matches("[0-7]{3,4}")) {
            try {
                int v = Integer.parseInt(mode, 8);
                loose = (v & 0002) != 0;
                setid = (v & 06000) != 0;
            } catch (NumberFormatException ignored) {}
        } else {
            String[] clauses = mode.split(",");
            for (String clause : clauses) {
                int i = 0;
                boolean all = false;
                boolean other = false;
                while (i < clause.length()) {
                    char w = clause.charAt(i);
                    if (w == 'a') all = true;
                    else if (w == 'o') other = true;
                    else if (w == 'u' || w == 'g') { /* ignore */ }
                    else break;
                    i++;
                }
                boolean whoDefaultAll = i == 0;
                if (i >= clause.length()) continue;
                char op = clause.charAt(i);
                if (op != '+' && op != '=' && op != '-') continue;
                String perms = clause.substring(i + 1);
                boolean add = op == '+' || op == '=';
                if (add && perms.indexOf('w') >= 0 && (whoDefaultAll || all || other)) loose = true;
                if (add && perms.indexOf('s') >= 0) setid = true;
            }
        }
        if (!loose && !setid) return;
        String t = unquote(target);
        boolean protectedTarget = isProtectedWriteTarget(t) || pathUnder(t, "/data/misc")
                || pathUnder(t, "/data/system") || pathUnder(t, "/data/data") || pathUnder(t, "/data/app");
        if (setid) {
            out.add(finding("SHELL_SETUID_MODE", protectedTarget ? Severity.HIGH : Severity.MEDIUM,
                    one(label), path, lineNo, original, "chmod 设置 setuid/setgid 位（" + mode + "）。", false));
        } else if (loose) {
            out.add(finding("SHELL_PERMISSION_LOOSE", protectedTarget ? Severity.HIGH : Severity.MEDIUM,
                    one(label), path, lineNo, original,
                    "chmod 对 " + (protectedTarget ? "受保护/敏感路径" : "普通路径") + " 设置全局可写权限（" + mode + "）。",
                    false));
        }
    }

    private static List<String> shellWords(String s) {
        List<String> out = new ArrayList<String>();
        StringBuilder cur = new StringBuilder();
        boolean single = false, dbl = false, has = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (single) {
                if (c == '\'') single = false; else { cur.append(c); has = true; }
            } else if (dbl) {
                if (c == '"') dbl = false;
                else if (c == '\\' && i + 1 < s.length()) { cur.append(s.charAt(++i)); has = true; }
                else { cur.append(c); has = true; }
            } else if (c == '\'') { single = true; has = true; }
            else if (c == '"') { dbl = true; has = true; }
            else if (Character.isWhitespace(c)) {
                if (has) { out.add(cur.toString()); cur.setLength(0); has = false; }
            } else { cur.append(c); has = true; }
        }
        if (has) out.add(cur.toString());
        return out;
    }

    private static void maybeDecodeBase64Payload(String path, String line, int lineNo, List<Finding> out,
                                                 int depth, String label) {
        if (depth != 0) return;
        Matcher bm = P_BASE64_BLOB.matcher(line);
        String best = null;
        while (bm.find()) {
            if (best == null || bm.group().length() > best.length()) best = bm.group();
        }
        if (best == null) return;
        byte[] data;
        try {
            data = decodeBase64(best);
        } catch (Exception e) {
            return;
        }
        if (data == null || data.length == 0) return;
        if (data.length >= 2 && (data[0] & 0xff) == 0x1f && (data[1] & 0xff) == 0x8b) {
            GZIPInputStream gz = null;
            try {
                gz = new GZIPInputStream(new java.io.ByteArrayInputStream(data));
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = gz.read(buf)) > 0) {
                    if (bos.size() + n > MAX_TEXT_BYTES) break;
                    bos.write(buf, 0, n);
                }
                data = bos.toByteArray();
            } catch (Exception e) {
                data = null;
            } finally {
                if (gz != null) try { gz.close(); } catch (Exception ignored) {}
            }
        }
        if (data == null || data.length == 0) return;
        boolean binary = false;
        for (byte b : data) if (b == 0) { binary = true; break; }
        if (binary) {
            out.add(finding("SHELL_ENCODED_PAYLOAD", Severity.HIGH, one(label), path, lineNo, line,
                    "base64 解码结果为二进制载荷，静态无法确认内容。", false));
            return;
        }
        String text = new String(data, java.nio.charset.StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        String found = null;
        String[] dangers = {
                "/dev/block", "mkfs", "mke2fs", "flash_image", "wipefs", "sgdisk", "rm -rf /",
                "setenforce 0", "insmod", "reboot", "zygote", "curl", "wget", "chmod 777",
                "/system", "/vendor", "setprop ctl"
        };
        for (String d : dangers) if (text.indexOf(d) >= 0) { found = d; break; }
        if (found != null) {
            out.add(finding("SHELL_ENCODED_PAYLOAD", Severity.HIGH, one(label), path, lineNo, line,
                    "base64 解码(或解压)后出现可疑内容：" + found, false));
        }
    }

    private static byte[] decodeBase64(String s) {
        int[] map = new int[128];
        for (int i = 0; i < map.length; i++) map[i] = -1;
        String alpha = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        for (int i = 0; i < alpha.length(); i++) map[alpha.charAt(i)] = i;
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int value = 0, bits = -8;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '=') break;
            int v = c < 128 ? map[c] : -1;
            if (v < 0) continue;
            value = (value << 6) | v;
            bits += 6;
            if (bits >= 0) {
                bos.write((value >>> bits) & 0xff);
                bits -= 8;
            }
        }
        return bos.toByteArray();
    }

    // ---------- ZIP 中央目录的补充校验（符号链接 / setuid / 加密 / 重名） ----------

    private static void checkZipCentralDirectory(File zip, String label, List<Finding> out) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(zip, "r");
            long len = raf.length();
            if (len < 22) return;
            int tailLen = (int) Math.min(len, 65557L);
            byte[] tail = new byte[tailLen];
            raf.seek(len - tailLen);
            raf.readFully(tail);
            int eocd = -1;
            for (int i = tailLen - 22; i >= 0; i--) {
                if (le32(tail, i) == 0x06054b50L) { eocd = i; break; }
            }
            if (eocd < 0) return;
            int total = le16(tail, eocd + 10);
            long cdSize = le32(tail, eocd + 12);
            long cdOff = le32(tail, eocd + 16);
            if (total == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOff == 0xFFFFFFFFL) return; // ZIP64 暂不处理
            if (cdSize < 0 || cdSize > 16L * 1024 * 1024 || cdOff + cdSize > len) return;
            byte[] cd = new byte[(int) cdSize];
            raf.seek(cdOff);
            raf.readFully(cd);
            Set<String> seen = new HashSet<String>();
            int pos = 0;
            int count = 0;
            while (pos + 46 <= cd.length && count < total) {
                if (le32(cd, pos) != 0x02014b50L) break;
                int flags = le16(cd, pos + 8);
                int nameLen = le16(cd, pos + 28);
                int extraLen = le16(cd, pos + 30);
                int commentLen = le16(cd, pos + 32);
                long extAttrs = le32(cd, pos + 38);
                int nameStart = pos + 46;
                if (nameStart + nameLen > cd.length) break;
                String name = new String(cd, nameStart, nameLen, java.nio.charset.StandardCharsets.UTF_8);
                if (!seen.add(name)) {
                    out.add(finding("ZIP_DUPLICATE_ENTRY", Severity.MEDIUM, one(label), sanitizeEntry(name),
                            0, oneLine(name, 160), "ZIP 中同名条目重复。", false));
                }
                if ((flags & 1) != 0) {
                    out.add(finding("ZIP_ENCRYPTED", Severity.HIGH, one(label), sanitizeEntry(name), 0,
                            oneLine(name, 160), "ZIP 条目加密，内容无法审计。", false));
                }
                int madeBy = le16(cd, pos + 4) >>> 8;
                if (madeBy == 3) {
                    int mode = (int) ((extAttrs >>> 16) & 0xFFFF);
                    if ((mode & 0xF000) == 0xA000) {
                        out.add(finding("ZIP_SYMLINK", Severity.HIGH, one(label), sanitizeEntry(name), 0,
                                oneLine(name, 160), "ZIP 条目是符号链接；解压器若创建链接，可能指向模块外。", false));
                    }
                    // 只对普通文件报 setuid/setgid；目录的 setgid 位常见于打包工具，不能代表恶意。
                    if ((mode & 0xF000) == 0x8000 && (mode & 0x0C00) != 0) {
                        out.add(finding("ZIP_SPECIAL_MODE", Severity.HIGH, one(label), sanitizeEntry(name), 0,
                                oneLine(name, 160), "ZIP 条目带 setuid/setgid 权限位。", false));
                    }
                }
                pos = nameStart + nameLen + extraLen + commentLen;
                count++;
            }
        } catch (Exception ignored) {
            // 中央目录补查是尽力而为；解析失败不改变已验证的路径/内容结论。
        } finally {
            if (raf != null) try { raf.close(); } catch (IOException ignored) {}
        }
    }

    private static String sanitizeEntry(String name) {
        if (name == null) return "";
        String p = name.replace('\\', '/');
        if (p.length() > 160) p = p.substring(0, 160) + "…";
        return p;
    }

    private static long le32(byte[] b, int off) {
        return (b[off] & 0xffL) | ((b[off + 1] & 0xffL) << 8) | ((b[off + 2] & 0xffL) << 16)
                | ((b[off + 3] & 0xffL) << 24);
    }

    private static int le16(byte[] b, int off) {
        return (b[off] & 0xff) | ((b[off + 1] & 0xff) << 8);
    }

    // ---------- 动态检查 ----------

    private static void checkBootHistory(List<BootRecord> history, List<Finding> out) {
        if (history == null || history.size() < 2) return;
        List<BootRecord> recs = new ArrayList<BootRecord>(history);
        Collections.sort(recs, new Comparator<BootRecord>() {
            public int compare(BootRecord a, BootRecord b) {
                long d = a.wallTimeMs - b.wallTimeMs;
                return d < 0 ? -1 : (d > 0 ? 1 : 0);
            }
        });
        long latest = recs.get(recs.size() - 1).wallTimeMs;
        long windowStart = latest - 15L * 60L * 1000L;
        int transitions = 0;
        int before = -1;
        String evidence = "";
        for (BootRecord r : recs) {
            if (r.wallTimeMs < windowStart) continue;
            if (before >= 0 && r.bootCount >= 0 && before >= 0 && r.bootCount > before) {
                transitions += r.bootCount - before;
                if (evidence.length() == 0) evidence = "boot_count " + before + "->" + r.bootCount;
            }
            if (r.bootCount >= 0) before = r.bootCount;
        }
        if (transitions >= 2) {
            out.add(finding("RAPID_REBOOT_SUSPECTED", Severity.HIGH, none(), "boot_history", 0, evidence,
                    "最近 15 分钟内观测到 " + transitions + " 次开机计数增加；可能是重复重启/死机，但无法从计数确认原因。",
                    false));
        }
        for (int i = 1; i < recs.size(); i++) {
            BootRecord a = recs.get(i - 1), b = recs.get(i);
            if (a.bootCount >= 0 && b.bootCount >= 0 && b.bootCount < a.bootCount) {
                out.add(finding("BOOT_COUNT_REGRESSION", Severity.LOW, none(), "boot_history", 0,
                        "boot_count " + a.bootCount + "->" + b.bootCount,
                        "开机计数回退；可能读取失败、时区/记录错误或系统被重置。", false));
                break;
            }
        }
    }

    private static void checkProcesses(RuntimeEvidence runtime, List<Finding> out) {
        if (runtime.expectedProcesses.isEmpty()) return;
        if (runtime.runningProcesses.isEmpty()) {
            out.add(finding("PROCESS_LIST_UNAVAILABLE", Severity.LOW, none(), "processes", 0, "",
                    "未提供进程列表，无法确认预期进程是否存活。", false));
            return;
        }
        int added = 0;
        for (String expected : runtime.expectedProcesses) {
            String name = expected.trim();
            if (name.length() == 0) continue;
            if (!processPresent(runtime.runningProcesses, name)) {
                out.add(finding("EXPECTED_PROCESS_NOT_FOUND", Severity.MEDIUM, none(), "processes", 0, name,
                        "未在进程列表中看到预期进程；请等待启动宽限期后至少复查两次，不要自动重复拉起。", false));
                added++;
                if (added >= 16) break;
            }
        }
    }

    private static boolean processPresent(List<String> lines, String name) {
        String n = name.toLowerCase(Locale.ROOT);
        for (String line : lines) {
            String l = line.toLowerCase(Locale.ROOT);
            int from = 0;
            while (true) {
                int idx = l.indexOf(n, from);
                if (idx < 0) break;
                boolean left = idx == 0 || !isProcChar(l.charAt(idx - 1));
                int end = idx + n.length();
                boolean right = end >= l.length() || !isProcChar(l.charAt(end));
                if (left && right) return true;
                from = idx + 1;
            }
        }
        return false;
    }

    private static boolean isProcChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.';
    }

    private static void checkLogs(List<String> logLines, List<Finding> out) {
        if (logLines == null || logLines.isEmpty()) return;
        Map<String, Integer> counts = new LinkedHashMap<String, Integer>();
        Map<String, String> first = new LinkedHashMap<String, String>();
        Map<String, Severity> sev = new HashMap<String, Severity>();
        int scanned = 0;
        for (String raw : logLines) {
            if (raw == null) continue;
            if (scanned++ > 20000) break;
            String line = raw.trim();
            if (line.length() == 0) continue;
            String lower = line.toLowerCase(Locale.ROOT);
            String code = null;
            Severity s = Severity.LOW;
            if (lower.contains("kernel panic")) { code = "KERNEL_PANIC_LOG"; s = Severity.HIGH; }
            else if (lower.contains("fatal exception in system process")) { code = "SYSTEM_SERVER_CRASH_LOG"; s = Severity.HIGH; }
            else if (lower.contains("watchdog") && (lower.contains("killing") || lower.contains("blocked"))) {
                code = "WATCHDOG_KILL_LOG"; s = Severity.HIGH;
            } else if (lower.contains("system_server") && (lower.contains("died") || lower.contains("crash") || lower.contains("fatal"))) {
                code = "SYSTEM_SERVER_CRASH_LOG"; s = Severity.HIGH;
            } else if (lower.contains("zygote") && (lower.contains("died") || lower.contains("crash") || lower.contains("fatal"))) {
                code = "ZYGOTE_CRASH_LOG"; s = Severity.HIGH;
            } else if (lower.contains("fatal exception")) { code = "FATAL_EXCEPTION_LOG"; s = Severity.MEDIUM; }
            else if (lower.contains("sigsegv") || lower.contains("sigabrt") || lower.contains("native crash")) {
                code = "NATIVE_CRASH_LOG"; s = Severity.MEDIUM;
            } else if (lower.contains("avc: denied") || lower.contains("avc:  denied") || lower.contains("avc denied")) {
                code = "SELINUX_DENIAL_LOG"; s = Severity.LOW;
            }
            if (code == null) continue;
            Integer c = counts.get(code);
            counts.put(code, c == null ? 1 : c + 1);
            if (!first.containsKey(code)) first.put(code, line);
            Severity old = sev.get(code);
            if (old == null || s.ordinal() > old.ordinal()) sev.put(code, s);
        }
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            String code = e.getKey();
            out.add(finding(code, sev.get(code), none(), "logcat", 0, first.get(code),
                    "日志匹配到 " + e.getValue() + " 条相关行；只代表关联，不能证明由某个模块导致。", false));
        }
    }

    // ---------- 排序 / 去重 ----------

    private static List<Finding> dedupeAndSort(List<Finding> findings) {
        LinkedHashMap<String, Finding> map = new LinkedHashMap<String, Finding>();
        for (Finding f : findings) {
            if (f == null) continue;
            StringBuilder key = new StringBuilder();
            key.append(f.code).append('|').append(f.compatibility).append('|').append(f.path)
                    .append('|').append(f.line).append('|').append(f.module).append('|');
            for (String s : f.modules) key.append(s).append(',');
            Finding old = map.get(key.toString());
            if (old == null || f.severity.ordinal() > old.severity.ordinal()) {
                map.put(key.toString(), f);
            }
        }
        List<Finding> sorted = new ArrayList<Finding>(map.values());
        Collections.sort(sorted, new Comparator<Finding>() {
            public int compare(Finding a, Finding b) {
                int c = b.severity.ordinal() - a.severity.ordinal();
                if (c != 0) return c;
                c = a.code.compareTo(b.code);
                if (c != 0) return c;
                c = a.module.compareTo(b.module);
                if (c != 0) return c;
                c = a.path.compareTo(b.path);
                if (c != 0) return c;
                c = a.line - b.line;
                if (c != 0) return c;
                return a.evidence.compareTo(b.evidence);
            }
        });
        return sorted;
    }

    // ---------- 杂项：hash / 路径 ----------

    private static String rel(File root, File child) {
        String rp = root.getPath();
        String cp = child.getPath();
        if (cp.startsWith(rp + File.separator)) return cp.substring(rp.length() + 1).replace(File.separatorChar, '/');
        return child.getName();
    }


    private static String sha256ZipEntry(ZipFile zf, ZipEntry e, long maxBytes) throws IOException {
        InputStream in = null;
        try {
            in = zf.getInputStream(e);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            long total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) return null;
                md.update(buf, 0, n);
            }
            return toHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IOException("SHA-256 unavailable");
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) {}
        }
    }

    private static String sha256Stream(InputStream in) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            return toHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 unavailable");
        }
    }

    private static String toHex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            int v = b & 0xff;
            if (v < 16) sb.append('0');
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }
}
