package com.dsh.perf.root;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** ModuleCapabilityConverter 纯 JVM 单测；只读临时 ZIP/快照，绝不执行模块脚本。 */
public final class ModuleCapabilityConverterTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static int passed = 0;

    private ModuleCapabilityConverterTest() {}

    public static void main(String[] args) throws Exception {
        testSnapshotConversion();
        testCapabilityPackCompatibleSample();
        testYamlToCapabilityPack();
        testActionLimit();
        testEmptyActions();
        testMissingId();
        testSanitization();
        testZipConversion();
        testNullInput();
        System.out.println("ModuleCapabilityConverterTest 通过项数：" + passed);
    }

    // ---------------------------------------------------------------- 快照转换

    private static void testSnapshotConversion() {
        String moduleProp = "id=My.Module!\n"
                + "name=测试模块\n"
                + "version=v1.2\n"
                + "description=含\t制表符的描述\n";
        String systemProp = "# comment\n"
                + "debug.conv.one=on\n"
                + "debug.conv.two=1,2,3\n"
                + "ro.secure=1\n"
                + "ro.build.tags=release-keys\n"
                + "ro.build.tags=test-keys\n"
                + "persist.sys.foo=bar\n"
                + "debug.bad=has space\n"
                + "ro.secure=0\n";
        String hosts = "# hosts\n"
                + "127.0.0.1 localhost\n"
                + "1.2.3.4 Example.COM www.Example.com\n"
                + "999.1.1.1 bad.example\n"
                + "::1 ipv6.example\n"
                + "1.2.3.4 bad_host\n";
        String script = "#!/system/bin/sh\n"
                + "# marker comment: ZIP_SCRIPT_SECRET_777\n"
                + "setprop debug.script.on 1\n"
                + "resetprop -n ro.debuggable 0\n"
                + "pm grant com.example.app android.permission.CAMERA\n"
                + "setprop debug.script.on 1\n"
                + "setprop persist.sys.foo bar\n"
                + "curl -s http://example.invalid/ZIP_SCRIPT_SECRET_777\n"
                + "mount -o remount,rw /system\n"
                + "rm -rf /data/local/tmp/x\n"
                + "su -c id\n"
                + "setprop debug.script.bad \"a b\"\n"
                + "setprop debug.script.ok \"quoted\"\n"
                + "echo x | tee /data/x\n"
                + "debug.var=1\n";

        ModuleSafety.Builder b = new ModuleSafety.Builder("test-module");
        b.fromZip(true);
        b.zipSha256(SHA);
        b.moduleProp(moduleProp);
        b.file("module.prop");
        b.text("system.prop", systemProp);
        b.text("system/etc/hosts", hosts);
        b.text("service.sh", script);
        ModuleCapabilityConverter.Result r = ModuleCapabilityConverter.fromSnapshot(b.build());

        check(r.errors.isEmpty(), "合法快照不应有阻塞错误：" + r.errors);
        check(r.json != null && r.canGenerateExecutablePack, "应能生成可执行能力包");
        check("mod-my.module".equals(r.id), "非法 id 清洗并加稳定前缀，实际 " + r.id);
        check("My.Module!".equals(r.originalId), "保留原始 id");
        check("1".equals(r.version), "非法版本回退为 1");
        check("测试模块".equals(r.name), "name 保留");
        JSONObject root = parse(r.json);

        check(root.getInt("format") == 1, "format=1");
        check(root.getInt("minSdk") == 24, "minSdk=24");
        check(root.getInt("maxSdk") == 1000, "maxSdk=1000");
        check(root.getString("id").equals("mod-my.module"), "JSON id");
        check(root.getString("version").equals("1"), "JSON version");
        check(root.getString("description").equals("含 制表符的描述"), "description 控制字符清洗为空格");
        JSONArray actions = root.getJSONArray("actions");
        check(actions.length() == 10, "动作数应为 10，实际 " + actions.length());
        check(hasAction(actions, "prop.set", "key", "debug.conv.one", "value", "on"), "debug 属性");
        check(hasAction(actions, "prop.set", "key", "debug.conv.two", "value", "1,2,3"), "debug 值含逗号");
        check(hasAction(actions, "prop.set", "key", "ro.secure", "value", "1"), "ro.secure 转 prop.set");
        check(hasAction(actions, "prop.set", "key", "ro.build.tags", "value", "release-keys"),
                "ro.build.tags 转 prop.set，重复时保留首次");
        check(hasAction(actions, "prop.set", "key", "debug.script.on", "value", "1"), "脚本 setprop");
        check(hasAction(actions, "prop.set", "key", "ro.debuggable", "value", "0"),
                "脚本 resetprop -n ro.*");
        check(hasAction(actions, "prop.set", "key", "debug.script.ok", "value", "quoted"),
                "脚本引号值去引号后识别");
        check(hasAction(actions, "hosts.add", "ip", "1.2.3.4", "host", "example.com"),
                "hosts 转小写");
        check(hasAction(actions, "hosts.add", "ip", "1.2.3.4", "host", "www.example.com"),
                "hosts 多 host");
        check(hasAction(actions, "authorize.package", "package", "com.example.app",
                "permission", "android.permission.CAMERA"), "pm grant 转 authorize.package");

        // 脚本、可疑命令、二进制内容绝不能进入能力包 JSON。
        check(!r.json.contains("ZIP_SCRIPT_SECRET_777"), "脚本标记不得进入 JSON");
        check(!r.json.contains("curl") && !r.json.contains("mount") && !r.json.contains("rm -rf")
                && !r.json.contains("su -c") && !r.json.contains("echo x") && !r.json.contains("#!/"),
                "脚本可疑行为不得进入 JSON");
        check(!r.json.contains("persist.sys.foo") && !r.json.contains("debug.bad")
                && !r.json.contains("debug.script.bad"), "未支持属性不得进入 JSON");
        check(!r.json.contains("localhost") && !r.json.contains("ipv6.example")
                && !r.json.contains("bad.example") && !r.json.contains("bad_host"),
                "非法 hosts 不得进入 JSON");

        check(anyContains(r.red, "persist.sys.foo"), "未支持 persist 属性进红名单");
        check(anyContains(r.red, "debug.bad"), "debug 非法值进红名单");
        check(anyContains(r.red, "curl"), "curl 进红名单");
        check(anyContains(r.red, "mount"), "mount 进红名单");
        check(anyContains(r.red, "rm -rf"), "rm 进红名单");
        check(anyContains(r.red, "su -c"), "su 进红名单");
        check(anyContains(r.red, "echo x"), "管道进红名单");
        check(anyContains(r.red, "debug.var=1"), "变量赋值进红名单");
        check(anyContains(r.red, "debug.script.bad"), "脚本非法属性值进红名单");
        check(anyContains(r.red, "service.sh:8"), "红名单带脚本行号");

        check(anyContains(r.ignored, "localhost"), "非法 hosts localhost 被忽略并记录");
        check(anyContains(r.ignored, "IPv6"), "IPv6 被忽略并记录");
        check(anyContains(r.ignored, "bad_host"), "非法 host 被忽略并记录");
        check(anyContains(r.ignored, "重复动作"), "重复动作被合并并记录");
        check(anyContains(r.warnings, "模块 id 原值"), "id 清洗产生警告");
        check(anyContains(r.warnings, "version"), "版本回退产生警告");

        check(SHA.equals(r.sourceZipSha256), "记录来源 sha256");
        check("test-module".equals(r.sourceZipName), "记录来源名");
        check(r.droppedActionCount == 0, "无截断");

        // 主线已扩展 ro.* 后，含 debug/ro/hosts/authorize 的转换产物也应通过 CapabilityPack。
        CapabilityPack.Result parsed = CapabilityPack.parse(r.json, 34);
        check(parsed.isValid() && parsed.pack != null,
                "转换产物应通过当前 CapabilityPack：" + parsed.errors);
        check(parsed.pack.actions.size() == 10, "CapabilityPack 解析动作数 10，实际 "
                + parsed.pack.actions.size());
    }

    // ---------------------------------------------------------------- 现有 CapabilityPack 校验

    private static void testCapabilityPackCompatibleSample() {
        String moduleProp = "id=debug.sample\nname=调试示例\nversion=1.2.3\n"
                + "description=仅 debug 与 hosts/授权\n";
        String systemProp = "debug.conv.a=on\ndebug.conv.b=42\n";
        String hosts = "10.0.0.1 example.test\n";
        String script = "setprop debug.conv.a on\n"
                + "pm grant com.example.app android.permission.CAMERA\n";
        ModuleSafety.Builder b = new ModuleSafety.Builder("debug-sample");
        b.fromZip(true);
        b.zipSha256(SHA);
        b.moduleProp(moduleProp);
        b.file("module.prop");
        b.text("system.prop", systemProp);
        b.text("system/etc/hosts", hosts);
        b.text("service.sh", script);
        ModuleCapabilityConverter.Result r = ModuleCapabilityConverter.fromSnapshot(b.build());
        check(r.canGenerateExecutablePack && r.json != null, "debug 样例应能生成：" + r.errors);
        CapabilityPack.Result parsed = CapabilityPack.parse(r.json, 34);
        check(parsed.isValid() && parsed.pack != null,
                "转换产物应通过现有 CapabilityPack（debug/hosts/authorize）：" + parsed.errors);
        check(parsed.pack.actions.size() == 4, "应保留 4 个去重动作，实际 " + parsed.pack.actions.size());
        check("debug.sample".equals(parsed.pack.id), "能力包 id 透传");
        check(parsed.pack.isExecutable(), "当前 CapabilityPack 下四种动作均可执行");
    }

    private static void testYamlToCapabilityPack() {
        String yaml = "format: 1\n"
                + "id: yaml.integration\n"
                + "name: YAML 集成\n"
                + "version: 1.0.0\n"
                + "description: YAML 解析结果交给 CapabilityPack\n"
                + "minSdk: 24\n"
                + "maxSdk: 1000\n"
                + "actions:\n"
                + "  - type: prop.set\n"
                + "    key: debug.yaml.marker\n"
                + "    value: \"on\"\n"
                + "  - type: hosts.add\n"
                + "    ip: 10.1.2.3\n"
                + "    host: yaml.example.com\n";
        CapabilityYaml.Result y = CapabilityYaml.toJson(yaml);
        check(y.isValid() && y.json != null, "YAML 应解析成功：" + y.errors);
        CapabilityPack.Result parsed = CapabilityPack.parse(y.json, 34);
        check(parsed.isValid() && parsed.pack != null,
                "YAML 转出的 JSON 应通过现有 CapabilityPack：" + parsed.errors);
        check(parsed.pack.actions.size() == 2, "YAML 动作数");
        check("yaml.integration".equals(parsed.pack.id), "YAML 能力包 id");
    }

    // ---------------------------------------------------------------- 截断/空动作/错误

    private static void testActionLimit() {
        StringBuilder prop = new StringBuilder();
        for (int i = 0; i < 40; i++) prop.append("debug.bulk.k").append(i).append("=v").append(i).append("\n");
        ModuleSafety.Builder b = new ModuleSafety.Builder("bulk");
        b.moduleProp("id=bulk.sample\nname=Bulk\nversion=1.0\n");
        b.file("module.prop");
        b.text("system.prop", prop.toString());
        ModuleCapabilityConverter.Result r = ModuleCapabilityConverter.fromSnapshot(b.build());
        check(r.errors.isEmpty() && r.json != null, "超量动作仍应生成预览包：" + r.errors);
        check(r.actions.size() == 32, "动作截断到 32，实际 " + r.actions.size());
        check(r.droppedActionCount == 8, "丢弃 8 个动作，实际 " + r.droppedActionCount);
        check(r.canGenerateExecutablePack, "截断后仍有可执行动作");
        JSONArray actions = parse(r.json).getJSONArray("actions");
        check(actions.length() == 32, "JSON 动作数 32");
        check(anyContains(r.red, "超过 32"), "截断进红名单");
        check(anyContains(r.warnings, "超过 32"), "截断进警告");
        CapabilityPack.Result parsed = CapabilityPack.parse(r.json, 34);
        check(parsed.isValid(), "32 个 debug 动作应通过 CapabilityPack：" + parsed.errors);
    }

    private static void testEmptyActions() {
        ModuleSafety.Builder b = new ModuleSafety.Builder("empty");
        b.moduleProp("id=empty.sample\nname=Empty\nversion=1.0\n");
        b.file("module.prop");
        b.text("system.prop", "persist.sys.no=1\n");
        b.text("service.sh", "curl http://example.invalid/x\n");
        ModuleCapabilityConverter.Result r = ModuleCapabilityConverter.fromSnapshot(b.build());
        check(r.errors.isEmpty(), "空动作不应是阻塞错误（由主线决定）：" + r.errors);
        check(r.json != null, "空动作仍输出预览 JSON");
        check(!r.canGenerateExecutablePack, "空动作不能生成可执行包");
        JSONArray actions = parse(r.json).getJSONArray("actions");
        check(actions.length() == 0, "空动作列表");
        check(anyContains(r.warnings, "不能生成可执行能力包"), "空动作必须有明确警告");
        check(!r.red.isEmpty(), "未支持内容仍进红名单");
    }

    private static void testMissingId() {
        ModuleSafety.Builder b = new ModuleSafety.Builder("noid");
        b.moduleProp("name=NoId\nversion=1\n");
        b.file("module.prop");
        b.text("system.prop", "debug.x=1\n");
        ModuleCapabilityConverter.Result r = ModuleCapabilityConverter.fromSnapshot(b.build());
        check(r.json == null, "缺少 id 时 json 必须为 null");
        check(!r.canGenerateExecutablePack, "缺少 id 不可执行");
        check(anyContains(r.errors, "缺少 id"), "错误提示缺少 id");
    }

    // ---------------------------------------------------------------- 清洗

    private static void testSanitization() {
        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 100; i++) longName.append('N');
        StringBuilder longDesc = new StringBuilder();
        for (int i = 0; i < 400; i++) longDesc.append('D');
        String prop = "id=ABC\nname=" + longName + "\nversion=1.2.3.4.5\ndescription=" + longDesc + "\n";
        ModuleSafety.Builder b = new ModuleSafety.Builder("sanitize");
        b.moduleProp(prop);
        b.file("module.prop");
        b.text("system.prop", "debug.sanitize.ok=1\n");
        ModuleCapabilityConverter.Result r = ModuleCapabilityConverter.fromSnapshot(b.build());
        check(r.json != null, "清洗样例应生成：" + r.errors);
        check("mod-abc".equals(r.id), "大写 id 清洗为 mod-abc，实际 " + r.id);
        check("ABC".equals(r.originalId), "保留原 id");
        check(r.name.length() == 80, "name 截断到 80，实际 " + r.name.length());
        check(r.version.equals("1"), "5 段版本回退 1");
        check(r.description.length() == 300, "description 截断到 300，实际 " + r.description.length());
        JSONObject root = parse(r.json);
        check(root.getString("name").length() == 80, "JSON name 80");
        check(root.getString("description").length() == 300, "JSON description 300");
        check(anyContains(r.warnings, "模块 id 原值"), "id 清洗警告");
        check(anyContains(r.warnings, "name"), "name 清洗警告");
        check(anyContains(r.warnings, "description"), "description 清洗警告");

        ModuleSafety.Builder b2 = new ModuleSafety.Builder("sanitize2");
        b2.moduleProp("id=...\nname=\nversion=1\n");
        b2.file("module.prop");
        b2.text("system.prop", "debug.sanitize.ok=1\n");
        ModuleCapabilityConverter.Result r2 = ModuleCapabilityConverter.fromSnapshot(b2.build());
        check("mod-module".equals(r2.id), "无法清洗的 id 回退 mod-module，实际 " + r2.id);
        check("mod-module".equals(r2.name), "空 name 回退到 id");
        check(r2.json != null && r2.canGenerateExecutablePack, "回退后仍可生成");

        ModuleSafety.Builder b3 = new ModuleSafety.Builder("valid");
        b3.moduleProp("id=valid.id\nname=Valid\nversion=1.2.3.4\n");
        b3.file("module.prop");
        b3.text("system.prop", "debug.valid.ok=1\n");
        ModuleCapabilityConverter.Result r3 = ModuleCapabilityConverter.fromSnapshot(b3.build());
        check("valid.id".equals(r3.id) && "1.2.3.4".equals(r3.version), "合法 id/4 段版本保持");
        check(!anyContains(r3.warnings, "模块 id 原值"), "合法 id 不产生清洗警告");
    }

    // ---------------------------------------------------------------- 真实 ZIP（只读）

    private static void testZipConversion() throws Exception {
        File zip = File.createTempFile("cap-convert-", ".zip");
        try {
            ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zip));
            try {
                putText(zos, "module.prop", "id=zip.sample\nname=ZIP 示例\nversion=2.0\n"
                        + "description=ZIP 只读转换\n");
                putText(zos, "system.prop", "debug.zip.one=on\nro.debuggable=0\n");
                putText(zos, "system/etc/hosts", "1.2.3.4 ZipHost.Example\nnot-an-ip bad.example\n");
                putText(zos, "service.sh", "setprop debug.zip.two 2\n"
                        + "curl -s http://example.invalid/ZIP_SCRIPT_SECRET_777\n");
                putText(zos, "post-fs-data.sh", "setprop debug.zip.boot 1\n");
                putBytes(zos, "system/bin/tool", new byte[]{0, 1, 2, 3, 4, 5, 6, 7});
            } finally {
                zos.close();
            }
            ModuleCapabilityConverter.Result r = ModuleCapabilityConverter.convert(zip);
            check(r.errors.isEmpty(), "ZIP 转换不应有阻塞错误：" + r.errors);
            check(r.json != null && r.canGenerateExecutablePack, "ZIP 应生成可执行能力包");
            check(zip.getName().equals(r.sourceZipName), "记录来源 ZIP 文件名");
            check(r.sourceZipSha256.matches("[0-9a-f]{64}"), "记录来源 ZIP sha256，实际 " + r.sourceZipSha256);
            JSONArray actions = parse(r.json).getJSONArray("actions");
            check(actions.length() == 5, "ZIP 动作数应为 5（2 属性+hosts+2 脚本属性），实际 " + actions.length());
            check(hasAction(actions, "prop.set", "key", "debug.zip.one", "value", "on"), "ZIP system.prop");
            check(hasAction(actions, "prop.set", "key", "ro.debuggable", "value", "0"), "ZIP ro 属性");
            check(hasAction(actions, "prop.set", "key", "debug.zip.two", "value", "2"), "ZIP service.sh");
            check(hasAction(actions, "prop.set", "key", "debug.zip.boot", "value", "1"), "ZIP post-fs-data.sh");
            check(hasAction(actions, "hosts.add", "ip", "1.2.3.4", "host", "ziphost.example"),
                    "ZIP hosts 读取（readZip 不含 hosts 文本时的固定路径回退）");
            check(!r.json.contains("ZIP_SCRIPT_SECRET_777") && !r.json.contains("curl"),
                    "ZIP 脚本内容不得进入 JSON");
            check(anyContains(r.red, "curl"), "ZIP 可疑行为进红名单");
            check(anyContains(r.ignored, "system/bin/tool"), "非支持文件被忽略并记录");
            check(!r.json.contains("system/bin/tool"), "非支持文件不进 JSON");
        } finally {
            if (zip.exists()) zip.delete();
        }
    }

    private static void testNullInput() {
        ModuleCapabilityConverter.Result r = ModuleCapabilityConverter.convert((File) null);
        check(r.json == null && !r.errors.isEmpty(), "空文件参数应报错");
        ModuleCapabilityConverter.Result r2 = ModuleCapabilityConverter.fromSnapshot(null);
        check(r2.json == null && !r2.errors.isEmpty(), "空快照应报错");
        File notZip = null;
        try {
            notZip = File.createTempFile("cap-convert-notzip-", ".zip");
            OutputStream out = new FileOutputStream(notZip);
            try {
                out.write("this is not a zip".getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
            ModuleCapabilityConverter.Result r3 = ModuleCapabilityConverter.convert(notZip);
            check(r3.json == null && !r3.errors.isEmpty(), "非 ZIP 文件应报错且不崩溃");
        } catch (Exception e) {
            throw new AssertionError("非 ZIP 测试异常：" + e);
        } finally {
            if (notZip != null && notZip.exists()) notZip.delete();
        }
    }

    // ---------------------------------------------------------------- helpers

    private static void putText(ZipOutputStream zos, String name, String text) throws Exception {
        putBytes(zos, name, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void putBytes(ZipOutputStream zos, String name, byte[] bytes) throws Exception {
        ZipEntry entry = new ZipEntry(name);
        zos.putNextEntry(entry);
        zos.write(bytes);
        zos.closeEntry();
    }

    private static boolean hasAction(JSONArray actions, String type, String k1, String v1,
                                     String k2, String v2) {
        for (int i = 0; i < actions.length(); i++) {
            JSONObject a = actions.optJSONObject(i);
            if (a == null) continue;
            if (type.equals(a.optString("type")) && v1.equals(a.optString(k1))
                    && v2.equals(a.optString(k2))) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyContains(List<String> list, String needle) {
        if (list == null) return false;
        for (String s : list) {
            if (s != null && s.contains(needle)) return true;
        }
        return false;
    }

    private static JSONObject parse(String json) {
        try {
            return new JSONObject(json);
        } catch (Throwable t) {
            throw new AssertionError("生成的 JSON 无法解析：" + t.getMessage());
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("失败：" + message);
        passed++;
    }
}
