package com.dsh.perf.root;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 纯 JVM：能力包导出 ZIP 的内容、安全说明与拒绝不支持动作。 */
public final class CapabilityExporterTest {
    private static final int SDK = 34;
    private static int checks = 0;

    private static final String JSON_BOTH =
            "{\n"
                    + "  \"format\": 1,\n"
                    + "  \"id\": \"local.export.test\",\n"
                    + "  \"name\": \"导出测试\",\n"
                    + "  \"version\": \"1.2.3\",\n"
                    + "  \"description\": \"同时包含 prop.set 与 scheduler.set\",\n"
                    + "  \"minSdk\": 24,\n"
                    + "  \"maxSdk\": 1000,\n"
                    + "  \"actions\": [\n"
                    + "    {\"type\":\"prop.set\",\"key\":\"debug.dsh.export\",\"value\":\"on\"},\n"
                    + "    {\"type\":\"scheduler.set\",\"path\":"
                    + "\"/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor\","
                    + "\"value\":\"schedutil\"}\n"
                    + "  ]\n"
                    + "}\n";

    public static void main(String[] args) throws Exception {
        File dir = tempDir();
        try {
            CapabilityPack.Result parsed = CapabilityPack.parse(JSON_BOTH, SDK);
            check(parsed.isValid() && parsed.pack != null, "测试能力包应通过校验");
            check(parsed.pack.isExecutable(), "测试能力包应全部可执行");

            CapabilityExporter.Result r = CapabilityExporter.export(parsed, JSON_BOTH, dir);
            check(r.ok, "应能导出可执行能力包：" + r.message);
            check(r.file != null && r.file.isFile(), "导出文件应存在");
            check("local.export.test-1.2.3.zip".equals(r.file.getName()), "ZIP 文件名错误");
            check(r.file.length() > 0 && r.file.length() <= CapabilityExporter.MAX_ZIP_BYTES,
                    "ZIP 大小应受上限约束");
            check(r.message.contains("不再受本应用"), "返回值应明确外部模块不再受本应用约束");
            check(r.message.contains("白名单执行器"), "返回值应说明白名单执行器边界");
            check(r.reasons.isEmpty(), "成功导出不应带拒绝原因");

            ZipFile zf = new ZipFile(r.file);
            try {
                List<String> names = new ArrayList<String>();
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) names.add(en.nextElement().getName());
                check(names.size() == 4, "ZIP 应恰好包含 4 个条目");
                check(names.contains("module.prop"), "应包含 module.prop");
                check(names.contains("service.sh"), "应包含 service.sh");
                check(names.contains("README.md"), "应包含 README");
                check(names.contains("capability-pack.json"), "应包含原始能力包 JSON");
                check(!names.contains("customize.sh"), "不应额外生成 customize.sh 等安装脚本");

                String prop = read(zf, "module.prop");
                check(prop.contains("id=local.export.test\n"), "module.prop 缺少 id");
                check(prop.contains("name=导出测试\n"), "module.prop 缺少 name");
                check(prop.contains("version=1.2.3\n"), "module.prop 缺少 version");
                check(prop.contains("versionCode=1\n"), "module.prop 缺少 versionCode");
                check(prop.contains("description=同时包含 prop.set 与 scheduler.set\n"),
                        "module.prop 缺少 description");

                String service = read(zf, "service.sh");
                check(service.startsWith("#!/system/bin/sh\n"), "service.sh 缺少 shebang");
                check(service.contains("setprop 'debug.dsh.export' 'on'"),
                        "service.sh 应转换 prop.set");
                check(service.contains("echo 'schedutil' > "
                        + "'/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor'"),
                        "service.sh 应转换 scheduler.set");
                check(service.contains("不再受本应用的白名单执行器约束"),
                        "service.sh 注释应说明外部模块不再受约束");

                String readme = read(zf, "README.md");
                check(readme.contains("不再受本应用的能力包白名单执行器约束"),
                        "README 应明确不再受本应用白名单执行器约束");
                check(readme.contains("hosts.add") && readme.contains("mount.bind")
                        && readme.contains("authorize.package"), "README 应列出被拒绝的动作类型");
                check(readme.contains("service.sh") && readme.contains("module.prop"),
                        "README 应说明文件结构");
                check(readme.contains("不包含 token"), "README 应声明不包含 token/密钥/设备标识");
                check(readme.contains(parsed.pack.sha256), "README 应记录原始 JSON 哈希");

                String json = read(zf, "capability-pack.json");
                check(json.equals(JSON_BOTH), "capability-pack.json 应保留原始 JSON 原文");
            } finally {
                zf.close();
            }
        } finally {
            delete(dir);
        }

        // 仅声明 hosts.add：整体拒绝，不生成任何文件，并给出原因。
        String hostsJson = "{\"format\":1,\"id\":\"local.hosts.test\",\"name\":\"hosts 测试\","
                + "\"version\":\"1.0.0\",\"actions\":[{\"type\":\"hosts.add\","
                + "\"ip\":\"127.0.0.1\",\"host\":\"ads.example.com\"}]}";
        assertRejected(hostsJson, "hosts.add", "hosts");

        String mountJson = "{\"format\":1,\"id\":\"local.mount.test\",\"name\":\"mount 测试\","
                + "\"version\":\"1.0.0\",\"actions\":[{\"type\":\"mount.bind\","
                + "\"source\":\"/data/adb/capability/local.mount.test/hosts\","
                + "\"target\":\"/system/etc/hosts\"}]}";
        assertRejected(mountJson, "mount.bind", "mount");

        String authJson = "{\"format\":1,\"id\":\"local.auth.test\",\"name\":\"auth 测试\","
                + "\"version\":\"1.0.0\",\"actions\":[{\"type\":\"authorize.package\","
                + "\"package\":\"com.example.app\","
                + "\"permission\":\"android.permission.INTERNET\"}]}";
        assertRejected(authJson, "authorize.package", "auth");

        // 混合包：即使含可执行动作，只要有一项不支持也整体拒绝。
        String mixedJson = "{\"format\":1,\"id\":\"local.mixed.test\",\"name\":\"mixed 测试\","
                + "\"version\":\"1.0.0\",\"actions\":["
                + "{\"type\":\"prop.set\",\"key\":\"debug.dsh.mixed\",\"value\":\"1\"},"
                + "{\"type\":\"hosts.add\",\"ip\":\"127.0.0.1\",\"host\":\"ads.example.com\"}]}";
        File mixedDir = tempDir();
        try {
            CapabilityPack.Result parsed = CapabilityPack.parse(mixedJson, SDK);
            check(parsed.isValid(), "混合包本身应通过声明式校验");
            CapabilityExporter.Result r = CapabilityExporter.export(parsed, mixedJson, mixedDir);
            check(!r.ok, "含不支持动作的混合包必须整体拒绝");
            check(r.file == null, "拒绝时不应产生文件");
            check(r.reasons.size() == 1 && r.reasons.get(0).contains("hosts.add"),
                    "拒绝原因应指向 hosts.add");
            check(listNames(mixedDir).isEmpty(), "拒绝时导出目录不应出现 ZIP");
        } finally {
            delete(mixedDir);
        }

        File dir2 = tempDir();
        try {
            CapabilityPack.Result invalid = CapabilityPack.parse("{not json", SDK);
            check(!invalid.isValid(), "非法 JSON 应校验失败");
            CapabilityExporter.Result bad = CapabilityExporter.export(invalid, "{not json", dir2);
            check(!bad.ok && bad.file == null, "未通过校验的能力包不得导出");
            check(!bad.reasons.isEmpty(), "应给出校验失败原因");

            CapabilityPack.Result valid = CapabilityPack.parse(JSON_BOTH, SDK);
            CapabilityExporter.Result mismatch = CapabilityExporter.export(
                    valid, JSON_BOTH.replace("同时包含", "被改写"), dir2);
            check(!mismatch.ok && mismatch.file == null, "原始 JSON 与能力包不一致时应拒绝");
            check(mismatch.message.contains("SHA-256"), "应说明哈希不一致");

            CapabilityExporter.Result noDir = CapabilityExporter.export(valid, JSON_BOTH, null);
            check(!noDir.ok, "缺少导出目录应拒绝");

            String longVersion = "1." + repeat('2', 100);
            String longJson = JSON_BOTH.replace("\"id\": \"local.export.test\"",
                            "\"id\": \"local.export.long\"").replace("\"version\": \"1.2.3\"",
                            "\"version\": \"" + longVersion + "\"");
            CapabilityPack.Result longParsed = CapabilityPack.parse(longJson, SDK);
            check(longParsed.isValid(), "超长版本号在能力包校验中仍是合法格式");
            CapabilityExporter.Result tooLong = CapabilityExporter.export(longParsed, longJson, dir2);
            check(!tooLong.ok && tooLong.file == null, "过长 ZIP 文件名应拒绝");
            check(tooLong.message.contains("文件名"), "应说明文件名超限");
            check(listNames(dir2).isEmpty(), "所有拒绝场景都不应残留 ZIP");
        } finally {
            delete(dir2);
        }

        System.out.println("CapabilityExporterTest: " + checks + " 项通过");
    }

    private static void assertRejected(String json, String type, String tag) throws Exception {
        File dir = tempDir();
        try {
            CapabilityPack.Result parsed = CapabilityPack.parse(json, SDK);
            check(parsed.isValid(), tag + " 测试包应通过格式校验");
            CapabilityExporter.Result r = CapabilityExporter.export(parsed, json, dir);
            check(!r.ok && r.file == null, tag + " 动作必须被拒绝且不生成文件");
            check(!r.reasons.isEmpty() && r.reasons.get(0).contains(type),
                    tag + " 拒绝原因应包含动作类型 " + type);
            check(r.message.contains("拒绝"), tag + " 返回值应说明被拒绝");
            check(listNames(dir).isEmpty(), tag + " 拒绝后目录应为空");
        } finally {
            delete(dir);
        }
    }

    private static String read(ZipFile zf, String name) throws IOException {
        ZipEntry e = zf.getEntry(name);
        check(e != null, "ZIP 缺少条目 " + name);
        InputStream in = zf.getInputStream(e);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }

    private static List<String> listNames(File dir) {
        List<String> names = new ArrayList<String>();
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) names.add(f.getName());
        }
        return names;
    }

    private static File tempDir() throws IOException {
        return Files.createTempDirectory("cap-export-test-").toFile();
    }

    private static void delete(File f) {
        if (f == null) return;
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) delete(c);
        }
        f.delete();
    }

    private static String repeat(char c, int n) {
        StringBuilder b = new StringBuilder(n);
        for (int i = 0; i < n; i++) b.append(c);
        return b.toString();
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }
}
