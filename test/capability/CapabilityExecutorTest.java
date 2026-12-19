package com.dsh.perf.root;

import org.json.JSONArray;
import org.json.JSONObject;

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

/** 纯 JVM：白名单执行器的脚本生成、快照/回读/自动回滚、授权解析与重启语义。 */
public final class CapabilityExecutorTest {
    private static final int SDK = 34;
    private static int checks = 0;

    public static void main(String[] args) {
        testScriptsFixedAndQuoted();
        testMountedSource();
        testMergeHosts();
        testPermissionParse();
        testHostsApplyAndRollback();
        testHostsExistingMountRejected();
        testHostsReadbackMismatchAutoRollback();
        testMountBindSourceMissingAndSuccess();
        testMountRollbackOtherSourceSkipped();
        testAuthorizeFalseGrantAndRevoke();
        testAuthorizeAlreadyTrueNeverRevoked();
        testAuthorizeNotInstalledOrMissingPermission();
        testAuthorizeReadbackMismatchAutoRollback();
        testAuthorizeDeniedByAppOpsRollsBackHosts();
        testAuthorizeMissingEntryBlocksWholePack();
        testRoPropUsesResetpropAndRestores();
        testAvailabilityReasons();
        testBootChangedAuthorizeStillRolledBack();
        testBootChangedNoAuthClearsWithoutRoot();
        testRollbackRejectsTamperedRecord();
        testConflictHostsAndMountRejected();
        testDebugPropAndSchedulerStillWork();
        System.out.println("CapabilityExecutorTest: " + checks + " 项通过");
    }

    // ------------------------------------------------------------ 命令模板/纯函数

    private static void testScriptsFixedAndQuoted() {
        List<String> entries = Arrays.asList("127.0.0.1 ads.example.com", "0.0.0.0 x.example.com");
        String hosts = CapabilityExecutor.hostsScript("local.hosts.test", entries);
        check(hosts.contains("mkdir -p '/data/adb/capability/local.hosts.test'"),
                "hosts 脚本应固定创建包目录");
        check(hosts.contains("cat '/system/etc/hosts'"), "hosts 脚本应读取原 hosts");
        check(hosts.contains("printf '%s\\n' '127.0.0.1 ads.example.com' '0.0.0.0 x.example.com'"),
                "hosts 脚本应追加白名单条目");
        check(hosts.contains("chmod 644 '/data/adb/capability/local.hosts.test/hosts.tmp'"),
                "hosts 生成文件应 0644（与原 /system/etc/hosts 一样的可读性）");
        check(hosts.contains("chown 0:0"), "hosts 生成文件应 root 拥有");
        check(hosts.contains("mv -f '/data/adb/capability/local.hosts.test/hosts.tmp' "
                + "'/data/adb/capability/local.hosts.test/hosts'"), "hosts 原子替换生成文件");
        check(!hosts.contains("mount --bind"), "生成脚本不自行挂载（挂载是独立固定命令）");
        // 非法条目不会被拼进脚本。
        String bad = CapabilityExecutor.hostsScript("local.hosts.test",
                Arrays.asList("127.0.0.1 evil.com; rm -rf /", "'; reboot; '"));
        check(!bad.contains("rm -rf") && !bad.contains("reboot"), "非法条目不能进入脚本");

        String bind = CapabilityExecutor.bindScript(
                "/data/adb/capability/local.x/hosts", "/system/etc/hosts");
        check("mount --bind '/data/adb/capability/local.x/hosts' '/system/etc/hosts'".equals(bind),
                "bind 脚本固定且单引号转义");
        check("umount '/system/etc/hosts'".equals(CapabilityExecutor.umountScript("/system/etc/hosts")),
                "umount 脚本固定");
        String rp = CapabilityExecutor.resetpropScript(
                "/data/adb/ksu/bin/resetprop", "ro.debuggable", "0");
        check(("'/data/adb/ksu/bin/resetprop' -n 'ro.debuggable' '0'").equals(rp),
                "resetprop 脚本固定");
        check(CapabilityExecutor.quote("a'b; rm -rf /").equals("'a'\\''b; rm -rf /'"),
                "单引号转义不能产生未引用 shell 元字符");
        check(CapabilityExecutor.hostsPath("local.x").equals("/data/adb/capability/local.x/hosts"),
                "hosts 生成路径固定");
    }

    private static void testMountedSource() {
        String mounts = "/dev/block/dm-0 /system ext4 ro 0 0\n"
                + "/data/adb/capability/local.x/hosts /system/etc/hosts ext4 rw 0 0\n"
                + "/dev/block/dm-1 /data ext4 rw 0 0\n";
        check("/data/adb/capability/local.x/hosts".equals(
                CapabilityExecutor.mountedSource(mounts, "/system/etc/hosts")), "识别本包挂载源");
        check(CapabilityExecutor.mountedSource(mounts, "/system/etc/resolv.conf") == null,
                "未挂载目标返回 null");
        String two = mounts + "/data/adb/other/hosts /system/etc/hosts ext4 rw 0 0\n";
        check("/data/adb/other/hosts".equals(
                CapabilityExecutor.mountedSource(two, "/system/etc/hosts")), "多个匹配取最上层");
        check(CapabilityExecutor.mountedSource(null, "/system/etc/hosts") == null,
                "null 输入安全");
    }

    private static void testMergeHosts() {
        String merged = CapabilityExecutor.mergeHosts("127.0.0.1 localhost",
                Arrays.asList("127.0.0.1 ads.example.com", "0.0.0.0 x.example.com"));
        check(merged.equals("127.0.0.1 localhost\n127.0.0.1 ads.example.com\n0.0.0.0 x.example.com\n"),
                "合并 hosts 保留原内容并追加条目");
        String merged2 = CapabilityExecutor.mergeHosts("a\n", Arrays.asList("1.2.3.4 b.com"));
        check("a\n1.2.3.4 b.com\n".equals(merged2), "原内容已换行时不重复加空行");
        check("".equals(CapabilityExecutor.mergeHosts(null, new ArrayList<String>())), "空 hosts 安全");
        String filtered = CapabilityExecutor.mergeHosts("a\n", Arrays.asList("bad;rm -rf /", "1.2.3.4 ok.com"));
        check(!filtered.contains("rm -rf") && filtered.contains("1.2.3.4 ok.com"),
                "合并时过滤非白名单条目");
    }

    private static void testPermissionParse() {
        CapabilityExecutor.PermissionState missing = CapabilityExecutor.parsePermissionState(
                "Unable to find package: com.example.app", "com.example.app",
                "android.permission.WRITE_SECURE_SETTINGS");
        check(!missing.installed && !missing.found && !missing.granted, "未安装包应识别");
        String out = "Packages:\n  Package [com.example.app] (abc):\n"
                + "    requested permissions:\n"
                + "      android.permission.WRITE_SECURE_SETTINGS: granted=true, flags=[F]\n"
                + "      android.permission.INTERNET: granted=false\n";
        CapabilityExecutor.PermissionState yes = CapabilityExecutor.parsePermissionState(
                out, "com.example.app", "android.permission.WRITE_SECURE_SETTINGS");
        check(yes.installed && yes.found && yes.granted, "granted=true 应解析");
        CapabilityExecutor.PermissionState no = CapabilityExecutor.parsePermissionState(
                out, "com.example.app", "android.permission.INTERNET");
        check(no.installed && no.found && !no.granted, "granted=false 应解析");
        CapabilityExecutor.PermissionState absent = CapabilityExecutor.parsePermissionState(
                out, "com.example.app", "android.permission.CAMERA");
        check(absent.installed && !absent.found, "权限条目不存在应识别");
        CapabilityExecutor.PermissionState otherPkg = CapabilityExecutor.parsePermissionState(
                out, "com.other.app", "android.permission.INTERNET");
        check(!otherPkg.installed, "输出必须包含目标 Package [pkg]");
    }

    // ------------------------------------------------------------ hosts / mount

    private static void testHostsApplyAndRollback() {
        FakeRunner f = new FakeRunner();
        f.files.put("/system/etc/hosts", "127.0.0.1 localhost\n");
        CapabilityPack pack = pack("local.hosts.test", hostsAction("127.0.0.1", "ads.example.com"));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(o.ok, "hosts.add 应成功：" + o.message);
        String gen = "/data/adb/capability/local.hosts.test/hosts";
        check(o.changes.size() == 1 && "hosts.add".equals(o.changes.get(0).type), "记录类型为 hosts.add");
        check(gen.equals(o.changes.get(0).source), "记录 source 为生成文件");
        check(o.changes.get(0).oldValue.matches("[0-9a-f]{64}")
                && !o.changes.get(0).oldValue.contains("localhost"), "记录只保存哈希，不含 hosts 原文");
        check(f.mounts.get("/system/etc/hosts").equals(gen), "应已 bind mount 生成文件");
        check(f.files.get(gen).contains("ads.example.com"), "合并文件包含注入项");
        check(f.commandsContaining("mount --bind").size() == 1, "只挂载一次，避免重复挂载");

        AppliedPack applied = applied("local.hosts.test", o.changes);
        CapabilityExecutor.Outcome rb = CapabilityExecutor.rollback(applied, f);
        check(rb.ok, "hosts 回滚应成功：" + rb.message);
        check(!f.mounts.containsKey("/system/etc/hosts"), "回滚应由本包源文件 umount");
        check(!f.files.containsKey(gen), "回滚应清理生成文件");
    }

    private static void testHostsExistingMountRejected() {
        FakeRunner f = new FakeRunner();
        f.files.put("/system/etc/hosts", "127.0.0.1 localhost\n");
        f.mounts.put("/system/etc/hosts", "/data/adb/modules/other/system/etc/hosts");
        CapabilityPack pack = pack("local.hosts.test", hostsAction("127.0.0.1", "ads.example.com"));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(!o.ok && o.message.contains("已被挂载"), "目标已有挂载时应拒绝并说明");
        check(!f.commandsContaining("mount --bind").isEmpty() == false, "拒绝时不得尝试挂载");
        check(f.files.get("/system/etc/hosts").equals("127.0.0.1 localhost\n"), "拒绝时不改目标");
    }

    private static void testHostsReadbackMismatchAutoRollback() {
        FakeRunner f = new FakeRunner();
        f.files.put("/system/etc/hosts", "127.0.0.1 localhost\n");
        f.corruptHostsHashAfterMount = true;
        CapabilityPack pack = pack("local.hosts.test", hostsAction("127.0.0.1", "ads.example.com"));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(!o.ok && o.message.contains("回读不一致"), "回读不一致应失败");
        check(o.message.contains("自动回滚"), "失败说明应包含自动回滚结果");
        String gen = "/data/adb/capability/local.hosts.test/hosts";
        check(!f.mounts.containsKey("/system/etc/hosts"), "自动回滚应卸载本次挂载");
        check(!f.files.containsKey(gen), "自动回滚应清理生成文件");
        check(o.changes == null, "失败不返回可保存记录");
    }

    private static void testMountBindSourceMissingAndSuccess() {
        FakeRunner f = new FakeRunner();
        f.files.put("/system/etc/hosts", "127.0.0.1 localhost\n");
        String src = "/data/adb/capability/local.mount.test/etc/hosts.seed";
        CapabilityPack pack = pack("local.mount.test", mountAction(src, "/system/etc/hosts"));
        CapabilityExecutor.Outcome miss = CapabilityExecutor.apply(pack, f);
        check(!miss.ok && miss.message.contains("不存在") && miss.message.contains("请先"),
                "source 不存在应失败并提示先放置文件");
        check(!f.mounts.containsKey("/system/etc/hosts"), "source 不存在不得挂载");

        f.files.put(src, "127.0.0.1 localhost\n10.0.0.1 blocked.example.com\n");
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(o.ok, "mount.bind 应成功：" + o.message);
        check(src.equals(f.mounts.get("/system/etc/hosts")), "应挂载 source 文件");
        check("mount.bind".equals(o.changes.get(0).type) && src.equals(o.changes.get(0).source),
                "mount 记录 source 为源文件");
        CapabilityExecutor.Outcome rb = CapabilityExecutor.rollback(applied("local.mount.test", o.changes), f);
        check(rb.ok, "mount 回滚应成功：" + rb.message);
        check(!f.mounts.containsKey("/system/etc/hosts"), "回滚应 umount");
        check(f.files.containsKey(src), "mount.bind 回滚不得删除用户的 source 文件");
    }

    private static void testMountRollbackOtherSourceSkipped() {
        FakeRunner f = new FakeRunner();
        String src = "/data/adb/capability/local.mount.test/etc/hosts.seed";
        f.files.put(src, "x\n");
        List<AppliedPack.Change> ch = new ArrayList<AppliedPack.Change>();
        ch.add(new AppliedPack.Change("mount.bind", "/system/etc/hosts", hash("a\n"), hash("x\n"), src));
        f.mounts.put("/system/etc/hosts", "/data/adb/capability/local.mount.test/other");
        CapabilityExecutor.Outcome rb = CapabilityExecutor.rollback(
                applied("local.mount.test", ch), f);
        check(rb.ok, "由其他来源挂载时应安全跳过");
        check("/data/adb/capability/local.mount.test/other".equals(f.mounts.get("/system/etc/hosts")),
                "不得卸载其他来源的挂载");
        check(f.commandsStartingWith("umount ").isEmpty(), "跳过时不得调用 umount");
    }

    // ------------------------------------------------------------ authorize

    private static void testAuthorizeFalseGrantAndRevoke() {
        FakeRunner f = new FakeRunner();
        f.install("com.example.app", "android.permission.WRITE_SECURE_SETTINGS", false);
        CapabilityPack pack = pack("local.auth.test",
                authAction("com.example.app", "android.permission.WRITE_SECURE_SETTINGS"));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(o.ok, "authorize 应成功：" + o.message);
        check(o.changes.size() == 1 && "false".equals(o.changes.get(0).oldValue)
                && "true".equals(o.changes.get(0).newValue), "记录旧状态 false");
        check("android.permission.WRITE_SECURE_SETTINGS".equals(o.changes.get(0).source),
                "记录 source 为权限名");
        check(f.granted("com.example.app", "android.permission.WRITE_SECURE_SETTINGS"),
                "pm grant 后应为已授予");
        CapabilityExecutor.Outcome rb = CapabilityExecutor.rollback(
                applied("local.auth.test", o.changes), f);
        check(rb.ok, "authorize 回滚应成功：" + rb.message);
        check(!f.granted("com.example.app", "android.permission.WRITE_SECURE_SETTINGS"),
                "应用前未授予时回滚应撤销");
        check(f.commandsContaining("pm revoke").size() == 1, "应调用一次 pm revoke");
    }

    private static void testAuthorizeAlreadyTrueNeverRevoked() {
        FakeRunner f = new FakeRunner();
        f.install("com.example.app", "android.permission.WRITE_SECURE_SETTINGS", true);
        CapabilityPack pack = pack("local.auth.test",
                authAction("com.example.app", "android.permission.WRITE_SECURE_SETTINGS"));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(o.ok, "已授权时也应成功");
        check(f.commandsContaining("pm grant").isEmpty(), "已授予时不应重复 pm grant");
        check("true".equals(o.changes.get(0).oldValue), "记录旧状态 true");
        CapabilityExecutor.Outcome rb = CapabilityExecutor.rollback(
                applied("local.auth.test", o.changes), f);
        check(rb.ok && rb.message.contains("不撤销"), "应用前已授予时回滚应跳过撤销");
        check(f.commandsContaining("pm revoke").isEmpty(), "绝不能在旧状态 true 时 pm revoke");
        check(f.granted("com.example.app", "android.permission.WRITE_SECURE_SETTINGS"),
                "权限应保持授予");
    }

    private static void testAuthorizeNotInstalledOrMissingPermission() {
        FakeRunner f = new FakeRunner();
        CapabilityPack pack = pack("local.auth.test",
                authAction("com.example.app", "android.permission.WRITE_SECURE_SETTINGS"));
        CapabilityExecutor.Outcome n = CapabilityExecutor.apply(pack, f);
        check(!n.ok && n.message.contains("未安装"), "未安装包应失败");
        f.packages.add("com.example.app");
        CapabilityExecutor.Outcome m = CapabilityExecutor.apply(pack, f);
        check(!m.ok && m.message.contains("权限条目不存在"), "权限条目不存在应失败");
        check(f.commandsContaining("pm grant").isEmpty(), "前置检查失败不得 pm grant");
    }

    private static void testAuthorizeReadbackMismatchAutoRollback() {
        FakeRunner f = new FakeRunner();
        f.install("com.example.app", "android.permission.WRITE_SECURE_SETTINGS", false);
        f.ignoreGrant = true; // pm grant 返回成功但不改状态
        CapabilityPack pack = pack("local.auth.test",
                authAction("com.example.app", "android.permission.WRITE_SECURE_SETTINGS"));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(!o.ok && o.message.contains("回读"), "grant 后回读未授予应失败");
        check(!f.granted("com.example.app", "android.permission.WRITE_SECURE_SETTINGS"),
                "状态未变");
        // 因为旧状态 false 且当前 false，自动回滚无需 revoke。
        check(f.commandsContaining("pm revoke").isEmpty(), "当前未授予时自动回滚不调用 revoke");
    }

    /**
     * 模拟 AppOps/权限服务拒绝 pm grant：权限项不能写入，之前已写入的 hosts 必须由同一
     * 自动回滚引擎卸载并恢复基线。真实第三方授权不做批量测试。
     */
    private static void testAuthorizeDeniedByAppOpsRollsBackHosts() {
        FakeRunner f = new FakeRunner();
        f.files.put("/system/etc/hosts", "127.0.0.1 localhost\n");
        f.install("com.example.app", "android.permission.WRITE_SECURE_SETTINGS", false);
        f.denyGrant = true;
        CapabilityPack pack = pack("local.auth.denied",
                hostsAction("127.0.0.1", "ads.example.com"),
                authAction("com.example.app", "android.permission.WRITE_SECURE_SETTINGS"));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(!o.ok, "AppOps 拒绝 pm grant 应失败");
        check(o.message.contains("pm grant 失败"), "失败说明应指向 pm grant");
        check(o.message.contains("自动回滚"), "失败应触发自动回滚");
        check(!f.mounts.containsKey("/system/etc/hosts"), "拒绝后已写入的 hosts 挂载必须卸载");
        check("127.0.0.1 localhost\n".equals(f.files.get("/system/etc/hosts")),
                "拒绝后 hosts 必须回到原内容");
        check(!f.granted("com.example.app", "android.permission.WRITE_SECURE_SETTINGS"),
                "AppOps 拒绝时权限不得变为已授予");
        check(f.commandsContaining("pm revoke").isEmpty(),
                "从未成功授予时不得再调用 pm revoke");
    }

    /** 受控测试包缺少权限条目时，整包在写入前拒绝，不能先改 hosts 再失败。 */
    private static void testAuthorizeMissingEntryBlocksWholePack() {
        FakeRunner f = new FakeRunner();
        f.files.put("/system/etc/hosts", "127.0.0.1 localhost\n");
        f.packages.add("com.example.app");
        CapabilityPack pack = pack("local.auth.missing",
                hostsAction("127.0.0.1", "ads.example.com"),
                authAction("com.example.app", "android.permission.CAMERA"));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(!o.ok && o.message.contains("权限条目不存在"), "缺权限条目应拒绝");
        check(f.commandsContaining("mount --bind").isEmpty(), "前置拒绝不得执行挂载");
        check(f.commandsContaining("pm grant").isEmpty(), "前置拒绝不得调用 pm grant");
        check("127.0.0.1 localhost\n".equals(f.files.get("/system/etc/hosts")),
                "前置拒绝不得修改 hosts");
    }

    // ------------------------------------------------------------ prop / ro

    private static void testRoPropUsesResetpropAndRestores() {
        FakeRunner f = new FakeRunner();
        f.props.put("ro.debuggable", "1");
        CapabilityPack pack = pack("local.ro.test", prop("ro.debuggable", "0"));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(o.ok, "ro 属性应成功：" + o.message);
        check("0".equals(f.props.get("ro.debuggable")), "resetprop 应写入白名单值");
        check(f.commandsStartingWith("setprop ").isEmpty(), "ro 属性不得走 setprop");
        check(f.commandsContaining("resetprop' -n 'ro.debuggable' '0'").size() == 1,
                "应使用 resetprop -n");
        CapabilityExecutor.Outcome rb = CapabilityExecutor.rollback(
                applied("local.ro.test", o.changes), f);
        check(rb.ok, "ro 回滚应成功：" + rb.message);
        check("1".equals(f.props.get("ro.debuggable")), "回滚应恢复旧值");
        check(f.commandsContaining("resetprop' -n 'ro.debuggable' '1'").size() == 1,
                "回滚也使用 resetprop -n 恢复旧值");
    }

    private static void testAvailabilityReasons() {
        FakeRunner f = new FakeRunner();
        f.props.put("ro.debuggable", "1");
        CapabilityPack ro = pack("local.ro.test", prop("ro.debuggable", "0"));
        check(CapabilityExecutor.availabilityProblem(ro, f) == null, "环境齐全应无问题");
        f.resetprop = null;
        String noRp = CapabilityExecutor.availabilityProblem(ro, f);
        check(noRp != null && noRp.contains("resetprop"), "缺 resetprop 应给出原因");
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(ro, f);
        check(!o.ok && o.message.contains("resetprop"), "缺 resetprop 应在应用前失败");
        check(f.props.get("ro.debuggable").equals("1"), "缺 resetprop 不得假装成功或改值");

        FakeRunner noRoot = new FakeRunner();
        noRoot.root = false;
        CapabilityPack dbg = pack("local.debug.test", prop("debug.dsh.x", "1"));
        String r = CapabilityExecutor.availabilityProblem(dbg, noRoot);
        check(r != null && r.contains("Root"), "无 Root 应给出原因");
        CapabilityExecutor.Outcome no = CapabilityExecutor.apply(dbg, noRoot);
        check(!no.ok && no.message.contains("Root"), "无 Root 应失败");

        FakeRunner noPm = new FakeRunner();
        noPm.install("com.example.app", "android.permission.WRITE_SECURE_SETTINGS", false);
        noPm.available.remove("pm");
        CapabilityPack auth = pack("local.auth.test",
                authAction("com.example.app", "android.permission.WRITE_SECURE_SETTINGS"));
        String p = CapabilityExecutor.availabilityProblem(auth, noPm);
        check(p != null && p.contains("pm"), "缺 pm 应给出原因");
        check(!CapabilityExecutor.apply(auth, noPm).ok, "缺 pm 应失败");

        FakeRunner noMount = new FakeRunner();
        noMount.available.remove("mount");
        CapabilityPack mount = pack("local.mount.test",
                mountAction("/data/adb/capability/local.mount.test/h", "/system/etc/hosts"));
        String mm = CapabilityExecutor.availabilityProblem(mount, noMount);
        check(mm != null && mm.contains("mount"), "缺 mount 应给出原因");
    }

    // ------------------------------------------------------------ 重启与回滚边界

    private static void testBootChangedAuthorizeStillRolledBack() {
        FakeRunner f = new FakeRunner();
        f.install("com.example.app", "android.permission.WRITE_SECURE_SETTINGS", true);
        // 模拟重启：属性/挂载已随重启消失，但授权仍保留。
        f.props.put("debug.dsh.persist", "1");
        List<AppliedPack.Change> ch = new ArrayList<AppliedPack.Change>();
        ch.add(new AppliedPack.Change("prop.set", "debug.dsh.persist", "0", "1"));
        ch.add(new AppliedPack.Change("hosts.add", "/system/etc/hosts",
                hash("a\n"), hash("b\n"), "/data/adb/capability/local.mix.test/hosts"));
        ch.add(new AppliedPack.Change("authorize.package", "com.example.app", "false", "true",
                "android.permission.WRITE_SECURE_SETTINGS"));
        AppliedPack old = new AppliedPack("local.mix.test", "混合", "1.0.0", "", "old-boot-id",
                1L, ch);
        CapabilityExecutor.Outcome rb = CapabilityExecutor.rollback(old, f);
        check(rb.ok, "重启后 authorize 仍应继续回滚：" + rb.message);
        check(rb.bootChanged, "标记 bootChanged");
        check(!f.granted("com.example.app", "android.permission.WRITE_SECURE_SETTINGS"),
                "重启后仍应撤销本包授予的权限");
        check(f.commandsContaining("pm revoke").size() == 1, "授权项必须实际 revoke");
        check(f.commandsStartingWith("umount ").isEmpty(), "重启后挂载已消失，不得误报/调用 umount");
        check("1".equals(f.props.get("debug.dsh.persist")), "重启后属性项跳过，不写回");
        check(rb.message.contains("设备已重启"), "结果应说明重启跳过");
    }

    private static void testBootChangedNoAuthClearsWithoutRoot() {
        FakeRunner f = new FakeRunner();
        f.root = false;
        List<AppliedPack.Change> ch = new ArrayList<AppliedPack.Change>();
        ch.add(new AppliedPack.Change("prop.set", "debug.dsh.persist", "0", "1"));
        ch.add(new AppliedPack.Change("hosts.add", "/system/etc/hosts",
                hash("a\n"), hash("b\n"), "/data/adb/capability/local.h.test/hosts"));
        AppliedPack old = new AppliedPack("local.h.test", "h", "1.0.0", "", "old-boot-id", 1L, ch);
        CapabilityExecutor.Outcome rb = CapabilityExecutor.rollback(old, f);
        check(rb.ok && rb.bootChanged, "重启后无授权项时无需 Root 即可清理记录");
        check(f.commands.isEmpty(), "重启跳过不应执行任何命令");
    }

    private static void testRollbackRejectsTamperedRecord() {
        FakeRunner f = new FakeRunner();
        List<AppliedPack.Change> ch = new ArrayList<AppliedPack.Change>();
        ch.add(new AppliedPack.Change("shell.exec", "id", "", "x"));
        // 即使 bootId 变化（走重启快捷路径），也必须先做白名单校验，不能借机清掉非法记录。
        AppliedPack current = new AppliedPack("local.bad.test", "坏记录", "1.0.0", "",
                "old-boot-id", 1L, ch);
        CapabilityExecutor.Outcome rb = CapabilityExecutor.rollback(current, f);
        check(!rb.ok, "回滚前再次白名单校验应拒绝非法记录");
        check(f.commandsStartingWith("setprop ").isEmpty()
                && f.commandsStartingWith("pm ").isEmpty()
                && f.commandsStartingWith("mount --bind ").isEmpty()
                && f.commandsStartingWith("umount ").isEmpty(),
                "非法记录不得执行任何写入/授权/挂载命令");
    }

    private static void testConflictHostsAndMountRejected() {
        FakeRunner f = new FakeRunner();
        CapabilityPack pack = pack("local.conflict.test",
                hostsAction("127.0.0.1", "ads.example.com"),
                mountAction("/data/adb/capability/local.conflict.test/h", "/system/etc/hosts"));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(!o.ok && o.message.contains("不能同时包含"), "hosts.add 与 mount.bind 并存应拒绝");
        check(f.commandsContaining("mount --bind").isEmpty(), "冲突包不得挂载");
    }

    private static void testDebugPropAndSchedulerStillWork() {
        FakeRunner f = new FakeRunner();
        f.props.put("debug.dsh.x", "old");
        f.files.put("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor", "schedutil");
        CapabilityPack pack = pack("local.old.test", prop("debug.dsh.x", "new"),
                sched("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor", "performance"));
        CapabilityExecutor.Outcome o = CapabilityExecutor.apply(pack, f);
        check(o.ok, "既有 prop/scheduler 行为应保持：" + o.message);
        check("new".equals(f.props.get("debug.dsh.x")), "debug 属性走 setprop");
        check("performance".equals(f.files.get(
                "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor")), "scheduler 写入节点");
        CapabilityExecutor.Outcome rb = CapabilityExecutor.rollback(
                applied("local.old.test", o.changes), f);
        check(rb.ok && "old".equals(f.props.get("debug.dsh.x"))
                && "schedutil".equals(f.files.get(
                "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor")), "既有回滚行为保持");
    }

    // ------------------------------------------------------------ 工具

    private static AppliedPack applied(String id, List<AppliedPack.Change> changes) {
        return new AppliedPack(id, "测试", "1.0.0", "", CapabilityExecutor.bootId(), 1L, changes);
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

    private static JSONObject hostsAction(String ip, String host) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "hosts.add");
            o.put("ip", ip);
            o.put("host", host);
            return o;
        } catch (Exception e) { throw new AssertionError(e); }
    }

    private static JSONObject mountAction(String source, String target) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "mount.bind");
            o.put("source", source);
            o.put("target", target);
            return o;
        } catch (Exception e) { throw new AssertionError(e); }
    }

    private static JSONObject authAction(String pkg, String permission) {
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

    /**
     * 纯内存假执行器：模拟 su、properties、文件、/proc/mounts、dumpsys/pm 状态。
     * 不触碰设备；记录执行过的命令以便断言只出现固定命令。
     */
    private static final class FakeRunner implements CapabilityExecutor.Runner {
        boolean root = true;
        String resetprop = "/data/adb/ksu/bin/resetprop";
        final Set<String> available = new HashSet<String>(Arrays.asList(
                "pm", "dumpsys", "mount", "umount", "sha256sum", "mkdir", "chmod", "chown", "chcon",
                "cp", "stat", "ls", "rm", "mv"));
        final Map<String, String> props = new HashMap<String, String>();
        final Map<String, String> files = new HashMap<String, String>();
        final Map<String, String> mounts = new HashMap<String, String>();
        final Map<String, String> modes = new HashMap<String, String>();
        final Map<String, String> owners = new HashMap<String, String>();
        final Map<String, String> contexts = new HashMap<String, String>();
        final Map<String, Map<String, Boolean>> perms = new HashMap<String, Map<String, Boolean>>();
        final Set<String> packages = new HashSet<String>();
        final List<String> commands = new ArrayList<String>();
        boolean corruptHostsHashAfterMount = false;
        boolean ignoreGrant = false;
        boolean denyGrant = false;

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

        List<String> commandsStartingWith(String prefix) {
            List<String> out = new ArrayList<String>();
            for (String c : commands) if (c.startsWith(prefix)) out.add(c);
            return out;
        }

        List<String> commandsContaining(String part) {
            List<String> out = new ArrayList<String>();
            for (String c : commands) if (c.contains(part)) out.add(c);
            return out;
        }

        public CapabilityExecutor.Result run(String script, int timeoutMs, boolean once) {
            commands.add(script);
            String s = script == null ? "" : script.trim();
            if (s.contains("for c in pm dumpsys")) {
                StringBuilder b = new StringBuilder();
                for (String c : new String[]{"pm", "dumpsys", "mount", "umount", "sha256sum",
                        "mkdir", "chmod", "chown", "chcon", "cp", "stat", "ls", "rm", "mv"}) {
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
                Matcher cm = Pattern.compile("cp -f '([^']*)' '([^']*)'").matcher(s);
                if (cm.find()) files.put(cm.group(2), files.get(cm.group(1)));
                return ok("");
            }
            if (s.contains("resolvedHosts")) return fail();
            if (s.contains("chcon \"$CTX\"")) {
                if (!root) return fail();
                Matcher cm = Pattern.compile("chcon \"\\$CTX\" '([^']*)'").matcher(s);
                if (cm.find()) {
                    contexts.put(cm.group(1), contexts.containsKey("/system/etc/hosts")
                            ? contexts.get("/system/etc/hosts") : "u:object_r:system_file:s0");
                }
                return ok("");
            }
            if (s.startsWith("stat -c '%a %u:%g' ")) {
                Matcher m = Pattern.compile("stat -c '%a %u:%g' '([^']*)'").matcher(s);
                if (!m.find() || (!files.containsKey(m.group(1)) && !m.group(1).startsWith("/data/adb/capability/"))) {
                    return fail();
                }
                String p = m.group(1);
                return ok((modes.containsKey(p) ? modes.get(p) : "644") + " "
                        + (owners.containsKey(p) ? owners.get(p) : "0:0"));
            }
            if (s.startsWith("ls -Z ")) {
                Matcher m = Pattern.compile("^ls -Z '([^']*)'").matcher(s);
                if (!m.find()) return fail();
                String p = m.group(1);
                return ok((contexts.containsKey(p) ? contexts.get(p)
                        : "u:object_r:system_file:s0") + "\n");
            }
            if (s.startsWith("chcon ")) {
                if (!root) return fail();
                String[] q = quoted(s);
                if (q.length < 2) return fail();
                contexts.put(q[1], q[0]);
                return ok("");
            }
            if (s.startsWith("set -e\numask 077\ncp -f ")) {
                if (!root) return fail();
                Matcher cm = Pattern.compile("cp -f '([^']*)' '([^']*)'").matcher(s);
                Matcher mm = Pattern.compile("chmod '([^']*)' '([^']*)'").matcher(s);
                Matcher om = Pattern.compile("chown '([^']*)' '([^']*)'").matcher(s);
                Matcher vm = Pattern.compile("mv -f '([^']*)' '([^']*)'").matcher(s);
                if (!cm.find() || !mm.find() || !om.find() || !vm.find()) return fail();
                String tmp = cm.group(2);
                files.put(tmp, files.get(cm.group(1)));
                modes.put(tmp, mm.group(1));
                owners.put(tmp, om.group(1));
                files.put(vm.group(2), files.remove(vm.group(1)));
                modes.put(vm.group(2), modes.containsKey(vm.group(1)) ? modes.remove(vm.group(1)) : "644");
                owners.put(vm.group(2), owners.containsKey(vm.group(1)) ? owners.remove(vm.group(1)) : "0:0");
                contexts.remove(tmp);
                return ok("");
            }
            if (s.startsWith("chmod ")) {
                if (!root) return fail();
                String[] q = quoted(s);
                if (q.length < 2) return fail();
                modes.put(q[1], q[0]);
                return ok("");
            }
            if (s.startsWith("chown ")) {
                if (!root) return fail();
                String[] q = quoted(s);
                if (q.length < 2) return fail();
                owners.put(q[1], q[0]);
                return ok("");
            }
            if (s.startsWith("mount --bind ")) {
                if (!root) return fail();
                String[] q = quoted(s);
                if (q.length < 2) return fail();
                mounts.put(q[1], q[0]);
                return ok("");
            }
            if (s.startsWith("umount ")) {
                if (!root) return fail();
                String[] q = quoted(s);
                if (q.length < 1) return fail();
                mounts.remove(q[0]);
                return ok("");
            }
            if (s.startsWith("rm -f ")) {
                String[] q = quoted(s);
                for (String p : q) files.remove(p);
                return ok("");
            }
            if (s.startsWith("sha256sum ")) {
                String[] q = quoted(s);
                if (q.length < 1) return fail();
                String content = contentFor(q[0]);
                if (content == null) return fail();
                if (corruptHostsHashAfterMount && mounts.containsKey(q[0])) content = content + "corrupt";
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
                props.put(q[0], q[1]);
                return ok("");
            }
            if (s.contains("resetprop' -n ")) {
                if (!root) return fail();
                Pattern p = Pattern.compile("'([^']*)' -n '([^']*)' '([^']*)'");
                Matcher m = p.matcher(s);
                if (!m.find()) return fail();
                if (resetprop == null) return fail();
                props.put(m.group(2), m.group(3));
                return ok("");
            }
            if (s.startsWith("cat ")) {
                String[] q = quoted(s);
                if (q.length < 1) return fail();
                if ("/proc/mounts".equals(q[0])) {
                    StringBuilder b = new StringBuilder(
                            "/dev/block/system /system ext4 ro 0 0\n");
                    for (Map.Entry<String, String> e : mounts.entrySet()) {
                        b.append(e.getValue()).append(' ').append(e.getKey())
                                .append(" ext4 rw 0 0\n");
                    }
                    return ok(b.toString());
                }
                if ("/proc/self/mountinfo".equals(q[0])) {
                    StringBuilder b = new StringBuilder(
                            "1 0 0:1 / / rootfs rw - rootfs none rw\n");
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
                if (denyGrant) return new CapabilityExecutor.Result(1,
                        "Error: appops denied (simulated denied permission)\n", false);
                if (!ignoreGrant) m.put(q[1], true);
                return ok("");
            }
            if (s.startsWith("pm revoke ")) {
                String[] q = quoted(s);
                if (q.length < 2 || !packages.contains(q[0])) return fail();
                Map<String, Boolean> m = perms.get(q[0]);
                if (m != null) m.put(q[1], false);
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
            String file = vm.group(2);
            String base = files.get("/system/etc/hosts");
            StringBuilder content = new StringBuilder(base == null ? "" : base);
            content.append('\n');
            for (String e : entries) content.append(e).append('\n');
            files.put(file, content.toString());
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
