package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 通过当前 Root 通道（直接 su 或 Shizuku shell su）只读采集模块，使用
 * {@link ModuleSafety#buildShellDumpCommand}/{@link ModuleSafety#readShellDump}。
 * 默认只采集兼容性所需数据；只有 deepIds 中的固定模块才额外读取脚本，供动作触发审查。
 */
final class ModuleProbe {
    static final class Dump {
        final List<ModuleSafety.ModuleSnapshot> modules;
        final String error;
        final boolean truncated;

        Dump(List<ModuleSafety.ModuleSnapshot> modules, String error, boolean truncated) {
            this.modules = Collections.unmodifiableList(new ArrayList<ModuleSafety.ModuleSnapshot>(modules));
            this.error = error == null ? "" : error;
            this.truncated = truncated;
        }
    }

    private ModuleProbe() {}

    /** 只在后台线程调用；deepIds 只接受内置白名单模块 ID。 */
    static Dump load(Set<String> deepIds) {
        List<ModuleSafety.ModuleSnapshot> out = new ArrayList<ModuleSafety.ModuleSnapshot>();
        String error = "";
        boolean problem = false;
        List<RootBridge.ModuleInfo> infos;
        try {
            infos = RootBridge.listModules();
        } catch (Throwable e) {
            return new Dump(out, "读取模块目录失败：" + e.getClass().getSimpleName(), false);
        }
        if (infos == null || infos.isEmpty()) {
            return new Dump(out, "没有读到已安装模块", false);
        }
        for (int i = 0; i < infos.size(); i++) {
            RootBridge.ModuleInfo info = infos.get(i);
            if (info == null || info.id == null || info.id.length() == 0) continue;
            try {
                boolean scripts = deepIds != null && deepIds.contains(info.id);
                String cmd = ModuleSafety.buildShellDumpCommand(info.id, false, scripts);
                RootBridge.CmdResult r = RootBridge.runRoot(cmd, 35000);
                if (r == null || !r.ok()) {
                    problem = true;
                    String why = r == null ? "无返回" : (r.timedOut ? "超时" : ("exit " + r.code));
                    error = appendErr(error, info.id + " 采集失败（" + why + "）");
                    continue;
                }
                ModuleSafety.ModuleSnapshot snap = ModuleSafety.readShellDump(r.out, info.id, false);
                if (snap != null) {
                    if (snap.hasCollectionProblem()) {
                        problem = true;
                        error = appendErr(error, info.id + " 采集不完整（脚本/输出可能被截断）");
                    }
                    out.add(snap);
                }
            } catch (Throwable e) {
                problem = true;
                error = appendErr(error, info.id + "：" + e.getClass().getSimpleName());
            }
        }
        if (out.isEmpty() && error.length() == 0) error = "没有读到模块快照";
        return new Dump(out, error, problem);
    }

    private static String appendErr(String old, String add) {
        if (old == null || old.length() == 0) return add == null ? "" : add;
        if (old.length() > 300) return old;
        return old + "；" + add;
    }
}
