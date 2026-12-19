package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * v0.31 持久化路线的纯逻辑 Dry-Run。
 *
 * <p>只对照调用方提供的 {@link Facts} 核对声明，不读取系统文件、不执行
 * shell、不挂载、不写文件、不联网。步骤一律标记 {@link Status#SIM}：
 * 本版没有真实持久化执行器，Dry-Run 不会产生任何副作用。</p>
 */
public final class PersistDryRun {
    public static final String NOTE_NOT_VERIFIED = "仅模板/契约，未真机验证";
    public static final String NOTE_NO_EXECUTOR =
            "本版没有真实持久化执行器：Dry-Run 只读取声明与外部 Facts，不执行任何 shell、挂载或写文件。";
    public static final String COLD_BOOT_REASON =
            "COLD_BOOT 冷启动路线在本机无法成立：本机 KernelSU 为临时 late-load，"
                    + "重启后不会自动获得 Root；当前没有可验证的冷启动载体。";

    private PersistDryRun() {}

    public enum Status { PASS, FAIL, WAIT, SIM }

    public static final class Item {
        /** 证据 / 作用域 / 内核 / 条件 / 步骤 / 路线。 */
        public final String group;
        /** 条件 type、步骤 adapter 或内核字段名，便于界面对照。 */
        public final String key;
        public final String label;
        public final Status status;
        public final String reason;
        public final String hint;

        Item(String group, String key, String label, Status status, String reason, String hint) {
            this.group = group == null ? "" : group;
            this.key = key == null ? "" : key;
            this.label = label == null ? "" : label;
            this.status = status == null ? Status.FAIL : status;
            this.reason = reason == null ? "" : reason;
            this.hint = hint == null ? "" : hint;
        }
    }

    public static final class Result {
        public final List<Item> items;
        public final List<String> notes;
        public final boolean blocked;
        public final boolean waiting;
        public final int passCount;
        public final int failCount;
        public final int waitCount;
        public final int simCount;
        public final String summary;

        Result(List<Item> items, List<String> notes) {
            this.items = Collections.unmodifiableList(new ArrayList<Item>(items));
            this.notes = Collections.unmodifiableList(new ArrayList<String>(notes));
            int p = 0, f = 0, w = 0, s = 0;
            for (Item it : items) {
                if (it.status == Status.PASS) p++;
                else if (it.status == Status.FAIL) f++;
                else if (it.status == Status.WAIT) w++;
                else s++;
            }
            this.passCount = p;
            this.failCount = f;
            this.waitCount = w;
            this.simCount = s;
            this.blocked = f > 0;
            this.waiting = w > 0;
            String head = blocked ? "存在阻断项，不能执行。"
                    : (waiting ? "条件尚未齐备（WAIT 不算通过），不能视为可执行。"
                    : "声明的条件全部通过，但仍仅模拟，没有执行器。");
            this.summary = head + " 通过 " + p + " · 失败 " + f + " · 等待 " + w
                    + " · 模拟 " + s + "。";
        }
    }

    /** 外部提供的只读事实；缺省值都按“未知”处理，不会猜。 */
    public static final class Facts {
        /** 键：ROOTD / SHIZUKU_SU / DIRECT_SU / SHIZUKU_SHELL；值：AVAILABLE / UNAVAILABLE / COMMAND_FAILED / UNKNOWN。 */
        public final Map<String, String> channelStatus = new HashMap<String, String>();
        /** 键同上；值为通道探测详情（可选）。 */
        public final Map<String, String> channelDetail = new HashMap<String, String>();
        public String bootId = "";
        public String kernelRelease = "";
        public String kmi = "";
        public String patchState = "";
        public String soc = "";
        public String blState = "";
        public String gki = "";
        public String bootGuardState = "";
        public final Set<String> modules = new HashSet<String>();
        /** /data/adb/modules 是否可读；不可读时 MODULE_PRESENT 只能 WAIT。 */
        public boolean modulesReadable = false;
        /** 已确认存在的文件（只来自 FILE_EXISTS 只读检查）。 */
        public final Set<String> fileExists = new HashSet<String>();
        public String collectedAt = "";
    }

    private static final List<String> ROOT_CHANNELS = Collections.unmodifiableList(
            Arrays.asList("ROOTD", "SHIZUKU_SU", "DIRECT_SU"));

    public static Result run(PersistRoute.Route route, Facts facts) {
        Facts f = facts == null ? new Facts() : facts;
        List<Item> items = new ArrayList<Item>();
        List<String> notes = new ArrayList<String>();
        notes.add(NOTE_NOT_VERIFIED + "：本版没有 VERIFIED 路线，也没有真机验证载体/公钥。");
        notes.add(NOTE_NO_EXECUTOR);
        notes.add("USER_CONFIRM 只标记 WAIT，不算通过；Dry-Run 不代替用户确认。");

        if (route == null) {
            items.add(new Item("路线", "route", "路线", Status.FAIL,
                    "路线为空或校验失败。", "重新导入并通过结构/签名校验后再演练。"));
            return new Result(items, notes);
        }

        // 证据等级：本版只接受 DOCUMENTED/TEMPLATE/BLOCKED，全部不是真机验证。
        if (route.evidenceLevel == PersistRoute.EvidenceLevel.BLOCKED) {
            items.add(new Item("证据", "evidence", "证据等级 BLOCKED", Status.FAIL,
                    "路线自身标记为 BLOCKED：已知缺失载体或实现，不能视为可执行路线。",
                    "先实现并验证载体，修正路线声明后再演练。"));
        } else {
            items.add(new Item("证据", "evidence",
                    "证据等级 " + route.evidenceLevel, Status.WAIT,
                    NOTE_NOT_VERIFIED + "；证据等级 " + route.evidenceLevel
                            + " 只表示有文档或模板来源，不代表本机可执行。",
                    "取得可复核来源与真机证据后再升级；本版不接受 VERIFIED。"));
        }

        // 作用域 / 载体。
        addScope(items, route);

        // 内核要求。
        addKernel(items, route, f);

        // 前置条件。
        for (PersistRoute.Precondition p : route.preconditions) {
            addCondition(items, p, f);
        }

        // 步骤：一律 SIM，绝不执行。
        int index = 1;
        for (PersistRoute.Step step : route.steps) {
            String reason = "仅模拟：本版没有真实持久化执行器，不会执行 shell、挂载或写文件。";
            if (step.note != null && step.note.length() > 0) {
                reason += " 备注：" + step.note;
            }
            items.add(new Item("步骤", step.adapter,
                    "步骤 " + index + " " + step.adapter + "：" + step.label,
                    Status.SIM, reason,
                    "无需操作；等待后续版本的白名单执行器与证据回读。"));
            index++;
        }

        return new Result(items, notes);
    }

    private static void addScope(List<Item> items, PersistRoute.Route route) {
        String label = "作用域/载体";
        String key = "scope";
        if (route.scope == PersistRoute.Scope.COLD_BOOT) {
            items.add(new Item("作用域", key, label, Status.FAIL, COLD_BOOT_REASON,
                    "不要在锁定 BL 的设备上刷写 boot 或写入持久化；先取得真实、可回滚的冷启动载体。"));
            return;
        }
        if (route.carrier == PersistRoute.Carrier.NONE
                && route.scope != PersistRoute.Scope.CURRENT_BOOT) {
            items.add(new Item("作用域", key, label, Status.FAIL,
                    "scope=" + route.scope + " 声明要跨重启，但 carrier=NONE，没有持久化载体。",
                    "把 carrier 改成实际存在的载体，或把 scope 降为 CURRENT_BOOT。"));
            return;
        }
        if (route.scope == PersistRoute.Scope.CURRENT_BOOT && route.requiresReboot) {
            items.add(new Item("作用域", key, label, Status.FAIL,
                    "scope=CURRENT_BOOT 只对本次开机有效，但 requiresReboot=true 自相矛盾。",
                    "修正 scope 或 requiresReboot。"));
            return;
        }
        if (route.scope != PersistRoute.Scope.CURRENT_BOOT && !route.requiresReboot) {
            items.add(new Item("作用域", key, label, Status.FAIL,
                    "scope=" + route.scope + " 表示跨重启，但 requiresReboot=false 自相矛盾。",
                    "修正 scope 或 requiresReboot。"));
            return;
        }
        items.add(new Item("作用域", key, label, Status.PASS,
                "scope=" + route.scope + "，carrier=" + route.carrier
                        + "：声明自洽，但载体是否真实存在尚未验证。",
                "继续检查内核要求与前置条件。"));
    }

    private static void addKernel(List<Item> items, PersistRoute.Route route, Facts f) {
        PersistRoute.Kernel k = route.kernel;
        addKernelItem(items, "release", "内核版本", k.release, f.kernelRelease, true);
        addKernelItem(items, "kmi", "KMI", k.kmi, f.kmi, false);
        addKernelItem(items, "patch", "补丁状态", k.patch, f.patchState, false);
        addKernelItem(items, "soc", "SoC", k.soc, f.soc, false);
        addKernelItem(items, "bl", "Bootloader 状态", k.bl, f.blState, false);
        addKernelItem(items, "gki", "GKI", k.gki, f.gki, false);
    }

    private static void addKernelItem(List<Item> items, String key, String label, String want,
                                      String gotRaw, boolean releaseRule) {
        if ("ANY".equals(want)) {
            items.add(new Item("内核", key, label, Status.PASS,
                    "要求 ANY（不限制）。", "无。"));
            return;
        }
        String got = known(gotRaw);
        if (got.length() == 0) {
            items.add(new Item("内核", key, label, Status.WAIT,
                    "未采集到 " + label + "，无法核对要求 " + want + "。",
                    "补充只读采集该字段后再演练。"));
            return;
        }
        boolean ok = releaseRule ? matchRelease(want, got) : want.equalsIgnoreCase(got);
        if (ok) {
            items.add(new Item("内核", key, label, Status.PASS,
                    "要求 " + want + "，实际 " + got + "，匹配。", "无。"));
        } else {
            items.add(new Item("内核", key, label, Status.FAIL,
                    "要求 " + want + "，实际 " + got + "，不匹配。",
                    "不要在该设备上尝试此路线；确认内核/系统版本是否在支持范围内。"));
        }
    }

    private static boolean matchRelease(String want, String got) {
        String base = got;
        int dash = base.indexOf('-');
        if (dash >= 0) base = base.substring(0, dash);
        if (want.endsWith(".*")) {
            String prefix = want.substring(0, want.length() - 1); // "6.1."
            if (base.startsWith(prefix)) return true;
            return base.equals(prefix.substring(0, prefix.length() - 1)); // "6.1"
        }
        return base.equals(want);
    }

    private static void addCondition(List<Item> items, PersistRoute.Precondition p, Facts f) {
        String label = "条件 " + p.type + "(" + p.arg + ")";
        String hintPrefix = p.detail == null ? "" : ("说明：" + p.detail + " ");
        if ("CHANNEL_AVAILABLE".equals(p.type)) {
            addChannel(items, p, f, label, hintPrefix);
        } else if ("BOOT_ID_MATCH".equals(p.type)) {
            String got = known(f.bootId);
            if ("ANY".equals(p.arg)) {
                items.add(new Item("条件", p.type, label, Status.PASS,
                        hintPrefix + "不限制 boot_id。", "无。"));
            } else if (got.length() == 0) {
                items.add(new Item("条件", p.type, label, Status.WAIT,
                        hintPrefix + "未采集到 boot_id，无法核对。",
                        "读取 /proc/sys/kernel/random/boot_id 后再演练。"));
            } else if (got.length() >= p.arg.length()
                    && got.substring(0, p.arg.length()).equalsIgnoreCase(p.arg)) {
                items.add(new Item("条件", p.type, label, Status.PASS,
                        hintPrefix + "boot_id 前缀匹配 " + p.arg + "。", "无。"));
            } else {
                items.add(new Item("条件", p.type, label, Status.FAIL,
                        hintPrefix + "boot_id 不匹配要求 " + p.arg + "。",
                        "设备可能已重启；旧 boot 的记录视为失效，不要继续。"));
            }
        } else if ("FILE_EXISTS".equals(p.type)) {
            boolean exists = f.fileExists != null && f.fileExists.contains(p.arg);
            if (exists) {
                items.add(new Item("条件", p.type, label, Status.PASS,
                        hintPrefix + "文件存在（应用可读的只读检查）。", "无。"));
            } else {
                items.add(new Item("条件", p.type, label, Status.FAIL,
                        hintPrefix + "文件不存在或应用无权读取。",
                        "确认路径与读取权限；该检查只做 File.exists，不执行 shell。"));
            }
        } else if ("MODULE_PRESENT".equals(p.type)) {
            if (!f.modulesReadable) {
                items.add(new Item("条件", p.type, label, Status.WAIT,
                        hintPrefix + "无法读取 /data/adb/modules，不能判断模块是否存在。",
                        "确认模块目录可读后再演练；不可读时不要当作已安装。"));
            } else if (f.modules != null && f.modules.contains(p.arg)) {
                items.add(new Item("条件", p.type, label, Status.PASS,
                        hintPrefix + "在 /data/adb/modules 中找到模块 " + p.arg + "。", "无。"));
            } else {
                items.add(new Item("条件", p.type, label, Status.FAIL,
                        hintPrefix + "未找到模块 " + p.arg + "。",
                        "先通过白名单模块安装流程安装并验证模块，或更换路线。"));
            }
        } else if ("BOOT_GUARD_STATE".equals(p.type)) {
            String got = known(f.bootGuardState);
            if ("ANY".equals(p.arg)) {
                items.add(new Item("条件", p.type, label, Status.PASS,
                        hintPrefix + "不限制 Boot Guard 状态。", "无。"));
            } else if (got.length() == 0) {
                items.add(new Item("条件", p.type, label, Status.WAIT,
                        hintPrefix + "未采集到 Boot Guard 状态。",
                        "读取 Boot Guard 记录后再演练。"));
            } else if (p.arg.equalsIgnoreCase(got)) {
                items.add(new Item("条件", p.type, label, Status.PASS,
                        hintPrefix + "Boot Guard 状态为 " + got + "。", "无。"));
            } else {
                items.add(new Item("条件", p.type, label, Status.FAIL,
                        hintPrefix + "Boot Guard 状态为 " + got + "，不满足 " + p.arg + "。",
                        "先处理连续启动失败/安全模式提示，不要继续尝试。"));
            }
        } else if ("USER_CONFIRM".equals(p.type)) {
            items.add(new Item("条件", p.type, label, Status.WAIT,
                    hintPrefix + "需要用户明确确认；Dry-Run 只做演练，WAIT 不算通过。",
                    "执行前必须由用户在界面逐次确认；本版没有执行入口。"));
        } else {
            items.add(new Item("条件", p.type, label, Status.FAIL,
                    "未知条件类型。", "修正路线 JSON。"));
        }
    }

    private static void addChannel(List<Item> items, PersistRoute.Precondition p, Facts f,
                                   String label, String hintPrefix) {
        List<String> targets;
        boolean rootOnly = "ROOT".equals(p.arg);
        if (rootOnly) {
            targets = ROOT_CHANNELS;
        } else {
            targets = Collections.singletonList(p.arg);
        }
        boolean available = false;
        boolean pending = false;
        StringBuilder detail = new StringBuilder();
        for (String ch : targets) {
            String st = f.channelStatus == null ? null : f.channelStatus.get(ch);
            String s = st == null ? "" : st.trim().toUpperCase(Locale.ROOT);
            String d = f.channelDetail == null ? null : f.channelDetail.get(ch);
            if (detail.length() > 0) detail.append("；");
            detail.append(ch).append("=").append(s.length() == 0 ? "UNKNOWN" : s);
            if (d != null && d.length() > 0) detail.append("(").append(d).append(")");
            if ("AVAILABLE".equals(s)) available = true;
            else if (!"UNAVAILABLE".equals(s)) pending = true; // 缺失、UNKNOWN、COMMAND_FAILED
        }
        if (available) {
            items.add(new Item("条件", p.type, label, Status.PASS,
                    hintPrefix + "通道状态：" + detail + "。至少一个候选通道可用。", "无。"));
        } else if (pending) {
            items.add(new Item("条件", p.type, label, Status.WAIT,
                    hintPrefix + "通道状态：" + detail + "。存在未探测或探测失败项，不能确认可用。",
                    "在界面中重新探测并授权通道后再演练；Dry-Run 不会自行探测。"));
        } else {
            items.add(new Item("条件", p.type, label, Status.FAIL,
                    hintPrefix + "通道状态：" + detail + "。没有候选通道可用。",
                    "先通过界面启用并授权 Root 通道（rootd/Shizuku/su），或选择不需要该通道的路线。"));
        }
    }

    private static String known(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.length() == 0) return "";
        if ("UNKNOWN".equalsIgnoreCase(s) || "未知".equals(s)) return "";
        return s;
    }
}
