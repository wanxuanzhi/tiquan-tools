package com.dsh.perf.root;

import java.nio.file.Files;
import java.nio.file.Paths;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * v0.31 步骤级推演报告纯 JVM 测试：章节/字段、步骤顺序、快照与回滚映射、
 * 风险/未验证声明、boot_id 与通道 detail 脱敏、JSON 可解析、导出文件名安全。
 * 不读设备、不执行任何命令、不写文件。
 */
public class PersistReportTest {
    private static final String TEMPLATE_DIR = "assets/persist/templates/";
    private static final String BOOT_ID = "0123456789abcdef0123456789abcdef";
    private static final String BOOT_ARG = "0123456789ab";
    private static final String ANY_KERNEL =
            "{\"release\":\"ANY\",\"kmi\":\"ANY\",\"patch\":\"ANY\",\"soc\":\"ANY\","
                    + "\"bl\":\"ANY\",\"gki\":\"ANY\"}";
    private static final long NOW = 1766140000000L; // 2025-12-19 17:06:40 +08:00

    private static final String BASE =
            "{\"format\":1,\"id\":\"@ID@\",\"version\":2,"
                    + "\"title\":{\"zh\":\"报告演练\",\"en\":\"Report Dry Run\"},"
                    + "\"summary\":\"报告测试路线，仅契约。\","
                    + "\"scope\":\"@SCOPE@\",\"carrier\":\"@CARRIER@\","
                    + "\"evidenceLevel\":\"@EV@\",\"risk\":\"@RISK@\","
                    + "\"requiresRoot\":true,\"requiresReboot\":@REBOOT@,"
                    + "\"kernel\":@KERNEL@,"
                    + "\"sources\":[{\"repo\":\"example/repo\",\"ref\":\"main\","
                    + "\"sha256\":\"\",\"license\":\"MIT\"}],"
                    + "\"preconditions\":@PREC@,\"steps\":@STEPS@,"
                    + "\"snapshot\":@SNAPSHOT@,\"rollback\":@ROLLBACK@,"
                    + "\"monitor\":[\"monitor item\"],\"signature\":null}";

    private static int checks = 0;

    public static void main(String[] args) throws Exception {
        testBuiltInTemplates();
        testBootIdAndDetailRedaction();
        testJsonFieldsAndStepOrder();
        testSnapshotAndRollbackMapping();
        testRiskAndDeclarations();
        testFileNameSafety();
        testInvalidInputs();
        System.out.println("PersistReportTest: " + checks + " checks passed");
    }

    private static void testBuiltInTemplates() throws Exception {
        String[] files = {"dirtyfrag-lkm.json", "dfreroot-systemuid.json"};
        for (String f : files) {
            byte[] raw = Files.readAllBytes(Paths.get(TEMPLATE_DIR + f));
            PersistRoute.Result pr = PersistRoute.parse(raw);
            check(pr.isValid(), "模板必须可解析: " + f + " " + pr.errors);
            PersistDryRun.Result dr = PersistDryRun.run(pr.route, goodFacts());
            PersistReport.Report r = PersistReport.build(pr, dr, goodFacts(), NOW);
            check(r != null, "应生成报告: " + f);

            eq(pr.route.id, r.route.id, "元数据 id");
            eq(pr.route.version, r.route.version, "元数据 version");
            eq(pr.route.titleZh, r.route.titleZh, "元数据 title.zh");
            eq(pr.route.titleEn, r.route.titleEn, "元数据 title.en");
            eq(pr.route.summary, r.route.summary, "元数据 summary");
            eq(pr.route.scope.name(), r.route.scope, "元数据 scope");
            eq(pr.route.carrier.name(), r.route.carrier, "元数据 carrier");
            eq(pr.route.evidenceLevel.name(), r.route.evidenceLevel, "元数据 evidence");
            eq(pr.route.risk.name(), r.route.risk, "元数据 risk");
            eq(pr.route.requiresRoot, r.route.requiresRoot, "元数据 requiresRoot");
            eq(pr.route.requiresReboot, r.route.requiresReboot, "元数据 requiresReboot");
            eq(pr.rawSha256, r.route.rawSha256, "元数据文件 SHA-256");
            eq(pr.canonicalSha256, r.route.canonicalSha256, "元数据 canonical SHA-256");
            eq(pr.signatureStatus, r.route.signatureStatus, "元数据签名状态");
            eq(pr.signed(), r.route.signatureVerified, "元数据验签结果");
            eq(1, r.sources.size(), "来源数量");

            eq(pr.route.preconditions.size(), r.preconditions.size(), "前置条件数量: " + f);
            int ci = 0;
            for (PersistDryRun.Item it : dr.items) {
                if (!"条件".equals(it.group)) continue;
                PersistReport.Condition c = r.preconditions.get(ci);
                PersistRoute.Precondition p = pr.route.preconditions.get(ci);
                eq(ci + 1, c.index, "条件序号");
                eq(p.type, c.type, "条件 type");
                eq(p.arg, c.arg, "条件 arg");
                eq(p.detail, c.detail, "条件 detail");
                eq(it.status, c.status, "条件结果应对应 Dry-Run");
                eq(it.reason, c.reason, "条件原因应对应 Dry-Run");
                eq(it.hint, c.hint, "条件下一步应对应 Dry-Run");
                ci++;
            }
            eq(pr.route.preconditions.size(), ci, "条件应逐项映射: " + f);

            eq(pr.route.steps.size(), r.steps.size(), "步骤数量: " + f);
            for (int i = 0; i < pr.route.steps.size(); i++) {
                PersistRoute.Step s = pr.route.steps.get(i);
                PersistReport.StepReport sr = r.steps.get(i);
                eq(i + 1, sr.index, "步骤序号连续");
                eq(s.adapter, sr.adapter, "步骤顺序/adapter");
                eq(s.label, sr.label, "步骤 label");
                eq(s.note, sr.note, "步骤 note");
                eq(PersistDryRun.Status.SIM, sr.status, "步骤只能是模拟状态");
                check(sr.plannedAction.length() > 0, "步骤应有预计操作说明");
                check(sr.failureRecovery.length() > 0, "步骤应有失败恢复动作");
            }

            eq(pr.route.snapshot.size(), r.snapshot.size(), "快照项数量: " + f);
            for (int i = 0; i < pr.route.snapshot.size(); i++) {
                eq(i + 1, r.snapshot.get(i).index, "快照项序号");
                eq(pr.route.snapshot.get(i), r.snapshot.get(i).item, "快照项顺序/内容");
            }
            eq(pr.route.rollback.size(), r.rollback.size(), "回滚项数量: " + f);
            for (int i = 0; i < pr.route.rollback.size(); i++) {
                PersistRoute.Step b = pr.route.rollback.get(i);
                PersistReport.RollbackItem rb = r.rollback.get(i);
                eq(i + 1, rb.index, "回滚项序号");
                eq(b.adapter, rb.adapter, "回滚 adapter 顺序");
                eq(b.label, rb.label, "回滚 label");
                eq(b.note, rb.note, "回滚 note");
            }

            eq(pr.route.risk.name(), r.riskLevel, "风险等级");
            contains(r.riskNote, "实际风险未经真机验证", "风险说明");
            check(r.blocked, "模板应阻断: " + f);
            contains(String.valueOf(r.declarations), "仅推演", "仅推演声明");
            contains(String.valueOf(r.declarations), "未真机验证", "未验证声明");
            contains(String.valueOf(r.declarations), "阻塞声明", "阻塞声明");
            contains(String.valueOf(r.declarations), "冷启动阻塞", "冷启动阻塞声明");
            contains(r.restartImpact, "重启影响", "重启影响说明");
            contains(r.processExitImpact, "进程退出影响", "进程退出影响说明");

            String md = PersistReport.toMarkdown(r);
            String json = PersistReport.toJson(r);
            String[] headings = {
                    "# 持久化路线步骤级推演报告", "## 路线元数据", "## 前置条件",
                    "## 步骤推演", "## 快照项", "## 预计恢复点", "## 风险等级与说明",
                    "## 未验证 / 模板 / 阻塞声明", "## 设备事实（脱敏）",
                    "## 重启与进程退出的影响"
            };
            for (String h : headings) contains(md, h, "Markdown 章节: " + h);
            contains(md, PersistReport.DISCLAIMER, "Markdown 必须声明仅推演/未真机验证");
            contains(json, PersistReport.DISCLAIMER, "JSON 必须声明仅推演/未真机验证");
            check(!md.contains(BOOT_ID), "Markdown 不得包含 boot_id 原值");
            check(!json.contains(BOOT_ID), "JSON 不得包含 boot_id 原值");
            contains(md, r.route.rawSha256, "Markdown 应含文件 SHA-256");
            contains(md, r.route.canonicalSha256, "Markdown 应含 canonical SHA-256");

            JSONObject o = new JSONObject(json);
            eq(PersistReport.KIND, o.getString("kind"), "JSON kind");
            eq(pr.route.id, o.getJSONObject("route").getString("id"), "JSON 路线 id");
            eq(pr.rawSha256, o.getJSONObject("route").getString("fileSha256"),
                    "JSON 文件 SHA-256");
            eq(pr.canonicalSha256, o.getJSONObject("route").getString("canonicalSha256"),
                    "JSON canonical SHA-256");
            eq(pr.signatureStatus, o.getJSONObject("route").getString("signatureStatus"),
                    "JSON 签名状态");
            eq(pr.route.steps.size(), o.getJSONArray("steps").length(), "JSON 步骤数");
            eq(pr.route.preconditions.size(),
                    o.getJSONArray("preconditions").length(), "JSON 前置条件数");
            eq(pr.route.snapshot.size(), o.getJSONArray("snapshot").length(), "JSON 快照数");
            eq(pr.route.rollback.size(), o.getJSONArray("rollback").length(), "JSON 回滚数");
            eq(pr.route.steps.size(), o.getJSONObject("counts").getInt("sim"),
                    "JSON 模拟步骤计数");
        }
    }

    private static void testBootIdAndDetailRedaction() {
        String pre = "["
                + "{\"type\":\"BOOT_ID_MATCH\",\"arg\":\"" + BOOT_ARG + "\","
                + "\"detail\":\"记录本次 boot_id 前缀 " + BOOT_ARG + "，重启后失效\"},"
                + "{\"type\":\"CHANNEL_AVAILABLE\",\"arg\":\"ROOT\",\"detail\":\"需要 Root 通道\"},"
                + "{\"type\":\"MODULE_PRESENT\",\"arg\":\"demo-module\",\"detail\":\"需要目标模块\"},"
                + "{\"type\":\"USER_CONFIRM\",\"arg\":\"REQUIRED\",\"detail\":\"需要用户确认\"}"
                + "]";
        String steps = "["
                + "{\"adapter\":\"CHANNEL_PROBE\",\"label\":\"探测通道\"},"
                + "{\"adapter\":\"CAPABILITY_APPLY\",\"label\":\"应用变更\",\"note\":\"仅声明\"},"
                + "{\"adapter\":\"CURRENT_BOOT_VERIFY\",\"label\":\"回读验证\"}"
                + "]";
        String snapshot = "[\"boot_id\",\"/data/adb/modules 目录列表\",\"SELinux 状态\"]";
        String rollback = "["
                + "{\"adapter\":\"CAPABILITY_ROLLBACK\",\"label\":\"回滚变更\"},"
                + "{\"adapter\":\"CURRENT_BOOT_VERIFY\",\"label\":\"回读确认\"}"
                + "]";
        PersistRoute.Result pr = parse(routeJson("redact-route", "CURRENT_BOOT", "NONE",
                "TEMPLATE", "LOW", false, pre, steps, snapshot, rollback));
        check(pr.isValid(), "脱敏测试路线应有效: " + pr.errors);
        PersistDryRun.Facts f = goodFacts();
        f.bootId = BOOT_ID;
        f.channelDetail.put("ROOTD", "serial=DEVICE-SECRET-123; path=/data/local/tmp/secret");
        f.channelDetail.put("DIRECT_SU", "serial=DEVICE-SECRET-456; path=/data/local/tmp/x");
        f.modules.add("installed-secret-module");
        f.fileExists.add("/data/secret/path");
        PersistDryRun.Result dr = PersistDryRun.run(pr.route, f);
        PersistReport.Report r = PersistReport.build(pr, dr, f, NOW);
        check(r != null, "应生成脱敏报告");

        // 条件顺序：第一个是 BOOT_ID_MATCH，arg 必须变成占位符。
        PersistReport.Condition boot = r.preconditions.get(0);
        eq("BOOT_ID_MATCH", boot.type, "条件顺序");
        eq(PersistReport.BOOT_ID_PLACEHOLDER, boot.arg, "boot_id 参数应脱敏为占位符");
        check(!boot.detail.contains(BOOT_ARG), "boot_id detail 不应包含参数原值");
        contains(boot.reason, PersistReport.BOOT_ID_PLACEHOLDER, "原因保留占位符");
        eq(PersistDryRun.Status.PASS, boot.status, "boot_id 前缀匹配结果保留为 PASS");
        // 通道条件仍应给出可用性结论，但不带 detail。
        PersistReport.Condition ch = r.preconditions.get(1);
        eq("CHANNEL_AVAILABLE", ch.type, "第二个条件是通道");
        eq(PersistDryRun.Status.PASS, ch.status, "通道可用结果保留");
        contains(ch.reason, "DIRECT_SU=AVAILABLE", "通道状态应保留");
        check(!ch.reason.contains("DEVICE-SECRET"), "通道 detail 不应进入原因");

        PersistReport.Fact bootFact = null;
        for (PersistReport.Fact fact : r.facts) {
            if ("bootId".equals(fact.key)) bootFact = fact;
        }
        check(bootFact != null, "设备事实应包含 boot_id 项");
        check(bootFact.value.contains(PersistReport.BOOT_ID_PLACEHOLDER), "boot_id 事实应脱敏");

        String md = PersistReport.toMarkdown(r);
        String json = PersistReport.toJson(r);
        String hay = md + "\n" + json;
        String[] forbidden = {
                BOOT_ID, BOOT_ARG, "DEVICE-SECRET-123", "DEVICE-SECRET-456",
                "/data/local/tmp/secret", "/data/local/tmp/x", "installed-secret-module",
                "serial=", "/data/secret/path"
        };
        for (String s : forbidden) {
            check(!hay.contains(s), "报告不得包含敏感内容: " + s);
        }
        contains(md, PersistReport.BOOT_ID_PLACEHOLDER, "Markdown 使用占位符");
        contains(json, PersistReport.BOOT_ID_PLACEHOLDER, "JSON 使用占位符");
        contains(md, "不导出模块列表", "说明模块列表不导出");
        // 报告应保留对验证有用的内核与通道事实。
        contains(md, f.kernelRelease, "保留内核版本");
        contains(md, "SM8650", "保留 SoC");
        contains(md, "DIRECT_SU=AVAILABLE", "保留通道可用性");

        JSONObject o = new JSONObject(json);
        JSONArray conds = o.getJSONArray("preconditions");
        eq(PersistReport.BOOT_ID_PLACEHOLDER, conds.getJSONObject(0).getString("arg"),
                "JSON 中 boot_id arg 占位符");
    }

    private static void testJsonFieldsAndStepOrder() {
        String pre = "[{\"type\":\"CHANNEL_AVAILABLE\",\"arg\":\"ROOT\",\"detail\":\"需要通道\"},"
                + "{\"type\":\"USER_CONFIRM\",\"arg\":\"REQUIRED\",\"detail\":\"需要确认\"}]";
        String steps = "["
                + "{\"adapter\":\"CHANNEL_PROBE\",\"label\":\"A 探测\"},"
                + "{\"adapter\":\"BOOT_STATE_READ\",\"label\":\"B 读取\"},"
                + "{\"adapter\":\"MODULE_LIST_READ\",\"label\":\"C 列表\"},"
                + "{\"adapter\":\"CAPABILITY_APPLY\",\"label\":\"D 应用\",\"note\":\"未实现\"},"
                + "{\"adapter\":\"CURRENT_BOOT_VERIFY\",\"label\":\"E 验证\"}"
                + "]";
        PersistRoute.Result pr = parse(routeJson("json-route", "CURRENT_BOOT", "NONE",
                "DOCUMENTED", "MEDIUM", false, pre, steps, "[\"s1\",\"s2\"]",
                "[{\"adapter\":\"CAPABILITY_ROLLBACK\",\"label\":\"R1\"}]"));
        check(pr.isValid(), "JSON 字段测试路线应有效");
        PersistDryRun.Result dr = PersistDryRun.run(pr.route, goodFacts());
        PersistReport.Report r = PersistReport.build(pr, dr, goodFacts(), NOW);
        JSONObject o = new JSONObject(PersistReport.toJson(r));

        check(o.has("route") && o.has("summary") && o.has("counts") && o.has("blocked")
                && o.has("waiting") && o.has("riskLevel") && o.has("riskNote")
                && o.has("declarations") && o.has("notes") && o.has("preconditions")
                && o.has("steps") && o.has("snapshot") && o.has("rollback")
                && o.has("facts") && o.has("restartImpact") && o.has("processExitImpact")
                && o.has("generatedAt") && o.has("disclaimer"), "JSON 顶层字段齐全");

        JSONObject route = o.getJSONObject("route");
        String[] routeKeys = {"id", "version", "title", "summary", "scope", "carrier",
                "evidenceLevel", "risk", "requiresRoot", "requiresReboot", "fileSha256",
                "canonicalSha256", "signatureStatus", "signatureVerified"};
        for (String k : routeKeys) check(route.has(k), "JSON route 字段: " + k);
        eq("json-route", route.getString("id"), "JSON route id");
        eq("DOCUMENTED", route.getString("evidenceLevel"), "JSON evidence");
        eq("MEDIUM", route.getString("risk"), "JSON risk");
        eq(true, route.getBoolean("requiresRoot"), "JSON requiresRoot");
        eq(false, route.getBoolean("requiresReboot"), "JSON requiresReboot");

        JSONArray conds = o.getJSONArray("preconditions");
        eq(2, conds.length(), "JSON 条件数量");
        String[] condKeys = {"index", "type", "arg", "detail", "status", "reason", "hint"};
        for (int i = 0; i < conds.length(); i++) {
            JSONObject c = conds.getJSONObject(i);
            for (String k : condKeys) check(c.has(k), "JSON 条件字段: " + k);
            eq(i + 1, c.getInt("index"), "JSON 条件序号");
            eq(pr.route.preconditions.get(i).type, c.getString("type"), "JSON 条件顺序");
        }
        eq("PASS", conds.getJSONObject(0).getString("status"), "JSON 条件状态");
        eq("WAIT", conds.getJSONObject(1).getString("status"), "USER_CONFIRM 只能 WAIT");

        JSONArray jsteps = o.getJSONArray("steps");
        eq(5, jsteps.length(), "JSON 步骤数量");
        String[] stepKeys = {"index", "adapter", "label", "note", "plannedAction", "status",
                "failureRecovery"};
        String[] order = {"CHANNEL_PROBE", "BOOT_STATE_READ", "MODULE_LIST_READ",
                "CAPABILITY_APPLY", "CURRENT_BOOT_VERIFY"};
        for (int i = 0; i < jsteps.length(); i++) {
            JSONObject s = jsteps.getJSONObject(i);
            for (String k : stepKeys) check(s.has(k), "JSON 步骤字段: " + k);
            eq(i + 1, s.getInt("index"), "JSON 步骤序号");
            eq(order[i], s.getString("adapter"), "JSON 步骤顺序");
            eq("SIM", s.getString("status"), "JSON 步骤模拟状态");
            check(s.getString("plannedAction").length() > 0, "JSON 步骤预计操作");
            check(s.getString("failureRecovery").length() > 0, "JSON 步骤恢复动作");
        }
        eq("未实现", jsteps.getJSONObject(3).getString("note"), "JSON 步骤 note");
        contains(jsteps.getJSONObject(3).getString("plannedAction"), "白名单",
                "CAPABILITY_APPLY 白名单语义");
        contains(jsteps.getJSONObject(3).getString("failureRecovery"), "rollback",
                "CAPABILITY_APPLY 失败恢复指向 rollback");
        contains(jsteps.getJSONObject(0).getString("failureRecovery"), "只读步骤失败",
                "只读步骤恢复说明");
        contains(jsteps.getJSONObject(4).getString("failureRecovery"), "回滚",
                "验证步骤失败指向回滚");

        JSONArray snap = o.getJSONArray("snapshot");
        eq("s1", snap.getJSONObject(0).getString("item"), "JSON 快照项");
        eq("s2", snap.getJSONObject(1).getString("item"), "JSON 快照顺序");
        JSONArray rb = o.getJSONArray("rollback");
        eq("CAPABILITY_ROLLBACK", rb.getJSONObject(0).getString("adapter"), "JSON 回滚项");

        JSONArray facts = o.getJSONArray("facts");
        boolean sawBoot = false;
        for (int i = 0; i < facts.length(); i++) {
            JSONObject fact = facts.getJSONObject(i);
            check(fact.has("key") && fact.has("label") && fact.has("value"),
                    "JSON 事实字段");
            if ("bootId".equals(fact.getString("key"))) {
                sawBoot = true;
                contains(fact.getString("value"), PersistReport.BOOT_ID_PLACEHOLDER,
                        "JSON 事实 boot_id 占位符");
            }
        }
        check(sawBoot, "JSON 事实应包含 bootId");

        JSONObject counts = o.getJSONObject("counts");
        eq(dr.passCount, counts.getInt("pass"), "计数 pass");
        eq(dr.failCount, counts.getInt("fail"), "计数 fail");
        eq(dr.waitCount, counts.getInt("wait"), "计数 wait");
        eq(dr.simCount, counts.getInt("sim"), "计数 sim");

        String md = PersistReport.toMarkdown(r);
        contains(md, "| 1 | CHANNEL_PROBE |", "Markdown 步骤行 1");
        contains(md, "| 5 | CURRENT_BOOT_VERIFY |", "Markdown 步骤行 5");
        contains(md, "USER_CONFIRM", "Markdown 条件类型");
        contains(md, "MEDIUM", "Markdown 风险等级");
        check(!md.contains("BOOT_ID_MATCH"), "无该条件时不应出现");
    }

    private static void testSnapshotAndRollbackMapping() {
        String snapshot = "[\"boot_id\",\"/data/adb/modules 目录列表\",\"SELinux 状态与策略版本\"]";
        String rollback = "["
                + "{\"adapter\":\"CAPABILITY_ROLLBACK\",\"label\":\"卸载本次变更\"},"
                + "{\"adapter\":\"CURRENT_BOOT_VERIFY\",\"label\":\"回读确认已恢复\"}"
                + "]";
        PersistRoute.Result pr = parse(routeJson("map-route", "WARM_REBOOT", "KERNEL_MODULE",
                "TEMPLATE", "HIGH", true, "[]",
                "[{\"adapter\":\"CAPABILITY_APPLY\",\"label\":\"应用\"}]",
                snapshot, rollback));
        check(pr.isValid(), "映射测试路线应有效: " + pr.errors);
        PersistDryRun.Result dr = PersistDryRun.run(pr.route, goodFacts());
        PersistReport.Report r = PersistReport.build(pr, dr, goodFacts(), NOW);

        eq(3, r.snapshot.size(), "快照项数");
        for (int i = 0; i < 3; i++) {
            eq(i + 1, r.snapshot.get(i).index, "快照项序号连续");
            eq(pr.route.snapshot.get(i), r.snapshot.get(i).item, "快照项按 route.snapshot 顺序");
        }
        eq(2, r.rollback.size(), "恢复点数量");
        eq("CAPABILITY_ROLLBACK", r.rollback.get(0).adapter, "恢复点 1");
        eq("CURRENT_BOOT_VERIFY", r.rollback.get(1).adapter, "恢复点 2");
        contains(r.steps.get(0).failureRecovery, "共 2 项", "失败恢复引用 rollback 项数");
        contains(r.steps.get(0).failureRecovery, "卸载本次变更", "失败恢复引用首项");
        contains(r.restartImpact, "WARM_REBOOT", "重启影响说明跨重启载体");
        contains(r.processExitImpact, "进程退出", "进程退出影响说明");

        String md = PersistReport.toMarkdown(r);
        contains(md, "| 1 | boot_id |", "Markdown 快照 1");
        contains(md, "| 3 | SELinux 状态与策略版本 |", "Markdown 快照 3");
        contains(md, "| 2 | CURRENT_BOOT_VERIFY | 回读确认已恢复 |", "Markdown 回滚 2");
        JSONObject o = new JSONObject(PersistReport.toJson(r));
        eq(3, o.getJSONArray("snapshot").length(), "JSON 快照数");
        eq(2, o.getJSONArray("rollback").length(), "JSON 回滚数");
    }

    private static void testRiskAndDeclarations() {
        String[] risks = {"LOW", "MEDIUM", "HIGH", "CRITICAL"};
        for (String risk : risks) {
            PersistRoute.Result pr = parse(routeJson("risk-" + risk.toLowerCase(), "CURRENT_BOOT",
                    "NONE", "TEMPLATE", risk, false, "[]", "[]", "[]", "[]"));
            check(pr.isValid(), "风险测试路线应有效: " + risk);
            PersistDryRun.Result dr = PersistDryRun.run(pr.route, goodFacts());
            PersistReport.Report r = PersistReport.build(pr, dr, goodFacts(), NOW);
            eq(risk, r.riskLevel, "风险等级保留");
            check(r.riskNote.length() > 0, "风险说明非空");
            contains(r.riskNote, "未经真机验证", "风险说明含未验证声明");
            contains(r.riskNote, "当前没有真实载体/执行器", "风险说明含无执行器声明");
            String joined = String.valueOf(r.declarations);
            contains(joined, "仅推演", "声明仅推演");
            contains(joined, "未真机验证", "声明未验证");
            contains(joined, "模板声明", "模板声明");
            contains(joined, "脱敏声明", "脱敏声明");
            contains(joined, "导出声明", "导出声明");
            contains(joined, "不自动发送、不联网", "不联网声明");
            contains(PersistReport.toMarkdown(r), "## 未验证 / 模板 / 阻塞声明",
                    "Markdown 声明章节");
            contains(PersistReport.toJson(r), "\"riskLevel\": \"" + risk + "\"",
                    "JSON 风险等级");
        }
    }

    private static void testFileNameSafety() {
        eq("dry-route-20251219-170640.md",
                PersistReport.fileName("dry-route", "20251219-170640", "md"), "合法 md 文件名");
        eq("dry-route-20251219-170640.json",
                PersistReport.fileName("dry-route", "20251219-170640", "json"), "合法 json 文件名");
        eq("a-20251219-170640.md",
                PersistReport.fileName("a", "20251219-170640", "md"), "单字符 id 合法");
        eq("a.b-c_d-20251219-170640.md",
                PersistReport.fileName("a.b-c_d", "20251219-170640", "md"), "允许 . _ -");

        String[] badIds = {
                "../evil", "a/b", "a\\b", "A", "", " ", "-abc", "abc-", ".abc", "abc.",
                "a..b/", "route id", "route:1", "0123456789012345678901234567890"
                        + "12345678901234567890123456789012345"
        };
        for (String id : badIds) {
            check(!PersistReport.isSafeId(id), "非法 id 应被拒绝: [" + id + "]");
            eq(null, PersistReport.fileName(id, "20251219-170640", "md"),
                    "非法 id 不得生成文件名: [" + id + "]");
        }
        String[] badTimestamps = {
                null, "", "2025-12-19 17:06:40", "20251219-17064", "20251219-170640/../x",
                "../../20251219-170640", "20251219170640"
        };
        for (String ts : badTimestamps) {
            eq(null, PersistReport.fileName("dry-route", ts, "md"),
                    "非法时间戳不得生成文件名: [" + ts + "]");
        }
        eq(null, PersistReport.fileName("dry-route", "20251219-170640", "txt"),
                "非法扩展名");
        eq(null, PersistReport.fileName("dry-route", "20251219-170640", null),
                "null 扩展名");
        String ts = PersistReport.timestampForFile(NOW);
        check(ts.matches("[0-9]{8}-[0-9]{6}"), "生成的时间戳必须是安全格式: " + ts);
        for (String ext : new String[]{"md", "json"}) {
            String name = PersistReport.fileName("dry-route", ts, ext);
            check(name != null, "生成的文件名应为合法: " + ext);
            check(!name.contains("/") && !name.contains("\\") && !name.contains(".."),
                    "文件名不得含路径分隔符/父目录: " + name);
            check(name.endsWith("." + ext), "扩展名正确: " + name);
        }
    }

    private static void testInvalidInputs() {
        PersistRoute.Result bad = PersistRoute.parse("{\"format\":1}");
        check(bad.route == null, "无效路线解析应无 route");
        PersistDryRun.Result empty = PersistDryRun.run(null, goodFacts());
        eq(null, PersistReport.build(bad, empty, goodFacts(), NOW), "无效路线不生成报告");
        eq(null, PersistReport.build(null, empty, goodFacts(), NOW), "null 结果不生成报告");
        eq(null, PersistReport.build(null, null, null, NOW), "全 null 不生成报告");
        eq("", PersistReport.toMarkdown(null), "null 报告 Markdown 为空");
        eq("", PersistReport.toJson(null), "null 报告 JSON 为空");
    }

    // ------------------------------------------------------------------

    private static PersistRoute.Result parse(String json) {
        return PersistRoute.parse(json);
    }

    private static String routeJson(String id, String scope, String carrier, String evidence,
                                    String risk, boolean reboot, String pre, String steps,
                                    String snapshot, String rollback) {
        return BASE.replace("@ID@", id).replace("@SCOPE@", scope)
                .replace("@CARRIER@", carrier).replace("@EV@", evidence)
                .replace("@RISK@", risk).replace("@REBOOT@", reboot ? "true" : "false")
                .replace("@KERNEL@", ANY_KERNEL).replace("@PREC@", pre)
                .replace("@STEPS@", steps).replace("@SNAPSHOT@", snapshot)
                .replace("@ROLLBACK@", rollback);
    }

    private static PersistDryRun.Facts goodFacts() {
        PersistDryRun.Facts f = new PersistDryRun.Facts();
        f.kernelRelease = "6.1.145-android14-11-g0c3d559bcd85";
        f.kmi = "android14-6.1";
        f.patchState = "UNPATCHED";
        f.soc = "SM8650";
        f.blState = "green";
        f.gki = "TRUE";
        f.bootGuardState = "CLEAN";
        f.bootId = BOOT_ID;
        f.channelStatus.put("ROOTD", "UNAVAILABLE");
        f.channelStatus.put("SHIZUKU_SU", "UNAVAILABLE");
        f.channelStatus.put("DIRECT_SU", "AVAILABLE");
        f.channelStatus.put("SHIZUKU_SHELL", "UNAVAILABLE");
        f.modulesReadable = true;
        return f;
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
