package com.dsh.perf.root;

/** 触发任务可用脚本的纯逻辑判定；与 UI 无关，便于测试。 */
final class TriggerPolicy {
    private TriggerPolicy() {}

    static boolean allowed(String name, String riskNote, String body) {
        if (body == null || body.trim().length() == 0) return false;
        if (TerminalGuard.risksFor(body).length() > 0) return false;
        if (riskNote != null && riskNote.indexOf("高风险") >= 0) return false;
        if (name != null && name.indexOf("高风险") >= 0) return false;
        return true;
    }
}
