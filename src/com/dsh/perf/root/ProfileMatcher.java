package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 自适应候选 profile 排序器。
 *
 * <p>GhostLock 的 GLK1 profile 自带一整套符号 offset，且只在完整内核 release 精确
 * 匹配时才会被引擎接受。因此本类<strong>不会凭空生成 offset</strong>：它从内置的
 * 82 个已验证 profile 中，按内核版本区间、补丁号、Android 代际、构建号、git 前缀和
 * 本机成功记忆给候选打分排序，供只读参考和选择正确 profile 使用。只有 exact 为 true
 * 的候选允许执行。</p>
 */
final class ProfileMatcher {
    static final int MAX_CANDIDATES = 5;

    static final class Candidate {
        final String release;
        final int score;
        final boolean exact;
        final String confidence;
        final List<String> reasons;
        final int okCount;
        final int failCount;

        Candidate(String release, int score, boolean exact, List<String> reasons,
                  int okCount, int failCount) {
            this.release = release;
            this.score = score;
            this.exact = exact;
            this.confidence = exact ? "精确（可执行）"
                    : (score >= 80 ? "接近（不可执行）"
                    : (score >= 60 ? "中等（不可执行）" : "参考（不可执行）"));
            this.reasons = Collections.unmodifiableList(reasons);
            this.okCount = okCount;
            this.failCount = failCount;
        }
    }

    static final class Result {
        final KernelRelease current;
        final List<Candidate> candidates;
        final String note;

        Result(KernelRelease current, List<Candidate> candidates, String note) {
            this.current = current;
            this.candidates = Collections.unmodifiableList(candidates);
            this.note = note;
        }

        boolean hasExact() {
            for (Candidate c : candidates) if (c.exact) return true;
            return false;
        }
    }

    private ProfileMatcher() {}

    static Result rank(String currentRelease, List<String> profileReleases, String soc,
                       LocalMemory memory, String deviceKey) {
        KernelRelease cur = KernelRelease.parse(currentRelease);
        List<Candidate> out = new ArrayList<Candidate>();
        String note = "";
        if (cur == null) {
            note = "无法解析当前内核 release；只能逐字比较 release，不能做版本区间估算。";
        }
        if (profileReleases != null) {
            String current = currentRelease == null ? "" : currentRelease.trim();
            for (String release : profileReleases) {
                if (release == null || release.trim().length() == 0) continue;
                String rel = release.trim();
                KernelRelease p = KernelRelease.parse(rel);
                boolean exact = rel.equals(current);
                if (cur == null || p == null) {
                    if (!exact) continue;
                }
                List<String> reasons = new ArrayList<String>();
                int score;
                if (exact) {
                    score = 100;
                    reasons.add("完整 release 完全一致");
                } else {
                    score = similarity(cur, p, reasons);
                }
                int ok = memory == null ? 0 : memory.okCount(deviceKey, rel);
                int fail = memory == null ? 0 : memory.failCount(deviceKey, rel);
                if (!exact) {
                    int bonus = memory == null ? 0 : memory.bonusForProfile(deviceKey, rel);
                    if (bonus != 0) {
                        score += bonus;
                        reasons.add("本机记忆：" + (bonus > 0 ? "+" : "") + bonus
                                + "（成功 " + ok + " / 失败 " + fail + "）");
                    }
                    if (score > 99) score = 99;
                    if (score < 0) score = 0;
                }
                out.add(new Candidate(rel, score, exact, reasons, ok, fail));
            }
        }
        Collections.sort(out, new Comparator<Candidate>() {
            public int compare(Candidate a, Candidate b) {
                if (a.exact != b.exact) return a.exact ? -1 : 1;
                if (a.score != b.score) return b.score - a.score;
                return a.release.compareTo(b.release);
            }
        });
        if (out.size() > MAX_CANDIDATES) out = new ArrayList<Candidate>(out.subList(0, MAX_CANDIDATES));
        if (cur == null) {
            note = "无法解析当前内核 release；不能做版本区间估算。";
        } else if (out.isEmpty()) {
            note = "内置 profile 库为空；不能生成候选。";
        } else {
            note = "候选按接近度排序，只有“精确”候选允许执行；相近 profile 的 offset 不能套用。"
                    + "SoC 字符串“" + (soc == null || soc.length() == 0 ? "未知" : soc)
                    + "”不参与 profile 打分（内置 profile 未携带 SoC 字段），只用于人工核对。";
        }
        return new Result(cur, out, note);
    }

    private static int similarity(KernelRelease cur, KernelRelease p, List<String> reasons) {
        if (cur.major != p.major) {
            reasons.add("内核主版本不同（" + cur.major + " vs " + p.major + "）");
            return 0;
        }
        if (cur.minor != p.minor) {
            reasons.add("次版本不同（" + cur.major + "." + cur.minor + " vs "
                    + p.major + "." + p.minor + "），KMI 通常不兼容");
            return Math.max(1, 10 - Math.min(9, Math.abs(cur.patch - p.patch)));
        }
        // 非精确候选的最高基础分 80；本机记忆最多再加 20，仍封顶 99。
        int score = 20 + 20;
        reasons.add("次版本一致（" + p.major + "." + p.minor + "）");
        int patchDiff = Math.abs(cur.patch - p.patch);
        int patchScore = Math.max(0, 15 - patchDiff * 2);
        score += patchScore;
        reasons.add(patchDiff == 0 ? "补丁号一致（" + p.patch + "）"
                : "补丁号相差 " + patchDiff + "（" + cur.patch + " vs " + p.patch + "）");
        if (cur.android > 0 && p.android > 0) {
            if (cur.android == p.android) {
                score += 10;
                reasons.add("Android 代际一致（android" + p.android + "）");
            } else if (Math.abs(cur.android - p.android) == 1) {
                score += 4;
                reasons.add("Android 代际相邻（" + cur.android + " vs " + p.android + "）");
            }
        }
        if (cur.build >= 0 && p.build >= 0) {
            int bd = Math.abs(cur.build - p.build);
            if (bd == 0) {
                score += 5;
                reasons.add("次级构建号一致");
            } else if (bd <= 2) {
                score += 2;
                reasons.add("次级构建号接近（相差 " + bd + "）");
            }
        }
        int prefix = commonPrefix(cur.git, p.git);
        if (prefix > 0) {
            int gitScore = Math.min(10, prefix * 2);
            score += gitScore;
            reasons.add("git 构建前缀相同 " + prefix + " 位");
        } else {
            reasons.add("git 构建不同");
        }
        return score;
    }

    static int commonPrefix(String a, String b) {
        if (a == null || b == null) return 0;
        int n = Math.min(a.length(), b.length());
        int i = 0;
        while (i < n && a.charAt(i) == b.charAt(i)) i++;
        return i;
    }

    /** 给界面用的简短解释；不包含任何伪造的 offset。 */
    static String describeLimits() {
        return "不会生成新 offset：offset 来自内置且已校验的 profile。相近内核可能不可用，"
                + "强行套用可能 panic；本应用的执行入口仍只接受完整 release 精确匹配。";
    }
}
