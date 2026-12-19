package com.dsh.perf.root;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** CapabilityPack 的纯 main 测试；不执行任何外部命令。 */
public final class CapabilityPackTest {
    private static final int SDK = 34;
    private static final String TEMPLATE_DIR = "assets/capability/templates/";
    private static int passed = 0;

    private CapabilityPackTest() {}

    public static void main(String[] args) {
        testTemplates();
        testFiveActionsAndMappings();
        testWarningsAndExecutability();
        testValidBoundaries();
        testRootShape();
        testRootFields();
        testRootTypes();
        testActionStructure();
        testInvalidProp();
        testInvalidScheduler();
        testInvalidHosts();
        testInvalidMount();
        testInvalidAuthorize();
        testDuplicates();
        testInjection();
        testErrorLimit();
        testFileSizeLimit();
        testFingerprints();
        testYamlAcceptedAndRejected();
        System.out.println("通过项数：" + passed);
    }

    // ---------------------------------------------------------------- YAML 接入

    private static void testYamlAcceptedAndRejected() {
        String yaml = "---\nformat: 1\nid: local.yaml.pack\nname: YAML Pack\nversion: 1.0.0\n"
                + "actions:\n  - type: prop.set\n    key: debug.dsh.capability.marker\n    value: on\n";
        CapabilityPack.Result r = CapabilityPack.parse(yaml, SDK);
        check(r.isValid() && r.pack != null, "合法 YAML 应转换为 JSON 后通过同一套校验：" + r.errors);
        check("local.yaml.pack".equals(r.pack.id), "YAML id 丢失");
        check("YAML Pack".equals(r.pack.name), "YAML name 丢失");
        check(r.pack.actions.size() == 1
                && "debug.dsh.capability.marker".equals(r.pack.actions.get(0).target)
                && "on".equals(r.pack.actions.get(0).value), "YAML 动作字段丢失");
        check(r.pack.sha256.equals(sha256Hex(yaml)), "YAML 包的 sha256 仍按原始输入计算");
        check(r.warnings.isEmpty(), "合法 YAML 不应产生警告");

        // 转换后仍走 JSON 严格校验：未知字段、白名单、值校验一样生效。
        String unknown = "format: 1\nid: local.yaml.pack\nname: YAML Pack\nversion: 1.0.0\n"
                + "unknown: x\nactions:\n  - type: prop.set\n    key: debug.a\n    value: on\n";
        CapabilityPack.Result u = CapabilityPack.parse(unknown, SDK);
        check(!u.isValid() && hasError(u, "未知根字段"), "YAML 未知根字段仍应拒绝");
        String badRo = "format: 1\nid: local.yaml.pack\nname: YAML Pack\nversion: 1.0.0\n"
                + "actions:\n  - type: prop.set\n    key: ro.debuggable\n    value: yes\n";
        CapabilityPack.Result b = CapabilityPack.parse(badRo, SDK);
        check(!b.isValid() && hasError(b, "只读属性"), "YAML 中非法只读属性值仍应拒绝");
        String evil = "format: 1\nid: local.yaml.pack\nname: YAML Pack\nversion: 1.0.0\n"
                + "actions:\n  - type: shell.exec\n    cmd: id\n";
        check(!CapabilityPack.parse(evil, SDK).isValid(), "YAML 不支持的动作类型仍应拒绝");

        // 坏 YAML：返回 CapabilityYaml 的错误（最多 20 条），不生成能力包。
        String brokenYaml = "format: 1\nactions: [\n";
        CapabilityPack.Result broken = CapabilityPack.parse(brokenYaml, SDK);
        check(!broken.isValid() && broken.pack == null, "坏 YAML 应失败");
        check(!broken.errors.isEmpty() && broken.errors.size() <= 20, "YAML 错误应复制且不超过 20 条");
        String singleLineYaml = "id: local.yaml.pack\nactions:\n  - type: prop.set\n";
        CapabilityPack.Result r2 = CapabilityPack.parse(singleLineYaml, SDK);
        check(!r2.isValid(), "字段不完整的单行 YAML 仍应拒绝");

        // 非法 JSON 仍走原提示，不被误报成 YAML。
        CapabilityPack.Result bad = CapabilityPack.parse("{not json", SDK);
        check(!bad.isValid() && hasError(bad, "JSON 解析失败"),
                "非法 JSON 保留原错误");
        CapabilityPack.Result trailing = CapabilityPack.parse(
                base().toString() + " extra", SDK);
        check(!trailing.isValid() && hasError(trailing, "末尾有多余内容"),
                "JSON 末尾多余内容仍给出原错误");
    }

    // ---------------------------------------------------------------- 模板

    private static void testTemplates() {
        String debugJson = readTemplate("debug-marker.json");
        CapabilityPack.Result debug = CapabilityPack.parse(debugJson, SDK);
        check(debug.isValid() && debug.pack != null, "debug 模板应有效");
        check(debug.pack.format == 1, "debug 模板 format");
        check("local.debug.marker".equals(debug.pack.id), "debug 模板 id");
        check("调试标记示例".equals(debug.pack.name), "debug 模板 name");
        check("1.0.0".equals(debug.pack.version), "debug 模板 version");
        check(debug.pack.minSdk == 24, "debug 模板 minSdk");
        check(debug.pack.maxSdk == 1000, "debug 模板 maxSdk");
        check(debug.pack.sha256.matches("[0-9a-f]{64}"), "debug 模板 sha256 为 64 位 hex");
        check(debug.pack.sha256.equals(sha256Hex(debugJson)), "debug 模板 sha256 匹配原文");
        check(debug.pack.actions.size() == 1, "debug 模板动作数");
        CapabilityPack.Action debugAction = debug.pack.actions.get(0);
        check("prop.set".equals(debugAction.type), "debug 模板动作类型");
        check("debug.dsh.capability.marker".equals(debugAction.target), "debug 模板属性键");
        check("on".equals(debugAction.value), "debug 模板属性值");
        check("".equals(debugAction.extra), "debug 模板 extra");
        check(debugAction.executable(), "debug 模板动作可执行");
        check(debug.pack.isExecutable(), "debug 模板 isExecutable");
        check(debug.pack.executableCount() == 1, "debug 模板 executableCount");
        check(debug.warnings.isEmpty(), "debug 模板无警告");

        String cpuJson = readTemplate("cpu-governor.json");
        CapabilityPack.Result cpu = CapabilityPack.parse(cpuJson, SDK);
        check(cpu.isValid() && cpu.pack != null, "cpu 模板应有效");
        check("local.cpu.governor".equals(cpu.pack.id), "cpu 模板 id");
        check("CPU0 调速器示例".equals(cpu.pack.name), "cpu 模板 name");
        check(cpu.pack.description.contains("节点"), "cpu 模板说明需提到节点");
        check(cpu.pack.description.contains("回滚"), "cpu 模板说明需提到失败回滚");
        check(cpu.pack.actions.size() == 1, "cpu 模板动作数");
        CapabilityPack.Action cpuAction = cpu.pack.actions.get(0);
        check("scheduler.set".equals(cpuAction.type), "cpu 模板动作类型");
        check("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor"
                .equals(cpuAction.target), "cpu 模板调度 path");
        check("schedutil".equals(cpuAction.value), "cpu 模板调度值");
        check("".equals(cpuAction.extra), "cpu 模板 extra");
        check(cpuAction.executable(), "cpu 模板动作可执行");
        check(cpu.pack.isExecutable(), "cpu 模板 isExecutable");
        check(cpu.pack.executableCount() == 1, "cpu 模板 executableCount");
        check(cpu.warnings.isEmpty(), "cpu 模板无警告");

        String hostsJson = readTemplate("hosts-audit.json");
        CapabilityPack.Result hosts = CapabilityPack.parse(hostsJson, SDK);
        check(hosts.isValid() && hosts.pack != null, "hosts 模板应有效");
        check("local.hosts.audit".equals(hosts.pack.id), "hosts 模板 id");
        check("hosts 挂载示例".equals(hosts.pack.name), "hosts 模板 name");
        check(hosts.pack.description.contains("hosts"), "hosts 模板说明需提到 hosts");
        check(hosts.pack.description.contains("mount --bind"), "hosts 模板说明需注明真实挂载");
        check(hosts.pack.description.contains("回滚"), "hosts 模板说明需注明回滚");
        check(hosts.pack.description.contains("本次开机"), "hosts 模板说明需注明仅本次开机有效");
        check(hosts.pack.actions.size() == 1, "hosts 模板动作数");
        CapabilityPack.Action hostsAction = hosts.pack.actions.get(0);
        check("hosts.add".equals(hostsAction.type), "hosts 模板动作类型");
        check("127.0.0.1".equals(hostsAction.target), "hosts 模板 target=ip");
        check("ads.example.com".equals(hostsAction.value), "hosts 模板 value=host");
        check("".equals(hostsAction.extra), "hosts 模板 extra");
        check(hostsAction.executable(), "hosts 模板动作可执行");
        check(hosts.pack.isExecutable(), "hosts 模板 isExecutable=true");
        check(hosts.pack.executableCount() == 1, "hosts 模板 executableCount=1");
        check(hosts.warnings.isEmpty(), "hosts 模板无警告");
    }

    // ---------------------------------------------------------- 五种动作与映射

    private static void testFiveActionsAndMappings() {
        String mountSource = "/data/adb/capability/local.test.pack/etc/hosts.seed";
        JSONArray actions = actions(
                prop("debug.test.alpha", "value_1"),
                sched("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor", "schedutil"),
                hostsAction("127.0.0.1", "example.com"),
                mountAction(mountSource, "/system/etc/hosts"),
                authAction("com.example.app", "android.permission.WRITE_SECURE_SETTINGS"));
        CapabilityPack.Result r = valid("五种合法动作", root(actions));
        check(r.pack.actions.size() == 5, "五种动作数量");

        CapabilityPack.Action prop = r.pack.actions.get(0);
        check("prop.set".equals(prop.type), "prop 类型");
        check("debug.test.alpha".equals(prop.target), "prop target=key");
        check("value_1".equals(prop.value), "prop value");
        check("".equals(prop.extra), "prop extra");
        check(prop.executable(), "prop executable");

        CapabilityPack.Action scheduler = r.pack.actions.get(1);
        check("scheduler.set".equals(scheduler.type), "scheduler 类型");
        check("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor"
                .equals(scheduler.target), "scheduler target=path");
        check("schedutil".equals(scheduler.value), "scheduler value");
        check("".equals(scheduler.extra), "scheduler extra");
        check(scheduler.executable(), "scheduler executable");

        CapabilityPack.Action hosts = r.pack.actions.get(2);
        check("hosts.add".equals(hosts.type), "hosts 类型");
        check("127.0.0.1".equals(hosts.target), "hosts target=ip");
        check("example.com".equals(hosts.value), "hosts value=host");
        check("".equals(hosts.extra), "hosts extra");
        check(hosts.executable(), "hosts executable=true");

        CapabilityPack.Action mount = r.pack.actions.get(3);
        check("mount.bind".equals(mount.type), "mount 类型");
        check("/system/etc/hosts".equals(mount.target), "mount target");
        check("".equals(mount.value), "mount value 为空");
        check(mountSource.equals(mount.extra), "mount extra=source");
        check(mount.executable(), "mount executable=true");

        CapabilityPack.Action auth = r.pack.actions.get(4);
        check("authorize.package".equals(auth.type), "authorize 类型");
        check("com.example.app".equals(auth.target), "authorize target=package");
        check("android.permission.WRITE_SECURE_SETTINGS".equals(auth.value),
                "authorize value=permission");
        check("".equals(auth.extra), "authorize extra");
        check(auth.executable(), "authorize executable=true");

        check("属性 debug.test.alpha = value_1".equals(prop.display()), "prop 中文 display");
        check(("CPU 节点 /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor = schedutil")
                .equals(scheduler.display()), "scheduler 中文 display");
        check("hosts 127.0.0.1 → example.com".equals(hosts.display()), "hosts 中文 display");
        check(("绑定路径 " + mountSource + " → /system/etc/hosts")
                .equals(mount.display()), "mount 中文 display");
        check(("授权包 com.example.app → android.permission.WRITE_SECURE_SETTINGS")
                .equals(auth.display()), "authorize 中文 display");
        for (int i = 0; i < r.pack.actions.size(); i++) {
            String display = r.pack.actions.get(i).display();
            check(!display.contains("setprop") && !display.contains("echo ")
                    && !display.contains(";"), "display 不拼接 shell 命令");
        }

        check(r.pack.isExecutable(), "五种动作全部可执行");
        check(r.pack.executableCount() == 5, "五种动作 executableCount=5");
        check(r.warnings.isEmpty(), "五种动作无警告");

        Set<String> fingerprints = new HashSet<String>();
        for (int i = 0; i < r.pack.actions.size(); i++) {
            CapabilityPack.Action a = r.pack.actions.get(i);
            check(a.fingerprint() != null && a.fingerprint().startsWith(a.type + "|"),
                    "fingerprint 以 type 开头");
            fingerprints.add(a.fingerprint());
        }
        check(fingerprints.size() == 5, "五种合法动作的 fingerprint 互不相同");
    }

    private static void testWarningsAndExecutability() {
        CapabilityPack.Result propOnly = valid("仅 prop", root(actions(prop("debug.a", "1"))));
        check(propOnly.warnings.isEmpty(), "仅 prop 无警告");
        check(propOnly.pack.isExecutable(), "仅 prop isExecutable");
        check(propOnly.pack.executableCount() == 1, "仅 prop executableCount=1");

        CapabilityPack.Result schedulerOnly = valid("仅 scheduler", root(actions(
                sched("/sys/devices/system/cpu/cpu0/cpufreq/scaling_max_freq", "1800000"))));
        check(schedulerOnly.warnings.isEmpty(), "仅 scheduler 无警告");
        check(schedulerOnly.pack.isExecutable(), "仅 scheduler isExecutable");
        check(schedulerOnly.pack.executableCount() == 1, "仅 scheduler executableCount=1");

        CapabilityPack.Result hostsOnly = valid("仅 hosts", root(actions(
                hostsAction("127.0.0.1", "example.com"))));
        check(hostsOnly.warnings.isEmpty(), "仅 hosts 无警告");
        check(hostsOnly.pack.isExecutable(), "仅 hosts 可执行");
        check(hostsOnly.pack.executableCount() == 1, "仅 hosts executableCount=1");

        CapabilityPack.Result mountOnly = valid("仅 mount", root(actions(
                mountAction("/data/adb/capability/local.test.pack/h",
                        "/system/etc/hosts"))));
        check(mountOnly.warnings.isEmpty(), "仅 mount 无警告");
        check(mountOnly.pack.isExecutable(), "仅 mount 可执行");

        CapabilityPack.Result authOnly = valid("仅 authorize", root(actions(
                authAction("com.example.app", "android.permission.AB"))));
        check(authOnly.warnings.isEmpty(), "仅 authorize 无警告");
        check(authOnly.pack.isExecutable(), "仅 authorize 可执行");

        CapabilityPack.Result mixed = valid("prop + 三种系统级动作", root(actions(
                prop("debug.a", "1"),
                hostsAction("127.0.0.1", "example.com"),
                mountAction("/data/adb/capability/local.test.pack/h", "/system/etc/hosts"),
                authAction("com.example.app", "android.permission.AB"))));
        check(mixed.warnings.isEmpty(), "混合包无警告");
        check(mixed.pack.isExecutable(), "混合包可执行");
        check(mixed.pack.executableCount() == 4, "混合包 executableCount=4");

        CapabilityPack.Result bad = invalid("重复 hosts 的失败包",
                root(actions(hostsAction("127.0.0.1", "example.com"),
                        hostsAction("127.0.0.1", "example.com"))));
        check(bad.warnings.isEmpty(), "失败结果不输出警告");
    }

    // ---------------------------------------------------------------- 合法边界

    private static void testValidBoundaries() {
        JSONObject name80 = base();
        name80.put("name", repeat('测', 80));
        valid("name 80 个字符", name80);
        JSONObject desc300 = base();
        desc300.put("description", repeat('描', 300));
        valid("description 300 个字符", desc300);
        JSONObject id64 = base();
        id64.put("id", "a" + repeat('b', 63));
        valid("id 64 位", id64);
        JSONObject version4 = base();
        version4.put("version", "1.2.3.4");
        valid("version 四段", version4);
        JSONObject version0 = base();
        version0.put("version", "0");
        valid("version 单段 0", version0);

        JSONObject sdkRange = base();
        sdkRange.put("minSdk", 1);
        sdkRange.put("maxSdk", 1000);
        validAt("minSdk=1 且 sdk=1", sdkRange, 1);
        validAt("maxSdk=1000 且 sdk=1000", sdkRange, 1000);

        String key86 = "debug.a" + repeat('b', 79);
        valid("prop key 86 字符", root(actions(prop(key86, "on"))));
        valid("prop key 下划线和连字符", root(actions(prop("debug._a-b_c.d", "on"))));
        valid("prop value 96 字符", root(actions(prop("debug.a", repeat('v', 96)))));
        valid("prop value 空字符串", root(actions(prop("debug.a", ""))));
        valid("prop value 字符集边界", root(actions(
                prop("debug.a", "A-Za-z0-9_.,:@/+="))));

        valid("CPU0 调速器", root(actions(
                sched("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor", "schedutil"))));
        valid("CPU9 最小频率", root(actions(
                sched("/sys/devices/system/cpu/cpu9/cpufreq/scaling_min_freq", "0"))));
        valid("CPU10 最大频率 12 位", root(actions(
                sched("/sys/devices/system/cpu/cpu10/cpufreq/scaling_max_freq",
                        "999999999999"))));
        valid("CPU31 调速器", root(actions(
                sched("/sys/devices/system/cpu/cpu31/cpufreq/scaling_governor",
                        "performance"))));
        valid("GPU max_pwrlevel", root(actions(
                sched("/sys/class/kgsl/kgsl-3d0/max_pwrlevel", "99"))));
        valid("GPU min_pwrlevel", root(actions(
                sched("/sys/class/kgsl/kgsl-3d0/min_pwrlevel", "0"))));

        String[] validIps = {"0.0.0.0", "1.2.3.4", "127.0.0.1", "192.168.1.254",
                "255.255.255.255"};
        for (int i = 0; i < validIps.length; i++) {
            valid("合法 IPv4 " + validIps[i], root(actions(
                    hostsAction(validIps[i], "example.com"))));
        }
        String[] validHosts = {"example.com", "a.b", "a-b.example.com",
                "a.b.c.d", "xn--test.example.com", "0.0"};
        for (int i = 0; i < validHosts.length; i++) {
            valid("合法 host " + validHosts[i], root(actions(
                    hostsAction("127.0.0.1", validHosts[i]))));
        }
        valid("host 单字符 label", root(actions(hostsAction("127.0.0.1", "a.b"))));
        valid("host 63 字符 label", root(actions(
                hostsAction("127.0.0.1", repeat('a', 63) + ".com"))));
        String host253 = repeat('a', 63) + "." + repeat('b', 63) + "."
                + repeat('c', 63) + "." + repeat('d', 61);
        check(host253.length() == 253, "构造 host 253 字符");
        valid("host 总长 253", root(actions(hostsAction("127.0.0.1", host253))));

        valid("mount 嵌套路径", root(actions(mountAction(
                "/data/adb/capability/local.test.pack/etc/hosts.seed",
                "/system/etc/hosts"))));
        valid("mount source 允许字符", root(actions(mountAction(
                "/data/adb/capability/local.test.pack/a-b_c.d/e",
                "/system/etc/hosts"))));

        String pkg127 = "a." + repeat('b', 125);
        check(pkg127.length() == 127, "构造 127 字符包名");
        valid("authorize package 127 位", root(actions(
                authAction(pkg127, "android.permission.AB"))));
        valid("authorize package 下划线", root(actions(
                authAction("com.example_1.App2", "android.permission.WRITE_SECURE_SETTINGS"))));
        String perm80 = "android.permission.A" + repeat('B', 79);
        valid("authorize permission 80 位", root(actions(
                authAction("com.example.app", perm80))));
        valid("authorize permission 两位", root(actions(
                authAction("com.example.app", "android.permission.AB"))));
    }

    // ------------------------------------------------------------ 顶层与 JSON 形态

    private static void testRootShape() {
        rawInvalid("null 输入", null);
        rawInvalid("空字符串", "");
        rawInvalid("顶层数组", "[]");
        rawInvalid("顶层字符串", "\"x\"");
        rawInvalid("顶层数字", "1");
        rawInvalid("顶层布尔", "true");
        rawInvalid("顶层 null", "null");
        rawInvalid("空对象", "{}");
        rawInvalid("截断 JSON", "{\"format\":1,");
        rawInvalidWith("顶层数组错误文案", "[1,2]", "顶层必须是 JSON 对象");
        rawInvalidWith("JSON 解析错误文案", "{\"format\":1,", "JSON 解析失败");
        rawInvalidWith("缺少必填字段", "{}", "缺少必填字段");
        rawInvalidWith("JSON 末尾多余内容", base().toString() + " extra", "末尾有多余内容");
        rawInvalid("超大且非 JSON 的字符串", repeat('x', 70000));
    }

    // ------------------------------------------------------------ 根字段合法性

    private static void testRootFields() {
        JSONObject unknown = base();
        unknown.put("unknown", "x");
        invalidWith("未知根字段", unknown, "未知根字段");

        JSONObject shaField = base();
        shaField.put("sha256", repeat('a', 64));
        invalidWith("sha256 是输出字段，不是输入字段", shaField, "未知根字段");

        String[] required = {"format", "id", "name", "version", "actions"};
        for (int i = 0; i < required.length; i++) {
            JSONObject o = base();
            o.remove(required[i]);
            invalidWith("缺少必填字段 " + required[i], o,
                    "缺少必填字段：" + required[i]);
        }

        Object[] badFormats = {2, 0, -1, "1", Boolean.TRUE, JSONObject.NULL};
        for (int i = 0; i < badFormats.length; i++) {
            JSONObject o = base();
            o.put("format", badFormats[i]);
            invalidWith("非法 format " + badFormats[i], o, "format");
        }
        rawInvalidWith("format 小数 1.0",
                "{\"format\":1.0,\"id\":\"local.test.pack\",\"name\":\"测试\","
                        + "\"version\":\"1.0.0\",\"actions\":[]}",
                "format 必须是整数");

        String[] badIds = {"Local.Test", "ab", "1abc", "abc def", "abc;def",
                "a".concat(repeat('b', 64)), "abc\n", "abc\t"};
        for (int i = 0; i < badIds.length; i++) {
            JSONObject o = base();
            o.put("id", badIds[i]);
            invalidWith("非法 id " + i, o, "id");
        }

        String[] badVersions = {"1.", ".1", "v1", "1..0", "1.0.0.0.0",
                "1.0 ", "1.0\n", "1.0\t"};
        for (int i = 0; i < badVersions.length; i++) {
            JSONObject o = base();
            o.put("version", badVersions[i]);
            invalidWith("非法 version " + i, o, "version");
        }

        JSONObject emptyName = base();
        emptyName.put("name", "");
        invalidWith("空 name", emptyName, "name");

        JSONObject longName = base();
        longName.put("name", repeat('测', 81));
        invalidWith("name 81 字符", longName, "name");

        JSONObject newlineName = base();
        newlineName.put("name", "测\n试");
        invalidWith("name 含换行", newlineName, "name");

        JSONObject tabName = base();
        tabName.put("name", "测\t试");
        invalidWith("name 含 tab", tabName, "name");

        JSONObject desc301 = base();
        desc301.put("description", repeat('描', 301));
        invalidWith("description 301 字符", desc301, "description");

        JSONObject descTab = base();
        descTab.put("description", "说\t明");
        invalidWith("description 含 tab", descTab, "description");

        JSONObject descLineSep = base();
        descLineSep.put("description", "说\u2028明");
        invalidWith("description 含 Unicode 行分隔符", descLineSep, "description");

        int[] badSdk = {0, 1001, -1};
        for (int i = 0; i < badSdk.length; i++) {
            JSONObject min = base();
            min.put("minSdk", badSdk[i]);
            invalidWith("minSdk 越界 " + badSdk[i], min, "minSdk");
            JSONObject max = base();
            max.put("maxSdk", badSdk[i]);
            invalidWith("maxSdk 越界 " + badSdk[i], max, "maxSdk");
        }

        JSONObject reversed = base();
        reversed.put("minSdk", 36);
        reversed.put("maxSdk", 31);
        invalidWith("minSdk 大于 maxSdk", reversed, "不能大于");

        JSONObject range = base();
        range.put("minSdk", 31);
        range.put("maxSdk", 36);
        invalidWithAt("deviceSdk 30 不在范围", range, 30,
                "需要 Android SDK 31..36，当前 30");
        invalidWithAt("deviceSdk 37 不在范围", range, 37,
                "需要 Android SDK 31..36，当前 37");
        validAt("deviceSdk 下界 31", range, 31);
        validAt("deviceSdk 上界 36", range, 36);

        invalidWithAt("默认范围 deviceSdk 23", base(), 23,
                "需要 Android SDK 24..1000，当前 23");
        invalidWithAt("默认范围 deviceSdk 1001", base(), 1001,
                "需要 Android SDK 24..1000，当前 1001");
        validAt("默认范围 deviceSdk 24", base(), 24);
        validAt("默认范围 deviceSdk 1000", base(), 1000);
    }

    // ------------------------------------------------------------ 类型与嵌套结构

    private static void testRootTypes() {
        JSONObject idArray = base();
        idArray.put("id", new JSONArray());
        invalidWith("id 为数组", idArray, "id 必须是字符串");

        JSONObject nameNumber = base();
        nameNumber.put("name", 123);
        invalidWith("name 为数字", nameNumber, "name 必须是字符串");

        JSONObject versionObject = base();
        versionObject.put("version", new JSONObject());
        invalidWith("version 为对象", versionObject, "version 必须是字符串");

        JSONObject descObject = base();
        descObject.put("description", new JSONObject().put("a", "b"));
        invalidWith("description 为对象", descObject, "description 必须是字符串");

        JSONObject minString = base();
        minString.put("minSdk", "24");
        invalidWith("minSdk 为字符串", minString, "minSdk 必须是整数");

        JSONObject maxDecimal = base();
        maxDecimal.put("maxSdk", 24.5);
        invalidWith("maxSdk 为小数", maxDecimal, "maxSdk 必须是整数");

        JSONObject actionsObject = base();
        actionsObject.put("actions", new JSONObject());
        invalidWith("actions 为对象", actionsObject, "actions 必须是数组");

        JSONObject nameNull = base();
        nameNull.put("name", JSONObject.NULL);
        invalidWith("name 为 null", nameNull, "name 必须是字符串");

        JSONObject propKeyArray = root(actions(prop("debug.a", "1")));
        ((JSONObject) propKeyArray.getJSONArray("actions").get(0))
                .put("key", new JSONArray().put("debug.b"));
        invalidWith("prop key 为嵌套数组", propKeyArray, "key 必须是字符串");

        JSONObject propValueObject = root(actions(prop("debug.a", "1")));
        ((JSONObject) propValueObject.getJSONArray("actions").get(0))
                .put("value", new JSONObject().put("x", "y"));
        invalidWith("prop value 为嵌套对象", propValueObject, "value 必须是字符串");

        JSONObject propValueNumber = root(actions(prop("debug.a", "1")));
        ((JSONObject) propValueNumber.getJSONArray("actions").get(0))
                .put("value", 1);
        invalidWith("prop value 为数字", propValueNumber, "value 必须是字符串");

        JSONObject schedulerPathObject = root(actions(sched(
                "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor", "schedutil")));
        ((JSONObject) schedulerPathObject.getJSONArray("actions").get(0))
                .put("path", new JSONObject());
        invalidWith("scheduler path 为对象", schedulerPathObject, "path 必须是字符串");

        JSONObject schedulerValueBoolean = root(actions(sched(
                "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor", "schedutil")));
        ((JSONObject) schedulerValueBoolean.getJSONArray("actions").get(0))
                .put("value", Boolean.TRUE);
        invalidWith("scheduler value 为布尔", schedulerValueBoolean,
                "value 必须是字符串");

        JSONObject hostsIpArray = root(actions(hostsAction("127.0.0.1", "example.com")));
        ((JSONObject) hostsIpArray.getJSONArray("actions").get(0))
                .put("ip", new JSONArray());
        invalidWith("hosts ip 为数组", hostsIpArray, "ip 必须是字符串");

        JSONObject hostsHostObject = root(actions(hostsAction("127.0.0.1", "example.com")));
        ((JSONObject) hostsHostObject.getJSONArray("actions").get(0))
                .put("host", new JSONObject());
        invalidWith("hosts host 为对象", hostsHostObject, "host 必须是字符串");

        JSONObject mountSourceNumber = root(actions(mountAction(
                "/data/adb/capability/local.test.pack/h", "/system/etc/hosts")));
        ((JSONObject) mountSourceNumber.getJSONArray("actions").get(0))
                .put("source", 12);
        invalidWith("mount source 为数字", mountSourceNumber, "source 必须是字符串");

        JSONObject authPackageArray = root(actions(
                authAction("com.example.app", "android.permission.AB")));
        ((JSONObject) authPackageArray.getJSONArray("actions").get(0))
                .put("package", new JSONArray());
        invalidWith("authorize package 为数组", authPackageArray,
                "package 必须是字符串");

        JSONObject authPermissionObject = root(actions(
                authAction("com.example.app", "android.permission.AB")));
        ((JSONObject) authPermissionObject.getJSONArray("actions").get(0))
                .put("permission", new JSONObject());
        invalidWith("authorize permission 为对象", authPermissionObject,
                "permission 必须是字符串");
    }

    private static void testActionStructure() {
        JSONObject empty = root(new JSONArray());
        invalidWith("actions 为空", empty, "至少需要 1 个动作");

        JSONArray many = new JSONArray();
        for (int i = 0; i < 33; i++) {
            many.put(prop("debug.test.key" + i, "v" + i));
        }
        invalidWith("actions 超过 32", root(many), "最多允许 32 个动作");

        invalidWith("action 不是对象", root(new JSONArray().put("x")), "必须是对象");
        invalidWith("action 是数组", root(new JSONArray().put(new JSONArray())),
                "必须是对象");

        JSONObject noType = prop("debug.a", "1");
        noType.remove("type");
        invalidWith("action 缺少 type", root(actions(noType)), "缺少字段 type");

        JSONObject typeNumber = prop("debug.a", "1");
        typeNumber.put("type", 1);
        invalidWith("action type 不是字符串", root(actions(typeNumber)),
                "type 必须是字符串");

        String[] badTypes = {"shell.run", "PROP.SET", "", "hosts.add "};
        for (int i = 0; i < badTypes.length; i++) {
            JSONObject o = prop("debug.a", "1");
            o.put("type", badTypes[i]);
            invalidWith("未知动作类型 " + i, root(actions(o)), "不支持的动作类型");
        }

        JSONObject propNoKey = prop("debug.a", "1");
        propNoKey.remove("key");
        invalidWith("prop 缺少 key", root(actions(propNoKey)), "缺少字段 key");

        JSONObject propNoValue = prop("debug.a", "1");
        propNoValue.remove("value");
        invalidWith("prop 缺少 value", root(actions(propNoValue)), "缺少字段 value");

        JSONObject schedulerNoPath = sched(
                "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor", "schedutil");
        schedulerNoPath.remove("path");
        invalidWith("scheduler 缺少 path", root(actions(schedulerNoPath)),
                "缺少字段 path");

        JSONObject hostsNoHost = hostsAction("127.0.0.1", "example.com");
        hostsNoHost.remove("host");
        invalidWith("hosts 缺少 host", root(actions(hostsNoHost)), "缺少字段 host");

        JSONObject mountNoSource = mountAction(
                "/data/adb/capability/local.test.pack/h", "/system/etc/hosts");
        mountNoSource.remove("source");
        invalidWith("mount 缺少 source", root(actions(mountNoSource)),
                "缺少字段 source");

        JSONObject authNoPermission = authAction("com.example.app", "android.permission.AB");
        authNoPermission.remove("permission");
        invalidWith("authorize 缺少 permission", root(actions(authNoPermission)),
                "缺少字段 permission");

        JSONObject propExtra = prop("debug.a", "1");
        propExtra.put("extra", "x");
        invalidWith("prop 未知字段 extra", root(actions(propExtra)), "未知字段");

        JSONObject schedulerIp = sched(
                "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor", "schedutil");
        schedulerIp.put("ip", "1.2.3.4");
        invalidWith("scheduler 未知字段 ip", root(actions(schedulerIp)), "未知字段");

        JSONObject hostsValue = hostsAction("127.0.0.1", "example.com");
        hostsValue.put("value", "x");
        invalidWith("hosts 未知字段 value", root(actions(hostsValue)), "未知字段");

        JSONObject mountKey = mountAction(
                "/data/adb/capability/local.test.pack/h", "/system/etc/hosts");
        mountKey.put("key", "debug.x");
        invalidWith("mount 未知字段 key", root(actions(mountKey)), "未知字段");

        JSONObject authPath = authAction("com.example.app", "android.permission.AB");
        authPath.put("path", "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor");
        invalidWith("authorize 未知字段 path", root(actions(authPath)), "未知字段");
    }

    // --------------------------------------------------------------- 动作白名单

    private static void testInvalidProp() {
        String[] badKeys = {"ro.foo", "persist.foo", "sys.foo", "service.foo",
                "ctl.foo", "selinux.foo", "debug.", "debug..x", "Debug.x",
                "debug.x;y", "debug.x y", "debug.x\n", "debug.x\t",
                "debug.a" + repeat('b', 80)};
        for (int i = 0; i < badKeys.length; i++) {
            invalidWith("非法 prop key " + i, root(actions(prop(badKeys[i], "on"))),
                    "属性 key");
        }

        String[] badValues = {"a b", "a;b", "$(x)", "a'b", "a\"b", "`x`",
                "a|b", "a>b", "a<b", "a\nb", "a\tb", "a\\b", "a$b",
                repeat('v', 97)};
        for (int i = 0; i < badValues.length; i++) {
            invalidWith("非法 prop value " + i,
                    root(actions(prop("debug.a", badValues[i]))), "属性 value");
        }

        // 只读属性白名单：9 个 key 按 SessionSpoofPolicy 校验值。
        String[][] roCases = {
                {"ro.boot.verifiedbootstate", "green"},
                {"ro.boot.flash.locked", "1"},
                {"ro.boot.vbmeta.device_state", "locked"},
                {"ro.debuggable", "0"},
                {"ro.secure", "1"},
                {"ro.adb.secure", "1"},
                {"ro.build.type", "user"},
                {"ro.build.tags", "release-keys"},
                {"ro.build.version.security_patch", "2024-01-05"}
        };
        for (int i = 0; i < roCases.length; i++) {
            valid("合法只读属性 " + roCases[i][0],
                    root(actions(prop(roCases[i][0], roCases[i][1]))));
        }
        String[][] roBad = {
                {"ro.boot.verifiedbootstate", "blue"},
                {"ro.boot.flash.locked", "2"},
                {"ro.boot.vbmeta.device_state", "locked;id"},
                {"ro.debuggable", "yes"},
                {"ro.secure", "true"},
                {"ro.adb.secure", "0x1"},
                {"ro.build.type", "eng;id"},
                {"ro.build.tags", "release-keys "},
                {"ro.build.version.security_patch", "2024-13-40"},
                {"ro.build.version.security_patch", "24-01-05"},
                {"ro.boot.serialno", "x"},
                {"ro.boot.verifiedbootstate", ""}
        };
        for (int i = 0; i < roBad.length; i++) {
            invalid("非法只读属性值 " + i, root(actions(prop(roBad[i][0], roBad[i][1]))));
        }
    }

    private static void testInvalidScheduler() {
        String governor = "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor";
        String minFreq = "/sys/devices/system/cpu/cpu0/cpufreq/scaling_min_freq";
        String maxFreq = "/sys/devices/system/cpu/cpu0/cpufreq/scaling_max_freq";
        String maxPwr = "/sys/class/kgsl/kgsl-3d0/max_pwrlevel";
        String minPwr = "/sys/class/kgsl/kgsl-3d0/min_pwrlevel";

        String[] badPaths = {
                "/sys/devices/system/cpu/cpu32/cpufreq/scaling_governor",
                "/sys/devices/system/cpu/cpu00/cpufreq/scaling_governor",
                "/sys/devices/system/cpu/cpu-1/cpufreq/scaling_governor",
                "/sys/devices/system/cpu/cpu0/scaling_governor",
                "/sys/devices/system/cpu/cpu0/cpufreq/../scaling_governor",
                "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor/../x",
                "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor/",
                "/sys/devices/system/cpu/cpu0/cpufreq/other",
                "/sys/class/kgsl/kgsl-3d0/pwrlevel",
                "/sys/class/kgsl/kgsl-3d1/max_pwrlevel",
                "/sys/class/kgsl/kgsl-3d0/max_pwrlevel/",
                "/sys/class/kgsl/kgsl-3d0/max_pwrlevel\n",
                governor + "\t"
        };
        for (int i = 0; i < badPaths.length; i++) {
            invalidWith("非法 scheduler path " + i,
                    root(actions(sched(badPaths[i], "schedutil"))), "调度节点路径");
        }

        String[] badGovernors = {"SchedUtil", "sched util", "schedutil\n",
                "1sched", "a" + repeat('b', 24), ""};
        for (int i = 0; i < badGovernors.length; i++) {
            invalidWith("非法 governor 值 " + i,
                    root(actions(sched(governor, badGovernors[i]))),
                    "scaling_governor");
        }

        String[] badFreqs = {"-1", "1.8GHz", "1800000\n", "1800000 ",
                repeat('1', 13), "", "1e6"};
        for (int i = 0; i < badFreqs.length; i++) {
            invalidWith("非法频率值 " + i, root(actions(sched(minFreq, badFreqs[i]))),
                    "频率节点");
            invalidWith("非法最大频率值 " + i, root(actions(sched(maxFreq, badFreqs[i]))),
                    "频率节点");
        }

        String[] badPwr = {"100", "-1", "a", "1.0", "", "99\n"};
        for (int i = 0; i < badPwr.length; i++) {
            invalidWith("非法 max_pwrlevel " + i, root(actions(sched(maxPwr, badPwr[i]))),
                    "pwrlevel");
            invalidWith("非法 min_pwrlevel " + i, root(actions(sched(minPwr, badPwr[i]))),
                    "pwrlevel");
        }
    }

    private static void testInvalidHosts() {
        String[] badIps = {"256.0.0.1", "999.1.1.1", "1.2.3", "1.2.3.4.5",
                "01.2.3.4", "1.02.3.4", "1.2.3.04", "1.2.3.-1", "1.2.3.4 ",
                " 1.2.3.4", "1.2.3.4\n", "1..2.3", "1.2.3.4/24", "000.0.0.0",
                "1.2.3.4\t", ""};
        for (int i = 0; i < badIps.length; i++) {
            invalidWith("非法 hosts ip " + i,
                    root(actions(hostsAction(badIps[i], "example.com"))), "hosts ip");
        }

        String host254 = repeat('a', 63) + "." + repeat('b', 63) + "."
                + repeat('c', 63) + "." + repeat('d', 62);
        String[] badHosts = {"localhost", "example_com", "Example.com",
                "*.example.com", "-example.com", "example-.com", "a.-b.com",
                "a.b-.com", "a..com", ".example.com", "example.com.",
                "a b.com", "example.com\n", "example.com\t",
                repeat('a', 64) + ".com", host254, ""};
        for (int i = 0; i < badHosts.length; i++) {
            invalidWith("非法 hosts host " + i,
                    root(actions(hostsAction("127.0.0.1", badHosts[i]))), "hosts host");
        }
    }

    private static void testInvalidMount() {
        String source = "/data/adb/capability/local.test.pack/h";
        String target = "/system/etc/hosts";
        String[] badSources = {
                "/data/adb/capability/other.pack/h",
                "/data/adb/capability/local.test.pack",
                "/data/adb/capability/local.test.pack/",
                "/data/adb/capability/local.test.pack//h",
                "/data/adb/capability/local.test.pack/x/../y",
                "/data/adb/capability/local.test.pack/a..b",
                "/data/adb/capability/local.test.pack/.",
                "/data/adb/capability/local.test.pack/./x",
                "/data/adb/capability/local.test.pack/x/",
                "/data/adb/capability/local.test.pack/x y",
                "/data/adb/capability/local.test.pack/x;y",
                "/data/adb/capability/local.test.pack/x$y",
                "/data/adb/capability/local.test.pack/x\\y",
                "/data/adb/capability/local.test.pack/x\ny",
                "/data/adb/capability/local.test.pack/x%2e%2e",
                "/data/adb/capability/local.test.pack/x~y",
                "/data/adb/capability/local.test.pack2/h",
                "data/adb/capability/local.test.pack/h"
        };
        for (int i = 0; i < badSources.length; i++) {
            invalidWith("非法 mount source " + i,
                    root(actions(mountAction(badSources[i], target))), "mount source");
        }

        String[] badTargets = {"/system/etc/hosts.bak", "/data/local/tmp/hosts",
                "/system/etc/hosts/", "/system/etc/hosts\n", "", "/system/etc/HOSTS"};
        for (int i = 0; i < badTargets.length; i++) {
            invalidWith("非法 mount target " + i,
                    root(actions(mountAction(source, badTargets[i]))), "mount target");
        }
    }

    private static void testInvalidAuthorize() {
        String pkg = "com.example.app";
        String permission = "android.permission.WRITE_SECURE_SETTINGS";
        String pkg128 = "a." + repeat('b', 126);
        String[] badPackages = {"com", "1com.example", ".com.example",
                "com..example", "com.example.", "com.example.app\n",
                "com.example.app\t", "com.exa mple", "com.Example-",
                "com.1example", pkg128, ""};
        for (int i = 0; i < badPackages.length; i++) {
            invalidWith("非法 authorize package " + i,
                    root(actions(authAction(badPackages[i], permission))),
                    "authorize package");
        }

        String perm81 = "android.permission.A" + repeat('B', 80);
        String[] badPermissions = {"android.permission.A", "android.permission.aB",
                "com.example.PERM", "android.permission.", perm81,
                "android.permission.WRITE-SECURE", "android.permission.WRITE SECURE",
                "android.permission.WRITE_SECURE\n", "android.permission.1AB",
                "android.permission.AB\t", ""};
        for (int i = 0; i < badPermissions.length; i++) {
            invalidWith("非法 authorize permission " + i,
                    root(actions(authAction(pkg, badPermissions[i]))),
                    "authorize permission");
        }
    }

    // ---------------------------------------------------------------- 重复检测

    private static void testDuplicates() {
        invalidWith("prop 同一 key 重复", root(actions(
                prop("debug.a", "1"), prop("debug.a", "2"))), "重复");
        invalidWith("scheduler 同一 path 重复", root(actions(
                sched("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor",
                        "schedutil"),
                sched("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor",
                        "performance"))), "重复");
        invalidWith("mount 同一 target 重复", root(actions(
                mountAction("/data/adb/capability/local.test.pack/a",
                        "/system/etc/hosts"),
                mountAction("/data/adb/capability/local.test.pack/b",
                        "/system/etc/hosts"))), "重复");
        invalidWith("hosts ip+host 完全重复", root(actions(
                hostsAction("127.0.0.1", "example.com"),
                hostsAction("127.0.0.1", "example.com"))), "重复");
        invalidWith("authorize package+permission 完全重复", root(actions(
                authAction("com.example.app", "android.permission.AB"),
                authAction("com.example.app", "android.permission.AB"))), "重复");

        valid("hosts 同一 ip 不同 host", root(actions(
                hostsAction("127.0.0.1", "a.example.com"),
                hostsAction("127.0.0.1", "b.example.com"))));
        valid("authorize 同一 package 不同 permission", root(actions(
                authAction("com.example.app", "android.permission.AB"),
                authAction("com.example.app", "android.permission.CD"))));
        valid("prop 不同 key", root(actions(
                prop("debug.a", "1"), prop("debug.b", "1"))));
        valid("scheduler 不同 path", root(actions(
                sched("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor",
                        "schedutil"),
                sched("/sys/devices/system/cpu/cpu1/cpufreq/scaling_governor",
                        "schedutil"))));
    }

    // ---------------------------------------------------------------- 注入拒绝

    private static void testInjection() {
        JSONObject id = base();
        id.put("id", "local.test.pack\n");
        invalid("id 换行注入", id);

        JSONObject name = base();
        name.put("name", "测试\n能力包");
        invalid("name 换行注入", name);
        JSONObject nameTab = base();
        nameTab.put("name", "测试\t能力包");
        invalid("name tab 注入", nameTab);

        JSONObject version = base();
        version.put("version", "1.0.0\n");
        invalid("version 换行注入", version);

        JSONObject desc = base();
        desc.put("description", "说明\n注入");
        invalid("description 换行注入", desc);

        JSONObject propKey = root(actions(prop("debug.a\nb", "on")));
        invalid("prop key 换行注入", propKey);

        JSONObject propValue = root(actions(prop("debug.a", "on\n")));
        invalid("prop value 换行注入", propValue);
        JSONObject propValueTab = root(actions(prop("debug.a", "on\t")));
        invalid("prop value tab 注入", propValueTab);

        JSONObject path = root(actions(sched(
                "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor\n",
                "schedutil")));
        invalid("scheduler path 换行注入", path);

        JSONObject schedValue = root(actions(sched(
                "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor",
                "schedutil\n")));
        invalid("scheduler value 换行注入", schedValue);

        JSONObject host = root(actions(hostsAction("127.0.0.1", "example.com\n")));
        invalid("hosts host 换行注入", host);

        JSONObject mountSource = root(actions(mountAction(
                "/data/adb/capability/local.test.pack/h\n", "/system/etc/hosts")));
        invalid("mount source 换行注入", mountSource);

        JSONObject mountTarget = root(actions(mountAction(
                "/data/adb/capability/local.test.pack/h", "/system/etc/hosts\n")));
        invalid("mount target 换行注入", mountTarget);

        JSONObject authPackage = root(actions(
                authAction("com.example.app\n", "android.permission.AB")));
        invalid("authorize package 换行注入", authPackage);

        JSONObject authPermission = root(actions(
                authAction("com.example.app", "android.permission.AB\n")));
        invalid("authorize permission 换行注入", authPermission);

        rawInvalid("JSON 字符串内未转义换行", "{\"format\":1,\"id\":\"local.test.pack\"\n}");
    }

    // ------------------------------------------------------------ 错误上限与大小

    private static void testErrorLimit() {
        JSONObject manyErrors = root(new JSONArray());
        for (int i = 0; i < 30; i++) {
            manyErrors.put("unknown" + i, "x");
        }
        CapabilityPack.Result r = invalid("错误累积上限", manyErrors);
        check(r.errors.size() == 20, "错误最多保留 20 条");

        JSONObject fewErrors = root(actions(prop("debug.bad key", "bad;value"),
                sched("/sys/devices/system/cpu/cpu0/cpufreq/other", "schedutil")));
        CapabilityPack.Result multi = invalid("多个错误累积", fewErrors);
        check(multi.errors.size() >= 2, "多个错误应累积");
    }

    private static void testFileSizeLimit() {
        JSONObject boundary = root(actions(prop("debug.boundary", "on")));
        boundary.put("description", repeat('d', 300));
        String json = boundary.toString();
        int byteLength = json.getBytes(StandardCharsets.UTF_8).length;
        check(byteLength < CapabilityPack.MAX_FILE_BYTES, "构造的合法 JSON 小于大小上限");
        String exact = repeat(' ', CapabilityPack.MAX_FILE_BYTES - byteLength) + json;
        check(exact.getBytes(StandardCharsets.UTF_8).length == CapabilityPack.MAX_FILE_BYTES,
                "构造恰好 65536 字节的 JSON");
        CapabilityPack.Result ok = CapabilityPack.parse(exact, SDK);
        check(ok.isValid() && ok.pack != null, "恰好 65536 字节应通过");
        check(ok.pack.sha256.equals(sha256Hex(exact)), "大小边界下 sha256 仍按原文计算");

        CapabilityPack.Result over = CapabilityPack.parse(exact + " ", SDK);
        check(!over.isValid() && over.pack == null, "65537 字节应拒绝");
        check(hasError(over, "65536"), "超限错误应说明 65536 字节上限");

        JSONObject china = root(actions(prop("debug.china", "on")));
        china.put("description", repeat('中', 22000));
        String longJson = china.toString();
        check(longJson.length() < CapabilityPack.MAX_FILE_BYTES,
                "UTF-8 测试串的字符数小于 65536");
        check(longJson.getBytes(StandardCharsets.UTF_8).length
                > CapabilityPack.MAX_FILE_BYTES, "UTF-8 测试串的字节数大于 65536");
        CapabilityPack.Result byBytes = CapabilityPack.parse(longJson, SDK);
        check(!byBytes.isValid() && byBytes.pack == null, "按 UTF-8 字节数判断超限");
        check(hasError(byBytes, "65536"), "UTF-8 超限错误应说明 65536 字节上限");

        CapabilityPack.Result huge = CapabilityPack.parse(repeat('x', 200000), SDK);
        check(!huge.isValid() && huge.pack == null, "超长字符串不应抛异常");
        check(hasError(huge, "65536"), "超长字符串应报大小错误");
    }

    private static void testFingerprints() {
        JSONArray actionArray = actions(
                prop("debug.a", "1"),
                sched("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor", "schedutil"),
                hostsAction("127.0.0.1", "example.com"),
                mountAction("/data/adb/capability/local.test.pack/h", "/system/etc/hosts"),
                authAction("com.example.app", "android.permission.AB"));
        JSONObject object = root(actionArray);
        CapabilityPack.Result first = CapabilityPack.parse(object.toString(), SDK);
        CapabilityPack.Result second = CapabilityPack.parse(object.toString(), SDK);
        CapabilityPack.Result pretty = CapabilityPack.parse(object.toString(2), SDK);
        check(first.isValid() && second.isValid() && pretty.isValid(),
                "fingerprint 对比用能力包应有效");
        for (int i = 0; i < first.pack.actions.size(); i++) {
            String a = first.pack.actions.get(i).fingerprint();
            String b = second.pack.actions.get(i).fingerprint();
            String c = pretty.pack.actions.get(i).fingerprint();
            check(a.equals(b), "相同输入 fingerprint 稳定");
            check(a.equals(c), "不同空白排版 fingerprint 稳定");
            check(!a.isEmpty(), "fingerprint 非空");
        }

        Set<String> before = new HashSet<String>();
        Set<String> after = new HashSet<String>();
        for (int i = 0; i < first.pack.actions.size(); i++) {
            before.add(first.pack.actions.get(i).fingerprint());
            after.add(pretty.pack.actions.get(i).fingerprint());
        }
        check(before.equals(after), "fingerprint 集合稳定");
        check(before.size() == 5, "五种动作 fingerprint 数量稳定");
    }

    // ---------------------------------------------------------------- 测试工具

    private static JSONObject base() {
        return root(actions(prop("debug.test.key", "on")));
    }

    private static JSONObject root(JSONArray actions) {
        return root("local.test.pack", "测试能力包", "测试用能力包", actions);
    }

    private static JSONObject root(String id, String name, String description,
                                   JSONArray actions) {
        JSONObject o = new JSONObject();
        o.put("format", 1);
        o.put("id", id);
        o.put("name", name);
        o.put("version", "1.0.0");
        o.put("description", description);
        o.put("actions", actions);
        return o;
    }

    private static JSONArray actions(JSONObject... list) {
        JSONArray array = new JSONArray();
        for (int i = 0; i < list.length; i++) array.put(list[i]);
        return array;
    }

    private static JSONObject prop(String key, String value) {
        JSONObject o = new JSONObject();
        o.put("type", "prop.set");
        o.put("key", key);
        o.put("value", value);
        return o;
    }

    private static JSONObject sched(String path, String value) {
        JSONObject o = new JSONObject();
        o.put("type", "scheduler.set");
        o.put("path", path);
        o.put("value", value);
        return o;
    }

    private static JSONObject hostsAction(String ip, String host) {
        JSONObject o = new JSONObject();
        o.put("type", "hosts.add");
        o.put("ip", ip);
        o.put("host", host);
        return o;
    }

    private static JSONObject mountAction(String source, String target) {
        JSONObject o = new JSONObject();
        o.put("type", "mount.bind");
        o.put("source", source);
        o.put("target", target);
        return o;
    }

    private static JSONObject authAction(String pkg, String permission) {
        JSONObject o = new JSONObject();
        o.put("type", "authorize.package");
        o.put("package", pkg);
        o.put("permission", permission);
        return o;
    }

    private static CapabilityPack.Result valid(String name, JSONObject object) {
        return validAt(name, object, SDK);
    }

    private static CapabilityPack.Result validAt(String name, JSONObject object, int sdk) {
        CapabilityPack.Result r = CapabilityPack.parse(object.toString(), sdk);
        check(r.isValid(), name + "：应校验通过，实际错误 " + r.errors);
        check(r.pack != null, name + "：通过时 pack 不应为 null");
        check(r.errors.isEmpty(), name + "：通过时 errors 应为空");
        return r;
    }

    private static CapabilityPack.Result invalid(String name, JSONObject object) {
        return invalidAt(name, object, SDK);
    }

    private static CapabilityPack.Result invalidAt(String name, JSONObject object, int sdk) {
        CapabilityPack.Result r = CapabilityPack.parse(object.toString(), sdk);
        assertInvalidResult(name, r);
        return r;
    }

    private static CapabilityPack.Result invalidWith(String name, JSONObject object,
                                                     String errorPart) {
        CapabilityPack.Result r = invalid(name, object);
        check(hasError(r, errorPart),
                name + "：错误应包含 [" + errorPart + "]，实际 " + r.errors);
        return r;
    }

    private static CapabilityPack.Result invalidWithAt(String name, JSONObject object,
                                                       int sdk, String errorPart) {
        CapabilityPack.Result r = invalidAt(name, object, sdk);
        check(hasError(r, errorPart),
                name + "：错误应包含 [" + errorPart + "]，实际 " + r.errors);
        return r;
    }

    private static CapabilityPack.Result rawInvalid(String name, String json) {
        CapabilityPack.Result r = CapabilityPack.parse(json, SDK);
        assertInvalidResult(name, r);
        return r;
    }

    private static CapabilityPack.Result rawInvalidWith(String name, String json,
                                                        String errorPart) {
        CapabilityPack.Result r = rawInvalid(name, json);
        check(hasError(r, errorPart),
                name + "：错误应包含 [" + errorPart + "]，实际 " + r.errors);
        return r;
    }

    private static void assertInvalidResult(String name, CapabilityPack.Result r) {
        check(!r.isValid(), name + "：应校验失败");
        check(r.pack == null, name + "：失败时 pack 必须为 null");
        check(!r.errors.isEmpty(), name + "：失败时应有错误");
        check(r.errors.size() <= 20, name + "：错误数不得超过 20");
    }

    private static boolean hasError(CapabilityPack.Result r, String part) {
        for (int i = 0; i < r.errors.size(); i++) {
            if (r.errors.get(i) != null && r.errors.get(i).contains(part)) return true;
        }
        return false;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("失败：" + message);
        passed++;
    }

    private static String readTemplate(String name) {
        try {
            byte[] data = Files.readAllBytes(Paths.get(TEMPLATE_DIR + name));
            return new String(data, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new AssertionError("无法读取模板 " + name, e);
        }
    }

    private static String repeat(char c, int count) {
        char[] chars = new char[count];
        Arrays.fill(chars, c);
        return new String(chars);
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(hash.length * 2);
            for (int i = 0; i < hash.length; i++) {
                int value = hash[i] & 0xff;
                if (value < 0x10) builder.append('0');
                builder.append(Integer.toHexString(value));
            }
            return builder.toString();
        } catch (Exception e) {
            throw new AssertionError("无法计算 SHA-256", e);
        }
    }
}
