package com.dsh.perf.root;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.Locale;

/**
 * app 侧读取 rootd 的 pid/socket/心跳/退出标记并分类死亡原因。
 *
 * <p>分类只基于可观测证据，不把“没有退出标记”直接说成 OOM：{@link Cause#KILLED_OR_OOM}
 * 的准确含义是“进程已不在，可能是被杀、OOM 或其他突然终止，需结合 logcat/dmesg 判断”。
 * pid 存活时不做死亡归因；心跳在设备休眠时可能暂停，因此 pid 存活但心跳偏旧只标记为
 * 非健康，不判定为死亡。</p>
 */
public final class DaemonHealth {
    public static final String PID_NAME = "rootd.pid";
    public static final String SOCKET_NAME = "rootd.sock";
    public static final String HEARTBEAT_NAME = "rootd.heartbeat";
    public static final String EXIT_NAME = "rootd.exit";

    public static final long HEARTBEAT_INTERVAL_MS = 15000L;
    public static final long HEARTBEAT_STALE_MS = 45000L;

    public enum Cause {
        /** 守护自行正常结束，并写出了 clean 退出标记。 */
        CLEAN("clean"),
        /** 收到 stop 指令/token 变更等主动关闭，并写出了 shutdown 标记。 */
        SHUTDOWN("shutdown"),
        /** 进程不在、且没有新的干净退出标记；可能是被杀/OOM/其他突然终止。 */
        KILLED_OR_OOM("killed-or-oom"),
        /** 证据不足（从未启动、或标记无法解释）。 */
        UNKNOWN("unknown");

        private final String tag;

        Cause(String tag) {
            this.tag = tag;
        }

        public String tag() {
            return tag;
        }
    }

    /** pid 存活检查；测试可注入假实现。 */
    public interface PidChecker {
        boolean isAlive(long pid);
    }

    public static final PidChecker PROC_CHECKER = new PidChecker() {
        @Override
        public boolean isAlive(long pid) {
            if (pid <= 0) return false;
            try {
                return new File("/proc/" + pid).isDirectory();
            } catch (Throwable ignored) {
                return false;
            }
        }
    };

    public static final class Snapshot {
        public final long pid;
        public final boolean pidAlive;
        public final boolean socketPresent;
        public final boolean heartbeatPresent;
        public final long heartbeatAgeMs;
        public final String exitReason;
        public final long exitTimeMs;
        public final long exitMarkerAgeMs;
        public final Cause cause;
        /** pid 存活、socket 在、心跳在 45s 阈值内。 */
        public final boolean healthy;

        private Snapshot(long pid, boolean pidAlive, boolean socketPresent,
                         boolean heartbeatPresent, long heartbeatAgeMs,
                         String exitReason, long exitTimeMs, long exitMarkerAgeMs,
                         Cause cause, boolean healthy) {
            this.pid = pid;
            this.pidAlive = pidAlive;
            this.socketPresent = socketPresent;
            this.heartbeatPresent = heartbeatPresent;
            this.heartbeatAgeMs = heartbeatAgeMs;
            this.exitReason = exitReason == null ? "" : exitReason;
            this.exitTimeMs = exitTimeMs;
            this.exitMarkerAgeMs = exitMarkerAgeMs;
            this.cause = cause == null ? Cause.UNKNOWN : cause;
            this.healthy = healthy;
        }

        public String summary() {
            return "pid=" + (pid > 0 ? pid : "-")
                    + " alive=" + pidAlive
                    + " socket=" + socketPresent
                    + " heartbeatAgeMs=" + heartbeatAgeMs
                    + " exit=" + (exitReason.length() == 0 ? "-" : exitReason)
                    + " cause=" + cause.tag();
        }
    }

    private DaemonHealth() {}

    public static Snapshot inspect(File privateDir, PidChecker checker, long now) {
        if (privateDir == null) {
            return new Snapshot(0L, false, false, false, -1L, "", 0L, -1L,
                    Cause.UNKNOWN, false);
        }
        File pidFile = new File(privateDir, PID_NAME);
        File socketFile = new File(privateDir, SOCKET_NAME);
        File heartbeatFile = new File(privateDir, HEARTBEAT_NAME);
        File exitFile = new File(privateDir, EXIT_NAME);

        long pid = parseLong(readText(pidFile, 128).trim(), -1L);
        boolean pidAlive = false;
        if (pid > 0 && checker != null) {
            try {
                pidAlive = checker.isAlive(pid);
            } catch (Throwable ignored) {
                pidAlive = false;
            }
        }
        boolean socketPresent = socketFile.exists();

        String heartbeatText = readText(heartbeatFile, 1024);
        long heartbeatTs = parseLong(field(heartbeatText, "timestamp"), -1L);
        if (heartbeatTs <= 0L && heartbeatFile.isFile()) {
            heartbeatTs = heartbeatFile.lastModified();
        }
        boolean heartbeatPresent = heartbeatTs > 0L;
        long heartbeatAgeMs = heartbeatPresent ? Math.max(0L, now - heartbeatTs) : -1L;

        String exitText = readText(exitFile, 2048);
        String exitReason = field(exitText, "reason");
        long exitTimeMs = parseLong(field(exitText, "time"), 0L);
        long exitMarkerAgeMs = exitTimeMs > 0L ? Math.max(0L, now - exitTimeMs) : -1L;

        Cause cause = classify(pidAlive, socketPresent, heartbeatPresent, heartbeatAgeMs,
                exitReason, exitTimeMs, now);
        boolean healthy = pidAlive && socketPresent && heartbeatPresent
                && heartbeatAgeMs <= HEARTBEAT_STALE_MS;
        return new Snapshot(pid, pidAlive, socketPresent, heartbeatPresent, heartbeatAgeMs,
                exitReason, exitTimeMs, exitMarkerAgeMs, cause, healthy);
    }

    /**
     * 纯分类函数。无退出标记但有 pid/socket/心跳痕迹时归为 killed-or-oom；什么痕迹都没有
     * 时只能是 unknown。退出标记比最后一次心跳还旧，视为上一轮残留，不采用。
     */
    public static Cause classify(boolean pidAlive, boolean socketPresent,
                                 boolean heartbeatPresent, long heartbeatAgeMs,
                                 String exitReason, long exitTimeMs, long now) {
        if (pidAlive) return Cause.UNKNOWN;
        String reason = normalizeReason(exitReason);
        long heartbeatTs = heartbeatPresent
                ? now - Math.max(0L, heartbeatAgeMs) : -1L;
        boolean markerFresh = reason.length() > 0
                && (exitTimeMs <= 0L || heartbeatTs <= 0L || exitTimeMs + 1000L >= heartbeatTs);
        if (markerFresh) {
            if ("clean".equals(reason)) return Cause.CLEAN;
            if ("shutdown".equals(reason) || "stop".equals(reason)
                    || "token-changed".equals(reason) || "token_changed".equals(reason)) {
                return Cause.SHUTDOWN;
            }
            if ("signal".equals(reason) || "killed".equals(reason)
                    || "sigkill".equals(reason) || "oom".equals(reason)
                    || "killed-or-oom".equals(reason)) {
                return Cause.KILLED_OR_OOM;
            }
            return Cause.UNKNOWN;
        }
        if (heartbeatPresent || socketPresent) return Cause.KILLED_OR_OOM;
        return Cause.UNKNOWN;
    }

    private static String normalizeReason(String value) {
        if (value == null) return "";
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private static String field(String text, String key) {
        if (text == null || text.length() == 0) return "";
        String prefix = key + "=";
        String[] lines = text.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.startsWith(prefix)) return line.substring(prefix.length()).trim();
        }
        return "";
    }

    private static long parseLong(String value, long fallback) {
        if (value == null) return fallback;
        try {
            return Long.parseLong(value.trim());
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static String readText(File file, int maxBytes) {
        if (file == null || !file.isFile()) return "";
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[512];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (out.size() >= maxBytes) break;
                out.write(buf, 0, Math.min(n, maxBytes - out.size()));
            }
            return new String(out.toByteArray(), "UTF-8");
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Throwable ignored) {}
            }
        }
    }
}
