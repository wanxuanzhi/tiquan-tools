package com.dsh.perf.root;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 离线诊断器主机测试；只使用真实 assets，不联网、不调用模型。 */
public final class DiagEngineTest {
    private static int checks = 0;
    private static DiagEngine engine;
    private static String rulesText;

    public static void main(String[] args) throws Exception {
        File root = new File(args.length > 0 ? args[0] : ".");
        File rulesFile = new File(root, "assets/diag/rules.tsv");
        check(rulesFile.isFile(), "缺少 assets/diag/rules.tsv");
        rulesText = readUtf8(rulesFile);
        engine = DiagEngine.load(rulesText);

        testRuleMatrix();
        testClassification();
        testAllCausesHaveSamples();
        testVendorNodeDenial();
        testPriorityOrderAndStability();
        testParserBoundaries();
        testUnknownAndStability();
        testFeatureHash();
        testAdviceIsReadOnly();
        testRedaction();
        testMemory();
        testProfileMatcher();
        testReleaseParser();

        System.out.println("DiagEngineTest: " + checks + " 项通过");
    }

    private static void testRuleMatrix() {
        check(engine.ruleCount() >= 500, "规则数应 >= 500，实际 " + engine.ruleCount());
        check(engine.invalidRuleCount() == 0, "存在无效规则 " + engine.invalidRuleCount());
        String[] cats = {"dmesg", "logcat", "selinux", "exit", "mount",
                "permission", "engine", "patch", "su", "module"};
        for (String c : cats) {
            check(engine.ruleCount(c) > 0, "分类缺少规则：" + c);
        }
        // 每行必须 8 列、ID 唯一且连续
        String[] lines = rulesText.split("\n", -1);
        int expectId = 1;
        for (String line : lines) {
            if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
            if (line.trim().length() == 0 || line.trim().startsWith("#")) continue;
            String[] f = line.split("\t", -1);
            check(f.length == 8, "规则行不是 8 列：" + line);
            check(f[0].equals("D" + three(expectId)), "规则 ID 不连续：" + f[0]);
            expectId++;
            check(DiagEngine.isKnownCause(f[2]), "未知 cause：" + f[2]);
            int p = 0;
            try { p = Integer.parseInt(f[3]); } catch (Throwable ignored) {}
            check(p >= 1 && p <= 5, "priority 越界：" + line);
        }
        check(expectId - 1 == engine.ruleCount(), "有效行数与引擎规则数不一致");
    }

    private static String three(int n) {
        if (n < 10) return "00" + n;
        if (n < 100) return "0" + n;
        return String.valueOf(n);
    }

    private static void testClassification() {
        expect("avc: denied { read } for pid=1234 comm=\"ksud\" name=\"kallsyms\" "
                        + "scontext=u:r:untrusted_app:s0 tcontext=u:object_r:system_file:s0 tclass=file permissive=0",
                DiagEngine.SELINUX, "SELinux avc 拒绝");
        expect("insmod: failed: Unknown symbol kallsyms_lookup_name (err -2)",
                DiagEngine.SYMBOL, "内核符号缺失");
        expect("module verification failed: signature and/or required key missing",
                DiagEngine.DRIVER, "内核模块校验失败");
        expect("mount: '/data/adb/modules'->'/': failed: Read-only file system",
                DiagEngine.MOUNT, "只读文件系统挂载失败");
        expect("ksud: setenforce: Operation not permitted (errno 1)",
                DiagEngine.PERM, "权限不足");
        expect("exec format error: incompatible ELF machine for this kernel",
                DiagEngine.DRIVER, "ELF/驱动不匹配");

        DiagEngine.Report r = engine.analyze(
                "avc: denied { open } scontext=u:r:untrusted_app:s0 tclass=file permissive=0\n"
                        + "ksud: mount failed: Permission denied");
        check(r.findings.size() >= 1 && r.findings.size() <= 4, "findings 数量应受限");
        check(r.causeSummary.size() > 0, "应有原因分布");
        check(r.next.length() > 0, "应有下一步顺序");
        check(r.advice.length() > 0, "应有修复建议");
        check(r.scannedRules == engine.ruleCount(), "scannedRules 应等于规则数");
        // 相同 cause 的主因不重复出现在 distinct findings 中
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        for (DiagEngine.Finding f : r.findings) {
            check(seen.add(f.cause), "findings 中 cause 重复：" + f.cause);
            check(f.score > 0, "命中分数应大于 0");
            check(f.excerpt.length() > 0, "命中应带摘录");
        }
    }

    private static void testAllCausesHaveSamples() {
        expect("GhostLock: no suitable offset for kernel", DiagEngine.OFFSET, "offset 不匹配");
        expect("insmod: failed: Unknown symbol foo (err -2)", DiagEngine.SYMBOL, "符号缺失");
        expect("avc: denied { read } for comm=\"x\" scontext=u:r:untrusted_app:s0 "
                        + "tcontext=u:object_r:system_file:s0 tclass=file permissive=0",
                DiagEngine.SELINUX, "SELinux 拒绝");
        expect("GhostLock: exploit succeeded", DiagEngine.FIXED, "补丁已修/已成功");
        expect("open /data/local/tmp/x failed: Permission denied", DiagEngine.PERM, "权限不足");
        expect("module verification failed: signature and/or required key missing",
                DiagEngine.DRIVER, "驱动/内核不匹配");
        expect("mount: '/data/adb/modules'->'/': failed: Read-only file system",
                DiagEngine.MOUNT, "挂载失败");
        expect("patch does not apply", DiagEngine.PATCH_CONFLICT, "补丁冲突");
        expect("open /proc/oplus_boost failed: Permission denied", DiagEngine.VENDOR,
                "厂商节点拒绝");
    }

    private static void testVendorNodeDenial() {
        String[] samples = {
                "open /proc/oplus_boost failed: Permission denied",
                "E/oplus_sensor: write /proc/oplus_boost fail, Permission denied",
                "init: failed to open /vendor/etc/sensor.conf: Permission denied",
                "vendor_init: Permission denied",
                "strace: openat(AT_FDCWD, \"/sys/kernel/msm_perf\", O_WRONLY) = -1 EACCES (Permission denied)",
                "vendor: node /proc/game_opt denied",
                "msm_perf: ioctl /proc/msm_perf node denied",
                "E/msm_perf: /proc/msm_perf Permission denied",
        };
        for (String sample : samples) {
            expect(sample, DiagEngine.VENDOR, "厂商节点拒绝样本：" + sample);
        }
        check(engine.ruleCount("permission") >= 40, "permission 分类规则应较完整");
        check(engine.causeRuleCount(DiagEngine.VENDOR) >= 20,
                "VENDOR 原因规则应 >= 20，实际 " + engine.causeRuleCount(DiagEngine.VENDOR));
        DiagEngine.Report r = engine.analyze(
                "open /proc/oplus_boost failed: Permission denied\n"
                        + "avc: denied { read } tclass=file permissive=0");
        check(r.findings.size() >= 1, "混合日志应有命中");
        // SELinux 拒绝与厂商节点拒绝同时出现时，两个原因都应进入候选，不能互相吞掉。
        boolean hasVendor = false, hasSelinux = false;
        for (DiagEngine.Finding f : r.findings) {
            if (DiagEngine.VENDOR.equals(f.cause)) hasVendor = true;
            if (DiagEngine.SELINUX.equals(f.cause)) hasSelinux = true;
        }
        check(hasVendor && hasSelinux, "混合日志应同时保留 VENDOR 与 SELINUX 候选");
    }

    private static void testPriorityOrderAndStability() throws Exception {
        String tsv = "# 优先级与稳定排序\n"
                + "T1\tlogcat\tPERM\t2\talpha_needle\talpha|beta\t低优先级建议\t步骤低\n"
                + "T2\tlogcat\tPERM\t5\talpha_needle\talpha|beta\t高优先级建议\t步骤高\n"
                + "T3\tlogcat\tPERM\t2\talpha_needle\talpha|beta\t同级建议\t步骤同\n"
                + "T4\tlogcat\tDRIVER\t5\talpha_needle\talpha|beta\t另一原因\t步骤另一\n";
        DiagEngine e = DiagEngine.load(tsv);
        check(e.ruleCount() == 4, "优先级测试规则数错误");
        DiagEngine.Report first = e.analyze("alpha_needle");
        check(first.matchedRules == 4, "所有规则都应命中，实际 " + first.matchedRules);
        check(first.findings.size() >= 2, "不同原因应各自保留一条");
        // T2 与 T4 同为优先级 5、同正则同关键词，必须按 ruleId 稳定排序。
        check("T2".equals(first.findings.get(0).ruleId), "最高分同级应按 ruleId 排序");
        check(first.findings.get(1).priority == 5 || first.findings.get(1).priority <= 5,
                "findings 应按分数/优先级降序");
        for (int i = 1; i < first.findings.size(); i++) {
            DiagEngine.Finding a = first.findings.get(i - 1);
            DiagEngine.Finding b = first.findings.get(i);
            boolean ordered = a.score > b.score
                    || (a.score == b.score && a.priority > b.priority)
                    || (a.score == b.score && a.priority == b.priority
                    && a.ruleId.compareTo(b.ruleId) <= 0);
            check(ordered, "findings 排序不稳定：" + a.ruleId + " / " + b.ruleId);
        }
        DiagEngine.Report second = e.analyze("alpha_needle");
        check(first.cause.equals(second.cause), "重复分析主因应一致");
        check(first.findings.size() == second.findings.size(), "重复分析命中数应一致");
        for (int i = 0; i < first.findings.size(); i++) {
            check(first.findings.get(i).ruleId.equals(second.findings.get(i).ruleId),
                    "重复分析规则顺序应一致");
        }
        // 只有弱关键词、没有正则命中时走关键词兜底，并且仍需稳定排序。
        DiagEngine.Report kw = e.analyze("alpha beta");
        check(kw.matchedRules == 4, "关键词兜底应能命中");
        check(kw.findings.get(0).ruleId.equals("T2"), "关键词兜底也应遵守优先级");
    }

    private static void testParserBoundaries() throws Exception {
        String tsv = "\r\n# comment\r\n"
                + "P1\tdmesg\tDRIVER\t4\tfoo_needle\tfoo|bar\t建议\t步骤一|步骤二\r\n"
                + "P2\tdmesg\tDRIVER\t9\tbad_priority\tbad|priority\t建议\t步骤\n" // 优先级越界
                + "P3\tdmesg\tNOPE\t4\tbad_cause\tbad|cause\t建议\t步骤\n"       // 未知 cause
                + "P4\tdmesg\tDRIVER\t3\tbad_regex(\tbad|regex\t建议\t步骤\n"    // 非法正则
                + "P5\tdmesg\tDRIVER\t3\ttoo_short\tfoo\t建议\n"                   // 列数不足
                + "P6\tdmesg\tDRIVER\t3\tmissing_advice\tfoo|bar\t\t步骤\n"     // 空建议
                + "P1\tdmesg\tDRIVER\t3\tduplicate_id\tfoo|bar\t建议\t步骤\n";  // 重复 ID
        DiagEngine e = DiagEngine.load(tsv);
        check(e.ruleCount() == 1, "边界解析应只保留 1 条有效规则，实际 " + e.ruleCount());
        check(e.invalidRuleCount() == 6, "应记录 6 条无效规则，实际 " + e.invalidRuleCount());
        check(DiagEngine.DRIVER.equals(e.analyze("foo_needle").cause), "有效规则应可匹配");
        check(e.invalidRuleCount() == 6, "匹配后不应修改规则库状态");

        DiagEngine empty = DiagEngine.load((String) null);
        check(empty.ruleCount() == 0 && DiagEngine.UNKNOWN.equals(empty.analyze("x").cause),
                "空/null 规则库应安全返回 UNKNOWN");

        // 输入超长时只保留尾部，仍能命中尾部标记。
        String one = "Q1\tlogcat\tPERM\t3\tTAIL_MARKER\tTAIL_MARKER|x\t建议\t步骤\n";
        DiagEngine small = DiagEngine.load(one);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 600 * 1024; i++) sb.append(' ');
        sb.append("TAIL_MARKER");
        DiagEngine.Report r = small.analyze(sb.toString());
        check(r.matchedRules >= 1, "超长输入应保留尾部并命中");
        check(r.findings.get(0).excerpt.length() <= 240, "摘录应有长度上限");
    }

    private static void testAdviceIsReadOnly() {
        String[] banned = {"setenforce 0", "chmod 777", "rm -rf", "关闭 SELinux",
                "禁用 SELinux", "自动执行", "自动重试", "绕过"};
        String[] lines = rulesText.split("\n", -1);
        for (String line : lines) {
            if (line.trim().length() == 0 || line.trim().startsWith("#")) continue;
            String[] f = line.split("\t", -1);
            if (f.length < 8) continue;
            for (String b : banned) {
                check(f[6].indexOf(b) < 0, "建议含高危/执行性措辞 " + b + "：" + f[0]);
                check(f[7].indexOf(b) < 0, "下一步含高危/执行性措辞 " + b + "：" + f[0]);
            }
        }
    }

    private static void testRedaction() {
        String out = PrivacyRedact.redact("ro.serialno=ABC123XYZ45 imei: 123456789012345 "
                + "android_id=abcdef1234567890 mac aa:bb:cc:dd:ee:ff ip 192.168.1.100");
        check(out.indexOf("ABC123XYZ45") < 0, "序列号未脱敏");
        check(out.indexOf("123456789012345") < 0, "IMEI 未脱敏");
        check(out.indexOf("abcdef1234567890") < 0, "Android ID 未脱敏");
        check(out.indexOf("aa:bb:cc:dd:ee:ff") < 0, "MAC 未脱敏");
        check(out.indexOf("192.168.1.100") < 0, "IPv4 未脱敏");
        check(out.contains("[REDACTED]") && out.contains("[MAC]") && out.contains("[IP]"),
                "脱敏标记缺失：" + out);
        check(PrivacyRedact.redact(null).length() == 0, "null 应安全返回空串");
        check(PrivacyRedact.redact("").length() == 0, "空串应安全返回空串");
        String normal = "failed to mount /vendor: Permission denied";
        check(normal.equals(PrivacyRedact.redact(normal)), "普通日志不应被误改：" + PrivacyRedact.redact(normal));
    }

    private static void testUnknownAndStability() {
        DiagEngine.Report empty = engine.analyze("");
        check(DiagEngine.UNKNOWN.equals(empty.cause), "空输入应为 UNKNOWN");
        check(empty.matchedRules == 0, "空输入不应命中规则");
        DiagEngine.Report nonsense = engine.analyze("lorem ipsum dolor sit amet 12345");
        check(nonsense.findings.size() <= 4, "无意义文本的 findings 过多");
        DiagEngine.Report a = engine.analyze("avc: denied { read } tclass=file permissive=0");
        DiagEngine.Report b = engine.analyze("avc: denied { read } tclass=file permissive=0");
        check(a.cause.equals(b.cause), "重复分析结果应稳定");
        check(a.matchedRules == b.matchedRules, "重复分析命中数应稳定");
    }

    private static void testFeatureHash() {
        long a = DiagEngine.featureMask("avc: denied { read } tclass=file");
        long b = DiagEngine.featureMask("AVC: DENIED { READ } TCLASS=FILE");
        check(a == b, "特征哈希应忽略大小写");
        check(a != 0L, "特征哈希不应为空");
        DiagEngine.Report r = engine.analyze("avc: denied { read } tclass=file");
        check(r.featureHash.length() == 16, "特征哈希应为 16 位十六进制");
    }

    private static void testMemory() {
        LocalMemory m = LocalMemory.empty();
        String dk = "device-abc";
        String p = "6.1.138-android14-11-g0c3d559bcd85-ab14529422";
        m.record(dk, p, "ghostlock", true, 1000L);
        m.record(dk, p, "ghostlock", true, 2000L);
        m.record(dk, p, "ghostlock", false, 3000L);
        check(m.okCount(dk, p) == 2, "成功计数应持久累积");
        check(m.failCount(dk, p) == 1, "失败计数应持久累积");
        check(m.bonusForProfile(dk, p) == 6, "2 成功 1 失败应得 6 分，实际 " + m.bonusForProfile(dk, p));
        check(m.okCount("other", p) == 0, "不同设备键应隔离");
        check(p.equals(m.bestProfile(dk, "ghostlock")), "应能找到本机最佳 profile");
        check(m.display(dk, 8).contains("成功 2 / 失败 1"), "摘要应显示成功失败计数");

        String serialized = m.serialize();
        LocalMemory round = LocalMemory.parse(serialized);
        check(round.okCount(dk, p) == 2 && round.failCount(dk, p) == 1, "序列化往返丢失计数");
        check(LocalMemory.parse("").okCount(dk, p) == 0, "空串应解析为空记忆");
        check(LocalMemory.parse("bad\tline").okCount(dk, p) == 0, "坏行应被忽略");

        m.record(dk, "bad\tprofile\nname", "ghostlock", true, 4000L);
        LocalMemory round2 = LocalMemory.parse(m.serialize());
        check(round2.okCount(dk, "bad profile name") == 1, "字段中的 tab/换行应被清洗");
        for (int i = 0; i < 300; i++) {
            m.record("dev-" + i, "p-" + i, "ghostlock", true, 5000L + i);
        }
        check(LocalMemory.parse(m.serialize()).entriesFor(dk).size() <= 2,
                "条目总数应受限但设备记录不应丢失");
    }

    private static void testProfileMatcher() {
        String cur = "6.1.138-android14-11-g0c3d559bcd85-ab14529422";
        List<String> releases = new ArrayList<String>(Arrays.asList(
                cur,
                "6.1.137-android14-11-g0c3d559bcd85-ab14529422",
                "6.1.138-android15-3-g111111111111-ab99999999",
                "5.15.178-android13-8-00025-g7feb0b0b7cd8-ab14134651",
                "not-a-release"));
        LocalMemory memory = LocalMemory.empty();
        String dk = "dev";
        ProfileMatcher.Result r = ProfileMatcher.rank(cur, releases, "taro", memory, dk);
        check(r.candidates.size() <= ProfileMatcher.MAX_CANDIDATES, "候选应限制数量");
        check(r.candidates.size() >= 3, "应返回多个候选");
        ProfileMatcher.Candidate first = r.candidates.get(0);
        check(first.exact && first.score == 100, "精确候选应排第一且 100 分");
        check(first.confidence.contains("可执行"), "精确候选应标记可执行");
        double prev = 100;
        for (ProfileMatcher.Candidate c : r.candidates) {
            check(!c.exact || c.score == 100, "非精确候选不能伪造精确分");
            check(c.score <= prev, "候选应按分数降序");
            prev = c.score;
            if (!c.exact) check(c.confidence.contains("不可执行"), "非精确候选必须标明不可执行");
        }
        check(r.note.contains("不会") || r.note.contains("精确"), "结果应说明不生成 offset");
        check(r.note.contains("SoC"), "结果应说明 SoC 不参与打分");

        int before = scoreOf(r, "6.1.137-android14-11-g0c3d559bcd85-ab14529422");
        for (int i = 0; i < 3; i++) {
            memory.record(dk, "6.1.137-android14-11-g0c3d559bcd85-ab14529422", "ghostlock", true, i);
        }
        ProfileMatcher.Result r2 = ProfileMatcher.rank(cur, releases, "taro", memory, dk);
        int after = scoreOf(r2, "6.1.137-android14-11-g0c3d559bcd85-ab14529422");
        check(after > before, "本机成功记忆应提高候选分数");
        check(after < 100, "非精确候选不能因记忆达到 100");
        for (ProfileMatcher.Candidate c : r2.candidates) {
            if (c.release.contains("6.1.137")) {
                check(c.reasons.toString().contains("本机记忆"), "记忆加分应有原因");
            }
        }
        ProfileMatcher.Result far = ProfileMatcher.rank(
                cur, Arrays.asList("5.15.178-android13-8-00025-g7feb0b0b7cd8-ab14134651"),
                "", null, dk);
        check(far.candidates.get(0).score < 40, "主/次版本差异大的候选分数应低");
        ProfileMatcher.Result bad = ProfileMatcher.rank("garbage", releases, "", null, dk);
        check(bad.current == null && bad.candidates.isEmpty(), "无法解析且无精确 release 时不应输出候选");
        ProfileMatcher.Result noExact = ProfileMatcher.rank(
                "6.1.200-android14-11-g000000000000-ab1", releases, "", null, dk);
        check(!noExact.hasExact(), "不存在的 release 不应产生 exact");
        check(ProfileMatcher.commonPrefix("abc123", "abc999") == 3, "公共前缀计算错误");
    }

    private static int scoreOf(ProfileMatcher.Result r, String release) {
        for (ProfileMatcher.Candidate c : r.candidates) if (c.release.equals(release)) return c.score;
        return -1;
    }

    private static void testReleaseParser() {
        KernelRelease k = KernelRelease.parse("6.1.138-android14-11-g0c3d559bcd85-ab14529422");
        check(k != null, "标准 release 应可解析");
        check(k.major == 6 && k.minor == 1 && k.patch == 138, "主次补丁版本解析错误");
        check(k.android == 14 && k.build == 11, "Android/构建号解析错误");
        check(k.git.equals("0c3d559bcd85") && k.ab == 14529422, "git/ab 解析错误");
        check(k.structured(), "标准 release 应为 structured");
        KernelRelease simple = KernelRelease.parse("Linux version 5.10.1 (build)");
        check(simple != null && simple.major == 5 && simple.minor == 10 && simple.patch == 1,
                "应能回退解析通用版本");
        check(KernelRelease.parse("") == null, "空串应解析失败");
        check(KernelRelease.parse("abc") == null, "无效文本应解析失败");
    }

    private static void expect(String log, String cause, String what) {
        DiagEngine.Report r = engine.analyze(log);
        if (!cause.equals(r.cause)) {
            StringBuilder sb = new StringBuilder();
            for (DiagEngine.Finding f : r.findings) {
                sb.append("\n  ").append(f.ruleId).append(' ').append(f.cause)
                        .append(" score=").append(f.score).append(" ").append(f.category);
            }
            check(false, what + "：期望 " + cause + "，实际 " + r.cause + sb);
        } else {
            check(true, what);
        }
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    private static String readUtf8(File file) throws IOException {
        Reader in = new InputStreamReader(new FileInputStream(file), "UTF-8");
        try {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[8192];
            int n;
            while ((n = in.read(buf)) > 0) sb.append(buf, 0, n);
            return sb.toString();
        } finally {
            in.close();
        }
    }
}
