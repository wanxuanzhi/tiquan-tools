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
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setRequestProperty("User-Agent", "DiaopinRoot/0.1 (Android)");
            if (accept != null && accept.length() > 0) c.setRequestProperty("Accept", accept);
            if (bearer != null && bearer.length() > 0) c.setRequestProperty("Authorization", "Bearer " + bearer);
            if (jsonBody != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                byte[] data = jsonBody.getBytes(StandardCharsets.UTF_8);
                OutputStream os = c.getOutputStream();
                os.write(data);
                os.flush();
                os.close();
            }
            int code = c.getResponseCode();
            InputStream is = (code >= 200 && code < 400) ? c.getInputStream() : c.getErrorStream();
            String body = "";
            if (is != null) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) > 0) out.write(buf, 0, n);
                is.close();
                body = new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
            return new Resp(code, body, "");
        } catch (Exception e) {
            return new Resp(-1, "", e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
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
