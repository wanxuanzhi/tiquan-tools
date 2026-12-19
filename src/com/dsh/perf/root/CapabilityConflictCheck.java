package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 能力包动作目标与已安装模块的只读冲突检查。
 *
 * <p>只比较模块元数据/已采集文本里能确定的目标：</p>
 * <ul>
 *   <li>prop.set 的属性键 vs 模块 system.prop 中同名键；</li>
 *   <li>hosts.add / mount.bind 的 /system/etc/hosts vs 模块是否提供该路径；</li>
 *   <li>scheduler.set 的节点路径 vs 已采集到的模块脚本文本（仅当调用方传入了脚本文本时）。</li>
 * </ul>
 * <p>不执行脚本、不联网、不修改任何东西；无法从元数据判断的隐式依赖/运行期写入不会猜测。</p>
 */
final class CapabilityConflictCheck {
    private CapabilityConflictCheck() {}

    /** 每个能力包动作最多产生一条发现；没有冲突时返回空列表。 */
    static List<ModuleSafety.Finding> check(CapabilityPack pack,
                                            List<ModuleSafety.ModuleSnapshot> installed) {
        List<ModuleSafety.Finding> out = new ArrayList<ModuleSafety.Finding>();
        if (pack == null || installed == null) return out;
        Map<String, String> modulePropDecls = new LinkedHashMap<String, String>();
        for (ModuleSafety.ModuleSnapshot m : installed) {
            if (m == null || !m.enabled || m.isOneshot()) continue;
            String text = m.texts.get("system.prop");
            if (text == null) continue;
            String[] lines = text.replace("\r", "").split("\n", -1);
            for (String raw : lines) {
                String line = raw.trim();
                if (line.length() == 0 || line.startsWith("#")) continue;
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String key = line.substring(0, eq).trim();
                if (!modulePropDecls.containsKey(key)) modulePropDecls.put(key, m.label());
            }
        }

        for (CapabilityPack.Action a : pack.actions) {
            if (a == null) continue;
            if ("prop.set".equals(a.type)) {
                String owner = modulePropDecls.get(a.target);
                if (owner != null) {
                    out.add(finding("CAPABILITY_PROP_CONFLICT", ModuleSafety.Severity.HIGH,
                            a, "system.prop", a.target,
                            "模块 " + owner + " 的 system.prop 也声明了 " + a.target
                                    + "；启用能力包后两边可能互相覆盖。"));
                }
            } else if ("hosts.add".equals(a.type) || "mount.bind".equals(a.type)) {
                for (ModuleSafety.ModuleSnapshot m : installed) {
                    if (m == null || !m.enabled || m.isOneshot()) continue;
                    if (m.hasFile("system/etc/hosts") || m.hasFile("system/etc/hosts.replace")) {
                        out.add(finding("CAPABILITY_HOSTS_CONFLICT", ModuleSafety.Severity.HIGH,
                                a, "system/etc/hosts", "system/etc/hosts",
                                "模块 " + m.label() + " 已经提供 /system/etc/hosts；能力包的 hosts / 绑定动作"
                                        + "会与模块的 hosts 文件冲突，可能被覆盖或覆盖模块内容。"));
                        break;
                    }
                }
            } else if ("scheduler.set".equals(a.type)) {
                for (ModuleSafety.ModuleSnapshot m : installed) {
                    if (m == null || !m.enabled || m.isOneshot()) continue;
                    if (referencesPath(m, a.target)) {
                        out.add(finding("CAPABILITY_SCHEDULER_CONFLICT", ModuleSafety.Severity.HIGH,
                                a, "scheduler.set", a.target,
                                "模块 " + m.label() + " 的脚本文本中出现了 " + a.target
                                        + "；运行期可能互相写入。仅基于已采集脚本，不代表完整依赖关系。"));
                        break;
                    }
                }
            }
        }
        return out;
    }

    private static boolean referencesPath(ModuleSafety.ModuleSnapshot m, String path) {
        if (path == null || path.length() == 0) return false;
        for (Map.Entry<String, String> e : m.texts.entrySet()) {
            String text = e.getValue();
            if (text != null && text.contains(path)) return true;
        }
        return false;
    }

    private static ModuleSafety.Finding finding(String code, ModuleSafety.Severity severity,
                                                CapabilityPack.Action action, String path,
                                                String target, String message) {
        List<String> modules = new ArrayList<String>();
        // module 字段留给已安装模块；这里用空列表表示“来自能力包/环境”。
        return new ModuleSafety.Finding(code, severity, modules, path, 0,
                action.type + " -> " + target, message, false);
    }
}
