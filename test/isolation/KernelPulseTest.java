package com.dsh.perf.root;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 纯 JVM 测试（不访问设备、不写文件）。
 * 命令：sh test/isolation/run.sh
 */
public final class KernelPulseTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        testParseSignals();
        testBaselineOnlyNewIsNew();
        testAvcDedup();
        testReadState();
        testSampler();
        testReadOnlyCommandsAndLimits();
        System.out.println("KernelPulseTest OK (" + checks + " checks)");
    }

    private static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError(msg);
    }

    private static void testParseSignals() {
        String log = "Kernel panic - not syncing: Attempted to kill init! exitcode=0x0000000b\n"
                + "[   12.345678] Internal error: Oops: 96000004 [#1] PREEMPT SMP\n"
                + "watchdog: BUG: soft lockup - CPU#0 stuck for 22s! [abc:123]\n"
                + "NMI watchdog: Watchdog detected hard LOCKUP on cpu 1\n"
                + "watchdog: BUG: watchdog bite detected on cpu 2\n"
                + "INFO: task jbd2/sda1-8:123 blocked for more than 120 seconds.\n"
                + "avc: denied { read write } for pid=123 comm=\"x\" path=\"/data\" "
                + "scontext=u:r:untrusted_app:s0 tcontext=u:object_r:system_data_file:s0 tclass=file permissive=0\n"
                + "normal kernel boot message\n";
        KernelPulse.Parsed p = KernelPulse.parse(log);
        check(p.count(KernelPulse.Kind.KERNEL_PANIC) == 1, "panic classified");
        check(p.count(KernelPulse.Kind.OOPS_BUG) == 1, "oops classified");
        check(p.count(KernelPulse.Kind.SOFT_LOCKUP) == 1, "soft lockup classified");
        check(p.count(KernelPulse.Kind.HARD_LOCKUP) == 1, "hard lockup classified");
        check(p.count(KernelPulse.Kind.WATCHDOG_BITE) == 1, "watchdog bite classified");
        check(p.count(KernelPulse.Kind.HUNG_TASK) == 1, "hung task classified");
        check(p.count(KernelPulse.Kind.AVC_DENIED) == 1, "avc classified");
        check(p.size() == 7, "no extra signals, got " + p.size());
        check(KernelPulse.parse("all fine\n").size() == 0, "clean log has no signals");
    }

    private static void testBaselineOnlyNewIsNew() {
        String oldPanic = "Kernel panic - not syncing: old baseline panic";
        String oldAvc = "avc: denied { read } for pid=10 comm=\"a\" scontext=u:r:a:s0 "
                + "tcontext=u:object_r:b:s0 tclass=file";
        String newAvc = "avc: denied { write } for pid=11 comm=\"a\" scontext=u:r:a:s0 "
                + "tcontext=u:object_r:c:s0 tclass=file";
        KernelPulse.Baseline base = KernelPulse.takeBaseline(oldPanic + "\n" + oldAvc);

        KernelPulse.Comparison same = KernelPulse.compare(base, oldPanic + "\n" + oldAvc);
        check(!same.shouldAbort(), "baseline-only must not abort");
        check(same.newSignals.isEmpty(), "baseline-only has no new signals");
        check(same.baselineSignals.size() == 2, "baseline signals recognised");

        KernelPulse.Comparison onlyAvc = KernelPulse.compare(base,
                oldPanic + "\n" + oldAvc + "\n" + newAvc);
        check(!onlyAvc.shouldAbort(), "new non-fatal avc must not abort");
        check(onlyAvc.newSignals.size() == 1, "new avc is new");
        check(onlyAvc.newSignals.get(0).kind == KernelPulse.Kind.AVC_DENIED, "new signal kind");

        KernelPulse.Comparison newPanic = KernelPulse.compare(base,
                oldPanic + "\n" + "Kernel panic - not syncing: a different panic");
        check(newPanic.shouldAbort(), "new fatal panic must abort");
        check(newPanic.newFatal.size() == 1, "new fatal listed");
        check(newPanic.newFatal.get(0).kind == KernelPulse.Kind.KERNEL_PANIC, "new fatal kind");

        KernelPulse.Comparison firstBaseline = KernelPulse.compare(null, newPanicText());
        check(firstBaseline.shouldAbort(), "empty baseline treats fatal as new");
    }

    private static String newPanicText() {
        return "Kernel panic - not syncing: fresh";
    }

    private static void testAvcDedup() {
        String a = "avc: denied { read write } for pid=100 comm=\"app\" path=\"/data\" "
                + "scontext=u:r:untrusted_app:s0 tcontext=u:object_r:system_data_file:s0 tclass=file permissive=0";
        String b = "[ 123.456] avc: denied { write read } for pid=200 comm=\"other\" path=\"/data\" "
                + "scontext=u:r:untrusted_app:s0 tcontext=u:object_r:system_data_file:s0 tclass=file permissive=1";
        KernelPulse.Parsed dedup = KernelPulse.parse(a + "\n" + b);
        check(dedup.count(KernelPulse.Kind.AVC_DENIED) == 1, "same avc contexts dedup despite pid/order");

        String c = "avc: denied { write read } for pid=200 comm=\"other\" path=\"/data\" "
                + "scontext=u:r:untrusted_app:s0 tcontext=u:object_r:system_data_file:s0 tclass=file";
        String d = "avc: denied { read write } for pid=100 comm=\"app\" path=\"/data\" "
                + "scontext=u:r:untrusted_app:s0 tcontext=u:object_r:system_data_file:s0 tclass=dir";
        check(KernelPulse.parse(c + "\n" + d).count(KernelPulse.Kind.AVC_DENIED) == 2, "different tclass not dedup");

        String panic = "Kernel panic - not syncing: x";
        check(KernelPulse.parse(panic + "\n[ 1.200] Kernel panic - not syncing: x")
                .count(KernelPulse.Kind.KERNEL_PANIC) == 1, "panic dedup across timestamps");
    }

    private static void testReadState() {
        KernelPulse.SourceRead denied = KernelPulse.classify("pstore", "cat /sys/fs/pstore/console-ramoops-0",
                new KernelPulse.CommandResult(1, "cat: /sys/fs/pstore/console-ramoops-0: Permission denied\n", false));
        check(denied.state == KernelPulse.ReadState.UNREADABLE, "permission denied -> unreadable");
        check(!denied.readable(), "unreadable is not readable");

        KernelPulse.SourceRead dmesg = KernelPulse.classify("dmesg", "dmesg 2>&1 | tail -n 2000",
                new KernelPulse.CommandResult(0, "dmesg: klogctl: Operation not permitted\n", false));
        check(dmesg.state == KernelPulse.ReadState.UNREADABLE, "dmesg restricted -> unreadable");

        KernelPulse.SourceRead missing = KernelPulse.classify("pstore", "cat /x",
                new KernelPulse.CommandResult(1, "cat: /x: No such file or directory\n", false));
        check(missing.state == KernelPulse.ReadState.MISSING, "missing file -> missing");

        KernelPulse.SourceRead empty = KernelPulse.classify("dmesg", "dmesg 2>&1 | tail -n 2000",
                new KernelPulse.CommandResult(0, "", false));
        check(empty.state == KernelPulse.ReadState.EMPTY, "empty output -> empty");
        check(empty.readable(), "empty readable source still counts as readable");

        KernelPulse.SourceRead ok = KernelPulse.classify("dmesg", "cmd",
                new KernelPulse.CommandResult(0, "Kernel panic - not syncing: x\n", false));
        check(ok.state == KernelPulse.ReadState.OK, "text -> ok");

        KernelPulse.SourceRead timeout = KernelPulse.classify("dmesg", "cmd",
                new KernelPulse.CommandResult(0, "", true));
        check(timeout.state == KernelPulse.ReadState.ERROR, "timeout -> error");
        check(KernelPulse.classify("dmesg", "cmd", null).state == KernelPulse.ReadState.ERROR,
                "null result -> error");
    }

    private static KernelPulse.CommandRunner fixedRunner(final String consoleText) {
        return new KernelPulse.CommandRunner() {
            public KernelPulse.CommandResult run(String command, int timeoutMs) {
                if (command.contains("console-ramoops-0")) {
                    return new KernelPulse.CommandResult(0, consoleText, false);
                }
                if (command.startsWith("dmesg")) {
                    return new KernelPulse.CommandResult(0, "", false);
                }
                return new KernelPulse.CommandResult(1,
                        "cat: " + command + ": No such file or directory", false);
            }
        };
    }

    private static void testSampler() throws Exception {
        final String baseAvc = "avc: denied { read } for pid=1 comm=\"a\" scontext=u:r:a:s0 "
                + "tcontext=u:object_r:b:s0 tclass=file";
        KernelPulse.BaselineCapture cap = KernelPulse.captureBaseline(fixedRunner(baseAvc), 1000);
        check(cap.hasReadableSource(), "baseline has readable source");
        check(cap.baseline.parsed.count(KernelPulse.Kind.AVC_DENIED) == 1, "baseline parsed");

        final String live = baseAvc + "\nKernel panic - not syncing: injected\n";
        final CountDownLatch latch = new CountDownLatch(1);
        final boolean[] aborted = {false};
        final KernelPulse.Sampler sampler = new KernelPulse.Sampler(fixedRunner(live), 20L, 500);
        sampler.startWithBaseline(cap.baseline, new KernelPulse.Listener() {
            public void onPoll(KernelPulse.Snapshot snapshot) {
                if (snapshot.shouldAbort()) {
                    aborted[0] = true;
                    latch.countDown();
                }
            }
        });
        boolean fired;
        try {
            fired = latch.await(3, TimeUnit.SECONDS);
        } finally {
            sampler.stop();
        }
        check(fired && aborted[0], "sampler detects new fatal signal");
        KernelPulse.Snapshot snap = sampler.snapshot();
        check(snap != null && snap.monitoringEffective(), "readable sources mean monitoring effective");
        check(snap.shouldAbort(), "snapshot shouldAbort");
        check(snap.summaryZh().contains("无法保证回滚"), "snapshot carries limitation");

        KernelPulse.CommandRunner denied = new KernelPulse.CommandRunner() {
            public KernelPulse.CommandResult run(String command, int timeoutMs) {
                return new KernelPulse.CommandResult(1, "Permission denied", false);
            }
        };
        KernelPulse.Sampler none = new KernelPulse.Sampler(denied, 50L, 500);
        none.poll();
        KernelPulse.Snapshot deniedSnap = none.snapshot();
        check(deniedSnap != null && !deniedSnap.monitoringEffective(), "all unreadable is not effective");
        check(deniedSnap.summaryZh().contains("不可读"), "all unreadable reports unreadable");
        check(deniedSnap.summaryZh().contains("不能声称监控有效"), "all unreadable does not claim monitoring");
    }

    private static void testReadOnlyCommandsAndLimits() {
        for (String cmd : KernelPulse.SOURCE_COMMANDS) {
            check(cmd.startsWith("cat ") || cmd.startsWith("dmesg "), "only fixed read commands: " + cmd);
            String low = cmd.toLowerCase(java.util.Locale.ROOT);
            check(!low.contains("setprop") && !low.contains("setenforce"), "no property writes: " + cmd);
            check(!low.contains("rm ") && !low.contains("kill ") && !low.contains("mount "), "no destructive cmd: " + cmd);
            check(!low.contains("chmod") && !low.contains("echo ") && !low.contains("tee ") && !low.contains("dd "),
                    "no writer cmd: " + cmd);
            check(!low.contains(">>") && !low.contains(" > "), "no output redirection: " + cmd);
        }
        check(KernelPulse.SOURCE_NAMES.length == KernelPulse.SOURCE_COMMANDS.length, "source names aligned");
        check(KernelPulse.LIMITATIONS_ZH.contains("无法保证回滚"), "limitation mentions no rollback guarantee");
        check(KernelPulse.LIMITATIONS_ZH.contains("应用可能已无法运行"), "limitation mentions app may not run");
        check(KernelPulse.LIMITATIONS_ZH.contains("不写文件"), "limitation mentions no writes");
    }
}
