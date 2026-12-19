package com.dsh.perf.root;

import java.net.URL;
import java.util.Locale;

/** 应用层网络白名单：只允许 HTTPS，或本机/模拟器回环的 HTTP。 */
final class UrlPolicy {
    private UrlPolicy() {}

    /** 用户填写的模型 Base URL：返回 null 表示允许，否则是中文错误。 */
    static String checkBase(String base) {
        return checkUrl(base, false);
    }

    /** 任意请求 URL（允许查询串，如 GitHub 搜索）：是否允许由 Net 发出。 */
    static boolean isAllowedEndpoint(String url) {
        return checkUrl(url, true) == null;
    }

    private static String checkUrl(String raw, boolean allowQuery) {
        if (raw == null || raw.trim().length() == 0) return "接口地址为空";
        String s = raw.trim();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isWhitespace(ch) || Character.isISOControl(ch)) {
                return "地址包含空白或控制字符";
            }
        }
        URL u;
        try {
            u = new URL(s);
        } catch (Exception e) {
            return "地址格式不正确";
        }
        String scheme = u.getProtocol() == null ? "" : u.getProtocol().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http")) {
            return "只支持 http/https 地址";
        }
        if (u.getUserInfo() != null) return "地址不能包含用户名或密码";
        String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        if (host.length() == 0) return "地址缺少主机名";
        int port = u.getPort();
        if (port != -1 && (port < 1 || port > 65535)) return "端口不合法";
        if (!allowQuery && (u.getQuery() != null || u.getRef() != null)) {
            return "接口地址不要包含查询参数或片段";
        }
        if (scheme.equals("https")) return null;

        // 明文 HTTP 仅放行本机回环 / Android 模拟器宿主。
        boolean loopback = host.equals("127.0.0.1") || host.equals("localhost")
                || host.equals("::1") || host.equals("10.0.2.2");
        if (!loopback) return "只允许 HTTPS；本机回环地址可用 http";
        return null;
    }
}
