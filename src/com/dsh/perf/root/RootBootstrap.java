package com.dsh.perf.root;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.system.Os;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * 自建临时 Root 守护的 app 侧准备/入口。
 *
 * <p>职责只有三件事：</p>
 * <ol>
 *   <li>在 app 私有目录生成 {@code rootd.token}（0600）、{@code rootdaemon.json}
 *       （0600）和 {@code root-wrapper.sh}（0755）；</li>
 *   <li>把 wrapper 的路径交给现有 GhostLock 流程作为 {@code GHOSTLOCK_KSUD}；</li>
 *   <li>提供 ksud 的官方来源/哈希常量，但**不联网、不下载、不打包** ksud。</li>
 * </ol>
 *
 * <p>wrapper 由 GhostLock root child 以 root 执行。它会先 setsid 启动
 * {@link RootDaemon}，再把参数原样转给真正的 ksud。没有 ksud 时也会启动守护，
 * 此时 GhostLock 的 root script 会因为没有 kernelsu.ko 而退出（见报告）。</p>
 *
 * <p>本类不弹 UI、不执行 exploit、不修改现有 RootBridge/GhostRoot/MainActivity。</p>
 */
public final class RootBootstrap {
    /**
     * 官方 KernelSU release 的独立 ksud 可执行文件。
     * 本类只保留来源和固定哈希，实际下载/落盘由上层完成。
     */
    public static final String KSUD_VERSION = "v3.3.2";
    public static final String KSUD_ASSET = "ksud-aarch64-linux-android";
    public static final long KSUD_SIZE_BYTES = 6976520L;
    public static final String KSUD_URL =
            "https://github.com/tiann/KernelSU/releases/download/v3.3.2/"
                    + "ksud-aarch64-linux-android";
    public static final String KSUD_SHA256 =
            "6f8bea8ebd31517fa78b0f49855d2eec1505d4bc9891fc1e565d760a3d12833c";
    public static final String KSUD_LICENSE = "GPL-3.0";
    public static final String KSUD_SOURCE = "https://github.com/tiann/KernelSU/tree/v3.3.2";

    private static final String DIR_NAME = "selfroot";
    private static final Object PREPARE_LOCK = new Object();
    /** 仅启动/复用 rootd、不 exec ksud、不再走漏洞链的 wrapper 模式。 */
    public static final String DAEMON_ONLY_ENV = "SELFROOT_DAEMON_ONLY";

    private RootBootstrap() {}

    /** prepare() 的结果。所有路径都是绝对路径；token 本身不再次返回。 */
    public static final class Prepared {
        public final File configFile;
        public final File tokenFile;
        public final File wrapperFile;
        public final File ksudFile;
        public final String socketPath;
        public final String abstractSocketName;

        private Prepared(File configFile, File tokenFile, File wrapperFile, File ksudFile,
                         String socketPath, String abstractSocketName) {
            this.configFile = configFile;
            this.tokenFile = tokenFile;
            this.wrapperFile = wrapperFile;
            this.ksudFile = ksudFile;
            this.socketPath = socketPath;
            this.abstractSocketName = abstractSocketName;
        }
    }

    /** app 私有 selfroot 目录（不保证已创建）。 */
    public static File selfRootDir(Context context) {
        return new File(context.getFilesDir(), DIR_NAME);
    }

    /** 默认 ksud 落盘位置；上层下载官方 asset 时可以使用。 */
    public static File defaultKsudFile(Context context) {
        return new File(selfRootDir(context), KSUD_ASSET);
    }

    public static File configFile(Context context) {
        return new File(selfRootDir(context), SelfRootConfig.CONFIG_NAME);
    }

    public static File wrapperFile(Context context) {
        return new File(selfRootDir(context), SelfRootConfig.WRAPPER_NAME);
    }

    /**
     * 供备用 Root 通道执行的 daemon-only 命令：只复用已生成的 wrapper/rootdaemon.json 启动
     * rootd，不 exec ksud，也不触发 GhostLock 漏洞链。调用前应先 {@link #prepare} 确保
     * wrapper/config 存在。该命令由 root 执行，启动逻辑自身用单实例锁/pid 检查保证幂等。
     */
    public static String daemonOnlyCommand(Context context) {
        if (context == null) return "";
        return DAEMON_ONLY_ENV + "=1 sh " + shQuote(wrapperFile(context).getAbsolutePath());
    }

    /**
     * 准备 token/config/wrapper。可重复调用：token 已存在时复用，避免让仍在运行的
     * 旧守护突然“失联”；ksud 路径可以在运行时下载完成后再传入，也可以传 null 使用默认位置。
     *
     * @param ksudBinary 真正的 ksud（例如 manager 的 libksud.so 或下载的官方 asset）；
     *                   只记录路径，不要求此刻已经存在。
     */
    public static Prepared prepare(Context context, File ksudBinary) throws IOException {
        if (context == null) throw new IOException("缺少 Context");
        synchronized (PREPARE_LOCK) {
            ApplicationInfo info = context.getApplicationInfo();
            if (info == null) throw new IOException("缺少 ApplicationInfo");
            String packageName = context.getPackageName();
            String apkPath = info.sourceDir;
            if (packageName == null || packageName.length() == 0) {
                throw new IOException("packageName 为空");
            }
            if (apkPath == null || apkPath.length() == 0) {
                throw new IOException("无法取得 APK 路径");
            }
            File filesDir = context.getFilesDir();
            if (filesDir == null) throw new IOException("filesDir 为空");

            File dir = new File(filesDir, DIR_NAME);
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
                throw new IOException("无法创建 selfroot 目录：" + dir);
            }
            chmodQuietly(dir.getAbsolutePath(), 0700);

            File tokenFile = new File(dir, SelfRootConfig.TOKEN_NAME);
            String token = null;
            if (tokenFile.isFile()) {
                try {
                    token = SelfRootConfig.readText(tokenFile, 4096).trim();
                } catch (IOException ignored) {
                    token = null;
                }
                if (token == null || token.length() < 32) token = null;
            }
            if (token == null) {
                byte[] raw = new byte[32];
                new SecureRandom().nextBytes(raw);
                token = Base64.encodeToString(raw, Base64.URL_SAFE | Base64.NO_WRAP);
                writeAtomically(tokenFile, token + "\n", 0600);
            } else {
                chmodQuietly(tokenFile.getAbsolutePath(), 0600);
            }

            File ksudFile = ksudBinary != null ? ksudBinary : defaultKsudFile(context);
            if (ksudFile.isFile()) chmodQuietly(ksudFile.getAbsolutePath(), 0755);

            File configFile = new File(dir, SelfRootConfig.CONFIG_NAME);
            File wrapperFile = new File(dir, SelfRootConfig.WRAPPER_NAME);
            File socketFile = new File(dir, SelfRootConfig.SOCKET_NAME);
            File pidFile = new File(dir, SelfRootConfig.PID_NAME);
            File lockFile = new File(dir, SelfRootConfig.LOCK_NAME);
            File logFile = new File(dir, SelfRootConfig.LOG_NAME);
            String abstractName = abstractSocketName(packageName, token);

            try {
                JSONObject cfg = new JSONObject();
                cfg.put("protocol", SelfRootConfig.PROTOCOL_VERSION);
                cfg.put("packageName", packageName);
                cfg.put("apkPath", apkPath);
                cfg.put("privateDir", dir.getAbsolutePath());
                cfg.put("socketPath", socketFile.getAbsolutePath());
                cfg.put("abstractSocketName", abstractName);
                cfg.put("tokenPath", tokenFile.getAbsolutePath());
                cfg.put("pidPath", pidFile.getAbsolutePath());
                cfg.put("lockPath", lockFile.getAbsolutePath());
                cfg.put("logPath", logFile.getAbsolutePath());
                cfg.put("ksudPath", ksudFile.getAbsolutePath());
                cfg.put("appUid", info.uid);
                cfg.put("appGid", info.uid);
                cfg.put("requirePeerUid", true);
                cfg.put("allowAbstractFallback", true);
                cfg.put("maxFrameBytes", 512 * 1024);
                cfg.put("maxScriptBytes", 64 * 1024);
                cfg.put("maxOutputBytes", 256 * 1024);
                cfg.put("defaultTimeoutMs", 15000);
                cfg.put("maxTimeoutMs", 60000);
                cfg.put("idleTimeoutMs", 120000);
                cfg.put("maxConnections", 4);
                cfg.put("maxExecutions", 2);
                writeAtomically(configFile, cfg.toString(), 0600);
            } catch (JSONException e) {
                throw new IOException("生成 selfroot 配置失败", e);
            }

            String wrapper = renderWrapper(
                    dir.getAbsolutePath(),
                    apkPath,
                    ksudFile.getAbsolutePath(),
                    socketFile.getAbsolutePath(),
                    pidFile.getAbsolutePath(),
                    logFile.getAbsolutePath());
            writeAtomically(wrapperFile, wrapper, 0755);
            chmodQuietly(wrapperFile.getAbsolutePath(), 0755);

            return new Prepared(configFile, tokenFile, wrapperFile,
                    ksudFile.isFile() ? ksudFile : null, socketFile.getAbsolutePath(), abstractName);
        }
    }

    /** 校验一个文件是否正好是官方固定版本的 ksud（不联网）。 */
    public static boolean isPinnedKsud(File file) {
        if (file == null || !file.isFile()) return false;
        try {
            return KSUD_SHA256.equalsIgnoreCase(sha256Hex(file));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 生成 root wrapper。它是 {@code GHOSTLOCK_KSUD} 指向的可执行文件：
     * 先 setsid 起 root 守护，再 exec 真正的 ksud；ksud 不存在时只起守护并返回 0。
     *
     * <p>这里不包含 token，也不做 setenforce；SELinux 状态由 GhostLock root script
     * / KernelSU late-load 决定。没有 ksud 时该 script 可能停在 permissive，见报告。</p>
     */
    static String renderWrapper(String privateDir, String apkPath, String ksudPath,
                                String socketPath, String pidPath, String logPath) {
        StringBuilder s = new StringBuilder();
        s.append("#!/system/bin/sh\n");
        s.append("# generated by com.dsh.perf.root.RootBootstrap; do not edit.\n");
        s.append("# GHOSTLOCK_KSUD wrapper: start the app root daemon, then exec real ksud.\n");
        s.append("# It must not be named *apd or libapd.so (GhostLock classifies those as APatch).\n");
        s.append("set -u\n");
        s.append("umask 077\n");
        s.append("SELF=").append(shQuote(privateDir)).append("\n");
        s.append("APK=").append(shQuote(apkPath)).append("\n");
        s.append("KSUD_REAL=").append(shQuote(ksudPath)).append("\n");
        s.append("SOCK=").append(shQuote(socketPath)).append("\n");
        s.append("PID=").append(shQuote(pidPath)).append("\n");
        s.append("LOG=").append(shQuote(logPath)).append("\n");
        s.append("\n");
        s.append("alive=0\n");
        s.append("if [ -r \"$PID\" ]; then\n");
        s.append("  pid=$(cat \"$PID\" 2>/dev/null)\n");
        s.append("  case \"$pid\" in\n");
        s.append("    ''|*[!0-9]*) ;;\n");
        s.append("    *)\n");
        s.append("      if kill -0 \"$pid\" 2>/dev/null; then\n");
        s.append("        cmd=$(tr '\\0' ' ' < \"/proc/$pid/cmdline\" 2>/dev/null)\n");
        s.append("        comm=$(cat \"/proc/$pid/comm\" 2>/dev/null)\n");
        s.append("        case \"$cmd $comm\" in *RootDaemon*|*dshrootd*) alive=1 ;; esac\n");
        s.append("      fi\n");
        s.append("      ;;\n");
        s.append("  esac\n");
        s.append("fi\n");
        s.append("\n");
        s.append("if [ \"$alive\" -ne 1 ]; then\n");
        s.append("  chmod 700 \"$SELF\" 2>/dev/null\n");
        s.append("  ZPID=$(pidof zygote64 2>/dev/null)\n");
        s.append("  [ -n \"$ZPID\" ] || ZPID=$(pidof zygote 2>/dev/null)\n");
        s.append("  ZPID=${ZPID%% *}\n");
        s.append("  if [ -n \"$ZPID\" ] && [ -r \"/proc/$ZPID/environ\" ]; then\n");
        s.append("    BOOTCP=$(tr '\\0' '\\n' < \"/proc/$ZPID/environ\" 2>/dev/null | grep '^BOOTCLASSPATH=' | head -n 1)\n");
        s.append("    [ -n \"$BOOTCP\" ] && export \"$BOOTCP\"\n");
        s.append("    DEXCP=$(tr '\\0' '\\n' < \"/proc/$ZPID/environ\" 2>/dev/null | grep '^DEX2OATBOOTCLASSPATH=' | head -n 1)\n");
        s.append("    [ -n \"$DEXCP\" ] && export \"$DEXCP\"\n");
        s.append("  fi\n");
        s.append("  ( setsid /system/bin/app_process -Djava.class.path=\"$APK\" -Xnoimage-dex2oat \\\n");
        s.append("      /system/bin --nice-name=dshrootd com.dsh.perf.root.RootDaemon \"$SELF/rootdaemon.json\" \\\n");
        s.append("      < /dev/null >> \"$LOG\" 2>&1 & )\n");
        s.append("  i=0\n");
        s.append("  while [ \"$i\" -lt 30 ]; do\n");
        s.append("    [ -e \"$SOCK\" ] && break\n");
        s.append("    [ -e \"$PID\" ] && break\n");
        s.append("    sleep 0.1 2>/dev/null || sleep 1\n");
        s.append("    i=$((i+1))\n");
        s.append("  done\n");
        s.append("fi\n");
        s.append("\n");
        s.append("# daemon-only recovery: keep rootd, do not exec ksud or re-run any exploit.\n");
        s.append("if [ \"${").append(DAEMON_ONLY_ENV).append(":-0}\" = \"1\" ]; then\n");
        s.append("  exit 0\n");
        s.append("fi\n");
        s.append("\n");
        s.append("if [ -n \"$KSUD_REAL\" ] && [ -f \"$KSUD_REAL\" ] && [ ! -x \"$KSUD_REAL\" ]; then\n");
        s.append("  chmod 755 \"$KSUD_REAL\" 2>/dev/null\n");
        s.append("fi\n");
        s.append("if [ -n \"$KSUD_REAL\" ] && [ -x \"$KSUD_REAL\" ]; then\n");
        s.append("  exec \"$KSUD_REAL\" \"$@\"\n");
        s.append("fi\n");
        s.append("\n");
        s.append("echo \"[selfroot] ksud missing; daemon-only mode, SELinux may remain permissive\" >&2\n");
        s.append("exit 0\n");
        return s.toString();
    }

    private static String abstractSocketName(String packageName, String token) {
        String hash = sha256Hex((packageName + ":" + token).getBytes(StandardCharsets.UTF_8));
        if (hash.length() >= 12) hash = hash.substring(0, 12);
        String name = "dshroot." + packageName + "." + hash;
        if (name.length() > 100) name = "dshroot." + hash;
        return name;
    }

    private static void ensureParent(File file) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("无法创建目录：" + parent);
        }
    }

    private static void writeAtomically(File target, String text, int mode) throws IOException {
        ensureParent(target);
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp-" + System.nanoTime());
        FileOutputStream out = null;
        Writer writer = null;
        try {
            out = new FileOutputStream(tmp);
            writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
            writer.write(text);
            writer.flush();
            out.getFD().sync();
            chmodQuietly(tmp.getAbsolutePath(), mode);
            writer.close();
            writer = null;
            out = null;
            if (!tmp.renameTo(target)) {
                // 某些 FUSE/旧文件系统不支持覆盖式 rename；退化为复制+删除。
                FileInputStream in = new FileInputStream(tmp);
                FileOutputStream copy = new FileOutputStream(target, false);
                try {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) copy.write(buf, 0, n);
                    copy.flush();
                    copy.getFD().sync();
                } finally {
                    try {
                        copy.close();
                    } catch (IOException ignored) {}
                    try {
                        in.close();
                    } catch (IOException ignored) {}
                }
                if (!tmp.delete()) {
                    // 忽略清理失败；target 已经是完整内容。
                }
            }
            chmodQuietly(target.getAbsolutePath(), mode);
        } finally {
            if (writer != null) {
                try {
                    writer.close();
                } catch (IOException ignored) {}
            } else if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {}
            }
            if (tmp.exists()) {
                try {
                    tmp.delete();
                } catch (Exception ignored) {}
            }
        }
    }

    private static void chmodQuietly(String path, int mode) {
        try {
            Os.chmod(path, mode);
        } catch (Exception ignored) {
            // 目录本身 0700，token/config 即使 chmod 失败也不会被其他 app 读取。
        }
    }

    private static String shQuote(String value) {
        if (value == null) value = "";
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static String sha256Hex(File file) throws IOException {
        FileInputStream in = new FileInputStream(file);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            return hex(md.digest());
        } catch (Exception e) {
            throw new IOException("SHA-256 计算失败", e);
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {}
        }
    }

    private static String sha256Hex(byte[] data) {
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception e) {
            return "";
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (int i = 0; i < bytes.length; i++) {
            sb.append(String.format("%02x", bytes[i] & 0xff));
        }
        return sb.toString();
    }
}
