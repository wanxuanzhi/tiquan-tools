package com.dsh.perf.root;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 把已通过 {@link CapabilityPack} 校验的能力包导出为外部 Magisk/KernelSU 模块 ZIP。
 *
 * <p>ZIP 只包含最小结构与原始能力包 JSON：</p>
 * <ul>
 *   <li>{@code module.prop}</li>
 *   <li>{@code service.sh}（仅把 prop.set / scheduler.set 转成固定命令）</li>
 *   <li>{@code README.md}（必需的安全说明）</li>
 *   <li>{@code capability-pack.json}（原始能力包 JSON）</li>
 * </ul>
 *
 * <p>包含 hosts.add / mount.bind / authorize.package 等导出不支持的动作时，在生成任何文件前
 * 整体拒绝并说明原因，不会生成“看起来可执行”的脚本。导出过程不联网、不需要 Root、
 * 不安装模块、不执行任何外部命令。</p>
 *
 * <p><b>导出后的外部模块不再受本应用白名单执行器约束</b>：安装并重启后，模块管理器会以
 * root 运行 service.sh，本应用无法阻止、审计或自动回滚它。该说明同时写入 README 与返回值。</p>
 */
final class CapabilityExporter {
    static final int MAX_ZIP_BYTES = 512 * 1024;
    static final int MAX_ENTRY_BYTES = 128 * 1024;
    static final int MAX_ZIP_NAME_CHARS = 96;
    static final int MAX_ENTRIES = 8;

    static final String ENTRY_MODULE_PROP = "module.prop";
    static final String ENTRY_SERVICE_SH = "service.sh";
    static final String ENTRY_README = "README.md";
    static final String ENTRY_PACK_JSON = "capability-pack.json";

    static final String EXTERNAL_NOTICE =
            "注意：导出后的外部模块不再受本应用的能力包白名单执行器约束；安装后由模块管理器"
                    + "以 root 执行 service.sh，本应用无法阻止、审计或自动回滚其行为。"
                    + "导出仅包含当前白名单允许的 prop.set / scheduler.set 转换；"
                    + "hosts.add / mount.bind / authorize.package 虽然可由本应用执行器真实执行，"
                    + "但不会写入导出的外部模块脚本；含这些动作的能力包会被整体拒绝导出。";

    private static final Pattern ID = Pattern.compile("^[a-z][a-z0-9._-]{2,63}$");
    private static final Pattern VERSION = Pattern.compile("^[0-9]+(\\.[0-9]+){0,3}$");
    private static final Pattern ZIP_NAME = Pattern.compile("^[a-z0-9][a-z0-9._-]{0,90}\\.zip$");

    private CapabilityExporter() {}

    static final class Result {
        final boolean ok;
        final File file;
        final String message;
        final List<String> reasons;

        Result(boolean ok, File file, String message, List<String> reasons) {
            this.ok = ok;
            this.file = file;
            this.message = message == null ? "" : message;
            List<String> r = reasons == null
                    ? new ArrayList<String>() : new ArrayList<String>(reasons);
            this.reasons = Collections.unmodifiableList(r);
        }
    }

    /** 返回拒绝导出的原因；空列表表示全部动作都是可转换的白名单动作。 */
    static List<String> unsupportedReasons(CapabilityPack pack) {
        List<String> reasons = new ArrayList<String>();
        if (pack == null) {
            reasons.add("能力包为空或未通过校验");
            return reasons;
        }
        for (int i = 0; i < pack.actions.size(); i++) {
            CapabilityPack.Action action = pack.actions.get(i);
            if (action == null) {
                reasons.add("第 " + (i + 1) + " 个动作无效");
                continue;
            }
            if (action.executable()
                    && ("prop.set".equals(action.type) || "scheduler.set".equals(action.type))) {
                continue;
            }
            reasons.add("第 " + (i + 1) + " 个动作（" + safeLabel(action.type) + "）"
                    + "不受导出支持：" + safeLabel(action.display())
                    + "。本导出只转换白名单可执行的 prop.set / scheduler.set；"
                    + "hosts.add / mount.bind / authorize.package 等不会写入导出脚本，"
                    + "也不会生成对应命令。");
        }
        return reasons;
    }

    /** 从已校验的能力包与原始 JSON 导出 ZIP；原始 JSON 必须与能力包哈希一致。 */
    static Result export(CapabilityPack.Result parsed, String originalJson, File outDir) {
        if (parsed == null || !parsed.isValid() || parsed.pack == null) {
            List<String> reasons = new ArrayList<String>();
            if (parsed == null) {
                reasons.add("能力包解析结果为空");
            } else if (parsed.errors.isEmpty()) {
                reasons.add("能力包未通过校验");
            } else {
                reasons.addAll(parsed.errors);
            }
            return new Result(false, null, "能力包未通过校验，拒绝导出。", reasons);
        }
        return export(parsed.pack, originalJson, outDir);
    }

    /** 从已校验的能力包与原始 JSON 导出 ZIP。 */
    static Result export(CapabilityPack pack, String originalJson, File outDir) {
        if (pack == null) {
            return fail("能力包为空，拒绝导出。", singleton("能力包为空"));
        }
        if (pack.id == null || !ID.matcher(pack.id).matches() || pack.id.length() > 64) {
            return fail("能力包 id 不合法，拒绝导出。", singleton("id 不合法"));
        }
        if (pack.version == null || !VERSION.matcher(pack.version).matches()) {
            return fail("能力包版本不合法，拒绝导出。", singleton("version 不合法"));
        }
        List<String> unsupported = unsupportedReasons(pack);
        if (!unsupported.isEmpty() || !pack.isExecutable()) {
            if (unsupported.isEmpty()) unsupported.add("能力包包含导出不支持的动作");
            return new Result(false, null,
                    "导出被拒绝：能力包含有导出不支持的动作，未生成任何文件。"
                            + "拒绝原因见 reasons；不会生成看似可执行的脚本。", unsupported);
        }
        if (originalJson == null) {
            return fail("缺少原始能力包 JSON，拒绝导出。", singleton("原始 JSON 为空"));
        }
        byte[] jsonBytes;
        try {
            jsonBytes = originalJson.getBytes(StandardCharsets.UTF_8);
        } catch (Throwable e) {
            return fail("无法按 UTF-8 编码原始能力包 JSON。", singleton("原始 JSON 编码失败"));
        }
        if (jsonBytes.length == 0 || jsonBytes.length > CapabilityPack.MAX_FILE_BYTES) {
            return fail("原始能力包 JSON 为空或超过大小上限。", singleton("原始 JSON 大小超限"));
        }
        if (!sha256(jsonBytes).equals(pack.sha256)) {
            return fail("原始能力包 JSON 与已校验能力包的 SHA-256 不一致，拒绝导出。",
                    singleton("原始 JSON 与能力包不一致"));
        }

        String fileName = pack.id + "-" + pack.version + ".zip";
        if (fileName.length() > MAX_ZIP_NAME_CHARS || !ZIP_NAME.matcher(fileName).matches()) {
            return fail("导出 ZIP 文件名不合法或过长（上限 " + MAX_ZIP_NAME_CHARS + " 字符）。",
                    singleton("文件名不合法或过长"));
        }
        if (outDir == null) {
            return fail("缺少导出目录，拒绝导出。", singleton("导出目录为空"));
        }
        File dir;
        try {
            dir = outDir.getCanonicalFile();
        } catch (Throwable e) {
            return fail("导出目录路径无法规范化。", singleton("导出目录不可用"));
        }
        if (!dir.exists() && !dir.mkdirs()) {
            return fail("无法创建导出目录。", singleton("无法创建导出目录"));
        }
        if (!dir.isDirectory()) {
            return fail("导出路径不是目录，拒绝导出。", singleton("导出路径不是目录"));
        }

        File target;
        try {
            target = new File(dir, fileName).getCanonicalFile();
        } catch (Throwable e) {
            return fail("导出目标路径无法规范化。", singleton("目标路径不可用"));
        }
        if (!dir.equals(target.getParentFile())) {
            return fail("导出目标路径越出导出目录，拒绝导出。", singleton("目标路径越界"));
        }

        Map<String, byte[]> entries = new LinkedHashMap<String, byte[]>();
        try {
            entries.put(ENTRY_MODULE_PROP,
                    moduleProp(pack).getBytes(StandardCharsets.UTF_8));
            entries.put(ENTRY_SERVICE_SH,
                    serviceScript(pack).getBytes(StandardCharsets.UTF_8));
            entries.put(ENTRY_README, readme(pack).getBytes(StandardCharsets.UTF_8));
            entries.put(ENTRY_PACK_JSON, jsonBytes);
        } catch (Throwable e) {
            return fail("生成导出内容时失败：" + e.getClass().getSimpleName(), singleton("生成内容失败"));
        }
        if (entries.size() > MAX_ENTRIES) {
            return fail("导出条目过多，拒绝导出。", singleton("条目数超限"));
        }
        long total = 0;
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            if (!safeEntryName(e.getKey())) {
                return fail("导出条目路径不合法：" + e.getKey(), singleton("条目路径不合法"));
            }
            byte[] data = e.getValue();
            if (data == null || data.length > MAX_ENTRY_BYTES) {
                return fail("导出条目过大："
                        + e.getKey() + "（上限 " + MAX_ENTRY_BYTES + " 字节）",
                        singleton("条目大小超限"));
            }
            total += data.length;
        }
        if (total > MAX_ZIP_BYTES) {
            return fail("导出内容总大小超过上限 " + MAX_ZIP_BYTES + " 字节。", singleton("总大小超限"));
        }

        byte[] zip;
        try {
            zip = buildZip(entries);
        } catch (Throwable e) {
            return fail("生成 ZIP 失败：" + e.getClass().getSimpleName(), singleton("ZIP 生成失败"));
        }
        if (zip.length == 0 || zip.length > MAX_ZIP_BYTES) {
            return fail("生成的 ZIP 为空或超过大小上限 " + MAX_ZIP_BYTES + " 字节。",
                    singleton("ZIP 大小超限"));
        }

        File temp = null;
        FileOutputStream out = null;
        try {
            temp = new File(dir, "." + fileName + ".tmp");
            if (!dir.equals(temp.getCanonicalFile().getParentFile())) {
                return fail("临时导出路径越出导出目录，拒绝导出。", singleton("临时路径越界"));
            }
            out = new FileOutputStream(temp, false);
            out.write(zip);
            out.flush();
            out.close();
            out = null;
            if (target.exists()) {
                if (target.isDirectory()) {
                    return fail("目标路径已是目录，拒绝覆盖。", singleton("目标路径是目录"));
                }
                if (!target.delete()) {
                    return fail("目标 ZIP 已存在且无法覆盖。", singleton("无法覆盖已有文件"));
                }
            }
            if (!temp.renameTo(target)) {
                return fail("无法写入最终 ZIP 文件。", singleton("写入 ZIP 失败"));
            }
            temp = null;
        } catch (Throwable e) {
            return fail("写入导出 ZIP 失败：" + e.getClass().getSimpleName(), singleton("写入 ZIP 失败"));
        } finally {
            if (out != null) try { out.close(); } catch (Throwable ignored) {}
            if (temp != null) try { temp.delete(); } catch (Throwable ignored) {}
        }

        return new Result(true, target,
                "已导出外部模块 ZIP：" + target.getAbsolutePath() + "（" + zip.length + " 字节，"
                        + entries.size() + " 个条目）。" + EXTERNAL_NOTICE,
                Collections.<String>emptyList());
    }

    private static Result fail(String message, List<String> reasons) {
        return new Result(false, null, message, reasons);
    }

    private static List<String> singleton(String text) {
        List<String> list = new ArrayList<String>();
        list.add(text);
        return list;
    }

    private static String moduleProp(CapabilityPack pack) {
        String description = pack.description == null || pack.description.length() == 0
                ? pack.name : pack.description;
        StringBuilder b = new StringBuilder();
        b.append("id=").append(pack.id).append('\n');
        b.append("name=").append(oneLine(pack.name, 80)).append('\n');
        b.append("version=").append(pack.version).append('\n');
        b.append("versionCode=1\n");
        b.append("author=CapabilityPack\n");
        b.append("description=").append(oneLine(description, 300)).append('\n');
        return b.toString();
    }

    private static String serviceScript(CapabilityPack pack) {
        StringBuilder b = new StringBuilder();
        b.append("#!/system/bin/sh\n");
        b.append("# 由 CapabilityPack 导出器生成的外部模块启动脚本。\n");
        b.append("# 能力包 id: ").append(pack.id).append('\n');
        b.append("# 版本: ").append(pack.version).append('\n');
        b.append("# SHA-256: ").append(pack.sha256).append('\n');
        b.append("# 仅包含白名单允许的 prop.set / scheduler.set 转换。\n");
        b.append("# 警告：安装为外部模块后，本脚本由 Magisk/KernelSU 在开机时以 root 执行，\n");
        b.append("# 不再受本应用的白名单执行器约束；本应用无法阻止、审计或自动回滚它。\n");
        b.append("set -u\n");
        int n = 0;
        for (int i = 0; i < pack.actions.size(); i++) {
            CapabilityPack.Action a = pack.actions.get(i);
            if (a == null) continue;
            if ("prop.set".equals(a.type)) {
                n++;
                b.append("# action ").append(n).append(": prop.set\n");
                b.append("setprop ").append(shQuote(a.target)).append(' ')
                        .append(shQuote(a.value))
                        .append(" || echo 'capability: setprop failed' >&2\n");
            } else if ("scheduler.set".equals(a.type)) {
                n++;
                b.append("# action ").append(n).append(": scheduler.set\n");
                b.append("echo ").append(shQuote(a.value)).append(" > ")
                        .append(shQuote(a.target))
                        .append(" || echo 'capability: scheduler write failed' >&2\n");
            }
        }
        return b.toString();
    }

    private static String readme(CapabilityPack pack) {
        StringBuilder b = new StringBuilder();
        b.append("# CapabilityPack 外部模块\n\n");
        b.append("- 能力包 id: `").append(pack.id).append("`\n");
        b.append("- 名称: ").append(oneLine(pack.name, 80)).append('\n');
        b.append("- 版本: `").append(pack.version).append("`\n");
        b.append("- 原始 JSON SHA-256: `").append(pack.sha256).append("`\n");
        b.append("- 动作数: ").append(pack.actions.size()).append('\n');
        if (pack.minSdk > 0 || pack.maxSdk > 0) {
            b.append("- 能力包声明 SDK 范围: ").append(pack.minSdk).append("..")
                    .append(pack.maxSdk).append('\n');
        }
        b.append('\n');
        b.append("## 重要警告（必读）\n\n");
        b.append(EXTERNAL_NOTICE).append("\n\n");
        b.append("本 ZIP 是给 Magisk / KernelSU 等模块管理器安装的外部模块，不是本应用内的能力包。\n");
        b.append("安装并重启后，`service.sh` 会由模块管理器以 root 权限执行。\n");
        b.append("本应用不会安装、启用、审计或自动卸载这个外部模块；如需撤销，请在模块管理器中卸载并重启。\n");
        b.append("本 ZIP 只包含导出时列出的 prop.set / scheduler.set 转换；")
                .append("hosts.add / mount.bind / authorize.package 等动作已在导出前拒绝，")
                .append("没有生成对应脚本。\n\n");
        b.append("## 包含的动作\n\n");
        for (int i = 0; i < pack.actions.size(); i++) {
            CapabilityPack.Action a = pack.actions.get(i);
            if (a == null) continue;
            b.append("- ").append(safeLabel(a.type)).append("：")
                    .append(safeLabel(a.display())).append('\n');
        }
        b.append("\n## 文件说明\n\n");
        b.append("- `module.prop`：模块元数据。\n");
        b.append("- `service.sh`：只包含上述 prop.set / scheduler.set 的固定命令转换。\n");
        b.append("- `capability-pack.json`：原始能力包 JSON（未改写），仅含能力包格式字段。\n");
        b.append("- 不包含 token、密钥、keystore、设备标识或本应用私有数据。\n");
        return b.toString();
    }

    private static byte[] buildZip(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8);
        try {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                ZipEntry entry = new ZipEntry(e.getKey());
                entry.setTime(0L);
                zip.putNextEntry(entry);
                zip.write(e.getValue());
                zip.closeEntry();
            }
        } finally {
            zip.close();
        }
        return bytes.toByteArray();
    }

    private static boolean safeEntryName(String name) {
        if (name == null || name.length() == 0 || name.length() > 64) return false;
        if (name.startsWith("/") || name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0) return false;
        if (name.contains("..")) return false;
        String[] parts = name.split("/", -1);
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i];
            if (p.length() == 0 || ".".equals(p) || "..".equals(p)) return false;
            for (int j = 0; j < p.length(); j++) {
                char c = p.charAt(j);
                if (!(c >= 'a' && c <= 'z') && !(c >= 'A' && c <= 'Z')
                        && !(c >= '0' && c <= '9') && c != '.' && c != '_' && c != '-') {
                    return false;
                }
            }
        }
        return true;
    }

    /** 去掉控制字符并截断，用于 README/错误文案；不用于脚本。 */
    private static String safeLabel(String text) {
        if (text == null) return "";
        String s = oneLine(text, 160);
        return s;
    }

    private static String oneLine(String text, int max) {
        if (text == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < text.length() && b.length() < max; i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t' || c < 0x20 || c == 0x7f
                    || c == '\u2028' || c == '\u2029') {
                c = ' ';
            }
            b.append(c);
        }
        return b.toString();
    }

    /** 只用于已通过 CapabilityPack 白名单校验的字段；仍做单引号转义。 */
    private static String shQuote(String s) {
        if (s == null) s = "";
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static String sha256(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(bytes);
            StringBuilder builder = new StringBuilder(hash.length * 2);
            for (int i = 0; i < hash.length; i++) {
                int value = hash[i] & 0xff;
                if (value < 0x10) builder.append('0');
                builder.append(Integer.toHexString(value));
            }
            return builder.toString();
        } catch (Throwable e) {
            return "";
        }
    }
}
