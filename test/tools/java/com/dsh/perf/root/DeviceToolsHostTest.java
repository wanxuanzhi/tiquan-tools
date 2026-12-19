package com.dsh.perf.root;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;

/**
 * DeviceTools 的主机纯 JVM 测试：只覆盖不依赖 Android 运行时的解析/格式化逻辑。
 * 不安装 APK、不操作手机/模拟器、不初始化 Shizuku/Root。
 */
public final class DeviceToolsHostTest {
    private static int passed = 0;

    private DeviceToolsHostTest() {}

    public static void main(String[] args) {
        testGetpropParse();
        testPropertyFileFallback();
        testPropertyFormatting();
        testMeminfoParse();
        testFormatBytes();
        testFormatDuration();
        testThermalParse();
        testTextMappings();
        testBootReason();
        testFloatFormatting();
        System.out.println("DeviceToolsHostTest OK (" + passed + " checks)");
    }

    private static void testGetpropParse() {
        String raw = "[ro.product.model]: [Pixel 7]\n"
                + "[ro.build.version.release]: [14]\n"
                + "[debug.sf.hw]: [1]\n"
                + "[empty.prop]: []\n"
                + "[weird.value]: [a]b: [c]]\n"
                + "not a property line\n"
                + "[no.value]: [x] trailing\n";
        SortedMap<String, String> map = DeviceTools.parseGetprop(raw);
        eq(5, map.size(), "getprop 解析条目数");
        eq("debug.sf.hw", map.firstKey(), "getprop 按 key 排序（首项）");
        eq("Pixel 7", map.get("ro.product.model"), "getprop 普通值");
        eq("", map.get("empty.prop"), "getprop 空值");
        eq("a]b: [c]", map.get("weird.value"), "getprop 值含 ] 和 :");
        check(!map.containsKey("no.value"), "忽略损坏行");
        List<String> lines = DeviceTools.formatPropertyLines(map);
        eq(5, lines.size(), "key=value 行数");
        check(lines.get(0).startsWith("debug.sf.hw="), "行按 key 排序");
    }

    private static void testPropertyFileFallback() {
        String raw = "# comment\nro.a=1\n ro.b = two words \nbadline\n= nokey\nro.empty=\n";
        SortedMap<String, String> map = DeviceTools.parsePropertyFile(raw);
        eq(3, map.size(), "build.prop 解析条目数");
        eq("1", map.get("ro.a"), "build.prop 普通值");
        eq("two words", map.get("ro.b"), "build.prop 值空格");
        eq("", map.get("ro.empty"), "build.prop 空值");
    }

    private static void testPropertyFormatting() {
        Map<String, String> input = new LinkedHashMap<String, String>();
        input.put("z.key", "3");
        input.put("a.key", "1");
        input.put("m.key", "2");
        eq(Arrays.asList("a.key=1", "m.key=2", "z.key=3"),
                DeviceTools.formatPropertyLines(input), "属性格式化排序");
        eq(0, DeviceTools.formatPropertyLines(null).size(), "空属性 map");
    }

    private static void testMeminfoParse() {
        String raw = "MemTotal:       7672832 kB\n"
                + "MemFree:        1000000 kB\n"
                + "MemAvailable:   3000000 kB\n"
                + "Buffers:        50000 kB\n"
                + "Cached:         1500000 kB\n"
                + "SwapTotal:      2097152 kB\n"
                + "SwapFree:       2097151 kB\n"
                + "HugePages_Total:       0\n";
        Map<String, Long> map = DeviceTools.parseMeminfoKb(raw);
        eq(7, map.size(), "meminfo 解析条目数");
        eq(Long.valueOf(7672832L), map.get("MemTotal"), "MemTotal");
        eq(Long.valueOf(3000000L), map.get("MemAvailable"), "MemAvailable");
        eq(Long.valueOf(2097151L), map.get("SwapFree"), "SwapFree");
        check(!map.containsKey("HugePages_Total"), "无单位项被跳过");
    }

    private static void testFormatBytes() {
        eq("0 B", DeviceTools.formatBytes(0L), "formatBytes 0");
        eq("1023 B", DeviceTools.formatBytes(1023L), "formatBytes 1023");
        eq("1.00 KiB", DeviceTools.formatBytes(1024L), "formatBytes KiB");
        eq("1.50 KiB", DeviceTools.formatBytes(1536L), "formatBytes 1.5 KiB");
        eq("1.00 GiB", DeviceTools.formatBytes(1073741824L), "formatBytes GiB");
        eq("7.32 GiB", DeviceTools.formatBytes(7672832L * 1024L), "formatBytes meminfo 总量");
        eq("不可用", DeviceTools.formatBytes(-1L), "formatBytes 负数");
    }

    private static void testFormatDuration() {
        eq("不可用", DeviceTools.formatDuration(-1L), "时长负数");
        eq("0秒", DeviceTools.formatDuration(0L), "时长 0");
        eq("59秒", DeviceTools.formatDuration(59000L), "时长 59 秒");
        eq("1分0秒", DeviceTools.formatDuration(60000L), "时长 1 分");
        eq("1小时0分0秒", DeviceTools.formatDuration(3600000L), "时长 1 小时");
        eq("1天1小时1分1秒", DeviceTools.formatDuration(90061000L), "时长 1 天 1 小时");
    }

    private static void testThermalParse() {
        String dump = "thermal_zone10\tgpu\t42000\n"
                + "thermal_zone2\tcpu-0-0\t33500\n"
                + "thermal_zone0\tbattery\t330\n"
                + "thermal_zone99\tbad\t-5\n"
                + "thermal_zone3\tweird\t32\n"
                + "thermal_zone7\tempty\t\n";
        List<DeviceTools.ThermalZone> zones = DeviceTools.parseThermalDump(dump);
        eq(4, zones.size(), "有效热区数量");
        eq("thermal_zone0", zones.get(0).zone, "热区按编号排序 0");
        eq("thermal_zone2", zones.get(1).zone, "热区按编号排序 2");
        eq("thermal_zone3", zones.get(2).zone, "热区按编号排序 3");
        eq("thermal_zone10", zones.get(3).zone, "热区按编号排序 10");
        approx(33.0f, zones.get(0).celsius, "0.1°C 换算");
        approx(33.5f, zones.get(1).celsius, "毫摄氏度换算");
        approx(32.0f, zones.get(2).celsius, "摄氏度原值");
        approx(42.0f, zones.get(3).celsius, "42°C 换算");
        List<String> lines = DeviceTools.formatThermalZones(zones);
        check(lines.get(0).contains("33.0°C"), "格式化 0.1°C");
        check(lines.get(3).contains("42.0°C"), "格式化 42°C");
        approx(33.5f, DeviceTools.parseThermalCelsius("33500"), "解析 33500");
        approx(33.0f, DeviceTools.parseThermalCelsius("330"), "解析 330");
        check(DeviceTools.parseThermalCelsius("0") < 0f, "0 无效");
        check(DeviceTools.parseThermalCelsius("126000") < 0f, "超范围无效");
        check(DeviceTools.parseThermalCelsius("abc") < 0f, "非数字无效");
    }

    private static void testTextMappings() {
        eq("充电中", DeviceTools.batteryStatusText(2), "status charging");
        eq("放电中", DeviceTools.batteryStatusText(3), "status discharging");
        eq("已充满", DeviceTools.batteryStatusText(5), "status full");
        check(DeviceTools.batteryStatusText(99).contains("99"), "status 未知");
        eq("良好", DeviceTools.batteryHealthText(2), "health good");
        eq("过热", DeviceTools.batteryHealthText(3), "health overheat");
        eq("过冷", DeviceTools.batteryHealthText(7), "health cold");
        eq("未连接电源", DeviceTools.pluggedText(0), "plugged none");
        eq("AC 充电器", DeviceTools.pluggedText(1), "plugged ac");
        eq("USB", DeviceTools.pluggedText(2), "plugged usb");
        eq("无线充电", DeviceTools.pluggedText(4), "plugged wireless");
        check(DeviceTools.pluggedText(1 | 2).contains("AC 充电器")
                && DeviceTools.pluggedText(1 | 2).contains("USB"), "plugged 组合");
        eq("后置", DeviceTools.cameraFacingText(1), "facing back");
        eq("前置", DeviceTools.cameraFacingText(0), "facing front");
        eq("外置", DeviceTools.cameraFacingText(2), "facing external");
        eq("HDR10", DeviceTools.hdrTypeName(2), "hdr 10");
        eq("HDR10+", DeviceTools.hdrTypeName(4), "hdr 10+");
        eq("HLG", DeviceTools.hdrTypeName(3), "hdr hlg");
        eq("Dolby Vision", DeviceTools.hdrTypeName(1), "hdr dv");
    }

    private static void testBootReason() {
        eq("常规重启", DeviceTools.describeBootReason("reboot"), "boot reboot");
        eq("看门狗/无响应复位", DeviceTools.describeBootReason("watchdog"), "boot watchdog");
        eq("看门狗/无响应复位", DeviceTools.describeBootReason("reboot,watchdog"), "boot composite");
        eq("内核崩溃", DeviceTools.describeBootReason("kernel_panic"), "boot panic");
        eq("硬件复位", DeviceTools.describeBootReason("hardware_reset"), "boot hw reset");
        eq("温度触发", DeviceTools.describeBootReason("shutdown,thermal"), "boot thermal");
        eq("用户主动重启", DeviceTools.describeBootReason("userrequested"), "boot user");
        eq("系统更新", DeviceTools.describeBootReason("ota"), "boot ota");
        eq("未提供", DeviceTools.describeBootReason(""), "boot empty");
        eq("未提供", DeviceTools.describeBootReason(null), "boot null");
        eq("未知", DeviceTools.describeBootReason("unknown"), "boot unknown");
        eq("未知", DeviceTools.describeBootReason("vendor_special_reason"), "boot 未识别");
    }

    private static void testFloatFormatting() {
        eq("[4.3, 4.7] mm", DeviceTools.formatFloatArray(new float[]{4.3f, 4.7f}, " mm"),
                "浮点数组格式化");
        eq("未提供", DeviceTools.formatFloatArray(null, " mm"), "空浮点数组 null");
        eq("未提供", DeviceTools.formatFloatArray(new float[0], " mm"), "空浮点数组");
        eq("4", DeviceTools.formatNumber(4.0f, 2), "数字去尾 0");
        eq("4.26", DeviceTools.formatNumber(4.256f, 2), "数字两位");
        eq(5, DeviceTools.thermalZoneIndex("thermal_zone5"), "热区编号");
        eq(Integer.MAX_VALUE, DeviceTools.thermalZoneIndex("nope"), "无编号热区");
    }

    private static void eq(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + "：expected=[" + expected + "] actual=[" + actual + "]");
        }
        passed++;
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
        passed++;
    }

    private static void approx(float expected, float actual, String msg) {
        if (Float.isNaN(actual) || Math.abs(expected - actual) > 0.001f) {
            throw new AssertionError(msg + "：expected=[" + expected + "] actual=[" + actual + "]");
        }
        passed++;
    }
}
