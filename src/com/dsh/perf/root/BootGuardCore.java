package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.List;

/**
 * Boot Guard 的纯逻辑状态机，不依赖 Android。
 *
 * <p>状态含义：每次收到 BOOT_COMPLETED 先写入一条“待定启动”。约 2.5 分钟后由
 * AlarmManager 发出的显式广播把当前启动标记为“稳定”，此时才清零连续失败计数。
 * 下一次启动时，如果上一条记录仍然待定且 boot_id 不同，则计一次失败。连续失败达到
 * 阈值时给出“建议安全模式”状态；本类自身不自动重启、不卸载/禁用模块、不改系统设置，
 * 只额外提供“最近安装模块禁用建议”的纯逻辑判定，是否执行由 Android 侧调用方决定。</p>
 *
 * <p>局限：真正卡在开机早期、连 BOOT_COMPLETED 都到不了的 bootloop 不会产生新记录；
 * 这种记录只能在下一次成功开机时读取并计数。Alarm 在部分系统/省电策略下也可能
 * 永不触发或延迟。</p>
 */
final class BootGuardCore {
    static final int DEFAULT_FAILURE_THRESHOLD = 3;
    static final int MAX_FAILURES = 999;
    static final int MAX_RECORDS = 20;

    static final class Record {
        final String bootId;
        final long at;
        final boolean previousPending;
        final boolean countedFailure;
        final int failuresAfter;
        String result;

        Record(String bootId, long at, boolean previousPending,
               boolean countedFailure, int failuresAfter, String result) {
            this.bootId = bootId == null ? "" : bootId;
            this.at = at;
            this.previousPending = previousPending;
            this.countedFailure = countedFailure;
            this.failuresAfter = failuresAfter;
            this.result = result == null ? "" : result;
        }

        Record copy() {
            return new Record(bootId, at, previousPending, countedFailure,
                    failuresAfter, result);
        }
    }

    static final class State {
        String pendingBootId = "";
        long pendingAt;
        boolean pendingPreviousPending;
        int consecutiveFailures;
        String lastStableBootId = "";
        long lastStableAt;
        String lastBootId = "";
        long lastBootAt;
        String lastResult = "";
        /** 最近一次达到阈值时建议/记录的“最近安装模块”id；空表示没有。只存本地。 */
        String lastDisableSuggestedModule = "";
        long lastDisableSuggestedAt;
        final List<Record> records = new ArrayList<Record>();

        State copy() {
            State s = new State();
            s.pendingBootId = pendingBootId;
            s.pendingAt = pendingAt;
            s.pendingPreviousPending = pendingPreviousPending;
            s.consecutiveFailures = consecutiveFailures;
            s.lastStableBootId = lastStableBootId;
            s.lastStableAt = lastStableAt;
            s.lastBootId = lastBootId;
            s.lastBootAt = lastBootAt;
            s.lastResult = lastResult;
            s.lastDisableSuggestedModule = lastDisableSuggestedModule;
            s.lastDisableSuggestedAt = lastDisableSuggestedAt;
            for (Record r : records) if (r != null) s.records.add(r.copy());
            return s;
        }
    }

    static final class Step {
        final State state;
        /** 本次是否新增了一条启动记录（同一 boot 的重复广播不算）。 */
        final boolean bootRecorded;
        /** 本次是否因为上一条待定启动而计了一次失败。 */
        final boolean failureCounted;
        /** 本次是否真正完成了“启动稳定”标记。 */
        final boolean stable;
        /** 是否是同一 boot_id 的重复 BOOT_COMPLETED。 */
        final boolean duplicate;
        final String message;

        Step(State state, boolean bootRecorded, boolean failureCounted,
             boolean stable, boolean duplicate, String message) {
            this.state = state;
            this.bootRecorded = bootRecorded;
            this.failureCounted = failureCounted;
            this.stable = stable;
            this.duplicate = duplicate;
            this.message = message == null ? "" : message;
        }
    }

    /**
     * 连续失败达到阈值时的“禁用最近安装模块”建议。
     *
     * <p>这里只做纯逻辑判断，不写 /data/adb/modules，也不声称已禁用。只有调用方明确
     * 开启自动禁用、模块 id 合法、rootAvailable=true 且满足阈值时，autoAttemptAllowed 才为 true；
     * 调用方仍须使用可撤销的 disable 标记、记审计日志并保留撤销记录。</p>
     */
    static final class DisableAdvice {
        final boolean thresholdReached;
        final boolean candidateAvailable;
        final boolean suggested;
        final boolean autoAttemptAllowed;
        final String moduleId;
        final String message;

        DisableAdvice(boolean thresholdReached, boolean candidateAvailable, boolean suggested,
                      boolean autoAttemptAllowed, String moduleId, String message) {
            this.thresholdReached = thresholdReached;
            this.candidateAvailable = candidateAvailable;
            this.suggested = suggested;
            this.autoAttemptAllowed = autoAttemptAllowed;
            this.moduleId = moduleId == null ? "" : moduleId;
            this.message = message == null ? "" : message;
        }
    }

    private BootGuardCore() {}

    static State fresh() {
        return new State();
    }

    static State copy(State s) {
        return s == null ? fresh() : s.copy();
    }

    /**
     * 记录一次启动。只有 boot_id 非空才记录；无法读取 boot_id 时不动状态，
     * 以免把同一启动误判成多次失败。
     */
    static Step beginBoot(State previous, String bootId, long now) {
        State s = copy(previous);
        String id = bootId == null ? "" : bootId.trim();
        if (id.length() == 0) {
            String msg = "无法读取 boot_id，未记录本次启动";
            s.lastResult = msg;
            return new Step(s, false, false, false, false, msg);
        }
        if (id.equals(s.lastBootId)) {
            // BOOT_COMPLETED 可能因 LOCKED_BOOT_COMPLETED/系统重发而重复到达。
            // 同一启动不重复计数，仍在待定时刷新待定时间（若进程在，alarm 会重新安排）。
            if (id.equals(s.pendingBootId)) s.pendingAt = now;
            String msg = "同一启动的重复广播，未重复记录，也未计失败";
            s.lastResult = msg;
            return new Step(s, false, false, false, true, msg);
        }

        boolean prevPending = s.pendingBootId.length() > 0;
        boolean failure = prevPending;
        if (failure) {
            s.consecutiveFailures = Math.min(MAX_FAILURES, s.consecutiveFailures + 1);
        }
        s.pendingBootId = id;
        s.pendingAt = now;
        s.pendingPreviousPending = prevPending;
        s.lastBootId = id;
        s.lastBootAt = now;
        s.records.add(new Record(id, now, prevPending, failure,
                s.consecutiveFailures, "pending"));
        trim(s.records);
        String msg;
        if (failure) {
            msg = "上一次待定启动未完成稳定标记，计一次失败；当前连续失败 "
                    + s.consecutiveFailures + " 次";
        } else {
            msg = "已记录待定启动，等待稳定标记";
        }
        s.lastResult = msg;
        return new Step(s, true, failure, false, false, msg);
    }

    /**
     * 处理“启动稳定”广播。只有广播中的 boot_id 与当前待定记录一致才成功；
     * 旧启动的残留广播、没有待定记录或重复广播都不会改变状态。
     */
    static Step markStable(State previous, String bootId, long now) {
        State s = copy(previous);
        String id = bootId == null ? "" : bootId.trim();
        if (id.length() == 0) {
            String msg = "无法读取 boot_id，未标记启动稳定";
            return new Step(s, false, false, false, false, msg);
        }
        if (s.pendingBootId.length() == 0) {
            String msg = "没有待定启动记录，忽略稳定广播";
            return new Step(s, false, false, false, false, msg);
        }
        if (!s.pendingBootId.equals(id)) {
            String msg = "稳定广播属于旧启动，已忽略";
            return new Step(s, false, false, false, false, msg);
        }
        s.pendingBootId = "";
        s.pendingAt = 0L;
        s.pendingPreviousPending = false;
        s.consecutiveFailures = 0;
        s.lastStableBootId = id;
        s.lastStableAt = now;
        for (int i = s.records.size() - 1; i >= 0; i--) {
            Record r = s.records.get(i);
            if (r != null && id.equals(r.bootId)) {
                r.result = "stable";
                break;
            }
        }
        String msg = "启动稳定标记成功，连续失败计数清零";
        s.lastResult = msg;
        return new Step(s, false, false, true, false, msg);
    }

    /** 当前状态 + 最近安装模块 id -> 禁止/建议/自动禁用判定；纯逻辑，不访问设备。 */
    static DisableAdvice disableAdvice(State s, String recentModuleId, int threshold,
                                       boolean autoDisableEnabled, boolean rootAvailable) {
        int n = threshold <= 0 ? DEFAULT_FAILURE_THRESHOLD : threshold;
        int failures = s == null ? 0 : s.consecutiveFailures;
        boolean reached = failures >= n;
        String id = recentModuleId == null ? "" : recentModuleId.trim();
        boolean candidate = id.length() > 0;
        boolean valid = isValidModuleId(id);
        boolean suggested = reached && candidate;
        boolean auto = suggested && valid && autoDisableEnabled && rootAvailable;
        String msg;
        if (!reached) {
            msg = "连续失败 " + failures + " 次，未达到阈值 " + n + "；不给出模块禁用建议。";
        } else if (!candidate) {
            msg = "连续失败已达阈值 " + n + "，但没有最近安装模块记录；只建议安全模式，无法给出具体禁用目标。";
        } else if (!valid) {
            msg = "连续失败已达阈值 " + n + "，但最近安装记录中的模块 id 不合法；"
                    + "拒绝自动禁用，仅提示人工检查。";
        } else if (!autoDisableEnabled) {
            msg = "连续失败已达阈值 " + n + "：建议禁用最近安装的模块 " + id
                    + "（仅建议，未修改 /data/adb/modules）。";
        } else if (!rootAvailable) {
            msg = "连续失败已达阈值 " + n + "：建议禁用最近安装的模块 " + id
                    + "；自动禁用已开启但当前没有 Root 通道，只记录并提示，未修改 /data/adb/modules。";
        } else {
            msg = "连续失败已达阈值 " + n + "：将在安全模式保护下尝试禁用最近安装的模块 " + id
                    + "（只写 disable 标记，不删文件；可撤销并记审计）。";
        }
        return new DisableAdvice(reached, candidate, suggested, auto, id, msg);
    }

    /** 记录一次“建议禁用最近安装模块”；空/非法 id 不记录，避免污染后续提示。 */
    static State recordDisableSuggestion(State previous, String moduleId, long now) {
        State s = copy(previous);
        String id = moduleId == null ? "" : moduleId.trim();
        if (isValidModuleId(id)) {
            s.lastDisableSuggestedModule = id;
            s.lastDisableSuggestedAt = now;
        }
        return s;
    }

    private static boolean isValidModuleId(String id) {
        if (id == null || id.length() < 2 || id.length() > 64) return false;
        char c0 = id.charAt(0);
        if (!((c0 >= 'A' && c0 <= 'Z') || (c0 >= 'a' && c0 <= 'z') || (c0 >= '0' && c0 <= '9'))) return false;
        for (int i = 1; i < id.length(); i++) {
            char c = id.charAt(i);
            if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '_' || c == '-')) return false;
        }
        return id.indexOf("..") < 0;
    }

    static boolean safeModeSuggested(State s, int threshold) {
        if (s == null) return false;
        int n = threshold <= 0 ? DEFAULT_FAILURE_THRESHOLD : threshold;
        return s.consecutiveFailures >= n;
    }

    static int clampThreshold(int threshold) {
        if (threshold < 1) return 1;
        if (threshold > 10) return 10;
        return threshold;
    }

    static int recentFailureCount(State s) {
        return s == null ? 0 : s.consecutiveFailures;
    }

    static List<Record> recentRecords(State s) {
        List<Record> out = new ArrayList<Record>();
        if (s == null) return out;
        for (Record r : s.records) if (r != null) out.add(r.copy());
        return out;
    }

    private static void trim(List<Record> records) {
        while (records.size() > MAX_RECORDS) records.remove(0);
    }
}
