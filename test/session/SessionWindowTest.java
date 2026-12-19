package com.dsh.perf.root;

/** 纯 JVM：限时会话时间计算测试。 */
public final class SessionWindowTest {
    private static int checks = 0;

    public static void main(String[] args) {
        check(SessionWindow.clampMinutes(1) == 5, "小于下限应夹到 5");
        check(SessionWindow.clampMinutes(999) == 240, "大于上限应夹到 240");
        check(SessionWindow.clampMinutes(30) == 30, "中间值应保留");

        long now = 1_000_000L;
        check(SessionWindow.deadline(now, 15) == now + 15 * 60000L, "15 分钟截止时间错误");
        check(SessionWindow.deadline(now, 0) == now + 5 * 60000L, "0 分钟应夹到 5 分钟");
        check(SessionWindow.deadline(now, 9999) == now + 240 * 60000L, "超限应夹到 240 分钟");
        check(SessionWindow.active(now + 1, now), "未来截止应视为有效");
        check(!SessionWindow.active(now, now), "恰好截止应视为无效");
        check(!SessionWindow.active(0, now), "未设置应视为无效");

        check("未设置".equals(SessionWindow.remainingText(0, now)), "未设置文案错误");
        check("已到期".equals(SessionWindow.remainingText(now, now)), "到期文案错误");
        check("1 分 00 秒".equals(SessionWindow.remainingText(now + 60000L, now)), "1 分钟文案错误");
        check("0 分 01 秒".equals(SessionWindow.remainingText(now + 1L, now)), "1 秒文案错误");
        check("14 分 59 秒".equals(SessionWindow.remainingText(now + 15 * 60000L - 1000L, now)),
                "14:59 文案错误");
        check("1 分 01 秒".equals(SessionWindow.remainingText(now + 60500L, now)), "进位文案错误");
        System.out.println("SessionWindowTest: " + checks + " 项通过");
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }
}
