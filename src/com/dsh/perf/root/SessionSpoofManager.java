package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Environment;
import android.util.Base64;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * v0.30/v0.30.1 会话伪装核心。挂载只发生在独立 root helper 的私有 mount namespace
 * （仅该 helper 与 nsenter 子进程可见）；属性只通过 resetprop -n 改动内存属性。所有写入都保存旧值/会话目录，失败回滚，退出或
 * 心跳超时后由 watchdog 恢复。SELinux live policy 是全局加载，无法证明可会话
 * 回滚，因此本版只做 check 预览，不执行 apply。
 */
final class SessionSpoofManager {
    private static final Object LOCK = new Object();
    private static final String PREFS = "session_spoof_v1";
    private static final String K_ID = "session_id";
    private static final String K_BOOT = "boot_id";
    private static final String K_DIR = "session_dir";
    private static final String K_HELPER_PID = "helper_pid";
    private static final String K_HIDE_PID = "hide_pid";
    private static final String K_HIDE_TARGETS = "hide_targets";
    private static final String K_HIDE_BEFORE_HASH = "hide_before_hash";
    private static final String K_WATCHDOG_PID = "watchdog_pid";
    private static final String K_PROPS = "old_props";
    private static final String K_TARGETS = "mount_targets";
    private static final String K_WATCHDOG_SCRIPT = "watchdog_script";
    private static final String K_BEFORE_MOUNT_HASH = "before_mount_hash";
    private static final String K_POLICY_HASH = "policy_hash";
    private static final String HEARTBEAT_FILE = "session_heartbeat";
    private static final String ALIVE_FILE = "session_alive";
    private static final String SESSION_PREFIX = "/dev/dsh-session-";
    private static final String BB = "/data/adb/ksu/bin/busybox";
    private static final String RESETPROP = "/data/adb/ksu/bin/resetprop";
    private static final String KSUD = "/data/adb/ksu/bin/ksud";
    private static final int SESSION_TTL_S = 1800;
    private static final long HEARTBEAT_EVERY_MS = 20000L;
    private static final long HEARTBEAT_STALE_S = 90L;

    private static volatile Capabilities cachedCapabilities;
    private static volatile long cachedAt;
    private static volatile boolean recoveryChecked = false;
    private static ScheduledExecutorService heartbeatExecutor;
    private static ScheduledFuture<?> heartbeatFuture;

    private SessionSpoofManager() {}

    static final class Capabilities {
        boolean root;
        boolean overlayfs;
        boolean mountNs;
        boolean tmpfsDev;
        boolean resetprop;
        boolean busybox;
        boolean ksudSepolicy;
        boolean selinuxEnforcing;
        String selinux = "";
        String policyHash = "";
        String ksudVersion = "";
        SessionProfile.Info profile;

        boolean canMount() {
            return root && overlayfs && mountNs && tmpfsDev && busybox;
        }

        boolean canProps() {
            return root && resetprop && selinuxEnforcing;
        }
    }

    static final class Result {
        final boolean ok;
        final String message;

        Result(boolean ok, String message) {
            this.ok = ok;
            this.message = message == null ? "" : message;
        }
    }

    static final class State {
        long id;
        String dir = "";
        int helperPid = 0;
        int hidePid = 0;
        int watchdogPid = 0;
        int propCount = 0;
        String targets = "";
        String hideTargets = "";
        String policyHash = "";
        String beforeMountHash = "";
        boolean active = false;
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String bootId() {
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.FileReader("/proc/sys/kernel/random/boot_id"));
            String v = r.readLine();
            r.close();
            return v == null ? "" : v.trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static State state(Context c) {
        State s = new State();
        SharedPreferences p = sp(c);
        s.id = p.getLong(K_ID, 0L);
        s.dir = p.getString(K_DIR, "");
        s.helperPid = p.getInt(K_HELPER_PID, 0);
        s.hidePid = p.getInt(K_HIDE_PID, 0);
        s.watchdogPid = p.getInt(K_WATCHDOG_PID, 0);
        try {
            String json = p.getString(K_PROPS, "");
            if (json != null && json.length() > 0) s.propCount = new JSONObject(json).length();
        } catch (Throwable ignored) {}
        s.targets = p.getString(K_TARGETS, "");
        s.hideTargets = p.getString(K_HIDE_TARGETS, "");
        s.policyHash = p.getString(K_POLICY_HASH, "");
        s.beforeMountHash = p.getString(K_BEFORE_MOUNT_HASH, "");
        s.active = s.id != 0L;
        return s;
    }

    static State current(Context c) {
        if (c == null) return new State();
        synchronized (LOCK) { return state(c); }
    }

    static boolean isActive(Context c) {
        return current(c).active;
    }

    static Capabilities probe(Context c) {
        if (c == null) return new Capabilities();
        long now = System.currentTimeMillis();
        if (cachedCapabilities != null && now - cachedAt < 30000L) return cachedCapabilities;
        Capabilities k = new Capabilities();
        k.profile = SessionProfile.current();
        if (!AccessGate.canUseRootTools(c)) {
            k.selinux = "unknown";
            cachedCapabilities = k;
            cachedAt = now;
            return k;
        }
        try {
            RootBridge.init(c.getApplicationContext());
            ShizukuBridge.init(c.getApplicationContext());
        } catch (Throwable ignored) {}
        StringBuilder b = new StringBuilder();
        b.append("echo R_ROOT=$(id -u 2>/dev/null);\n");
        b.append("echo R_OVERLAY=$(grep -cw overlay /proc/filesystems 2>/dev/null);\n");
        b.append("echo R_UNSHARE=$(test -x /system/bin/unshare && echo 1 || echo 0);\n");
        b.append("echo R_NSENTER=$(test -x /system/bin/nsenter && echo 1 || echo 0);\n");
        b.append("echo R_BB=$(test -x ").append(BB).append(" && echo 1 || echo 0);\n");
        b.append("echo R_RP=$(test -x ").append(RESETPROP).append(" && echo 1 || echo 0);\n");
        b.append("echo R_KSUD=$(test -x ").append(KSUD).append(" && echo 1 || echo 0);\n");
        b.append("echo R_SELINUX=$(getenforce 2>/dev/null);\n");
        b.append("echo R_TMPFSDEV=$(grep -c ' /dev tmpfs ' /proc/mounts 2>/dev/null);\n");
        b.append("echo R_KSUVER=$(").append(KSUD).append(" --version 2>/dev/null | head -1);\n");
        b.append("echo R_POLICY=$(sha256sum /sys/fs/selinux/policy 2>/dev/null | cut -d' ' -f1);\n");
        RootBridge.CmdResult r = null;
        try { r = RootBridge.runRoot(b.toString(), 5000); } catch (Throwable ignored) {}
        if (r != null && r.out != null) {
            String[] lines = r.out.replace("\r", "").split("\n");
            for (String line : lines) {
                int eq = line.indexOf('=');
                if (eq < 0) continue;
                String key = line.substring(0, eq).trim();
                String v = line.substring(eq + 1).trim();
                if ("R_ROOT".equals(key)) k.root = "0".equals(v);
                else if ("R_OVERLAY".equals(key)) k.overlayfs = parseInt(v) > 0;
                else if ("R_UNSHARE".equals(key)) k.mountNs = "1".equals(v);
                else if ("R_NSENTER".equals(key)) k.mountNs = k.mountNs && "1".equals(v);
                else if ("R_BB".equals(key)) k.busybox = "1".equals(v);
                else if ("R_RP".equals(key)) k.resetprop = "1".equals(v);
                else if ("R_KSUD".equals(key)) k.ksudSepolicy = "1".equals(v);
                else if ("R_SELINUX".equals(key)) { k.selinux = v; k.selinuxEnforcing = "Enforcing".equalsIgnoreCase(v); }
                else if ("R_TMPFSDEV".equals(key)) k.tmpfsDev = parseInt(v) > 0;
                else if ("R_KSUVER".equals(key)) k.ksudVersion = v;
                else if ("R_POLICY".equals(key)) k.policyHash = v;
            }
        }
        cachedCapabilities = k;
        cachedAt = now;
        return k;
    }

    static Capabilities cachedCapabilities() {
        return cachedCapabilities;
    }

    private static int parseInt(String v) {
        try { return Integer.parseInt(v.trim()); } catch (Throwable ignored) { return 0; }
    }

    private static String q(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static String heartbeatPath(Context c) {
        return new File(c.getFilesDir(), HEARTBEAT_FILE).getAbsolutePath();
    }

    private static void startHeartbeat(final Context c) {
        synchronized (LOCK) {
            if (heartbeatFuture != null) return;
            try {
                final File hb = new File(c.getFilesDir(), HEARTBEAT_FILE);
                if (!hb.exists()) hb.createNewFile();
                hb.setLastModified(System.currentTimeMillis());
                heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
                    public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "session-spoof-heartbeat");
                        t.setDaemon(true);
                        return t;
                    }
                });
                heartbeatFuture = heartbeatExecutor.scheduleAtFixedRate(new Runnable() {
                    public void run() {
                        try {
                            if (!state(c).active) { stopHeartbeat(); return; }
                            if (!rootPing(c)) { stopHeartbeat(); return; }
                            File f = new File(c.getFilesDir(), HEARTBEAT_FILE);
                            if (!f.exists()) f.createNewFile();
                            f.setLastModified(System.currentTimeMillis());
                        } catch (Throwable ignored) {}
                    }
                }, 0L, HEARTBEAT_EVERY_MS, TimeUnit.MILLISECONDS);
            } catch (Throwable ignored) {}
        }
    }

    private static boolean rootPing(Context c) {
        try {
            RootBridge.CmdResult r = RootBridge.runRoot("/system/bin/id -u", 1800);
            return r != null && r.ok() && r.out != null && "0".equals(r.out.trim());
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 看门狗完成恢复后会删掉 alive 标记；应用进程据此清理过期会话偏好。 */
    static boolean consumeEndedIfNeeded(Context c) {
        if (c == null) return false;
        synchronized (LOCK) {
            State s = state(c);
            if (!s.active) return false;
            File alive = new File(c.getFilesDir(), ALIVE_FILE);
            if (alive.exists()) return false;
            sp(c).edit().clear().apply();
            stopHeartbeat();
            publishState(c);
            return true;
        }
    }

    private static void cleanupEmptySession(Context c) {
        State s = state(c);
        if (s.propCount > 0) return;
        if (s.helperPid > 0 && Process.isAlive(s.helperPid)) return;
        if (s.hidePid > 0 && Process.isAlive(s.hidePid)) return;
        if (s.dir.length() > 0) {
            try { RootBridge.runRoot("rm -rf " + q(s.dir), 2000); } catch (Throwable ignored) {}
        }
        sp(c).edit().clear().apply();
        stopHeartbeat();
        publishState(c);
    }

    private static void stopHeartbeat() {
        synchronized (LOCK) {
            if (heartbeatFuture != null) { heartbeatFuture.cancel(false); heartbeatFuture = null; }
            if (heartbeatExecutor != null) { heartbeatExecutor.shutdownNow(); heartbeatExecutor = null; }
        }
    }

    static void publishState(Context c) {
        try {
            MetricBus.install(c);
            State s = current(c);
            MetricBus.publish(MetricBus.SESSION_ACTIVE, s.active ? "1" : "0");
            MetricBus.publish(MetricBus.SESSION_OVERLAY, s.targets.length() == 0 ? "off" : s.targets);
            MetricBus.publish(MetricBus.SESSION_PROP, s.propCount == 0 ? "off" : ("props:" + s.propCount));
            MetricBus.publish(MetricBus.SESSION_HIDE, s.hidePid == 0 ? "off" : "private-ns");
            MetricBus.publish(MetricBus.SESSION_SELINUX, "check-only");
        } catch (Throwable ignored) {}
    }

    private static boolean ensureSession(Context c) {
        synchronized (LOCK) {
            State s = state(c);
            if (s.id != 0L) return true;
            long id = System.currentTimeMillis();
            String dir = SESSION_PREFIX + id;
            RootBridge.CmdResult r = null;
            try {
                r = RootBridge.runRoot("rm -rf " + q(dir) + "; mkdir -p " + q(dir)
                        + "; chmod 700 " + q(dir), 3000);
            } catch (Throwable ignored) {}
            if (r == null || !r.ok()) return false;
            try {
                File alive = new File(c.getFilesDir(), ALIVE_FILE);
                if (!alive.exists()) alive.createNewFile();
                alive.setLastModified(System.currentTimeMillis());
            } catch (Throwable ignored) {
                return false;
            }
            sp(c).edit().putLong(K_ID, id).putString(K_DIR, dir)
                    .putString(K_BOOT, bootId()).putString(K_WATCHDOG_SCRIPT, "")
                    .putString(K_PROPS, "").putString(K_TARGETS, "")
                    .putInt(K_HELPER_PID, 0).putInt(K_HIDE_PID, 0)
                    .putString(K_HIDE_TARGETS, "").putString(K_HIDE_BEFORE_HASH, "")
                    .putInt(K_WATCHDOG_PID, 0).apply();
            startHeartbeat(c);
            publishState(c);
            return true;
        }
    }

    private static int startMountHelper(Context c, String dir) {
        return startHelper(c, dir, "pid");
    }

    private static int startHideHelper(Context c, String dir) {
        return startHelper(c, dir, "hide_pid");
    }

    private static int startHelper(Context c, String dir, String pidName) {
        String pidFile = dir + "/" + pidName;
        String inner = BB + " mount --make-rprivate /; echo $$ > " + q(pidFile)
                + "; exec /system/bin/sleep " + SESSION_TTL_S;
        String cmd = "/system/bin/rm -f " + q(pidFile) + "; /system/bin/setsid /system/bin/unshare -m /system/bin/sh -c " + q(inner)
                + " >/dev/null 2>&1 & for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do [ -s "
                + q(pidFile) + " ] && break; /system/bin/sleep 0.2; done; cat " + q(pidFile)
                + " 2>/dev/null";
        RootBridge.CmdResult r = null;
        try { r = RootBridge.runRoot(cmd, 5000); } catch (Throwable ignored) {}
        if (r == null || r.out == null) return 0;
        try {
            String[] lines = r.out.replace("\r", "").split("\n");
            for (int i = lines.length - 1; i >= 0; i--) {
                String line = lines[i].trim();
                if (line.length() > 0 && line.matches("[0-9]{1,9}")) return Integer.parseInt(line);
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private static String mountHash(Context c, int pid) {
        if (pid <= 0) return "";
        try {
            RootBridge.CmdResult r = RootBridge.runRoot("/system/bin/nsenter -t " + pid
                    + " -m -- /system/bin/sh -c 'cat /proc/self/mountinfo' | sha256sum", 3000);
            if (r != null && r.ok() && r.out != null) {
                String s = r.out.trim();
                int sp = s.indexOf(' ');
                return sp > 0 ? s.substring(0, sp) : s;
            }
        } catch (Throwable ignored) {}
        return "";
    }

    static Result applyMounts(Context c, boolean hosts, boolean systemEtc, boolean vendorEtc,
                              String hostsContent) {
        synchronized (LOCK) {
            if (c == null) return new Result(false, "no context");
            Capabilities cap = probe(c);
            if (!cap.canMount()) return new Result(false, "本机没有可用的 OverlayFS/mount namespace/busybox 条件");
            if (!cap.profile.overlayExact) {
                return new Result(false, "未匹配精确 profile；挂载管理仅实验性，本机不执行");
            }
            State s = state(c);
            if (s.helperPid > 0 && Process.isAlive(s.helperPid)) {
                return new Result(false, "已有隔离挂载会话，请先结束当前会话");
            }
            if (!hosts && !systemEtc && !vendorEtc) return new Result(false, "未选择任何白名单目标");
            if (!ensureSession(c)) return new Result(false, "无法创建会话快照目录");
            s = state(c);
            int pid = startMountHelper(c, s.dir);
            if (pid <= 0) {
                cleanupEmptySession(c);
                return new Result(false, "无法启动私有 mount namespace（unshare 失败）");
            }
            sp(c).edit().putInt(K_HELPER_PID, pid).putString(K_BEFORE_MOUNT_HASH, mountHash(c, pid)).apply();
            StringBuilder targets = new StringBuilder();
            if (hosts) {
                String hostFile = new File(c.getFilesDir(), "hosts_override").getAbsolutePath();
                try {
                    FileOutputStream out = new FileOutputStream(hostFile);
                    String txt = hostsContent == null ? "" : hostsContent;
                    if (txt.trim().length() == 0) txt = "127.0.0.1 localhost\n::1 ip6-localhost\n";
                    out.write(txt.getBytes(Charset.forName("UTF-8")));
                    out.close();
                } catch (Throwable e) {
                    rollbackMountOnly(c, pid, s.dir);
                    return new Result(false, "写入 hosts 快照失败");
                }
                RootBridge.CmdResult r = null;
                try {
                    r = RootBridge.runRoot("/system/bin/nsenter -t " + pid
                            + " -m -- " + BB + " mount -o bind " + q(hostFile) + " /system/etc/hosts", 4000);
                } catch (Throwable ignored) {}
                if (r == null || !r.ok()) {
                    rollbackMountOnly(c, pid, s.dir);
                    return new Result(false, "hosts bind 挂载失败，已回滚");
                }
                targets.append("hosts,");
            }
            if (systemEtc) {
                if (!mountDirOverlay(pid, s.dir, "system_etc", "/system/etc")) {
                    rollbackMountOnly(c, pid, s.dir);
                    return new Result(false, "/system/etc overlay 失败，已回滚");
                }
                targets.append("system_etc,");
            }
            if (vendorEtc) {
                if (!mountDirOverlay(pid, s.dir, "vendor_etc", "/vendor/etc")) {
                    rollbackMountOnly(c, pid, s.dir);
                    return new Result(false, "/vendor/etc overlay 失败，已回滚");
                }
                targets.append("vendor_etc,");
            }
            if (targets.length() > 0) targets.setLength(targets.length() - 1);
            sp(c).edit().putString(K_TARGETS, targets.toString()).apply();
            if (!ensureWatchdog(c, s.dir)) {
                restoreAll(c);
                return new Result(false, "无法启动自动恢复看门狗，已回滚本次挂载");
            }
            startHeartbeat(c);
            publishState(c);
            return new Result(true, "隔离挂载会话已启动：" + targets + "（独立 helper 私有 mount namespace）");
        }
    }

    private static boolean applyHideMasks(Context c, String dir, int pid) {
        if (pid <= 0) return false;
        try {
            RootBridge.CmdResult r = RootBridge.runRoot(SessionHideMask.script(dir, pid, BB), 8000);
            return r != null && r.ok();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean verifyHideNamespace(int pid) {
        if (pid <= 0) return false;
        try {
            RootBridge.CmdResult r = RootBridge.runRoot(SessionHideMask.verifyCommand(pid), 4000);
            return r != null && r.ok();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void clearHideState(Context c) {
        sp(c).edit().putInt(K_HIDE_PID, 0).putString(K_HIDE_TARGETS, "")
                .putString(K_HIDE_BEFORE_HASH, "").apply();
    }

    private static void stopHideHelper(Context c, State s) {
        if (s.hidePid > 0) {
            try { RootBridge.runRoot("/system/bin/kill -9 " + s.hidePid + " 2>/dev/null", 2000); } catch (Throwable ignored) {}
        }
        try { RootBridge.runRoot("/system/bin/rm -f " + q(s.dir + "/hide_pid"), 1500); } catch (Throwable ignored) {}
        clearHideState(c);
    }

    /**
     * v0.30.1 真实隐藏：在独立 root helper 的私有 mount namespace 内用 overlay 白化
     * su 路径与 /data/adb，再恢复只读内存属性；检测命令通过 nsenter 进入同一 namespace。
     * 该隐藏对其他应用和本应用进程不可见，只在本会话 helper 内生效。
     */
    static Result applyAntiHide(Context c, List<SessionSpoofPolicy.Change> changes) {
        synchronized (LOCK) {
            if (c == null) return new Result(false, "no context");
            Capabilities cap = probe(c);
            if (!cap.canMount()) return new Result(false, "本机没有可用的 OverlayFS/mount namespace/busybox 条件");
            if (!cap.canProps()) return new Result(false, "本机没有可用的 resetprop 或 SELinux 不是 Enforcing");
            if (!cap.profile.overlayExact || !cap.profile.propExact) {
                return new Result(false, "未匹配精确 profile；真实隐藏仅实验性，本机不执行");
            }
            State before = state(c);
            if (before.hidePid > 0 && Process.isAlive(before.hidePid)) {
                return new Result(false, "已有隐藏会话，请先恢复");
            }
            if (before.propCount > 0) return new Result(false, "已有属性伪装，请先恢复属性");
            if (changes == null || changes.isEmpty()) return new Result(false, "没有隐藏预设");
            if (!ensureSession(c)) return new Result(false, "无法创建会话快照目录");
            State s = state(c);
            int pid = startHideHelper(c, s.dir);
            if (pid <= 0) {
                cleanupEmptySession(c);
                return new Result(false, "无法启动隐藏 helper（unshare 失败）");
            }
            sp(c).edit().putInt(K_HIDE_PID, pid)
                    .putString(K_HIDE_BEFORE_HASH, mountHash(c, pid))
                    .putString(K_HIDE_TARGETS, "su_paths,data_adb").apply();
            if (!applyHideMasks(c, s.dir, pid) || !verifyHideNamespace(pid)) {
                stopHideHelper(c, state(c));
                cleanupEmptySession(c);
                return new Result(false, "隐藏挂载/白化校验失败，已回滚");
            }
            Result props = applyProps(c, changes);
            if (!props.ok) {
                stopHideHelper(c, state(c));
                cleanupEmptySession(c);
                return new Result(false, "属性隐藏失败，已回滚隐藏挂载：" + props.message);
            }
            if (!ensureWatchdog(c, s.dir)) {
                restoreAll(c);
                return new Result(false, "无法启动自动恢复看门狗，已回滚真实隐藏");
            }
            startHeartbeat(c);
            publishState(c);
            return new Result(true, "真实隐藏已应用：su 路径/root 目录在当前会话 helper 内白化 + 内存属性；仅该 helper namespace 可见");
        }
    }

    private static boolean mountDirOverlay(int pid, String dir, String name, String target) {
        String upper = dir + "/" + name + "_upper";
        String work = dir + "/" + name + "_work";
        try {
            RootBridge.CmdResult mk = RootBridge.runRoot("/system/bin/mkdir -p " + q(upper) + " " + q(work), 3000);
            if (mk == null || !mk.ok()) return false;
            RootBridge.CmdResult r = RootBridge.runRoot("/system/bin/nsenter -t " + pid
                    + " -m -- " + BB + " mount -t overlay -o rw,lowerdir=" + target
                    + ",upperdir=" + upper + ",workdir=" + work + " none " + target, 4000);
            return r != null && r.ok();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void rollbackMountOnly(Context c, int pid, String dir) {
        State s = state(c);
        try { RootBridge.runRoot("/system/bin/kill -9 " + pid + " 2>/dev/null", 2000); } catch (Throwable ignored) {}
        if (s.propCount > 0 || (s.hidePid > 0 && Process.isAlive(s.hidePid))) {
            // 属性/隐藏会话仍然有效；只撤掉挂载 helper，不能删掉 watchdog 和快照目录。
            sp(c).edit().putInt(K_HELPER_PID, 0).putString(K_TARGETS, "").apply();
            if (!ensureWatchdog(c, s.dir)) {
                restoreAll(c);
                return;
            }
            publishState(c);
            return;
        }
        try { RootBridge.runRoot("rm -rf " + q(dir), 3000); } catch (Throwable ignored) {}
        sp(c).edit().clear().apply();
        stopHeartbeat();
        publishState(c);
    }

    static Result applyProps(Context c, List<SessionSpoofPolicy.Change> changes) {
        synchronized (LOCK) {
            if (c == null) return new Result(false, "no context");
            Capabilities cap = probe(c);
            if (!cap.canProps()) return new Result(false, "没有可用的 resetprop 或 SELinux 不是 Enforcing");
            if (!cap.profile.propExact) {
                return new Result(false, "未匹配精确 profile；属性伪装仅实验性，本机不执行");
            }
            State beforeState = state(c);
            if (beforeState.propCount > 0) return new Result(false, "属性伪装已生效，请先恢复属性再修改");
            if (changes == null || changes.isEmpty()) return new Result(false, "没有要应用的属性");
            List<SessionSpoofPolicy.Change> valid = new ArrayList<SessionSpoofPolicy.Change>();
            for (SessionSpoofPolicy.Change ch : changes) {
                if (ch == null) continue;
                if (!SessionSpoofPolicy.isAllowedProp(ch.key)
                        || !SessionSpoofPolicy.validValue(ch.key, ch.value)) {
                    return new Result(false, "拒绝非白名单/非法属性值：" + (ch.key == null ? "" : ch.key));
                }
                valid.add(ch);
            }
            if (valid.isEmpty()) return new Result(false, "没有可应用的合法属性");
            if (!ensureSession(c)) return new Result(false, "无法创建会话快照目录");
            State s = state(c);
            JSONObject old = readPropsFromRoot(valid);
            if (old == null) {
                cleanupEmptySession(c);
                return new Result(false, "读取旧属性失败，未修改");
            }
            List<SessionSpoofPolicy.Change> effective = new ArrayList<SessionSpoofPolicy.Change>();
            for (SessionSpoofPolicy.Change ch : valid) {
                String prev = old.optString(ch.key, "");
                if (!ch.value.equals(prev)) effective.add(ch);
            }
            if (effective.isEmpty()) {
                cleanupEmptySession(c);
                return new Result(true, "当前属性已符合目标，无需修改");
            }
            StringBuilder cmd = new StringBuilder();
            for (SessionSpoofPolicy.Change ch : effective) {
                cmd.append(RESETPROP).append(" -n ").append(q(ch.key)).append(' ').append(q(ch.value))
                        .append(" || exit 31;");
            }
            RootBridge.CmdResult r = null;
            try { r = RootBridge.runRoot(cmd.toString(), 7000); } catch (Throwable ignored) {}
            if (r == null || !r.ok()) {
                restoreProps(c, old);
                cleanupEmptySession(c);
                return new Result(false, "属性写入失败，已回滚");
            }
            for (SessionSpoofPolicy.Change ch : effective) {
                String now = getProp(ch.key);
                if (!ch.value.equals(now)) {
                    restoreProps(c, old);
                    cleanupEmptySession(c);
                    return new Result(false, "属性回读不一致，已回滚：" + ch.key);
                }
            }
            if (s.helperPid <= 0) { /* props-only session */ }
            sp(c).edit().putString(K_PROPS, old.toString()).apply();
            if (!ensureWatchdog(c, s.dir)) {
                restoreAll(c);
                return new Result(false, "无法启动自动恢复看门狗，已回滚本次属性");
            }
            startHeartbeat(c);
            publishState(c);
            return new Result(true, "已应用 " + effective.size() + " 项临时属性；退出/超时自动恢复");
        }
    }

    private static JSONObject readPropsFromRoot(List<SessionSpoofPolicy.Change> changes) {
        StringBuilder cmd = new StringBuilder();
        for (SessionSpoofPolicy.Change ch : changes) {
            cmd.append("printf 'OLD|%s|%s\\n' ").append(q(ch.key)).append(" \"$(getprop ")
                    .append(ch.key).append(" 2>/dev/null)\";");
        }
        try {
            RootBridge.CmdResult r = RootBridge.runRoot(cmd.toString(), 4000);
            if (r == null || !r.ok()) return null;
            JSONObject o = new JSONObject();
            String[] lines = r.out.replace("\r", "").split("\n");
            for (String line : lines) {
                if (!line.startsWith("OLD|")) continue;
                int p = line.indexOf('|', 4);
                if (p < 0) continue;
                o.put(line.substring(4, p), line.substring(p + 1));
            }
            return o;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void restoreProps(Context c, JSONObject old) {
        if (old == null) return;
        StringBuilder cmd = new StringBuilder();
        Iterator<String> it = old.keys();
        while (it.hasNext()) {
            String key = it.next();
            if (!SessionSpoofPolicy.isAllowedProp(key)) continue;
            String v = old.optString(key, "");
            if (v == null || v.length() == 0) {
                cmd.append(RESETPROP).append(" -d ").append(q(key)).append(";");
            } else {
                cmd.append(RESETPROP).append(" -n ").append(q(key)).append(' ').append(q(v)).append(';');
            }
        }
        if (cmd.length() == 0) return;
        try { RootBridge.runRoot(cmd.toString(), 7000); } catch (Throwable ignored) {}
    }

    private static String getProp(String key) {
        try {
            RootBridge.CmdResult r = RootBridge.runRoot("/system/bin/getprop " + q(key), 3000);
            return r == null || r.out == null ? "" : r.out.trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean ensureWatchdog(Context c, String dir) {
        State s = state(c);
        String scriptPath = dir + "/watchdog.sh";
        try { new File(c.getFilesDir(), "session_watchdog.sh").delete(); } catch (Throwable ignored) {}
        JSONObject old = null;
        try {
            String json = sp(c).getString(K_PROPS, "");
            if (json != null && json.length() > 0) old = new JSONObject(json);
        } catch (Throwable ignored) {}
        StringBuilder b = new StringBuilder();
        b.append("#!/system/bin/sh\n");
        b.append("RP=").append(RESETPROP).append('\n');
        b.append("DIR=").append(q(dir)).append('\n');
        b.append("HB=").append(q(heartbeatPath(c))).append('\n');
        b.append("ALIVE=").append(q(new File(c.getFilesDir(), ALIVE_FILE).getAbsolutePath())).append('\n');
        b.append("echo $$ > \"$DIR/watchdog.pid\" 2>/dev/null\n");
        b.append("START=$(/system/bin/date +%s)\n");
        b.append("while true; do\n");
        b.append("  NOW=$(/system/bin/date +%s)\n");
        b.append("  HBTS=$(/system/bin/stat -c %Y \"$HB\" 2>/dev/null || echo 0)\n");
        b.append("  AGE=$((NOW-HBTS))\n");
        b.append("  if [ \"$AGE\" -gt ").append(HEARTBEAT_STALE_S).append(" ]; then break; fi\n");
        b.append("  if [ $((NOW-START)) -gt ").append(SESSION_TTL_S).append(" ]; then break; fi\n");
        b.append("  if [ -s \"$DIR/pid\" ]; then HP=$(cat \"$DIR/pid\"); /system/bin/kill -0 \"$HP\" 2>/dev/null || break; fi\n");
        b.append("  if [ -s \"$DIR/hide_pid\" ]; then HP=$(cat \"$DIR/hide_pid\"); /system/bin/kill -0 \"$HP\" 2>/dev/null || break; fi\n");
        b.append("  /system/bin/sleep 20\n");
        b.append("done\n");
        if (old != null) {
            Iterator<String> it = old.keys();
            while (it.hasNext()) {
                String key = it.next();
                if (!SessionSpoofPolicy.isAllowedProp(key)) continue;
                String v = old.optString(key, "");
                if (v == null || v.length() == 0) b.append("$RP -d ").append(q(key)).append(" 2>/dev/null\n");
                else b.append("$RP -n ").append(q(key)).append(' ').append(q(v)).append(" 2>/dev/null\n");
            }
        }
        b.append("if [ -s \"$DIR/pid\" ]; then /system/bin/kill -9 \"$(cat \"$DIR/pid\")\" 2>/dev/null; fi\n");
        b.append("if [ -s \"$DIR/hide_pid\" ]; then /system/bin/kill -9 \"$(cat \"$DIR/hide_pid\")\" 2>/dev/null; fi\n");
        b.append("rm -f \"$ALIVE\"\n");
        b.append("rm -rf \"$DIR\"\n");
        try {
            String b64 = Base64.encodeToString(b.toString().getBytes(Charset.forName("UTF-8")), Base64.NO_WRAP);
            RootBridge.CmdResult w = RootBridge.runRoot("/system/bin/rm -f " + q(scriptPath)
                    + "; /system/bin/printf %s " + q(b64)
                    + " | /system/bin/base64 -d > " + q(scriptPath)
                    + "; /system/bin/chmod 700 " + q(scriptPath), 3000);
            if (w == null || !w.ok()) return false;
        } catch (Throwable e) {
            return false;
        }
        if (s.watchdogPid > 0) {
            try { RootBridge.runRoot("/system/bin/kill -9 " + s.watchdogPid + " 2>/dev/null", 2000); } catch (Throwable ignored) {}
        }
        RootBridge.CmdResult r = null;
        try {
            r = RootBridge.runRoot("/system/bin/rm -f " + q(dir + "/watchdog.pid") + "; "
                    + "/system/bin/setsid /system/bin/sh " + q(scriptPath)
                    + " >/dev/null 2>&1 & for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do [ -s "
                    + q(dir + "/watchdog.pid") + " ] && break; /system/bin/sleep 0.2; done; cat "
                    + q(dir + "/watchdog.pid") + " 2>/dev/null", 4000);
        } catch (Throwable ignored) {}
        int pid = 0;
        if (r != null && r.out != null) {
            try {
                String[] lines = r.out.replace("\r", "").split("\n");
                for (int i = lines.length - 1; i >= 0; i--) {
                    String line = lines[i].trim();
                    if (line.matches("[0-9]{1,9}")) { pid = Integer.parseInt(line); break; }
                }
            } catch (Throwable ignored) {}
        }
        sp(c).edit().putInt(K_WATCHDOG_PID, pid).putString(K_WATCHDOG_SCRIPT, scriptPath).apply();
        return pid > 0;
    }

    private static void stopWatchdog(Context c, State s) {
        if (s.watchdogPid > 0) {
            try { RootBridge.runRoot("/system/bin/kill -9 " + s.watchdogPid + " 2>/dev/null", 2000); } catch (Throwable ignored) {}
        }
        String script = new File(c.getFilesDir(), "session_watchdog.sh").getAbsolutePath();
        try { new File(script).delete(); } catch (Throwable ignored) {}
    }

    private static boolean waitDead(int pid) {
        if (pid <= 0) return true;
        for (int i = 0; i < 12; i++) {
            if (!Process.isAlive(pid)) return true;
            try { Thread.sleep(150); } catch (InterruptedException ignored) {}
        }
        return !Process.isAlive(pid);
    }

    static Result restoreAll(Context c) {
        synchronized (LOCK) {
            if (c == null) return new Result(false, "no context");
            State s = state(c);
            if (!s.active) {
                stopHeartbeat();
                return new Result(true, "当前没有活动会话");
            }
            JSONObject old = null;
            try {
                String json = sp(c).getString(K_PROPS, "");
                if (json != null && json.length() > 0) old = new JSONObject(json);
            } catch (Throwable ignored) {}
            if (old != null) {
                restoreProps(c, old);
                Iterator<String> it = old.keys();
                while (it.hasNext()) {
                    String key = it.next();
                    if (!SessionSpoofPolicy.isAllowedProp(key)) continue;
                    String expected = old.optString(key, "");
                    String now = getProp(key);
                    if (expected.length() == 0) {
                        if (now.length() > 0) return new Result(false, "属性恢复校验失败，保留会话供重试：" + key);
                    } else if (!expected.equals(now)) {
                        return new Result(false, "属性恢复校验失败，保留会话供重试：" + key);
                    }
                }
            }
            stopHeartbeat();
            if (s.helperPid > 0) {
                try { RootBridge.runRoot("/system/bin/kill -9 " + s.helperPid + " 2>/dev/null", 2000); } catch (Throwable ignored) {}
            }
            if (s.hidePid > 0) {
                try { RootBridge.runRoot("/system/bin/kill -9 " + s.hidePid + " 2>/dev/null", 2000); } catch (Throwable ignored) {}
            }
            if (!waitDead(s.helperPid) || !waitDead(s.hidePid)) {
                return new Result(false, "helper 未退出，保留会话供重试/看门狗恢复");
            }
            stopWatchdog(c, s);
            String dir = s.dir;
            if (dir.length() > 0) {
                try { RootBridge.runRoot("/system/bin/rm -rf " + q(dir), 3000); } catch (Throwable ignored) {}
            }
            sp(c).edit().clear().apply();
            try { new File(c.getFilesDir(), ALIVE_FILE).delete(); } catch (Throwable ignored) {}
            publishState(c);
            return new Result(true, "会话已结束，临时属性/私有挂载已恢复（helper 已退出）");
        }
    }

    static void recoverIfNeeded(Context c) {
        if (c == null) return;
        synchronized (LOCK) {
            if (recoveryChecked) return;
            recoveryChecked = true;
        }
        State s;
        synchronized (LOCK) { s = state(c); }
        if (!s.active) return;
        String savedBoot = sp(c).getString(K_BOOT, "");
        String nowBoot = bootId();
        if (savedBoot.length() > 0 && nowBoot.length() > 0 && !savedBoot.equals(nowBoot)) {
            // 重启后 mount namespace 和内存属性都不存在；只清本应用状态。
            stopHeartbeat();
            sp(c).edit().clear().apply();
            try { new File(c.getFilesDir(), ALIVE_FILE).delete(); } catch (Throwable ignored) {}
            publishState(c);
            return;
        }
        restoreAll(c);
    }

    static void onBootCompleted(Context c) {
        if (c == null) return;
        synchronized (LOCK) {
            stopHeartbeat();
            try { sp(c).edit().clear().apply(); } catch (Throwable ignored) {}
            try { new File(c.getFilesDir(), "session_watchdog.sh").delete(); } catch (Throwable ignored) {}
            try { new File(c.getFilesDir(), ALIVE_FILE).delete(); } catch (Throwable ignored) {}
            try { AntiDetect.clearScores(c); } catch (Throwable ignored) {}
            recoveryChecked = true;
            publishState(c);
        }
    }

    static String selinuxCheck(Context c, String rules) {
        if (c == null) return "no context";
        if (rules == null || rules.trim().length() == 0) return "没有规则文本";
        if (rules.length() > 4000) return "规则文本过长";
        List<String> valid = new ArrayList<String>();
        String[] lines = rules.replace("\r", "").split("\n");
        for (String line : lines) {
            String l = line.trim();
            if (l.length() == 0 || l.startsWith("#")) continue;
            if (l.endsWith(";")) l = l.substring(0, l.length() - 1).trim();
            if (l.length() == 0) continue;
            if (!l.matches("[A-Za-z0-9_./*:()\\- \\[\\]{};,]+")) {
                return "拒绝包含可疑字符的 SEPolicy 语句：只允许 allow/dontaudit/neverallow 等常规语法";
            }
            valid.add(l);
        }
        if (valid.isEmpty()) return "没有有效的 SEPolicy 语句";
        if (valid.size() > 12) return "一次最多检查 12 条规则";
        Capabilities cap = probe(c);
        if (!cap.ksudSepolicy) return "本机没有 ksud sepolicy 工具，无法检查";
        for (int i = 0; i < valid.size(); i++) {
            RootBridge.CmdResult r = null;
            try { r = RootBridge.runRoot(KSUD + " sepolicy check " + q(valid.get(i)), 5000); }
            catch (Throwable ignored) {}
            if (r == null) return "检查调用失败（第 " + (i + 1) + " 条）";
            String out = r.out == null ? "" : r.out.trim();
            if (!r.ok()) {
                return "第 " + (i + 1) + " 条检查失败" + (out.length() == 0 ? "" : "：" + out);
            }
        }
        return valid.size() + " 条规则语法解析通过（未校验类型/权限是否有效；未应用；本机不做 live policy apply）";
    }

    /** 诊断包用：只输出摘要，不包含原始属性值或用户主机内容。 */
    static String diagnosticText(Context c) {
        if (c == null) return "";
        State s = current(c);
        Capabilities cap = cachedCapabilities();
        SessionProfile.Info p = SessionProfile.current();
        StringBuilder b = new StringBuilder();
        b.append("v0.30 session spoof diagnostics\n");
        b.append("scope=private_mount_namespace + resetprop -n memory-only\n");
        b.append("profile=").append(p.id).append("\n");
        b.append("profile_exact=").append(p.exact).append("\n");
        b.append("session_active=").append(s.active).append("\n");
        b.append("session_id_present=").append(s.id != 0L).append("\n");
        b.append("mount_targets=").append(s.targets).append("\n");
        b.append("hide_active=").append(s.hidePid > 0).append("\n");
        b.append("hide_targets=").append(s.hideTargets).append("\n");
        b.append("prop_count=").append(s.propCount).append("\n");
        b.append("selinux_apply=never (preview-only)\n");
        if (cap != null) {
            b.append("root=").append(cap.root).append(" overlay=").append(cap.overlayfs)
                    .append(" ns=").append(cap.mountNs).append(" tmpfs_dev=").append(cap.tmpfsDev)
                    .append(" resetprop=").append(cap.resetprop).append(" busybox=").append(cap.busybox)
                    .append(" ksud_sepolicy=").append(cap.ksudSepolicy).append(" selinux=").append(cap.selinux)
                    .append("\n");
            b.append("policy_hash_prefix=").append(cap.policyHash.length() > 16
                    ? cap.policyHash.substring(0, 16) : cap.policyHash).append("\n");
        }
        b.append("detect_comparison=").append(AntiDetect.comparison(c, false)).append("\n");
        return b.toString();
    }

    static FeatureData dataFor(Context c, String kind) {
        State s = current(c);
        Capabilities cap = cachedCapabilities();
        SessionProfile.Info p = SessionProfile.current();
        List<FeatureData.Row> rows = new ArrayList<FeatureData.Row>();
        if ("overlay".equals(kind)) {
            rows.add(new FeatureData.Row("Profile", p.exact ? p.id : "仅实验性 / unknown", !p.overlayExact));
            rows.add(new FeatureData.Row("OverlayFS", cap == null ? "未探测" : (cap.overlayfs ? "可用" : "不可用"), cap == null || !cap.overlayfs));
            rows.add(new FeatureData.Row("Mount namespace", cap == null ? "未探测" : (cap.mountNs ? "可用" : "不可用"), cap == null || !cap.mountNs));
            rows.add(new FeatureData.Row("会话挂载", s.targets.length() == 0 ? "无" : s.targets, false));
            rows.add(new FeatureData.Row("作用域", "独立 root helper 私有 mount namespace；其他应用和本应用进程均不可见（检测需 nsenter）", false));
        } else if ("prop".equals(kind)) {
            rows.add(new FeatureData.Row("Profile", p.exact ? p.id : "仅实验性 / unknown", !p.propExact));
            rows.add(new FeatureData.Row("resetprop", cap == null ? "未探测" : (cap.resetprop ? "可用" : "不可用"), cap == null || !cap.resetprop));
            rows.add(new FeatureData.Row("临时属性", s.propCount == 0 ? "无" : (s.propCount + " 项"), false));
            rows.add(new FeatureData.Row("持久化", "禁止 persist.* / -p；仅内存属性", false));
        } else if ("selinux".equals(kind)) {
            rows.add(new FeatureData.Row("SELinux", cap == null ? "未探测" : cap.selinux, cap == null || !cap.selinuxEnforcing));
            rows.add(new FeatureData.Row("ksud sepolicy", cap == null ? "未探测" : (cap.ksudSepolicy ? "可用" : "不可用"), cap == null || !cap.ksudSepolicy));
            rows.add(new FeatureData.Row("应用策略", "不执行；全局 live policy 无会话级回滚", true));
            rows.add(new FeatureData.Row("策略哈希", cap == null || cap.policyHash.length() == 0 ? "未读取" : cap.policyHash, false));
        } else {
            rows.add(new FeatureData.Row("Profile", p.exact ? p.id : "仅实验性 / unknown", !p.exact));
            rows.add(new FeatureData.Row("会话", s.active ? "活动" : "无", s.active));
            rows.add(new FeatureData.Row("属性项", s.propCount == 0 ? "无" : String.valueOf(s.propCount), false));
            rows.add(new FeatureData.Row("真实隐藏", s.hidePid > 0 ? "helper 私有 namespace 已应用" : "无", s.hidePid > 0));
            rows.add(new FeatureData.Row("隐藏作用域", "仅 helper/nsenter；包名/全局挂载不隐藏", false));
            rows.add(new FeatureData.Row("检测分", "见反检测自检", false));
        }
        StringBuilder raw = new StringBuilder();
        raw.append("session_id=").append(s.id).append('\n');
        raw.append("dir=").append(s.dir).append('\n');
        raw.append("helper_pid=").append(s.helperPid).append('\n');
        raw.append("watchdog_pid=").append(s.watchdogPid).append('\n');
        raw.append("targets=").append(s.targets).append('\n');
        raw.append("hide_pid=").append(s.hidePid).append('\n');
        raw.append("hide_targets=").append(s.hideTargets).append('\n');
        raw.append("profile=").append(p.id).append('\n');
        raw.append("exact=").append(p.exact).append('\n');
        return new FeatureData(rows, raw.toString());
    }

    private static final class Process {
        static boolean isAlive(int pid) {
            if (pid <= 0) return false;
            try {
                RootBridge.CmdResult r = RootBridge.runRoot("/system/bin/kill -0 " + pid, 1500);
                return r != null && r.ok();
            } catch (Throwable ignored) {
                return false;
            }
        }
    }
}
