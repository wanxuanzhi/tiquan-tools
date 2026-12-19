package com.dsh.perf.root;

import org.json.JSONObject;
import org.json.JSONArray;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 JVM：执行前快照、固定阶段回滚、单步失败继续、幂等、hosts/标签还原、
 * 告警诊断与非法快照拒绝。不读写设备。
 */
public final class CapabilityRollbackTest {
    private static final int SDK = 34;
    private static final String HOSTS = "/system/etc/hosts";
    private static final String AUTH_PKG = "com.example.app";
    private static final String AUTH_PERM = "android.permission.WRITE_SECURE_SETTINGS";
    private static final String SCHED0 =
            "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor";
    private static int checks = 0;

    public static void main(String[] args) {
        testSnapshotCaptureAndFormat3();
        testFixedPhaseOrderAndReverseInsidePhase();
        testStepFailureContinues();
        testIdempotentSecondRollback();
        testHostsRestoreFailureRecorded();
        testHostsContextRestoreFailureRecorded();
        testMountLabelRestoreSuccessAndWarning();
        testReportStoreRotationAndRedaction();
        testIllegalSnapshotRejected();
        System.out.println("CapabilityRollbackTest: " + checks + " 项通过");
    }

    // ------------------------------------------------------------ 快照

    private static void testSnapshotCaptureAndFormat3() {
        Fake f = new Fake();
        String hosts = "127.0.0.1 localhost\n";
        f.files.put(HOSTS, hosts);
        f.modes.put(HOSTS, "644");
        f.owners.put(HOSTS, "0:0");
        f.ctxs.put(HOSTS, "u:object_r:system_file:s0");
        String src = "/data/adb/capability/local.snap.test/etc/hosts.seed";
        f.files.put(src, "10.0.0.1 seed.example.com\n");
        f.modes.put(src, "640");
        f.ctxs.put(src, "u:object_r:adb_data_file:s0");
        f.props.put("debug.dsh.snap", "old");
        f.props.put("ro.debuggable", "1");
        f.files.put(SCHED0, "schedutil");
        f.install(AUTH_PKG, AUTH_PERM, false);

        CapabilityPack pack = pack("local.snap.test",
                prop("debug.dsh.snap", "new"),
                prop("ro.debuggable", "0"),
                sched(SCHED0, "performance"),
                auth(AUTH_PKG, AUTH_PERM),
                mount(src, HOSTS));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(o.ok, "快照测试包应应用成功：" + o.message);
        check(o.snapshot != null, "apply 成功应返回快照引用");
        AppliedPack.Snapshot s = o.snapshot;
        String dir = "/data/adb/capability/local.snap.test/snapshot";
        check(dir.equals(s.dir), "快照目录固定为 /data/adb/capability/<id>/snapshot");
        check((dir + "/hosts.orig").equals(s.hostsFile), "hosts 原始字节应存 snapshot/hosts.orig");
        check(s.hostsSha256.equals(hash(hosts)), "快照记录 hosts 原始字节 SHA-256");
        check("0644".equals(s.hostsMode), "快照记录 hosts 0644 模式");
        check("0:0".equals(s.hostsOwner), "快照记录 hosts owner");
        check("u:object_r:system_file:s0".equals(s.hostsContext), "快照记录 hosts SELinux 上下文");
        check(s.binds.size() == 1, "mount.bind 源文件应进入快照");
        AppliedPack.BindSnapshot b = s.binds.get(0);
        check(src.equals(b.source), "快照记录 bind 源路径");
        check("0640".equals(b.sourceMode), "快照记录 bind 源原始模式");
        check("u:object_r:adb_data_file:s0".equals(b.sourceContext), "快照记录 bind 源原始标签");
        check(hosts.equals(f.files.get(s.hostsFile)), "快照文件保留 hosts 原始字节");
        check("600".equals(f.modes.get(s.hostsFile)), "快照文件应为 root 0600");
        check("0:0".equals(f.owners.get(s.hostsFile)), "快照文件应为 root 拥有");
        check(o.report != null && o.report.ok(), "apply 报告应成功");
        check(o.report.count(CapabilityReport.OK) >= 5, "apply 报告应逐项列出基线对比");
        check(!o.report.toDiagnosticText().contains("old"), "诊断不得包含属性原值");

        CapabilityPack.Action act = pack.actions.get(4);
        check("mount.bind".equals(act.type), "测试包第 5 项为 mount.bind");
        List<AppliedPack.Change> changes = new ArrayList<AppliedPack.Change>(o.changes);
        AppliedPack ap = new AppliedPack("local.snap.test", "测试能力包", "1.0.0", pack.sha256,
                CapabilityExecutor.bootId(), System.currentTimeMillis(), changes, s);
        String json = ap.toJson();
        check(json.contains("\"format\":3"), "带快照记录应序列化为 format 3");
        check(!json.contains("localhost"), "SharedPreferences JSON 不得包含 hosts 原文");
        check(!json.contains("seed.example.com"), "SharedPreferences JSON 不得包含 bind 源内容");
        AppliedPack back = AppliedPack.fromJson(json);
        check(back != null && back.snapshot != null, "format 3 应可往返解析");
        check(back.snapshot.hostsFile.equals(s.hostsFile) && back.snapshot.binds.size() == 1,
                "format 3 快照引用/元数据往返丢失");
        check(back.snapshot.binds.get(0).sourceContext.equals("u:object_r:adb_data_file:s0"),
                "format 3 bind 标签往返丢失");
        // 旧式无快照记录仍按 format 2 序列化，旧 format 2 继续可读。
        AppliedPack legacy = new AppliedPack("local.snap.test", "测试能力包", "1.0.0", pack.sha256,
                CapabilityExecutor.bootId(), System.currentTimeMillis(), changes);
        String oldJson = legacy.toJson();
        check(oldJson.contains("\"format\":2"), "无快照记录保持 format 2 兼容语义");
        AppliedPack oldBack = AppliedPack.fromJson(oldJson);
        check(oldBack != null && oldBack.snapshot == null, "format 2 旧记录继续可读");
    }

    // ------------------------------------------------------------ 阶段顺序

    private static void testFixedPhaseOrderAndReverseInsidePhase() {
        Fake f = new Fake();
        String src = "/data/adb/capability/local.order.test/etc/hosts.seed";
        f.files.put(HOSTS, "127.0.0.1 localhost\n");
        f.files.put(src, "10.0.0.2 order.example.com\n");
        f.modes.put(src, "0640");
        f.ctxs.put(src, "u:object_r:adb_data_file:s0");
        f.props.put("debug.dsh.a", "oldA");
        f.props.put("debug.dsh.c", "oldC");
        f.files.put(SCHED0, "schedutil");
        f.install(AUTH_PKG, AUTH_PERM, false);
        CapabilityPack pack = pack("local.order.test",
                prop("debug.dsh.a", "newA"),
                sched(SCHED0, "performance"),
                prop("debug.dsh.c", "newC"),
                auth(AUTH_PKG, AUTH_PERM),
                mount(src, HOSTS));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(o.ok, "顺序测试包应应用成功：" + o.message);
        AppliedPack ap = new AppliedPack("local.order.test", "测试能力包", "1.0.0", "",
                CapabilityExecutor.bootId(), 1L, o.changes, o.snapshot);
        // 制造 hosts 基线漂移，强制阶段 2 真正还原字节/模式/上下文。
        f.files.put(HOSTS, "127.0.0.1 drifted\n");
        f.modes.put(HOSTS, "0600");
        f.ctxs.put(HOSTS, "u:object_r:drifted_ctx:s0");
        f.ops.clear();
        CapabilityExecutor.Outcome rb = CapabilityExecutor.rollback(ap, f);
        check(rb.ok, "回滚应成功：" + rb.message);
        check(rb.report != null && rb.report.ok(), "报告应无 FAIL/WARN");
        check(rb.report.count(CapabilityReport.RESTORED) >= 7, "各阶段应记录 RESTORED 行");

        int iUmount = f.ops.indexOf("umount:" + HOSTS);
        int iHostsRestore = f.ops.indexOf("hostsrestore");
        int iChconTarget = f.ops.indexOf("chcon:" + HOSTS);
        int iChconSource = f.ops.indexOf("chcon:" + src);
        int iPropC = f.ops.indexOf("prop:debug.dsh.c");
        int iSched = f.ops.indexOf("sched:" + SCHED0);
        int iPropA = f.ops.indexOf("prop:debug.dsh.a");
        int iRevoke = f.ops.indexOf("revoke:" + AUTH_PKG);
        check(iUmount >= 0 && iHostsRestore >= 0 && iChconTarget >= 0 && iChconSource >= 0
                && iPropC >= 0 && iSched >= 0 && iPropA >= 0 && iRevoke >= 0,
                "回滚写操作应全部出现：" + f.ops);
        check(iUmount < iHostsRestore && iHostsRestore < iChconTarget && iChconTarget < iChconSource,
                "应先 umount，再还原 hosts 字节/上下文与 bind 源标签：" + f.ops);
        check(iChconSource < iPropC && iPropC < iSched && iSched < iPropA,
                "属性/调度应在 hosts 还原之后且阶段内逆序：" + f.ops);
        check(iPropA < iRevoke, "授权撤销应在属性/调度之后：" + f.ops);
        // 阶段内逆序：propC → sched → propA（与记录顺序 a, sched, c 相反）。
        check(iPropC < iSched && iSched < iPropA, "阶段 3 内部应按记录逆序");
        check(f.files.get(HOSTS).equals("127.0.0.1 localhost\n"), "hosts 字节应还原为基线");
        check("0644".equals(f.modes.get(HOSTS)), "hosts 模式应还原为 0644");
        check("0:0".equals(f.owners.get(HOSTS)), "hosts 所有者应还原为 0:0");
        check("u:object_r:system_file:s0".equals(f.ctxs.get(HOSTS)), "hosts 上下文应还原");
        check("u:object_r:adb_data_file:s0".equals(f.ctxs.get(src)), "bind 源标签应还原");
        check("0640".equals(f.modes.get(src)), "bind 源模式应还原");
        check("oldA".equals(f.props.get("debug.dsh.a"))
                && "oldC".equals(f.props.get("debug.dsh.c"))
                && "schedutil".equals(f.files.get(SCHED0)), "属性/调度应恢复原值");
        check(!f.granted(AUTH_PKG, AUTH_PERM), "授权应撤销");
    }

    // ------------------------------------------------------------ 失败继续

    private static void testStepFailureContinues() {
        Fake f = new Fake();
        String src = "/data/adb/capability/local.fail.test/etc/hosts.seed";
        f.files.put(HOSTS, "127.0.0.1 localhost\n");
        f.files.put(src, "10.0.0.3 fail.example.com\n");
        f.ctxs.put(src, "u:object_r:adb_data_file:s0");
        f.props.put("debug.dsh.a", "oldA");
        f.props.put("debug.dsh.c", "oldC");
        f.files.put(SCHED0, "schedutil");
        f.install(AUTH_PKG, AUTH_PERM, false);
        CapabilityPack pack = pack("local.fail.test",
                prop("debug.dsh.a", "newA"),
                sched(SCHED0, "performance"),
                prop("debug.dsh.c", "newC"),
                auth(AUTH_PKG, AUTH_PERM),
                mount(src, HOSTS));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(o.ok, "失败继续测试包应应用成功：" + o.message);
        AppliedPack ap = new AppliedPack("local.fail.test", "测试能力包", "1.0.0", "",
                CapabilityExecutor.bootId(), 1L, o.changes, o.snapshot);
        f.failUmount = true;                  // 阶段 1 失败
        f.failProp.add("debug.dsh.a");        // 阶段 3 最后一项失败
        f.ops.clear();
        CapabilityExecutor.Outcome rb = CapabilityExecutor.rollback(ap, f);
        check(!rb.ok, "存在失败/告警时 outcome 不应声称成功");
        check(rb.report != null && rb.report.count(CapabilityReport.FAIL) >= 2,
                "应记录 umount 与属性写回失败");
        check(rb.report.count(CapabilityReport.WARN) >= 1,
                "挂载未卸载时应把 hosts/标签还原标为 WARN");
        check("newA".equals(f.props.get("debug.dsh.a")), "失败项的当前值保持未恢复");
        check("oldC".equals(f.props.get("debug.dsh.c")), "阶段内后续项失败不应阻止已恢复项");
        check("schedutil".equals(f.files.get(SCHED0)), "调度项应在失败后继续恢复");
        check(!f.granted(AUTH_PKG, AUTH_PERM), "授权撤销应在失败后继续执行");
        check(f.mounts.containsKey(HOSTS), "umount 失败后挂载保留");
        String diag = rb.report.toDiagnosticText();
        check(diag.contains("FAIL") && diag.contains("WARN"), "诊断应同时标出失败与告警");
        check(!diag.contains("oldA") && !diag.contains("newA")
                && !diag.contains("oldC") && !diag.contains("newC"), "诊断不得包含属性原值");
        check(!diag.contains("localhost") && !diag.contains("fail.example.com"),
                "诊断不得包含 hosts/源文件原文");
        check(rb.message.contains("未完全成功") && rb.message.contains("记录保留"),
                "结果应明确未完全成功并保留记录");
    }

    // ------------------------------------------------------------ 幂等

    private static void testIdempotentSecondRollback() {
        Fake f = new Fake();
        String src = "/data/adb/capability/local.idem.test/etc/hosts.seed";
        f.files.put(HOSTS, "127.0.0.1 localhost\n");
        f.files.put(src, "10.0.0.4 idem.example.com\n");
        f.ctxs.put(src, "u:object_r:adb_data_file:s0");
        f.props.put("debug.dsh.idem", "old");
        f.files.put(SCHED0, "schedutil");
        f.install(AUTH_PKG, AUTH_PERM, false);
        CapabilityPack pack = pack("local.idem.test",
                prop("debug.dsh.idem", "new"),
                sched(SCHED0, "performance"),
                auth(AUTH_PKG, AUTH_PERM),
                mount(src, HOSTS));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(o.ok, "幂等测试包应应用成功：" + o.message);
        AppliedPack ap = new AppliedPack("local.idem.test", "测试能力包", "1.0.0", "",
                CapabilityExecutor.bootId(), 1L, o.changes, o.snapshot);
        CapabilityExecutor.Outcome rb1 = CapabilityExecutor.rollback(ap, f);
        check(rb1.ok, "首次回滚应成功：" + rb1.message);
        f.ops.clear();
        CapabilityExecutor.Outcome rb2 = CapabilityExecutor.rollback(ap, f);
        check(rb2.ok, "重复回滚应保持成功：" + rb2.message);
        check(f.ops.isEmpty(), "重复回滚不应再写入/卸载/改标签：" + f.ops);
        check(rb2.report != null && rb2.report.count(CapabilityReport.FAIL) == 0
                && rb2.report.count(CapabilityReport.WARN) == 0, "重复回滚不应误报失败/告警");
        check(rb2.report.count(CapabilityReport.SKIPPED) >= 4, "已恢复/已卸载项应标记 SKIPPED");
        check("old".equals(f.props.get("debug.dsh.idem"))
                && "schedutil".equals(f.files.get(SCHED0))
                && !f.mounts.containsKey(HOSTS)
                && "u:object_r:adb_data_file:s0".equals(f.ctxs.get(src)),
                "重复回滚后状态应保持基线");
    }

    // ------------------------------------------------------------ hosts 还原失败

    private static void testHostsRestoreFailureRecorded() {
        Fake f = new Fake();
        f.files.put(HOSTS, "127.0.0.1 localhost\n");
        CapabilityPack pack = pack("local.hostsfail.test", hosts("127.0.0.1", "ads.example.com"));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(o.ok, "hosts 测试包应应用成功：" + o.message);
        AppliedPack ap = new AppliedPack("local.hostsfail.test", "测试能力包", "1.0.0", "",
                CapabilityExecutor.bootId(), 1L, o.changes, o.snapshot);
        String gen = "/data/adb/capability/local.hostsfail.test/hosts";
        f.files.put(HOSTS, "corrupt\n");
        f.failCopyRestore = true;
        CapabilityExecutor.Outcome rb = CapabilityExecutor.rollback(ap, f);
        check(!rb.ok, "hosts 字节还原失败时 outcome 不应成功");
        check(rb.report != null && rb.report.count(CapabilityReport.FAIL) >= 1,
                "hosts 字节还原失败应记录 FAIL");
        check(rb.message.contains("未完全成功"), "应明确未完全成功");
        check("corrupt\n".equals(f.files.get(HOSTS)), "还原失败时不得假装已恢复");
        check(!f.files.containsKey(gen), "umount 后仍应清理生成的 hosts 文件");
        check(!f.mounts.containsKey(HOSTS), "挂载仍应被卸载");
        check(rb.report.toDiagnosticText().contains("FAIL"), "诊断应记录 FAIL");
    }

    private static void testHostsContextRestoreFailureRecorded() {
        Fake f = new Fake();
        f.files.put(HOSTS, "127.0.0.1 localhost\n");
        CapabilityPack pack = pack("local.hostsctxfail.test", hosts("127.0.0.1", "ads2.example.com"));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(o.ok, "hosts 上下文测试包应应用成功：" + o.message);
        AppliedPack ap = new AppliedPack("local.hostsctxfail.test", "测试能力包", "1.0.0", "",
                CapabilityExecutor.bootId(), 1L, o.changes, o.snapshot);
        f.ctxs.put(HOSTS, "u:object_r:wrong_ctx:s0");
        f.failChcon.add(HOSTS);
        CapabilityExecutor.Outcome rb = CapabilityExecutor.rollback(ap, f);
        check(!rb.ok && rb.report.count(CapabilityReport.FAIL) >= 1,
                "hosts 上下文还原失败应记录 FAIL");
        check(rb.message.contains("上下文失败") || rb.report.toDiagnosticText().contains("上下文失效")
                || rb.report.toDiagnosticText().contains("上下文失败"), "失败原因应写入报告");
        check("u:object_r:wrong_ctx:s0".equals(f.ctxs.get(HOSTS)), "上下文失败时不得假装已恢复");
    }

    // ------------------------------------------------------------ mount.bind 标签

    private static void testMountLabelRestoreSuccessAndWarning() {
        String src = "/data/adb/capability/local.warn.test/etc/hosts.seed";
        // 成功还原
        Fake ok = new Fake();
        ok.files.put(HOSTS, "127.0.0.1 localhost\n");
        ok.files.put(src, "10.0.0.5 seed.example.com\n");
        ok.modes.put(src, "0640");
        ok.ctxs.put(src, "u:object_r:adb_data_file:s0");
        ok.props.put("debug.dsh.x", "oldsecret");
        CapabilityPack pack = pack("local.warn.test",
                prop("debug.dsh.x", "newsecret"), mount(src, HOSTS));
        CapabilityExecutor.Outcome ao = CapabilityExecutor.apply(pack, ok);
        check(ao.ok, "标签测试包应应用成功：" + ao.message);
        check("u:object_r:system_file:s0".equals(ok.ctxs.get(src)), "应用后源文件标签应为 hosts 目标上下文");
        String applyDiag = ao.report.toDiagnosticText();
        check(!applyDiag.contains("oldsecret") && !applyDiag.contains("newsecret")
                && !applyDiag.contains("localhost") && !applyDiag.contains("seed.example.com"),
                "apply 诊断不得包含属性原值或 hosts/源文件原文");
        AppliedPack ap = new AppliedPack("local.warn.test", "测试能力包", "1.0.0", "",
                CapabilityExecutor.bootId(), 1L, ao.changes, ao.snapshot);
        ok.ops.clear();
        CapabilityExecutor.Outcome rb = CapabilityExecutor.rollback(ap, ok);
        check(rb.ok && rb.report.count(CapabilityReport.WARN) == 0, "标签应可成功还原：" + rb.message);
        check("u:object_r:adb_data_file:s0".equals(ok.ctxs.get(src)), "源文件标签应恢复原值");
        check("0640".equals(ok.modes.get(src)), "源文件模式应保持/恢复基线");

        // 标签还原失败：必须标红 WARN + 写诊断，不能声称完全还原。
        Fake bad = new Fake();
        bad.files.put(HOSTS, "127.0.0.1 localhost\n");
        bad.files.put(src, "10.0.0.5 seed.example.com\n");
        bad.modes.put(src, "0640");
        bad.ctxs.put(src, "u:object_r:adb_data_file:s0");
        bad.props.put("debug.dsh.x", "oldsecret");
        CapabilityExecutor.Outcome ao2 = CapabilityExecutor.apply(pack, bad);
        check(ao2.ok, "标签失败测试包应应用成功：" + ao2.message);
        AppliedPack ap2 = new AppliedPack("local.warn.test", "测试能力包", "1.0.0", "",
                CapabilityExecutor.bootId(), 1L, ao2.changes, ao2.snapshot);
        bad.failChcon.add(src);
        bad.ops.clear();
        CapabilityExecutor.Outcome rb2 = CapabilityExecutor.rollback(ap2, bad);
        check(!rb2.ok, "标签还原失败时 outcome 不应声称完全还原");
        check(rb2.report.count(CapabilityReport.WARN) == 1, "标签还原失败应标为 WARN");
        check(rb2.message.contains("未完全成功") && rb2.message.contains("警告"),
                "结果应包含警告且不声称完全还原");
        check("u:object_r:system_file:s0".equals(bad.ctxs.get(src)), "标签失败时保持当前标签");
        check("oldsecret".equals(bad.props.get("debug.dsh.x")), "其它阶段仍应继续恢复属性");
        check(!bad.mounts.containsKey(HOSTS), "挂载仍应被卸载");
        String diag2 = rb2.report.toDiagnosticText();
        check(diag2.contains("WARN") && diag2.contains("SELinux") && diag2.contains("不能声称完全还原"),
                "标签失败诊断应写明告警与不能声称完全还原");
        check(!diag2.contains("oldsecret") && !diag2.contains("newsecret")
                && !diag2.contains("localhost") && !diag2.contains("seed.example.com"),
                "回滚诊断不得包含属性原值或 hosts/源文件原文");
        try {
            File dir = tempDir("caplabel");
            CapabilityReportStore.appendTo(dir, rb2.report, 7L);
            String stored = CapabilityReportStore.readFrom(dir);
            check(stored.contains("WARN") && stored.contains("SELinux")
                    && stored.contains("不能声称完全还原"), "诊断存储应保留标签告警");
            check(!stored.contains("oldsecret") && !stored.contains("localhost"),
                    "诊断存储不得包含原值/原文");
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    // ------------------------------------------------------------ 报告存储

    private static void testReportStoreRotationAndRedaction() {
        try {
            File dir = tempDir("capstore");
            for (int i = 0; i < 25; i++) {
                CapabilityReport r = new CapabilityReport("apply", "local.store.test", 1000L + i);
                r.add("应用", "属性 debug.dsh.x", "value=oldsecret" + i, "value=newsecret" + i,
                        CapabilityReport.OK, "", "value=" + CapabilityReport.redactValue("oldsecret" + i),
                        "value=" + CapabilityReport.redactValue("newsecret" + i));
                CapabilityReportStore.appendTo(dir, r, 1000L + i);
            }
            File[] files = dir.listFiles();
            check(files != null && files.length == CapabilityReportStore.MAX_REPORTS,
                    "报告存储最多保留 " + CapabilityReportStore.MAX_REPORTS + " 条");
            String text = CapabilityReportStore.readFrom(dir);
            check(text.contains("操作：apply"), "诊断文本应包含报告");
            check(text.contains("r-0000000001024-apply.txt"), "最新报告应在最前");
            check(!text.contains("r-0000000001000-apply.txt"), "最旧报告应被滚动删除");
            check(!text.contains("oldsecret") && !text.contains("newsecret"),
                    "诊断存储不得包含属性原值");
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    // ------------------------------------------------------------ 非法快照

    private static void testIllegalSnapshotRejected() {
        Fake f = new Fake();
        f.files.put(HOSTS, "127.0.0.1 localhost\n");
        String src = "/data/adb/capability/local.illegal.test/etc/hosts.seed";
        f.files.put(src, "x\n");
        List<AppliedPack.Change> changes = new ArrayList<AppliedPack.Change>();
        changes.add(new AppliedPack.Change("mount.bind", HOSTS, hash("127.0.0.1 localhost\n"),
                hash("x\n"), src));
        AppliedPack.Snapshot bad = new AppliedPack.Snapshot(
                "/data/adb/capability/other.pack/snapshot", "", "", "", "", "",
                new ArrayList<AppliedPack.BindSnapshot>());
        AppliedPack ap = new AppliedPack("local.illegal.test", "测试能力包", "1.0.0", "",
                CapabilityExecutor.bootId(), 1L, changes, bad);
        CapabilityExecutor.Outcome rb = CapabilityExecutor.rollback(ap, f);
        check(!rb.ok && rb.message.contains("快照元数据非法"), "越界快照目录应被拒绝");
        check(f.ops.isEmpty(), "非法快照不得执行任何写入/卸载");

        AppliedPack.Snapshot badBind = new AppliedPack.Snapshot(
                "/data/adb/capability/local.illegal.test/snapshot", "", "", "", "", "",
                Arrays.asList(new AppliedPack.BindSnapshot(HOSTS,
                        "/data/adb/capability/other.pack/etc/hosts.seed", "0644",
                        "u:object_r:adb_data_file:s0")));
        AppliedPack ap2 = new AppliedPack("local.illegal.test", "测试能力包", "1.0.0", "",
                CapabilityExecutor.bootId(), 1L, changes, badBind);
        CapabilityExecutor.Outcome rb2 = CapabilityExecutor.rollback(ap2, f);
        check(!rb2.ok && rb2.message.contains("快照元数据非法"), "跨包 bind 源应被拒绝");
        check(f.ops.isEmpty(), "跨包 bind 源不得执行任何写入");
    }

    // ------------------------------------------------------------ 工具

    private static AppliedPack.Snapshot snapshotForTest(String id) {
        String dir = "/data/adb/capability/" + id + "/snapshot";
        return new AppliedPack.Snapshot(dir, dir + "/hosts.orig",
                hash("127.0.0.1 localhost\n"), "0644", "0:0", "u:object_r:system_file:s0",
                new ArrayList<AppliedPack.BindSnapshot>());
    }

    private static CapabilityPack pack(String id, JSONObject... actions) {
        try {
            JSONObject root = new JSONObject();
            root.put("format", 1);
            root.put("id", id);
            root.put("name", "测试能力包");
            root.put("version", "1.0.0");
            JSONArray array = new JSONArray();
            for (JSONObject a : actions) array.put(a);
            root.put("actions", array);
            CapabilityPack.Result r = CapabilityPack.parse(root.toString(), SDK);
            if (!r.isValid() || r.pack == null) throw new AssertionError("测试能力包应有效：" + r.errors);
            return r.pack;
        } catch (AssertionError e) {
            throw e;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static JSONObject prop(String key, String value) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "prop.set");
            o.put("key", key);
            o.put("value", value);
            return o;
        } catch (Exception e) { throw new AssertionError(e); }
    }

    private static JSONObject sched(String path, String value) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "scheduler.set");
            o.put("path", path);
            o.put("value", value);
            return o;
        } catch (Exception e) { throw new AssertionError(e); }
    }

    private static JSONObject hosts(String ip, String host) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "hosts.add");
            o.put("ip", ip);
            o.put("host", host);
            return o;
        } catch (Exception e) { throw new AssertionError(e); }
    }

    private static JSONObject mount(String source, String target) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "mount.bind");
            o.put("source", source);
            o.put("target", target);
            return o;
        } catch (Exception e) { throw new AssertionError(e); }
    }

    private static JSONObject auth(String pkg, String permission) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "authorize.package");
            o.put("package", pkg);
            o.put("permission", permission);
            return o;
        } catch (Exception e) { throw new AssertionError(e); }
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("失败：" + what);
    }

    private static String hash(String text) {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            byte[] h = d.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : h) {
                int v = x & 0xff;
                if (v < 16) b.append('0');
                b.append(Integer.toHexString(v));
            }
            return b.toString();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static File tempDir(String prefix) throws Exception {
        File dir = File.createTempFile(prefix, "");
        if (!dir.delete() || !dir.mkdirs()) {
            if (!dir.isDirectory()) throw new Exception("无法创建临时目录");
        }
        dir.deleteOnExit();
        return dir;
    }

    /**
     * 纯内存假执行器：模拟 root 命令、文件/属性/挂载/dumpsys/pm、快照文件与失败注入。
     * 记录写操作顺序到 ops，便于断言阶段与逆序。
     */
    private static final class Fake implements CapabilityExecutor.Runner {
        boolean root = true;
        String resetprop = "/data/adb/ksu/bin/resetprop";
        final Set<String> available = new HashSet<String>(Arrays.asList(
                "pm", "dumpsys", "mount", "umount", "sha256sum", "mkdir", "chmod", "chown", "chcon",
                "cp", "stat", "ls", "rm", "mv", "cat"));
        final Map<String, String> props = new HashMap<String, String>();
        final Map<String, String> files = new HashMap<String, String>();
        final Map<String, String> mounts = new HashMap<String, String>();
        final Map<String, String> modes = new HashMap<String, String>();
        final Map<String, String> owners = new HashMap<String, String>();
        final Map<String, String> ctxs = new HashMap<String, String>();
        final Map<String, Map<String, Boolean>> perms = new HashMap<String, Map<String, Boolean>>();
        final Set<String> packages = new HashSet<String>();
        final List<String> commands = new ArrayList<String>();
        final List<String> ops = new ArrayList<String>();
        final Set<String> failProp = new HashSet<String>();
        final Set<String> failChcon = new HashSet<String>();
        boolean failUmount = false;
        boolean failCopyRestore = false;

        void install(String pkg, String permission, boolean granted) {
            packages.add(pkg);
            Map<String, Boolean> m = perms.get(pkg);
            if (m == null) { m = new HashMap<String, Boolean>(); perms.put(pkg, m); }
            m.put(permission, granted);
        }

        boolean granted(String pkg, String permission) {
            Map<String, Boolean> m = perms.get(pkg);
            return m != null && Boolean.TRUE.equals(m.get(permission));
        }

        String mode(String path) {
            return modes.containsKey(path) ? modes.get(path) : "644";
        }

        String owner(String path) {
            return owners.containsKey(path) ? owners.get(path) : "0:0";
        }

        String ctx(String path) {
            return ctxs.containsKey(path) ? ctxs.get(path) : "u:object_r:system_file:s0";
        }

        public CapabilityExecutor.Result run(String script, int timeoutMs, boolean once) {
            commands.add(script);
            String s = script == null ? "" : script.trim();
            if (s.contains("for c in pm dumpsys")) {
                StringBuilder b = new StringBuilder();
                for (String c : new String[]{"pm", "dumpsys", "mount", "umount", "sha256sum",
                        "mkdir", "chmod", "chown", "chcon", "cp", "stat", "ls", "rm", "mv", "cat"}) {
                    if (available.contains(c)) b.append(c).append('\n');
                }
                return ok(b.toString());
            }
            if (s.contains("for p in /data/adb/ksu/bin/resetprop")) {
                return ok(resetprop == null ? "" : resetprop + "\n");
            }
            if ("id".equals(s)) {
                return root ? ok("uid=0(root) gid=0(root)") : fail();
            }
            if (s.contains("umask 077") && s.contains("printf '%s\\n'")) {
                return writeHostsScript(s);
            }
            if (s.contains("umask 077") && s.contains("/snapshot'") && s.contains("mkdir -p")) {
                ops.add("snapshot");
                Matcher cm = Pattern.compile("cp -f '([^']*)' '([^']*)'").matcher(s);
                if (cm.find()) {
                    files.put(cm.group(2), files.get(cm.group(1)));
                    modes.put(cm.group(2), "600");
                    owners.put(cm.group(2), "0:0");
                }
                return ok("");
            }
            if (s.contains("chcon \"$CTX\"")) {
                if (!root) return fail();
                Matcher cm = Pattern.compile("chcon \"\\$CTX\" '([^']*)'").matcher(s);
                if (cm.find()) {
                    String p = cm.group(1);
                    ctxs.put(p, ctx(HOSTS));
                    ops.add("chcon:" + p);
                }
                return ok("");
            }
            if (s.startsWith("stat -c '%a %u:%g' ")) {
                Matcher m = Pattern.compile("stat -c '%a %u:%g' '([^']*)'").matcher(s);
                if (!m.find()) return fail();
                String p = m.group(1);
                if (!files.containsKey(p)) return fail();
                return ok(mode(p) + " " + owner(p));
            }
            if (s.startsWith("ls -Z ")) {
                Matcher m = Pattern.compile("^ls -Z '([^']*)'").matcher(s);
                if (!m.find()) return fail();
                String p = m.group(1);
                if (!files.containsKey(p)) return fail();
                return ok(ctx(p) + "\n");
            }
            if (s.startsWith("chcon ")) {
                if (!root) return fail();
                String[] q = quoted(s);
                if (q.length < 2) return fail();
                if (failChcon.contains(q[1])) return fail();
                ctxs.put(q[1], q[0]);
                ops.add("chcon:" + q[1]);
                return ok("");
            }
            if (s.startsWith("set -e\numask 077\ncp -f ")) {
                if (!root || failCopyRestore) return fail();
                Matcher cm = Pattern.compile("cp -f '([^']*)' '([^']*)'").matcher(s);
                Matcher mm = Pattern.compile("chmod '([^']*)' '([^']*)'").matcher(s);
                Matcher om = Pattern.compile("chown '([^']*)' '([^']*)'").matcher(s);
                Matcher vm = Pattern.compile("mv -f '([^']*)' '([^']*)'").matcher(s);
                if (!cm.find() || !mm.find() || !om.find() || !vm.find()) return fail();
                String tmp = cm.group(2);
                String content = files.get(cm.group(1));
                if (content == null) return fail();
                files.put(tmp, content);
                modes.put(tmp, mm.group(1));
                owners.put(tmp, om.group(1));
                files.put(vm.group(2), files.remove(vm.group(1)));
                modes.put(vm.group(2), modes.containsKey(vm.group(1)) ? modes.remove(vm.group(1)) : "644");
                owners.put(vm.group(2), owners.containsKey(vm.group(1)) ? owners.remove(vm.group(1)) : "0:0");
                ops.add("hostsrestore");
                return ok("");
            }
            if (s.startsWith("chmod ")) {
                if (!root) return fail();
                String[] q = quoted(s);
                if (q.length < 2) return fail();
                modes.put(q[1], q[0]);
                ops.add("chmod:" + q[1]);
                return ok("");
            }
            if (s.startsWith("chown ")) {
                if (!root) return fail();
                String[] q = quoted(s);
                if (q.length < 2) return fail();
                owners.put(q[1], q[0]);
                ops.add("chown:" + q[1]);
                return ok("");
            }
            if (s.startsWith("mount --bind ")) {
                if (!root) return fail();
                String[] q = quoted(s);
                if (q.length < 2) return fail();
                mounts.put(q[1], q[0]);
                ops.add("mount:" + q[0]);
                return ok("");
            }
            if (s.startsWith("umount ")) {
                if (!root || failUmount) return fail();
                String[] q = quoted(s);
                if (q.length < 1) return fail();
                mounts.remove(q[0]);
                ops.add("umount:" + q[0]);
                return ok("");
            }
            if (s.startsWith("rm -f ")) {
                String[] q = quoted(s);
                for (String p : q) files.remove(p);
                ops.add("rm");
                return ok("");
            }
            if (s.startsWith("sha256sum ")) {
                String[] q = quoted(s);
                if (q.length < 1) return fail();
                String content = contentFor(q[0]);
                if (content == null) return fail();
                return ok(hash(content) + "  " + q[0] + "\n");
            }
            if (s.startsWith("getprop ")) {
                String[] q = quoted(s);
                if (q.length < 1) return fail();
                return ok(props.containsKey(q[0]) ? props.get(q[0]) : "");
            }
            if (s.startsWith("setprop ")) {
                if (!root) return fail();
                String[] q = quoted(s);
                if (q.length < 2) return fail();
                if (failProp.contains(q[0])) return fail();
                props.put(q[0], q[1]);
                ops.add("prop:" + q[0]);
                return ok("");
            }
            if (s.contains("resetprop' -n ")) {
                if (!root) return fail();
                Pattern p = Pattern.compile("'([^']*)' -n '([^']*)' '([^']*)'");
                Matcher m = p.matcher(s);
                if (!m.find()) return fail();
                if (resetprop == null) return fail();
                if (failProp.contains(m.group(2))) return fail();
                props.put(m.group(2), m.group(3));
                ops.add("prop:" + m.group(2));
                return ok("");
            }
            if (s.startsWith("cat ")) {
                String[] q = quoted(s);
                if (q.length < 1) return fail();
                if ("/proc/mounts".equals(q[0])) {
                    StringBuilder b = new StringBuilder("/dev/block/system /system ext4 ro 0 0\n");
                    for (Map.Entry<String, String> e : mounts.entrySet()) {
                        b.append(e.getValue()).append(' ').append(e.getKey())
                                .append(" ext4 rw 0 0\n");
                    }
                    return ok(b.toString());
                }
                if ("/proc/self/mountinfo".equals(q[0])) {
                    StringBuilder b = new StringBuilder("1 0 0:1 / / rootfs rw - rootfs none rw\n");
                    int id = 100;
                    for (Map.Entry<String, String> e : mounts.entrySet()) {
                        String src = e.getValue();
                        String root = src.startsWith("/data/") ? src.substring("/data".length()) : src;
                        b.append(id++).append(" 1 0:1 ").append(root).append(' ')
                                .append(e.getKey()).append(" rw - ext4 /dev/block/dm-0 rw\n");
                    }
                    return ok(b.toString());
                }
                String content = contentFor(q[0]);
                return content == null ? fail() : ok(content);
            }
            if (s.startsWith("if [ -f ")) {
                String[] q = quoted(s);
                return ok((q.length > 0 && files.containsKey(q[0])) ? "ok\n" : "");
            }
            if (s.startsWith("echo ")) {
                if (!root) return fail();
                int idx = s.indexOf(" > ");
                if (idx < 0) return fail();
                String[] lhs = quoted(s.substring(0, idx));
                String[] rhs = quoted(s.substring(idx + 3));
                if (lhs.length < 1 || rhs.length < 1) return fail();
                files.put(rhs[0], lhs[0]);
                ops.add("sched:" + rhs[0]);
                return ok("");
            }
            if (s.startsWith("dumpsys package ")) {
                String[] q = quoted(s);
                if (q.length < 1) return fail();
                String pkg = q[0];
                if (!packages.contains(pkg)) return ok("Unable to find package: " + pkg + "\n");
                StringBuilder b = new StringBuilder("Packages:\n  Package [" + pkg + "] (abc):\n");
                Map<String, Boolean> m = perms.get(pkg);
                if (m != null) {
                    for (Map.Entry<String, Boolean> e : m.entrySet()) {
                        b.append("    ").append(e.getKey()).append(": granted=")
                                .append(e.getValue()).append(", flags=[]\n");
                    }
                }
                return ok(b.toString());
            }
            if (s.startsWith("pm grant ")) {
                String[] q = quoted(s);
                if (q.length < 2 || !packages.contains(q[0])) return fail();
                Map<String, Boolean> m = perms.get(q[0]);
                if (m == null || !m.containsKey(q[1])) return fail();
                m.put(q[1], true);
                ops.add("grant:" + q[0]);
                return ok("");
            }
            if (s.startsWith("pm revoke ")) {
                String[] q = quoted(s);
                if (q.length < 2 || !packages.contains(q[0])) return fail();
                Map<String, Boolean> m = perms.get(q[0]);
                if (m != null) m.put(q[1], false);
                ops.add("revoke:" + q[0]);
                return ok("");
            }
            return fail();
        }

        private CapabilityExecutor.Result writeHostsScript(String s) {
            if (!root) return fail();
            int idx = s.indexOf("printf '%s\\n' ");
            int end = s.indexOf("; }");
            if (idx < 0 || end < idx) return fail();
            String entryPart = s.substring(idx + "printf '%s\\n' ".length(), end);
            List<String> entries = new ArrayList<String>();
            Matcher em = Pattern.compile("'([^']*)'").matcher(entryPart);
            while (em.find()) entries.add(em.group(1));
            Matcher vm = Pattern.compile("mv -f '([^']*)' '([^']*)'").matcher(s);
            if (!vm.find()) return fail();
            String tmp = vm.group(1);
            String file = vm.group(2);
            String base = files.get(HOSTS);
            StringBuilder content = new StringBuilder(base == null ? "" : base);
            content.append('\n');
            for (String e : entries) content.append(e).append('\n');
            files.put(tmp, content.toString());
            modes.put(tmp, "644");
            owners.put(tmp, "0:0");
            files.put(file, files.remove(tmp));
            modes.put(file, "644");
            owners.put(file, "0:0");
            ops.add("hostsgen");
            return ok("");
        }

        private String contentFor(String path) {
            String mountSource = mounts.get(path);
            if (mountSource != null) return files.get(mountSource);
            return files.get(path);
        }

        private static String[] quoted(String s) {
            List<String> out = new ArrayList<String>();
            Matcher m = Pattern.compile("'((?:[^']|'\\\\'')*)'").matcher(s);
            while (m.find()) out.add(m.group(1).replace("'\\''", "'"));
            return out.toArray(new String[0]);
        }

        private static CapabilityExecutor.Result ok(String out) {
            return new CapabilityExecutor.Result(0, out, false);
        }

        private static CapabilityExecutor.Result fail() {
            return new CapabilityExecutor.Result(1, "", false);
        }
    }
}
