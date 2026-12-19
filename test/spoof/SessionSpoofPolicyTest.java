package com.dsh.perf.root;

import java.util.List;

public final class SessionSpoofPolicyTest {
    private static int checks = 0;
    private static void ok(boolean v, String m) {
        checks++;
        if (!v) throw new AssertionError(m);
    }
    public static void main(String[] args) {
        ok(SessionSpoofPolicy.isAllowedProp("ro.boot.verifiedbootstate"), "verified boot allowlisted");
        ok(SessionSpoofPolicy.isAllowedProp("ro.build.version.security_patch"), "patch allowlisted");
        ok(!SessionSpoofPolicy.isAllowedProp("persist.sys.timezone"), "persist rejected");
        ok(!SessionSpoofPolicy.isAllowedProp("ro.vendor.foo"), "vendor ro property rejected");
        ok(!SessionSpoofPolicy.isAllowedProp("ro.random.custom"), "unknown ro rejected");
        ok(SessionSpoofPolicy.validValue("ro.boot.verifiedbootstate", "green"), "green valid");
        ok(!SessionSpoofPolicy.validValue("ro.boot.verifiedbootstate", "orange;id"), "value injection rejected");
        ok(SessionSpoofPolicy.validValue("ro.build.version.security_patch", "2026-12-05"), "date valid");
        ok(!SessionSpoofPolicy.validValue("ro.build.version.security_patch", "2026-13-05"), "bad month rejected");
        ok(!SessionSpoofPolicy.validValue("ro.build.version.security_patch", "2026/12/05"), "bad date format rejected");
        List<SessionSpoofPolicy.Change> hides = SessionSpoofPolicy.hideRootPreset();
        ok(hides.size() == 8, "hide preset count");
        boolean hasPatch = false;
        for (SessionSpoofPolicy.Change c : hides) if ("ro.build.version.security_patch".equals(c.key)) hasPatch = true;
        ok(!hasPatch, "hide preset must not silently invent patch date");
        List<SessionSpoofPolicy.Change> patch = SessionSpoofPolicy.patchPreset("2026-12-05");
        ok(patch.size() == 1 && "2026-12-05".equals(patch.get(0).value), "patch preset");
        ok(SessionSpoofPolicy.patchPreset("bad").isEmpty(), "bad patch ignored");
        long now = System.currentTimeMillis();
        ok(SessionSpoofPolicy.isOldPatch("2024-01-01", now), "very old patch");
        ok(!SessionSpoofPolicy.isOldPatch("2099-01-01", now), "future patch");
        ok(SessionSpoofPolicy.allowedKeysText(false).contains("ro.debuggable"), "allowed keys text");
        System.out.println("SessionSpoofPolicyTest: " + checks + " checks passed");
    }
}
