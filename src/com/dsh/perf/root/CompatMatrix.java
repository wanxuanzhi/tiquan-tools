package com.dsh.perf.root;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 离线兼容矩阵：读取 assets/compat/matrix.json。
 *
 * <p>矩阵来自本机 profile 索引与 assets/schemes 的设备线索，仅用于分类和候选对比；
 * 不是本机验证结果，也不会让任何近似 kernel 变成可执行 profile。</p>
 */
final class CompatMatrix {
    private static final int MAX_FAMILIES = 32;
    private static final int MAX_DEVICES = 1024;
    private static final int MAX_TEXT = 512;

    static final class Family {
        final String kernel;
        final String android;
        final int count;
        final int patchMin;
        final int patchMax;
        final int deviceHintCount;
        final List<String> releases;

        Family(String kernel, String android, int count, int patchMin, int patchMax,
               int deviceHintCount, List<String> releases) {
            this.kernel = kernel;
            this.android = android;
            this.count = count;
            this.patchMin = patchMin;
            this.patchMax = patchMax;
            this.deviceHintCount = deviceHintCount;
            this.releases = Collections.unmodifiableList(releases);
        }
    }

    static final class Device {
        final String name;
        final String codenameModel;
        final String evidence;
        final List<String> soc;
        final List<String> spl;
        final List<String> kernels;
        final List<String> shortKernels;
        final List<String> sources;

        Device(String name, String codenameModel, String evidence, List<String> soc,
               List<String> spl, List<String> kernels, List<String> shortKernels,
               List<String> sources) {
            this.name = name;
            this.codenameModel = codenameModel;
            this.evidence = evidence;
            this.soc = Collections.unmodifiableList(soc);
            this.spl = Collections.unmodifiableList(spl);
            this.kernels = Collections.unmodifiableList(kernels);
            this.shortKernels = Collections.unmodifiableList(shortKernels);
            this.sources = Collections.unmodifiableList(sources);
        }

        boolean shortHint() { return !shortKernels.isEmpty(); }
    }

    final int format;
    final int profileCount;
    final int profilesWithoutDeviceHints;
    final String note;
    final List<String> sources;
    final List<Family> families;
    final List<Device> devices;
    final List<Device> shortHints;

    private CompatMatrix(int format, int profileCount, int profilesWithoutDeviceHints,
                         String note, List<String> sources, List<Family> families,
                         List<Device> devices, List<Device> shortHints) {
        this.format = format;
        this.profileCount = profileCount;
        this.profilesWithoutDeviceHints = profilesWithoutDeviceHints;
        this.note = note == null ? "" : note;
        this.sources = Collections.unmodifiableList(sources);
        this.families = Collections.unmodifiableList(families);
        this.devices = Collections.unmodifiableList(devices);
        this.shortHints = Collections.unmodifiableList(shortHints);
    }

    /** 解析失败返回 null；不抛异常。 */
    static CompatMatrix parse(String json) {
        try {
            if (json == null || json.length() == 0) return null;
            JSONObject root = new JSONObject(json);
            if (root.optInt("format", -1) != 1) return null;
            int profileCount = root.optInt("profileCount", -1);
            int noHints = root.optInt("profilesWithoutDeviceHints", -1);
            if (profileCount <= 0 || profileCount > 512 || noHints < 0
                    || noHints > profileCount) return null;
            List<Family> families = parseFamilies(root.optJSONArray("families"));
            if (families == null || families.isEmpty()) return null;
            List<Device> devices = parseDevices(root.optJSONArray("devices"), false);
            if (devices == null) return null;
            List<Device> shorts = parseDevices(root.optJSONArray("shortDeviceHints"), true);
            if (shorts == null) return null;
            List<String> sources = strings(root.optJSONArray("sources"), 16);
            if (sources == null) return null;
            return new CompatMatrix(1, profileCount, noHints, text(root.optString("note", ""), 2000),
                    sources, families, devices, shorts);
        } catch (Throwable e) {
            return null;
        }
    }

    private static List<Family> parseFamilies(JSONArray a) {
        if (a == null || a.length() > MAX_FAMILIES) return null;
        List<Family> out = new ArrayList<Family>();
        int total = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) return null;
            String kernel = text(o.optString("kernel", ""), 32);
            String android = text(o.optString("android", ""), 32);
            int count = o.optInt("count", 0);
            int patchMin = o.optInt("patchMin", -1);
            int patchMax = o.optInt("patchMax", -1);
            int hintCount = o.optInt("deviceHintCount", 0);
            if (kernel.length() == 0 || android.length() == 0 || count <= 0
                    || count > 512 || patchMin < 0 || patchMax < patchMin || hintCount < 0) {
                return null;
            }
            List<String> releases = strings(o.optJSONArray("releases"), 512);
            if (releases == null || releases.size() != count) return null;
            total += count;
            out.add(new Family(kernel, android, count, patchMin, patchMax, hintCount, releases));
        }
        return total > 0 ? out : null;
    }

    private static List<Device> parseDevices(JSONArray a, boolean shortHint) {
        if (a == null || a.length() > MAX_DEVICES) return null;
        List<Device> out = new ArrayList<Device>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) return null;
            String name = text(o.optString("name", ""), 160);
            String code = text(o.optString("codenameModel", ""), 160);
            String evidence = text(o.optString("evidence", "listed"), 32);
            if (name.length() == 0 || !validEvidence(evidence)) return null;
            List<String> soc = strings(o.optJSONArray("soc"), 8);
            List<String> spl = strings(o.optJSONArray("spl"), 8);
            List<String> kernels = strings(o.optJSONArray("kernels"), 64);
            List<String> shortKernels = shortHint
                    ? strings(o.optJSONArray("shortKernels"), 64)
                    : Collections.<String>emptyList();
            List<String> sources = strings(o.optJSONArray("sources"), 8);
            if (soc == null || spl == null || kernels == null || shortKernels == null
                    || sources == null) return null;
            if (shortHint && shortKernels.isEmpty()) return null;
            if (!shortHint && kernels.isEmpty()) return null;
            out.add(new Device(name, code, evidence, soc, spl, kernels, shortKernels, sources));
        }
        return out;
    }

    private static boolean validEvidence(String s) {
        return "listed".equals(s) || "experimental".equals(s)
                || "tested".equals(s) || "user-reported".equals(s);
    }

    private static List<String> strings(JSONArray a, int max) {
        if (a == null) return new ArrayList<String>();
        if (a.length() > max) return null;
        List<String> out = new ArrayList<String>();
        for (int i = 0; i < a.length(); i++) {
            Object v = a.opt(i);
            if (!(v instanceof String)) return null;
            String s = text((String) v, MAX_TEXT);
            if (s.length() == 0) return null;
            out.add(s);
        }
        return out;
    }

    private static String text(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        if (t.length() > max) t = t.substring(0, max);
        return t;
    }

    /** 精确 release 的设备线索；不包含短版本线索。 */
    List<Device> devicesForRelease(String release) {
        List<Device> out = new ArrayList<Device>();
        if (release == null) return out;
        for (Device d : devices) {
            if (d.kernels.contains(release)) out.add(d);
        }
        return out;
    }

    /** 按短内核版本查找设备/SoC 线索（不是精确支持）。 */
    List<Device> devicesForShortKernel(String shortKernel) {
        List<Device> out = new ArrayList<Device>();
        if (shortKernel == null) return out;
        for (Device d : shortHints) {
            if (d.shortKernels.contains(shortKernel)) out.add(d);
        }
        return out;
    }
}
