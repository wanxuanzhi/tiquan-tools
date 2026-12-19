package com.dsh.perf.root;

import org.json.JSONObject;

import java.net.URL;
import java.util.Locale;

/**
 * 只读解析模块 updateJson（ZAMR / Module-Updater 风格的更新检查）。不下载 zipUrl、不安装、
 * 不轮询；调用方只在用户点击后请求一个小 JSON，并把结果展示给用户。纯 Java，主机测试覆盖。
 */
final class ModuleUpdateCheck {
    static final int MAX_FETCH_BYTES = 256 * 1024;

    static final class Info {
        final boolean ok;
        final boolean comparable;
        final boolean hasUpdate;
        final String currentVersion, currentCode, remoteVersion, remoteCode;
        final String sourceHost, zipHost, zipUrl, changelog, error;
        final boolean comparisonWasVersionCode;

        Info(boolean ok, boolean comparable, boolean hasUpdate,
             String currentVersion, String currentCode, String remoteVersion, String remoteCode,
             String sourceHost, String zipHost, String zipUrl, String changelog, String error,
             boolean comparisonWasVersionCode) {
            this.ok = ok;
            this.comparable = comparable;
            this.hasUpdate = hasUpdate;
            this.currentVersion = currentVersion == null ? "" : currentVersion;
            this.currentCode = currentCode == null ? "" : currentCode;
            this.remoteVersion = remoteVersion == null ? "" : remoteVersion;
            this.remoteCode = remoteCode == null ? "" : remoteCode;
            this.sourceHost = sourceHost == null ? "" : sourceHost;
            this.zipHost = zipHost == null ? "" : zipHost;
            this.zipUrl = zipUrl == null ? "" : zipUrl;
            this.changelog = changelog == null ? "" : changelog;
            this.error = error == null ? "" : error;
            this.comparisonWasVersionCode = comparisonWasVersionCode;
        }
    }

    private ModuleUpdateCheck() {}

    static Info check(String json, String sourceUrl, String currentVersion, String currentCode) {
        String sv = currentVersion == null ? "" : currentVersion.trim();
        String sc = currentCode == null ? "" : currentCode.trim();
        try {
            JSONObject o = new JSONObject(json == null ? "" : json);
            String rv = o.optString("version", "").trim();
            String rc = valueString(o.opt("versionCode")).trim();
            String zipUrl = o.optString("zipUrl", "").trim();
            String changelog = o.optString("changelog", "").trim();
            if (changelog.length() > 500) changelog = changelog.substring(0, 500) + "…";
            changelog = changelog.replace("\r", "");
            if (rv.length() == 0 && rc.length() == 0) {
                return new Info(false, false, false, sv, sc, rv, rc,
                        hostOf(sourceUrl), hostOf(zipUrl), zipUrl, changelog,
                        "远端 JSON 缺少 version/versionCode", false);
            }
            long curN = parseLong(sc), remN = parseLong(rc);
            if (curN >= 0 && remN >= 0) {
                return new Info(true, true, remN > curN, sv, sc, rv, rc,
                        hostOf(sourceUrl), hostOf(zipUrl), zipUrl, changelog,
                        "", true);
            }
            if (sv.length() > 0 && rv.length() > 0) {
                boolean same = sv.equalsIgnoreCase(rv);
                return new Info(true, same, false, sv, sc, rv, rc,
                        hostOf(sourceUrl), hostOf(zipUrl), zipUrl, changelog,
                        same ? "" : "version 字符串不同，但无法可靠判断新旧", false);
            }
            return new Info(true, false, false, sv, sc, rv, rc,
                    hostOf(sourceUrl), hostOf(zipUrl), zipUrl, changelog,
                    "无法比较（远端或本地缺少可用的版本字段）", false);
        } catch (Throwable e) {
            return new Info(false, false, false, sv, sc, "", "", hostOf(sourceUrl), "", "", "",
                    "updateJson 无法解析：" + e.getClass().getSimpleName(), false);
        }
    }

    static String hostOf(String url) {
        if (url == null || url.length() == 0) return "";
        try {
            String host = new URL(url).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (Throwable e) {
            return "";
        }
    }

    private static String valueString(Object o) {
        if (o == null || o == JSONObject.NULL) return "";
        return String.valueOf(o);
    }

    private static long parseLong(String s) {
        if (s == null) return -1L;
        String t = s.trim();
        if (t.length() == 0 || t.length() > 18) return -1L;
        try {
            long v = Long.parseLong(t);
            return v >= 0 ? v : -1L;
        } catch (Throwable e) {
            return -1L;
        }
    }
}
