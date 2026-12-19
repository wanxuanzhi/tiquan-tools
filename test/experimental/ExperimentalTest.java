package com.dsh.perf.root;

/** v0.35.2 实验性能力总闸/4 张卡状态、门禁、搜索路由与跳转标题的纯 JVM 回归。 */
public final class ExperimentalTest {
    private static int checks = 0;

    private static void ok(boolean v, String m) {
        checks++;
        if (!v) throw new AssertionError(m);
    }

    private static void eq(String actual, String expected, String m) {
        checks++;
        boolean same = expected == null ? actual == null : expected.equals(actual);
        if (!same) throw new AssertionError(m + ": expected=" + expected + " actual=" + actual);
    }

    private static void eqInt(int actual, int expected, String m) {
        checks++;
        if (actual != expected) throw new AssertionError(m + ": expected=" + expected + " actual=" + actual);
    }

    public static void main(String[] args) {
        String[] ids = {Experimental.OVERLAY, Experimental.PROP, Experimental.SELINUX, Experimental.ANTI};

        // 1. 状态文案：未启用 / 已启用 / 只读（仅 selinux_session 且 master+flag 都为 true）。
        for (String id : ids) {
            boolean selinux = Experimental.SELINUX.equals(id);
            String offZh = "未启用·实验";
            String offEn = "Off · experimental";
            String onZh = selinux ? "只读·检查" : "已启用·实验";
            String onEn = selinux ? "Check only" : "On · experimental";

            eq(Experimental.stateLabel(false, true, id, false), offZh, "master off zh " + id);
            eq(Experimental.stateLabel(false, true, id, true), offEn, "master off en " + id);
            eq(Experimental.stateLabel(true, false, id, false), offZh, "flag off zh " + id);
            eq(Experimental.stateLabel(true, false, id, true), offEn, "flag off en " + id);
            eq(Experimental.stateLabel(false, false, id, false), offZh, "both off zh " + id);
            eq(Experimental.stateLabel(false, false, id, true), offEn, "both off en " + id);
            eq(Experimental.stateLabel(true, true, id, false), onZh, "both on zh " + id);
            eq(Experimental.stateLabel(true, true, id, true), onEn, "both on en " + id);
        }
        // 默认关闭：这 4 个 id 的默认启用值都是 false；普通功能仍默认开启。
        for (String id : ids) {
            ok(!FeatureStore.defaultEnabled(id), "default disabled: " + id);
        }
        ok(FeatureStore.defaultEnabled("quick_center"), "normal feature default enabled");

        // 2. gatePlan 决策顺序：wantOn=false 永远 DIRECT；不可用优先于总闸提示。
        eqInt(Experimental.gatePlan(false, false, true), Experimental.GATE_DIRECT, "gate master off but wantOn=false");
        eqInt(Experimental.gatePlan(false, false, false), Experimental.GATE_DIRECT, "gate unavailable but wantOn=false");
        eqInt(Experimental.gatePlan(true, false, false), Experimental.GATE_DIRECT, "gate master on wantOn=false");
        eqInt(Experimental.gatePlan(false, true, true), Experimental.GATE_MASTER_FIRST, "gate master off wantOn available");
        eqInt(Experimental.gatePlan(false, true, false), Experimental.GATE_UNAVAILABLE, "gate master off wantOn unavailable");
        eqInt(Experimental.gatePlan(true, true, true), Experimental.GATE_DIRECT, "gate master on wantOn available");
        eqInt(Experimental.gatePlan(true, true, false), Experimental.GATE_UNAVAILABLE, "gate master on wantOn unavailable");

        // 3. route 搜索直达：关键词与大小写不敏感、空/未知返回 null。
        eq(Experimental.route("OverlayFS"), Experimental.OVERLAY, "route OverlayFS");
        eq(Experimental.route("overlay"), Experimental.OVERLAY, "route overlay");
        eq(Experimental.route("属性伪装"), Experimental.PROP, "route 属性伪装");
        eq(Experimental.route("resetprop"), Experimental.PROP, "route resetprop");
        eq(Experimental.route("反检测"), Experimental.ANTI, "route 反检测");
        eq(Experimental.route("自检"), Experimental.ANTI, "route 自检");
        eq(Experimental.route("SELinux"), Experimental.SELINUX, "route SELinux");
        eq(Experimental.route("sepolicy"), Experimental.SELINUX, "route sepolicy");
        eq(Experimental.route("实验"), Experimental.MASTER, "route 实验");
        eq(Experimental.route("极客"), Experimental.MASTER, "route 极客");
        eq(Experimental.route("OVERLAYFS"), Experimental.OVERLAY, "route case insensitive overlay");
        eq(Experimental.route("SeLiNuX"), Experimental.SELINUX, "route case insensitive selinux");
        eq(Experimental.route("RESETPROP"), Experimental.PROP, "route case insensitive resetprop");
        eq(Experimental.route("ANTI"), Experimental.ANTI, "route case insensitive anti");
        eq(Experimental.route("EXPERIMENT"), Experimental.MASTER, "route case insensitive experiment");
        eq(Experimental.route(""), null, "route empty");
        eq(Experimental.route("   "), null, "route blank");
        eq(Experimental.route(null), null, "route null");
        eq(Experimental.route("完全不存在的关键词"), null, "route unknown");

        // 4. 路由返回值与 Experimental 常量一致；跳转标题中英文非空。
        for (String id : ids) {
            eq(Experimental.route(id), id, "route id maps to itself: " + id);
        }
        eq(Experimental.route("实验"), Experimental.MASTER, "route master constant");
        String[] routes = {Experimental.MASTER, Experimental.OVERLAY, Experimental.PROP,
                Experimental.SELINUX, Experimental.ANTI};
        for (String route : routes) {
            ok(Experimental.routeTitle(false, route).length() > 0, "zh title non-empty: " + route);
            ok(Experimental.routeTitle(true, route).length() > 0, "en title non-empty: " + route);
        }
        eq(Experimental.routeTitle(true, "unknown"), "", "unknown route title empty");

        // isExperimentalId 只认 4 个能力 id；master 是总闸路由但不是实验能力 id。
        for (String id : ids) {
            ok(Experimental.isExperimentalId(id), "isExperimentalId true: " + id);
        }
        ok(!Experimental.isExperimentalId(Experimental.MASTER), "master is not an experimental id");
        ok(!Experimental.isExperimentalId(null), "null is not an experimental id");
        ok(!Experimental.isExperimentalId("quick_center"), "unknown is not an experimental id");
        ok(!Experimental.isExperimentalId("overlay_sessionx"), "suffix is not an experimental id");

        System.out.println("ExperimentalTest: " + checks + " checks passed");
    }
}
