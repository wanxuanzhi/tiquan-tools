package com.dsh.perf.root;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.Build;

import com.dsh.perf.root.GhostRoot.KernelProfile;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * GhostRoot 多内核 profile 的纯 JVM 测试：不联网、不启动 native、不触碰 Android 运行时。
 * 通过 test/root/stubs 下的最小 android.* 桩模拟 AssetManager / Build。
 *
 * 覆盖：82 个 profile 的索引列、文件名、SHA-256、头部 release、精确匹配；索引自身固定
 * 哈希；未知内核拒绝；损坏/篡改 profile 拒绝；索引损坏/缺失拒绝与旧版兜底；当前
 * Xiaomi 14 内核、SDK/ABI 门槛。
 */
public class GhostRootProfilesTest {
    private static final String XIAOMI14 = "6.1.138-android14-11-g0c3d559bcd85-ab14529422";
    private static int passed = 0;
    private static int failed = 0;
    private static File projectRoot;

    public static void main(String[] args) throws Exception {
        projectRoot = new File(args.length > 0 ? args[0] : ".").getAbsoluteFile();
        String oldOs = System.getProperty("os.version");
        try {
            testIndexAndAllProfiles();
            testExactMatchingAndUnknownKernel();
            testCorruptionRejected();
            testXiaomi14StillSupported();
            testContextUnknownKernelAndGates();
            testTamperedAssetRootRejected();
            testLegacyFallback();
        } finally {
            if (oldOs != null) System.setProperty("os.version", oldOs);
            else System.clearProperty("os.version");
        }
        System.out.println("passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testIndexAndAllProfiles() throws Exception {
        byte[] indexBytes = readFile(new File(assetsRoot(), GhostRoot.PROFILE_INDEX_ASSET));
        String indexText = new String(indexBytes, StandardCharsets.UTF_8);
        List<KernelProfile> entries = GhostRoot.parseProfileIndex(indexText);

        check(GhostRoot.PROFILE_INDEX_SHA256.equals(sha256(indexBytes)), "index pinned sha256");
        equal(82, entries.size(), "index has 82 profiles");
        check(sha256(indexBytes).length() == 64, "index hash well formed");

        Set<String> releases = new HashSet<String>();
        Set<String> assets = new HashSet<String>();
        int totalBytes = 0;
        int mismatches = 0;
        for (KernelProfile entry : entries) {
            releases.add(entry.release);
            assets.add(entry.assetName);
            if (!entry.release.equals(entry.assetName.substring(0, entry.assetName.length() - 4))) {
                mismatches++;
                fail("asset name/release mismatch: " + entry.assetName + " vs " + entry.release);
            }
            File asset = new File(assetsRoot(), entry.assetPath);
            if (!asset.isFile()) {
                mismatches++;
                fail("missing asset: " + entry.assetPath);
                continue;
            }
            byte[] bytes = readFile(asset);
            totalBytes += bytes.length;
            if (!entry.sha256.equals(sha256(bytes))) {
                mismatches++;
                fail("sha mismatch: " + entry.release);
            }
            String header = GhostRoot.releaseFromProfile(bytes);
            if (!entry.release.equals(header)) {
                mismatches++;
                fail("header release mismatch: " + entry.release + " header=" + header);
            }
            String bad = GhostRoot.verifyProfile(entry, bytes);
            if (bad != null) {
                mismatches++;
                fail("verifyProfile rejected " + entry.release + ": " + bad);
            }
            if (GhostRoot.findProfile(entries, entry.release) != entry) {
                mismatches++;
                fail("findProfile mismatch: " + entry.release);
            }
        }
        equal(82, releases.size(), "82 unique releases");
        equal(82, assets.size(), "82 unique asset names");
        equal(154848, totalBytes, "total profile bytes");
        equal(0, mismatches, "all 82 profiles verified");

        // 当前 Xiaomi 14 的旧版 profile.bin 与索引项一致。
        KernelProfile xiaomi = GhostRoot.findProfile(entries, XIAOMI14);
        check(xiaomi != null, "xiaomi14 in index");
        equal(GhostRoot.PROFILE_RELEASE, XIAOMI14, "legacy constant is xiaomi14");
        byte[] legacy = readFile(new File(assetsRoot(), GhostRoot.PROFILE_ASSET));
        equal(sha256(legacy), GhostRoot.PROFILE_SHA256, "legacy profile sha");
        equal(sha256(legacy), sha256(readFile(new File(assetsRoot(), xiaomi.assetPath))),
                "legacy profile equals index asset");
        equal(154848, profileFilesOnDisk(), "asset files on disk byte total");

        // 通过 Context/AssetManager 真实读取路径，确认 82 个 release 都能命中。
        Build.VERSION.SDK_INT = 33;
        Build.SUPPORTED_ABIS = new String[]{"arm64-v8a"};
        Context context = contextFor(assetsRoot());
        String oldOs = System.getProperty("os.version");
        try {
            int resolved = 0;
            for (KernelProfile entry : entries) {
                System.setProperty("os.version", entry.release);
                KernelProfile current = GhostRoot.profileForCurrent(context);
                if (current != null && entry.release.equals(current.release)
                        && entry.assetName.equals(current.assetName)) {
                    resolved++;
                } else {
                    fail("context did not resolve " + entry.release);
                }
            }
            equal(82, resolved, "context resolves all 82 releases");
        } finally {
            System.setProperty("os.version", oldOs);
        }
    }

    private static void testExactMatchingAndUnknownKernel() throws Exception {
        List<KernelProfile> entries = readIndex();
        byte[] xiaomiBytes = readProfile(XIAOMI14);
        KernelProfile xiaomi = GhostRoot.findProfile(entries, XIAOMI14);
        String[] arm64 = new String[]{"arm64-v8a"};

        String unknown = "6.9.999-android99-0-gdeadbeef";
        check(GhostRoot.findProfile(entries, unknown) == null, "unknown kernel not found");
        check(GhostRoot.findProfile(entries, "6.1.138-android14-11") == null,
                "no prefix matching");
        check(GhostRoot.findProfile(entries, XIAOMI14 + "-extra") == null,
                "no suffix matching");
        check(GhostRoot.findProfile(entries, "") == null, "empty release not found");

        String reason = GhostRoot.supportReason(33, arm64, unknown, entries, null);
        check(reason != null && reason.contains("内核不匹配"), "unknown kernel reason");
        check(GhostRoot.supportReason(33, arm64, XIAOMI14, entries, xiaomiBytes) == null,
                "xiaomi pure support ok");
        check(GhostRoot.supportReason(30, arm64, XIAOMI14, entries, xiaomiBytes)
                .contains("Android 12"), "old sdk rejected");
        check(GhostRoot.supportReason(33, new String[]{"x86_64"}, XIAOMI14, entries, xiaomiBytes)
                .contains("arm64"), "non-arm64 rejected");
        check(GhostRoot.supportReason(33, new String[]{"x86_64", "arm64-v8a"}, XIAOMI14,
                entries, xiaomiBytes).contains("arm64"), "arm64 must be primary abi");
        check(GhostRoot.supportReason(33, arm64, "", entries, xiaomiBytes)
                .contains("无法读取当前内核版本"), "empty release rejected");
        check(GhostRoot.supportReason(33, arm64, XIAOMI14, entries, null) != null,
                "missing profile bytes rejected");
        check(xiaomi != null, "xiaomi entry present");
    }

    private static void testCorruptionRejected() throws Exception {
        List<KernelProfile> entries = readIndex();
        KernelProfile xiaomi = GhostRoot.findProfile(entries, XIAOMI14);
        byte[] valid = readProfile(XIAOMI14);

        byte[] flipped = valid.clone();
        flipped[flipped.length - 1] ^= 0x01;
        String bad = GhostRoot.verifyProfile(xiaomi, flipped);
        check(bad != null && bad.contains("校验失败"), "flipped byte rejected");
        check(GhostRoot.supportReason(33, new String[]{"arm64-v8a"}, XIAOMI14, entries, flipped)
                .contains("校验失败"), "pure support rejects flipped profile");

        KernelProfile wrongSha = new KernelProfile(xiaomi.release, xiaomi.assetName,
                xiaomi.assetPath, "0000000000000000000000000000000000000000000000000000000000000000");
        check(GhostRoot.verifyProfile(wrongSha, valid) != null, "wrong expected sha rejected");

        KernelProfile wrongRelease = new KernelProfile("9.9.9-not-the-header", xiaomi.assetName,
                xiaomi.assetPath, xiaomi.sha256);
        bad = GhostRoot.verifyProfile(wrongRelease, valid);
        check(bad != null && bad.contains("头部 release"), "header release mismatch rejected");

        byte[] badMagic = valid.clone();
        badMagic[0] ^= 0x01;
        KernelProfile badMagicEntry = new KernelProfile(xiaomi.release, xiaomi.assetName,
                xiaomi.assetPath, sha256(badMagic));
        bad = GhostRoot.verifyProfile(badMagicEntry, badMagic);
        check(bad != null && bad.contains("格式无效"), "bad GLK1 header rejected");

        byte[] truncated = new byte[8];
        check(GhostRoot.verifyProfile(xiaomi, truncated) != null, "truncated profile rejected");
        check(GhostRoot.verifyProfile(null, valid) != null, "null entry rejected");

        // 索引解析必须拒绝缺列、非法路径、非法哈希、重复 release 和空索引。
        expectIndexRejected("only-one-column", "missing columns");
        expectIndexRejected(XIAOMI14 + "\t../escape.bin\t" + sha256(valid), "path traversal asset");
        expectIndexRejected(XIAOMI14 + "\tfoo/bar.bin\t" + sha256(valid), "slash asset");
        expectIndexRejected(XIAOMI14 + "\tnot-bin.txt\t" + sha256(valid), "non-bin asset");
        expectIndexRejected(XIAOMI14 + "\t" + XIAOMI14 + ".bin\tzz", "bad sha");
        expectIndexRejected(XIAOMI14 + "\t" + XIAOMI14 + ".bin\t" + sha256(valid) + "\n"
                + XIAOMI14 + "\t" + XIAOMI14 + ".bin\t" + sha256(valid), "duplicate release");
        expectIndexRejected("# only comments\n\n", "empty index");
        expectIndexRejected(null, "null index");
    }

    private static void testXiaomi14StillSupported() throws Exception {
        Build.VERSION.SDK_INT = 33;
        Build.SUPPORTED_ABIS = new String[]{"arm64-v8a"};
        System.setProperty("os.version", XIAOMI14);
        Context context = contextFor(assetsRoot());

        check(GhostRoot.supports(context), "xiaomi14 supports(context)");
        check(GhostRoot.supportReason(context) == null, "xiaomi14 supportReason null");
        KernelProfile profile = GhostRoot.profileForCurrent(context);
        check(profile != null && XIAOMI14.equals(profile.release), "xiaomi14 profileForCurrent");
        check(profile != null && (XIAOMI14 + ".bin").equals(profile.assetName),
                "xiaomi14 asset");
        equal(XIAOMI14, GhostRoot.currentProfileRelease(context), "xiaomi14 currentProfileRelease");
    }

    private static void testContextUnknownKernelAndGates() throws Exception {
        Build.VERSION.SDK_INT = 33;
        Build.SUPPORTED_ABIS = new String[]{"arm64-v8a"};
        Context context = contextFor(assetsRoot());

        System.setProperty("os.version", "6.9.999-android99-0-gdeadbeef");
        check(!GhostRoot.supports(context), "unknown kernel supports false");
        String reason = GhostRoot.supportReason(context);
        check(reason != null && reason.contains("内核不匹配"), "unknown kernel reason");
        check(GhostRoot.profileForCurrent(context) == null, "unknown kernel profile null");
        check(GhostRoot.currentProfileRelease(context) == null, "unknown kernel release null");

        System.setProperty("os.version", XIAOMI14);
        Build.VERSION.SDK_INT = 30;
        check(!GhostRoot.supports(context), "sdk 30 supports false");
        check(GhostRoot.supportReason(context).contains("Android 12"), "sdk 30 reason");
        Build.VERSION.SDK_INT = 33;
        Build.SUPPORTED_ABIS = new String[]{"x86_64"};
        check(!GhostRoot.supports(context), "x86 supports false");
        check(GhostRoot.supportReason(context).contains("arm64"), "x86 reason");
        check(GhostRoot.profileForCurrent(context) != null,
                "profileForCurrent only answers kernel match");
        Build.SUPPORTED_ABIS = new String[]{"arm64-v8a"};
    }

    private static void testTamperedAssetRootRejected() throws Exception {
        File temp = createTempDir();
        try {
            File assets = new File(temp, "assets");
            File profiles = new File(assets, "ghostroot/profiles");
            File index = new File(profiles, "index.tsv");
            File profile = new File(profiles, XIAOMI14 + ".bin");
            mkdirs(profiles);
            Files.copy(new File(assetsRoot(), GhostRoot.PROFILE_INDEX_ASSET).toPath(),
                    index.toPath());
            Files.copy(new File(assetsRoot(), "ghostroot/profiles/" + XIAOMI14 + ".bin").toPath(),
                    profile.toPath());
            Build.VERSION.SDK_INT = 33;
            Build.SUPPORTED_ABIS = new String[]{"arm64-v8a"};
            System.setProperty("os.version", XIAOMI14);
            Context context = contextFor(assets);

            check(GhostRoot.supports(context), "temp copy supports");

            byte[] bytes = readFile(profile);
            bytes[bytes.length - 1] ^= 0x01;
            writeFile(profile, bytes);
            check(!GhostRoot.supports(context), "tampered profile supports false");
            check(GhostRoot.supportReason(context).contains("校验失败"),
                    "tampered profile reason");
            check(GhostRoot.profileForCurrent(context) == null,
                    "tampered profileForCurrent null");

            Files.copy(new File(assetsRoot(), "ghostroot/profiles/" + XIAOMI14 + ".bin").toPath(),
                    profile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            check(GhostRoot.supports(context), "restored profile supports");

            Files.delete(profile.toPath());
            check(!GhostRoot.supports(context), "missing profile supports false");
            check(GhostRoot.supportReason(context).contains("资产不可用"),
                    "missing profile reason");

            Files.copy(new File(assetsRoot(), "ghostroot/profiles/" + XIAOMI14 + ".bin").toPath(),
                    profile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            byte[] indexBytes = readFile(index);
            String indexText = new String(indexBytes, StandardCharsets.UTF_8)
                    .replaceFirst("(?m)^[^#].*$", "tampered\tline");
            writeFile(index, indexText.getBytes(StandardCharsets.UTF_8));
            check(!GhostRoot.supports(context), "tampered index supports false");
            String reason = GhostRoot.supportReason(context);
            check(reason != null && reason.contains("索引校验失败"),
                    "tampered index reason: " + reason);
            check(GhostRoot.profileForCurrent(context) == null,
                    "tampered index profileForCurrent null");
        } finally {
            deleteTree(temp);
        }
    }

    private static void testLegacyFallback() throws Exception {
        File temp = createTempDir();
        try {
            File assets = new File(temp, "assets");
            File ghostroot = new File(assets, "ghostroot");
            mkdirs(ghostroot);
            File legacy = new File(ghostroot, "profile.bin");
            Files.copy(new File(assetsRoot(), GhostRoot.PROFILE_ASSET).toPath(), legacy.toPath());
            Build.VERSION.SDK_INT = 33;
            Build.SUPPORTED_ABIS = new String[]{"arm64-v8a"};
            Context context = contextFor(assets);

            System.setProperty("os.version", XIAOMI14);
            check(GhostRoot.supports(context), "legacy fallback xiaomi14 supports");
            KernelProfile profile = GhostRoot.profileForCurrent(context);
            check(profile != null && XIAOMI14.equals(profile.release)
                    && "profile.bin".equals(profile.assetName), "legacy fallback profile entry");

            System.setProperty("os.version", "6.1.138-android14-11-g151cf2b6bfbe-ab13719792");
            check(!GhostRoot.supports(context), "legacy fallback other kernel rejected");
            check(GhostRoot.supportReason(context).contains("内核不匹配"),
                    "legacy fallback other kernel reason");

            System.setProperty("os.version", XIAOMI14);
            byte[] bytes = readFile(legacy);
            bytes[bytes.length - 1] ^= 0x01;
            writeFile(legacy, bytes);
            check(!GhostRoot.supports(context), "legacy fallback tampered rejected");
            check(GhostRoot.supportReason(context).contains("校验失败"),
                    "legacy fallback tampered reason");
        } finally {
            deleteTree(temp);
        }
    }

    // ---------- helpers ----------

    private static File assetsRoot() {
        return new File(projectRoot, "assets");
    }

    private static List<KernelProfile> readIndex() throws Exception {
        return GhostRoot.parseProfileIndex(new String(
                readFile(new File(assetsRoot(), GhostRoot.PROFILE_INDEX_ASSET)),
                StandardCharsets.UTF_8));
    }

    private static byte[] readProfile(String release) throws Exception {
        return readFile(new File(assetsRoot(), "ghostroot/profiles/" + release + ".bin"));
    }

    private static int profileFilesOnDisk() throws Exception {
        File dir = new File(assetsRoot(), "ghostroot/profiles");
        File[] files = dir.listFiles();
        int total = 0;
        int count = 0;
        if (files != null) {
            for (File f : files) {
                if (f.isFile() && f.getName().endsWith(".bin")) {
                    total += readFile(f).length;
                    count++;
                }
            }
        }
        equal(82, count, "82 .bin files on disk");
        return total;
    }

    private static Context contextFor(final File assetsDir) {
        return new Context() {
            private final AssetManager assets = new AssetManager() {
                @Override
                public InputStream open(String fileName) throws IOException {
                    File file = new File(assetsDir, fileName);
                    if (!file.isFile()) throw new FileNotFoundException(fileName);
                    return new FileInputStream(file);
                }
            };

            @Override
            public AssetManager getAssets() {
                return assets;
            }
        };
    }

    private static void expectIndexRejected(String text, String name) {
        try {
            GhostRoot.parseProfileIndex(text);
            fail("index should be rejected: " + name);
        } catch (IllegalArgumentException expected) {
            pass("index rejected: " + name);
        }
    }

    private static byte[] readFile(File file) throws IOException {
        InputStream in = new FileInputStream(file);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    private static void writeFile(File file, byte[] bytes) throws IOException {
        FileOutputStream out = new FileOutputStream(file);
        try {
            out.write(bytes);
        } finally {
            out.close();
        }
    }

    private static String sha256(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(data);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    private static File createTempDir() throws IOException {
        File dir = File.createTempFile("ghostroot-test-", "");
        if (!dir.delete() || !dir.mkdir()) throw new IOException("cannot create temp dir");
        return dir;
    }

    private static void mkdirs(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("mkdirs failed: " + dir);
    }

    private static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) deleteTree(child);
        }
        file.delete();
    }

    private static void check(boolean condition, String name) {
        if (condition) pass(name);
        else fail(name);
    }

    private static void equal(Object expected, Object actual, String name) {
        if (expected == null ? actual == null : expected.equals(actual)) pass(name);
        else fail(name + " (expected=" + expected + ", actual=" + actual + ")");
    }

    private static void pass(String name) {
        passed++;
    }

    private static void fail(String name) {
        failed++;
        System.out.println("FAIL: " + name);
    }
}
