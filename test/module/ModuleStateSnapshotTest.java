package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 纯 JVM：模块开关快照序列化与差异预览（不写系统、不依赖 Android）。 */
public class ModuleStateSnapshotTest {
    private static void check(boolean v, String m) {
        if (!v) throw new AssertionError(m);
    }

    public static void main(String[] args) {
        List<ModuleStateSnapshot.Entry> current = Arrays.asList(
                new ModuleStateSnapshot.Entry("alpha", "Alpha", "1.0", false),
                new ModuleStateSnapshot.Entry("zygisksu", "Zygisk", "1", true),
                new ModuleStateSnapshot.Entry("changed", "Changed", "2.0", true),
                new ModuleStateSnapshot.Entry("same", "Same", "1", true),
                new ModuleStateSnapshot.Entry("weird", "A\tB\nC\\D", "1", false)
        );
        ModuleStateSnapshot.Snapshot snap = ModuleStateSnapshot.capture(
                123456789L, "boot-1", "late-load", Arrays.asList(
                        new ModuleStateSnapshot.Entry("alpha", "Alpha", "1.0", true),
                        new ModuleStateSnapshot.Entry("zygisksu", "Zygisk", "1", false),
                        new ModuleStateSnapshot.Entry("changed", "Changed", "1.0", true),
                        new ModuleStateSnapshot.Entry("same", "Same", "1", true),
                        new ModuleStateSnapshot.Entry("gone", "Gone", "1", true),
                        new ModuleStateSnapshot.Entry("weird", "A\tB\nC\\D", "1", true)
                ));
        String text = ModuleStateSnapshot.serialize(snap);
        ModuleStateSnapshot.Snapshot parsed = ModuleStateSnapshot.parse(text);
        check(parsed != null, "parse returned null");
        check(parsed.version == 2, "version");
        check(parsed.takenAt == 123456789L, "time");
        check(parsed.bootId.equals("boot-1"), "bootId");
        check(parsed.channel.equals("late-load"), "channel");
        check(parsed.entries.size() == 6, "entry count");
        check(parsed.entries.get(5).name.equals("A\tB\nC\\D"), "escaping roundtrip");
        check(parsed.entries.get(0).enabled, "enabled roundtrip");

        ModuleStateSnapshot.Diff d = ModuleStateSnapshot.preview(parsed, current);
        check(d.changes.size() == 2, "changes=" + d.changes.size());
        boolean alpha = false, weird = false;
        for (ModuleStateSnapshot.Change c : d.changes) {
            if (c.id.equals("alpha") && !c.before && c.after) alpha = true;
            if (c.id.equals("weird") && !c.before && c.after) weird = true;
        }
        check(alpha && weird, "change plan");
        check(d.unchanged == 1, "unchanged=" + d.unchanged);
        check(d.skipped.size() == 3, "skipped=" + d.skipped.size());

        List<ModuleStateSnapshot.Entry> currentEmptyVersion = Arrays.asList(
                new ModuleStateSnapshot.Entry("alpha", "Alpha", "", false),
                new ModuleStateSnapshot.Entry("zygisksu", "Zygisk", "1", true),
                new ModuleStateSnapshot.Entry("changed", "Changed", "2.0", true),
                new ModuleStateSnapshot.Entry("same", "Same", "1", true),
                new ModuleStateSnapshot.Entry("weird", "A\tB\nC\\D", "1", false)
        );
        ModuleStateSnapshot.Diff d2 = ModuleStateSnapshot.preview(parsed, currentEmptyVersion);
        boolean alphaSkipped = false;
        for (String skip : d2.skipped) if (skip.startsWith("alpha：版本已变化")) alphaSkipped = true;
        check(alphaSkipped, "snapshot version but current empty must be skipped");
        ModuleStateSnapshot.Snapshot caseChange = ModuleStateSnapshot.capture(0, "", "", Arrays.asList(
                new ModuleStateSnapshot.Entry("alpha", "Alpha", " 1.0 ", true)));
        ModuleStateSnapshot.Diff d3 = ModuleStateSnapshot.preview(caseChange, Arrays.asList(
                new ModuleStateSnapshot.Entry("alpha", "Alpha", "1.0", false)));
        check(d3.changes.size() == 1 && d3.skipped.isEmpty(), "normalized version should still restore");
        String diffText = ModuleStateSnapshot.diffText(d);
        check(diffText.indexOf("将修改 2 个") >= 0, "diff says change count");
        check(diffText.indexOf("zygisksu") >= 0, "protected listed as skip");
        check(diffText.indexOf("版本已变化") >= 0, "version change reason");
        check(diffText.indexOf("未安装") >= 0, "missing reason");

        check(ModuleStateSnapshot.parse("garbage") == null, "garbage parse");
        check(ModuleStateSnapshot.parse("1\n0\n\n\n") == null, "wrong version");
        check(ModuleStateSnapshot.parse(ModuleStateSnapshot.serialize(
                ModuleStateSnapshot.capture(0, "", "", new ArrayList<ModuleStateSnapshot.Entry>()))) != null,
                "empty snapshot parse");
        System.out.println("ModuleStateSnapshotTest OK (roundtrip, diff, escaping, schema)");
    }
}
