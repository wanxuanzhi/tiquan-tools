package com.dsh.perf.root;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * APK 安装助手的纯 JVM 逻辑测试：文件名/扩展名识别、缓存名、300 MB 上限、
 * 流式复制限额、状态/错误文案。不启动 Android 运行时，不安装 APK，不碰设备。
 */
public final class ApkInstallHelperTest {
    private static int checks = 0;

    public static void main(String[] args) throws Exception {
        testExtensions();
        testDisplayName();
        testCacheName();
        testSizeAndStreamCopy();
        testStatusText();
        testErrorText();
        System.out.println("OK " + checks + " checks");
    }

    private static void testExtensions() {
        check(ApkInstallHelper.isSupportedApkName("app.apk"), "普通 .apk");
        check(ApkInstallHelper.isSupportedApkName("app.APK"), ".apk 忽略大小写");
        check(ApkInstallHelper.isSupportedApkName("wechat.apk.1"), "微信 .apk.1");
        check(ApkInstallHelper.isSupportedApkName("微信下载.apk.1"), "中文 .apk.1");
        check(ApkInstallHelper.isSupportedApkName("  app.apk.1  "), "两侧空白");
        check(!ApkInstallHelper.isSupportedApkName("app.apk.1.zip"), "双扩展名不是 APK");
        check(!ApkInstallHelper.isSupportedApkName("app.apk2"), "相似扩展名");
        check(!ApkInstallHelper.isSupportedApkName("app.apk.2"), "只接受 .apk / .apk.1");
        check(!ApkInstallHelper.isSupportedApkName("app.zip"), "zip 不是 APK");
        check(!ApkInstallHelper.isSupportedApkName("app"), "无扩展名");
        check(!ApkInstallHelper.isSupportedApkName(""), "空名字");
        check(!ApkInstallHelper.isSupportedApkName(null), "null 名字");

        check(ApkInstallHelper.isSupportedApk(null, ApkInstallHelper.APK_MIME), "MIME 识别 APK");
        check(ApkInstallHelper.isSupportedApk("123456", ApkInstallHelper.APK_MIME),
                "没有显示名时 MIME 识别 APK");
        check(ApkInstallHelper.isSupportedApk(null,
                        "Application/VND.Android.Package-Archive; charset=binary"),
                "MIME 大小写和参数");
        check(ApkInstallHelper.isSupportedApk("app.apk", "application/octet-stream"),
                "扩展名优先于泛 MIME");
        check(!ApkInstallHelper.isSupportedApk("app.zip", "application/zip"),
                "zip MIME 不会当成 APK");
        check(!ApkInstallHelper.isSupportedApk(null, null), "名字与 MIME 都缺失");
    }

    private static void testDisplayName() {
        eq("photo.apk.1", ApkInstallHelper.pickDisplayName("12345", "photo.apk.1"),
                "查询名不是 APK 时用路径名");
        eq("app.apk", ApkInstallHelper.pickDisplayName("/sdcard/Download/app.apk", "x.zip"),
                "查询名带路径时取末段");
        eq("x.apk", ApkInstallHelper.pickDisplayName(null, " x.apk "), "lastPathSegment 去空白");
        eq("plain", ApkInstallHelper.pickDisplayName("plain", "plain2"),
                "都不像 APK 时保留首个名字供报错");
        eq(null, ApkInstallHelper.pickDisplayName(null, null), "完全没名字");
    }

    private static void testCacheName() {
        eq("photo.apk", ApkInstallHelper.cacheApkNameFor("photo.apk.1"), ".apk.1 落盘为 .apk");
        eq("photo.apk", ApkInstallHelper.cacheApkNameFor("photo.APK"), "扩展名规范化");
        eq("photo.apk", ApkInstallHelper.cacheApkNameFor("photo.APK.1"), "大写 .APK.1");
        eq("photo.apk", ApkInstallHelper.cacheApkNameFor("/sdcard/Download/photo.apk.1"),
                "去掉目录路径");
        eq("photo.zip.apk", ApkInstallHelper.cacheApkNameFor("photo.zip"), "非 APK 也强制 .apk");
        eq("photo.apk", ApkInstallHelper.cacheApkNameFor("photo"), "补 .apk");
        eq("微信下载.apk", ApkInstallHelper.cacheApkNameFor("微信下载.apk.1"), "保留中文主体名");
        eq("a_b_c_d.apk", ApkInstallHelper.cacheApkNameFor("a:b*c?d.apk.1"), "危险字符替换");
        eq("a.b.apk", ApkInstallHelper.cacheApkNameFor("a..b.apk"), "折叠连续点");
        eq("passwd.apk", ApkInstallHelper.cacheApkNameFor("../../etc/passwd"), "路径穿越只取末段");
        eq("install.apk", ApkInstallHelper.cacheApkNameFor(".."), "只有点");
        eq("install.apk", ApkInstallHelper.cacheApkNameFor(""), "空名字");
        eq("install.apk", ApkInstallHelper.cacheApkNameFor(null), "null 名字");
        eq("install.apk", ApkInstallHelper.cacheApkNameFor(".apk"), "只有扩展名");

        String longName = repeat("很", 200) + ".apk.1";
        String cached = ApkInstallHelper.cacheApkNameFor(longName);
        check(cached.endsWith(".apk"), "长名字仍以 .apk 结尾");
        check(!cached.contains(".apk.1"), "长名字不保留 .apk.1 尾巴");
        check(cached.codePointCount(0, cached.length()) <= 44, "长名字截断");
        check(!cached.contains("/") && !cached.contains("\\") && !cached.contains(".."),
                "缓存名无路径成分");
    }

    private static void testSizeAndStreamCopy() throws Exception {
        eq("314572800", String.valueOf(ApkInstallHelper.MAX_APK_BYTES), "上限为 300 MiB");
        eq("APK 超过大小上限（300 MB），已取消安装",
                ApkInstallHelper.sizeLimitMessage(ApkInstallHelper.MAX_APK_BYTES),
                "300 MB 文案");
        eq("APK 超过大小上限（2 MB），已取消安装",
                ApkInstallHelper.sizeLimitMessage(2L * 1024L * 1024L), "MB 文案");
        eq("APK 超过大小上限（1 KB），已取消安装",
                ApkInstallHelper.sizeLimitMessage(1024L), "KB 文案");
        eq("APK 超过大小上限（10 字节），已取消安装",
                ApkInstallHelper.sizeLimitMessage(10L), "字节文案");

        byte[] data = "hello.apk".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long copied = ApkInstallHelper.copyStreamLimited(
                new ByteArrayInputStream(data), out, 16L);
        eq("9", String.valueOf(copied), "复制字节数");
        eq("hello.apk", new String(out.toByteArray(), StandardCharsets.UTF_8), "复制内容一致");

        ByteArrayOutputStream exactOut = new ByteArrayOutputStream();
        long exact = ApkInstallHelper.copyStreamLimited(
                new ByteArrayInputStream(new byte[10]), exactOut, 10L);
        eq("10", String.valueOf(exact), "恰好达到上限应允许");
        eq("10", String.valueOf(exactOut.size()), "恰好达到上限的输出字节数");

        ByteArrayOutputStream overOut = new ByteArrayOutputStream();
        try {
            ApkInstallHelper.copyStreamLimited(new ByteArrayInputStream(new byte[11]), overOut, 10L);
            fail("超过上限应抛 IOException");
        } catch (IOException e) {
            check(e.getMessage() != null && e.getMessage().contains("超过大小上限"),
                    "超限错误文案");
            check(e.getMessage().contains("10 字节"), "超限错误包含上限");
        }
        check(overOut.size() <= 10, "超限时不写出超过限额的数据");

        ByteArrayOutputStream chunkOut = new ByteArrayOutputStream();
        InputStream oneByteAtATime = new ByteArrayInputStream(new byte[10]) {
            @Override
            public synchronized int read(byte[] b, int off, int len) {
                return super.read(b, off, Math.min(len, 1));
            }
        };
        try {
            ApkInstallHelper.copyStreamLimited(oneByteAtATime, chunkOut, 9L);
            fail("逐字节读取超过上限也应抛 IOException");
        } catch (IOException e) {
            check(e.getMessage().contains("9 字节"), "逐字节超限文案");
        }
        eq("9", String.valueOf(chunkOut.size()), "逐字节超限只写限额内数据");

        ByteArrayOutputStream emptyOut = new ByteArrayOutputStream();
        long empty = ApkInstallHelper.copyStreamLimited(
                new ByteArrayInputStream(new byte[0]), emptyOut, 10L);
        eq("0", String.valueOf(empty), "空流返回 0");
    }

    private static void testStatusText() {
        eq("安装完成", ApkInstallHelper.describeStatus(0, null), "成功状态");
        check(ApkInstallHelper.describeStatus(-1, null).contains("确认"), "等待用户确认状态");
        eq("安装失败：bad", ApkInstallHelper.describeStatus(1, "bad"), "普通失败带系统说明");
        eq("安装被系统策略阻止", ApkInstallHelper.describeStatus(2, null), "被阻止");
        eq("安装已取消", ApkInstallHelper.describeStatus(3, null), "已取消");
        eq("安装包无效或已损坏", ApkInstallHelper.describeStatus(4, null), "安装包无效");
        check(ApkInstallHelper.describeStatus(5, null).contains("安装冲突"), "安装冲突");
        check(ApkInstallHelper.describeStatus(6, null).contains("存储空间"), "存储空间");
        check(ApkInstallHelper.describeStatus(7, null).contains("不兼容"), "不兼容");
        check(ApkInstallHelper.describeStatus(8, null).contains("超时"), "超时");
        eq("安装失败（状态码 99）", ApkInstallHelper.describeStatus(99, null), "未知状态码");
        eq("安装包无效或已损坏：bad line", ApkInstallHelper.describeStatus(4, "bad\nline"),
                "系统说明里的换行整理成空格");
        check(ApkInstallHelper.describeStatus(1, repeat("x", 500)).length() <= 170,
                "系统说明长度受限");
        check(ApkInstallHelper.describeStatus(1, repeat("x", 500)).endsWith("…"),
                "超长系统说明有省略号");
    }

    private static void testErrorText() {
        check(ApkInstallHelper.friendlyError(new SecurityException("no")).contains("权限"),
                "SecurityException 中文文案");
        check(ApkInstallHelper.friendlyError(new FileNotFoundException("x"))
                        .contains("无法打开所选文件"),
                "FileNotFoundException 中文文案");
        eq(ApkInstallHelper.sizeLimitMessage(ApkInstallHelper.MAX_APK_BYTES),
                ApkInstallHelper.friendlyError(new IOException(
                        ApkInstallHelper.sizeLimitMessage(ApkInstallHelper.MAX_APK_BYTES))),
                "超限 IOException 文案原样保留");
        eq("所选文件为空，无法安装",
                ApkInstallHelper.friendlyError(new IOException("所选文件为空，无法安装")),
                "中文 IOException 文案原样保留");
        check(ApkInstallHelper.friendlyError(new IOException("disk full"))
                        .contains("读取或写入 APK 失败"),
                "英文 IOException 加中文前缀");
        check(ApkInstallHelper.friendlyError(new IOException())
                        .contains("读取或写入 APK 失败"),
                "无消息 IOException 中文兜底");
        check(ApkInstallHelper.friendlyError(new IllegalArgumentException("bad arg"))
                        .contains("安装参数"),
                "IllegalArgumentException 中文文案");
        check(ApkInstallHelper.friendlyError(new RuntimeException("boom"))
                        .contains("安装请求失败"),
                "未知 RuntimeException 中文文案");
        check(ApkInstallHelper.friendlyError(null).contains("未知"),
                "null 异常中文兜底");
    }

    private static String repeat(String s, int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) sb.append(s);
        return sb.toString();
    }

    private static void check(boolean condition, String name) {
        checks++;
        if (!condition) throw new AssertionError("FAIL: " + name);
    }

    private static void eq(String expected, String actual, String name) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("FAIL: " + name
                    + " expected=<" + expected + "> actual=<" + actual + ">");
        }
    }

    private static void fail(String message) {
        checks++;
        throw new AssertionError("FAIL: " + message);
    }
}
