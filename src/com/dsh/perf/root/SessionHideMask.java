package com.dsh.perf.root;

/**
 * v0.30.1 反检测隐藏的固定挂载计划。只做字符串生成，不执行任何命令；
 * 纯 JVM 可测。挂载必须由 SessionSpoofManager 在独立 helper 的私有 namespace 内执行。
 */
final class SessionHideMask {
    private static final String[][] MASKS = {
            {"/system/bin", "sysbin", "su"},
            {"/system/xbin", "sysxbin", "su"},
            {"/system/sbin", "syssbin", "su"},
            {"/sbin", "sbin", "su", ".magisk"},
            {"/vendor/bin", "vendorbin", "su"},
            {"/su", "su_root", "bin", "xbin"},
            {"/data", "data", "adb"}
    };
    private static final String[] SU_PATHS = {
            "/system/bin/su", "/system/xbin/su", "/system/sbin/su", "/sbin/su",
            "/su/bin/su", "/su/xbin/su", "/vendor/bin/su", "/data/adb/su"
    };
    private static final String[] TRACE_DIRS = {
            "/data/adb/ksu", "/data/adb/magisk", "/sbin/.magisk", "/data/adb/modules"
    };

    private SessionHideMask() {}

    private static String q(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** 生成在 helper PID 对应 namespace 内执行的 root 脚本。 */
    static String script(String dir, int pid, String busybox) {
        StringBuilder b = new StringBuilder();
        b.append("#!/system/bin/sh\nset -e\n");
        b.append("DIR=").append(q(dir)).append('\n');
        b.append("PID=").append(pid).append('\n');
        b.append("BB=").append(busybox).append('\n');
        for (String[] mask : MASKS) {
            String parent = mask[0];
            String name = mask[1];
            String upper = dir + "/hide_" + name + "_upper";
            String work = dir + "/hide_" + name + "_work";
            b.append("if [ -d ").append(q(parent)).append(" ]; then\n");
            b.append("  /system/bin/mkdir -p ").append(q(upper)).append(' ').append(q(work)).append("\n");
            for (int i = 2; i < mask.length; i++) {
                String entry = mask[i];
                b.append("  if [ -e ").append(q(parent + "/" + entry)).append(" ]; then ");
                b.append("/system/bin/mknod ").append(q(upper + "/" + entry)).append(" c 0 0; fi\n");
            }
            b.append("  if [ -n \"$(/system/bin/ls -A ").append(q(upper)).append(")\" ]; then ");
            b.append("/system/bin/nsenter -t \"$PID\" -m -- \"$BB\" mount -t overlay -o rw,lowerdir=")
                    .append(parent).append(",upperdir=").append(upper).append(",workdir=").append(work)
                    .append(" none ").append(parent).append("; fi\n");
            b.append("fi\n");
        }
        return b.toString();
    }

    /** 进入 helper namespace 验证：su 路径、root 目录、挂载痕迹。 */
    static String verifyCommand(int pid) {
        StringBuilder inner = new StringBuilder();
        for (String p : SU_PATHS) inner.append("if [ -e ").append(q(p)).append(" ]; then exit 1; fi; ");
        for (String p : TRACE_DIRS) inner.append("if [ -e ").append(q(p)).append(" ]; then exit 1; fi; ");
        inner.append("if /system/bin/grep -Eq 'magisk|ksu|/data/adb' /proc/self/mountinfo; then exit 1; fi");
        return "/system/bin/nsenter -t " + pid + " -m -- /system/bin/sh -c " + q(inner.toString());
    }

    static String[] suPaths() { return SU_PATHS.clone(); }
    static String[] traceDirs() { return TRACE_DIRS.clone(); }
}
