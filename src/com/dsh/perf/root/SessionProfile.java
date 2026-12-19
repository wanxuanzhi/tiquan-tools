package com.dsh.perf.root;

import android.os.Build;

/**
 * v0.30 会话伪装的兼容 profile。当前只把已在本机逐项验证过的
 * Xiaomi 23127PN0CC / Android 16 / KernelSU 3.3.1 标记为“本机已测”；
 * 其它设备一律只显示“仅实验性、不保证通用”，不阻止能力探测，但强制提示。
 */
final class SessionProfile {
    private static final String EXACT_FINGERPRINT =
            "Xiaomi/houji/houji:16/BP2A.250605.031.A3/OS3.0.307.0.WNCCNXM:user/release-keys";

    static final class Info {
        final String id;
        final String label;
        final boolean exact;
        final boolean overlayExact;
        final boolean propExact;
        final boolean selinuxExact;

        Info(String id, String label, boolean exact, boolean overlayExact,
             boolean propExact, boolean selinuxExact) {
            this.id = id == null ? "" : id;
            this.label = label == null ? "" : label;
            this.exact = exact;
            this.overlayExact = overlayExact;
            this.propExact = propExact;
            this.selinuxExact = selinuxExact;
        }
    }

    private SessionProfile() {}

    static Info current() {
        String fp = Build.FINGERPRINT == null ? "" : Build.FINGERPRINT;
        boolean exact = EXACT_FINGERPRINT.equals(fp);
        String label = exact ? "houji-android16"
                : (Build.MANUFACTURER + " " + Build.MODEL + " / Android " + Build.VERSION.RELEASE
                + " / " + Build.FINGERPRINT);
        // SELinux live policy 目前无法证明可按会话回滚，因此即使设备匹配也不标为精确。
        return new Info(exact ? "houji-android16" : "unknown", label, exact,
                exact, exact, false);
    }
}
