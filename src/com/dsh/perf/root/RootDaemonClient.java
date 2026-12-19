package com.dsh.perf.root;

import android.content.Context;
import android.net.Credentials;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Process;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;

/**
 * app 侧连接 RootDaemon 的客户端。
 *
 * <p>连接顺序：app 私有 filesystem socket → 同配置 token/SO_PEERCRED 的 abstract socket。
 * 连接后先校验服务端 UID（必须 uid 0），再发 auth；服务端同时校验客户端 UID（必须本 app）
 * 与 token。所有请求共用这条连接，串行发送 id 帧；调用方不要跨线程并发用同一个实例，
 * 方法本身已 synchronized。</p>
 *
 * <p>它不负责启动 GhostLock，也不缓存 root；daemon 不在时 {@link #open(File)} 会失败，
 * 上层应先走 RootBootstrap + GhostRoot 流程。</p>
 */
public final class RootDaemonClient implements Closeable {
    private static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;
    private static final int HANDSHAKE_TIMEOUT_MS = 5000;
    private static final int MAX_TIMEOUT_MS = 60000;

    private final SelfRootConfig cfg;
    private final byte[] tokenBytes;
    private final AtomicLong sequence = new AtomicLong(1);
    private LocalSocket socket;
    private DataInputStream in;
    private DataOutputStream out;

    /** 一次 exec 的结果；out/err 已按 UTF-8 转成字符串，原始字节若有非 UTF-8 会替换。 */
    public static final class Result {
        public final int code;
        public final String out;
        public final String err;
        public final boolean timedOut;
        public final boolean truncated;
        public final long durationMs;

        private Result(int code, String out, String err, boolean timedOut,
                       boolean truncated, long durationMs) {
            this.code = code;
            this.out = out == null ? "" : out;
            this.err = err == null ? "" : err;
            this.timedOut = timedOut;
            this.truncated = truncated;
            this.durationMs = durationMs;
        }

        public boolean ok() {
            return !timedOut && code == 0;
        }

        /** 给只接受一份文本的旧调用方用的合并视图。 */
        public String combined() {
            if (out.length() == 0) return err;
            if (err.length() == 0) return out;
            return out + "\n" + err;
        }
    }

    private RootDaemonClient(SelfRootConfig cfg, String token) {
        this.cfg = cfg;
        this.tokenBytes = token.getBytes(StandardCharsets.UTF_8);
    }

    /** 便捷入口：读取 RootBootstrap.prepare() 写出的默认 config。 */
    public static RootDaemonClient open(Context context) throws IOException {
        if (context == null) throw new IOException("缺少 Context");
        return open(RootBootstrap.configFile(context));
    }

    /** 读取 config/token 并连接、认证。失败时清理 socket。 */
    public static RootDaemonClient open(File configFile) throws IOException {
        SelfRootConfig cfg = SelfRootConfig.load(configFile);
        if (Process.myUid() != cfg.appUid) {
            throw new IOException("当前进程 UID=" + Process.myUid()
                    + " 与 selfroot 配置 appUid=" + cfg.appUid + " 不一致");
        }
        String token = cfg.readToken();
        RootDaemonClient client = new RootDaemonClient(cfg, token);
        IOException fsError = null;
        try {
            client.connectFilesystem();
            client.authenticate();
            return client;
        } catch (IOException e) {
            fsError = e;
            client.close();
        }
        if (cfg.allowAbstractFallback) {
            try {
                client.connectAbstract();
                client.authenticate();
                return client;
            } catch (IOException e) {
                if (fsError != null) e.addSuppressed(fsError);
                client.close();
                throw e;
            }
        }
        throw fsError;
    }

    private void connectFilesystem() throws IOException {
        LocalSocket s = new LocalSocket(LocalSocket.SOCKET_STREAM);
        try {
            s.connect(new LocalSocketAddress(cfg.socketPath,
                    LocalSocketAddress.Namespace.FILESYSTEM));
            adopt(s);
        } catch (IOException e) {
            closeQuietly(s);
            throw e;
        }
    }

    private void connectAbstract() throws IOException {
        LocalSocket s = new LocalSocket(LocalSocket.SOCKET_STREAM);
        try {
            s.connect(new LocalSocketAddress(cfg.abstractSocketName,
                    LocalSocketAddress.Namespace.ABSTRACT));
            adopt(s);
        } catch (IOException e) {
            closeQuietly(s);
            throw e;
        }
    }

    private void adopt(LocalSocket s) throws IOException {
        Credentials creds;
        try {
            creds = s.getPeerCredentials();
        } catch (Exception e) {
            throw new IOException("无法读取服务端 SO_PEERCRED", e);
        }
        if (creds == null || creds.getUid() != 0) {
            throw new IOException("selfroot 服务端不是 uid 0（peer="
                    + (creds == null ? "?" : creds.getUid()) + "）");
        }
        socket = s;
        in = new DataInputStream(s.getInputStream());
        out = new DataOutputStream(s.getOutputStream());
    }

    private void authenticate() throws IOException {
        try {
            socket.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
            JSONObject auth = new JSONObject();
            auth.put("op", "auth");
            auth.put("protocol", SelfRootConfig.PROTOCOL_VERSION);
            auth.put("token", new String(tokenBytes, StandardCharsets.UTF_8));
            send(auth);
            JSONObject hello = receive(HANDSHAKE_TIMEOUT_MS);
            if (!hello.optBoolean("ok", false)) {
                throw new IOException("selfroot 认证失败：" + hello.optString("error", "?"));
            }
            if (hello.optInt("protocol", -1) != SelfRootConfig.PROTOCOL_VERSION) {
                throw new IOException("selfroot 协议版本不一致");
            }
        } catch (JSONException e) {
            throw new IOException("生成认证帧失败", e);
        }
    }

    /**
     * 发送 ping 并返回 daemon 的 JSON 应答。调用方可以读取 transport/selinux/ksuLoaded 等字段。
     * 连接断开时会关闭连接并抛出 IOException。
     */
    public synchronized JSONObject ping(int timeoutMs) throws IOException {
        ensureConnected();
        int t = clamp(timeoutMs, 200, MAX_TIMEOUT_MS);
        try {
            JSONObject req = new JSONObject();
            req.put("op", "ping");
            req.put("id", sequence.getAndIncrement());
            socket.setSoTimeout(t + 1000);
            send(req);
            return unwrap(receive(t + 1000));
        } catch (JSONException e) {
            closeOnError();
            throw new IOException("生成 ping 帧失败", e);
        } catch (IOException e) {
            closeOnError();
            throw e;
        }
    }

    /** 轻量活性检查；不抛异常。 */
    public synchronized boolean isAlive() {
        try {
            return ping(3000).optBoolean("ok", false);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 在 daemon 的 uid 0 下执行一个 shell 脚本。
     *
     * @param script sh 脚本；不是命令数组，调用方负责必要转义
     * @param timeoutMs 服务端会在 [200, min(60000, 配置上限)] 内截断
     */
    public synchronized Result exec(String script, int timeoutMs) throws IOException {
        ensureConnected();
        if (script == null) script = "";
        int t = clamp(timeoutMs, 200, MAX_TIMEOUT_MS);
        try {
            JSONObject req = new JSONObject();
            req.put("op", "exec");
            req.put("id", sequence.getAndIncrement());
            req.put("script", script);
            req.put("timeoutMs", t);
            socket.setSoTimeout(t + 5000);
            send(req);
            JSONObject resp = unwrap(receive(t + 5000));
            int code = resp.optInt("code", -1);
            boolean timedOut = resp.optBoolean("timedOut", false);
            boolean truncated = resp.optBoolean("truncated", false);
            long duration = resp.optLong("durationMs", 0);
            byte[] out = Base64.decode(resp.optString("out", ""), Base64.DEFAULT);
            byte[] err = Base64.decode(resp.optString("err", ""), Base64.DEFAULT);
            return new Result(code,
                    new String(out, StandardCharsets.UTF_8),
                    new String(err, StandardCharsets.UTF_8),
                    timedOut, truncated, duration);
        } catch (JSONException e) {
            closeOnError();
            throw new IOException("生成 exec 帧失败", e);
        } catch (IllegalArgumentException e) {
            closeOnError();
            throw new IOException("解析 exec base64 失败", e);
        } catch (IOException e) {
            closeOnError();
            throw e;
        }
    }

    /** 请求 daemon 退出（本 boot 内下次需要重新触发 GhostLock）。 */
    public synchronized void shutdownDaemon() throws IOException {
        ensureConnected();
        try {
            JSONObject req = new JSONObject();
            req.put("op", "stop");
            req.put("id", sequence.getAndIncrement());
            socket.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
            send(req);
            receive(HANDSHAKE_TIMEOUT_MS);
        } catch (JSONException e) {
            throw new IOException("生成 stop 帧失败", e);
        } finally {
            close();
        }
    }

    private void ensureConnected() throws IOException {
        if (socket == null || out == null || in == null) {
            throw new IOException("selfroot 未连接");
        }
    }

    private void send(JSONObject obj) throws IOException {
        byte[] b = obj.toString().getBytes(StandardCharsets.UTF_8);
        if (b.length > cfg.maxFrameBytes) {
            throw new IOException("请求帧过大：" + b.length);
        }
        out.writeInt(b.length);
        out.write(b);
        out.flush();
    }

    private JSONObject receive(int timeoutMs) throws IOException {
        try {
            socket.setSoTimeout(clamp(timeoutMs, 200, MAX_TIMEOUT_MS + 5000));
            int len = in.readInt();
            if (len <= 0 || len > MAX_RESPONSE_BYTES) {
                throw new IOException("响应帧大小非法：" + len);
            }
            byte[] b = new byte[len];
            in.readFully(b);
            return new JSONObject(new String(b, StandardCharsets.UTF_8));
        } catch (java.io.EOFException e) {
            throw new IOException("selfroot 连接已关闭", e);
        } catch (JSONException e) {
            throw new IOException("selfroot 响应不是 JSON", e);
        }
    }

    /** 把 {ok:false,error:...} 统一转成 IOException。 */
    private static JSONObject unwrap(JSONObject resp) throws IOException {
        if (!resp.optBoolean("ok", false)) {
            throw new IOException("selfroot 错误：" + resp.optString("error", "unknown"));
        }
        return resp;
    }

    private void closeOnError() {
        close();
    }

    @Override
    public synchronized void close() {
        closeQuietly(socket);
        socket = null;
        in = null;
        out = null;
    }

    private static void closeQuietly(LocalSocket s) {
        if (s == null) return;
        try {
            s.close();
        } catch (Exception ignored) {}
    }

    private static int clamp(int value, int min, int max) {
        if (value < min) return min;
        if (value > max) return max;
        return value;
    }
}
