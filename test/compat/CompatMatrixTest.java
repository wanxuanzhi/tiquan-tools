package com.dsh.perf.root;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 纯 JVM：离线兼容矩阵数据一致性与解析测试。 */
public final class CompatMatrixTest {
    private static int checks = 0;
    private static final List<String> profiles = new ArrayList<String>();
    private static CompatMatrix matrix;

    public static void main(String[] args) throws Exception {
        File root = new File(args.length > 0 ? args[0] : ".");
        readProfiles(new File(root, "assets/ghostroot/profiles/index.tsv"));
        String json = read(new File(root, "assets/compat/matrix.json"));
        matrix = CompatMatrix.parse(json);
        check(matrix != null, "matrix.json 应可解析");
        check(matrix.format == 1, "format 应为 1");
        check(matrix.profileCount == profiles.size(), "profileCount 应等于内置索引数量");
        check(matrix.families.size() == 5, "当前内置索引应有 5 个内核族");
        check(matrix.devices.size() > 50, "完整 release 设备线索不应过少");
        check(matrix.shortHints.size() > 0, "应有短版本/SoC 线索");
        check(matrix.devices.size() + matrix.shortHints.size() < 500, "设备条目数量应受控");

        int total = 0;
        Map<String, Integer> familyCounts = new HashMap<String, Integer>();
        for (CompatMatrix.Family f : matrix.families) {
            check(f.count == f.releases.size() && f.count > 0, "family count 与 releases 不一致");
            check(f.patchMin > 0 && f.patchMax >= f.patchMin, "patch 范围无效");
            check(f.deviceHintCount >= 0, "设备线索数无效");
            total += f.count;
            familyCounts.put(f.kernel + "|" + f.android, f.count);
            for (String rel : f.releases) {
                check(profiles.contains(rel), "family 中出现未知 release：" + rel);
                check(rel.startsWith(f.kernel + ".") && rel.contains("-" + f.android + "-"),
                        "release 与 family 不一致：" + rel);
            }
        }
        check(total == profiles.size(), "family 合计应等于 profile 总数");
        check(familyCounts.containsKey("6.1|android14")
                && familyCounts.get("6.1|android14") == 27, "6.1/android14 应为 27 个");
        check(matrix.profilesWithoutDeviceHints >= 0
                && matrix.profilesWithoutDeviceHints <= profiles.size(), "无设备线索计数无效");

        int exactNamed = 0;
        for (CompatMatrix.Device d : matrix.devices) {
            check(d.name.length() > 0, "设备名不应为空");
            check(d.kernels.size() > 0, "完整设备线索应至少有一个 release");
            check(d.shortKernels.isEmpty(), "完整设备线索不应带 shortKernels");
            check(d.sources.size() > 0, "设备应有来源文件");
            check(validEvidence(d.evidence), "非法证据标记：" + d.evidence);
            for (String rel : d.kernels) {
                check(profiles.contains(rel), "设备线索含未知 release：" + rel);
            }
            if (d.name.contains("Xiaomi 14") || d.name.contains("POCO F6")) exactNamed++;
        }
        check(exactNamed > 0, "应能从本地方案文档提取 Xiaomi 14 / POCO F6 线索");

        for (CompatMatrix.Device d : matrix.shortHints) {
            check(d.shortKernels.size() > 0, "短版本线索应带 shortKernels");
            check(d.kernels.isEmpty(), "短版本线索不应伪装成完整 release 支持");
            check(!d.soc.isEmpty(), "短版本线索应至少带 SoC 信息");
            check(d.sources.size() > 0, "短版本线索应有来源文件");
            for (String s : d.shortKernels) {
                check(hasProfilePrefix(s), "短版本不在内置 profile 补丁号中：" + s);
            }
            check(d.evidence.equals("tested") || d.evidence.equals("user-reported")
                    || d.evidence.equals("experimental") || d.evidence.equals("listed"), "非法证据标记");
        }
        List<CompatMatrix.Device> current = matrix.devicesForRelease(
                "6.1.138-android14-11-g0c3d559bcd85-ab14529422");
        check(current.size() > 0, "当前内核 release 应有设备线索");
        check(matrix.devicesForRelease("not-a-release").isEmpty(), "未知 release 不应返回设备");
        check(matrix.devicesForShortKernel("5.10.236").size() > 0, "5.10.236 短版本应有 SoC 线索");

        check(CompatMatrix.parse("") == null, "空矩阵应解析失败");
        check(CompatMatrix.parse("{}") == null, "空对象应解析失败");
        check(CompatMatrix.parse(json.replace("\"format\": 1", "\"format\": 2")) == null,
                "format 不符应解析失败");
        check(CompatMatrix.parse(json.replace("local assets/schemes", "x")) != null,
                "修改 note 不应导致解析失败");
        check(CompatMatrix.parse("{\"format\":1,\"profileCount\":1,\"profilesWithoutDeviceHints\":0,"
                + "\"families\":[{\"kernel\":\"6.1\",\"android\":\"android14\",\"count\":1,"
                + "\"patchMin\":1,\"patchMax\":1,\"deviceHintCount\":0,"
                + "\"releases\":[\"6.1.1-android14-1\"]}],\"devices\":[],\"shortDeviceHints\":[]}")
                != null, "最小合法矩阵应可解析");
        System.out.println("CompatMatrixTest: " + checks + " 项通过");
    }

    private static boolean validEvidence(String e) {
        return "listed".equals(e) || "experimental".equals(e)
                || "tested".equals(e) || "user-reported".equals(e);
    }

    private static boolean hasProfilePrefix(String prefix) {
        for (String rel : profiles) if (rel.startsWith(prefix + "-")) return true;
        return false;
    }

    private static void readProfiles(File file) throws IOException {
        for (String line : read(file).split("\n")) {
            if (line.startsWith("#") || line.trim().length() == 0) continue;
            String[] p = line.split("\t");
            if (p.length == 3) profiles.add(p[0].trim());
        }
    }

    private static String read(File f) throws IOException {
        Reader in = new InputStreamReader(new FileInputStream(f), "UTF-8");
        try {
            StringBuilder sb = new StringBuilder();
            char[] b = new char[8192];
            int n;
            while ((n = in.read(b)) > 0) sb.append(b, 0, n);
            return sb.toString();
        } finally {
            in.close();
        }
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }
}
