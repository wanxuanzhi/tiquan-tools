package com.dsh.perf.root;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Host-only tests for HotStartModules.
 *
 * These tests never touch the phone: RootBridge is replaced by the test stub,
 * so runRoot() only records the command and returns scripted output. The only
 * shell execution is "sh -n" (syntax check) on the generated runner script.
 */
final class HotStartModulesHostTest {
    private static int passed = 0;

    private HotStartModulesHostTest() {}

    public static void main(String[] args) throws Exception {
        testInspectReady();
        testInspectNonReadyAndOldSemantics();
        testStateBootIsolation();
        testActivateOrderAndScript();
        testActivateSkipsWhenWhitelistReady();
        testActivateRefusesLocked();
        testActivateRefusesNoRoot();
        testActivateRefusesMissingRequiredModule();
        testInspectWithoutRoot();
        System.out.println("ALL PASS (" + passed + " checks)");
    }

    private static void testInspectReady() throws Exception {
        RootBridge.reset();
        RootBridge.reply(0, inspect(true, true, true, true, true, true, true, true, true, false, "boot-1"), false);
        HotStartModules.State s = HotStartModules.inspect();
        check(s.root, "ready.root");
        check(s.bootId.equals("boot-1"), "ready.bootId");
        check(s.zyInstalled && s.zyEnabled && s.zyRunning, "ready.zy old flags");
        check(s.vecInstalled && s.vecEnabled && s.vecRunning, "ready.vec old flags");
        check(s.hotRunning(), "ready.hotRunning");
        check(s.installReady(), "ready.installReady");
        check(s.zygoteInjected && s.zygotePid == 4242, "ready.zygote evidence");
        check(s.vectorNamespaceOk && s.vectorInjected, "ready.vector evidence");
        check(s.tunerInstalled && s.tunerEnabled && s.tunerApplied && s.tunerRunning, "ready.tuner evidence");
        check(s.freeppsInstalled && s.freeppsEnabled && s.freeppsRunning, "ready.freepps evidence");
        check(s.zygiskReady(), "ready.zygiskReady");
        check(s.vectorReady(), "ready.vectorReady");
        check(s.tunerReady() && s.freeppsReady(), "ready.tuner/freeppsReady");
        check(s.whitelistReady(), "ready.whitelistReady");
        check(!s.planActive(), "ready.not plan active");
        check(s.planStatus.equals("DONE"), "ready.planStatus");
        check(s.planStep.equals("done"), "ready.planStep");
        check(s.planMessage.equals("all whitelisted modules ready"), "ready.planMessage");
        check(s.stepZygisksu.equals("SKIPPED") && s.stepZygote.equals("SKIPPED"), "ready.step zy");
        check(s.stepVector.equals("OK") && s.stepTuner.equals("OK") && s.stepFreepps.equals("OK"), "ready.step rest");
        String inspectScript = RootBridge.scripts.get(0);
        syntaxCheck(inspectScript);
        check(inspectScript.contains("HOT_LOCK") && inspectScript.contains("HOT_TAPP") && inspectScript.contains("HOT_FPID"), "inspect.evidence keys");
        check(inspectScript.contains("vector_logged"), "inspect.vector evidence helper");
        check(!inspectScript.contains("setprop ctl.restart"), "inspect.read-only no restart");
        check(!inspectScript.contains("kill -9"), "inspect.read-only no kill");
        RootBridge.reset();
    }

    private static void testInspectNonReadyAndOldSemantics() {
        RootBridge.reset();
        RootBridge.reply(0, inspect(true, true, false, true, false, false, false, false, false, false, null), false);
        HotStartModules.State s = HotStartModules.inspect();
        check(s.root && s.installReady(), "notready.installReady");
        check(s.zyRunning && s.vecRunning, "notready.processes running");
        check(s.hotRunning(), "notready.old hotRunning ignores injection");
        check(!s.zygiskReady() && !s.vectorReady(), "notready.new evidence gates");
        check(!s.whitelistReady(), "notready.whitelistReady false");
        check(s.planStatus.equals("IDLE"), "notready.default plan IDLE");
        RootBridge.reset();
    }

    private static void testStateBootIsolation() {
        RootBridge.reset();
        RootBridge.reply(0, inspect(true, true, true, true, true, true, true, true, true, false, "old-boot"), false);
        HotStartModules.State s = HotStartModules.inspect();
        check(s.whitelistReady(), "oldboot.physical evidence still parsed");
        check(s.planStatus.equals("IDLE"), "oldboot.state ignored");
        check(s.stepZygisksu.length() == 0, "oldboot.steps ignored");
        RootBridge.reset();
    }

    private static void testActivateOrderAndScript() throws Exception {
        RootBridge.reset();
        RootBridge.reply(0, inspect(true, true, false, false, false, false, false, false, false, false, null), false);
        RootBridge.reply(0, "launched", false);
        RootBridge.CmdResult r = HotStartModules.activate();
        check(r.ok(), "activate.launch ok");
        check(RootBridge.scripts.size() == 2, "activate.expected inspect+launch");
        String launch = RootBridge.scripts.get(1);
        check(launch.contains("base64 -d > /data/local/tmp/dsh_hotstart.sh"), "activate.script file");
        String decoded = decodeLaunch(launch);
        check(decoded != null && decoded.length() > 1000, "activate.decoded");
        int zy = decoded.indexOf("# STEP 1: zygisksu");
        int zg = decoded.indexOf("# STEP 2");
        int vec = decoded.indexOf("# STEP 3: zygisk_vector");
        int tuner = decoded.indexOf("# STEP 4: KernelSU-Tuner");
        int free = decoded.indexOf("# STEP 5: FreePPS");
        check(zy > 0 && zy < zg && zg < vec && vec < tuner && tuner < free, "activate.order");
        check(count(decoded, "setprop ctl.restart zygote") == 1, "activate.single zygote restart");
        check(decoded.contains("RESTART_MARK") && decoded.contains("zygote restart already attempted"), "activate.restart marker");
        check(decoded.contains("setsid nohup sh \"$ZY/late-load.sh\""), "activate.zygisk late-load");
        check(decoded.contains("nsenter -t 1 -m"), "activate.vector init-ns");
        check(decoded.contains("vector_logged_after"), "activate.vector verbose evidence");
        check(decoded.contains("tuner_ready") && decoded.contains(".applied.$BOOT_ID"), "activate.tuner evidence");
        check(decoded.contains("pidof FreePPS"), "activate.freepps PID evidence");
        check(!decoded.contains("签证"), "activate.never 签证");
        check(!decoded.contains("HyperCeiler"), "activate.never unknown Xposed APK");
        check(!decoded.contains("zygisk_lsposed"), "activate.never LSPosed");
        check(count(decoded, "/data/adb/modules/*") == 0, "activate.never enumerate arbitrary modules");
        check(!decoded.contains("am start"), "activate.no foreground Activity");
        check(decoded.contains("trap 'rm -rf \"$LOCK\"' EXIT"), "activate.cleanup lock trap");
        check(decoded.contains("while [ $i -lt") && decoded.contains("FAILED"), "activate.bounded waits and failure state");
        syntaxCheck(decoded);
        RootBridge.reset();
    }

    private static void testActivateSkipsWhenWhitelistReady() {
        RootBridge.reset();
        RootBridge.reply(0, inspect(true, true, true, true, true, true, true, true, true, false, "boot-1"), false);
        RootBridge.CmdResult r = HotStartModules.activate();
        check(r.ok(), "skip.ok");
        check(r.out.contains("无需重启"), "skip.message");
        check(RootBridge.scripts.size() == 1, "skip.no launch");
        RootBridge.reset();
    }

    private static void testActivateRefusesLocked() {
        RootBridge.reset();
        RootBridge.reply(0, inspect(true, true, true, true, true, true, true, true, true, true, "boot-1"), false);
        RootBridge.CmdResult r = HotStartModules.activate();
        check(r.ok(), "locked.ok");
        check(r.out.contains("正在运行"), "locked.message");
        check(RootBridge.scripts.size() == 1, "locked.no launch");
        RootBridge.reset();
    }

    private static void testActivateRefusesNoRoot() {
        RootBridge.reset();
        RootBridge.reply(0, inspect(false, true, false, false, false, false, false, false, false, false, null), false);
        RootBridge.CmdResult r = HotStartModules.activate();
        check(!r.ok() && r.code == -1, "noroot.refused");
        check(RootBridge.scripts.size() == 1, "noroot.no launch");
        RootBridge.reset();
    }

    private static void testActivateRefusesMissingRequiredModule() {
        RootBridge.reset();
        String out = inspect(true, true, false, false, false, false, false, false, false, false, null)
                .replace("HOT_ZYI=1", "HOT_ZYI=0");
        RootBridge.reply(0, out, false);
        HotStartModules.State s = HotStartModules.inspect();
        check(!s.installReady(), "missing.installReady false");
        RootBridge.reset();
        RootBridge.reply(0, out, false);
        RootBridge.CmdResult r = HotStartModules.activate();
        check(!r.ok(), "missing.activate refused");
        check(RootBridge.scripts.size() == 1, "missing.no launch");
        RootBridge.reset();
    }

    private static void testInspectWithoutRoot() {
        RootBridge.reset();
        RootBridge.reply(0, inspect(false, false, false, false, false, false, false, false, false, false, null), false);
        HotStartModules.State s = HotStartModules.inspect();
        check(!s.root, "noroot.inspect");
        check(!s.hotRunning() && !s.whitelistReady(), "noroot.flags false");
        RootBridge.reset();
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static String inspect(boolean root,
                                  boolean zyRunning,
                                  boolean zygoteInjected,
                                  boolean vecRunning,
                                  boolean vecNs,
                                  boolean vecInj,
                                  boolean tunerApplied,
                                  boolean tunerRunning,
                                  boolean freeppsRunning,
                                  boolean locked,
                                  String stateBoot) {
        StringBuilder o = new StringBuilder();
        o.append("HOT_UID=").append(root ? "0" : "1000").append("\n");
        o.append("HOT_BOOT=boot-1\n");
        o.append("HOT_ZYI=1\n");
        o.append("HOT_ZYD=0\n");
        o.append("HOT_ZYP=").append(zyRunning ? "1" : "0").append("\n");
        o.append("HOT_ZYK=").append(zyRunning ? "1" : "0").append("\n");
        o.append("HOT_VI=1\n");
        o.append("HOT_VD=0\n");
        o.append("HOT_VR=").append(vecRunning ? "1" : "0").append("\n");
        o.append("HOT_ZPID=4242\n");
        o.append("HOT_ZINJ=").append(zygoteInjected ? "1" : "0").append("\n");
        o.append("HOT_RESTARTED=0\n");
        o.append("HOT_VNS=").append(vecNs ? "1" : "0").append("\n");
        o.append("HOT_VINJ=").append(vecInj ? "1" : "0").append("\n");
        o.append("HOT_TI=1\n");
        o.append("HOT_TD=0\n");
        o.append("HOT_TPID=").append(tunerRunning ? "1" : "0").append("\n");
        o.append("HOT_TAPP=").append(tunerApplied ? "1" : "0").append("\n");
        o.append("HOT_FI=1\n");
        o.append("HOT_FD=0\n");
        o.append("HOT_FPID=").append(freeppsRunning ? "1" : "0").append("\n");
        o.append("HOT_LOCK=").append(locked ? "1" : "0").append("\n");
        if (stateBoot != null) {
            o.append("HOT_STATE_BEGIN\n");
            o.append("boot_id=").append(stateBoot).append("\n");
            o.append("plan_status=DONE\n");
            o.append("current_step=done\n");
            o.append("message=all whitelisted modules ready\n");
            o.append("s_zygisksu=SKIPPED\n");
            o.append("s_zygote=SKIPPED\n");
            o.append("s_zygisk_vector=OK\n");
            o.append("s_tuner=OK\n");
            o.append("s_freepps=OK\n");
            o.append("updated=1700000000\n");
            o.append("HOT_STATE_END\n");
        }
        o.append("exit 0\n");
        return o.toString();
    }

    private static String decodeLaunch(String launch) {
        int a = launch.indexOf("echo '");
        int b = launch.indexOf("' | base64 -d", a + 6);
        if (a < 0 || b < 0) return null;
        String b64 = launch.substring(a + 6, b);
        try {
            return new String(java.util.Base64.getDecoder().decode(b64), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private static int count(String haystack, String needle) {
        int n = 0, from = 0;
        while (true) {
            int p = haystack.indexOf(needle, from);
            if (p < 0) return n;
            n++;
            from = p + needle.length();
        }
    }

    private static void syntaxCheck(String script) throws Exception {
        File f = File.createTempFile("dsh-hotstart-", ".sh");
        try {
            FileOutputStream out = new FileOutputStream(f);
            out.write(script.getBytes(StandardCharsets.UTF_8));
            out.close();
            Process p = new ProcessBuilder("/bin/sh", "-n", f.getAbsolutePath())
                    .redirectErrorStream(true).start();
            InputStream is = p.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[1024];
            int n;
            while ((n = is.read(b)) > 0) buf.write(b, 0, n);
            is.close();
            int code = p.waitFor();
            check(code == 0, "syntax.sh -n: " + new String(buf.toByteArray(), StandardCharsets.UTF_8));
        } finally {
            f.delete();
        }
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError("FAIL: " + label);
        passed++;
    }
}
