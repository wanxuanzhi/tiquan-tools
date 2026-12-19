package com.dsh.perf.root;

public final class FeatureDefaultTest {
    public static void main(String[] args) {
        String[] off = {"overlay_session", "prop_spoof", "selinux_session", "anti_detect"};
        for (String id : off) {
            if (FeatureStore.defaultEnabled(id)) throw new AssertionError("must be default off: " + id);
        }
        if (!FeatureStore.defaultEnabled("quick_center")) throw new AssertionError("normal feature default on");
        System.out.println("FeatureDefaultTest: 5 checks passed");
    }
}
