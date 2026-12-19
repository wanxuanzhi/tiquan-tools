package com.dsh.perf.root;

import android.net.Credentials;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.system.Os;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * app 自己的临时 root 守护。由 app 私有 wrapper 通过 app_process 以 uid 0 启动：
 *
 * <pre>
 * /system/bin/app_process -Djava.class.path=&lt;base.apk&gt; -Xnoimage-dex2oat \
 *     /system/bin --nice-name=dshrootd com.dsh.perf.root.RootDaemon &lt;config.json&gt;
 * </pre>
 *
 * <p>优先监听 app 私有文件系统 Unix socket，并在配置允许时同时监听同 token/同 UID
 * 校验的 abstract socket 作为兜底。认证：256-bit 随机 token + SO_PEERCRED UID 必须
 * 等于本 app UID。
 * 解码后的命令只有 ping / exec / stop；exec 是完整的 root shell，等价于 root 权限本身，
 * 只应暴露给本 app。超时、帧长、脚本长、输出长度、并发数都有硬上限。</p>
 *
 * <p>注意：这个守护进程的 SELinux 域继承自启动它的 GhostLock root child，不保证是
 * KernelSU 的 ksu 域；因此默认使用 app 私有文件系统 socket（socket 文件属主/app_data 标签），
 * 并在应用可连性测试通过前不要把它当成生产级 root 授权系统。</p>
 */
public final class RootDaemon {
    private static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;
    private static final long HOUSEKEEPING_MS = 15000L;

    private SelfRootConfig cfg;
    private String token;
    private byte[] tokenBytes;
    private File canonicalDir;
    private LocalServerSocket serverFilesystem;
    private LocalServerSocket serverAbstract;
    private LocalSocket boundSocket;
    private boolean filesystemTransport;
    private boolean abstractTransport;
    private File lockFile;
    private File pidFile;
    private File heartbeatFile;
    private File exitFile;
    private File logFile;
    private RandomAccessFile lockRaf;
    private FileChannel lockChannel;
    private FileLock lock;
    private OutputStreamWriter logWriter;
    private final Object logLock = new Object();
    private final AtomicBoolean cleaned = new AtomicBoolean(false);
    private final AtomicBoolean exitMarkerWritten = new AtomicBoolean(false);
    private volatile boolean running = true;
    private volatile boolean normalExit = false;
    private volatile String stopReason;
    private volatile String stopDetail;
    private Semaphore connections;
    private Semaphore executions;
    private long startedAt;

    public static void main(String[] args) {
        if (args == null || args.length != 1) {
            System.err.println("usage: RootDaemon <app-private rootdaemon.json>");
            System.exit(2);
            return;
        }
        int code = 1;
        RootDaemon daemon = new RootDaemon();
        try {
            daemon.run(new File(args[0]));
            code = 0;
        } catch (Throwable t) {
            System.err.println("selfroot fatal: " + t);
            t.printStackTrace(System.err);
            daemon.markFatal(t);
        }
        System.exit(code);
    }

    private void run(File configFile) throws Exception {
        cfg = SelfRootConfig.load(configFile);
        token = cfg.readToken();
        tokenBytes = token.getBytes(StandardCharsets.UTF_8);
        startedAt = System.currentTimeMillis();

        if (Os.getuid() != 0) {
            throw new IOException("RootDaemon 必须以 uid 0 运行，当前 uid=" + Os.getuid());
        }
        protectFromKill();
        canonicalDir = new File(cfg.privateDir).getCanonicalFile();
        if (!canonicalDir.isDirectory()) {
            throw new IOException("selfroot 目录不存在：" + canonicalDir);
        }
        assertInPrivateDir(cfg.socketPath, SelfRootConfig.SOCKET_NAME);
        assertInPrivateDir(cfg.tokenPath, SelfRootConfig.TOKEN_NAME);
        assertInPrivateDir(cfg.pidPath, SelfRootConfig.PID_NAME);
        assertInPrivateDir(cfg.lockPath, SelfRootConfig.LOCK_NAME);
        assertInPrivateDir(cfg.logPath, SelfRootConfig.LOG_NAME);
        heartbeatFile = new File(canonicalDir, SelfRootConfig.HEARTBEAT_NAME);
        exitFile = new File(canonicalDir, SelfRootConfig.EXIT_NAME);
        assertInPrivateDir(heartbeatFile.getAbsolutePath(), SelfRootConfig.HEARTBEAT_NAME);
        assertInPrivateDir(exitFile.getAbsolutePath(), SelfRootConfig.EXIT_NAME);
        if (cfg.appUid <= 0) throw new IOException("appUid 无效");
        if (cfg.abstractSocketName.length() < 8) throw new IOException("abstract socket 名无效");

        // 必须在删除任何旧 socket 之前拿锁：另一个活着/启动中的 daemon 持有它。
        lockFile = new File(cfg.lockPath);
        lockRaf = new RandomAccessFile(lockFile, "rw");
        lockChannel = lockRaf.getChannel();
        try {
            lock = lockChannel.tryLock();
        } catch (Exception e) {
            throw new IOException("无法获取 selfroot 单实例锁", e);
        }
        if (lock == null) {
            System.err.println("selfroot already running");
            return;
        }

        // 新实例已拿到单实例锁：删除上一轮遗留的退出标记，避免把旧退出原因当成这次死亡原因。
        try {
            if (exitFile.exists() && !exitFile.delete()) {
                System.err.println("selfroot stale exit marker not removed: " + exitFile);
            }
        } catch (Exception ignored) {
        }

        logFile = new File(cfg.logPath);
        logWriter = new OutputStreamWriter(new FileOutputStream(logFile, true),
                StandardCharsets.UTF_8);
        try {
            Os.chown(cfg.logPath, cfg.appUid, cfg.appGid);
            Os.chmod(cfg.logPath, 0600);
        } catch (Exception ignored) {
            // 目录是 app 私有 0700；日志 chown 失败不影响功能。
        }
        Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
            public void run() {
                cleanup();
            }
        }, "selfroot-cleanup"));

        connections = new Semaphore(clamp(cfg.maxConnections, 1, 16));
        executions = new Semaphore(clamp(cfg.maxExecutions, 1, 8));

        bindServers();
        writePid();
        writeHeartbeat();
        log("started uid=" + Os.getuid() + " transports=" + transportText()
                + " socket=" + cfg.socketPath + " abstract=" + cfg.abstractSocketName
                + " appUid=" + cfg.appUid + " requirePeerUid=" + cfg.requirePeerUid);
        startHousekeeping();

        final AtomicInteger listenersLeft = new AtomicInteger(0);
        if (serverFilesystem != null) listenersLeft.incrementAndGet();
        if (serverAbstract != null) listenersLeft.incrementAndGet();
        if (listenersLeft.get() == 0) {
            throw new IOException("没有可用的 root socket listener");
        }
        if (serverFilesystem != null) {
            startAcceptLoop(serverFilesystem, "filesystem", listenersLeft);
        }
        if (serverAbstract != null) {
            startAcceptLoop(serverAbstract, "abstract", listenersLeft);
        }

        try {
            while (running) {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        } finally {
            normalExit = !running;
            cleanup();
            try {
                logWriter.close();
            } catch (Exception ignored) {}
        }
    }

    private void bindServers() throws Exception {
        Exception fsError = null;
        try {
            bindFilesystem();
        } catch (Exception e) {
            fsError = e;
            log("filesystem socket unavailable: " + shortError(e));
        }
        if (cfg.allowAbstractFallback) {
            try {
                serverAbstract = new LocalServerSocket(cfg.abstractSocketName);
                abstractTransport = true;
            } catch (Exception e) {
                log("abstract socket unavailable: " + shortError(e));
            }
        }
        if (serverFilesystem == null && serverAbstract == null) {
            IOException out = new IOException("filesystem 和 abstract socket 都创建失败");
            if (fsError != null) out.addSuppressed(fsError);
            throw out;
        }
    }

    private void bindFilesystem() throws Exception {
        File sock = new File(cfg.socketPath);
        if (sock.exists()) {
            // 已拿到单实例锁，任何残留 socket 都是上一个已退出实例留下的。
            if (!sock.delete()) {
                throw new IOException("无法删除旧 socket：" + sock);
            }
        }
        LocalSocket fs = null;
        try {
            fs = new LocalSocket(LocalSocket.SOCKET_STREAM);
            fs.bind(new LocalSocketAddress(cfg.socketPath,
                    LocalSocketAddress.Namespace.FILESYSTEM));
            // app_process 是 root；把 socket 交给 app UID，且只允许该 UID 连接。
            Os.chown(cfg.socketPath, cfg.appUid, cfg.appGid);
            Os.chmod(cfg.socketPath, 0600);
            // LocalServerSocket(String) 只支持 abstract；用已 bind 的 fd 调 listen，
            // 这是 Android 公共 API 里创建 filesystem listening socket 的办法。
            LocalServerSocket s = new LocalServerSocket(fs.getFileDescriptor());
            boundSocket = fs;
            serverFilesystem = s;
            filesystemTransport = true;
            return;
        } catch (Exception e) {
            closeQuietly(fs);
            try {
                if (sock.exists()) {
                    // 只删除我们已经 bind 过的私有 socket 路径。
                    if (!sock.delete()) {
                        // 留给 abstract fallback 或下一次启动处理。
                    }
                }
            } catch (Exception ignored) {}
            throw e;
        }
    }

    private void startAcceptLoop(final LocalServerSocket srv, final String label,
                                 final AtomicInteger listenersLeft) {
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    while (running) {
                        final LocalSocket conn;
                        try {
                            conn = srv.accept();
                        } catch (IOException e) {
                            if (running) log("accept(" + label + ") failed: " + shortError(e));
                            break;
                        }
                        if (!connections.tryAcquire()) {
                            log("too many connections; closing peer via " + label);
                            closeQuietly(conn);
                            continue;
                        }
                        Thread worker = new Thread(new Runnable() {
                            public void run() {
                                handleConnection(conn);
                            }
                        }, "selfroot-conn-" + label);
                        worker.setDaemon(true);
                        worker.start();
                    }
                } finally {
                    if (listenersLeft.decrementAndGet() == 0) {
                        running = false;
                    }
                }
            }
        }, "selfroot-accept-" + label);
        t.setDaemon(true);
        t.start();
    }

    private void writePid() throws IOException {
        pidFile = new File(cfg.pidPath);
        FileOutputStream out = new FileOutputStream(pidFile, false);
        try {
            out.write((Os.getpid() + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.getFD().sync();
        } finally {
            try {
                out.close();
            } catch (IOException ignored) {}
        }
        try {
            Os.chmod(cfg.pidPath, 0644);
        } catch (Exception ignored) {}
    }

    private void startHousekeeping() {
        Thread t = new Thread(new Runnable() {
            public void run() {
                while (running) {
                    try {
                        Thread.sleep(HOUSEKEEPING_MS);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (!running) return;
                    try {
                        writeHeartbeat();
                        String current = SelfRootConfig.readText(
                                new File(cfg.tokenPath), 4096).trim();
                        if (!MessageDigest.isEqual(tokenBytes,
                                current.getBytes(StandardCharsets.UTF_8))) {
                            log("token changed or cleared; stopping");
                            requestStop("shutdown", "token changed or cleared");
                            return;
                        }
                    } catch (Exception e) {
                        log("token file unavailable; stopping");
                        requestStop("shutdown", "token file unavailable");
                        return;
                    }
                }
            }
        }, "selfroot-housekeeping");
        t.setDaemon(true);
        t.start();
    }

    private void handleConnection(LocalSocket conn) {
        int peerUid = -1;
        try {
            conn.setSoTimeout(clamp(cfg.idleTimeoutMs, 1000, 3600000));
            try {
                Credentials creds = conn.getPeerCredentials();
                if (creds != null) peerUid = creds.getUid();
            } catch (Exception e) {
                if (cfg.requirePeerUid) {
                    log("peer credentials unavailable; reject (" + shortError(e) + ")");
                    return;
                }
            }
            if (peerUid >= 0 && peerUid != cfg.appUid) {
                log("reject peer uid=" + peerUid);
                return;
            }
            if (peerUid < 0 && cfg.requirePeerUid) {
                log("reject peer: uid unknown");
                return;
            }

            DataInputStream in = new DataInputStream(conn.getInputStream());
            DataOutputStream out = new DataOutputStream(conn.getOutputStream());

            JSONObject auth = readJsonFrame(in, clamp(cfg.maxFrameBytes, 4096, 1024 * 1024));
            if (auth == null) return;
            if (!"auth".equals(auth.optString("op", ""))
                    || auth.optInt("protocol", -1) != SelfRootConfig.PROTOCOL_VERSION
                    || !MessageDigest.isEqual(tokenBytes,
                            auth.optString("token", "").getBytes(StandardCharsets.UTF_8))) {
                send(out, errorResponse("auth"));
                log("authentication failed peerUid=" + peerUid);
                return;
            }
            JSONObject hello = new JSONObject();
            hello.put("ok", true);
            hello.put("protocol", SelfRootConfig.PROTOCOL_VERSION);
            hello.put("pid", Os.getpid());
            hello.put("transport", transportText());
            send(out, hello);

            int maxFrame = clamp(cfg.maxFrameBytes, 4096, 1024 * 1024);
            while (running) {
                JSONObject req = readJsonFrame(in, maxFrame);
                if (req == null) return;
                String op = req.optString("op", "");
                JSONObject resp;
                try {
                    resp = dispatch(req);
                } catch (Exception e) {
                    resp = errorResponse("internal");
                    log("command " + op + " failed: " + shortError(e));
                }
                send(out, resp);
                if ("stop".equals(op)) {
                    requestStop("shutdown", "client stop request");
                    return;
                }
            }
        } catch (Exception e) {
            if (!(e instanceof java.io.EOFException)) {
                log("connection closed: " + shortError(e));
            }
        } finally {
            closeQuietly(conn);
            if (connections != null) connections.release();
        }
    }

    private JSONObject dispatch(JSONObject req) throws Exception {
        String op = req.optString("op", "");
        JSONObject resp = new JSONObject();
        resp.put("ok", true);
        if (req.has("id")) resp.put("id", req.opt("id"));

        if ("ping".equals(op)) {
            resp.put("protocol", SelfRootConfig.PROTOCOL_VERSION);
            resp.put("pid", Os.getpid());
            resp.put("uid", Os.getuid());
            resp.put("appUid", cfg.appUid);
            resp.put("transport", transportText());
            resp.put("socket", filesystemTransport ? cfg.socketPath : cfg.abstractSocketName);
            resp.put("selinux", readSmallFile("/proc/self/attr/current", 256).trim());
            resp.put("enforcing", "1".equals(readSmallFile("/sys/fs/selinux/enforce", 32).trim()));
            resp.put("ksuLoaded", isKernelSuLoaded());
            resp.put("ksud", cfg.ksudPath);
            resp.put("ksudExists", cfg.ksudPath.length() > 0 && new File(cfg.ksudPath).isFile());
            resp.put("bootId", readSmallFile("/proc/sys/kernel/random/boot_id", 128).trim());
            resp.put("startedAt", startedAt);
            return resp;
        }

        if ("exec".equals(op)) {
            String script = req.optString("script", "");
            if (script.length() == 0) {
                return errorResponse("exec: empty script");
            }
            int maxScript = clamp(cfg.maxScriptBytes, 1024, 512 * 1024);
            if (script.getBytes(StandardCharsets.UTF_8).length > maxScript) {
                return errorResponse("exec: script too large");
            }
            int timeout = req.optInt("timeoutMs", cfg.defaultTimeoutMs);
            timeout = clamp(timeout, 200, clamp(cfg.maxTimeoutMs, 1000, 300000));
            if (!executions.tryAcquire()) {
                return errorResponse("exec: busy");
            }
            try {
                ExecResult r = runScript(script, timeout);
                resp.put("code", r.code);
                resp.put("timedOut", r.timedOut);
                resp.put("truncated", r.truncated);
                resp.put("out", Base64.encodeToString(r.out, Base64.NO_WRAP));
                resp.put("err", Base64.encodeToString(r.err, Base64.NO_WRAP));
                resp.put("durationMs", r.durationMs);
                return resp;
            } finally {
                executions.release();
            }
        }

        if ("stop".equals(op)) {
            resp.put("stopping", true);
            return resp;
        }

        return errorResponse("unknown op");
    }

    private ExecResult runScript(String script, int timeoutMs) {
        final long start = System.currentTimeMillis();
        Process p = null;
        CappedReader outReader = null;
        CappedReader errReader = null;
        boolean timedOut = false;
        try {
            ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c", script);
            pb.directory(new File("/"));
            pb.redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")));
            Map<String, String> env = pb.environment();
            String path = env.get("PATH");
            if (path == null || !path.contains("/system/bin")) {
                env.put("PATH", "/system/bin:/system/xbin:/vendor/bin"
                        + (path == null || path.length() == 0 ? "" : ":" + path));
            }
            p = pb.start();
            final int limit = clamp(cfg.maxOutputBytes, 1024, 4 * 1024 * 1024);
            outReader = new CappedReader(p.getInputStream(), limit);
            errReader = new CappedReader(p.getErrorStream(), limit);
            outReader.start();
            errReader.start();
            try {
                p.getOutputStream().close();
            } catch (Exception ignored) {}

            long deadline = start + timeoutMs;
            while (true) {
                try {
                    p.exitValue();
                    break;
                } catch (IllegalThreadStateException notYet) {
                    long remain = deadline - System.currentTimeMillis();
                    if (remain <= 0) {
                        timedOut = true;
                        try {
                            p.destroy();
                        } catch (Exception ignored) {}
                        // 给 SIGTERM 一个很短的收尾窗口；读线程是 daemon，不会卡住返回。
                        try {
                            Thread.sleep(150);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                        }
                        try {
                            p.exitValue();
                        } catch (Exception still) {
                            // 不阻塞：超时就是超时。root shell 的子进程可能仍存活。
                        }
                        break;
                    }
                    try {
                        Thread.sleep(Math.min(40, remain));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        timedOut = true;
                        break;
                    }
                }
            }
            try {
                outReader.join(300);
                errReader.join(300);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
            int code = -1;
            if (!timedOut) {
                try {
                    code = p.exitValue();
                } catch (Exception ignored) {}
            }
            boolean truncated = outReader.truncated || errReader.truncated;
            return new ExecResult(code, outReader.snapshot(), errReader.snapshot(),
                    timedOut, truncated, System.currentTimeMillis() - start);
        } catch (Exception e) {
            byte[] msg = ("exec failed: " + shortError(e)).getBytes(StandardCharsets.UTF_8);
            return new ExecResult(-1, new byte[0], msg, false, false,
                    System.currentTimeMillis() - start);
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Exception ignored) {}
            }
        }
    }

    private JSONObject readJsonFrame(DataInputStream in, int maxBytes) throws Exception {
        int len;
        try {
            len = in.readInt();
        } catch (java.io.EOFException e) {
            return null;
        }
        if (len <= 0 || len > maxBytes) {
            throw new IOException("frame too large: " + len);
        }
        byte[] b = new byte[len];
        in.readFully(b);
        return new JSONObject(new String(b, StandardCharsets.UTF_8));
    }

    private static void send(DataOutputStream out, JSONObject obj) throws IOException {
        byte[] b = obj.toString().getBytes(StandardCharsets.UTF_8);
        if (b.length > MAX_RESPONSE_BYTES) {
            throw new IOException("response too large: " + b.length);
        }
        out.writeInt(b.length);
        out.write(b);
        out.flush();
    }

    private JSONObject errorResponse(String message) {
        try {
            JSONObject o = new JSONObject();
            o.put("ok", false);
            o.put("error", message);
            return o;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void requestStop(String reason, String detail) {
        if (this.stopReason == null || this.stopReason.length() == 0) {
            this.stopReason = reason;
            this.stopDetail = detail;
        }
        running = false;
        LocalServerSocket fs = serverFilesystem;
        LocalServerSocket ab = serverAbstract;
        if (fs != null) closeQuietly(fs);
        if (ab != null) closeQuietly(ab);
    }

    private void cleanup() {
        if (!cleaned.compareAndSet(false, true)) return;
        running = false;
        log("stopping");
        String reason = stopReason;
        if (reason == null || reason.length() == 0) {
            reason = normalExit ? "clean" : "signal";
        }
        writeExitMarker(reason, stopDetail);
        LocalServerSocket fsServer = serverFilesystem;
        serverFilesystem = null;
        closeQuietly(fsServer);
        LocalServerSocket abServer = serverAbstract;
        serverAbstract = null;
        closeQuietly(abServer);
        LocalSocket fs = boundSocket;
        boundSocket = null;
        closeQuietly(fs);
        if (filesystemTransport) {
            try {
                new File(cfg.socketPath).delete();
            } catch (Exception ignored) {}
        }
        if (pidFile != null) {
            try {
                pidFile.delete();
            } catch (Exception ignored) {}
        }
        try {
            if (lock != null) lock.release();
        } catch (Exception ignored) {}
        try {
            if (lockChannel != null) lockChannel.close();
        } catch (Exception ignored) {}
        try {
            if (lockRaf != null) lockRaf.close();
        } catch (Exception ignored) {}
        if (logWriter != null) {
            try {
                logWriter.close();
            } catch (Exception ignored) {}
        }
    }

    /** 尽最大努力降低被 LMK 优先回收的概率；无权限时静默失败。 */
    private void protectFromKill() {
        // 尽最大努力降低被 LMK 优先回收的概率；无权限时静默失败，不影响启动。
        FileOutputStream out = null;
        try {
            out = new FileOutputStream("/proc/self/oom_score_adj", false);
            out.write("-1000\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (Exception ignored) {
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {}
            }
        }
    }

    /** 15s 级心跳，app 侧用它判断守护是否还在正常呼吸。 */
    private void writeHeartbeat() {
        if (heartbeatFile == null) return;
        long now = System.currentTimeMillis();
        String text = "timestamp=" + now
                + "\npid=" + Os.getpid()
                + "\nbootId=" + safeField(
                        readSmallFile("/proc/sys/kernel/random/boot_id", 128))
                + "\ntransport=" + transportText()
                + "\n";
        writeOwnedFile(heartbeatFile, text, 0644);
    }

    /** 干净退出/被 stop 时写原因；SIGKILL 不会执行到这里，因此不会留下标记。 */
    private void writeExitMarker(String reason, String detail) {
        if (exitFile == null) return;
        if (!exitMarkerWritten.compareAndSet(false, true)) return;
        String text = "reason=" + safeField(reason)
                + "\ntime=" + System.currentTimeMillis()
                + "\npid=" + Os.getpid()
                + "\ndetail=" + safeField(detail)
                + "\n";
        writeOwnedFile(exitFile, text, 0644);
    }

    private void markFatal(Throwable t) {
        if (exitFile == null) return;
        writeExitMarker("fatal", t == null ? "" : shortError(t));
    }

    private void writeOwnedFile(File file, String text, int mode) {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(file, false);
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.getFD().sync();
        } catch (Exception ignored) {
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {}
            }
        }
        try {
            Os.chmod(file.getAbsolutePath(), mode);
        } catch (Exception ignored) {
        }
    }

    private static String safeField(String value) {
        if (value == null) return "";
        String s = value.replace('\n', ' ').replace('\r', ' ').trim();
        return s.length() > 200 ? s.substring(0, 200) : s;
    }

    private boolean isKernelSuLoaded() {
        String modules = readSmallFile("/proc/modules", 512 * 1024);
        if (modules.length() == 0) return false;
        String[] lines = modules.split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].startsWith("kernelsu ")) return true;
        }
        return false;
    }

    private void assertInPrivateDir(String path, String expectedName) throws IOException {
        File f = new File(path);
        if (!f.isAbsolute()) throw new IOException("路径必须是绝对路径：" + path);
        File canonical = f.getCanonicalFile();
        if (!expectedName.equals(canonical.getName())) {
            throw new IOException("文件名不符合预期：" + path);
        }
        File parent = canonical.getParentFile();
        if (parent == null || !parent.equals(canonicalDir)) {
            throw new IOException("路径不在 selfroot 私有目录内：" + path);
        }
    }

    private static String readSmallFile(String path, int maxBytes) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) {
                if (out.size() + n > maxBytes) break;
                out.write(b, 0, Math.min(n, maxBytes - out.size()));
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {}
            }
        }
    }

    private String transportText() {
        if (filesystemTransport && abstractTransport) return "filesystem+abstract";
        if (filesystemTransport) return "filesystem";
        if (abstractTransport) return "abstract";
        return "none";
    }

    private void log(String msg) {
        String line = new Date().toString() + " [" + (cfg == null ? "?" : "selfroot") + "] " + msg;
        synchronized (logLock) {
            if (logWriter != null) {
                try {
                    logWriter.write(line + "\n");
                    logWriter.flush();
                } catch (Exception ignored) {}
            }
        }
    }

    private static int clamp(int value, int min, int max) {
        if (value < min) return min;
        if (value > max) return max;
        return value;
    }

    private static String shortError(Throwable t) {
        if (t == null) return "";
        String m = t.getMessage();
        if (m == null || m.length() == 0) m = t.getClass().getSimpleName();
        return m.length() > 240 ? m.substring(0, 240) + "..." : m;
    }

    private static void closeQuietly(LocalSocket s) {
        if (s == null) return;
        try {
            s.close();
        } catch (Exception ignored) {}
    }

    private static void closeQuietly(LocalServerSocket s) {
        if (s == null) return;
        try {
            s.close();
        } catch (Exception ignored) {}
    }

    private static final class ExecResult {
        final int code;
        final byte[] out;
        final byte[] err;
        final boolean timedOut;
        final boolean truncated;
        final long durationMs;

        ExecResult(int code, byte[] out, byte[] err, boolean timedOut, boolean truncated,
                   long durationMs) {
            this.code = code;
            this.out = out == null ? new byte[0] : out;
            this.err = err == null ? new byte[0] : err;
            this.timedOut = timedOut;
            this.truncated = truncated;
            this.durationMs = durationMs;
        }
    }

    /** 并发读取 stdout/stderr，并强制每个流最多保留 limit 字节（超出后继续排空管道）。 */
    private static final class CappedReader extends Thread {
        private final InputStream in;
        private final int limit;
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        private volatile boolean truncated;

        CappedReader(InputStream in, int limit) {
            this.in = in;
            this.limit = limit;
            setDaemon(true);
        }

        public void run() {
            byte[] b = new byte[8192];
            try {
                int n;
                while ((n = in.read(b)) > 0) {
                    synchronized (this) {
                        int room = limit - buf.size();
                        if (room > 0) {
                            buf.write(b, 0, Math.min(n, room));
                        }
                        if (n > room) truncated = true;
                    }
                }
            } catch (Exception ignored) {
            } finally {
                try {
                    in.close();
                } catch (Exception ignored) {}
            }
        }

        synchronized byte[] snapshot() {
            return buf.toByteArray();
        }
    }
}
