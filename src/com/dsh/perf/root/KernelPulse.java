package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 内核异常脉冲：纯解析 + 只读运行时采样。
 *
 * <p>解析 pstore/console-ramoops、last_kmsg 或 dmesg 文本中的 panic、Oops/BUG、
 * soft lockup、hard LOCKUP、watchdog bite、avc: denied、hung task 等信号，按指纹去重，
 * 并把信号分成“注入前基线已有”和“之后新出现”两类。新出现致命信号时，纯逻辑接口
 * 返回 abort 以便状态机中止注入流程；它只能中止/标记，不能回滚已经发生的内核故障。</p>
 *
 * <p>运行时采集只通过调用方传入的 {@link CommandRunner} 执行 {@link #SOURCE_COMMANDS}
 * 中固定的只读命令；权限不足会明确标记为“不可读”，不会把空结果当作监控有效。
 * 本类不写文件、不修改内核参数、不杀进程，也不会在 panic 已经发生后继续保证任何恢复。</p>
 */
final class KernelPulse {
    private KernelPulse() {}

    /** 报告与 API 文档必须带上的限制说明。 */
    static final String LIMITATIONS_ZH =
            "只能读取并比对内核日志，在新致命信号出现时中止/标记；"
            + "若真的发生 soft lockup 或 panic，应用可能已无法运行，无法保证回滚。"
            + "本类不写文件、不修改内核参数、不杀进程。";

    static final int MAX_EVIDENCE = 400;
    static final int SOURCE_TIMEOUT_MS = 5000;

    enum Severity { INFO, WARN, CRITICAL }

    /** 信号类别；fatal 表示新出现时值得让注入流程中止。 */
    enum Kind {
        KERNEL_PANIC("KERNEL_PANIC", "内核 panic", Severity.CRITICAL, true),
        OOPS_BUG("OOPS_BUG", "Oops/BUG", Severity.CRITICAL, true),
        SOFT_LOCKUP("SOFT_LOCKUP", "soft lockup", Severity.CRITICAL, true),
        HARD_LOCKUP("HARD_LOCKUP", "hard LOCKUP", Severity.CRITICAL, true),
        WATCHDOG_BITE("WATCHDOG_BITE", "watchdog bite", Severity.CRITICAL, true),
        HUNG_TASK("HUNG_TASK", "hung task", Severity.CRITICAL, true),
        AVC_DENIED("AVC_DENIED", "avc: denied", Severity.WARN, false);

        final String code;
        final String titleZh;
        final Severity severity;
        final boolean fatal;

        Kind(String code, String titleZh, Severity severity, boolean fatal) {
            this.code = code;
            this.titleZh = titleZh;
            this.severity = severity;
            this.fatal = fatal;
        }
    }

    /** 固定只读命令；调用方只能原样交给 CommandRunner 执行，不接受外部拼接。 */
    static final String[] SOURCE_NAMES = {
            "pstore console-ramoops-0",
            "pstore console-ramoops",
            "pstore pmsg-ramoops-0",
            "/proc/last_kmsg",
            "dmesg tail 2000"
    };

    /** 全部是只读命令；不含写文件、改属性、kill、mount 或重定向到文件。 */
    static final String[] SOURCE_COMMANDS = {
            "cat /sys/fs/pstore/console-ramoops-0",
            "cat /sys/fs/pstore/console-ramoops",
            "cat /sys/fs/pstore/pmsg-ramoops-0",
            "cat /proc/last_kmsg",
            "dmesg 2>&1 | tail -n 2000"
    };

    private static final Pattern LEVEL = Pattern.compile("^<\\s*\\d+>");
    private static final Pattern TIMESTAMP = Pattern.compile("^\\[\\s*\\d+\\.\\d+\\]\\s*");
    private static final Pattern AUDIT_TIME = Pattern.compile("^\\d+\\.\\d+:\\s*");
    private static final Pattern OOPS_WORD = Pattern.compile("\\boops\\b");
    private static final Pattern BLOCKED = Pattern.compile("blocked for more than \\d+ seconds");
    private static final Pattern AVC_SCTX = Pattern.compile("scontext=([^\\s]+)");
    private static final Pattern AVC_TCTX = Pattern.compile("tcontext=([^\\s]+)");
    private static final Pattern AVC_TCLASS = Pattern.compile("tclass=([^\\s]+)");

    private static final String[] DENIED_MARKERS = {
            "permission denied", "operation not permitted", "not permitted", "dmesg_restrict", "klogctl"
    };
    private static final String[] MISSING_MARKERS = {
            "no such file or directory", "not found", "can't open", "cannot open"
    };

    // ------------------------------------------------------------------ 纯解析

    static final class Signal {
        final Kind kind;
        final String evidence;
        final String fingerprint;

        Signal(Kind kind, String evidence, String fingerprint) {
            this.kind = kind;
            this.evidence = evidence == null ? "" : evidence;
            this.fingerprint = fingerprint == null ? "" : fingerprint;
        }

        String summaryZh() {
            return kind.titleZh + "：" + evidence;
        }
    }

    static final class Parsed {
        final List<Signal> signals;
        final Map<String, Signal> byFingerprint;

        private Parsed(List<Signal> signals, Map<String, Signal> byFingerprint) {
            this.signals = Collections.unmodifiableList(signals);
            this.byFingerprint = Collections.unmodifiableMap(byFingerprint);
        }

        int size() {
            return signals.size();
        }

        int count(Kind kind) {
            int n = 0;
            for (Signal s : signals) if (s.kind == kind) n++;
            return n;
        }

        boolean containsFingerprint(String fp) {
            return fp != null && byFingerprint.containsKey(fp);
        }

        String summaryZh() {
            if (signals.isEmpty()) return "未解析到内核异常信号";
            int panic = 0, oops = 0, lockup = 0, watchdog = 0, hung = 0, avc = 0;
            for (Signal s : signals) {
                switch (s.kind) {
                    case KERNEL_PANIC: panic++; break;
                    case OOPS_BUG: oops++; break;
                    case SOFT_LOCKUP:
                    case HARD_LOCKUP: lockup++; break;
                    case WATCHDOG_BITE: watchdog++; break;
                    case HUNG_TASK: hung++; break;
                    case AVC_DENIED: avc++; break;
                    default: break;
                }
            }
            return "panic " + panic + "，Oops/BUG " + oops + "，lockup " + lockup
                    + "，watchdog " + watchdog + "，hung task " + hung + "，avc denied " + avc;
        }
    }

    static final class Baseline {
        final Parsed parsed;

        private Baseline(Parsed parsed) {
            this.parsed = parsed == null ? parse("") : parsed;
        }
    }

    static final class Comparison {
        final List<Signal> newSignals;
        final List<Signal> baselineSignals;
        final List<Signal> newFatal;
        final boolean abort;
        final String summaryZh;

        private Comparison(List<Signal> newSignals, List<Signal> baselineSignals,
                           List<Signal> newFatal, boolean abort, String summaryZh) {
            this.newSignals = Collections.unmodifiableList(newSignals);
            this.baselineSignals = Collections.unmodifiableList(baselineSignals);
            this.newFatal = Collections.unmodifiableList(newFatal);
            this.abort = abort;
            this.summaryZh = summaryZh == null ? "" : summaryZh;
        }

        boolean shouldAbort() {
            return abort;
        }
    }

    /** 解析文本并按指纹去重；只做内存操作。 */
    static Parsed parse(String text) {
        Map<String, Signal> map = new LinkedHashMap<>();
        if (text != null && text.length() > 0) {
            String[] lines = text.split("\\r?\\n");
            for (String raw : lines) {
                if (raw == null) continue;
                String line = raw.trim();
                if (line.length() == 0) continue;
                Kind kind = detect(line);
                if (kind == null) continue;
                String fp = fingerprint(kind, line);
                if (fp.length() == 0 || map.containsKey(fp)) continue;
                map.put(fp, new Signal(kind, evidence(line), fp));
            }
        }
        return new Parsed(new ArrayList<>(map.values()), map);
    }

    /**
     * 建立注入前基线。之后用 {@link #compare(Baseline, String)} 只把基线里没有的
     * 信号当作新出现；基线中已有的 panic/avc 不会触发 abort。
     */
    static Baseline takeBaseline(String text) {
        return new Baseline(parse(text));
    }

    static Baseline takeBaseline(Parsed parsed) {
        return new Baseline(parsed);
    }

    static Comparison compare(Baseline baseline, String laterText) {
        return compare(baseline, parse(laterText));
    }

    static Comparison compare(Baseline baseline, Parsed current) {
        Baseline base = baseline == null ? takeBaseline("") : baseline;
        Parsed cur = current == null ? parse("") : current;
        List<Signal> fresh = new ArrayList<>();
        List<Signal> known = new ArrayList<>();
        List<Signal> fatal = new ArrayList<>();
        for (Signal s : cur.signals) {
            if (base.parsed.containsFingerprint(s.fingerprint)) {
                known.add(s);
            } else {
                fresh.add(s);
                if (s.kind.fatal) fatal.add(s);
            }
        }
        boolean abort = !fatal.isEmpty();
        String summary = "新出现 " + fresh.size() + " 条（致命 " + fatal.size() + " 条），基线已知 "
                + base.parsed.size() + " 条，本次共 " + cur.size() + " 条"
                + (abort ? "；建议中止注入" : "；未发现新的致命信号");
        return new Comparison(fresh, known, fatal, abort, summary);
    }

    private static Kind detect(String line) {
        String low = line.toLowerCase(Locale.ROOT);
        if (low.contains("kernel panic") || low.contains("panic - not syncing")) {
            return Kind.KERNEL_PANIC;
        }
        if (low.contains("soft lockup")) return Kind.SOFT_LOCKUP;
        if (low.contains("hard lockup")) return Kind.HARD_LOCKUP;
        if (low.contains("watchdog bite")) return Kind.WATCHDOG_BITE;
        if (low.contains("hung task")
                || BLOCKED.matcher(low).find()
                || (low.contains("blocked for more than") && low.contains("seconds"))) {
            return Kind.HUNG_TASK;
        }
        if (low.contains("avc:") && low.contains("denied")) return Kind.AVC_DENIED;
        if (OOPS_WORD.matcher(low).find()
                || low.contains("bug:")
                || low.contains("kernel bug at")
                || low.contains("internal error:")) {
            return Kind.OOPS_BUG;
        }
        return null;
    }

    private static String fingerprint(Kind kind, String line) {
        if (kind == Kind.AVC_DENIED) {
            String s = normalizeLine(line);
            String sctx = group(AVC_SCTX, s);
            String tctx = group(AVC_TCTX, s);
            String tclass = group(AVC_TCLASS, s);
            String perms = permissions(s);
            if (sctx.length() > 0 || tctx.length() > 0 || tclass.length() > 0) {
                return "AVC|" + sctx + "|" + tctx + "|" + tclass + "|" + perms;
            }
        }
        return kind.code + "|" + normalizeLine(line);
    }

    private static String normalizeLine(String line) {
        String s = line == null ? "" : line.trim();
        s = LEVEL.matcher(s).replaceFirst("");
        s = TIMESTAMP.matcher(s).replaceFirst("");
        s = AUDIT_TIME.matcher(s).replaceFirst("");
        return s.replaceAll("\\s+", " ").trim();
    }

    private static String group(Pattern p, String s) {
        Matcher m = p.matcher(s);
        return m.find() ? m.group(1) : "";
    }

    private static String permissions(String s) {
        int l = s.indexOf('{');
        int r = s.indexOf('}', l + 1);
        if (l < 0 || r <= l) return "";
        String body = s.substring(l + 1, r).trim();
        if (body.length() == 0) return "";
        String[] parts = body.split("\\s+");
        Arrays.sort(parts);
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.length() == 0) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(p);
        }
        return sb.toString();
    }

    private static String evidence(String line) {
        String s = normalizeLine(line);
        if (s.length() > MAX_EVIDENCE) s = s.substring(0, MAX_EVIDENCE) + "…";
        return s;
    }

    // ------------------------------------------------------------------ 运行时只读采集

    static final class CommandResult {
        final int code;
        final String out;
        final boolean timedOut;

        CommandResult(int code, String out, boolean timedOut) {
            this.code = code;
            this.out = out == null ? "" : out;
            this.timedOut = timedOut;
        }

        boolean ok() {
            return !timedOut && code == 0;
        }
    }

    /** 由调用方接现有逻辑通道（如 RootBridge/ShizukuBridge）；本类只传固定命令。 */
    interface CommandRunner {
        CommandResult run(String command, int timeoutMs);
    }

    enum ReadState { OK, EMPTY, MISSING, UNREADABLE, ERROR }

    static final class SourceRead {
        final String source;
        final String command;
        final ReadState state;
        final String text;
        final String note;

        SourceRead(String source, String command, ReadState state, String text, String note) {
            this.source = source == null ? "" : source;
            this.command = command == null ? "" : command;
            this.state = state == null ? ReadState.ERROR : state;
            this.text = text == null ? "" : text;
            this.note = note == null ? "" : note;
        }

        boolean readable() {
            return state == ReadState.OK || state == ReadState.EMPTY;
        }

        String stateZh() {
            switch (state) {
                case OK: return "可读";
                case EMPTY: return "可读但为空";
                case MISSING: return "不存在";
                case UNREADABLE: return "不可读";
                default: return "读取错误";
            }
        }
    }

    /** 把一次命令结果归类成可读/不可读；权限不足必须落到 UNREADABLE，不能当成空日志。 */
    static SourceRead classify(String source, String command, CommandResult r) {
        if (r == null) {
            return new SourceRead(source, command, ReadState.ERROR, "", "通道没有返回结果");
        }
        if (r.timedOut) {
            return new SourceRead(source, command, ReadState.ERROR, "", "读取超时");
        }
        String out = r.out == null ? "" : r.out;
        String low = out.toLowerCase(Locale.ROOT);
        if (containsAny(low, DENIED_MARKERS)) {
            return new SourceRead(source, command, ReadState.UNREADABLE, "", "权限不足或内核限制（" + out.trim() + "）");
        }
        if (containsAny(low, MISSING_MARKERS)) {
            return new SourceRead(source, command, ReadState.MISSING, "", "文件或命令不存在");
        }
        if (r.code != 0) {
            return new SourceRead(source, command, ReadState.UNREADABLE, "",
                    "退出码 " + r.code + (out.trim().length() > 0 ? "（" + out.trim() + "）" : "（无权限或不可读）"));
        }
        if (out.trim().length() == 0) {
            return new SourceRead(source, command, ReadState.EMPTY, "", "可读但内容为空");
        }
        return new SourceRead(source, command, ReadState.OK, out, "");
    }

    private static boolean containsAny(String low, String[] markers) {
        for (String m : markers) if (low.contains(m)) return true;
        return false;
    }

    static List<SourceRead> readSources(CommandRunner runner, int timeoutMs) {
        List<SourceRead> reads = new ArrayList<>();
        if (runner == null) return reads;
        for (int i = 0; i < SOURCE_COMMANDS.length; i++) {
            String name = i < SOURCE_NAMES.length ? SOURCE_NAMES[i] : ("源 " + i);
            String cmd = SOURCE_COMMANDS[i];
            try {
                CommandResult r = runner.run(cmd, timeoutMs);
                reads.add(classify(name, cmd, r));
            } catch (Throwable t) {
                String msg = t.getClass().getSimpleName();
                if (t.getMessage() != null && t.getMessage().length() > 0) msg += "：" + t.getMessage();
                reads.add(new SourceRead(name, cmd, ReadState.ERROR, "", "通道异常（" + msg + "）"));
            }
        }
        return reads;
    }

    private static String combineText(List<SourceRead> reads) {
        StringBuilder sb = new StringBuilder();
        if (reads == null) return "";
        for (SourceRead r : reads) {
            if (r == null || !r.readable()) continue;
            if (r.text.length() == 0) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(r.text);
        }
        return sb.toString();
    }

    static final class BaselineCapture {
        final Baseline baseline;
        final List<SourceRead> reads;

        BaselineCapture(Baseline baseline, List<SourceRead> reads) {
            this.baseline = baseline == null ? takeBaseline("") : baseline;
            this.reads = Collections.unmodifiableList(new ArrayList<>(reads == null
                    ? Collections.<SourceRead>emptyList() : reads));
        }

        boolean hasReadableSource() {
            for (SourceRead r : reads) if (r.readable()) return true;
            return false;
        }

        int readableSources() {
            int n = 0;
            for (SourceRead r : reads) if (r.readable()) n++;
            return n;
        }
    }

    /** 注入前调用一次：读取可读内核日志并建立基线；全部不可读时 hasReadableSource()=false。 */
    static BaselineCapture captureBaseline(CommandRunner runner, int timeoutMs) {
        List<SourceRead> reads = readSources(runner, timeoutMs);
        return new BaselineCapture(takeBaseline(parse(combineText(reads))), reads);
    }

    static final class Snapshot {
        final List<SourceRead> reads;
        final int readableSources;
        final int totalSources;
        final boolean baselineReady;
        final Comparison lastComparison;
        final int polls;
        final long updatedAt;

        Snapshot(List<SourceRead> reads, boolean baselineReady, Comparison lastComparison,
                 int polls, long updatedAt) {
            this.reads = Collections.unmodifiableList(new ArrayList<>(reads == null
                    ? Collections.<SourceRead>emptyList() : reads));
            int n = 0;
            for (SourceRead r : this.reads) if (r.readable()) n++;
            this.readableSources = n;
            this.totalSources = this.reads.size();
            this.baselineReady = baselineReady;
            this.lastComparison = lastComparison;
            this.polls = polls;
            this.updatedAt = updatedAt;
        }

        /** 只有至少一个源真正可读时才算监控生效；权限不足时必须为 false。 */
        boolean monitoringEffective() {
            return baselineReady && readableSources > 0;
        }

        boolean shouldAbort() {
            return lastComparison != null && lastComparison.shouldAbort();
        }

        String unreadableSourcesZh() {
            StringBuilder sb = new StringBuilder();
            for (SourceRead r : reads) {
                if (r.readable()) continue;
                if (sb.length() > 0) sb.append("；");
                sb.append(r.source).append("=").append(r.stateZh());
                if (r.note.length() > 0) sb.append("（").append(r.note).append("）");
            }
            return sb.toString();
        }

        String summaryZh() {
            StringBuilder sb = new StringBuilder();
            if (!baselineReady) {
                sb.append("尚未建立基线。");
            } else if (!monitoringEffective()) {
                sb.append("不可读：没有可读的内核日志源（可读 ").append(readableSources).append("/")
                        .append(totalSources).append("），不能声称监控有效。");
                String unread = unreadableSourcesZh();
                if (unread.length() > 0) sb.append(" ").append(unread);
            } else {
                sb.append("只读内核日志采样中：可读源 ").append(readableSources).append("/")
                        .append(totalSources).append("，已采样 ").append(polls).append(" 次。");
                if (lastComparison != null) sb.append(lastComparison.summaryZh).append("。");
                String partialUnread = unreadableSourcesZh();
                if (partialUnread.length() > 0) sb.append(" 不可读源：").append(partialUnread).append("。");
            }
            sb.append("\n").append(LIMITATIONS_ZH);
            return sb.toString();
        }
    }

    interface Listener {
        void onPoll(Snapshot snapshot);
    }

    /**
     * 固定周期的只读采样器。先 captureBaseline() 建立基线，再 startWithBaseline()；
     * 每个周期经 CommandRunner 读取固定只读命令并比较。stop() 可取消，线程为守护线程。
     */
    static final class Sampler {
        private final CommandRunner runner;
        private final long periodMs;
        private final int timeoutMs;
        private final Object lock = new Object();
        private final AtomicInteger polls = new AtomicInteger();
        private final Baseline[] baseline = new Baseline[1];
        private boolean baselineReady;
        private volatile boolean running;
        private Thread thread;
        private volatile Snapshot snapshot;
        private volatile Listener listener;

        Sampler(CommandRunner runner) {
            this(runner, 2000L, SOURCE_TIMEOUT_MS);
        }

        Sampler(CommandRunner runner, long periodMs) {
            this(runner, periodMs, SOURCE_TIMEOUT_MS);
        }

        Sampler(CommandRunner runner, long periodMs, int timeoutMs) {
            this.runner = runner;
            this.periodMs = Math.max(20L, periodMs);
            this.timeoutMs = Math.max(500, timeoutMs);
        }

        /** 读取一次并建立基线；可由调用方在 INJECT 之前调用并保存结果。 */
        BaselineCapture takeBaseline() {
            List<SourceRead> reads = readSources(runner, timeoutMs);
            Baseline b = KernelPulse.takeBaseline(parse(combineText(reads)));
            synchronized (lock) {
                baseline[0] = b;
                baselineReady = true;
            }
            return new BaselineCapture(b, reads);
        }

        void start(Listener l) {
            startInternal(null, l);
        }

        /** 使用注入前 captureBaseline() 的结果作为基线，注入期间开始周期比较。 */
        void startWithBaseline(Baseline b, Listener l) {
            startInternal(b, l);
        }

        private void startInternal(Baseline b, Listener l) {
            Thread t;
            synchronized (lock) {
                if (running) return;
                running = true;
                listener = l;
                if (b != null) {
                    baseline[0] = b;
                    baselineReady = true;
                }
                t = new Thread(new Runnable() {
                    public void run() {
                        runLoop();
                    }
                }, "KernelPulse-sampler");
                t.setDaemon(true);
                thread = t;
            }
            t.start();
        }

        private void runLoop() {
            try {
                poll();
                while (running) {
                    try {
                        Thread.sleep(periodMs);
                    } catch (InterruptedException e) {
                        break;
                    }
                    if (!running) break;
                    poll();
                }
            } finally {
                running = false;
            }
        }

        /** 立即采样一次；若还没有基线，则本次只建立基线并返回无新信号的比较结果。 */
        Comparison poll() {
            List<SourceRead> reads = readSources(runner, timeoutMs);
            Parsed parsed = parse(combineText(reads));
            Comparison cmp;
            Snapshot snap;
            synchronized (lock) {
                if (!baselineReady || baseline[0] == null) {
                    baseline[0] = KernelPulse.takeBaseline(parsed);
                    baselineReady = true;
                    cmp = noChange("基线已建立：已知信号 " + parsed.size() + " 条");
                } else {
                    cmp = KernelPulse.compare(baseline[0], parsed);
                }
                snap = new Snapshot(reads, baselineReady, cmp, polls.incrementAndGet(),
                        System.currentTimeMillis());
                snapshot = snap;
            }
            Listener l = listener;
            if (l != null) {
                try {
                    l.onPoll(snap);
                } catch (Throwable ignored) {}
            }
            return cmp;
        }

        void stop() {
            Thread t;
            synchronized (lock) {
                running = false;
                t = thread;
                thread = null;
            }
            if (t != null) {
                t.interrupt();
                if (t != Thread.currentThread()) {
                    try {
                        t.join(1500L);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }

        boolean isRunning() {
            return running;
        }

        Snapshot snapshot() {
            synchronized (lock) {
                return snapshot;
            }
        }
    }

    private static Comparison noChange(String msg) {
        List<Signal> none = Collections.emptyList();
        return new Comparison(new ArrayList<Signal>(none), new ArrayList<Signal>(none),
                new ArrayList<Signal>(none), false, msg);
    }
}
