package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.List;

/** 纯 JVM：已应用能力包记录（含 v0.32 新类型与旧 v1 记录）的解析/序列化/白名单校验。 */
public final class AppliedPackTest {
    private static int checks = 0;
    private static final String HASH_A =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String HASH_B =
            "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";

    public static void main(String[] args) {
        testLegacyRoundTrip();
        testNewTypesRoundTrip();
        testLegacyV1Readable();
        testWhitelistRejections();
        testBoundaries();
        testSnapshotFormat3();
        System.out.println("AppliedPackTest: " + checks + " 项通过");
    }

    private static void testLegacyRoundTrip() {
        List<AppliedPack.Change> changes = new ArrayList<AppliedPack.Change>();
        changes.add(new AppliedPack.Change("prop.set", "debug.dsh.test", "", "1"));
        changes.add(new AppliedPack.Change("scheduler.set",
                "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor", "schedutil", "performance"));
        AppliedPack p0 = new AppliedPack("local.debug.test", "测试能力包", "1.0.0",
                HASH_A, "boot-123", 1700000000000L, changes);
        String json = p0.toJson();
        check(json.length() > 0, "序列化不应为空");
        check(json.contains("\"format\":2"), "新记录 format 应为 2");
        AppliedPack r = AppliedPack.fromJson(json);
        check(r != null, "应能解析往返 JSON");
        check("local.debug.test".equals(r.packId) && "测试能力包".equals(r.packName), "元数据丢失");
        check(r.changes.size() == 2, "变更数量丢失");
        check("scheduler.set".equals(r.changes.get(1).type), "变更类型丢失");
        check("schedutil".equals(r.changes.get(1).oldValue), "旧值丢失");
        check("performance".equals(r.changes.get(1).newValue), "新值丢失");
        check("".equals(r.changes.get(1).source), "缺省 source 为空");
        check(r.appliedAt == 1700000000000L, "时间丢失");
        check(r.bootId.equals("boot-123"), "启动 ID 丢失");

        check(AppliedPack.fromJson("") == null, "空串应失败");
        check(AppliedPack.fromJson("not-json") == null, "非 JSON 应失败");
        check(AppliedPack.fromJson(json.replace("\"format\":2", "\"format\":3")) == null,
                "错误格式应失败");
        check(AppliedPack.fromJson(json.replace("debug.dsh.test", "persist.sys.test")) == null,
                "非白名单属性目标应拒绝");
        check(AppliedPack.fromJson(json.replace(
                "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor",
                "/sys/devices/system/cpu/cpu0/cpufreq/../../../etc/passwd")) == null,
                "路径穿越目标应拒绝");
        check(AppliedPack.fromJson(json.replace("\"oldValue\":\"\"", "\"oldValue\":\"a\\nb\"")) == null,
                "控制字符值应拒绝");
        check(AppliedPack.fromJson(json.replace("\"type\":\"prop.set\"", "\"type\":\"shell.exec\"")) == null,
                "未知类型应拒绝");
        check(AppliedPack.fromJson(json.replace("\"changes\":[", "\"changes\":[{}, ")) == null,
                "含无效变更项应整体拒绝");

        // 只读属性记录：白名单 key + 白名单新值 + 可恢复旧值。
        List<AppliedPack.Change> ro = new ArrayList<AppliedPack.Change>();
        ro.add(new AppliedPack.Change("prop.set", "ro.debuggable", "1", "0"));
        AppliedPack rp = new AppliedPack("local.ro.test", "ro 包", "1.0.0", "", "boot-1", 1L, ro);
        check(AppliedPack.fromJson(rp.toJson()) != null, "合法只读属性记录应可往返");
        check(AppliedPack.fromJson(rp.toJson().replace("ro.debuggable", "ro.boot.serialno")) == null,
                "非白名单只读属性应拒绝");
        check(AppliedPack.fromJson(rp.toJson().replace("\"newValue\":\"0\"", "\"newValue\":\"yes\"")) == null,
                "只读属性非法新值应拒绝");
    }

    private static void testNewTypesRoundTrip() {
        List<AppliedPack.Change> changes = new ArrayList<AppliedPack.Change>();
        changes.add(new AppliedPack.Change("hosts.add", "/system/etc/hosts", HASH_A, HASH_B,
                "/data/adb/capability/local.new.test/hosts"));
        changes.add(new AppliedPack.Change("mount.bind", "/system/etc/hosts", HASH_A, HASH_B,
                "/data/adb/capability/local.new.test/etc/hosts.seed"));
        changes.add(new AppliedPack.Change("authorize.package", "com.example.app", "false", "true",
                "android.permission.WRITE_SECURE_SETTINGS"));
        AppliedPack p = new AppliedPack("local.new.test", "新类型", "1.0.0", HASH_A,
                "boot-1", 1700000000000L, changes);
        String json = p.toJson();
        AppliedPack r = AppliedPack.fromJson(json);
        check(r != null && r.changes.size() == 3, "新类型记录应可往返");
        check("hosts.add".equals(r.changes.get(0).type)
                && "/data/adb/capability/local.new.test/hosts".equals(r.changes.get(0).source),
                "hosts 记录 source 丢失");
        check("mount.bind".equals(r.changes.get(1).type)
                && r.changes.get(1).source.endsWith("/etc/hosts.seed"), "mount source 丢失");
        check("authorize.package".equals(r.changes.get(2).type)
                && "false".equals(r.changes.get(2).oldValue)
                && "android.permission.WRITE_SECURE_SETTINGS".equals(r.changes.get(2).source),
                "authorize 记录字段丢失");
        check(!json.contains("127.0.0.1"), "记录不包含 hosts 条目原文");

        // 逐条非法记录都应整体拒绝。
        check(AppliedPack.fromJson(json.replace(
                "/data/adb/capability/local.new.test/hosts",
                "/data/adb/capability/other.pack/hosts")) == null, "hosts source 跨包应拒绝");
        check(AppliedPack.fromJson(json.replace(
                "/data/adb/capability/local.new.test/hosts",
                "/data/adb/capability/local.new.test/../other/hosts")) == null,
                "hosts source 穿越应拒绝");
        check(AppliedPack.fromJson(json.replace(
                "\"oldValue\":\"" + HASH_A + "\"",
                "\"oldValue\":\"abc\"")) == null, "非 64 位哈希应拒绝");
        check(AppliedPack.fromJson(json.replace(
                "android.permission.WRITE_SECURE_SETTINGS",
                "android.permission.AB;id")) == null, "非法权限 source 应拒绝");
        check(AppliedPack.fromJson(json.replace(
                "\"oldValue\":\"false\"", "\"oldValue\":\"yes\"")) == null,
                "非法授权旧状态应拒绝");
        check(AppliedPack.fromJson(json.replace(
                "\"newValue\":\"true\"", "\"newValue\":\"false\"")) == null,
                "授权 newValue 只能为 true");
    }

    private static void testLegacyV1Readable() {
        String v1 = "{\"format\":1,\"packId\":\"local.old.test\",\"packName\":\"旧记录\","
                + "\"packVersion\":\"1.0.0\",\"sha256\":\"" + HASH_A + "\",\"bootId\":\"boot-1\","
                + "\"appliedAt\":1700000000000,"
                + "\"changes\":[{\"type\":\"prop.set\",\"target\":\"debug.dsh.old\","
                + "\"oldValue\":\"\",\"newValue\":\"1\"}]}";
        AppliedPack r = AppliedPack.fromJson(v1);
        check(r != null && r.changes.size() == 1, "旧 v1 记录仍应可读");
        check("".equals(r.changes.get(0).source), "旧记录 source 缺省为空");
        String v1Hosts = "{\"format\":1,\"packId\":\"local.old.test\",\"packName\":\"旧记录\","
                + "\"packVersion\":\"1.0.0\",\"sha256\":\"\",\"bootId\":\"boot-1\","
                + "\"appliedAt\":1700000000000,"
                + "\"changes\":[{\"type\":\"hosts.add\",\"target\":\"/system/etc/hosts\","
                + "\"oldValue\":\"" + HASH_A + "\",\"newValue\":\"" + HASH_B + "\","
                + "\"source\":\"/data/adb/capability/local.old.test/hosts\"}]}";
        check(AppliedPack.fromJson(v1Hosts) == null, "v1 记录不应包含新类型");
    }

    private static void testWhitelistRejections() {
        List<AppliedPack.Change> base = new ArrayList<AppliedPack.Change>();
        base.add(new AppliedPack.Change("mount.bind", "/system/etc/hosts", HASH_A, HASH_B,
                "/data/adb/capability/local.wl.test/etc/hosts"));
        AppliedPack p = new AppliedPack("local.wl.test", "白名单", "1.0.0", "", "b", 1L, base);
        check(AppliedPack.validChange(base.get(0), "local.wl.test"), "合法 mount 记录应通过");
        check(!AppliedPack.validChange(base.get(0), "other.pack"), "跨包 mount 记录应拒绝");
        check(!AppliedPack.validChange(new AppliedPack.Change("mount.bind", "/system/etc/hosts",
                HASH_A, HASH_B, "/data/adb/capability/local.wl.test/etc/hosts\n"), "local.wl.test"),
                "含换行的 source 应拒绝");
        check(!AppliedPack.validChange(new AppliedPack.Change("mount.bind", "/system/etc/resolv.conf",
                HASH_A, HASH_B, "/data/adb/capability/local.wl.test/hosts"), "local.wl.test"),
                "非 hosts target 应拒绝");
        check(AppliedPack.fromJson(p.toJson().replace("local.wl.test", "local.wl.test\n")) == null,
                "非法 packId 或 source 应拒绝");
    }

    private static void testBoundaries() {
        List<AppliedPack.Change> many = new ArrayList<AppliedPack.Change>();
        for (int i = 0; i < 65; i++) {
            many.add(new AppliedPack.Change("prop.set", "debug.dsh.t" + i, "", "1"));
        }
        AppliedPack tooMany = new AppliedPack("local.test", "x", "1.0.0", "", "", 1L, many);
        check(AppliedPack.fromJson(tooMany.toJson()) == null, "超额变更应拒绝");

        List<AppliedPack.Change> big = new ArrayList<AppliedPack.Change>();
        big.add(new AppliedPack.Change("prop.set", "debug.dsh.big", "", repeat('v', 513)));
        AppliedPack tooBig = new AppliedPack("local.test", "x", "1.0.0", "", "", 1L, big);
        check(AppliedPack.fromJson(tooBig.toJson()) == null, "超长值应拒绝");

        List<AppliedPack.Change> manyRo = new ArrayList<AppliedPack.Change>();
        for (int i = 0; i < 64; i++) {
            manyRo.add(new AppliedPack.Change("prop.set", "ro.debuggable", "1", "0"));
        }
        AppliedPack ok64 = new AppliedPack("local.test", "x", "1.0.0", "", "", 1L, manyRo);
        check(AppliedPack.fromJson(ok64.toJson()) != null, "恰好 64 项应允许");
    }

    private static void testSnapshotFormat3() {
        String dir = "/data/adb/capability/local.snap.test/snapshot";
        String src = "/data/adb/capability/local.snap.test/etc/hosts.seed";
        List<AppliedPack.BindSnapshot> binds = new ArrayList<AppliedPack.BindSnapshot>();
        binds.add(new AppliedPack.BindSnapshot("/system/etc/hosts", src, "0644",
                "u:object_r:adb_data_file:s0"));
        AppliedPack.Snapshot snap = new AppliedPack.Snapshot(dir, dir + "/hosts.orig",
                HASH_A, "0644", "0:0", "u:object_r:system_file:s0", binds);
        List<AppliedPack.Change> changes = new ArrayList<AppliedPack.Change>();
        changes.add(new AppliedPack.Change("mount.bind", "/system/etc/hosts", HASH_A, HASH_B, src));
        AppliedPack p = new AppliedPack("local.snap.test", "快照包", "1.0.0", HASH_A,
                "boot-1", 1700000000000L, changes, snap);
        String json = p.toJson();
        check(json.contains("\"format\":3"), "带快照记录应为 format 3");
        check(json.contains("\"hostsFile\""), "format 3 应记录 hosts 快照文件引用");
        AppliedPack r = AppliedPack.fromJson(json);
        check(r != null && r.snapshot != null, "format 3 快照记录应可往返");
        check(dir.equals(r.snapshot.dir) && (dir + "/hosts.orig").equals(r.snapshot.hostsFile),
                "快照目录/hosts 文件引用丢失");
        check(HASH_A.equals(r.snapshot.hostsSha256) && "0644".equals(r.snapshot.hostsMode)
                && "0:0".equals(r.snapshot.hostsOwner)
                && "u:object_r:system_file:s0".equals(r.snapshot.hostsContext),
                "hosts 快照元数据丢失");
        check(r.snapshot.binds.size() == 1
                && "u:object_r:adb_data_file:s0".equals(r.snapshot.binds.get(0).sourceContext)
                && "0644".equals(r.snapshot.binds.get(0).sourceMode), "bind 快照元数据丢失");

        check(AppliedPack.fromJson(json.replace("\"format\":3", "\"format\":4")) == null,
                "未知 format 4 应拒绝");
        check(AppliedPack.fromJson(json.replace("\"snapshot\":{", "\"snapshotX\":{")) == null,
                "format 3 缺少快照应拒绝");
        check(AppliedPack.fromJson(json.replace("\"targetUnmounted\":true",
                "\"targetUnmounted\":false")) == null, "目标挂载基线不成立应拒绝");
        check(AppliedPack.fromJson(json.replace(dir + "/hosts.orig", dir + "/other")) == null,
                "hosts 快照文件路径越界应拒绝");
        check(AppliedPack.fromJson(json.replace("\"hostsMode\":\"0644\"",
                "\"hostsMode\":\"0644;id\"")) == null, "非法模式应拒绝");
        check(AppliedPack.fromJson(json.replace("\"hostsOwner\":\"0:0\"",
                "\"hostsOwner\":\"0:0;id\"")) == null, "非法 owner 应拒绝");
        check(AppliedPack.fromJson(json.replace("\"hostsContext\":\"u:object_r:system_file:s0\"",
                "\"hostsContext\":\"u:object_r:system_file:s0;id\"")) == null, "非法上下文应拒绝");
        check(AppliedPack.fromJson(json.replace("\"sourceMode\":\"0644\"",
                "\"sourceMode\":\"0644;id\"")) == null, "非法 bind 源模式应拒绝");
        check(AppliedPack.fromJson(json.replace("\"sourceContext\":\"u:object_r:adb_data_file:s0\"",
                "\"sourceContext\":\"u:object_r:adb_data_file:s0;id\"")) == null,
                "非法 bind 源标签应拒绝");
        check(AppliedPack.fromJson(json.replace(
                "/data/adb/capability/local.snap.test/etc/hosts.seed",
                "/data/adb/capability/other.pack/etc/hosts.seed")) == null, "跨包 bind 源应拒绝");
        check(AppliedPack.fromJson(json.replace(
                "\"dir\":\"" + dir + "\"",
                "\"dir\":\"/data/adb/capability/other.pack/snapshot\"")) == null,
                "跨包快照目录应拒绝");

        // 仅属性包：快照对象存在但无 hosts 字段，也应可往返。
        List<AppliedPack.Change> props = new ArrayList<AppliedPack.Change>();
        props.add(new AppliedPack.Change("prop.set", "debug.dsh.snap", "0", "1"));
        AppliedPack.Snapshot empty = new AppliedPack.Snapshot(
                "/data/adb/capability/local.prop.snap/snapshot", "", "", "", "", "",
                new ArrayList<AppliedPack.BindSnapshot>());
        AppliedPack pp = new AppliedPack("local.prop.snap", "属性快照", "1.0.0", "",
                "boot-1", 1L, props, empty);
        AppliedPack pr = AppliedPack.fromJson(pp.toJson());
        check(pr != null && pr.snapshot != null && !pr.snapshot.hasHosts(),
                "无 hosts 的 format 3 快照应可往返");
        check(AppliedPack.fromJson(pp.toJson().replace("\"hostsFile\"", "\"hostsFileX\"")) != null,
                "无 hosts 时缺省字段应保持兼容");
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    private static String repeat(char c, int n) {
        char[] a = new char[n];
        java.util.Arrays.fill(a, c);
        return new String(a);
    }
}
