package com.dsh.perf.root;

public final class SlidePolicyTest {
    private static int checks = 0;
    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + what);
    }
    public static void main(String[] args) {
        check(SlidePolicy.progress(-10f, 100f) == 0f, "negative delta clamps to 0");
        check(SlidePolicy.progress(50f, 100f) == 0.5f, "half distance");
        check(SlidePolicy.progress(200f, 100f) == 1f, "over distance clamps");
        check(SlidePolicy.progress(50f, 0f) == 0f, "zero range");
        check(!SlidePolicy.confirmed(0.91f), "below threshold");
        check(SlidePolicy.confirmed(0.92f), "at threshold");
        check(SlidePolicy.confirmed(1f), "full");
        System.out.println("SlidePolicyTest OK (" + checks + " checks)");
    }
}
