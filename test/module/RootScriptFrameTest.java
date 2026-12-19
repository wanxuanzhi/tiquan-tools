package com.dsh.perf.root;

/** 纯 JVM：Shizuku root 脚本结果帧的编码/解析与截断保护。 */
public class RootScriptFrameTest {
    private static void check(boolean v, String m) { if (!v) throw new AssertionError(m); }

    public static void main(String[] a) {
        String out = "line1\nline2\t中文";
        String f = RootScriptFrame.encode(7, true, out);
        RootScriptFrame.Decoded d = RootScriptFrame.parse(f);
        check(d != null && d.code == 7 && d.timedOut, "header code/timeout");
        check(out.equals(d.out), "body roundtrip");
        check(RootScriptFrame.parse("plain") == null, "legacy raw is not framed");
        check(RootScriptFrame.parse("__DSH_ROOT_V2__\ngarbage") == null, "garbage");
        RootScriptFrame.Decoded trunc = RootScriptFrame.parse(
                rootFrameTruncated());
        check(trunc != null && trunc.code == -1 && !trunc.timedOut, "truncated = unknown, not timeout");
        String zero = RootScriptFrame.encode(0, false, "");
        RootScriptFrame.Decoded z = RootScriptFrame.parse(zero);
        check(z != null && z.code == 0 && !z.timedOut && z.out.length() == 0, "empty success");
        System.out.println("RootScriptFrameTest OK (roundtrip, failure, truncation)");
    }

    private static String rootFrameTruncated() {
        String full = RootScriptFrame.encode(0, false, "abcdef");
        return full.substring(0, full.length() - 3);
    }
}
