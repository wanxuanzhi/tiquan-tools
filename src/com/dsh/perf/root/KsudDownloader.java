package com.dsh.perf.root;

import android.content.Context;
import android.system.Os;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 首次使用自建 Root 守护时下载官方 KernelSU v3.3.2 的独立 ksud 可执行文件。
 * 只访问官方 GitHub 域名（release 页面、api.github.com 元数据、release-assets CDN），
 * 固定大小/SHA-256 校验、GPL-3.0 来源提示；不自动执行下载文件。
 *
 * <p>有些网络能访问 api.github.com 却连不上 github.com；这时先用 Release Asset API
 * 取得官方资产地址并跟随官方 CDN 重定向，失败再回退 release 下载链接。两者都属于
 * GitHub 官方域，不引入第三方镜像，校验失败一律删除。</p>
 */
final class KsudDownloader {
    interface Progress {
        void onProgress(long got, long total, String message);
    }

    private static final int CONNECT_TIMEOUT_MS = 30000;
    private static final int READ_TIMEOUT_MS = 120000;
    private static final int MAX_REDIRECTS = 5;
    private static final int MAX_API_BYTES = 2 * 1024 * 1024;
    private static final String RELEASE_API =
            "https://api.github.com/repos/tiann/KernelSU/releases/tags/"
                    + RootBootstrap.KSUD_VERSION;

    private KsudDownloader() {}

    static File download(Context context, Progress cb) throws Exception {
        if (context == null) throw new IllegalArgumentException("缺少 Context");
        File dir = RootBootstrap.selfRootDir(context);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new Exception("无法创建 selfroot 目录");
        }
        try { Os.chmod(dir.getAbsolutePath(), 0700); } catch (Throwable ignored) {}
        File target = RootBootstrap.defaultKsudFile(context);
        File result = downloadTo(dir, target, cb);
        try { Os.chmod(result.getAbsolutePath(), 0755); } catch (Throwable ignored) {}
        return result;
    }

    /** 与 Android 无关的主体（主机测试可直接调用）：官方 API/直链、重定向、大小/SHA 校验。 */
    static File downloadTo(File dir, File target, Progress cb) throws Exception {
        if (dir == null || target == null) throw new IllegalArgumentException("缺少目录");
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new Exception("无法创建 selfroot 目录");
        }
        List<String> candidates = new ArrayList<String>();
        String apiAsset = resolveApiAssetUrl();
        if (apiAsset.length() > 0) candidates.add(apiAsset);
        candidates.add(RootBootstrap.KSUD_URL);

        Exception last = null;
        for (int i = 0; i < candidates.size(); i++) {
            File tmp = new File(dir, RootBootstrap.KSUD_ASSET + ".part-"
                    + System.currentTimeMillis() + "-" + i);
            try {
                downloadAndVerify(candidates.get(i), tmp, cb);
                File backup = null;
                if (target.exists()) {
                    backup = new File(dir, RootBootstrap.KSUD_ASSET + ".old-" + System.currentTimeMillis());
                    if (backup.exists()) backup.delete();
                    if (!target.renameTo(backup)) throw new Exception("无法备份旧 ksud");
                }
                if (!tmp.renameTo(target)) {
                    if (backup != null && backup.exists()) backup.renameTo(target);
                    throw new Exception("无法保存 ksud");
                }
                if (backup != null && backup.exists()) backup.delete();
                if (cb != null) cb.onProgress(RootBootstrap.KSUD_SIZE_BYTES,
                        RootBootstrap.KSUD_SIZE_BYTES, "官方 ksud 下载并校验完成（GPL-3.0）");
                return target;
            } catch (Exception e) {
                last = e;
            } finally {
                if (tmp.exists()) try { tmp.delete(); } catch (Throwable ignored) {}
            }
        }
        throw last == null ? new Exception("下载失败") : last;
    }

    /** 优先从官方 release API 找同名资产；任何一步不符都回退 release 下载链接。 */
    private static String resolveApiAssetUrl() {
        HttpURLConnection c = null;
        InputStream in = null;
        try {
            URL u = new URL(RELEASE_API);
            if (!isAllowedHost(u.toString())) return "";
            c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(CONNECT_TIMEOUT_MS);
            c.setReadTimeout(CONNECT_TIMEOUT_MS);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "DiaopinRoot/0.7 (Android)");
            c.setRequestProperty("Accept", "application/vnd.github+json");
            int code = c.getResponseCode();
            if (code != 200) return "";
            in = c.getInputStream();
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                body.write(buf, 0, n);
                if (body.size() > MAX_API_BYTES) return "";
            }
            JSONObject o = new JSONObject(new String(body.toByteArray(), "UTF-8"));
            JSONArray arr = o.optJSONArray("assets");
            if (arr == null) return "";
            for (int i = 0; i < arr.length(); i++) {
                JSONObject a = arr.optJSONObject(i);
                if (a == null) continue;
                if (!RootBootstrap.KSUD_ASSET.equals(a.optString("name", ""))) continue;
                String assetUrl = a.optString("url", "");
                if (assetUrl.length() > 0 && isAllowedHost(assetUrl)) return assetUrl;
            }
        } catch (Throwable ignored) {
            // 元数据请求失败时仍使用官方 release 下载链接
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
            if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
        }
        return "";
    }

    private static void downloadAndVerify(String startUrl, File tmp, Progress cb) throws Exception {
        String url = startUrl;
        HttpURLConnection conn = null;
        InputStream in = null;
        FileOutputStream out = null;
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        long got = 0L;
        try {
            for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
                if (!isAllowedHost(url)) throw new Exception("下载地址不是 GitHub 官方域名");
                URL u = new URL(url);
                HttpURLConnection c = (HttpURLConnection) u.openConnection();
                c.setConnectTimeout(CONNECT_TIMEOUT_MS);
                c.setReadTimeout(READ_TIMEOUT_MS);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("User-Agent", "DiaopinRoot/0.7 (Android)");
                c.setRequestProperty("Accept", "application/octet-stream");
                int code = c.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc == null || loc.length() == 0) throw new Exception("重定向缺少地址");
                    URL next = new URL(u, loc);
                    url = next.toString();
                    if (redirects == MAX_REDIRECTS) throw new Exception("重定向过多");
                    continue;
                }
                if (code != 200) {
                    c.disconnect();
                    throw new Exception("下载失败 HTTP " + code);
                }
                conn = c;
                in = new BufferedInputStream(c.getInputStream());
                out = new FileOutputStream(tmp);
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    got += n;
                    if (got > RootBootstrap.KSUD_SIZE_BYTES) {
                        throw new Exception("下载内容超过固定大小，已拒绝");
                    }
                    out.write(buf, 0, n);
                    md.update(buf, 0, n);
                    if (cb != null) cb.onProgress(got, RootBootstrap.KSUD_SIZE_BYTES, "下载官方 ksud…");
                }
                out.flush();
                try { out.getFD().sync(); } catch (Throwable ignored) {}
                break;
            }
            if (got != RootBootstrap.KSUD_SIZE_BYTES) {
                throw new Exception("文件大小不符：" + got + " / " + RootBootstrap.KSUD_SIZE_BYTES);
            }
            String sha = hex(md.digest());
            if (!RootBootstrap.KSUD_SHA256.equalsIgnoreCase(sha)) {
                throw new Exception("SHA-256 校验失败，已删除下载");
            }
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
            if (out != null) try { out.close(); } catch (Throwable ignored) {}
            if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) {}
        }
    }

    private static boolean isAllowedHost(String url) {
        try {
            URL u = new URL(url);
            if (!"https".equalsIgnoreCase(u.getProtocol())) return false;
            int port = u.getPort();
            if (port != -1 && port != 443) return false;
            String host = u.getHost();
            if (host == null) return false;
            host = host.toLowerCase(Locale.ROOT);
            return "github.com".equals(host)
                    || "api.github.com".equals(host)
                    || "objects.githubusercontent.com".equals(host)
                    || "release-assets.githubusercontent.com".equals(host)
                    || "github-releases.githubusercontent.com".equals(host);
        } catch (Exception e) {
            return false;
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (int i = 0; i < b.length; i++) sb.append(String.format("%02x", b[i] & 0xff));
        return sb.toString();
    }
}
