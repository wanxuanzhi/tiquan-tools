package com.dsh.perf.root;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.MessageDigest;

/**
 * v0.31 持久化路线契约测试：严格解析、上限、条件参数、哈希、签名、内置模板。
 * 纯 JVM 断言风格，不使用 JUnit，不读写设备。
 */
public class PersistRouteTest {
    private static final String TEMPLATE_DIR = "assets/persist/templates/";
    private static final String KERNEL_ANY =
            "\"kernel\":{\"release\":\"ANY\",\"kmi\":\"ANY\",\"patch\":\"ANY\","
                    + "\"soc\":\"ANY\",\"bl\":\"ANY\",\"gki\":\"ANY\"}";
    private static final String BASE =
            "{\"format\":1,\"id\":\"test-route\",\"version\":1,"
                    + "\"title\":{\"zh\":\"测试\",\"en\":\"Test\"},"
                    + "\"summary\":\"测试路线\","
                    + "\"scope\":\"CURRENT_BOOT\",\"carrier\":\"NONE\","
                    + "\"evidenceLevel\":\"TEMPLATE\","
                    + "\"risk\":\"LOW\",\"requiresRoot\":false,\"requiresReboot\":false,"
                    + KERNEL_ANY + ","
                    + "\"sources\":[],\"preconditions\":[],\"steps\":[],\"snapshot\":[],"
                    + "\"rollback\":[],\"monitor\":[],\"signature\":null}";
    private static final String BASE_RAW_SHA =
            "9fe8bfc2fd193170aa3bbf55fb0607d847ac7d0f786ede65a3d8d90a1f9715c0";
    private static final String BASE_CANON_SHA =
            "601323649e5a616c4c235517da206476af2cf6f69782fea4c5e3a70f5cf5eaa4";

    private static int checks = 0;

    public static void main(String[] args) throws Exception {
        testTemplates();
        testNormalParseAndHashes();
        testUnknownFields();
        testLimits();
        testEvidenceAndEnums();
        testAdaptersAndConditions();
        testSignature();
        testTemplateSignatureTamper();
        System.out.println("PersistRouteTest: " + checks + " checks passed");
    }

    // ------------------------------------------------------------------

    private static void testTemplates() throws Exception {
        String[] files = {"dirtyfrag-lkm.json", "dfreroot-systemuid.json"};
        for (String f : files) {
            byte[] raw = Files.readAllBytes(Paths.get(TEMPLATE_DIR + f));
            PersistRoute.Result r = PersistRoute.parse(raw);
            check(r.isValid(), "模板 " + f + " 必须解析通过: " + r.errors);
            eq(PersistRoute.SIG_PASS, r.signatureStatus, "模板签名必须通过: " + f);
            check(r.route != null && r.route.signed(), "模板必须带签名: " + f);
            eq(PersistRoute.Scope.COLD_BOOT, r.route.scope, "模板 scope: " + f);
            eq(PersistRoute.EvidenceLevel.BLOCKED, r.route.evidenceLevel, "模板 evidence: " + f);
            eq(r.rawSha256, sha256(raw), "模板原始哈希: " + f);
            eq(r.canonicalSha256, sha256(r.canonicalJson.getBytes(StandardCharsets.UTF_8)),
                    "模板 canonical 哈希: " + f);
            check(!r.canonicalJson.contains("\"signature\""), "canonical 必须去掉 signature");
            check(r.route.preconditions.size() > 0, "模板应有前置条件");
            check(r.route.steps.size() > 0, "模板应有步骤");
            check(r.route.rollback.size() > 0, "模板应有回滚");
        }
    }

    private static void testNormalParseAndHashes() {
        PersistRoute.Result r = PersistRoute.parse(BASE);
        check(r.isValid(), "基础路线应通过: " + r.errors);
        eq(PersistRoute.SIG_NONE, r.signatureStatus, "无签名状态");
        eq(1, r.route.format, "format");
        eq("test-route", r.route.id, "id");
        eq(1, r.route.version, "version");
        eq("测试", r.route.titleZh, "title.zh");
        eq("Test", r.route.titleEn, "title.en");
        eq(PersistRoute.Scope.CURRENT_BOOT, r.route.scope, "scope");
        eq(PersistRoute.Carrier.NONE, r.route.carrier, "carrier");
        eq(PersistRoute.EvidenceLevel.TEMPLATE, r.route.evidenceLevel, "evidence");
        eq(PersistRoute.Risk.LOW, r.route.risk, "risk");
        check(!r.route.requiresRoot && !r.route.requiresReboot, "requires flags");
        check(r.warnings.size() == 1 && r.warnings.get(0).contains("无签名"), "无签名警告");

        eq(BASE_RAW_SHA, r.rawSha256, "原始文件 SHA-256 必须与硬编码值一致");
        eq(BASE_CANON_SHA, r.canonicalSha256, "canonical SHA-256 必须与硬编码值一致");
        eq(BASE_CANON_SHA, sha256(r.canonicalJson.getBytes(StandardCharsets.UTF_8)),
                "canonical 哈希应对 canonical JSON 计算");
        check(!r.canonicalJson.contains("signature"), "canonical 必须去掉 signature");
        check(!r.canonicalJson.contains(" "), "canonical 不应有空白");
        check(!r.canonicalJson.contains("\n"), "canonical 不应有换行");
        check(r.canonicalJson.startsWith(
                        "{\"carrier\":\"NONE\",\"evidenceLevel\":\"TEMPLATE\",\"format\":1,"
                                + "\"id\":\"test-route\",\"kernel\":{\"bl\":\"ANY\",\"gki\":\"ANY\","
                                + "\"kmi\":\"ANY\",\"patch\":\"ANY\",\"release\":\"ANY\","
                                + "\"soc\":\"ANY\"}"),
                "canonical 必须递归按键排序: " + r.canonicalJson);

        // 同一份 JSON 只改空白：raw 哈希变，canonical 哈希不变（签名的消息因此稳定）。
        String pretty = BASE.replace(",", ",\n  ");
        PersistRoute.Result p = PersistRoute.parse(pretty);
        check(p.isValid(), "加空白的同一路线仍应通过: " + p.errors);
        eq(BASE_CANON_SHA, p.canonicalSha256, "空白不应改变 canonical 哈希");
        check(!p.rawSha256.equals(r.rawSha256), "空白应改变原始文件哈希");
    }

    private static void testUnknownFields() {
        expectError(BASE.replace("\"signature\":null}",
                        "\"signature\":null,\"extra\":1}"),
                "未知字段：extra", "顶层未知字段");
        expectError(BASE.replace("\"gki\":\"ANY\"", "\"gki\":\"ANY\",\"extra\":1"),
                "kernel 包含未知字段", "kernel 未知字段");
        expectError(BASE.replace("\"steps\":[]",
                        "\"steps\":[{\"adapter\":\"CHANNEL_PROBE\",\"label\":\"探测\",\"foo\":1}]"),
                "steps[0] 包含未知字段", "steps 未知字段");
        expectError(BASE.replace("\"title\":{\"zh\":\"测试\",\"en\":\"Test\"}",
                        "\"title\":{\"zh\":\"测试\",\"en\":\"Test\",\"fr\":\"Test\"}"),
                "title 包含未知字段", "title 未知字段");
        expectError(BASE.replace("\"sources\":[]",
                        "\"sources\":[{\"repo\":\"r\",\"ref\":\"x\",\"sha256\":\"\","
                                + "\"license\":\"UNKNOWN\",\"url\":\"https://example.invalid\"}]"),
                "sources[0] 包含未知字段", "sources 未知字段");
        expectError(BASE.replace("\"signature\":null}",
                        "\"signature\":{\"alg\":\"SHA256withECDSA\",\"keyId\":\"x\","
                                + "\"sig\":\"00\",\"pubkey\":\"bad\"}}"),
                "signature 包含未知字段", "signature 未知字段");
        // 重复键也必须拒绝。
        expectError(BASE.replace("\"version\":1,", "\"version\":1,\"version\":2,"),
                "重复的对象键", "重复键");
        // 尾逗号、注释、NaN 等严格 JSON 违规。
        expectError(BASE.replace("\"sources\":[]", "\"sources\":[,\"x\"]"),
                "JSON 解析失败", "非法 JSON");
    }

    private static void testLimits() {
        StringBuilder steps = new StringBuilder();
        for (int i = 0; i < 33; i++) {
            if (i > 0) steps.append(',');
            steps.append("{\"adapter\":\"CHANNEL_PROBE\",\"label\":\"探测").append(i).append("\"}");
        }
        expectError(BASE.replace("\"steps\":[]", "\"steps\":[" + steps + "]"),
                "steps 超过 32 条上限", "步骤上限");

        StringBuilder pre = new StringBuilder();
        for (int i = 0; i < 25; i++) {
            if (i > 0) pre.append(',');
            pre.append("{\"type\":\"BOOT_GUARD_STATE\",\"arg\":\"ANY\",\"detail\":\"d\"}");
        }
        expectError(BASE.replace("\"preconditions\":[]", "\"preconditions\":[" + pre + "]"),
                "preconditions 超过 24 条上限", "条件上限");

        StringBuilder rb = new StringBuilder();
        for (int i = 0; i < 17; i++) {
            if (i > 0) rb.append(',');
            rb.append("{\"adapter\":\"CHANNEL_PROBE\",\"label\":\"回滚").append(i).append("\"}");
        }
        expectError(BASE.replace("\"rollback\":[]", "\"rollback\":[" + rb + "]"),
                "rollback 超过 16 条上限", "回滚上限");

        StringBuilder src = new StringBuilder();
        for (int i = 0; i < 9; i++) {
            if (i > 0) src.append(',');
            src.append("{\"repo\":\"r").append(i).append("\",\"ref\":\"x\",\"sha256\":\"\","
                    + "\"license\":\"UNKNOWN\"}");
        }
        expectError(BASE.replace("\"sources\":[]", "\"sources\":[" + src + "]"),
                "sources 超过 8 条上限", "来源上限");

        StringBuilder snap = new StringBuilder();
        for (int i = 0; i < 13; i++) {
            if (i > 0) snap.append(',');
            snap.append("\"s").append(i).append("\"");
        }
        expectError(BASE.replace("\"snapshot\":[]", "\"snapshot\":[" + snap + "]"),
                "snapshot 超过 12 条上限", "快照上限");

        StringBuilder mon = new StringBuilder();
        for (int i = 0; i < 9; i++) {
            if (i > 0) mon.append(',');
            mon.append("\"m").append(i).append("\"");
        }
        expectError(BASE.replace("\"monitor\":[]", "\"monitor\":[" + mon + "]"),
                "monitor 超过 8 条上限", "监控上限");

        // 原始 UTF-8 字节超过 65536。
        StringBuilder bigSummary = new StringBuilder();
        for (int i = 0; i < 66000; i++) bigSummary.append('x');
        String big = BASE.replace("\"summary\":\"测试路线\"",
                "\"summary\":\"" + bigSummary + "\"");
        check(big.getBytes(StandardCharsets.UTF_8).length > PersistRoute.MAX_FILE_BYTES,
                "测试数据应超过 64KB");
        PersistRoute.Result huge = PersistRoute.parse(big.getBytes(StandardCharsets.UTF_8));
        check(huge.route == null && !huge.errors.isEmpty(), "超限必须 route=null");
        contains(huge.errors.get(0), "65536", "超限错误信息");

        // 错误最多 20 条。
        StringBuilder bad = new StringBuilder();
        for (int i = 0; i < 33; i++) {
            if (i > 0) bad.append(',');
            bad.append("{\"adapter\":\"RUN_SHELL\",\"label\":\"坏").append(i).append("\"}");
        }
        PersistRoute.Result many = PersistRoute.parse(
                BASE.replace("\"steps\":[]", "\"steps\":[" + bad + "]"));
        check(many.route == null, "多错误必须 route=null");
        eq(PersistRoute.MAX_ERRORS, many.errors.size(), "错误条数必须封顶 20");
    }

    private static void testEvidenceAndEnums() {
        PersistRoute.Result verified = PersistRoute.parse(
                BASE.replace("\"evidenceLevel\":\"TEMPLATE\"", "\"evidenceLevel\":\"VERIFIED\""));
        check(verified.route == null, "VERIFIED 必须拒绝");
        contains(verified.errors.get(0), PersistRoute.VERIFIED_MESSAGE, "VERIFIED 专用错误");
        contains(verified.errors.get(0), "不能声明 VERIFIED", "VERIFIED 专用错误");

        expectError(BASE.replace("\"evidenceLevel\":\"TEMPLATE\"",
                "\"evidenceLevel\":\"TRUSTED\""), "evidenceLevel 只允许", "非法证据等级");
        expectError(BASE.replace("\"scope\":\"CURRENT_BOOT\"", "\"scope\":\"FOREVER\""),
                "scope 不支持", "非法 scope");
        expectError(BASE.replace("\"carrier\":\"NONE\"", "\"carrier\":\"MAGIC\""),
                "carrier 不支持", "非法 carrier");
        expectError(BASE.replace("\"risk\":\"LOW\"", "\"risk\":\"EXTREME\""),
                "risk 不支持", "非法 risk");
        expectError(BASE.replace("\"id\":\"test-route\"", "\"id\":\"../evil\""),
                "id 必须为", "非法 id");
        expectError(BASE.replace("\"version\":1", "\"version\":0"), "version 必须为正整数",
                "非法 version");
        expectError(BASE.replace("\"format\":1", "\"format\":2"), "format 必须为 1",
                "非法 format");
        expectError(BASE.replace("\"requiresRoot\":false", "\"requiresRoot\":\"no\""),
                "必须是布尔值", "requiresRoot 类型");

        for (String ev : new String[]{"DOCUMENTED", "TEMPLATE", "BLOCKED"}) {
            PersistRoute.Result ok = PersistRoute.parse(BASE.replace(
                    "\"evidenceLevel\":\"TEMPLATE\"", "\"evidenceLevel\":\"" + ev + "\""));
            check(ok.isValid(), ev + " 应允许: " + ok.errors);
        }
    }

    private static void testAdaptersAndConditions() {
        // 未知 adapter。
        expectError(BASE.replace("\"steps\":[]",
                        "\"steps\":[{\"adapter\":\"RUN_SHELL\",\"label\":\"执行 shell\"}]"),
                "adapter 不支持", "未知 adapter");
        expectError(BASE.replace("\"rollback\":[]",
                        "\"rollback\":[{\"adapter\":\"SHELL\",\"label\":\"坏回滚\"}]"),
                "adapter 不支持", "回滚未知 adapter");
        expectError(BASE.replace("\"steps\":[]",
                        "\"steps\":[{\"adapter\":\"CHANNEL_PROBE\",\"label\":\"探测\",\"note\":\"\"}]"),
                "不能为空", "空 note");

        // 各条件参数非法。
        expectConditionError("{\"type\":\"CHANNEL_AVAILABLE\",\"arg\":\"MAGISK\",\"detail\":\"d\"}",
                "CHANNEL_AVAILABLE", "非法通道");
        expectConditionError("{\"type\":\"BOOT_ID_MATCH\",\"arg\":\"xyz\",\"detail\":\"d\"}",
                "BOOT_ID_MATCH", "非法 boot_id");
        expectConditionError("{\"type\":\"FILE_EXISTS\",\"arg\":\"relative/path\",\"detail\":\"d\"}",
                "FILE_EXISTS", "相对路径");
        expectConditionError("{\"type\":\"FILE_EXISTS\",\"arg\":\"/data/../secret\",\"detail\":\"d\"}",
                "FILE_EXISTS", "路径穿越");
        expectConditionError("{\"type\":\"FILE_EXISTS\",\"arg\":\"/data//secret\",\"detail\":\"d\"}",
                "FILE_EXISTS", "双斜杠");
        expectConditionError("{\"type\":\"MODULE_PRESENT\",\"arg\":\"../evil\",\"detail\":\"d\"}",
                "MODULE_PRESENT", "非法模块 id");
        expectConditionError("{\"type\":\"BOOT_GUARD_STATE\",\"arg\":\"BROKEN\",\"detail\":\"d\"}",
                "BOOT_GUARD_STATE", "非法 Boot Guard 状态");
        expectConditionError("{\"type\":\"USER_CONFIRM\",\"arg\":\"NO\",\"detail\":\"d\"}",
                "USER_CONFIRM", "非法 USER_CONFIRM");
        expectConditionError("{\"type\":\"RUN_CMD\",\"arg\":\"id\",\"detail\":\"d\"}",
                "type 不支持", "未知条件类型");
        expectConditionError("{\"type\":\"BOOT_GUARD_STATE\",\"arg\":\"CLEAN\",\"detail\":\"\"}",
                "不能为空", "空 detail");

        // 合法条件全部通过。
        String pre = "["
                + "{\"type\":\"CHANNEL_AVAILABLE\",\"arg\":\"ROOT\",\"detail\":\"d\"},"
                + "{\"type\":\"BOOT_ID_MATCH\",\"arg\":\"0123456789abcdef\",\"detail\":\"d\"},"
                + "{\"type\":\"FILE_EXISTS\",\"arg\":\"/data/adb/modules/example\",\"detail\":\"d\"},"
                + "{\"type\":\"MODULE_PRESENT\",\"arg\":\"example-module\",\"detail\":\"d\"},"
                + "{\"type\":\"BOOT_GUARD_STATE\",\"arg\":\"CLEAN\",\"detail\":\"d\"},"
                + "{\"type\":\"USER_CONFIRM\",\"arg\":\"REQUIRED\",\"detail\":\"d\"}"
                + "]";
        PersistRoute.Result ok = PersistRoute.parse(
                BASE.replace("\"preconditions\":[]", "\"preconditions\":" + pre));
        check(ok.isValid(), "合法条件应通过: " + ok.errors);
        eq(6, ok.route.preconditions.size(), "条件数量");
        eq("FILE_EXISTS", ok.route.preconditions.get(2).type, "条件顺序");
        eq("/data/adb/modules/example", ok.route.preconditions.get(2).arg, "条件 arg");

        // kernel 字段非法。
        expectError(BASE.replace("\"release\":\"ANY\"", "\"release\":\"6.1.1.1\""),
                "kernel.release", "非法 release");
        expectError(BASE.replace("\"kmi\":\"ANY\"", "\"kmi\":\"android14\""),
                "kernel.kmi", "非法 kmi");
        expectError(BASE.replace("\"patch\":\"ANY\"", "\"patch\":\"MAYBE\""),
                "kernel.patch", "非法 patch");
        expectError(BASE.replace("\"soc\":\"ANY\"", "\"soc\":\"8650\""),
                "kernel.soc", "非法 soc");
        expectError(BASE.replace("\"bl\":\"ANY\"", "\"bl\":\"blue\""),
                "kernel.bl", "非法 bl");
        expectError(BASE.replace("\"gki\":\"ANY\"", "\"gki\":\"YES\""),
                "kernel.gki", "非法 gki");
    }

    private static void testSignature() throws Exception {
        String t = readTemplate("dirtyfrag-lkm.json");
        PersistRoute.Result ok = PersistRoute.parse(t);
        check(ok.isValid() && PersistRoute.SIG_PASS.equals(ok.signatureStatus),
                "原始模板签名应通过: " + ok.errors);

        // 只改空白/换行：canonical 不变，签名仍通过。
        PersistRoute.Result spaced = PersistRoute.parse(t.replace("\n", "\r\n"));
        check(spaced.isValid() && PersistRoute.SIG_PASS.equals(spaced.signatureStatus),
                "格式化不应破坏签名: " + spaced.errors);

        // 改内容但保留旧签名：签名失败。
        String tampered = t.replace("\"risk\": \"HIGH\"", "\"risk\": \"LOW\"");
        check(!tampered.equals(t), "测试数据应成功改动");
        PersistRoute.Result badContent = PersistRoute.parse(tampered);
        check(badContent.route == null, "内容改动后签名失败必须 route=null");
        eq(PersistRoute.SIG_FAIL, badContent.signatureStatus, "内容改动后签名状态");
        contains(String.valueOf(badContent.errors), "签名校验失败", "签名失败错误");

        // keyId 不受信任。
        String badKey = t.replace("\"keyId\": \"p256-031af9cefa39c3e5\"",
                "\"keyId\": \"p256-deadbeefdeadbeef\"");
        check(!badKey.equals(t), "测试数据应成功改动 keyId");
        PersistRoute.Result badKeyR = PersistRoute.parse(badKey);
        check(badKeyR.route == null, "未知 keyId 必须拒绝");
        eq(PersistRoute.SIG_FAIL, badKeyR.signatureStatus, "keyId 失败状态");
        contains(String.valueOf(badKeyR.errors), "keyId 不受信任", "keyId 错误");

        // 算法不匹配。
        String badAlg = t.replace("\"alg\": \"SHA256withECDSA\"",
                "\"alg\": \"SHA256withRSA\"");
        PersistRoute.Result badAlgR = PersistRoute.parse(badAlg);
        check(badAlgR.route == null, "非法算法必须拒绝");
        contains(String.valueOf(badAlgR.errors), "signature.alg 只支持", "算法错误");

        // sig 非十六进制。
        String badHex = t.replace("\"sig\": \"", "\"sig\": \"zz");
        PersistRoute.Result badHexR = PersistRoute.parse(badHex);
        check(badHexR.route == null, "非法 sig 必须拒绝");
        contains(String.valueOf(badHexR.errors), "十六进制", "sig 非法 hex 错误");

        // 无签名路线：允许，但 sig=NONE。
        PersistRoute.Result unsigned = PersistRoute.parse(BASE);
        eq(PersistRoute.SIG_NONE, unsigned.signatureStatus, "无签名状态");
        check(unsigned.isValid(), "无签名路线可以作为模板解析");
    }

    private static void testTemplateSignatureTamper() throws Exception {
        // 第二个模板同样必须验签通过。
        PersistRoute.Result r = PersistRoute.parse(readTemplate("dfreroot-systemuid.json"));
        check(r.isValid() && PersistRoute.SIG_PASS.equals(r.signatureStatus),
                "dfreroot 模板签名应通过: " + r.errors);
    }

    // ------------------------------------------------------------------

    private static String readTemplate(String name) throws Exception {
        return new String(Files.readAllBytes(Paths.get(TEMPLATE_DIR + name)),
                StandardCharsets.UTF_8);
    }

    private static void expectError(String json, String needle, String what) {
        PersistRoute.Result r = PersistRoute.parse(json);
        check(r.route == null, what + " 应被拒绝");
        check(!r.errors.isEmpty(), what + " 应有错误信息");
        contains(String.valueOf(r.errors), needle, what + " 错误信息");
    }

    private static void expectConditionError(String conditionJson, String needle, String what) {
        PersistRoute.Result r = PersistRoute.parse(BASE.replace("\"preconditions\":[]",
                "\"preconditions\":[" + conditionJson + "]"));
        check(r.route == null, what + " 应被拒绝");
        contains(String.valueOf(r.errors), needle, what + " 错误信息");
    }

    private static String sha256(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(data);
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b & 0xFF));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError(message);
    }

    private static void eq(Object expected, Object actual, String message) {
        check(expected == null ? actual == null : expected.equals(actual),
                message + "（期望 " + expected + "，实际 " + actual + "）");
    }

    private static void contains(String haystack, String needle, String message) {
        check(haystack != null && haystack.contains(needle),
                message + "（找不到 " + needle + "，实际：" + haystack + "）");
    }
}
