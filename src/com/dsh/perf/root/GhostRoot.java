package com.dsh.perf.root;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 临时 Root 引擎：调用随 APK 分发的第三方 GhostLock / LSPrivilege 预编译 native
 * 可执行文件（{@code lib/arm64-v8a/libghostlock.so}，Apache License 2.0），并使用
 * 内置的 GLK1 profile。来源、commit 与 SHA-256 见
 * {@code assets/ghostroot/NOTICE.md} / {@code libs/ghostlock/NOTICE.md}。
 *
 * <p>本类只做“精确匹配 + 启动 direct 入口 + 转发日志 + 超时/取消”。它不弹 su、
 * 不执行任何 shell 命令、不联网、不自动重试，也不写 /data 分区。native 自己负责提权
 * 与后续的 ksud handoff。调用者必须先取得用户明确同意，再调用 {@link #run}。</p>
 *
 * <p>安全提示：{@link #supports(Context)} 会检查 arm64 主 ABI、Android API 31+，
 * 并按当前完整 uname release 在 82 个内置 GLK1 profile 中精确匹配；索引与命中
 * profile 的 SHA-256 / 头部 release 都会校验，任何不符或损坏都拒绝执行。</p>
 */
final class GhostRoot {
    /**
     * 旧版唯一内置的 GLK1 profile（Xiaomi 14）对应的内核 release。保留是为了让旧
     * 调用方（例如 MainActivity 早期的方案匹配）继续编译；多内核匹配请使用
     * {@link #profileForCurrent(Context)} / {@link #currentProfileRelease(Context)}。
     * 仅当 APK 缺少新 profile 索引资产时，作为兼容兜底使用。
     */
    static final String PROFILE_RELEASE = "6.1.138-android14-11-g0c3d559bcd85-ab14529422";
    /** 旧版单 profile 资产，仅作兼容兜底（缺索引资产时）。 */
    static final String PROFILE_ASSET = "ghostroot/profile.bin";
    /** 多内核索引：每行 release<TAB>asset<TAB>sha256，注释以 # 开头。 */
    static final String PROFILE_INDEX_ASSET = "ghostroot/profiles/index.tsv";
    static final String PROFILE_DIR = "ghostroot/profiles/";
    static final String NATIVE_LIB = "libghostlock.so";
    static final long DEFAULT_TIMEOUT_MS = 300_000L;
    static final int MIN_SDK = 31;
    static final int MAX_LOG_CHARS = 64 * 1024;
    // 随 APK 分发的引擎资产校验值；不匹配时拒绝执行，避免被替换成格机脚本/恶意二进制。
    // profile.bin 的旧哈希仅用于兼容兜底；多内核资产逐项校验索引中的 sha256。
    static final String PROFILE_SHA256 = "be6160ded060fbdaeee03e3ae89bac618045119fa428ebcc9673d3810cf9e39c";
    /**
     * 索引文件本身的 SHA-256。索引内又逐项固定了每个 profile 的 SHA-256；固定索引
     * 可防止“同时替换 profile 与索引”绕过逐项校验。修改索引后必须同步此值。
     */
    static final String PROFILE_INDEX_SHA256 = "bc9ed0cb7d1445da62d2b1402a92193264038df1aff51ca1d345e85a766ce9f6";
    static final String NATIVE_SHA256 = "c06ac25ab2ca6152a7a0cbf1c54242900941b4051e088f5c8eaad1f2fe62293c";

    private static final int MAX_LINE_CHARS = 4096;
    private static final int MAX_PROFILE_BYTES = 1 << 20;
    private static final int PROFILE_MAGIC = 0x0D000721;
    private static final int PROFILE_VERSION = 2;
    private static final long OUTPUT_DRAIN_MS = 3000L;
    private static final long KILL_GRACE_MS = 2000L;
    private static final long POLL_MS = 50L;
    private static final String WORK_DIR_NAME = "ghostroot";
    private static final String LOG_PREFIX = "[ghostroot] ";
    private static final String ENGINE_ARG = "--ghostlock-app-call";

    /**
     * 与上游 ManagerScanner 的 KernelSU 家族 / APatch 包名顺序一致。这里只查找固定名
     * libksud.so；APatch 的 libapd.so、SukiSU Nova 的随机命名 ksud 不在此解析，
     * 由 native 自带 root 脚本兜底。
     */
    private static final String[] MANAGER_PACKAGES = {
            "me.weishu.kernelsu.pr",
            "me.weishu.kernelsu",
            "com.sukisu.ultra.pr",
            "com.sukisu.ultra",
            "com.sukisu.nova.pr",
            "com.sukisu.nova",
            "com.resukisu.resukisu",
            "org.bakasu.bakasu",
            "com.kowx712.supermanager",
            "org.bakasu.bakasu",
            "me.yuki.fina",
            "me.bmax.apatch",
    };

    /** 同一进程同时只允许一次引擎调用。 */
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    private GhostRoot() {}

    /** 日志在输出读取线程上逐行回调；实现方不要做耗时操作，UI 更新请自行 post 到主线程。 */
    interface Listener {
        void onLog(String line);
    }

    /** 可由任意线程调用以取消本次运行；取消会终止 native 主进程。 */
    static final class Cancel {
        private final AtomicBoolean cancelled = new AtomicBoolean(false);

        void cancel() {
            cancelled.set(true);
        }

        boolean isCancelled() {
            return cancelled.get();
        }
    }

    /**
     * 内置 GLK1 profile 的索引条目。{@code assetName} 是 profiles 目录内的短文件名，
     * {@code assetPath} 是 APK assets 内的完整路径。
     */
    static final class KernelProfile {
        final String release;
        final String assetName;
        final String assetPath;
        final String sha256;

        KernelProfile(String release, String assetName, String assetPath, String sha256) {
            this.release = release;
            this.assetName = assetName;
            this.assetPath = assetPath;
            this.sha256 = sha256;
        }
    }

    /** 一次运行的结果。{@code invoked} 只表示 native 进程启动成功，不代表提权成功。 */
    static final class Result {
        /** 设备/内核是否在支持范围内（arm64 + API 31+ + 精确 release 匹配）。 */
        final boolean support;
        /** native 进程是否真的启动了（未支持、已有运行或启动失败时为 false）。 */
        final boolean invoked;
        /** 未启动、超时或取消时为 -1。 */
        final int exitCode;
        /** 包含 native stdout/stderr 与少量 [ghostroot] 提示；最多保留末尾约 64 KiB。 */
        final String log;
        final boolean timedOut;
        final boolean cancelled;
        /** 空串表示没有错误；非空用于 UI 简述。 */
        final String error;
        /** 实际传给 GHOSTLOCK_KSUD 的路径；没有则为 null。 */
        final String ksudPath;
        final long elapsedMs;

        private Result(boolean support, boolean invoked, int exitCode, String log,
                       boolean timedOut, boolean cancelled, String error, String ksudPath,
                       long elapsedMs) {
            this.support = support;
            this.invoked = invoked;
            this.exitCode = exitCode;
            this.log = log == null ? "" : log;
            this.timedOut = timedOut;
            this.cancelled = cancelled;
            this.error = error == null ? "" : error;
            this.ksudPath = ksudPath;
            this.elapsedMs = elapsedMs;
        }

        /**
         * 引擎正常退出（exitCode 为 0，且未超时/取消）。这只是引擎自报完成，本类没有
         * 执行任何 su/id 检查，调用者应另行核验 Root 是否真的可用。
         */
        boolean engineReportedSuccess() {
            return invoked && !timedOut && !cancelled && exitCode == 0;
        }
    }

    /** 仅检查，不启动引擎。 */
    static boolean supports(Context context) {
        return supportReason(context) == null;
    }

    /**
     * 返回不支持的原因；支持时返回 null。供 UI 显示具体门槛。
     */
    static String supportReason(Context context) {
        if (context == null) return "缺少 Context";
        String gate = supportGate(Build.VERSION.SDK_INT, Build.SUPPORTED_ABIS);
        if (gate != null) return gate;
        try {
            resolveCurrentProfile(context);
            return null;
        } catch (Exception e) {
            return shortMessage(e);
        }
    }

    /** SDK / ABI 门槛，供所有支持判断复用。 */
    private static String supportGate(int sdkInt, String[] abis) {
        if (sdkInt < MIN_SDK) {
            return "需要 Android 12（API " + MIN_SDK + "）或更高版本（当前 " + sdkInt + "）";
        }
        if (!isArm64Primary(abis)) {
            return "仅支持 arm64-v8a 主 ABI（当前 " + abiText(abis) + "）";
        }
        return null;
    }

    /**
     * 可在主机侧做纯 JVM 单测的判断版本：当前完整 release 必须在 profiles 中精确
     * 命中，传入的 profile 字节还须通过索引哈希和头部 release 校验。
     */
    static String supportReason(int sdkInt, String[] abis, String release,
                                List<KernelProfile> profiles, byte[] profile) {
        String gate = supportGate(sdkInt, abis);
        if (gate != null) return gate;
        String current = release == null ? "" : release.trim();
        int count = profiles == null ? 0 : profiles.size();
        if (current.length() == 0) {
            return "无法读取当前内核版本；内置 " + count + " 个 GhostLock profile";
        }
        KernelProfile match = findProfile(profiles, current);
        if (match == null) {
            return "内核不匹配：当前 " + current + " 不在内置的 " + count
                    + " 个 GhostLock profile 中";
        }
        if (profile == null) return "内置 GhostLock profile 缺失（" + match.release + "）";
        return verifyProfile(match, profile);
    }

    /**
     * 旧版单 profile 纯判断接口，保留以兼容旧调用；新代码请使用
     * {@link #profileForCurrent(Context)} 或带 profile 列表的重载。它只认旧的
     * Xiaomi 14 profile（{@link #PROFILE_RELEASE}）。
     */
    @Deprecated
    static String supportReason(int sdkInt, String[] abis, String release, byte[] profile) {
        String gate = supportGate(sdkInt, abis);
        if (gate != null) return gate;
        String current = release == null ? "" : release.trim();
        if (current.length() == 0) {
            return "无法读取当前内核版本；仅支持 " + PROFILE_RELEASE;
        }
        String header = releaseFromProfile(profile);
        if (header == null) return "内置 GhostLock profile 缺失或格式无效";
        if (!PROFILE_RELEASE.equals(header)) return "内置 GhostLock profile 与本应用不匹配";
        if (!PROFILE_SHA256.equals(sha256Hex(profile))) {
            return "内置 GhostLock profile 校验失败（文件可能被篡改）";
        }
        if (!PROFILE_RELEASE.equals(current)) {
            return "内核不匹配：仅支持 " + PROFILE_RELEASE + "（当前 " + current + "）";
        }
        return null;
    }

    /**
     * 按当前完整 os.version 精确匹配并校验内置 profile，返回命中的索引条目（不含
     * profile 字节）。没有匹配、索引/资产损坏或哈希不符时返回 null。只回答“当前
     * 内核有没有可用 profile”，不检查 SDK/ABI 门槛；UI 支持状态请用
     * {@link #supports(Context)} / {@link #supportReason(Context)}。
     */
    static KernelProfile profileForCurrent(Context context) {
        if (context == null) return null;
        try {
            return resolveCurrentProfile(context).entry;
        } catch (Exception e) {
            return null;
        }
    }

    /** 当前内核精确命中的 profile release；没有匹配或校验失败时返回 null。 */
    static String currentProfileRelease(Context context) {
        KernelProfile profile = profileForCurrent(context);
        return profile == null ? null : profile.release;
    }

    /** 当前内核的完整 release（优先 System.getProperty("os.version")，再读 /proc）。 */
    static String currentKernelRelease() {
        String release = System.getProperty("os.version", "");
        if (release == null) release = "";
        release = release.trim();
        if (release.length() > 0) return release;
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream("/proc/sys/kernel/osrelease"), StandardCharsets.UTF_8));
            String line = reader.readLine();
            return line == null ? "" : line.trim();
        } catch (Exception ignored) {
            return "";
        } finally {
            closeQuietly(reader);
        }
    }

    /** 命中并已校验的 profile 条目及其 GLK1 字节。 */
    private static final class ResolvedProfile {
        final KernelProfile entry;
        final byte[] bytes;

        ResolvedProfile(KernelProfile entry, byte[] bytes) {
            this.entry = entry;
            this.bytes = bytes;
        }
    }

    /**
     * 按当前 os.version 解析 profile。优先使用 profiles/index.tsv；只有索引资产
     * 缺失（旧打包）时才回退到旧版单一 profile.bin。索引存在但校验失败、损坏，
     * 或当前内核未命中时一律拒绝，不会静默回退。
     */
    private static ResolvedProfile resolveCurrentProfile(Context context) throws IOException {
        String release = currentKernelRelease();
        if (release.length() == 0) throw new IOException("无法读取当前内核版本");
        List<KernelProfile> profiles = loadProfileIndex(context);
        if (profiles == null) {
            // 兼容兜底：仅允许旧版内置的 Xiaomi 14 profile，且仍做固定哈希校验。
            if (!PROFILE_RELEASE.equals(release)) {
                throw new IOException("内核不匹配：当前 " + release
                        + " 不在内置的旧版 profile 中");
            }
            byte[] legacy;
            try {
                legacy = readAsset(context, PROFILE_ASSET);
            } catch (IOException e) {
                throw new IOException("内置 GhostLock profile 不可用：" + shortMessage(e));
            }
            if (!PROFILE_SHA256.equals(sha256Hex(legacy))) {
                throw new IOException("内置 GhostLock profile 校验失败（文件可能被篡改）");
            }
            if (!PROFILE_RELEASE.equals(releaseFromProfile(legacy))) {
                throw new IOException("内置 GhostLock profile 头部 release 不一致");
            }
            return new ResolvedProfile(new KernelProfile(PROFILE_RELEASE, "profile.bin",
                    PROFILE_ASSET, PROFILE_SHA256), legacy);
        }
        KernelProfile match = findProfile(profiles, release);
        if (match == null) {
            throw new IOException("内核不匹配：当前 " + release + " 不在内置的 "
                    + profiles.size() + " 个 GhostLock profile 中");
        }
        byte[] bytes;
        try {
            bytes = readAsset(context, match.assetPath);
        } catch (IOException e) {
            throw new IOException("内置 GhostLock profile 资产不可用（" + match.release
                    + "）：" + shortMessage(e));
        }
        String bad = verifyProfile(match, bytes);
        if (bad != null) throw new IOException(bad);
        return new ResolvedProfile(match, bytes);
    }

    /**
     * 读取并校验多内核索引。索引资产缺失时返回 null（触发旧版 profile.bin 兜底）；
     * 索引哈希不符或格式无效时抛出 IOException。
     */
    private static List<KernelProfile> loadProfileIndex(Context context) throws IOException {
        byte[] raw;
        try {
            raw = readAsset(context, PROFILE_INDEX_ASSET);
        } catch (FileNotFoundException legacyPackaging) {
            return null;
        }
        if (!PROFILE_INDEX_SHA256.equals(sha256Hex(raw))) {
            throw new IOException("内置 GhostLock profile 索引校验失败（文件可能被篡改）");
        }
        try {
            return parseProfileIndex(new String(raw, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            throw new IOException("内置 GhostLock profile 索引无效：" + shortMessage(e));
        }
    }

    /**
     * 内置 profile 的 release 列表（只读，用于本地候选排序/展示）。
     * 索引缺失时退回旧版单 profile；索引损坏时返回空列表，不掩盖错误。
     */
    static List<String> profileReleases(Context context) {
        List<String> out = new ArrayList<String>();
        try {
            List<KernelProfile> profiles = loadProfileIndex(context);
            if (profiles != null) {
                for (KernelProfile p : profiles) {
                    if (p != null && p.release != null) out.add(p.release);
                }
            }
        } catch (Throwable ignored) {}
        if (out.isEmpty()) out.add(PROFILE_RELEASE);
        return out;
    }

    /**
     * 解析索引文本。格式：每行 {@code release<TAB>asset<TAB>sha256}，空行与 # 注释
     * 忽略。任何格式错误、重复 release、非法 asset 路径或非 SHA-256 值都会抛出
     * IllegalArgumentException。
     */
    static List<KernelProfile> parseProfileIndex(String text) {
        if (text == null) throw new IllegalArgumentException("profile 索引为空");
        List<KernelProfile> result = new ArrayList<KernelProfile>();
        Set<String> seen = new HashSet<String>();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
            if (line.trim().length() == 0 || line.startsWith("#")) continue;
            String[] fields = line.split("\t", -1);
            if (fields.length != 3) {
                throw new IllegalArgumentException("profile 索引第 " + (i + 1)
                        + " 行应有 3 列（release、asset、sha256）");
            }
            String release = fields[0].trim();
            String asset = fields[1].trim();
            String sha = fields[2].trim().toLowerCase(Locale.US);
            if (!isValidRelease(release)) {
                throw new IllegalArgumentException("profile 索引第 " + (i + 1)
                        + " 行 release 无效");
            }
            if (!isValidAssetName(asset)) {
                throw new IllegalArgumentException("profile 索引第 " + (i + 1)
                        + " 行 asset 无效");
            }
            if (!isSha256Hex(sha)) {
                throw new IllegalArgumentException("profile 索引第 " + (i + 1)
                        + " 行 sha256 无效");
            }
            if (!seen.add(release)) {
                throw new IllegalArgumentException("profile 索引第 " + (i + 1)
                        + " 行 release 重复：" + release);
            }
            result.add(new KernelProfile(release, asset, PROFILE_DIR + asset, sha));
        }
        if (result.isEmpty()) throw new IllegalArgumentException("profile 索引为空");
        return result;
    }

    /** 按完整 release 精确查找；不做前缀/主次版本模糊匹配。 */
    static KernelProfile findProfile(List<KernelProfile> profiles, String release) {
        if (profiles == null || release == null || release.trim().length() == 0) return null;
        String target = release.trim();
        for (int i = 0; i < profiles.size(); i++) {
            KernelProfile profile = profiles.get(i);
            if (profile != null && target.equals(profile.release)) return profile;
        }
        return null;
    }

    /**
     * 校验命中的 profile 字节：大小、索引 SHA-256、GLK1 头部及头部 release 必须与
     * 索引条目完全一致。返回 null 表示通过，否则返回面向用户的拒绝原因。
     */
    static String verifyProfile(KernelProfile expected, byte[] bytes) {
        if (expected == null) return "内置 GhostLock profile 元数据缺失";
        if (bytes == null) return "内置 GhostLock profile 缺失（" + expected.release + "）";
        if (bytes.length > MAX_PROFILE_BYTES) {
            return "内置 GhostLock profile 过大（" + expected.release + "）";
        }
        if (!isSha256Hex(expected.sha256)) {
            return "内置 GhostLock profile 校验值无效（" + expected.release + "）";
        }
        if (!expected.sha256.equals(sha256Hex(bytes))) {
            return "内置 GhostLock profile 校验失败（文件可能被篡改）：" + expected.release;
        }
        String header = releaseFromProfile(bytes);
        if (header == null) {
            return "内置 GhostLock profile 格式无效：" + expected.release;
        }
        if (!expected.release.equals(header)) {
            return "内置 GhostLock profile 头部 release 与索引不一致：" + expected.release;
        }
        return null;
    }

    private static boolean isValidRelease(String release) {
        if (release == null || release.length() == 0 || release.length() > 200) return false;
        for (int i = 0; i < release.length(); i++) {
            char c = release.charAt(i);
            if (c < 0x21 || c > 0x7e) return false;
        }
        return true;
    }

    private static boolean isValidAssetName(String asset) {
        if (asset == null || asset.length() < 5 || asset.length() > 200) return false;
        if (!asset.endsWith(".bin")) return false;
        if (asset.indexOf('/') >= 0 || asset.indexOf('\\') >= 0 || asset.indexOf("..") >= 0) {
            return false;
        }
        for (int i = 0; i < asset.length(); i++) {
            char c = asset.charAt(i);
            if (c < 0x21 || c > 0x7e) return false;
        }
        return true;
    }

    private static boolean isSha256Hex(String value) {
        if (value == null || value.length() != 64) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean digit = c >= '0' && c <= '9';
            boolean lower = c >= 'a' && c <= 'f';
            if (!digit && !lower) return false;
        }
        return true;
    }

    /**
     * 从 GLK1/PRIV1 v2 头部取出 release。头布局（小端）：
     * u32 magic、u16 version、u16 frontend、u16 backend、u16 middleware、
     * u16 release_length、u16 reserved、release 字节。
     */
    static String releaseFromProfile(byte[] profile) {
        if (profile == null || profile.length < 16) return null;
        if (readLe32(profile, 0) != PROFILE_MAGIC) return null;
        if (readLe16(profile, 4) != PROFILE_VERSION) return null;
        int length = readLe16(profile, 12);
        if (length <= 0 || 16 + length > profile.length) return null;
        for (int i = 0; i < length; i++) {
            int c = profile[16 + i] & 0xff;
            if (c < 0x20 || c > 0x7e) return null;
        }
        return new String(profile, 16, length, StandardCharsets.US_ASCII);
    }

    /**
     * 在已安装的已知 Root 管理器中寻找 nativeLibraryDir/libksud.so。
     * 找到返回绝对路径，否则返回 null；不复制、不打包、不修改管理器的文件。
     */
    static String findManagerKsud(Context context) {
        if (context == null) return null;
        PackageManager pm;
        try {
            pm = context.getPackageManager();
        } catch (Exception e) {
            return null;
        }
        if (pm == null) return null;
        for (String pkg : MANAGER_PACKAGES) {
            try {
                ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                if (info == null) continue;
                String dir = info.nativeLibraryDir;
                if (dir == null || dir.length() == 0) continue;
                File lib = new File(dir, "libksud.so");
                if (lib.isFile()) return lib.getAbsolutePath();
            } catch (PackageManager.NameNotFoundException ignored) {
                // 未安装
            } catch (Exception ignored) {
                // 某个包不可见或信息损坏时继续尝试下一个
            }
        }
        return null;
    }

    /**
     * 阻塞执行一次临时 Root。必须在工作线程调用；调用者负责先取得用户逐次确认。
     * 本方法不会自动重试。{@code optionalKsudPath} 为 null 时会尝试
     * {@link #findManagerKsud(Context)}，仍找不到则不设置 GHOSTLOCK_KSUD。
     */
    static Result run(Context context, File optionalKsudPath, Listener listener) {
        return run(context, optionalKsudPath, listener, null, DEFAULT_TIMEOUT_MS);
    }

    /** 带取消与超时的重载。timeoutMs <= 0 使用默认 5 分钟；超时会终止 native 主进程。 */
    static Result run(Context context, File optionalKsudPath, Listener listener,
                      Cancel cancellation, long timeoutMs) {
        final long startNanos = System.nanoTime();
        final long effectiveTimeout = timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
        final long timeoutNanos = effectiveTimeout > (Long.MAX_VALUE / 1_000_000L)
                ? Long.MAX_VALUE : effectiveTimeout * 1_000_000L;
        final LogSink sink = new LogSink(listener);

        String unsupported = supportReason(context);
        if (unsupported != null) {
            sink.add(LOG_PREFIX + "未执行：" + unsupported);
            return result(false, false, -1, sink, false, false, unsupported, null, startNanos);
        }
        if (!RUNNING.compareAndSet(false, true)) {
            sink.add(LOG_PREFIX + "未执行：已有一次临时 Root 正在运行");
            return result(true, false, -1, sink, false, false, "已有一次运行", null, startNanos);
        }

        Process process = null;
        OutputReader reader = null;
        boolean invoked = false;
        boolean timedOut = false;
        boolean cancelled = false;
        int exitCode = -1;
        String error = "";
        String ksudUsed = null;
        try {
            ResolvedProfile resolved = resolveCurrentProfile(context);
            byte[] profile = resolved.bytes;
            KernelProfile profileEntry = resolved.entry;
            if (isCancelled(cancellation) || Thread.currentThread().isInterrupted()) {
                cancelled = true;
                sink.add(LOG_PREFIX + "已取消，未启动引擎");
                return result(true, false, -1, sink, false, true, "已取消", null, startNanos);
            }

            File binary = requireNativeBinary(context);
            if (!NATIVE_SHA256.equals(sha256Hex(binary))) {
                throw new IOException("内置临时 Root 引擎校验失败（文件可能被篡改）");
            }
            File workDir = ensureWorkDir(context);
            File ksuLog = new File(workDir,
                    "ghostlock-ksu-" + System.currentTimeMillis() + ".log");

            File ksudFile = null;
            if (optionalKsudPath != null) {
                if (optionalKsudPath.isFile()) {
                    ksudFile = optionalKsudPath;
                } else {
                    sink.add(LOG_PREFIX + "指定的 ksud 不存在，忽略："
                            + optionalKsudPath.getAbsolutePath());
                }
            }
            if (ksudFile == null) {
                String discovered = findManagerKsud(context);
                if (discovered != null) ksudFile = new File(discovered);
            }
            if (ksudFile != null) ksudUsed = ksudFile.getAbsolutePath();

            ProcessBuilder builder = new ProcessBuilder(binary.getAbsolutePath(), ENGINE_ARG);
            builder.directory(workDir);
            builder.redirectErrorStream(true);
            Map<String, String> env = builder.environment();
            env.put("GHOSTLOCK_HOME", workDir.getAbsolutePath());
            env.put("TMPDIR", workDir.getAbsolutePath());
            env.put("HOME", workDir.getAbsolutePath());
            env.put("GHOSTLOCK_KSU_LOG", ksuLog.getAbsolutePath());
            if (ksudUsed != null) env.put("GHOSTLOCK_KSUD", ksudUsed);

            sink.add(LOG_PREFIX + "启动 native：" + binary.getAbsolutePath() + " " + ENGINE_ARG);
            sink.add(LOG_PREFIX + "profile=" + profileEntry.release + "，asset="
                    + profileEntry.assetName + "，ksud="
                    + (ksudUsed == null ? "未发现（最多到 uid 0）" : ksudUsed));
            try {
                process = builder.start();
                invoked = true;
            } catch (IOException e) {
                error = "无法启动 native 引擎：" + shortMessage(e);
                sink.add(LOG_PREFIX + error);
                return result(true, false, -1, sink, false, false, error, ksudUsed, startNanos);
            }

            reader = new OutputReader(process.getInputStream(), sink);
            reader.start();

            // 只把 GLK1 字节写入 stdin，写完后立即关闭（旧协议依靠 EOF 判断边界；
            // 本实现不启用 status-record，因此不保持 stdin 打开）。
            OutputStream stdin = process.getOutputStream();
            try {
                stdin.write(profile);
                stdin.flush();
            } catch (IOException e) {
                sink.add(LOG_PREFIX + "写入 profile 到 stdin 失败：" + shortMessage(e));
            } finally {
                closeQuietly(stdin);
            }

            while (true) {
                try {
                    exitCode = process.exitValue();
                    break;
                } catch (IllegalThreadStateException notYet) {
                    // 仍在运行
                }
                if (isCancelled(cancellation)) {
                    cancelled = true;
                    break;
                }
                if (Thread.currentThread().isInterrupted()) {
                    cancelled = true;
                    break;
                }
                if (timeoutNanos != Long.MAX_VALUE
                        && System.nanoTime() - startNanos >= timeoutNanos) {
                    timedOut = true;
                    break;
                }
                try {
                    Thread.sleep(POLL_MS);
                } catch (InterruptedException e) {
                    cancelled = true;
                    break;
                }
            }

            if (timedOut || cancelled) {
                sink.add(LOG_PREFIX + (timedOut ? "执行超时，正在终止引擎" : "已取消，正在终止引擎"));
                terminate(process);
                exitCode = -1;
                error = timedOut ? "超时（" + effectiveTimeout + " ms）" : "已取消";
            } else if (exitCode != 0) {
                error = "引擎退出码 " + exitCode;
                sink.add(LOG_PREFIX + "引擎退出 code=" + exitCode);
            } else {
                sink.add(LOG_PREFIX
                        + "引擎正常退出 code=0（引擎自报完成，仍需另行核验 Root）");
            }
        } catch (Exception e) {
            error = shortMessage(e);
            sink.add(LOG_PREFIX + "执行失败：" + error);
            if (process != null) {
                try {
                    terminate(process);
                } catch (Exception ignored) {}
            }
        } finally {
            if (process != null) {
                try {
                    if (isAlive(process)) terminate(process);
                } catch (Exception ignored) {}
            }
            boolean readerAlive = false;
            if (reader != null) {
                try {
                    reader.join(OUTPUT_DRAIN_MS);
                } catch (InterruptedException ignored) {}
                reader.stopAccepting();
                readerAlive = reader.isAlive();
            }
            if (process != null) {
                closeQuietly(process.getOutputStream());
                if (!readerAlive) {
                    closeQuietly(process.getInputStream());
                    closeQuietly(process.getErrorStream());
                } else {
                    // native 已退出但 handoff 出的 root 子进程仍继承着 stdout/stderr；
                    // 让 daemon reader 继续排空管道，不再记录日志，避免向 root 子进程
                    // 写端发 SIGPIPE。
                }
            }
            sink.freeze();
            RUNNING.set(false);
        }
        return result(true, invoked, exitCode, sink, timedOut, cancelled, error, ksudUsed,
                startNanos);
    }

    private static File requireNativeBinary(Context context) throws IOException {
        ApplicationInfo info = context.getApplicationInfo();
        if (info == null) throw new IOException("无法读取应用信息");
        String dir = info.nativeLibraryDir;
        if (dir == null || dir.length() == 0) {
            throw new IOException("nativeLibraryDir 为空");
        }
        File binary = new File(dir, NATIVE_LIB);
        if (!binary.isFile()) {
            throw new IOException("未找到 " + NATIVE_LIB + "（" + binary.getAbsolutePath()
                    + "）；请确认 extractNativeLibs=true 且 APK 含 arm64-v8a");
        }
        if (!binary.canExecute()) {
            // nativeLibraryDir 归系统管理；如果能补权限就补，补不了就明确失败，
            // 不把可执行文件复制到可写目录（Android 10+ 会触发 W^X 拒绝执行）。
            try {
                binary.setExecutable(true, false);
            } catch (Exception ignored) {}
        }
        if (!binary.canExecute()) {
            throw new IOException(NATIVE_LIB + " 不可执行：" + binary.getAbsolutePath());
        }
        return binary;
    }

    private static File ensureWorkDir(Context context) throws IOException {
        File base = context.getFilesDir();
        if (base == null) throw new IOException("filesDir 为空");
        File dir = new File(base, WORK_DIR_NAME);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("无法创建 GhostLock 工作目录：" + dir.getAbsolutePath());
        }
        return dir;
    }

    private static boolean isArm64Primary(String[] abis) {
        return abis != null && abis.length > 0 && "arm64-v8a".equals(abis[0]);
    }

    private static String abiText(String[] abis) {
        if (abis == null || abis.length == 0) return "未知";
        StringBuilder sb = new StringBuilder();
        int count = Math.min(abis.length, 3);
        for (int i = 0; i < count; i++) {
            if (i > 0) sb.append(", ");
            sb.append(abis[i] == null ? "?" : abis[i]);
        }
        if (abis.length > count) sb.append(" …");
        return sb.toString();
    }

    private static byte[] readAsset(Context context, String assetPath) throws IOException {
        InputStream in = context.getAssets().open(assetPath);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (n == 0) continue;
                if (out.size() + n > MAX_PROFILE_BYTES) {
                    throw new IOException("profile 过大");
                }
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        } finally {
            closeQuietly(in);
        }
    }

    private static int readLe16(byte[] b, int off) {
        return (b[off] & 0xff) | ((b[off + 1] & 0xff) << 8);
    }

    private static int readLe32(byte[] b, int off) {
        return (b[off] & 0xff)
                | ((b[off + 1] & 0xff) << 8)
                | ((b[off + 2] & 0xff) << 16)
                | ((b[off + 3] & 0xff) << 24);
    }

    private static boolean isCancelled(Cancel cancellation) {
        return cancellation != null && cancellation.isCancelled();
    }

    private static boolean isAlive(Process process) {
        if (process == null) return false;
        try {
            process.exitValue();
            return false;
        } catch (IllegalThreadStateException stillRunning) {
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static void terminate(Process process) {
        if (process == null) return;
        try {
            process.destroy();
        } catch (Exception ignored) {}
        long graceEnd = System.currentTimeMillis() + KILL_GRACE_MS;
        while (isAlive(process) && System.currentTimeMillis() < graceEnd) {
            try {
                Thread.sleep(POLL_MS);
            } catch (InterruptedException e) {
                break;
            }
        }
        if (!isAlive(process)) return;
        try {
            process.destroyForcibly();
        } catch (Exception ignored) {}
        long forceEnd = System.currentTimeMillis() + KILL_GRACE_MS;
        while (isAlive(process) && System.currentTimeMillis() < forceEnd) {
            try {
                Thread.sleep(POLL_MS);
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (Exception ignored) {}
    }

    private static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] b = md.digest(data == null ? new byte[0] : data);
            StringBuilder sb = new StringBuilder(b.length * 2);
            for (int i = 0; i < b.length; i++) sb.append(String.format("%02x", b[i] & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String sha256Hex(File file) {
        InputStream in = null;
        try {
            in = new FileInputStream(file);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            byte[] b = md.digest();
            StringBuilder sb = new StringBuilder(b.length * 2);
            for (int i = 0; i < b.length; i++) sb.append(String.format("%02x", b[i] & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return "";
        } finally {
            closeQuietly(in);
        }
    }

    private static String shortMessage(Throwable t) {
        if (t == null) return "未知错误";
        String message = t.getMessage();
        if (message == null || message.trim().length() == 0) {
            message = t.getClass().getSimpleName();
        }
        return message.length() > 240 ? message.substring(0, 240) + "…" : message;
    }

    private static Result result(boolean support, boolean invoked, int exitCode, LogSink sink,
                                 boolean timedOut, boolean cancelled, String error,
                                 String ksudPath, long startNanos) {
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        return new Result(support, invoked, exitCode, sink.snapshot(), timedOut, cancelled,
                error, ksudPath, elapsedMs);
    }

    /** 线程安全的有界日志缓冲；只保留末尾，避免 native 调试输出无限增长。 */
    private static final class LogSink {
        private final StringBuilder buffer = new StringBuilder();
        private final Listener listener;
        private boolean truncated;
        private boolean frozen;

        LogSink(Listener listener) {
            this.listener = listener;
        }

        void add(String line) {
            if (line == null) return;
            Listener target;
            synchronized (this) {
                if (frozen) return;
                target = listener;
                if (line.length() > MAX_LINE_CHARS) {
                    line = line.substring(0, MAX_LINE_CHARS) + "…";
                }
                int need = line.length() + 1;
                if (buffer.length() + need > MAX_LOG_CHARS) {
                    int drop = buffer.length() + need - MAX_LOG_CHARS;
                    if (drop >= buffer.length()) {
                        buffer.setLength(0);
                    } else {
                        buffer.delete(0, drop);
                    }
                    truncated = true;
                }
                buffer.append(line).append('\n');
            }
            if (target != null) {
                try {
                    target.onLog(line);
                } catch (Throwable ignored) {}
            }
        }

        synchronized String snapshot() {
            String text = buffer.toString();
            return truncated
                    ? "[…日志已截断，仅保留末尾 " + MAX_LOG_CHARS + " 字符…]\n" + text
                    : text;
        }

        synchronized void freeze() {
            frozen = true;
        }
    }

    /** 持续排空 native 合并后的 stdout/stderr；native 退出后最多再等 OUTPUT_DRAIN_MS。 */
    private static final class OutputReader extends Thread {
        private final BufferedReader reader;
        private final LogSink sink;
        private volatile boolean accepting = true;

        OutputReader(InputStream input, LogSink sink) {
            super("ghostroot-output");
            this.reader = new BufferedReader(
                    new InputStreamReader(input, StandardCharsets.UTF_8));
            this.sink = sink;
            setDaemon(true);
        }

        @Override
        public void run() {
            try {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (accepting) sink.add(line);
                }
            } catch (IOException ignored) {
            } finally {
                closeQuietly(reader);
            }
        }

        void stopAccepting() {
            accepting = false;
        }
    }
}
