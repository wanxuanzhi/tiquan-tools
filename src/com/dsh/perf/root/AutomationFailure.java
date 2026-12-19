package com.dsh.perf.root;

import java.util.Locale;

/**
 * 把自动化写入/恢复失败转换成“人话”。不把 sysfs 路径、ERR| 协议行、
 * 异常类名或原始 getMessage() 直接展示给用户；这些只留在脱敏诊断和安全日志里。
 */
final class AutomationFailure {
    private AutomationFailure() {}

    static String reason(String raw, boolean en) {
        String s = raw == null ? "" : raw.toLowerCase(Locale.US);
        if (s.contains("部分节点没有接受写入") || s.contains("err|")
                || s.contains("max_pwrlevel") || s.contains("devfreq")) {
            return en ? "Some nodes rejected the write (thermal throttling, perfweb or another tuning module may be overriding it)"
                    : "部分节点拒绝写入（可能被温控、perfweb 或其它调频模块占用）";
        }
        if (s.contains("写入超时")) {
            return en ? "The write timed out (Root was slow or a node blocked)"
                    : "写入超时（Root 响应慢或节点阻塞）";
        }
        if (s.contains("没有节点写入成功")) {
            return en ? "No node accepted the write (Root, SELinux or the vendor driver denied it)"
                    : "没有节点成功写入（Root 权限、SELinux 或厂商驱动拒绝）";
        }
        if (s.contains("备份解析失败")) {
            return en ? "The automation baseline is corrupt and cannot be restored automatically"
                    : "自动化基线损坏，无法自动恢复";
        }
        if (s.contains("备份里没有可恢复的节点")) {
            return en ? "The baseline has no restorable nodes"
                    : "基线里没有可恢复的节点";
        }
        if (s.contains("还没有备份")) {
            return en ? "No automation baseline was found"
                    : "没有找到自动化基线";
        }
        if (s.contains("root") || s.contains("su ") || s.contains("permission denied")
                || s.contains("eacces") || s.contains("selinux") || s.contains("授权")) {
            return en ? "Root channel unavailable or permission denied"
                    : "Root 通道不可用或权限被拒绝";
        }
        return en ? "The write/restore did not complete"
                : "写入或恢复没有完成";
    }

    static String advice(String raw, boolean en) {
        String s = raw == null ? "" : raw.toLowerCase(Locale.US);
        if (s.contains("备份解析失败")) {
            return en ? "Keep the baseline, fix Root, then try manual restore; export diagnostics if it still fails."
                    : "保留基线，确认 Root 可用后手动重试恢复；仍失败请导出脱敏诊断。";
        }
        if (s.contains("备份里没有可恢复的节点") || s.contains("还没有备份")) {
            return en ? "Re-apply one tuning preset to create a complete baseline, then restore it once."
                    : "重新应用一次调频以生成完整基线，再尝试恢复。";
        }
        if (s.contains("没有节点写入成功") || s.contains("permission denied")
                || s.contains("eacces") || s.contains("selinux") || s.contains("root")) {
            return en ? "Check Root/SELinux permission, then retry; the baseline is kept."
                    : "检查 Root/SELinux 权限后重试；基线会保留。";
        }
        return en ? "Check thermal throttling, other tuning modules (perfweb/KernelSU-Tuner) and vendor node permissions; the baseline is kept."
                : "检查温控、其它调频模块（perfweb/KernelSU-Tuner）和厂商节点权限；基线会保留。";
    }

    /** 服务内使用的完整结果：通俗原因 + 本地规则建议 + 是否自动重试。 */
    static String message(String prefix, String raw, boolean retrying, boolean en) {
        StringBuilder b = new StringBuilder();
        if (prefix != null && prefix.length() > 0) b.append(prefix);
        b.append(reason(raw, en)).append(en ? ". Advice: " : "。建议：").append(advice(raw, en));
        if (retrying) b.append(en ? " Baseline kept; retrying automatically." : "基线已保留，稍后自动重试。");
        else b.append(en ? " Baseline kept." : "基线已保留。");
        return b.toString();
    }

    /** 通知/单行小面板用的短文本。 */
    static String brief(String raw, boolean en) {
        return reason(raw, en) + (en ? "; baseline kept, retrying." : "；基线已保留，稍后重试。");
    }

    /** 兼容旧版本里已写入的原始 lastResult；已经带建议的文本原样返回。 */
    static String ensureReadable(String text, boolean en) {
        if (text == null) return "";
        if (text.contains("建议：") || text.contains("Advice:")) return text;
        if (!looksLikeFailure(text)) return text;
        String lower = text.toLowerCase(Locale.US);
        String prefix = lower.startsWith("恢复") || lower.startsWith("restore") ? "恢复失败：" : "失败：";
        return message(prefix, text, false, en);
    }

    static boolean looksLikeFailure(String text) {
        String s = text == null ? "" : text.toLowerCase(Locale.US);
        return s.contains("失败") || s.contains("未完成") || s.contains("err|")
                || s.contains("拒绝写入") || s.contains("rejected") || s.contains("timed out");
    }
}
