package com.dsh.perf.root;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** 极简 HTTP：GitHub 仓库搜索与 OpenAI 兼容模型接口都用它。 */
final class Net {
    private static final int MAX_BODY = 2 * 1024 * 1024;

    static final class Resp {
        final int code;
        final String body;
        final String error;

        Resp(int code, String body, String error) {
            this.code = code;
            this.body = body == null ? "" : body;
            this.error = error == null ? "" : error;
        }

        boolean ok() {
            return code >= 200 && code < 300;
        }
    }

    private Net() {}

    static Resp request(String method, String url, String jsonBody, String bearer, String accept, int timeoutMs) {
        if (url == null || !UrlPolicy.isAllowedEndpoint(url)) {
            return new Resp(-1, "", "不允许的地址：仅允许 HTTPS 或本机回环 HTTP");
        }
        HttpURLConnection c = null;
        InputStream is = null;
        OutputStream os = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", "DiaopinRoot/0.2 (Android)");
            if (accept != null && accept.length() > 0) c.setRequestProperty("Accept", accept);
            if (bearer != null && bearer.length() > 0) c.setRequestProperty("Authorization", "Bearer " + bearer);
            if (jsonBody != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                byte[] data = jsonBody.getBytes(StandardCharsets.UTF_8);
                os = c.getOutputStream();
                os.write(data);
                os.flush();
            }
            int code = c.getResponseCode();
            String body = "";
            if (code >= 300 && code < 400) {
                // 不自动跟随重定向，避免被转到非白名单地址。
                return new Resp(code, "", "接口返回了重定向（不自动跟随）");
            }
            is = (code >= 200 && code < 400) ? c.getInputStream() : c.getErrorStream();
            if (is != null) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                int total = 0;
                while ((n = is.read(buf)) > 0) {
                    if (total < MAX_BODY) {
                        int room = MAX_BODY - total;
                        out.write(buf, 0, Math.min(n, room));
                        total += Math.min(n, room);
                    }
                }
                body = new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
            return new Resp(code, body, "");
        } catch (Exception e) {
            return new Resp(-1, "", e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            if (os != null) try { os.close(); } catch (Exception ignored) {}
            if (is != null) try { is.close(); } catch (Exception ignored) {}
            if (c != null) c.disconnect();
        }
    }

    static String urlEncode(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }
}
