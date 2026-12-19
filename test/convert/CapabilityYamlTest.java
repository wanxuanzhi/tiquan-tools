package com.dsh.perf.root;

import org.json.JSONArray;
import org.json.JSONObject;

/** CapabilityYaml 纯 JVM 单测：不执行任何外部命令，只做解析。 */
public final class CapabilityYamlTest {
    private static int passed = 0;

    private CapabilityYamlTest() {}

    public static void main(String[] args) {
        testValidPack();
        testNestedStructures();
        testScalarTypesAndQuotes();
        testCommentsAndBlankLines();
        testFlowStyle();
        testIndentlessSequence();
        testDuplicateKeys();
        testAnchorsAliasesAndTags();
        testMultiDocument();
        testBlockScalars();
        testUnclosedQuotes();
        testBadIndentation();
        testMissingColon();
        testEmptyInput();
        testControlCharsAndTabs();
        testSizeLimit();
        testRootShape();
        testErrorLimit();
        testNestingLimit();
        testDocumentMarkers();
        System.out.println("CapabilityYamlTest 通过项数：" + passed);
    }

    private static void testValidPack() {
        String yaml = "# 能力包示例\n"
                + "---\n"
                + "format: 1\n"
                + "id: local.yaml.pack\n"
                + "name: \"YAML: 能力包\"   # 行尾注释\n"
                + "version: 1.0.0\n"
                + "description: 'hello ''quoted'' # not comment'\n"
                + "minSdk: 24\n"
                + "maxSdk: 1000\n"
                + "actions:\n"
                + "  - type: prop.set\n"
                + "    key: debug.dsh.capability.marker\n"
                + "    value: \"on\"\n"
                + "  - type: hosts.add\n"
                + "    ip: 127.0.0.1\n"
                + "    host: example.com\n"
                + "  - {type: scheduler.set, path: /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor, value: performance}\n";
        CapabilityYaml.Result r = CapabilityYaml.toJson(yaml);
        check(r.isValid() && r.errors.isEmpty(), "合法能力包 YAML 应通过：" + r.errors);
        JSONObject root = parse(r.json);
        check(root.getInt("format") == 1, "format 应为整数 1");
        check("local.yaml.pack".equals(root.getString("id")), "id");
        check("YAML: 能力包".equals(root.getString("name")), "双引号字符串去掉引号和行尾注释");
        check("1.0.0".equals(root.getString("version")), "版本号保持字符串");
        check("hello 'quoted' # not comment".equals(root.getString("description")),
                "单引号字符串中的 # 不是注释，'' 转义为 '");
        check(root.getInt("minSdk") == 24 && root.getInt("maxSdk") == 1000, "minSdk/maxSdk");
        JSONArray actions = root.getJSONArray("actions");
        check(actions.length() == 3, "actions 长度");
        JSONObject a0 = actions.getJSONObject(0);
        check("prop.set".equals(a0.getString("type")), "actions[0].type");
        check("debug.dsh.capability.marker".equals(a0.getString("key")), "actions[0].key");
        check("on".equals(a0.getString("value")), "引号中的 on 仍为字符串");
        check("hosts.add".equals(actions.getJSONObject(1).getString("type")), "actions[1].type");
        JSONObject a2 = actions.getJSONObject(2);
        check("scheduler.set".equals(a2.getString("type")), "流式映射 type");
        check("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor".equals(a2.getString("path")),
                "流式映射 path");
        // 键顺序必须按 YAML/JSON 写入顺序保留。
        check(r.json.indexOf("\"format\":") < r.json.indexOf("\"id\":"), "format 在 id 前");
        check(r.json.indexOf("\"id\":") < r.json.indexOf("\"name\":"), "id 在 name 前");
        check(r.json.indexOf("\"name\":") < r.json.indexOf("\"actions\":"), "name 在 actions 前");
    }

    private static void testNestedStructures() {
        String yaml = "root:\n"
                + "  child:\n"
                + "    list:\n"
                + "      - one\n"
                + "      - 2\n"
                + "      - true\n"
                + "      - null\n"
                + "      - key: value\n"
                + "        nested:\n"
                + "          - \"x\"\n"
                + "          - [1, 2, {a: b}]\n"
                + "      - - deep\n"
                + "        - deeper\n"
                + "  other: plain text with spaces\n"
                + "emptyObject: {}\n"
                + "emptyArray: []\n";
        CapabilityYaml.Result r = CapabilityYaml.toJson(yaml);
        check(r.isValid(), "嵌套结构应通过：" + r.errors);
        JSONObject root = parse(r.json);
        JSONObject child = root.getJSONObject("root").getJSONObject("child");
        JSONArray list = child.getJSONArray("list");
        check(list.length() == 6, "列表长度");
        check("one".equals(list.getString(0)), "列表标量");
        check(list.getInt(1) == 2, "列表整数");
        check(list.getBoolean(2), "列表布尔");
        check(list.isNull(3), "列表 null");
        JSONObject item = list.getJSONObject(4);
        check("value".equals(item.getString("key")), "列表内映射");
        JSONArray nested = item.getJSONArray("nested");
        check("x".equals(nested.getString(0)), "嵌套数组 quoted");
        check(nested.getJSONArray(1).getInt(0) == 1, "嵌套流式数组");
        check("b".equals(nested.getJSONArray(1).getJSONObject(2).getString("a")), "数组内流式映射");
        JSONArray deep = list.getJSONArray(5);
        check("deep".equals(deep.getString(0)) && "deeper".equals(deep.getString(1)),
                "紧凑嵌套序列 - -");
        check("plain text with spaces".equals(root.getJSONObject("root").getString("other")),
                "带空格的普通字符串");
        check(root.getJSONObject("emptyObject").length() == 0, "空映射");
        check(root.getJSONArray("emptyArray").length() == 0, "空数组");
    }

    private static void testScalarTypesAndQuotes() {
        String yaml = "a: yes\n"
                + "b: on\n"
                + "c: \"true\"\n"
                + "d: 'null'\n"
                + "e: null\n"
                + "f: true\n"
                + "g: false\n"
                + "h: 42\n"
                + "i: -7\n"
                + "j: 1.50\n"
                + "k: 007\n"
                + "l: ~\n"
                + "m: 1e3\n"
                + "n: it's fine # comment\n"
                + "o: \"a # b\" # comment\n"
                + "p: a#b\n"
                + "q: \"\"\n"
                + "r: 'a: b'\n"
                + "s: \"tab\\there\"\n"
                + "t: \"\\u4e2d\\u6587\"\n";
        CapabilityYaml.Result r = CapabilityYaml.toJson(yaml);
        check(r.isValid(), "标量类型测试应通过：" + r.errors);
        JSONObject root = parse(r.json);
        check("yes".equals(root.getString("a")), "yes 必须是字符串");
        check("on".equals(root.getString("b")), "on 必须是字符串");
        check("true".equals(root.getString("c")), "引号中的 true 必须是字符串");
        check("null".equals(root.getString("d")), "引号中的 null 必须是字符串");
        check(root.isNull("e"), "null 转为 JSON null");
        check(root.getBoolean("f") && !root.getBoolean("g"), "布尔");
        check(root.getInt("h") == 42 && root.getInt("i") == -7, "整数");
        check("1.50".equals(root.getString("j")), "小数按字符串处理，不做危险转换");
        check(root.getInt("k") == 7, "前导零整数规范化为 7");
        check("~".equals(root.getString("l")), "~ 不当作 null，按字符串处理");
        check("1e3".equals(root.getString("m")), "科学计数法按字符串处理");
        check("it's fine".equals(root.getString("n")), "纯字符串中的撇号不当作引号");
        check("a # b".equals(root.getString("o")), "引号中的 # 与行尾注释");
        check("a#b".equals(root.getString("p")), "紧贴的 # 不是注释");
        check("".equals(root.getString("q")), "空引号字符串");
        check("a: b".equals(root.getString("r")), "引号中的冒号");
        check("tab\there".equals(root.getString("s")), "双引号 \\t 转义");
        check("中文".equals(root.getString("t")), "\\u 转义");
    }

    private static void testCommentsAndBlankLines() {
        String yaml = "# head\n\n\nformat: 1   \n\n# middle\nid: a.bc\n\nversion: 1\n";
        CapabilityYaml.Result r = CapabilityYaml.toJson(yaml);
        check(r.isValid(), "注释与空行应通过：" + r.errors);
        JSONObject root = parse(r.json);
        check(root.length() == 3, "注释/空行不产生键");
    }

    private static void testFlowStyle() {
        String yaml = "flow: {a: 1, b: [x, \"y: z\", {c: true}], d: null}\n"
                + "list: [{k: v}, 1, \"two\"]\n"
                + "{format: 1, id: flow.pack, version: 1}\n";
        CapabilityYaml.Result r = CapabilityYaml.toJson(yaml);
        check(!r.isValid(), "根既不是纯映射又不是纯流式（多余内容）应失败");
        String yaml2 = "flow: {a: 1, b: [x, \"y: z\", {c: true}], d: null}\n"
                + "list: [{k: v}, 1, \"two\"]\n"
                + "emptyMap: {}\n"
                + "emptyList: []\n";
        CapabilityYaml.Result r2 = CapabilityYaml.toJson(yaml2);
        check(r2.isValid(), "流式写法应通过：" + r2.errors);
        JSONObject root = parse(r2.json);
        JSONObject flow = root.getJSONObject("flow");
        check(flow.getInt("a") == 1, "流式映射整数");
        check("x".equals(flow.getJSONArray("b").getString(0)), "流式数组");
        check("y: z".equals(flow.getJSONArray("b").getString(1)), "流式数组带冒号字符串");
        check(flow.getJSONArray("b").getJSONObject(2).getBoolean("c"), "流式嵌套映射");
        check(flow.isNull("d"), "流式 null");
        JSONArray list = root.getJSONArray("list");
        check("v".equals(list.getJSONObject(0).getString("k")), "流式映射在数组内");
        check(list.getInt(1) == 1 && "two".equals(list.getString(2)), "流式数组混合类型");
        check(root.getJSONObject("emptyMap").length() == 0, "流式空映射");
        check(root.getJSONArray("emptyList").length() == 0, "流式空数组");

        // 纯流式根映射。
        CapabilityYaml.Result r3 = CapabilityYaml.toJson("{format: 1, id: flow.root, version: 1}\n");
        check(r3.isValid(), "纯流式根映射应通过：" + r3.errors);
        check("flow.root".equals(parse(r3.json).getString("id")), "流式根 id");
    }

    private static void testIndentlessSequence() {
        String yaml = "format: 1\n"
                + "id: indentless.pack\n"
                + "version: 1\n"
                + "actions:\n"
                + "- type: hosts.add\n"
                + "  ip: 1.2.3.4\n"
                + "  host: example.com\n"
                + "- type: authorize.package\n"
                + "  package: com.example.app\n"
                + "  permission: android.permission.CAMERA\n";
        CapabilityYaml.Result r = CapabilityYaml.toJson(yaml);
        check(r.isValid(), "缩进为零的序列应通过：" + r.errors);
        JSONObject root = parse(r.json);
        check(root.getJSONArray("actions").length() == 2, "indentless 序列长度");
        check("1.2.3.4".equals(root.getJSONArray("actions").getJSONObject(0).getString("ip")),
                "indentless 序列映射");
        check("example.com".equals(root.getJSONArray("actions").getJSONObject(0).getString("host")),
                "后续键仍属于同一个序列项映射");
        check("com.example.app".equals(root.getJSONArray("actions").getJSONObject(1).getString("package")),
                "第二个序列项映射");
        check(root.getInt("version") == 1, "根映射在序列后继续（未加引号的 1 是整数）");
    }

    private static void testDuplicateKeys() {
        expectError("a: 1\na: 2\n", "重复的键", "重复 key");
        expectError("actions:\n  - {type: x, type: y}\n", "重复的键", "流式映射重复 key");
        expectError("root:\n  a: 1\n  a: 2\n", "重复的键", "嵌套映射重复 key");
        // 同名键出现在不同层级是合法的。
        CapabilityYaml.Result ok = CapabilityYaml.toJson("a:\n  a: 1\nb:\n  a: 2\n");
        check(ok.isValid(), "不同层级同名键合法：" + ok.errors);
    }

    private static void testAnchorsAliasesAndTags() {
        expectError("a: &anchor 1\n", "锚点/别名", "锚点");
        expectError("a: *alias\n", "锚点/别名", "别名");
        expectError("list:\n  - &x 1\n", "锚点/别名", "序列锚点");
        expectError("a: !!str 1\n", "标签", "标准标签 !!str");
        expectError("a: !Custom {x: 1}\n", "标签", "自定义类型标签");
        expectError("a: value & other\n", "锚点/别名", "未加引号的 & 也应拒绝");
        CapabilityYaml.Result quoted = CapabilityYaml.toJson("a: \"R&D\"\nb: 'x*y'\n");
        check(quoted.isValid(), "引号中的 & 和 * 是普通字符串：" + quoted.errors);
        check("R&D".equals(parse(quoted.json).getString("a")), "引号中的 & 保留");
    }

    private static void testMultiDocument() {
        expectError("---\na: 1\n---\nb: 2\n", "多文档", "两个 --- 文档");
        expectError("a: 1\n...\nb: 2\n", "多文档", "... 之后还有内容");
        expectError("a: 1\n---\nb: 2\n", "多文档", "内容后的 ---");
        expectError("%YAML 1.2\n---\na: 1\n", "%", "YAML 指令");
    }

    private static void testBlockScalars() {
        expectError("a: |\n  hello\n", "块标量", "字面块标量 |");
        expectError("a: >\n  hello\n", "块标量", "折叠块标量 >");
        expectError("a: |-\n  hello\n", "块标量", "带 chomp 的块标量");
        expectError("a: >2\n  hello\n", "块标量", "带缩进指示的块标量");
        CapabilityYaml.Result ok = CapabilityYaml.toJson("a: \"x | y > z\"\n");
        check(ok.isValid(), "引号中的 | 和 > 是普通字符：" + ok.errors);
    }

    private static void testUnclosedQuotes() {
        expectError("a: 'abc\n", "引号未闭合", "单引号未闭合");
        expectError("a: \"abc\n", "引号未闭合", "双引号未闭合");
        expectError("\"a: 1\n", "引号未闭合", "键的双引号未闭合");
        expectError("a: \"abc\\\"\n", "引号未闭合", "转义引号后仍未闭合");
        expectError("a: \"\\q\"\n", "不支持的转义", "未知转义序列");
    }

    private static void testBadIndentation() {
        expectError("a: 1\n  b: 2\n", "缩进不一致", "无父级的多余缩进");
        expectError("a:\n    b: 1\n  c: 2\n", "缩进不一致", "回退缩进不匹配");
        expectError("a:\n  - x\n   - y\n", "缩进不一致", "序列项缩进不一致");
        expectError("a:\n  b: 1\n c: 2\n", "缩进不一致", "映射缩进错位");
        expectError("  a: 1\n", "顶层缩进", "顶层缩进非 0");
        expectError("a:\n  b: 1\n    c: 2\n", "缩进不一致", "嵌套值下多余缩进");
    }

    private static void testMissingColon() {
        expectError("a: 1\njusttext\n", "缺少", "映射中的裸文本行");
        expectError("a:\n  - x\n  y\n", "缩进", "序列后同缩进裸文本");
    }

    private static void testEmptyInput() {
        expectError("", "内容为空", "空字符串");
        expectError("   \n\n", "内容为空", "只含空白");
        expectError("# only comment\n", "内容为空", "只含注释");
        CapabilityYaml.Result r = CapabilityYaml.toJson(null);
        check(r.json == null && !r.errors.isEmpty() && r.errors.get(0).contains("内容为空"), "null 输入");
    }

    private static void testControlCharsAndTabs() {
        expectError("a: 1\u0001\n", "非法控制字符", "NUL/控制字符");
        expectError("a: 1\u007f\n", "非法控制字符", "DEL 控制字符");
        expectError("a: 1\u2028\n", "非法控制字符", "行分隔符 U+2028");
        expectError("a:\n\tb: 1\n", "制表符", "缩进 tab");
        expectError("a: 1\t\n", "制表符", "行内 tab");
        // 多行控制字符错误最多 20 条。
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 30; i++) sb.append("a").append(i).append(":\t1\n");
        CapabilityYaml.Result r = CapabilityYaml.toJson(sb.toString());
        check(r.json == null && r.errors.size() == 20, "错误最多 20 条，实际 " + r.errors.size());
    }

    private static void testSizeLimit() {
        StringBuilder sb = new StringBuilder("a: ");
        for (int i = 0; i < 70000; i++) sb.append('x');
        sb.append('\n');
        CapabilityYaml.Result r = CapabilityYaml.toJson(sb.toString());
        check(r.json == null && !r.errors.isEmpty() && r.errors.get(0).contains("文件过大"),
                "超过 64KB 必须拒绝");
        check(r.errors.get(0).contains("UTF-8"), "超限错误应说明 UTF-8");
        // 恰好 64KB 的合法输入应允许（用注释填充）。
        StringBuilder ok = new StringBuilder("a: 1\n#");
        int remain = 65536 - ok.length() - 1;
        for (int i = 0; i < remain; i++) ok.append('x');
        ok.append('\n');
        CapabilityYaml.Result r2 = CapabilityYaml.toJson(ok.toString());
        check(r2.isValid(), "恰好 64KB 的合法 YAML 应通过：" + r2.errors);
    }

    private static void testRootShape() {
        expectError("- a\n- b\n", "顶层必须是映射", "顶层序列");
        expectError("hello\n", "顶层必须是映射", "顶层标量");
        expectError("[1, 2]\n", "顶层必须是映射", "顶层流式序列");
        expectError("a: 1\nb: 2\n- x\n", "缩进不一致", "映射后出现序列");
    }

    private static void testErrorLimit() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 30; i++) sb.append("\tkey").append(i).append(": 1\n");
        CapabilityYaml.Result r = CapabilityYaml.toJson(sb.toString());
        check(r.json == null, "错误时 json 为 null");
        check(r.errors.size() <= 20, "错误最多 20 条");
        for (String e : r.errors) {
            check(e.length() > 0, "错误非空");
        }
    }

    private static void testNestingLimit() {
        StringBuilder block = new StringBuilder();
        for (int i = 0; i < 60; i++) {
            for (int k = 0; k < i * 2; k++) block.append(' ');
            block.append("a:\n");
        }
        expectError(block.toString(), "嵌套层级过深", "块嵌套过深");
        StringBuilder flow = new StringBuilder("a: ");
        for (int i = 0; i < 60; i++) flow.append('[');
        flow.append('1');
        for (int i = 0; i < 60; i++) flow.append(']');
        flow.append('\n');
        expectError(flow.toString(), "嵌套层级过深", "流式嵌套过深");
    }

    private static void testDocumentMarkers() {
        CapabilityYaml.Result r = CapabilityYaml.toJson("---\na: 1\n...\n");
        check(r.isValid(), "单个文档的 ---/... 标记应允许：" + r.errors);
        check(parse(r.json).getInt("a") == 1, "文档标记内容");
        CapabilityYaml.Result r2 = CapabilityYaml.toJson("--- # start\na: 1\n");
        check(r2.isValid(), "带注释的 --- 应允许：" + r2.errors);
        CapabilityYaml.Result r3 = CapabilityYaml.toJson("---x\na: 1\n");
        check(!r3.isValid(), "---x 不是文档标记");
        CapabilityYaml.Result r4 = CapabilityYaml.toJson("---\n");
        check(!r4.isValid() && r4.errors.get(0).contains("内容为空"), "空文档应报错");
    }

    // ------------------------------------------------------------------ helpers

    private static void expectError(String yaml, String contains, String name) {
        CapabilityYaml.Result r = CapabilityYaml.toJson(yaml);
        check(r.json == null, name + "：应失败且 json=null");
        check(!r.isValid(), name + "：应无效");
        check(!r.errors.isEmpty(), name + "：应有错误信息");
        check(r.errors.size() <= 20, name + "：错误不超过 20 条");
        boolean found = false;
        for (String e : r.errors) {
            if (e.contains(contains)) found = true;
        }
        check(found, name + "：错误应包含“" + contains + "”，实际：" + r.errors);
        for (String e : r.errors) {
            check(hasChinese(e), name + "：错误应为中文可读：" + e);
        }
    }

    private static boolean hasChinese(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) >= 0x4e00 && s.charAt(i) <= 0x9fff) return true;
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
