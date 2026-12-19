package com.dsh.perf.root;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Root 通道热备/自动重连的纯逻辑核心。
 *
 * <p>它只做三件事：按配置顺序探测通道、根据<b>可用性</b>选出主通道、把结果和切换事件
 * 持久化到注入的 {@link StateStore}。它不执行 shell、不调用 exploit、不假设重启后恢复。
 * 推荐顺序：自建 rootd → Shizuku shell su → 直接 su；Shizuku shell(uid 2000) 只是在
 * 没有 Root 时的降级观察通道，不能当 Root 通道使用。</p>
 *
 * <p>探测结果区分 {@link ProbeStatus#UNAVAILABLE}（通道本身连不上/没授权/没有 su）
 * 和 {@link ProbeStatus#COMMAND_FAILED}（通道已接通，但探测命令失败或超时）。前者是
 * 通道不可用，后者只是命令失败，不能据此把通道标成不可用；切换只改变后续命令选用的
 * 主通道，不会把已经发出去的非幂等命令重放到另一条通道（那由
 * RootBridge.runRootOnce 的 EXEC_START_MARKER 语义保证）。</p>
 */
public final class ChannelSupervisor {
    public enum Channel {
        ROOTD("自建 rootd", true),
        SHIZUKU_SU("Shizuku shell su", true),
        DIRECT_SU("直接 su", true),
        SHIZUKU_SHELL("Shizuku shell(uid 2000)", false),
        NONE("无可用通道", false);

        private final String label;
        private final boolean rootCapable;

        Channel(String label, boolean rootCapable) {
            this.label = label;
            this.rootCapable = rootCapable;
        }

        public String label() {
            return label;
        }

        /** Root 执行通道；Shizuku shell 是降级通道，不算 Root。 */
        public boolean isRootCapable() {
            return rootCapable;
        }

        static Channel parse(String value, Channel fallback) {
            if (value == null) return fallback;
            for (Channel c : Channel.values()) {
                if (c.name().equals(value.trim())) return c;
            }
            return fallback;
        }
    }

    public enum ProbeStatus {
        /** 通道成功执行了无害探测命令。 */
        AVAILABLE,
        /** 通道本身不可用：没安装/没授权/没 su/连接失败。 */
        UNAVAILABLE,
        /** 通道已接通，但探测命令返回非零或超时；不能据此判定通道不可用。 */
        COMMAND_FAILED,
        /** 尚未探测或结果未知。 */
        UNKNOWN
    }

    public static final class ProbeResult {
        public final ProbeStatus status;
        public final String detail;

        private ProbeResult(ProbeStatus status, String detail) {
            this.status = status == null ? ProbeStatus.UNKNOWN : status;
            this.detail = detail == null ? "" : detail;
        }

        public static ProbeResult available(String detail) {
            return new ProbeResult(ProbeStatus.AVAILABLE, detail);
        }

        public static ProbeResult unavailable(String detail) {
            return new ProbeResult(ProbeStatus.UNAVAILABLE, detail);
        }

        public static ProbeResult commandFailed(String detail) {
            return new ProbeResult(ProbeStatus.COMMAND_FAILED, detail);
        }

        public static ProbeResult unknown(String detail) {
            return new ProbeResult(ProbeStatus.UNKNOWN, detail);
        }

        public boolean isUsable() {
            return status == ProbeStatus.AVAILABLE || status == ProbeStatus.COMMAND_FAILED;
        }

        @Override
        public String toString() {
            return status + (detail.length() == 0 ? "" : "(" + detail + ")");
        }
    }

    /** 可注入的可用性探测回调；纯 JVM 测试用假实现，生产实现走真实通道。 */
    public interface Probe {
        ProbeResult probe(Channel channel);
    }

    /** 持久化后端；生产用 SharedPreferences，测试用内存实现。 */
    public interface StateStore {
        String load();

        void save(String state);
    }

    public static final class MemoryStore implements StateStore {
        private String state;

        @Override
        public String load() {
            return state;
        }

        @Override
        public void save(String state) {
            this.state = state;
        }
    }

    public static final class Config {
        private final List<Channel> order;
        private final int historyLimit;

        public Config() {
            this(defaultOrder(), 30);
        }

        public Config(List<Channel> order, int historyLimit) {
            if (order == null || order.isEmpty()) {
                throw new IllegalArgumentException("channel order must not be empty");
            }
            List<Channel> copy = new ArrayList<Channel>(order.size());
            for (Channel c : order) {
                if (c == null || c == Channel.NONE) {
                    throw new IllegalArgumentException("channel order contains null/NONE");
                }
                if (copy.contains(c)) {
                    throw new IllegalArgumentException("duplicate channel: " + c);
                }
                copy.add(c);
            }
            this.order = Collections.unmodifiableList(copy);
            this.historyLimit = Math.max(0, Math.min(200, historyLimit));
        }

        public static List<Channel> defaultOrder() {
            List<Channel> list = new ArrayList<Channel>();
            list.add(Channel.ROOTD);
            list.add(Channel.SHIZUKU_SU);
            list.add(Channel.DIRECT_SU);
            list.add(Channel.SHIZUKU_SHELL);
            return list;
        }

        public List<Channel> order() {
            return order;
        }

        public int historyLimit() {
            return historyLimit;
        }
    }

    /** 一次 tick 的结果；只描述探测/选择，不包含任何命令执行。 */
    public static final class Plan {
        public final long timestamp;
        public final Channel primary;
        public final Channel previousPrimary;
        public final boolean switched;
        public final boolean anyRootUsable;
        public final boolean allRootUnavailable;
        private final Map<Channel, ProbeResult> results;

        private Plan(long timestamp, Channel primary, Channel previousPrimary,
                     boolean switched, Map<Channel, ProbeResult> results) {
            this.timestamp = timestamp;
            this.primary = primary == null ? Channel.NONE : primary;
            this.previousPrimary = previousPrimary == null ? Channel.NONE : previousPrimary;
            this.switched = switched;
            this.results = new EnumMap<Channel, ProbeResult>(Channel.class);
            if (results != null) {
                for (Map.Entry<Channel, ProbeResult> e : results.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        this.results.put(e.getKey(), e.getValue());
                    }
                }
            }
            boolean usable = false;
            for (Channel c : Channel.values()) {
                if (c.isRootCapable()) {
                    ProbeResult r = this.results.get(c);
                    if (r != null && r.isUsable()) {
                        usable = true;
                        break;
                    }
                }
            }
            this.anyRootUsable = usable;
            this.allRootUnavailable = !usable;
        }

        public ProbeResult result(Channel channel) {
            if (channel == null) return null;
            return results.get(channel);
        }

        public ProbeStatus status(Channel channel) {
            ProbeResult r = result(channel);
            return r == null ? ProbeStatus.UNKNOWN : r.status;
        }
    }

    private final Config config;
    private final Probe probe;
    private final StateStore store;
    private final EnumMap<Channel, ProbeStatus> statuses =
            new EnumMap<Channel, ProbeStatus>(Channel.class);
    private final EnumMap<Channel, Integer> failures =
            new EnumMap<Channel, Integer>(Channel.class);
    private final EnumMap<Channel, Integer> commandFailures =
            new EnumMap<Channel, Integer>(Channel.class);
    private final EnumMap<Channel, Long> lastProbeAt =
            new EnumMap<Channel, Long>(Channel.class);
    private final EnumMap<Channel, Long> lastSuccessAt =
            new EnumMap<Channel, Long>(Channel.class);
    private final EnumMap<Channel, Long> lastCommandAt =
            new EnumMap<Channel, Long>(Channel.class);
    private final EnumMap<Channel, Boolean> lastCommandOk =
            new EnumMap<Channel, Boolean>(Channel.class);
    private final EnumMap<Channel, String> details =
            new EnumMap<Channel, String>(Channel.class);
    private final List<String> switchEvents = new ArrayList<String>();

    private Channel primary = Channel.NONE;
    private boolean initialized;

    public ChannelSupervisor(Config config, Probe probe, StateStore store) {
        this.config = config == null ? new Config() : config;
        this.probe = probe;
        this.store = store;
        for (Channel c : Channel.values()) {
            if (c == Channel.NONE) continue;
            statuses.put(c, ProbeStatus.UNKNOWN);
            failures.put(c, 0);
            commandFailures.put(c, 0);
            lastProbeAt.put(c, 0L);
            lastSuccessAt.put(c, 0L);
            lastCommandAt.put(c, 0L);
            lastCommandOk.put(c, Boolean.FALSE);
            details.put(c, "");
        }
        loadState();
    }

    /**
     * 探测所有已配置通道、选出主通道并持久化。切换只影响之后执行的命令选择，
     * 不会重放本次 tick 之前的任何命令。
     */
    public synchronized Plan tick(long now) {
        EnumMap<Channel, ProbeResult> results = new EnumMap<Channel, ProbeResult>(Channel.class);
        for (Channel c : config.order()) {
            ProbeResult r;
            try {
                r = probe == null ? ProbeResult.unavailable("probe missing") : probe.probe(c);
            } catch (Throwable t) {
                r = ProbeResult.unavailable("probe exception: " + t.getClass().getSimpleName());
            }
            if (r == null) r = ProbeResult.unavailable("probe returned null");
            results.put(c, r);
            applyProbe(c, r, now);
        }

        Channel healthyRoot = null;
        Channel degradedRoot = null;
        Channel healthyOther = null;
        Channel degradedOther = null;
        for (Channel c : config.order()) {
            ProbeStatus s = statuses.get(c);
            if (c.isRootCapable()) {
                if (healthyRoot == null && s == ProbeStatus.AVAILABLE) healthyRoot = c;
                if (degradedRoot == null && s == ProbeStatus.COMMAND_FAILED) degradedRoot = c;
            } else {
                if (healthyOther == null && s == ProbeStatus.AVAILABLE) healthyOther = c;
                if (degradedOther == null && s == ProbeStatus.COMMAND_FAILED) degradedOther = c;
            }
        }
        // Root 通道永远优先于降级 shell；即使 Root 探测命令失败，也不把 shell 当主通道。
        Channel selected = healthyRoot != null ? healthyRoot
                : (degradedRoot != null ? degradedRoot
                : (healthyOther != null ? healthyOther
                : (degradedOther != null ? degradedOther : Channel.NONE)));

        Channel previous = primary;
        boolean initializedBefore = initialized;
        boolean changed = selected != previous;
        boolean switched = changed && (initializedBefore || previous != Channel.NONE);
        if (switched) {
            recordSwitch(now, previous, selected, switchReason(previous, selected));
        }
        if (changed) {
            primary = selected;
        }
        initialized = true;
        persist();
        return new Plan(now, primary, previous, switched, results);
    }

    /**
     * 记录一次真实命令结果。命令失败只累计 commandFailures / 最近命令状态，不会把
     * 通道标成 UNAVAILABLE，也不会触发切换；是否切换只由下次 tick 的通道探测决定。
     */
    public synchronized void recordCommandResult(Channel channel, boolean success,
                                                 String detail, long now) {
        if (channel == null || channel == Channel.NONE) {
            return;
        }
        int count = commandFailures.containsKey(channel) ? commandFailures.get(channel) : 0;
        commandFailures.put(channel, success ? 0 : count + 1);
        lastCommandAt.put(channel, now);
        lastCommandOk.put(channel, Boolean.valueOf(success));
        details.put(channel, sanitize(detail, 200));
        persist();
    }

    private void applyProbe(Channel channel, ProbeResult result, long now) {
        ProbeStatus s = result.status == null ? ProbeStatus.UNKNOWN : result.status;
        statuses.put(channel, s);
        lastProbeAt.put(channel, now);
        details.put(channel, sanitize(result.detail, 200));
        int count = failures.containsKey(channel) ? failures.get(channel) : 0;
        if (s == ProbeStatus.AVAILABLE) {
            failures.put(channel, 0);
            lastSuccessAt.put(channel, now);
        } else if (s == ProbeStatus.UNAVAILABLE || s == ProbeStatus.COMMAND_FAILED) {
            failures.put(channel, count + 1);
        }
    }

    private String switchReason(Channel previous, Channel selected) {
        if (selected == Channel.NONE) return "no channel available";
        if (previous == Channel.NONE) return "channel available after outage";
        ProbeStatus s = statuses.get(previous);
        if (s == ProbeStatus.UNAVAILABLE) return "primary unavailable";
        if (s == ProbeStatus.COMMAND_FAILED) return "primary command failed";
        return "higher-priority channel available";
    }

    private void recordSwitch(long now, Channel from, Channel to, String reason) {
        if (config.historyLimit() <= 0) return;
        switchEvents.add(now + "|" + from.name() + "|" + to.name() + "|"
                + sanitize(reason, 160));
        while (switchEvents.size() > config.historyLimit()) {
            switchEvents.remove(0);
        }
    }

    public synchronized Channel primary() {
        return primary;
    }

    public synchronized ProbeStatus status(Channel channel) {
        if (channel == null || channel == Channel.NONE) return ProbeStatus.UNKNOWN;
        ProbeStatus s = statuses.get(channel);
        return s == null ? ProbeStatus.UNKNOWN : s;
    }

    public synchronized int failures(Channel channel) {
        Integer v = channel == null ? null : failures.get(channel);
        return v == null ? 0 : v.intValue();
    }

    public synchronized int commandFailures(Channel channel) {
        Integer v = channel == null ? null : commandFailures.get(channel);
        return v == null ? 0 : v.intValue();
    }

    public synchronized long lastProbeAt(Channel channel) {
        Long v = channel == null ? null : lastProbeAt.get(channel);
        return v == null ? 0L : v.longValue();
    }

    public synchronized long lastSuccessAt(Channel channel) {
        Long v = channel == null ? null : lastSuccessAt.get(channel);
        return v == null ? 0L : v.longValue();
    }

    public synchronized long lastCommandAt(Channel channel) {
        Long v = channel == null ? null : lastCommandAt.get(channel);
        return v == null ? 0L : v.longValue();
    }

    public synchronized boolean lastCommandOk(Channel channel) {
        Boolean v = channel == null ? null : lastCommandOk.get(channel);
        return v != null && v.booleanValue();
    }

    public synchronized String detail(Channel channel) {
        String v = channel == null ? null : details.get(channel);
        return v == null ? "" : v;
    }

    public synchronized List<String> switchEvents() {
        return Collections.unmodifiableList(new ArrayList<String>(switchEvents));
    }

    public synchronized boolean initialized() {
        return initialized;
    }

    private void loadState() {
        if (store == null) return;
        String text;
        try {
            text = store.load();
        } catch (Throwable ignored) {
            return;
        }
        if (text == null || text.trim().length() == 0) return;
        try {
            Properties p = new Properties();
            p.load(new StringReader(text));
            primary = Channel.parse(p.getProperty("primary"), Channel.NONE);
            initialized = "true".equals(p.getProperty("initialized"));
            for (Channel c : Channel.values()) {
                if (c == Channel.NONE) continue;
                String key = c.name();
                statuses.put(c, parseStatus(p.getProperty("status." + key),
                        ProbeStatus.UNKNOWN));
                failures.put(c, parseInt(p.getProperty("failures." + key), 0));
                commandFailures.put(c, parseInt(p.getProperty("commandFailures." + key), 0));
                lastProbeAt.put(c, parseLong(p.getProperty("lastProbe." + key), 0L));
                lastSuccessAt.put(c, parseLong(p.getProperty("lastSuccess." + key), 0L));
                lastCommandAt.put(c, parseLong(p.getProperty("lastCommand." + key), 0L));
                lastCommandOk.put(c, "true".equals(p.getProperty("lastCommandOk." + key)));
                details.put(c, sanitize(p.getProperty("detail." + key, ""), 200));
            }
            switchEvents.clear();
            int count = parseInt(p.getProperty("event.count"), 0);
            count = Math.max(0, Math.min(count, 200));
            for (int i = 0; i < count; i++) {
                String ev = p.getProperty("event." + i);
                if (ev != null && ev.length() > 0) switchEvents.add(ev);
            }
            while (switchEvents.size() > config.historyLimit()) {
                switchEvents.remove(0);
            }
        } catch (Throwable ignored) {
            // 损坏的持久化状态当作初始状态，自动探测会重新建立。
        }
    }

    private void persist() {
        if (store == null) return;
        try {
            Properties p = new Properties();
            p.setProperty("primary", primary.name());
            p.setProperty("initialized", initialized ? "true" : "false");
            for (Channel c : Channel.values()) {
                if (c == Channel.NONE) continue;
                String key = c.name();
                p.setProperty("status." + key, statuses.get(c).name());
                p.setProperty("failures." + key, String.valueOf(failures.get(c)));
                p.setProperty("commandFailures." + key,
                        String.valueOf(commandFailures.get(c)));
                p.setProperty("lastProbe." + key, String.valueOf(lastProbeAt.get(c)));
                p.setProperty("lastSuccess." + key, String.valueOf(lastSuccessAt.get(c)));
                p.setProperty("lastCommand." + key, String.valueOf(lastCommandAt.get(c)));
                p.setProperty("lastCommandOk." + key,
                        Boolean.TRUE.equals(lastCommandOk.get(c)) ? "true" : "false");
                p.setProperty("detail." + key, details.get(c));
            }
            p.setProperty("event.count", String.valueOf(switchEvents.size()));
            for (int i = 0; i < switchEvents.size(); i++) {
                p.setProperty("event." + i, switchEvents.get(i));
            }
            StringWriter sw = new StringWriter();
            p.store(sw, null);
            StringBuilder out = new StringBuilder();
            String[] lines = sw.toString().split("\n");
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].startsWith("#")) continue;
                out.append(lines[i]).append('\n');
            }
            store.save(out.toString());
        } catch (Throwable ignored) {
            // 持久化失败不应影响通道选择；下次 tick 会重试保存。
        }
    }

    private static ProbeStatus parseStatus(String value, ProbeStatus fallback) {
        if (value == null) return fallback;
        try {
            return ProbeStatus.valueOf(value.trim());
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static long parseLong(String value, long fallback) {
        try {
            return Long.parseLong(value.trim());
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static String sanitize(String value, int max) {
        if (value == null) return "";
        String s = value.replace('\n', ' ').replace('\r', ' ').replace('|', '/').trim();
        if (s.length() > max) s = s.substring(0, Math.max(0, max - 1)) + "…";
        return s;
    }
}
