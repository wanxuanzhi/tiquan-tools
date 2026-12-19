package com.dsh.perf.root;

/**
 * Shizuku UserService 与 app 之间的 root-script 结果帧。只传 String 的 AIDL 无法同时表达
 * 退出码、超时和输出；旧实现只在退出码 0 时返回输出，失败时真实错误会被丢弃。帧格式包含
 * 退出码、超时标志、按字符长度校验的正文，调用方再也不能把“安装失败”误判成成功。
 * 纯 Java，供 ShellService、ShizukuBridge 与主机测试共用。
 */
final class RootScriptFrame {
    static final String HEAD = "__DSH_ROOT_V2__\n";

    static final class Decoded {
        final int code;
        final boolean timedOut;
        final String out;

        Decoded(int code, boolean timedOut, String out) {
            this.code = code;
            this.timedOut = timedOut;
            this.out = out == null ? "" : out;
        }
    }

    private RootScriptFrame() {}

    static String encode(int code, boolean timedOut, String out) {
        String body = out == null ? "" : out;
        return HEAD + "RC=" + code + "\n"
                + "TIMEOUT=" + (timedOut ? "1" : "0") + "\n"
                + "LEN=" + body.length() + "\n\n" + body;
    }

    /** 不是合法帧返回 null（旧版 service 的裸输出由调用方按普通成功处理）。 */
    static Decoded parse(String framed) {
        if (framed == null || !framed.startsWith(HEAD)) return null;
        int pos = HEAD.length();
        int end = framed.indexOf("\n\n", pos);
        if (end < 0) return null;
        String[] lines = framed.substring(pos, end).split("\n", -1);
        if (lines.length != 3) return null;
        int code;
        boolean timedOut;
        int len;
        try {
            if (!lines[0].startsWith("RC=")) return null;
            if (!lines[1].startsWith("TIMEOUT=")) return null;
            if (!lines[2].startsWith("LEN=")) return null;
            code = Integer.parseInt(lines[0].substring(3).trim());
            timedOut = "1".equals(lines[1].substring(8).trim());
            len = Integer.parseInt(lines[2].substring(4).trim());
        } catch (Throwable e) {
            return null;
        }
        String body = framed.substring(end + 2);
        if (len < 0 || len > body.length()) {
            // 被截断/异常的帧也不当成成功；它不是超时，交由调用方显示“结果不确定”。
            return new Decoded(-1, false, body);
        }
        return new Decoded(code, timedOut, body.substring(0, len));
    }
}
