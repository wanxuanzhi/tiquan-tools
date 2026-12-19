package com.dsh.perf.root;

import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * v0.31 持久化 Dry-Run 纯逻辑测试：冷启动阻断、内核/通道/模块/条件、
 * USER_CONFIRM、步骤只模拟不执行。不读设备、不执行任何 shell。
 */
public class PersistDryRunTest {
    private static final String TEMPLATE_DIR = "assets/persist/templates/";
    private static final String ANY_KERNEL =
            "{\"release\":\"ANY\",\"kmi\":\"ANY\",\"patch\":\"ANY\",\"soc\":\"ANY\","
                    + "\"bl\":\"ANY\",\"gki\":\"ANY\"}";
    private static final String MATCH_KERNEL =
            "{\"release\":\"6.1.*\",\"kmi\":\"android14-6.1\",\"patch\":\"UNPATCHED\","
                    + "\"soc\":\"SM8650\",\"bl\":\"green\",\"gki\":\"TRUE\"}";
    private static final String BASE =
            "{\"format\":1,\"id\":\"dry-route\",\"version\":1,"
                    + "\"title\":{\"zh\":\"演练\",\"en\":\"Dry Run\"},"
                    + "\"summary\":\"演练路线\","
                    + "\"scope\":\"@SCOPE@\",\"carrier\":\"@CARRIER@\","
                    + "\"evidenceLevel\":\"@EV@\",\"risk\":\"LOW\","
                    + "\"requiresRoot\":false,\"requiresReboot\":@REBOOT@,"
                    + "\"kernel\":@KERNEL@,\"sources\":[],"
                    + "\"preconditions\":@PREC@,\"steps\":@STEPS@,"
                    + "\"snapshot\":[],\"rollback\":[],\"monitor\":[],\"signature\":null}";

    private static int checks = 0;

    public static void main(String[] args) throws Exception {
        testColdBootAlwaysBlocked();
        testEvidenceLevels();
        testKernelChecks();
        testChannels();
        testModulesAndFiles();
        testBootConditions();
        testScopeCarrier();
        testUserConfirmNeverPasses();
        testStepsAreSimulatedOnly();
        testBuiltInTemplates();
        System.out.println("PersistDryRunTest: " + checks + " checks passed");
    }

    // ------------------------------------------------------------------

    private static void testColdBootAlwaysBlocked() {
        PersistDryRun.Result r = run(route("COLD_BOOT", "KERNEL_MODULE", "TEMPLATE",
                true, ANY_KERNEL, "[]", "[]"), goodFacts());
        check(r.blocked, "COLD_BOOT 必须阻断");
        PersistDryRun.Item scope = find(r, "作用域", "scope");
        eq(PersistDryRun.Status.FAIL, scope.status, "COLD_BOOT scope 状态");
        contains(scope.reason, "KernelSU 为临时 late-load", "冷启动阻断原因");
        contains(scope.reason, "重启后不会自动获得 Root", "冷启动阻断原因");
        contains(String.valueOf(r.notes), "仅模板/契约，未真机验证", "未验证声明");
        contains(String.valueOf(r.notes), "不执行任何 shell", "无执行器声明");
        contains(String.valueOf(r.notes), "USER_CONFIRM", "USER_CONFIRM 声明");
        check(r.summary.contains("存在阻断项"), "摘要应说明阻断");
    }

    private static void testEvidenceLevels() {
        PersistDryRun.Result tpl = run(route("CURRENT_BOOT", "NONE", "TEMPLATE",
                false, ANY_KERNEL, "[]", "[]"), goodFacts());
        PersistDryRun.Item ev = find(tpl, "证据", "evidence");
        eq(PersistDryRun.Status.WAIT, ev.status, "TEMPLATE 证据等级");
        contains(ev.reason, "仅模板/契约，未真机验证", "TEMPLATE 未验证说明");
        check(!tpl.blocked && tpl.waiting, "TEMPLATE 不应算全通过");

        PersistDryRun.Result doc = run(route("CURRENT_BOOT", "NONE", "DOCUMENTED",
                false, ANY_KERNEL, "[]", "[]"), goodFacts());
        eq(PersistDryRun.Status.WAIT, find(doc, "证据", "evidence").status,
                "DOCUMENTED 证据等级");
        check(!doc.blocked && doc.waiting, "DOCUMENTED 不应算全通过");

        PersistDryRun.Result blocked = run(route("CURRENT_BOOT", "NONE", "BLOCKED",
                false, ANY_KERNEL, "[]", "[]"), goodFacts());
        eq(PersistDryRun.Status.FAIL, find(blocked, "证据", "evidence").status,
                "BLOCKED 证据等级");
        check(blocked.blocked, "BLOCKED 必须阻断");
    }

    private static void testKernelChecks() {
        PersistDryRun.Result all = run(route("CURRENT_BOOT", "NONE", "TEMPLATE",
                false, MATCH_KERNEL, "[]", "[]"), goodFacts());
        int kernelItems = 0;
        for (PersistDryRun.Item it : all.items) {
            if ("内核".equals(it.group)) {
                kernelItems++;
                eq(PersistDryRun.Status.PASS, it.status, "内核项应通过：" + it.key);
            }
        }
        eq(6, kernelItems, "内核检查项数量");
        check(!all.blocked, "全部内核匹配不应阻断");

        String[][] mismatches = {
                {"release", "5.10.*"},
                {"kmi", "android13-5.15"},
                {"patch", "PATCHED"},
                {"soc", "SM8450"},
                {"bl", "orange"},
                {"gki", "FALSE"}
        };
        for (String[] m : mismatches) {
            String kernel = MATCH_KERNEL.replace("\"" + m[0] + "\":\""
                    + valueIn(MATCH_KERNEL, m[0]) + "\"",
                    "\"" + m[0] + "\":\"" + m[1] + "\"");
            check(!kernel.equals(MATCH_KERNEL), "测试应成功替换 " + m[0]);
            PersistDryRun.Result r = run(route("CURRENT_BOOT", "NONE", "TEMPLATE",
                    false, kernel, "[]", "[]"), goodFacts());
            PersistDryRun.Item it = find(r, "内核", m[0]);
            eq(PersistDryRun.Status.FAIL, it.status, "内核不匹配应失败：" + m[0]);
            check(r.blocked, "内核不匹配应阻断：" + m[0]);
        }

        // patchState 未知时只能 WAIT，不能猜成通过或失败。
        PersistDryRun.Facts unknownPatch = goodFacts();
        unknownPatch.patchState = "UNKNOWN";
        PersistDryRun.Result patchWait = run(route("CURRENT_BOOT", "NONE", "TEMPLATE",
                false, MATCH_KERNEL, "[]", "[]"), unknownPatch);
        eq(PersistDryRun.Status.WAIT, find(patchWait, "内核", "patch").status,
                "patch 未知应 WAIT");
        check(!patchWait.blocked, "patch 未知不应阻断（但等待）");

        // 未采集到内核版本时 release 也只能 WAIT。
        PersistDryRun.Facts noKernel = goodFacts();
        noKernel.kernelRelease = "";
        PersistDryRun.Result releaseWait = run(route("CURRENT_BOOT", "NONE", "TEMPLATE",
                false, "{\"release\":\"6.1.*\",\"kmi\":\"ANY\",\"patch\":\"ANY\",\"soc\":\"ANY\","
                        + "\"bl\":\"ANY\",\"gki\":\"ANY\"}", "[]", "[]"), noKernel);
        eq(PersistDryRun.Status.WAIT, find(releaseWait, "内核", "release").status,
                "release 未知应 WAIT");
        check(!releaseWait.blocked, "release 未知不应阻断");
    }

    private static void testChannels() {
        String rootPre = "[{\"type\":\"CHANNEL_AVAILABLE\",\"arg\":\"ROOT\",\"detail\":\"需要 Root 通道\"}]";
        PersistRoute.Route route = route("CURRENT_BOOT", "NONE", "TEMPLATE", false,
                ANY_KERNEL, rootPre, "[]");

        PersistDryRun.Result ok = run(route, goodFacts());
        PersistDryRun.Item pass = find(ok, "条件", "CHANNEL_AVAILABLE");
        eq(PersistDryRun.Status.PASS, pass.status, "存在可用 Root 通道应通过");
        contains(pass.reason, "DIRECT_SU=AVAILABLE", "通道详情");
        check(!ok.blocked, "通道可用不应阻断");

        PersistDryRun.Facts none = goodFacts();
        none.channelStatus.put("DIRECT_SU", "UNAVAILABLE");
        none.channelStatus.put("SHIZUKU_SU", "UNAVAILABLE");
        none.channelStatus.put("ROOTD", "UNAVAILABLE");
        PersistDryRun.Result fail = run(route, none);
        eq(PersistDryRun.Status.FAIL, find(fail, "条件", "CHANNEL_AVAILABLE").status,
                "无 Root 通道应失败");
        check(fail.blocked, "无 Root 通道应阻断");

        // 只有降级 shell，不算 Root 通道。
        PersistDryRun.Facts shellOnly = goodFacts();
        shellOnly.channelStatus.put("DIRECT_SU", "UNAVAILABLE");
        shellOnly.channelStatus.put("SHIZUKU_SU", "UNAVAILABLE");
        shellOnly.channelStatus.put("ROOTD", "UNAVAILABLE");
        shellOnly.channelStatus.put("SHIZUKU_SHELL", "AVAILABLE");
        PersistDryRun.Result shellR = run(route, shellOnly);
        eq(PersistDryRun.Status.FAIL, find(shellR, "条件", "CHANNEL_AVAILABLE").status,
                "仅 Shizuku shell 不算 Root");

        // 未探测/探测失败只能 WAIT。
        PersistDryRun.Facts unknown = goodFacts();
        unknown.channelStatus.put("DIRECT_SU", "UNKNOWN");
        unknown.channelStatus.put("SHIZUKU_SU", "UNAVAILABLE");
        unknown.channelStatus.put("ROOTD", "UNAVAILABLE");
        PersistDryRun.Result waitR = run(route, unknown);
        eq(PersistDryRun.Status.WAIT, find(waitR, "条件", "CHANNEL_AVAILABLE").status,
                "通道 UNKNOWN 应 WAIT");
        check(!waitR.blocked && waitR.waiting, "通道未知不应算通过");

        PersistDryRun.Facts failedProbe = goodFacts();
        failedProbe.channelStatus.put("DIRECT_SU", "COMMAND_FAILED");
        failedProbe.channelStatus.put("SHIZUKU_SU", "UNAVAILABLE");
        failedProbe.channelStatus.put("ROOTD", "UNAVAILABLE");
        eq(PersistDryRun.Status.WAIT,
                find(run(route, failedProbe), "条件", "CHANNEL_AVAILABLE").status,
                "通道 COMMAND_FAILED 应 WAIT");

        // 指定具体通道（非 ROOT 聚合）。
        String suPre = "[{\"type\":\"CHANNEL_AVAILABLE\",\"arg\":\"SHIZUKU_SU\",\"detail\":\"d\"}]";
        PersistRoute.Route suRoute = route("CURRENT_BOOT", "NONE", "TEMPLATE", false,
                ANY_KERNEL, suPre, "[]");
        PersistDryRun.Facts su = goodFacts();
        su.channelStatus.put("SHIZUKU_SU", "AVAILABLE");
        eq(PersistDryRun.Status.PASS,
                find(run(suRoute, su), "条件", "CHANNEL_AVAILABLE").status,
                "指定 SHIZUKU_SU 可用应通过");
    }

    private static void testModulesAndFiles() {
        String modulePre = "[{\"type\":\"MODULE_PRESENT\",\"arg\":\"example-module\",\"detail\":\"d\"}]";
        PersistRoute.Route route = route("CURRENT_BOOT", "NONE", "TEMPLATE", false,
                ANY_KERNEL, modulePre, "[]");

        PersistDryRun.Facts present = goodFacts();
        present.modules.add("example-module");
        eq(PersistDryRun.Status.PASS,
                find(run(route, present), "条件", "MODULE_PRESENT").status,
                "模块存在应通过");

        PersistDryRun.Facts missing = goodFacts();
        PersistDryRun.Result missingR = run(route, missing);
        eq(PersistDryRun.Status.FAIL, find(missingR, "条件", "MODULE_PRESENT").status,
                "模块缺失应失败");
        check(missingR.blocked, "模块缺失应阻断");

        PersistDryRun.Facts unreadable = goodFacts();
        unreadable.modulesReadable = false;
        eq(PersistDryRun.Status.WAIT,
                find(run(route, unreadable), "条件", "MODULE_PRESENT").status,
                "模块目录不可读应 WAIT");

        String filePre = "[{\"type\":\"FILE_EXISTS\",\"arg\":\"/data/adb/modules/example-module\","
                + "\"detail\":\"d\"}]";
        PersistRoute.Route fileRoute = route("CURRENT_BOOT", "NONE", "TEMPLATE", false,
                ANY_KERNEL, filePre, "[]");
        PersistDryRun.Facts exists = goodFacts();
        exists.fileExists.add("/data/adb/modules/example-module");
        eq(PersistDryRun.Status.PASS, find(run(fileRoute, exists), "条件", "FILE_EXISTS").status,
                "文件存在应通过");
        PersistDryRun.Result noFile = run(fileRoute, goodFacts());
        eq(PersistDryRun.Status.FAIL, find(noFile, "条件", "FILE_EXISTS").status,
                "文件不存在应失败");
        check(noFile.blocked, "文件不存在应阻断");
    }

    private static void testBootConditions() {
        String bootIdPre = "[{\"type\":\"BOOT_ID_MATCH\",\"arg\":\"0123456789ab\",\"detail\":\"d\"}]";
        PersistRoute.Route bootRoute = route("CURRENT_BOOT", "NONE", "TEMPLATE", false,
                ANY_KERNEL, bootIdPre, "[]");
        eq(PersistDryRun.Status.PASS,
                find(run(bootRoute, goodFacts()), "条件", "BOOT_ID_MATCH").status,
                "boot_id 前缀匹配应通过");

        PersistDryRun.Facts bootMismatch = goodFacts();
        bootMismatch.bootId = "ffffffffffffffffffffffffffffffff";
        eq(PersistDryRun.Status.FAIL,
                find(run(bootRoute, bootMismatch), "条件", "BOOT_ID_MATCH").status,
                "boot_id 不匹配应失败");

        PersistDryRun.Facts bootUnknown = goodFacts();
        bootUnknown.bootId = "";
        eq(PersistDryRun.Status.WAIT,
                find(run(bootRoute, bootUnknown), "条件", "BOOT_ID_MATCH").status,
                "boot_id 未知应 WAIT");

        String anyBootPre = "[{\"type\":\"BOOT_ID_MATCH\",\"arg\":\"ANY\",\"detail\":\"d\"}]";
        PersistRoute.Route anyBoot = route("CURRENT_BOOT", "NONE", "TEMPLATE", false,
                ANY_KERNEL, anyBootPre, "[]");
        eq(PersistDryRun.Status.PASS,
                find(run(anyBoot, bootUnknown), "条件", "BOOT_ID_MATCH").status,
                "BOOT_ID_MATCH ANY 应通过");

        String guardCleanPre = "[{\"type\":\"BOOT_GUARD_STATE\",\"arg\":\"CLEAN\",\"detail\":\"d\"}]";
        PersistRoute.Route guardRoute = route("CURRENT_BOOT", "NONE", "TEMPLATE", false,
                ANY_KERNEL, guardCleanPre, "[]");
        eq(PersistDryRun.Status.PASS,
                find(run(guardRoute, goodFacts()), "条件", "BOOT_GUARD_STATE").status,
                "Boot Guard CLEAN 匹配应通过");
        PersistDryRun.Facts safeMode = goodFacts();
        safeMode.bootGuardState = "SAFE_MODE";
        PersistDryRun.Result safeR = run(guardRoute, safeMode);
        eq(PersistDryRun.Status.FAIL, find(safeR, "条件", "BOOT_GUARD_STATE").status,
                "Boot Guard SAFE_MODE 不满足 CLEAN 应失败");
        check(safeR.blocked, "Boot Guard 不满足应阻断");
        PersistDryRun.Facts guardUnknown = goodFacts();
        guardUnknown.bootGuardState = "";
        eq(PersistDryRun.Status.WAIT,
                find(run(guardRoute, guardUnknown), "条件", "BOOT_GUARD_STATE").status,
                "Boot Guard 未知应 WAIT");

        String anyGuardPre = "[{\"type\":\"BOOT_GUARD_STATE\",\"arg\":\"ANY\",\"detail\":\"d\"}]";
        PersistRoute.Route anyGuard = route("CURRENT_BOOT", "NONE", "TEMPLATE", false,
                ANY_KERNEL, anyGuardPre, "[]");
        eq(PersistDryRun.Status.PASS,
                find(run(anyGuard, guardUnknown), "条件", "BOOT_GUARD_STATE").status,
                "BOOT_GUARD_STATE ANY 应通过");
    }

    private static void testScopeCarrier() {
        PersistDryRun.Result warm = run(route("WARM_REBOOT", "KERNEL_MODULE", "TEMPLATE",
                true, ANY_KERNEL, "[]", "[]"), goodFacts());
        eq(PersistDryRun.Status.PASS, find(warm, "作用域", "scope").status,
                "WARM_REBOOT + KERNEL_MODULE + requiresReboot=true 应自洽");
        check(!warm.blocked, "自洽的声明不应被作用域阻断");

        PersistDryRun.Result noCarrier = run(route("WARM_REBOOT", "NONE", "TEMPLATE",
                true, ANY_KERNEL, "[]", "[]"), goodFacts());
        eq(PersistDryRun.Status.FAIL, find(noCarrier, "作用域", "scope").status,
                "carrier=NONE 跨重启应失败");
        contains(find(noCarrier, "作用域", "scope").reason, "carrier=NONE", "无载体原因");
        check(noCarrier.blocked, "无载体应阻断");

        PersistDryRun.Result currentReboot = run(route("CURRENT_BOOT", "NONE", "TEMPLATE",
                true, ANY_KERNEL, "[]", "[]"), goodFacts());
        eq(PersistDryRun.Status.FAIL, find(currentReboot, "作用域", "scope").status,
                "CURRENT_BOOT 且 requiresReboot=true 应失败");

        PersistDryRun.Result warmNoReboot = run(route("WARM_REBOOT", "KERNEL_MODULE", "TEMPLATE",
                false, ANY_KERNEL, "[]", "[]"), goodFacts());
        eq(PersistDryRun.Status.FAIL, find(warmNoReboot, "作用域", "scope").status,
                "跨重启但 requiresReboot=false 应失败");

        PersistDryRun.Result current = run(route("CURRENT_BOOT", "NONE", "TEMPLATE",
                false, ANY_KERNEL, "[]", "[]"), goodFacts());
        eq(PersistDryRun.Status.PASS, find(current, "作用域", "scope").status,
                "CURRENT_BOOT + NONE 应通过");
    }

    private static void testUserConfirmNeverPasses() {
        String pre = "[{\"type\":\"USER_CONFIRM\",\"arg\":\"REQUIRED\",\"detail\":\"必须确认\"}]";
        PersistDryRun.Result r = run(route("CURRENT_BOOT", "NONE", "TEMPLATE", false,
                ANY_KERNEL, pre, "[]"), goodFacts());
        PersistDryRun.Item it = find(r, "条件", "USER_CONFIRM");
        eq(PersistDryRun.Status.WAIT, it.status, "USER_CONFIRM 只能 WAIT");
        check(!r.blocked, "USER_CONFIRM WAIT 不应变成阻断");
        check(r.waiting, "WAIT 应让结果处于等待");
        check(!r.summary.contains("全部通过"), "WAIT 不能算全部通过");
        contains(r.summary, "WAIT", "摘要应说明 WAIT");
        contains(it.reason, "WAIT 不算通过", "USER_CONFIRM 说明");
        check(r.passCount + r.failCount + r.waitCount + r.simCount == r.items.size(),
                "计数应覆盖所有条目");
    }

    private static void testStepsAreSimulatedOnly() {
        String steps = "["
                + "{\"adapter\":\"CHANNEL_PROBE\",\"label\":\"探测\"},"
                + "{\"adapter\":\"CAPABILITY_APPLY\",\"label\":\"应用能力\",\"note\":\"仅声明\"},"
                + "{\"adapter\":\"CAPABILITY_ROLLBACK\",\"label\":\"回滚能力\"}"
                + "]";
        PersistDryRun.Result r = run(route("CURRENT_BOOT", "NONE", "TEMPLATE", false,
                ANY_KERNEL, "[]", steps), goodFacts());
        int n = 0;
        boolean applySeen = false;
        for (PersistDryRun.Item it : r.items) {
            if (!"步骤".equals(it.group)) continue;
            n++;
            eq(PersistDryRun.Status.SIM, it.status, "步骤只能是 SIM：" + it.key);
            contains(it.reason, "不会执行", "步骤必须说明不执行");
            contains(it.reason, "shell", "步骤必须说明不执行 shell");
            if ("CAPABILITY_APPLY".equals(it.key)) {
                applySeen = true;
                contains(it.reason, "仅声明", "步骤 note 应展示");
            }
        }
        eq(3, n, "步骤条目数量");
        eq(3, r.simCount, "SIM 计数");
        check(applySeen, "应包含 CAPABILITY_APPLY 的模拟步骤");
        check(!r.blocked && r.waiting, "没有真实执行器时只能是模拟/等待");
        contains(r.summary, "模拟 3", "摘要应显示模拟步骤数");
        contains(String.valueOf(r.notes), "不执行任何 shell、挂载或写文件", "整体无执行器声明");
    }

    private static void testBuiltInTemplates() throws Exception {
        String[] files = {"dirtyfrag-lkm.json", "dfreroot-systemuid.json"};
        for (String f : files) {
            byte[] raw = Files.readAllBytes(Paths.get(TEMPLATE_DIR + f));
            PersistRoute.Result pr = PersistRoute.parse(raw);
            check(pr.isValid(), "模板必须可解析: " + f + " " + pr.errors);
            PersistDryRun.Result r = run(pr.route, goodFacts());
            check(r.blocked, "BLOCKED/COLD_BOOT 模板必须阻断: " + f);
            eq(PersistDryRun.Status.FAIL, find(r, "作用域", "scope").status,
                    "模板 scope 必须阻断: " + f);
            eq(PersistDryRun.Status.FAIL, find(r, "证据", "evidence").status,
                    "BLOCKED 模板证据项必须失败: " + f);
            eq(pr.route.steps.size(), r.simCount, "模板所有步骤只能模拟: " + f);
            for (PersistDryRun.Item it : r.items) {
                check(it.reason.length() > 0, "每条结果都应有原因: " + it.label);
                check(it.hint.length() > 0, "每条结果都应有下一步建议: " + it.label);
            }
        }
    }

    // ------------------------------------------------------------------

    private static PersistRoute.Route route(String scope, String carrier, String evidence,
                                            boolean reboot, String kernel, String pre, String steps) {
        String json = BASE.replace("@SCOPE@", scope).replace("@CARRIER@", carrier)
                .replace("@EV@", evidence)
                .replace("@REBOOT@", reboot ? "true" : "false")
                .replace("@KERNEL@", kernel)
                .replace("@PREC@", pre)
                .replace("@STEPS@", steps);
        PersistRoute.Result r = PersistRoute.parse(json);
        if (!r.isValid()) throw new AssertionError("测试路线构造失败: " + r.errors + "\n" + json);
        return r.route;
    }

    private static PersistDryRun.Result run(PersistRoute.Route route, PersistDryRun.Facts facts) {
        return PersistDryRun.run(route, facts);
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
        f.bootId = "0123456789abcdef0123456789abcdef";
        f.channelStatus.put("ROOTD", "UNAVAILABLE");
        f.channelStatus.put("SHIZUKU_SU", "UNAVAILABLE");
        f.channelStatus.put("DIRECT_SU", "AVAILABLE");
        f.channelStatus.put("SHIZUKU_SHELL", "UNAVAILABLE");
        f.modulesReadable = true;
        return f;
    }

    private static PersistDryRun.Item find(PersistDryRun.Result r, String group, String key) {
        for (PersistDryRun.Item it : r.items) {
            if (group.equals(it.group) && key.equals(it.key)) return it;
        }
        throw new AssertionError("找不到结果项 group=" + group + " key=" + key);
    }

    private static String valueIn(String kernel, String field) {
        String needle = "\"" + field + "\":\"";
        int i = kernel.indexOf(needle);
        if (i < 0) throw new AssertionError("找不到内核字段 " + field);
        int start = i + needle.length();
        int end = kernel.indexOf('"', start);
        return kernel.substring(start, end);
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
