package com.dsh.perf.root;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 工具箱：已安装应用清单与应用详情/启动入口。
 *
 * <p>不需要声明任何权限。minSdk 24 / targetSdk 28 下，PackageManager.getInstalledPackages
 * 可列出全部应用；targetSdk 28 不会触发 Android 11 的包可见性限制。所有 PackageManager
 * 调用都 catch Throwable，单个应用失败只记录到 skipped，不影响其他条目；不读取 APK 文件。</p>
 */
final class AppInventory {
    /** 全部应用。 */
    static final int FILTER_ALL = 0;
    /** 仅用户安装（不含预装系统应用，含已升级的系统应用）。 */
    static final int FILTER_USER = 1;
    /** 仅系统应用（含预装及被升级过的预装应用）。 */
    static final int FILTER_SYSTEM = 2;

    private static final int MAX_SKIPPED = 80;

    private AppInventory() {}

    /** 单个应用的信息。字段只读；排序按 label 不区分大小写，再按包名。 */
    public static final class AppInfo implements Comparable<AppInfo> {
        public final String label;
        public final String packageName;
        public final String versionName;
        public final long versionCode;
        public final boolean system;
        public final boolean enabled;
        /** 首次安装时间（毫秒）；未知/不可用时为 0。 */
        public final long firstInstallTime;
        /** 可显示的首次安装时间；未知时为空串。 */
        public final String firstInstallTimeText;

        public AppInfo(String label, String packageName, String versionName, long versionCode,
                       boolean system, boolean enabled, long firstInstallTime) {
            String pkg = packageName == null ? "" : packageName;
            String lbl = label == null ? "" : label.trim();
            if (lbl.length() == 0) lbl = pkg;
            this.label = lbl;
            this.packageName = pkg;
            this.versionName = versionName == null ? "" : versionName.trim();
            this.versionCode = versionCode;
            this.system = system;
            this.enabled = enabled;
            this.firstInstallTime = firstInstallTime > 0 ? firstInstallTime : 0L;
            this.firstInstallTimeText = formatTime(this.firstInstallTime);
        }

        boolean matchesFilter(int filter) {
            if (filter == FILTER_USER) return !system;
            if (filter == FILTER_SYSTEM) return system;
            return true;
        }

        /** 例如 "1.2.3 (45)"；版本名缺失时回退到 versionCode。 */
        public String versionText() {
            if (versionName.length() > 0) {
                return versionCode > 0 ? versionName + " (" + versionCode + ")" : versionName;
            }
            return versionCode > 0 ? "版本 " + versionCode : "版本未知";
        }

        public int compareTo(AppInfo other) {
            if (other == null) return -1;
            String a = label == null ? "" : label;
            String b = other.label == null ? "" : other.label;
            int c = a.compareToIgnoreCase(b);
            if (c != 0) return c;
            c = a.compareTo(b);
            if (c != 0) return c;
            String pa = packageName == null ? "" : packageName;
            String pb = other.packageName == null ? "" : other.packageName;
            return pa.compareTo(pb);
        }

        @Override
        public String toString() {
            return label + " (" + packageName + ")";
        }

        private static String formatTime(long millis) {
            if (millis <= 0) return "";
            try {
                return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(millis));
            } catch (Throwable t) {
                return "";
            }
        }
    }

    /** 带跳过记录与整体错误信息的清单结果。 */
    public static final class Listing {
        public final List<AppInfo> apps;
        /** 单个应用读取失败时的记录（最多 MAX_SKIPPED 条）。 */
        public final List<String> skipped;
        /** 读取整个清单失败时的可读错误；成功为 null。 */
        public final String error;
        public final boolean ok;

        Listing(List<AppInfo> apps, List<String> skipped, String error) {
            this.apps = apps;
            this.skipped = skipped;
            this.error = error;
            this.ok = error == null;
        }
    }

    /** 列出全部已安装应用，按应用名排序；失败时返回空清单，不抛异常。 */
    static List<AppInfo> list(Context context) {
        return list(context, FILTER_ALL);
    }

    /** 按 FILTER_ALL / FILTER_USER / FILTER_SYSTEM 过滤；失败时返回空清单，不抛异常。 */
    static List<AppInfo> list(Context context, int filter) {
        return listDetailed(context, filter).apps;
    }

    static Listing listDetailed(Context context) {
        return listDetailed(context, FILTER_ALL);
    }

    /**
     * 同 list，但保留整体错误与单应用跳过记录。上层想显示“哪些应用没读到”时用这个。
     */
    static Listing listDetailed(Context context, int filter) {
        List<AppInfo> apps = new ArrayList<AppInfo>();
        List<String> skipped = new ArrayList<String>();
        String error = null;
        try {
            if (context == null) {
                error = "缺少 Context";
            } else {
                PackageManager pm = context.getPackageManager();
                if (pm == null) {
                    error = "无法获取 PackageManager";
                } else {
                    List<PackageInfo> packages = pm.getInstalledPackages(0);
                    if (packages == null) {
                        error = "无法读取已安装应用（PackageManager 返回空）";
                    } else {
                        for (PackageInfo pi : packages) {
                            if (pi == null) continue;
                            String pkg = "";
                            try {
                                pkg = pi.packageName == null ? "" : pi.packageName;
                                AppInfo info = toAppInfo(pm, pi);
                                if (info != null && info.matchesFilter(filter)) apps.add(info);
                            } catch (Throwable t) {
                                if (skipped.size() < MAX_SKIPPED) {
                                    skipped.add((pkg.length() == 0 ? "(未知包名)" : pkg)
                                            + ": " + reason(t));
                                }
                            }
                        }
                        Collections.sort(apps);
                    }
                }
            }
        } catch (Throwable t) {
            error = "读取已安装应用失败: " + reason(t);
        }
        return new Listing(apps, skipped, error);
    }

    private static AppInfo toAppInfo(PackageManager pm, PackageInfo pi) throws Exception {
        String pkg = pi.packageName;
        if (pkg == null || pkg.length() == 0) throw new IllegalStateException("包名为空");
        ApplicationInfo ai = pi.applicationInfo;
        if (ai == null) ai = pm.getApplicationInfo(pkg, 0);
        if (ai == null) throw new IllegalStateException("缺少 ApplicationInfo");
        String label = null;
        try {
            CharSequence cs = ai.loadLabel(pm);
            if (cs != null) label = cs.toString();
        } catch (Throwable ignored) {
            // 单个应用的 label 读不到时用包名兜底，不丢弃整个应用。
        }
        if (label == null || label.trim().length() == 0) label = pkg;
        int flags = ai.flags;
        boolean system = (flags & ApplicationInfo.FLAG_SYSTEM) != 0
                || (flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
        return new AppInfo(label, pkg, pi.versionName, pi.versionCode, system, ai.enabled,
                pi.firstInstallTime);
    }

    /**
     * 构造“应用详情”Intent（Settings.ACTION_APPLICATION_DETAILS_SETTINGS）。
     * 包名无效、应用不存在/不可见、缺少 Context 或构造失败时返回 null。
     */
    static Intent detailsIntent(Context context, String packageName) {
        try {
            String pkg = validPackage(packageName);
            if (pkg == null || context == null) return null;
            PackageManager pm = context.getPackageManager();
            if (pm == null) return null;
            pm.getPackageInfo(pkg, 0);
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.fromParts("package", pkg, null));
            if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            return intent;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 构造启动应用的 Intent（getLaunchIntentForPackage）。
     * 包名无效、没有可启动入口、应用不可见或失败时返回 null。
     */
    static Intent launchIntent(Context context, String packageName) {
        try {
            String pkg = validPackage(packageName);
            if (pkg == null || context == null) return null;
            PackageManager pm = context.getPackageManager();
            if (pm == null) return null;
            Intent intent = pm.getLaunchIntentForPackage(pkg);
            if (intent == null) return null;
            if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            return intent;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 启动失败时给上层显示的可读原因；能启动/构造成功时返回 null。
     * 与 launchIntent 一样不抛异常。
     */
    static String launchFailureReason(Context context, String packageName) {
        try {
            String pkg = validPackage(packageName);
            if (pkg == null) return "包名无效";
            if (context == null) return "缺少 Context";
            PackageManager pm = context.getPackageManager();
            if (pm == null) return "无法获取 PackageManager";
            try {
                pm.getPackageInfo(pkg, 0);
            } catch (PackageManager.NameNotFoundException e) {
                return "应用未安装或当前不可见";
            } catch (Throwable t) {
                return "无法查询应用: " + reason(t);
            }
            Intent intent = pm.getLaunchIntentForPackage(pkg);
            if (intent == null) return "该应用没有可启动的入口（可能已停用或不含 Launcher Activity）";
            return null;
        } catch (Throwable t) {
            return "无法查询启动入口: " + reason(t);
        }
    }

    private static String validPackage(String packageName) {
        if (packageName == null) return null;
        String pkg = packageName.trim();
        if (pkg.length() == 0 || pkg.length() > 255) return null;
        for (int i = 0; i < pkg.length(); i++) {
            char c = pkg.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c)) return null;
            if (c == '/' || c == '\\' || c == ':') return null;
        }
        return pkg;
    }

    private static String reason(Throwable t) {
        if (t == null) return "未知错误";
        String msg = t.getMessage();
        String s = t.getClass().getSimpleName()
                + (msg == null || msg.length() == 0 ? "" : ": " + msg);
        if (s.length() > 200) s = s.substring(0, 200);
        return s;
    }
}
