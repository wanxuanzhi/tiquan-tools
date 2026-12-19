package com.dsh.perf.root;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯本地日志诊断引擎。
 *
 * <p>规则来自 APK 内的 {@code assets/diag/rules.tsv}，每条规则包含优先级、Java 正则、
 * 特征关键词和修复建议。匹配时同时使用三种信号：</p>
 * <ul>
 *   <li>正则命中（主信号，权重最高）；</li>
 *   <li>关键词命中及顺序（越靠前的关键词权重越高）；</li>
 *   <li>64 位特征哈希（词元哈希位图）的相似度，仅用于同分排序和关键词兜底。</li>
 * </ul>
 *
 * <p>本类不依赖 Android，不联网，不执行任何命令，也不修改规则文件。</p>
 */
final class DiagEngine {
    static final String UNKNOWN = "UNKNOWN";
    static final String OFFSET = "OFFSET";
    static final String SYMBOL = "SYMBOL";
    static final String SELINUX = "SELINUX";
    static final String FIXED = "FIXED";
    static final String PERM = "PERM";
    static final String DRIVER = "DRIVER";
    static final String MOUNT = "MOUNT";
    static final String PATCH_CONFLICT = "PATCH_CONFLICT";
    static final String VENDOR = "VENDOR";

    private static final int MAX_INPUT_CHARS = 512 * 1024;
    private static final int MAX_FINDINGS = 4;
    private static final String[] CAUSES = {
            OFFSET, SYMBOL, SELINUX, FIXED, PERM, DRIVER, MOUNT, PATCH_CONFLICT, VENDOR
    };

    private static final Map<String, String> LABELS = new HashMap<String, String>();
    private static final Map<String, String> DEFAULT_ADVICE = new HashMap<String, String>();
    private static final Map<String, String> DEFAULT_NEXT = new HashMap<String, String>();

    static {
        LABELS.put(OFFSET, "offset 错误 / profile 不匹配");
        LABELS.put(SYMBOL, "符号缺失");
        LABELS.put(SELINUX, "SELinux 拒绝");
        LABELS.put(FIXED, "补丁已修（漏洞链不适用）");
        LABELS.put(PERM, "权限不足");
        LABELS.put(DRIVER, "驱动 / 内核不匹配");
        LABELS.put(MOUNT, "挂载失败");
        LABELS.put(PATCH_CONFLICT, "补丁 / 版本冲突");
        LABELS.put(VENDOR, "厂商节点拒绝 / 节点不允许访问");
        LABELS.put(UNKNOWN, "规则库未命中");

        DEFAULT_ADVICE.put(OFFSET, "内置 profile 与当前内核不完全一致。GhostLock 只执行精确匹配，不要手改 offset 强行注入。");
        DEFAULT_ADVICE.put(SYMBOL, "目标内核缺少引擎依赖的符号或导出方式不同，通常说明 profile/内核不匹配。");
        DEFAULT_ADVICE.put(SELINUX, "SELinux 拒绝了某一步；先确认拒绝域与权限，不要直接关闭 SELinux。");
        DEFAULT_ADVICE.put(FIXED, "该漏洞可能已被内核补丁修复，继续尝试同一路径的价值很低。");
        DEFAULT_ADVICE.put(PERM, "当前通道权限不足；切换到已授权的 Root/Shizuku 通道后再试。");
        DEFAULT_ADVICE.put(DRIVER, "内核版本、驱动或模块签名不匹配；核对完整内核 release 与模块 vermagic。");
        DEFAULT_ADVICE.put(MOUNT, "挂载失败；检查挂载点、只读文件系统、模块依赖与 SELinux 上下文。");
        DEFAULT_ADVICE.put(PATCH_CONFLICT, "补丁级别或版本与方案假设冲突；不要套用邻近版本的参数。");
        DEFAULT_ADVICE.put(VENDOR, "厂商内核节点/驱动拒绝了这次访问；可能是该机型 OEM 节点限制或接口已变更，先只读核对该节点与调用进程，不要靠放宽全局权限硬闯。");
        DEFAULT_ADVICE.put(UNKNOWN, "规则库没有命中这段日志；保留完整日志和失败阶段，可查看本机历史或导出诊断摘要。");

        DEFAULT_NEXT.put(OFFSET, "只读核对完整内核 release|重启后再触发一次并保存日志|改用 Shizuku/ADB 降级通道");
        DEFAULT_NEXT.put(SYMBOL, "只读查看 kallsyms 是否含所需符号|核对 profile 版本区间|不要逐个 offset 盲试");
        DEFAULT_NEXT.put(SELINUX, "查看完整 avc 拒绝上下文|核对引擎要求的域/权限|换已验证的 profile 或通道");
        DEFAULT_NEXT.put(FIXED, "确认安全补丁日期|停止重复注入|改用不依赖该漏洞的通道");
        DEFAULT_NEXT.put(PERM, "确认当前 uid|检查 Shizuku/Root 授权|重试一次或走工具箱降级");
        DEFAULT_NEXT.put(DRIVER, "核对 uname -r 与模块 vermagic|只使用精确匹配 profile|换用已支持的通道");
        DEFAULT_NEXT.put(MOUNT, "核对挂载点是否只读|查看模块依赖与脚本|确认 SELinux 上下文");
        DEFAULT_NEXT.put(PATCH_CONFLICT, "核对补丁级别与版本的组合|不要套用邻近版本参数|考虑回报兼容性问题");
        DEFAULT_NEXT.put(VENDOR, "只读核对被拒节点路径与调用进程|确认该机型/内核是否允许该接口|换用官方支持的接口或回滚本应用改动|单次复测并保存日志");
        DEFAULT_NEXT.put(UNKNOWN, "粘贴完整日志并标注失败阶段|查看本机成功/失败记忆|导出脱敏诊断包");
    }

    private final List<Rule> rules;
    private final int invalidRules;

    private static final class Rule {
        final String id;
        final String category;
        final String cause;
        final int priority;
        final String regex;
        final Pattern pattern;
        final String[] keywords;
        final long keywordMask;
        final String advice;
        final String next;

        Rule(String id, String category, String cause, int priority, String regex,
             Pattern pattern, String[] keywords, long keywordMask, String advice, String next) {
            this.id = id;
            this.category = category;
            this.cause = cause;
            this.priority = priority;
            this.regex = regex;
            this.pattern = pattern;
            this.keywords = keywords;
            this.keywordMask = keywordMask;
            this.advice = advice;
            this.next = next;
        }
    }

    static final class Finding {
        final String ruleId;
        final String category;
        final String cause;
        final String causeLabel;
        final int priority;
        final int score;
        final boolean regexHit;
        final String excerpt;
        final String advice;
        final String next;

        Finding(String ruleId, String category, String cause, int priority, int score,
                boolean regexHit, String excerpt, String advice, String next) {
            this.ruleId = ruleId;
            this.category = category;
            this.cause = cause;
            this.causeLabel = label(cause);
            this.priority = priority;
            this.score = score;
            this.regexHit = regexHit;
            this.excerpt = excerpt;
            this.advice = advice;
            this.next = next;
        }
    }

    static final class Report {
        final String cause;
        final String causeLabel;
        final String advice;
        final String next;
        final int matchedRules;
        final int scannedRules;
        final String featureHash;
        final List<Finding> findings;
        final List<String> causeSummary;

        Report(String cause, String advice, String next, int matchedRules, int scannedRules,
               String featureHash, List<Finding> findings, List<String> causeSummary) {
            this.cause = cause;
            this.causeLabel = label(cause);
            this.advice = advice;
            this.next = next;
            this.matchedRules = matchedRules;
            this.scannedRules = scannedRules;
            this.featureHash = featureHash;
            this.findings = findings;
            this.causeSummary = causeSummary;
        }
    }

    private DiagEngine(List<Rule> rules, int invalidRules) {
        this.rules = Collections.unmodifiableList(rules);
        this.invalidRules = invalidRules;
    }

    /** 从 UTF-8 文本加载；格式错误的规则会被丢弃并计数，不会影响其余规则。 */
    static DiagEngine load(String tsv) throws IOException {
        return load(new StringReader(tsv == null ? "" : tsv));
    }

    static DiagEngine load(Reader reader) throws IOException {
        BufferedReader in = new BufferedReader(reader);
        List<Rule> rules = new ArrayList<Rule>();
        int invalid = 0;
        java.util.HashSet<String> ids = new java.util.HashSet<String>();
        String line;
        int lineNo = 0;
        while ((line = in.readLine()) != null) {
            lineNo++;
            if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
            String trimmed = line.trim();
            if (trimmed.length() == 0 || trimmed.startsWith("#")) continue;
            String[] f = line.split("\t", -1);
            if (f.length != 8) { invalid++; continue; }
            String id = f[0].trim();
            String category = f[1].trim();
            String cause = f[2].trim();
            String priorityText = f[3].trim();
            String regex = f[4].trim();
            String keywordText = f[5].trim();
            String advice = f[6].trim();
            String next = f[7].trim();
            int priority;
            try {
                priority = Integer.parseInt(priorityText);
            } catch (NumberFormatException e) {
                invalid++;
                continue;
            }
            if (id.length() == 0 || !ids.add(id) || category.length() == 0
                    || !isKnownCause(cause) || priority < 1 || priority > 5
                    || regex.length() == 0 || advice.length() == 0 || next.length() == 0) {
                invalid++;
                continue;
            }
            Pattern p;
            try {
                p = Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            } catch (Throwable e) {
                invalid++;
                continue;
            }
            String[] kws = keywordText.length() == 0 ? new String[0] : keywordText.split("\\|");
            List<String> cleaned = new ArrayList<String>();
            for (String kw : kws) {
                String k = kw.trim().toLowerCase(Locale.ROOT);
                if (k.length() >= 2) cleaned.add(k);
            }
            String[] keywords = cleaned.toArray(new String[cleaned.size()]);
            long mask = 0L;
            for (String k : keywords) mask |= featureMask(k);
            rules.add(new Rule(id, category, cause, priority, regex, p, keywords, mask, advice, next));
        }
        return new DiagEngine(rules, invalid);
    }

    int ruleCount() { return rules.size(); }
    int invalidRuleCount() { return invalidRules; }
    int ruleCount(String category) {
        int n = 0;
        for (Rule r : rules) if (category.equals(r.category)) n++;
        return n;
    }

    /** 按失败原因统计规则条数；用于规则库自检与界面统计。 */
    int causeRuleCount(String cause) {
        int n = 0;
        for (Rule r : rules) if (cause.equals(r.cause)) n++;
        return n;
    }

    /** 分析一段日志；不修改输入，不联网。 */
    Report analyze(String text) {
        String input = text == null ? "" : text;
        if (input.length() > MAX_INPUT_CHARS) input = input.substring(input.length() - MAX_INPUT_CHARS);
        String lower = input.toLowerCase(Locale.ROOT);
        long inputMask = featureMask(input);
        List<Finding> regexFindings = new ArrayList<Finding>();
        List<Finding> keywordFindings = new ArrayList<Finding>();
        for (Rule r : rules) {
            Matcher m = r.pattern.matcher(input);
            boolean regexHit;
            int keywordHits = 0;
            int keywordWeight = 0;
            int firstKwPos = Integer.MAX_VALUE;
            try {
                regexHit = m.find();
            } catch (Throwable stackOverflow) {
                regexHit = false;
            }
            for (int i = 0; i < r.keywords.length; i++) {
                String kw = r.keywords[i];
                int pos = lower.indexOf(kw);
                if (pos >= 0) {
                    keywordHits++;
                    keywordWeight += Math.max(1, 5 - i);
                    if (pos < firstKwPos) firstKwPos = pos;
                }
            }
            if (!regexHit && keywordHits < 2) continue;
            int hashSim = Long.bitCount(inputMask & r.keywordMask);
            int score;
            if (regexHit) {
                score = 60 + r.priority * 10 + keywordWeight * 3 + hashSim;
            } else {
                score = r.priority * 5 + keywordWeight * 4 + hashSim * 2;
            }
            String excerpt;
            if (regexHit) {
                try {
                    excerpt = excerpt(input, m.start(), m.end());
                } catch (Throwable e) {
                    excerpt = "";
                }
            } else {
                excerpt = excerpt(input, firstKwPos, Math.min(input.length(),
                        firstKwPos + 80));
            }
            Finding finding = new Finding(r.id, r.category, r.cause, r.priority, score, regexHit,
                    excerpt, r.advice, r.next);
            if (regexHit) regexFindings.add(finding);
            else keywordFindings.add(finding);
        }
        // 只要有任何正则命中，就不让纯关键词兜底条目参与排序/统计，避免长日志里
        // 常见词（failed/permission/error）刷出大量弱命中；无正则时才用关键词兜底。
        List<Finding> all = regexFindings.isEmpty() ? keywordFindings : regexFindings;
        Map<String, Integer> causeCounts = new HashMap<String, Integer>();
        int matched = 0;
        for (Finding f : all) {
            matched++;
            Integer prev = causeCounts.get(f.cause);
            causeCounts.put(f.cause, prev == null ? 1 : prev + 1);
        }
        Collections.sort(all, new Comparator<Finding>() {
            public int compare(Finding a, Finding b) {
                if (a.score != b.score) return b.score - a.score;
                if (a.priority != b.priority) return b.priority - a.priority;
                return a.ruleId.compareTo(b.ruleId);
            }
        });

        // 主因 + 至多 3 个不同原因类别的备选，避免同一原因的几十条规则刷屏。
        List<Finding> picked = new ArrayList<Finding>();
        java.util.HashSet<String> usedCauses = new java.util.HashSet<String>();
        for (Finding f : all) {
            if (usedCauses.add(f.cause)) {
                picked.add(f);
                if (picked.size() >= MAX_FINDINGS) break;
            }
        }
        List<String> summary = new ArrayList<String>();
        for (String c : CAUSES) {
            Integer n = causeCounts.get(c);
            if (n != null && n > 0) summary.add(label(c) + " ×" + n);
        }
        String cause = picked.isEmpty() ? UNKNOWN : picked.get(0).cause;
        String advice = picked.isEmpty() ? DEFAULT_ADVICE.get(UNKNOWN) : picked.get(0).advice;
        String next;
        if (picked.isEmpty()) {
            next = DEFAULT_NEXT.get(UNKNOWN);
        } else {
            // 不同原因的下一步合并去重；同原因的重复建议只保留一次。
            java.util.LinkedHashSet<String> steps = new java.util.LinkedHashSet<String>();
            for (Finding f : picked) {
                String[] parts = f.next.split("\\|");
                for (String part : parts) {
                    String s = part.trim();
                    if (s.length() > 0) steps.add(s);
                }
            }
            if (steps.isEmpty()) next = DEFAULT_NEXT.get(cause);
            else {
                StringBuilder sb = new StringBuilder();
                int i = 0;
                for (String s : steps) {
                    if (i++ > 0) sb.append(" → ");
                    sb.append(s);
                }
                next = sb.toString();
            }
        }
        String hash = Long.toHexString(inputMask);
        while (hash.length() < 16) hash = "0" + hash;
        return new Report(cause, advice, next, matched, rules.size(), hash, picked, summary);
    }

    static String label(String cause) {
        String l = LABELS.get(cause);
        return l == null ? cause : l;
    }

    static boolean isKnownCause(String cause) {
        for (String c : CAUSES) if (c.equals(cause)) return true;
        return false;
    }

    static String causeLabel(String cause) { return label(cause); }

    /**
     * 64 位词元特征位图：小写词元按 FNV-1a 哈希后置位。只用位图交集计数，
     * 不做跨规则缓存，避免共享可变状态。
     */
    static long featureMask(String text) {
        String s = text == null ? "" : text.toLowerCase(Locale.ROOT);
        long mask = 0L;
        int i = 0;
        int n = s.length();
        while (i < n) {
            while (i < n && !Character.isLetterOrDigit(s.charAt(i))) i++;
            int start = i;
            while (i < n && Character.isLetterOrDigit(s.charAt(i))) i++;
            int len = i - start;
            if (len < 2) continue;
            long h = 0xcbf29ce484222325L;
            for (int j = start; j < i && j < start + 48; j++) {
                h ^= s.charAt(j);
                h *= 0x100000001b3L;
            }
            int bit = (int) ((h >>> 1) & 63L);
            mask |= (1L << bit);
        }
        return mask;
    }

    private static String excerpt(String text, int start, int end) {
        int s = Math.max(0, Math.min(start, text.length()));
        int e = Math.max(s, Math.min(end, text.length()));
        int from = Math.max(0, s - 70);
        int to = Math.min(text.length(), Math.max(e, s + 80) + 70);
        String out = text.substring(from, to).replace('\n', ' ').replace('\r', ' ')
                .replace('\t', ' ').trim();
        if (from > 0) out = "…" + out;
        if (to < text.length()) out = out + "…";
        if (out.length() > 220) out = out.substring(0, 220) + "…";
        return out;
    }
}
