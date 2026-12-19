package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * “恢复提权前状态”的纯逻辑计划：固定顺序、状态常量、摘要文案。
 * 不依赖 Android，便于在 JVM 上测试顺序与缺失快照判定。
 */
final class RecoveryPlan {
    static final String STATUS_OK = "ok";
    static final String STATUS_FAIL = "fail";
    static final String STATUS_SKIP = "skip";

    static final String CANCEL_SESSION = "cancel_session";
    static final String ROLLBACK_CAPABILITY = "rollback_capability";
    static final String RESTORE_TUNER = "restore_tuner";
    static final String RESTORE_SELINUX = "restore_selinux";
    static final String CLEAR_ROOT_PREFS = "clear_root_prefs";
    static final String STOP_ROOTD = "stop_rootd";

    static final String DECISION_RUN = "run";
    static final String DECISION_SKIP = "skip";

    static final class Step {
        final String id;
        final String label;
        final boolean needsRoot;

        Step(String id, String label, boolean needsRoot) {
            this.id = id;
            this.label = label;
            this.needsRoot = needsRoot;
        }
    }

    static final class Item {
        final String id;
        final String label;
        final String status;
        final String detail;

        Item(String id, String label, String status, String detail) {
            this.id = id == null ? "" : id;
            this.label = label == null ? "" : label;
            this.status = status == null ? STATUS_SKIP : status;
            this.detail = detail == null ? "" : detail;
        }
    }

    /**
     * 固定执行顺序：先做不需要 root 的会话取消；再做需要 root 的恢复项（此时保留
     * rootd/Shizuku 通道）；清理本应用 Root 偏好；最后才停止本应用 rootd。
     */
    static final List<Step> STEPS;
    static final String[] NOT_OWNED = {
            "外部 Root/Shizuku 管理器对本应用的授权（supersu/KernelSU/APatch/Magisk/Shizuku 设置页）",
            "已加载的内核模块、模块启用/禁用状态与 /data/adb/modules 下的文件",
            "未知的系统挂载、系统分区/OTA 修改及本应用未记录的快照",
            "其他应用的偏好、数据与授权",
            "重启后由内核重置的属性/调度值；本类不会主动重启设备"
    };

    static {
        List<Step> s = new ArrayList<Step>();
        s.add(new Step(CANCEL_SESSION, "取消限时会话", false));
        s.add(new Step(ROLLBACK_CAPABILITY, "回滚能力包属性", true));
        s.add(new Step(RESTORE_TUNER, "恢复 CPU/GPU 调频快照", true));
        s.add(new Step(RESTORE_SELINUX, "按快照恢复 SELinux", true));
        s.add(new Step(CLEAR_ROOT_PREFS, "清理本应用 Root 偏好", false));
        s.add(new Step(STOP_ROOTD, "停止本应用 rootd 守护", false));
        STEPS = Collections.unmodifiableList(s);
    }

    private RecoveryPlan() {}

    /**
     * 单项是否执行：没有快照（nothing to restore）→ skip；需要 root 但当前没有可用
     * 通道 → skip；否则 run。缺失快照属于正常跳过，不是失败。
     */
    static String decide(boolean hasSnapshot, boolean needsRoot, boolean rootReady) {
        if (!hasSnapshot) return DECISION_SKIP;
        if (needsRoot && !rootReady) return DECISION_SKIP;
        return DECISION_RUN;
    }

    static Step step(String id) {
        for (Step s : STEPS) if (s.id.equals(id)) return s;
        return null;
    }

    static int count(List<Item> items, String status) {
        int n = 0;
        if (items != null) for (Item i : items) {
            if (i != null && status != null && status.equals(i.status)) n++;
        }
        return n;
    }

    /**
     * 摘要：任何失败都不谎报整体成功；有跳过项时说明是部分完成；全部成功才说完成。
     */
    static String summary(List<Item> items) {
        int ok = count(items, STATUS_OK);
        int fail = count(items, STATUS_FAIL);
        int skip = count(items, STATUS_SKIP);
        if (fail > 0) {
            return "恢复未完成：成功 " + ok + " 项，失败 " + fail + " 项，跳过 " + skip
                    + " 项；失败项需人工核对，不能视为整体成功。";
        }
        if (ok == 0) {
            return "没有执行可用的恢复项：成功 0 项，跳过 " + skip
                    + " 项（可能没有快照或没有可用 Root 通道）。";
        }
        if (skip > 0) {
            return "部分完成：成功 " + ok + " 项，跳过 " + skip
                    + " 项；跳过原因见逐项说明，不能视为全部恢复。";
        }
        return "恢复完成：成功 " + ok + " 项，失败 0 项，跳过 0 项。";
    }

    static String label(String status) {
        if (STATUS_OK.equals(status)) return "成功";
        if (STATUS_FAIL.equals(status)) return "失败";
        return "跳过";
    }
}
