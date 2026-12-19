package com.dsh.perf.root;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.EnumMap;

/** 纯 JVM 韧性测试：不联网、不依赖 Android 运行时。 */
public final class ResilienceTest {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testOrderingAndAutoReconnect();
        testCommandFailureIsNotUnavailable();
        testSwitchEventsAndPersistence();
        testRecoveryBackoffAndCap();
        testDaemonDeathClassification();
        System.out.println("passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testOrderingAndAutoReconnect() {
        ChannelSupervisor.Config cfg = new ChannelSupervisor.Config(
                Arrays.asList(ChannelSupervisor.Channel.ROOTD,
                        ChannelSupervisor.Channel.SHIZUKU_SU,
                        ChannelSupervisor.Channel.DIRECT_SU,
                        ChannelSupervisor.Channel.SHIZUKU_SHELL), 10);
        FakeProbe probe = new FakeProbe();
        probe.all(ChannelSupervisor.ProbeResult.available("ok"));
        ChannelSupervisor sup = new ChannelSupervisor(cfg, probe,
                new ChannelSupervisor.MemoryStore());

        ChannelSupervisor.Plan plan = sup.tick(1000L);
        check(plan.primary == ChannelSupervisor.Channel.ROOTD, "默认应选 rootd");
        check(!plan.switched, "首次选择不算切换事件");
        check(sup.switchEvents().isEmpty(), "首次选择不应写切换事件");

        probe.set(ChannelSupervisor.Channel.ROOTD,
                ChannelSupervisor.ProbeResult.unavailable("socket gone"));
        plan = sup.tick(2000L);
        check(plan.primary == ChannelSupervisor.Channel.SHIZUKU_SU, "rootd 失效应切到 Shizuku su");
        check(plan.switched, "失效切换应标记 switched");
        check(sup.switchEvents().size() == 1, "应记录一次切换事件");
        check(sup.switchEvents().get(0).contains("ROOTD|SHIZUKU_SU"),
                "切换事件应包含 from/to");

        probe.all(ChannelSupervisor.ProbeResult.unavailable("down"));
        plan = sup.tick(3000L);
        check(plan.primary == ChannelSupervisor.Channel.NONE, "全部失效应选 NONE");
        check(plan.allRootUnavailable, "全部 Root 通道失效应置 allRootUnavailable");
        check(!plan.anyRootUsable, "allRootUnavailable 时 anyRootUsable 必须为 false");
        check(sup.switchEvents().size() == 2, "切到 NONE 也应记录事件");

        probe.set(ChannelSupervisor.Channel.ROOTD,
                ChannelSupervisor.ProbeResult.available("back"));
        plan = sup.tick(4000L);
        check(plan.primary == ChannelSupervisor.Channel.ROOTD, "rootd 恢复后应自动重连");
        check(sup.switchEvents().size() == 3, "恢复应记录事件");

        probe.all(ChannelSupervisor.ProbeResult.unavailable("no root"));
        probe.set(ChannelSupervisor.Channel.SHIZUKU_SHELL,
                ChannelSupervisor.ProbeResult.available("uid=2000"));
        plan = sup.tick(5000L);
        check(plan.primary == ChannelSupervisor.Channel.SHIZUKU_SHELL,
                "没有 Root 时只能降级到 Shizuku shell");
        check(plan.allRootUnavailable, "Shizuku shell 不应被当成 Root 通道");
    }

    private static void testCommandFailureIsNotUnavailable() {
        ChannelSupervisor.Config cfg = new ChannelSupervisor.Config();
        FakeProbe probe = new FakeProbe();
        probe.set(ChannelSupervisor.Channel.ROOTD,
                ChannelSupervisor.ProbeResult.commandFailed("id code=1"));
        probe.set(ChannelSupervisor.Channel.SHIZUKU_SU,
                ChannelSupervisor.ProbeResult.unavailable("not granted"));
        probe.set(ChannelSupervisor.Channel.DIRECT_SU,
                ChannelSupervisor.ProbeResult.unavailable("no su"));
        probe.set(ChannelSupervisor.Channel.SHIZUKU_SHELL,
                ChannelSupervisor.ProbeResult.unavailable("no shizuku"));
        ChannelSupervisor sup = new ChannelSupervisor(cfg, probe,
                new ChannelSupervisor.MemoryStore());

        ChannelSupervisor.Plan plan = sup.tick(1000L);
        check(plan.primary == ChannelSupervisor.Channel.ROOTD,
                "唯一可用通道即使探测命令失败也应保留");
        check(plan.anyRootUsable, "COMMAND_FAILED 仍算通道可用");
        check(!plan.allRootUnavailable, "COMMAND_FAILED 不能算全部失效");
        check(sup.status(ChannelSupervisor.Channel.ROOTD)
                        == ChannelSupervisor.ProbeStatus.COMMAND_FAILED,
                "状态应保留 COMMAND_FAILED");
        check(sup.failures(ChannelSupervisor.Channel.ROOTD) == 1,
                "COMMAND_FAILED 应累计失败次数");

        sup.recordCommandResult(ChannelSupervisor.Channel.ROOTD, false,
                "exec nonzero", 2000L);
        check(sup.primary() == ChannelSupervisor.Channel.ROOTD,
                "真实命令失败不应改变主通道");
        check(sup.status(ChannelSupervisor.Channel.ROOTD)
                        == ChannelSupervisor.ProbeStatus.COMMAND_FAILED,
                "真实命令失败不应改写探测状态");
        check(sup.commandFailures(ChannelSupervisor.Channel.ROOTD) == 1,
                "真实命令失败应累计 commandFailures");

        probe.set(ChannelSupervisor.Channel.ROOTD,
                ChannelSupervisor.ProbeResult.unavailable("connection refused"));
        probe.set(ChannelSupervisor.Channel.SHIZUKU_SU,
                ChannelSupervisor.ProbeResult.available("uid=0"));
        plan = sup.tick(3000L);
        check(plan.primary == ChannelSupervisor.Channel.SHIZUKU_SU,
                "rootd 确认不可用后才切换到备用通道");
        check(sup.switchEvents().size() == 1, "应记录一次切换");
        check(sup.switchEvents().get(0).contains("primary unavailable"),
                "切换原因应为主通道不可用");

        sup.recordCommandResult(ChannelSupervisor.Channel.SHIZUKU_SU, true,
                "ok", 4000L);
        check(sup.commandFailures(ChannelSupervisor.Channel.SHIZUKU_SU) == 0,
                "成功命令应清零 commandFailures");
        check(sup.primary() == ChannelSupervisor.Channel.SHIZUKU_SU,
                "记录命令结果不应改变主通道");
    }

    private static void testSwitchEventsAndPersistence() {
        ChannelSupervisor.Config cfg = new ChannelSupervisor.Config();
        ChannelSupervisor.MemoryStore store = new ChannelSupervisor.MemoryStore();
        FakeProbe probe = new FakeProbe();
        probe.all(ChannelSupervisor.ProbeResult.available("ok"));
        ChannelSupervisor first = new ChannelSupervisor(cfg, probe, store);
        first.tick(1000L);
        probe.set(ChannelSupervisor.Channel.ROOTD,
                ChannelSupervisor.ProbeResult.unavailable("rootd dead"));
        first.tick(2000L);
        check(first.primary() == ChannelSupervisor.Channel.SHIZUKU_SU, "切换后主通道错误");

        ChannelSupervisor second = new ChannelSupervisor(cfg, probe, store);
        check(second.primary() == ChannelSupervisor.Channel.SHIZUKU_SU,
                "主通道应从持久化状态恢复");
        check(second.initialized(), "初始化标记应持久化");
        check(second.switchEvents().size() == 1, "切换事件应持久化");
        check(second.lastProbeAt(ChannelSupervisor.Channel.ROOTD) == 2000L,
                "最近探测时间应持久化");
        check(second.failures(ChannelSupervisor.Channel.ROOTD) == 1,
                "失败次数应持久化");
        check(second.status(ChannelSupervisor.Channel.ROOTD)
                        == ChannelSupervisor.ProbeStatus.UNAVAILABLE,
                "最近状态应持久化");
    }

    private static void testRecoveryBackoffAndCap() {
        check(RecoveryPolicy.delayFor(1, 1000L, 5000L) == 1000L,
                "第一次失败退避应为 base");
        check(RecoveryPolicy.delayFor(2, 1000L, 5000L) == 2000L,
                "第二次失败退避应翻倍");
        check(RecoveryPolicy.delayFor(3, 1000L, 5000L) == 4000L,
                "第三次失败退避应再翻倍");
        check(RecoveryPolicy.delayFor(4, 1000L, 5000L) == 5000L,
                "退避应封顶");
        check(RecoveryPolicy.delayFor(99, 1000L, 5000L) == 5000L,
                "大失败次数也不能溢出");

        RecoveryPolicy p = new RecoveryPolicy(3, 1000L, 5000L);
        check(p.canAttempt(0L), "初始应允许尝试");
        check(p.recordFailure(0L) == 1000L, "第一次失败退避错误");
        check(!p.canAttempt(999L), "退避期内不应重启");
        check(p.canAttempt(1000L), "退避到期后应允许重启");
        check(p.recordFailure(1000L) == 2000L, "第二次失败退避错误");
        check(p.recordFailure(3000L) == 4000L, "第三次失败退避错误");
        check(p.attempts() == 3, "应记录尝试次数");
        check(!p.canAttempt(1000000L), "达到次数上限后不得无限重试");

        RecoveryPolicy restored = new RecoveryPolicy(3, 1000L, 5000L);
        restored.restore(2, 5000L);
        check(!restored.canAttempt(4999L), "从持久化恢复的退避时间应生效");
        check(restored.canAttempt(5000L), "持久化退避到期后应允许");
        restored.recordSuccess();
        check(restored.attempts() == 0 && restored.canAttempt(0L),
                "成功后应清零尝试次数");
    }

    private static void testDaemonDeathClassification() throws Exception {
        final long now = 1_000_000L;
        File dir = new File(System.getProperty("java.io.tmpdir", "/tmp"),
                "dsh-resilience-" + System.nanoTime());
        check(dir.mkdirs(), "临时目录创建失败");
        try {
            write(new File(dir, DaemonHealth.PID_NAME), "123\n");
            write(new File(dir, DaemonHealth.SOCKET_NAME), "");
            write(new File(dir, DaemonHealth.HEARTBEAT_NAME),
                    "timestamp=" + (now - 5000L) + "\npid=123\n");
            write(new File(dir, DaemonHealth.EXIT_NAME),
                    "reason=clean\ntime=" + (now - 1000L) + "\n");
            DaemonHealth.Snapshot s = DaemonHealth.inspect(dir, deadPids(), now);
            check(s.cause == DaemonHealth.Cause.CLEAN, "clean 标记应分类为 CLEAN");
            check(s.pid == 123L && !s.pidAlive, "应读取 pid 并判定不存活");
            check(!s.healthy, "进程不存活不能算健康");

            write(new File(dir, DaemonHealth.EXIT_NAME),
                    "reason=shutdown\ntime=" + (now - 1000L) + "\n");
            s = DaemonHealth.inspect(dir, deadPids(), now);
            check(s.cause == DaemonHealth.Cause.SHUTDOWN, "shutdown 标记应分类为 SHUTDOWN");

            write(new File(dir, DaemonHealth.EXIT_NAME),
                    "reason=signal\ntime=" + (now - 1000L) + "\n");
            s = DaemonHealth.inspect(dir, deadPids(), now);
            check(s.cause == DaemonHealth.Cause.KILLED_OR_OOM,
                    "signal 标记应分类为 KILLED_OR_OOM");

            check(new File(dir, DaemonHealth.EXIT_NAME).delete(), "删除旧标记失败");
            s = DaemonHealth.inspect(dir, deadPids(), now);
            check(s.cause == DaemonHealth.Cause.KILLED_OR_OOM,
                    "无退出标记但有心跳/socket 痕迹应分类为 KILLED_OR_OOM");

            write(new File(dir, DaemonHealth.HEARTBEAT_NAME),
                    "timestamp=" + (now - 1000L) + "\npid=123\n");
            write(new File(dir, DaemonHealth.EXIT_NAME),
                    "reason=clean\ntime=" + (now - 6000L) + "\n");
            s = DaemonHealth.inspect(dir, deadPids(), now);
            check(s.cause == DaemonHealth.Cause.KILLED_OR_OOM,
                    "比心跳更旧的退出标记应视为残留，不能判成 clean");

            check(new File(dir, DaemonHealth.PID_NAME).delete(), "删除 pid 失败");
            check(new File(dir, DaemonHealth.SOCKET_NAME).delete(), "删除 socket 失败");
            check(new File(dir, DaemonHealth.HEARTBEAT_NAME).delete(), "删除心跳失败");
            check(new File(dir, DaemonHealth.EXIT_NAME).delete(), "删除退出标记失败");
            s = DaemonHealth.inspect(dir, deadPids(), now);
            check(s.cause == DaemonHealth.Cause.UNKNOWN,
                    "没有任何痕迹时应分类为 UNKNOWN，不能臆造 OOM");

            write(new File(dir, DaemonHealth.PID_NAME), "123\n");
            write(new File(dir, DaemonHealth.SOCKET_NAME), "");
            write(new File(dir, DaemonHealth.HEARTBEAT_NAME),
                    "timestamp=" + (now - 5000L) + "\npid=123\n");
            s = DaemonHealth.inspect(dir, new DaemonHealth.PidChecker() {
                @Override
                public boolean isAlive(long pid) {
                    return pid == 123L;
                }
            }, now);
            check(s.pidAlive, "存活检查应生效");
            check(s.healthy, "pid/socket/新鲜心跳应判定健康");
            check(s.cause == DaemonHealth.Cause.UNKNOWN, "存活进程不归因死亡原因");
        } finally {
            deleteTree(dir);
        }
    }

    private static DaemonHealth.PidChecker deadPids() {
        return new DaemonHealth.PidChecker() {
            @Override
            public boolean isAlive(long pid) {
                return false;
            }
        };
    }

    private static void write(File file, String text) throws Exception {
        FileOutputStream out = new FileOutputStream(file, false);
        try {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } finally {
            out.close();
        }
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) deleteTree(c);
        }
        if (!f.delete()) f.deleteOnExit();
    }

    private static void check(boolean condition, String message) {
        if (condition) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL: " + message);
        }
    }

    private static final class FakeProbe implements ChannelSupervisor.Probe {
        private final EnumMap<ChannelSupervisor.Channel, ChannelSupervisor.ProbeResult> map =
                new EnumMap<ChannelSupervisor.Channel, ChannelSupervisor.ProbeResult>(
                        ChannelSupervisor.Channel.class);

        void set(ChannelSupervisor.Channel channel, ChannelSupervisor.ProbeResult result) {
            map.put(channel, result);
        }

        void all(ChannelSupervisor.ProbeResult result) {
            for (ChannelSupervisor.Channel c : ChannelSupervisor.Channel.values()) {
                if (c != ChannelSupervisor.Channel.NONE) map.put(c, result);
            }
        }

        @Override
        public ChannelSupervisor.ProbeResult probe(ChannelSupervisor.Channel channel) {
            ChannelSupervisor.ProbeResult r = map.get(channel);
            return r == null ? ChannelSupervisor.ProbeResult.unavailable("missing") : r;
        }
    }
}
