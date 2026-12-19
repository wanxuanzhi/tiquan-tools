package com.dsh.perf.root;

/** 工具箱统一风险标签：只读 / 临时提权 / 系统修改 / 实验性 / 可选联网。 */
final class RiskTag {
    static final String READ_ONLY = "只读";
    static final String TEMP_ROOT = "临时提权";
    static final String SYSTEM_MODIFY = "系统修改";
    static final String EXPERIMENTAL = "实验性";
    static final String OPTIONAL_NETWORK = "可选联网";

    static final class Tag {
        final String label;
        final int color;

        Tag(String label, int color) {
            this.label = label;
            this.color = color;
        }
    }

    private RiskTag() {}

    /** 只按工具标题做保守归类；未知项按“只读”展示，但仍应阅读描述中的具体限制。 */
    static Tag forTool(String title) {
        String t = title == null ? "" : title;
        if (t.contains("AI")) return new Tag(OPTIONAL_NETWORK, 0xFFB197FC);
        if (t.contains("充电") || t.contains("触发")) return new Tag(EXPERIMENTAL, Ui.C_DANGER);
        if (t.contains("终端") || t.contains("调频") || t.contains("内存回收")
                || t.contains("能力包") || t.contains("APK 安装")) {
            return new Tag(SYSTEM_MODIFY, 0xFFF5A524);
        }
        if (t.contains("一键恢复") || t.contains("启动守卫")) {
            return new Tag(SYSTEM_MODIFY, 0xFFF5A524);
        }
        if (t.contains("会话") || t.contains("Phoenix") || t.contains("限时清理")) {
            return new Tag(TEMP_ROOT, Ui.C_WARN);
        }
        return new Tag(READ_ONLY, Ui.C_OK);
    }
}
