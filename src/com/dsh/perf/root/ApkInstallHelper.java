package com.dsh.perf.root;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.provider.OpenableColumns;
import android.provider.Settings;

import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * APK 安装助手：把用户从文件选择器选到的 .apk / 微信 .apk.1 内容流式复制到应用私有
 * cache，再交给标准 PackageInstaller.Session；是否允许安装、最终确认都由系统界面完成。
 *
 * 本类不做静默安装，不写 PackageManager 白名单，也不依赖 FileProvider。
 *
 * 集成要点：
 *   - 在后台线程调用 {@link #installFromUri(Context, Uri)}（或直接用异步包装
 *     {@link #installFromUriAsync(Context, Uri, ResultCallback)}）；
 *   - 返回 {@link Result#CODE_NEED_PERMISSION} 时，用 result.settingsIntent 打开
 *     “安装未知应用”页，回来后再次调用 installFromUri（保留同一个 Uri）；
 *   - 用 registerListener/remove 或在页面 onResume 调用 getLastStatus 接收系统确认结果；
 *   - AndroidManifest 需要增加 {@code InstallResultReceiver}（exported=false）以及
 *     {@code REQUEST_INSTALL_PACKAGES} 权限。
 */
public final class ApkInstallHelper {
    public static final String APK_MIME = "application/vnd.android.package-archive";

    /** PackageInstaller 结果广播的 action；只由本应用的 PendingIntent 发出。 */
    public static final String ACTION_INSTALL_STATUS = "com.dsh.perf.root.action.APK_INSTALL_STATUS";

    /** 单个 APK 的大小上限（300 MiB）。 */
    public static final long MAX_APK_BYTES = 300L * 1024L * 1024L;

    public static final int CODE_STARTED = 0;
    public static final int CODE_NEED_PERMISSION = 1;
    public static final int CODE_ERROR = 2;

    /** 自定义状态：会话已提交/正在提交，等待 PackageInstaller 广播。 */
    public static final int STATUS_SUBMITTED = -2;
    /** 自定义状态：API 24-25 已打开 ACTION_VIEW 系统安装界面。 */
    public static final int STATUS_LEGACY_LAUNCHED = -3;

    /** 建议给 startActivityForResult 用的请求码；调用方也可以使用自己的请求码。 */
    public static final int REQUEST_INSTALL_PERMISSION = 0x4150;

    static final String MSG_NOT_APK = "只支持 .apk 或微信的 .apk.1 文件";
    static final String MSG_NEED_PERMISSION = "需要允许本应用安装未知应用，授权后请重新选择 APK 安装";
    static final String MSG_EMPTY = "所选文件为空，无法安装";
    static final String MSG_CONFIRM_MISSING = "系统要求确认安装，但未返回确认界面，请重新选择 APK 安装";
    static final String MSG_CONFIRM_FAILED = "无法打开系统安装确认界面，请回到应用重新选择 APK 安装";
    static final String MSG_LEGACY = "已打开系统安装界面，请按系统提示确认安装（结果以系统界面为准）";
    static final String MSG_SUBMITTED = "已提交给系统安装器，等待系统确认安装";
    static final String MSG_SUBMITTED_UI = "已提交给系统安装器，请在系统弹出的界面确认安装";
    static final String MSG_SESSION_PERMISSION = "系统拒绝提交安装会话：请确认已允许本应用安装未知应用，并检查清单中的 REQUEST_INSTALL_PACKAGES 权限";

    private static final String ACTION_UNKNOWN_APP_SOURCES = "android.settings.MANAGE_UNKNOWN_APP_SOURCES";
    private static final String EXTRA_LOCAL_TOKEN = "com.dsh.perf.root.extra.APK_INSTALL_TOKEN";
    private static final String LOCAL_TOKEN = UUID.randomUUID().toString();
    private static final String PREFS_NAME = "apk_install_state";
    private static final String KEY_STATUS = "status";
    private static final String KEY_MESSAGE = "message";
    private static final String KEY_SESSION = "session";
    private static final String KEY_TIME = "time";

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<Listener>();
    private static final Object LOCAL_RECEIVER_LOCK = new Object();
    private static Object sLocalReceiver;

    private ApkInstallHelper() {}

    /** 系统安装结果回调；除特别说明外，回调在主线程触发。 */
    public interface Listener {
        void onStatus(Status status);
    }

    /** installFromUriAsync 的结果回调（主线程）。 */
    public interface ResultCallback {
        void onResult(Result result);
    }

    /** installFromUri 的同步返回结果。 */
    public static final class Result {
        public final int code;
        public final String message;
        /** 仅 CODE_NEED_PERMISSION 时非空：本应用“安装未知应用”设置页 Intent。 */
        public final Intent settingsIntent;
        /** 已创建的 PackageInstaller 会话号；未创建或旧版 ACTION_VIEW 路径为 -1。 */
        public final int sessionId;

        private Result(int code, String message, Intent settingsIntent, int sessionId) {
            this.code = code;
            this.message = message == null ? "" : message;
            this.settingsIntent = settingsIntent;
            this.sessionId = sessionId;
        }

        static Result error(String message) {
            return new Result(CODE_ERROR, message, null, -1);
        }

        public boolean isStarted() {
            return code == CODE_STARTED;
        }

        public boolean isNeedPermission() {
            return code == CODE_NEED_PERMISSION;
        }

        public boolean isError() {
            return code == CODE_ERROR;
        }

        @Override
        public String toString() {
            return "Result{code=" + code + ", message=" + message + ", sessionId=" + sessionId + "}";
        }
    }

    /** 最近一次安装状态（会持久化到 SharedPreferences，供页面重建后显示）。 */
    public static final class Status {
        public final int code;
        public final String message;
        public final int sessionId;
        public final long timestamp;
        /** true 表示仍等待系统界面确认（或会话尚未回调终态）。 */
        public final boolean pendingUserAction;

        Status(int code, String message, int sessionId, long timestamp) {
            this.code = code;
            this.message = message == null ? "" : message;
            this.sessionId = sessionId;
            this.timestamp = timestamp;
            this.pendingUserAction = code == PackageInstaller.STATUS_PENDING_USER_ACTION
                    || code == STATUS_SUBMITTED || code == STATUS_LEGACY_LAUNCHED;
        }

        public boolean isSuccess() {
            return code == PackageInstaller.STATUS_SUCCESS;
        }

        public boolean isFailure() {
            return code > 0;
        }

        @Override
        public String toString() {
            return "Status{code=" + code + ", message=" + message + ", sessionId=" + sessionId + "}";
        }
    }

    // ---------------------------------------------------------------- 对外 API

    /**
     * 读取文件、做基本校验并创建标准安装会话；同步阻塞（可能复制 300 MB），
     * 请勿在主线程直接调用，建议使用 installFromUriAsync。
     *
     * 不自动启动系统确认界面之外的任何安装动作：系统确认由 PackageInstaller 界面完成。
     * API 26+ 若未允许“安装未知应用”，返回 CODE_NEED_PERMISSION 和 settingsIntent。
     * API 24-25 先尝试 ACTION_VIEW 系统安装界面，失败时回退到 PackageInstaller 会话。
     */
    public static Result installFromUri(Context context, Uri uri) {
        if (context == null) return Result.error("缺少 Context，无法读取安装文件");
        final Context app = appOf(context);
        if (uri == null) return Result.error("没有收到要安装的文件");
        try {
            // 若来源是 ACTION_OPEN_DOCUMENT 返回的 Uri，尽量保留读权限，方便授权后重试。
            takePersistableReadPermission(app, uri);
            if (Build.VERSION.SDK_INT >= 26 && !canRequestPackageInstalls(app)) {
                return new Result(CODE_NEED_PERMISSION, MSG_NEED_PERMISSION,
                        buildInstallPermissionIntent(app), -1);
            }
            String queried = queryDisplayName(app, uri);
            String last = safeDecode(uri.getLastPathSegment());
            String displayName = pickDisplayName(queried, last);
            String mime = queryMimeType(app, uri);
            if (!isSupportedApk(displayName, mime)) {
                String msg = MSG_NOT_APK;
                if (displayName != null && displayName.length() > 0) {
                    msg += "（当前文件：" + shorten(displayName, 40) + "）";
                }
                return fail(app, msg);
            }
            long declared = queryDeclaredSize(app, uri);
            if (declared > MAX_APK_BYTES) {
                return fail(app, sizeLimitMessage(MAX_APK_BYTES));
            }
            File dir = ensureCacheDir(app);
            if (dir == null) return fail(app, "无法创建安装缓存目录，请检查存储空间");
            cleanupOldCacheFiles(dir);
            String cacheName = cacheApkNameFor(displayName);
            File tmp = new File(dir, System.currentTimeMillis() + "-" + cacheName);
            int bump = 1;
            while (tmp.exists() && bump < 100) {
                tmp = new File(dir, System.currentTimeMillis() + "-" + bump + "-" + cacheName);
                bump++;
            }
            try {
                copyUriToFile(app, uri, tmp);
                if (Build.VERSION.SDK_INT < 26) {
                    Result legacy = tryLegacyInstall(app, uri);
                    if (legacy != null) return legacy;
                }
                return startSessionInstall(app, tmp);
            } finally {
                deleteQuietly(tmp);
            }
        } catch (Throwable t) {
            return fail(app, friendlyError(t));
        }
    }

    /**
     * 后台线程执行 installFromUri，并在主线程回调结果。文件较大时不会阻塞界面。
     */
    public static void installFromUriAsync(final Context context, final Uri uri, final ResultCallback callback) {
        try {
            Thread thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    final Result result = installFromUri(context, uri);
                    if (callback == null) return;
                    Runnable deliver = new Runnable() {
                        @Override
                        public void run() {
                            try {
                                callback.onResult(result);
                            } catch (Throwable ignored) {}
                        }
                    };
                    try {
                        Looper main = Looper.getMainLooper();
                        if (main != null && Looper.myLooper() != main) {
                            new Handler(main).post(deliver);
                        } else {
                            deliver.run();
                        }
                    } catch (Throwable t) {
                        deliver.run();
                    }
                }
            }, "dsh-apk-install");
            thread.setDaemon(true);
            thread.start();
        } catch (Throwable t) {
            if (callback != null) {
                try {
                    callback.onResult(Result.error(friendlyError(t)));
                } catch (Throwable ignored) {}
            }
        }
    }

    /** API 26+ 是否还需要用户去“安装未知应用”页授权；API 24-25 恒为 false。 */
    public static boolean needsInstallPermission(Context context) {
        if (context == null || Build.VERSION.SDK_INT < 26) return false;
        return !canRequestPackageInstalls(appOf(context));
    }

    /**
     * 返回 API 26+ “安装未知应用”设置页 Intent；找不到时依次回退本应用详情页、
     * 安全设置页。返回的 Intent 不带 NEW_TASK，Activity 可直接 startActivityForResult。
     * 若全部找不到返回 null。
     */
    public static Intent buildInstallPermissionIntent(Context context) {
        if (context == null) return null;
        Context app = appOf(context);
        PackageManager pm;
        try {
            pm = app.getPackageManager();
        } catch (Throwable t) {
            return null;
        }
        String pkgUri = "package:" + app.getPackageName();
        Intent direct = new Intent(ACTION_UNKNOWN_APP_SOURCES);
        direct.setData(Uri.parse(pkgUri));
        if (resolves(pm, direct)) return direct;
        Intent all = new Intent(ACTION_UNKNOWN_APP_SOURCES);
        if (resolves(pm, all)) return all;
        Intent details = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse(pkgUri));
        if (resolves(pm, details)) return details;
        Intent security = new Intent(Settings.ACTION_SECURITY_SETTINGS);
        if (resolves(pm, security)) return security;
        // 部分 ROM 上 resolveActivity 可能受包可见性影响；仍然返回直接 Intent，
        // 由调用方 startActivity 捕获异常，避免“明明能跳却返回 null”。
        return direct;
    }

    /** 对 ACTION_OPEN_DOCUMENT 的 content Uri 保留持久读权限；普通 URI 调用失败会被忽略。 */
    public static void takePersistableReadPermission(Context context, Uri uri) {
        if (context == null || uri == null) return;
        try {
            appOf(context).getContentResolver().takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Throwable ignored) {}
    }

    /**
     * API 24-25 兼容路径使用的系统安装 Intent：ACTION_VIEW + APK MIME，
     * 并携带临时读权限。不生成 file:// URI（targetSdk 28 会触发 FileUriExposedException），
     * 因此不会依赖 FileProvider；传入的应是文件选择器返回的 content:// Uri。
     */
    public static Intent createLegacyInstallIntent(Uri apkUri) {
        if (apkUri == null) return null;
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(apkUri, APK_MIME);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return intent;
    }

    /** 注册安装状态监听（建议在 onStart 注册、onStop 注销）。 */
    public static void registerListener(Listener listener) {
        if (listener != null) LISTENERS.addIfAbsent(listener);
    }

    public static void unregisterListener(Listener listener) {
        if (listener != null) LISTENERS.remove(listener);
    }

    /** 读取上次持久化的安装状态；没有记录时返回 null。 */
    public static Status getLastStatus(Context context) {
        if (context == null) return null;
        try {
            Context app = appOf(context);
            SharedPreferences sp = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            if (!sp.contains(KEY_STATUS)) return null;
            return new Status(sp.getInt(KEY_STATUS, PackageInstaller.STATUS_FAILURE),
                    sp.getString(KEY_MESSAGE, ""),
                    sp.getInt(KEY_SESSION, -1),
                    sp.getLong(KEY_TIME, 0L));
        } catch (Throwable t) {
            return null;
        }
    }

    public static void clearLastStatus(Context context) {
        if (context == null) return;
        try {
            appOf(context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().clear().apply();
        } catch (Throwable ignored) {}
    }

    /**
     * InstallResultReceiver.onReceive 调用的入口（也可由本地动态接收器调用）。
     * 只接受本应用 action；动态接收器路径还要求本进程随机 token。
     */
    public static void handleInstallStatus(Context context, Intent intent) {
        if (context == null || intent == null) return;
        Context app = appOf(context);
        if (!ACTION_INSTALL_STATUS.equals(intent.getAction())) return;

        String token = intent.getStringExtra(EXTRA_LOCAL_TOKEN);
        if (!LOCAL_TOKEN.equals(token)) return;

        int status = PackageInstaller.STATUS_FAILURE;
        String detail = null;
        int sessionId = -1;
        try {
            status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        } catch (Throwable ignored) {}
        try {
            detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        } catch (Throwable ignored) {}
        try {
            sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
        } catch (Throwable ignored) {}

        String message;
        Intent confirm = null;
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            try {
                Parcelable extra = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (extra instanceof Intent) confirm = (Intent) extra;
            } catch (Throwable ignored) {}
            if (confirm == null) {
                status = PackageInstaller.STATUS_FAILURE;
                message = MSG_CONFIRM_MISSING;
            } else if (!isTrustedInstallerIntent(confirm)) {
                status = PackageInstaller.STATUS_FAILURE;
                message = "安装确认界面来源异常，已拒绝启动";
                confirm = null;
            } else {
                message = "等待你在系统安装界面确认安装";
            }
        } else if (status == PackageInstaller.STATUS_SUCCESS) {
            message = "安装完成";
        } else {
            message = describeStatus(status, detail);
        }

        if (confirm != null) {
            try {
                Intent launch = new Intent(confirm);
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                app.startActivity(launch);
            } catch (Throwable t) {
                status = PackageInstaller.STATUS_FAILURE;
                message = MSG_CONFIRM_FAILED;
            }
        }

        deliver(app, new Status(status, message, sessionId, System.currentTimeMillis()));
    }

    private static boolean isTrustedInstallerIntent(Intent confirm) {
        if (confirm == null) return false;
        String pkg = confirm.getPackage();
        if ((pkg == null || pkg.length() == 0) && confirm.getComponent() != null) {
            pkg = confirm.getComponent().getPackageName();
        }
        if (pkg == null) return false;
        return "com.android.packageinstaller".equals(pkg)
                || "com.google.android.packageinstaller".equals(pkg)
                || "com.miui.packageinstaller".equals(pkg)
                || "com.xiaomi.packageinstaller".equals(pkg)
                || "com.android.permissioncontroller".equals(pkg)
                || "com.google.android.permissioncontroller".equals(pkg);
    }

    // ---------------------------------------------------------------- 纯逻辑（JVM 可直接测试）

    static boolean isSupportedApkName(String displayName) {
        String name = baseName(displayName);
        if (name == null || name.length() == 0) return false;
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".apk") || lower.endsWith(".apk.1");
    }

    /** 文件名后缀或 MIME 任一表明是 APK 即接受；MIME 只认标准 APK 类型。 */
    static boolean isSupportedApk(String displayName, String mimeType) {
        if (isSupportedApkName(displayName)) return true;
        return APK_MIME.equals(normalizeMime(mimeType));
    }

    static String normalizeMime(String mimeType) {
        if (mimeType == null) return null;
        String mime = mimeType.trim().toLowerCase(Locale.US);
        int semi = mime.indexOf(';');
        if (semi >= 0) mime = mime.substring(0, semi).trim();
        return mime;
    }

    /**
     * 优先取 providers 返回的显示名；不行再看 lastPathSegment；两者都不像 APK 时
     * 返回第一个非空名字，供错误提示使用。
     */
    static String pickDisplayName(String queried, String lastSegment) {
        String queriedBase = baseName(queried);
        String lastBase = baseName(lastSegment);
        if (isSupportedApkName(queriedBase)) return queriedBase;
        if (isSupportedApkName(lastBase)) return lastBase;
        if (queriedBase != null && queriedBase.length() > 0) return queriedBase;
        if (lastBase != null && lastBase.length() > 0) return lastBase;
        return null;
    }

    /**
     * 缓存临时文件的基础名：去掉路径，.apk / .apk.1 统一落盘为 .apk；
     * 其它名字也强制补 .apk。保留原始主体名（含中文），只替换少数危险字符并限制长度。
     */
    static String cacheApkNameFor(String displayName) {
        String base = baseName(displayName);
        if (base == null) base = "";
        String lower = base.toLowerCase(Locale.US);
        String stem;
        if (lower.endsWith(".apk.1")) {
            stem = base.substring(0, base.length() - 6);
        } else if (lower.endsWith(".apk")) {
            stem = base.substring(0, base.length() - 4);
        } else {
            stem = base;
        }
        return sanitizeStem(stem) + ".apk";
    }

    static long copyStreamLimited(InputStream in, OutputStream out, long maxBytes) throws IOException {
        if (in == null) throw new IOException("无法读取 APK 内容");
        if (out == null) throw new IOException("无法写入安装会话");
        long limit = maxBytes > 0L ? maxBytes : MAX_APK_BYTES;
        byte[] buf = new byte[32 * 1024];
        long total = 0L;
        int n;
        while ((n = in.read(buf)) != -1) {
            if (n == 0) continue;
            if (total + n > limit) throw new IOException(sizeLimitMessage(limit));
            out.write(buf, 0, n);
            total += n;
        }
        return total;
    }

    static String sizeLimitMessage(long maxBytes) {
        return "APK 超过大小上限（" + formatBytes(maxBytes) + "），已取消安装";
    }

    static String formatBytes(long bytes) {
        if (bytes > 0L && bytes % (1024L * 1024L) == 0L) {
            return (bytes / (1024L * 1024L)) + " MB";
        }
        if (bytes > 0L && bytes % 1024L == 0L) return (bytes / 1024L) + " KB";
        return bytes + " 字节";
    }

    static String describeStatus(int status, String detail) {
        if (status == PackageInstaller.STATUS_SUCCESS) return "安装完成";
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) return "等待你在系统安装界面确认安装";
        String base;
        switch (status) {
            case PackageInstaller.STATUS_FAILURE:
                base = "安装失败";
                break;
            case PackageInstaller.STATUS_FAILURE_BLOCKED:
                base = "安装被系统策略阻止";
                break;
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                base = "安装已取消";
                break;
            case PackageInstaller.STATUS_FAILURE_INVALID:
                base = "安装包无效或已损坏";
                break;
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
                base = "安装冲突（签名不一致或同包名已存在）";
                break;
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                base = "存储空间不足，无法安装";
                break;
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                base = "安装包与当前系统不兼容";
                break;
            case 8:
                base = "安装会话超时";
                break;
            default:
                base = "安装失败（状态码 " + status + "）";
                break;
        }
        String d = cleanDetail(detail);
        return d.length() == 0 ? base : base + "：" + d;
    }

    static String friendlyError(Throwable error) {
        if (error == null) return "未知错误，安装未开始";
        if (error instanceof SecurityException) {
            return "系统拒绝访问：没有权限完成安装（请确认已允许本应用安装未知应用）";
        }
        if (error instanceof FileNotFoundException) {
            return "无法打开所选文件（可能已被移动、删除或未授权读取）";
        }
        if (error instanceof IOException) {
            String m = error.getMessage();
            if (m != null && containsChinese(m)) return m;
            if (m != null && m.trim().length() > 0) return "读取或写入 APK 失败：" + cleanDetail(m);
            return "读取或写入 APK 失败，请检查存储空间后重试";
        }
        if (error instanceof IllegalArgumentException) {
            String m = error.getMessage();
            if (m != null && containsChinese(m)) return m;
            return "安装参数不被系统接受"
                    + (m != null && m.trim().length() > 0 ? "：" + cleanDetail(m) : "");
        }
        String simple = error.getClass().getSimpleName();
        if ("ActivityNotFoundException".equals(simple)) return "找不到可用的系统安装界面";
        String m = error.getMessage();
        return "安装请求失败"
                + (m != null && m.trim().length() > 0 ? "：" + cleanDetail(m) : "（" + simple + "）");
    }

    static String cleanDetail(String detail) {
        if (detail == null) return "";
        String s = detail.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
        s = s.trim();
        if (s.length() > 160) s = s.substring(0, 160) + "…";
        return s;
    }

    private static boolean containsChinese(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '\u4e00' && c <= '\u9fff') return true;
        }
        return false;
    }

    private static String shorten(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        if (t.length() <= max) return t;
        return t.substring(0, max) + "…";
    }

    private static String baseName(String name) {
        if (name == null) return null;
        String s = name.trim();
        int slash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (slash >= 0) s = s.substring(slash + 1);
        return s.trim();
    }

    private static String sanitizeStem(String raw) {
        if (raw == null) return "install";
        String s = raw.trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            boolean forbidden = cp <= 0x1f || cp == 0x7f || cp == '/' || cp == '\\'
                    || cp == ':' || cp == '*' || cp == '?' || cp == '"'
                    || cp == '<' || cp == '>' || cp == '|';
            if (forbidden) sb.append('_');
            else sb.appendCodePoint(cp);
        }
        s = sb.toString();
        while (s.startsWith(".") || s.startsWith(" ")) s = s.substring(1);
        while (s.endsWith(".") || s.endsWith(" ")) s = s.substring(0, s.length() - 1);
        while (s.contains("..")) s = s.replace("..", ".");
        if (s.length() == 0) return "install";
        if (s.codePointCount(0, s.length()) > 40) {
            s = s.substring(0, s.offsetByCodePoints(0, 40));
        }
        return s;
    }

    // ---------------------------------------------------------------- 内部 Android 实现

    private static Context appOf(Context context) {
        Context app = context.getApplicationContext();
        return app != null ? app : context;
    }

    private static boolean canRequestPackageInstalls(Context app) {
        try {
            Method method = PackageManager.class.getMethod("canRequestPackageInstalls");
            Object value = method.invoke(app.getPackageManager());
            return value instanceof Boolean && ((Boolean) value).booleanValue();
        } catch (Throwable t) {
            // 反射不可用时不阻断，让系统安装会话给出最终结果。
            return true;
        }
    }

    private static boolean resolves(PackageManager pm, Intent intent) {
        try {
            return intent.resolveActivity(pm) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String queryDisplayName(Context app, Uri uri) {
        Cursor cursor = null;
        try {
            cursor = app.getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) return cursor.getString(index);
            }
        } catch (Throwable ignored) {
        } finally {
            closeQuietly(cursor);
        }
        return null;
    }

    private static long queryDeclaredSize(Context app, Uri uri) {
        Cursor cursor = null;
        try {
            cursor = app.getContentResolver().query(uri,
                    new String[]{OpenableColumns.SIZE}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (index >= 0 && !cursor.isNull(index)) return cursor.getLong(index);
            }
        } catch (Throwable ignored) {
        } finally {
            closeQuietly(cursor);
        }
        return -1L;
    }

    private static String queryMimeType(Context app, Uri uri) {
        try {
            return app.getContentResolver().getType(uri);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String safeDecode(String value) {
        if (value == null) return null;
        try {
            return Uri.decode(value);
        } catch (Throwable t) {
            return value;
        }
    }

    private static File ensureCacheDir(Context app) {
        try {
            File base = app.getCacheDir();
            if (base == null) return null;
            File dir = new File(base, "apk-install");
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) return null;
            return dir;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void cleanupOldCacheFiles(File dir) {
        try {
            File[] files = dir.listFiles();
            if (files == null) return;
            long cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L;
            for (File file : files) {
                if (file != null && file.isFile() && file.lastModified() < cutoff
                        && file.getName().toLowerCase(Locale.US).endsWith(".apk")) {
                    deleteQuietly(file);
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void copyUriToFile(Context app, Uri uri, File tmp) throws IOException {
        InputStream in = null;
        FileOutputStream out = null;
        boolean ok = false;
        try {
            in = app.getContentResolver().openInputStream(uri);
            if (in == null) throw new IOException("无法打开所选文件的内容流");
            out = new FileOutputStream(tmp);
            long total = copyStreamLimited(in, out, MAX_APK_BYTES);
            out.flush();
            if (total <= 0L) throw new IOException(MSG_EMPTY);
            ok = true;
        } finally {
            closeQuietly(in);
            closeQuietly(out);
            if (!ok) deleteQuietly(tmp);
        }
    }

    private static Result tryLegacyInstall(Context app, Uri uri) {
        Intent intent = createLegacyInstallIntent(uri);
        if (intent == null) return null;
        try {
            if (intent.resolveActivity(app.getPackageManager()) == null) return null;
        } catch (Throwable t) {
            return null;
        }
        try {
            // file:// 在 targetSdk 28 上会触发 FileUriExposedException；这里捕获后回退会话，
            // 绝不让旧系统/旧文件管理器路径把应用带崩。
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(intent);
        } catch (Throwable t) {
            return null;
        }
        try {
            deliver(app, new Status(STATUS_LEGACY_LAUNCHED, MSG_LEGACY, -1, System.currentTimeMillis()));
        } catch (Throwable ignored) {}
        return new Result(CODE_STARTED, MSG_LEGACY, null, -1);
    }

    private static Result startSessionInstall(Context app, File apkFile) {
        PackageInstaller installer = null;
        PackageInstaller.Session session = null;
        int sessionId = -1;
        boolean committed = false;
        try {
            long size = apkFile.length();
            if (size <= 0L) return sessionFailure(app, -1, "临时 APK 为空，无法安装");
            if (size > MAX_APK_BYTES) return sessionFailure(app, -1, sizeLimitMessage(MAX_APK_BYTES));
            installer = app.getPackageManager().getPackageInstaller();
            if (installer == null) return sessionFailure(app, -1, "系统没有提供安装会话服务，无法安装");
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setSize(size);
            sessionId = installer.createSession(params);
            session = installer.openSession(sessionId);
            if (session == null) {
                try {
                    installer.abandonSession(sessionId);
                } catch (Throwable ignored) {}
                return sessionFailure(app, sessionId, "无法打开系统安装会话");
            }
            InputStream in = null;
            OutputStream out = null;
            try {
                out = session.openWrite("base.apk", 0L, size);
                if (out == null) throw new IOException("无法打开安装会话写入通道");
                in = new FileInputStream(apkFile);
                long copied = copyStreamLimited(in, out, MAX_APK_BYTES);
                if (copied != size) throw new IOException("APK 写入安装会话不完整，请重试");
                out.flush();
                session.fsync(out);
            } finally {
                closeQuietly(in);
                closeQuietly(out);
            }
            PendingIntent pending = createStatusPendingIntent(app, sessionId);
            if (pending == null) throw new IOException("无法创建系统安装结果回调");
            deliver(app, new Status(STATUS_SUBMITTED, MSG_SUBMITTED, sessionId,
                    System.currentTimeMillis()));
            session.commit(pending.getIntentSender());
            committed = true;
            return new Result(CODE_STARTED, MSG_SUBMITTED_UI, null, sessionId);
        } catch (Throwable e) {
            if (!committed) {
                String msg = e instanceof SecurityException ? MSG_SESSION_PERMISSION : friendlyError(e);
                if (session != null) {
                    try {
                        session.abandon();
                    } catch (Throwable ignored) {}
                }
                if (installer != null && sessionId >= 0) {
                    try {
                        installer.abandonSession(sessionId);
                    } catch (Throwable ignored) {}
                }
                return sessionFailure(app, sessionId, msg);
            }
            return new Result(CODE_STARTED, MSG_SUBMITTED_UI, null, sessionId);
        } finally {
            if (session != null) {
                try {
                    session.close();
                } catch (Throwable ignored) {}
            }
        }
    }

    private static PendingIntent createStatusPendingIntent(Context app, int sessionId) {
        Intent intent = new Intent(ACTION_INSTALL_STATUS);
        intent.setPackage(app.getPackageName());
        if (hasManifestReceiver(app)) {
            intent.setClass(app, InstallResultReceiver.class);
        } else {
            // manifest 未声明接收器时，退化为进程内动态接收器（进程被杀后收不到终态，
            // 因此发布清单里仍必须声明 InstallResultReceiver）。
            ensureLocalReceiver(app);
        }
        intent.putExtra(EXTRA_LOCAL_TOKEN, LOCAL_TOKEN);
        intent.putExtra(PackageInstaller.EXTRA_SESSION_ID, sessionId);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        int mutable = mutableFlag();
        if (mutable != 0) flags |= mutable;
        return PendingIntent.getBroadcast(app, sessionId, intent, flags);
    }

    private static boolean hasManifestReceiver(Context app) {
        try {
            ActivityInfo info = app.getPackageManager().getReceiverInfo(
                    new ComponentName(app, InstallResultReceiver.class), 0);
            return info != null && info.enabled;
        } catch (Throwable t) {
            return false;
        }
    }

    private static int mutableFlag() {
        if (Build.VERSION.SDK_INT < 31) return 0;
        try {
            return PendingIntent.class.getField("FLAG_MUTABLE").getInt(null);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static void ensureLocalReceiver(Context app) {
        synchronized (LOCAL_RECEIVER_LOCK) {
            if (sLocalReceiver != null) return;
            try {
                BroadcastReceiver receiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context context, Intent intent) {
                        handleInstallStatus(context, intent);
                    }
                };
                app.registerReceiver(receiver, new IntentFilter(ACTION_INSTALL_STATUS));
                sLocalReceiver = receiver;
            } catch (Throwable ignored) {}
        }
    }

    private static Result fail(Context app, String message) {
        // 同步失败由 Result 返回给调用页面；这里只保存状态，不重复触发异步监听弹提示。
        try {
            saveStatus(app, new Status(PackageInstaller.STATUS_FAILURE, message, -1,
                    System.currentTimeMillis()));
        } catch (Throwable ignored) {}
        return Result.error(message);
    }

    private static Result sessionFailure(Context app, int sessionId, String message) {
        // 会话提交前的失败同样由 Result 返回；覆盖此前的“提交中”状态但不触发监听。
        try {
            saveStatus(app, new Status(PackageInstaller.STATUS_FAILURE, message, sessionId,
                    System.currentTimeMillis()));
        } catch (Throwable ignored) {}
        return Result.error(message);
    }

    private static void deliver(Context app, final Status status) {
        saveStatus(app, status);
        if (LISTENERS.isEmpty()) return;
        Runnable run = new Runnable() {
            @Override
            public void run() {
                for (Listener listener : LISTENERS) {
                    try {
                        listener.onStatus(status);
                    } catch (Throwable ignored) {}
                }
            }
        };
        try {
            Looper main = Looper.getMainLooper();
            if (main == null || Looper.myLooper() == main) {
                run.run();
            } else {
                new Handler(main).post(run);
            }
        } catch (Throwable t) {
            try {
                run.run();
            } catch (Throwable ignored) {}
        }
    }

    private static void saveStatus(Context app, Status status) {
        try {
            SharedPreferences sp = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            sp.edit()
                    .putInt(KEY_STATUS, status.code)
                    .putString(KEY_MESSAGE, status.message)
                    .putInt(KEY_SESSION, status.sessionId)
                    .putLong(KEY_TIME, status.timestamp)
                    .apply();
        } catch (Throwable ignored) {}
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (Throwable ignored) {}
    }

    private static void deleteQuietly(File file) {
        if (file == null) return;
        try {
            file.delete();
        } catch (Throwable ignored) {}
    }
}
