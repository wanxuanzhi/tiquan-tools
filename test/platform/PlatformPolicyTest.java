package com.dsh.perf.root;

public final class PlatformPolicyTest {
    private static int checks = 0;
    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + what);
    }
    private static String join(String[] a) {
        StringBuilder b = new StringBuilder();
        for (String s : a) { if (b.length() > 0) b.append('/'); b.append(s); }
        return b.toString();
    }
    public static void main(String[] args) {
        check(PlatformPolicy.validDevice("mmcblk0"), "device mmcblk0");
        check(PlatformPolicy.validDevice("dm-3"), "device dm-3");
        check(!PlatformPolicy.validDevice("../sda"), "reject traversal");
        check(!PlatformPolicy.validDevice("sda/queue"), "reject slash");
        check(!PlatformPolicy.validDevice(""), "reject empty");
        check(PlatformPolicy.validScheduler("mq-deadline"), "scheduler hyphen");
        check(PlatformPolicy.validScheduler("bfq"), "scheduler bfq");
        check(!PlatformPolicy.validScheduler("x;rm"), "reject shell chars");
        check(PlatformPolicy.clampReadAhead(0) == 16, "clamp low");
        check(PlatformPolicy.clampReadAhead(99999) == 8192, "clamp high");
        check(PlatformPolicy.clampReadAhead(512) == 512, "keep middle");
        check("bfq".equals(PlatformPolicy.parseActiveScheduler("none mq-deadline [bfq]")), "active bracket");
        check("schedutil".equals(PlatformPolicy.parseActiveScheduler("[schedutil] performance")), "active first");
        check("".equals(PlatformPolicy.parseActiveScheduler(null)), "null raw");
        check("noop/cfq/none".equals(join(PlatformPolicy.parseSchedulers("noop [cfq] none noop"))), "parse/dedupe/order");
        check(PlatformPolicy.parseSchedulers(null).length == 0, "null schedulers");
        check(PlatformPolicy.parseSchedulers("").length == 0, "empty schedulers");
        System.out.println("PlatformPolicyTest OK (" + checks + " checks)");
    }
}
