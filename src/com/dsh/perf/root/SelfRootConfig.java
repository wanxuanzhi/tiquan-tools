package com.dsh.perf.root;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 自建临时 Root 守护（selfroot）的共享配置。
 *
 * <p>配置文件由 app 进程用 {@link RootBootstrap#prepare} 写到 app 私有目录，
 * 再交给 app_process 启动的 root 守护读取。配置里只有 token 文件路径，
 * 没有 token 明文；token 单独放在 0600 文件里。</p>
 */
final class SelfRootConfig {
    static final int PROTOCOL_VERSION = 1;

    static final String CONFIG_NAME = "rootdaemon.json";
    static final String TOKEN_NAME = "rootd.token";
    static final String WRAPPER_NAME = "root-wrapper.sh";
    static final String SOCKET_NAME = "rootd.sock";
    static final String PID_NAME = "rootd.pid";
    static final String LOCK_NAME = "rootd.lock";
    static final String LOG_NAME = "rootd.log";
    static final String HEARTBEAT_NAME = DaemonHealth.HEARTBEAT_NAME;
    static final String EXIT_NAME = DaemonHealth.EXIT_NAME;

    final File configFile;
    final int protocol;
    final String packageName;
    final String apkPath;
    final String privateDir;
    final String socketPath;
    final String abstractSocketName;
    final String tokenPath;
    final String pidPath;
    final String lockPath;
    final String logPath;
    final String ksudPath;
    final int appUid;
    final int appGid;
    final boolean requirePeerUid;
    final boolean allowAbstractFallback;
    final int maxFrameBytes;
    final int maxScriptBytes;
    final int maxOutputBytes;
    final int defaultTimeoutMs;
    final int maxTimeoutMs;
    final int idleTimeoutMs;
    final int maxConnections;
    final int maxExecutions;

    private SelfRootConfig(File configFile, JSONObject o) {
        this.configFile = configFile;
        this.protocol = o.optInt("protocol", -1);
        this.packageName = o.optString("packageName", "");
        this.apkPath = o.optString("apkPath", "");
        this.privateDir = o.optString("privateDir", "");
        this.socketPath = o.optString("socketPath", "");
        this.abstractSocketName = o.optString("abstractSocketName", "");
        this.tokenPath = o.optString("tokenPath", "");
        this.pidPath = o.optString("pidPath", "");
        this.lockPath = o.optString("lockPath", "");
        this.logPath = o.optString("logPath", "");
        this.ksudPath = o.optString("ksudPath", "");
        this.appUid = o.optInt("appUid", -1);
        this.appGid = o.optInt("appGid", -1);
        this.requirePeerUid = o.optBoolean("requirePeerUid", true);
        this.allowAbstractFallback = o.optBoolean("allowAbstractFallback", true);
        this.maxFrameBytes = o.optInt("maxFrameBytes", 512 * 1024);
        this.maxScriptBytes = o.optInt("maxScriptBytes", 64 * 1024);
        this.maxOutputBytes = o.optInt("maxOutputBytes", 256 * 1024);
        this.defaultTimeoutMs = o.optInt("defaultTimeoutMs", 15000);
        this.maxTimeoutMs = o.optInt("maxTimeoutMs", 60000);
        this.idleTimeoutMs = o.optInt("idleTimeoutMs", 120000);
        this.maxConnections = o.optInt("maxConnections", 4);
        this.maxExecutions = o.optInt("maxExecutions", 2);
    }

    static SelfRootConfig load(File configFile) throws IOException {
        String text = readText(configFile, 64 * 1024);
        JSONObject o;
        try {
            o = new JSONObject(text);
        } catch (Exception e) {
            throw new IOException("selfroot 配置不是有效 JSON：" + configFile, e);
        }
        SelfRootConfig cfg = new SelfRootConfig(configFile, o);
        if (cfg.protocol != PROTOCOL_VERSION) {
            throw new IOException("selfroot 协议版本不支持：" + cfg.protocol);
        }
        // 真实应用 UID 从 10000 起；保留 1000+ 以便在无 APK 的 adb shell 里用 shell UID
        // 做无 UI 原型测试。生产路径的 appUid 始终由 RootBootstrap 写入真实 app UID。
        if (cfg.appUid < 1000 || cfg.appGid < 0) {
            throw new IOException("selfroot appUid/appGid 无效");
        }
        if (cfg.packageName.length() == 0
                || cfg.privateDir.length() == 0
                || cfg.socketPath.length() == 0
                || cfg.tokenPath.length() == 0
                || cfg.pidPath.length() == 0
                || cfg.lockPath.length() == 0
                || cfg.logPath.length() == 0) {
            throw new IOException("selfroot 配置缺少必需字段");
        }
        return cfg;
    }

    String readToken() throws IOException {
        String token = readText(new File(tokenPath), 4096).trim();
        if (token.length() < 32) {
            throw new IOException("selfroot token 过短或为空");
        }
        return token;
    }

    static String readText(File file, int maxBytes) throws IOException {
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (out.size() + n > maxBytes) {
                    throw new IOException("文件过大：" + file);
                }
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {}
            }
        }
    }
}
