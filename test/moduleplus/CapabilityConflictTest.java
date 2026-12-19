package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 纯 JVM：能力包动作目标与已安装模块的冲突检查；不执行任何动作。 */
public final class CapabilityConflictTest {
    private static int checks = 0;

    public static void main(String[] args) {
        String json = "{"
                + "\"format\":1,\"id\":\"local.conflict.check\",\"name\":\"冲突示例\","
                + "\"version\":\"1.0.0\",\"minSdk\":24,\"maxSdk\":1000,"
                + "\"actions\":["
                + "{\"type\":\"prop.set\",\"key\":\"debug.demo.flag\",\"value\":\"on\"},"
                + "{\"type\":\"hosts.add\",\"ip\":\"127.0.0.1\",\"host\":\"ads.example.com\"},"
                + "{\"type\":\"scheduler.set\",\"path\":\"/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor\",\"value\":\"performance\"}"
                + "]}";
        CapabilityPack.Result parsed = CapabilityPack.parse(json, 34);
        check(parsed.isValid() && parsed.pack != null, "测试能力包应通过校验");

        ModuleSafety.ModuleSnapshot module = new ModuleSafety.Builder("conflicter")
                .moduleProp(prop("conflicter"))
                .enabled(true)
                .text("system.prop", "debug.demo.flag=0\nro.build.vendor=1\n")
                .file("system/etc/hosts")
                .text("service.sh", "echo performance > /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor\n")
                .build();
        List<ModuleSafety.Finding> findings = CapabilityConflictCheck.check(parsed.pack,
                Arrays.asList(module));
        check(has(findings, "CAPABILITY_PROP_CONFLICT"), "系统属性冲突");
        check(has(findings, "CAPABILITY_HOSTS_CONFLICT"), "hosts 冲突");
        check(has(findings, "CAPABILITY_SCHEDULER_CONFLICT"), "调度节点冲突");
        for (ModuleSafety.Finding f : findings) {
            check(f.severity == ModuleSafety.Severity.HIGH, "冲突应为 HIGH: " + f.code);
            check(f.requiresConfirmation, "冲突需二次确认: " + f.code);
            check(f.message.contains("conflicter"), "冲突原因应指出模块: " + f.code);
            check(!f.evidence.contains(".sh") && !f.evidence.contains("echo"), "不拼接脚本正文");
        }

        // 关闭的模块不参与冲突；一次性模块也不参与。
        ModuleSafety.ModuleSnapshot disabled = new ModuleSafety.Builder("off")
                .moduleProp(prop("off")).enabled(false)
                .text("system.prop", "debug.demo.flag=0\n").build();
        ModuleSafety.ModuleSnapshot oneshot = new ModuleSafety.Builder("oneshot")
                .moduleProp(prop("oneshot") + "oneshot=1\n").enabled(true)
                .text("system.prop", "debug.demo.flag=0\n").build();
        check(CapabilityConflictCheck.check(parsed.pack, Arrays.asList(disabled, oneshot)).isEmpty(),
                "关闭/一次性模块不应报冲突");

        // 无冲突时为空，不凭空制造结论。
        ModuleSafety.ModuleSnapshot other = new ModuleSafety.Builder("other")
                .moduleProp(prop("other")).enabled(true)
                .text("system.prop", "debug.other.flag=1\n").build();
        check(CapabilityConflictCheck.check(parsed.pack, Arrays.asList(other)).isEmpty(),
                "不同目标不应报冲突");

        check(CapabilityConflictCheck.check(null, Arrays.asList(module)).isEmpty(), "空能力包返回空");
        check(CapabilityConflictCheck.check(parsed.pack, null).isEmpty(), "空模块列表返回空");

        // 冲突检查不得修改输入。
        List<ModuleSafety.ModuleSnapshot> list = new ArrayList<ModuleSafety.ModuleSnapshot>();
        list.add(module);
        CapabilityConflictCheck.check(parsed.pack, list);
        check(list.size() == 1 && list.get(0) == module, "输入列表保持不变");

        System.out.println("CapabilityConflictTest: " + checks + " 项通过");
    }

    private static String prop(String id) {
        return "id=" + id + "\nname=" + id + "\nversion=1\nversionCode=1\nauthor=t\ndescription=t\n";
    }

    private static boolean has(List<ModuleSafety.Finding> findings, String code) {
        for (ModuleSafety.Finding f : findings) if (f.code.equals(code)) return true;
        return false;
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }
}
