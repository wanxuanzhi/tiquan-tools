package com.dsh.perf.root;

/** 滑动确认的纯逻辑：必须拖动足够距离且未中途离开；便于独立测试。 */
final class SlidePolicy {
    static final float CONFIRM_THRESHOLD = 0.92f;

    private SlidePolicy() {}

    static float progress(float deltaX, float range) {
        if (range <= 0f) return 0f;
        float p = deltaX / range;
        if (p < 0f) return 0f;
        if (p > 1f) return 1f;
        return p;
    }

    static boolean confirmed(float progress) {
        return progress >= CONFIRM_THRESHOLD;
    }
}
