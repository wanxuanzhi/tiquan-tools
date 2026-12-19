package com.dsh.perf.root;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** 纯 JVM：成功启动记录的启动风暴提醒阈值/构建指纹变化；不接触设备。 */
public class BootStormTest {
    private static void check(boolean v, String m) {
        if (!v) throw new AssertionError(m);
    }

    private static ModuleSafety.BootRecord r(long wall, int count, long up, String fp) {
        return new ModuleSafety.BootRecord(wall, count, up, fp);
    }

    public static void main(String[] args) {
        long now = 10_000_000L;
        long min = 60_000L;
        List<ModuleSafety.BootRecord> three = Arrays.asList(
                r(now - 9 * min, 100, 15, "build-A"),
                r(now - 5 * min, 101, 20, "build-B"),
                r(now - 1 * min, 102, 5, "build-C"));
        BootStorm.Result a = BootStorm.analyze(three, now);
        check(a.recentCount == 3 && a.suspected, "recent 3 suspected");
        check(a.buildChanged, "build changed should be true");
        check(BootStorm.summary(a).contains("疑似启动风暴"), "summary warning");
        check(BootStorm.summary(a).contains("不是诊断"), "summary disclaimer");
        check(BootStorm.recordsText(a.recent).contains("bootCount=102"), "record text");

        List<ModuleSafety.BootRecord> older = Arrays.asList(
                r(now - 40 * min, 100, 15, "build-A"),
                r(now - 25 * min, 101, 20, "build-A"),
                r(now - 1 * min, 102, 5, "build-A"));
        BootStorm.Result b = BootStorm.analyze(older, now);
        check(b.recentCount == 1 && !b.suspected, "old records not storm");
        check(!b.buildChanged, "same build");
        check(BootStorm.summary(b).contains("未达到提醒阈值"), "below threshold summary");

        List<ModuleSafety.BootRecord> twoChanged = Arrays.asList(
                r(now - 3 * min, 100, 5, "build-A"),
                r(now - 1 * min, 101, 5, "build-B"));
        BootStorm.Result c = BootStorm.analyze(twoChanged, now);
        check(c.recentCount == 2 && !c.suspected && c.buildChanged, "two builds changed");
        check(BootStorm.summary(c).contains("可能是系统/OTA"), "OTA caveat");

        check(BootStorm.analyze(Collections.<ModuleSafety.BootRecord>emptyList(), now).recentCount == 0,
                "empty");
        System.out.println("BootStormTest OK (threshold, fingerprints, disclaimers)");
    }
}
