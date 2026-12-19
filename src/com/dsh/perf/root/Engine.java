package com.dsh.perf.root;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** 离线规则引擎 + OpenAI 兼容的联网模型诊断（失败自动换下一个模型）。 */
final class Engine {
    private Engine() {}

    static String offlinePlan(DeviceInfo d, boolean rootChecked, boolean rootOk,
                              String rootManager, List<RootBridge.ModuleInfo> modules) {
        StringBuilder sb = new StringBuilder();
        sb.append("【本地规则分析 · 离线】\n\n");
        sb.append("设备：").append(d.model).append("（").append(d.device).append("）\n");
        sb.append("内核：").append(d.kernel).append("\n\n");
        sb.append("路线判断：\n");
        if (d.bootloaderUnlocked()) {
            sb.append("· Bootloader 显示为已解锁：优先考虑 Magisk / KernelSU / APatch 这类需要改 boot 的 Root 方案；注意解锁通常清空数据。\n");
        } else {
            sb.append("· Bootloader 为锁定/未知：不要尝试修补 boot；优先查按机型、内核版本匹配的临时 Root 项目，或先用 Shizuku（ADB）做免 Root 的 shell 级操作。\n");
        }
        if (!rootChecked) {
            sb.append("· Root 状态尚未检测：在「模块」页检测；检测前需要先授权本机。\n");
        } else if (rootOk) {
            sb.append("· 已检测到 Root（管理器：").append(rootManager.length() == 0 ? "未知" : rootManager)
                    .append("）。可查看模块；启停模块通常需要重启，临时 Root 重启后会失效。\n");
        } else {
            sb.append("· 尚未检测到 Root。取得临时 Root 后回到本页刷新，再用模块功能。\n");
        }
        if (modules != null && modules.size() > 0) {
            sb.append("· 已读取 ").append(modules.size()).append(" 个模块：");
            int n = Math.min(5, modules.size());
            for (int i = 0; i < n; i++) {
                if (i > 0) sb.append("、");
                sb.append(modules.get(i).id);
            }
            if (modules.size() > n) sb.append(" 等");
            sb.append("。\n");
        }
        sb.append("\n下一步：\n");
        sb.append("1. 到「方案」页在线检索本机代号/内核关键词，核对项目的 uname -r 白名单与构建号；\n");
        sb.append("2. 只打开来源明确、有校验值的公开项目；不要直接运行来源不明的二进制；\n");
        sb.append("3. 任何提权前先备份并确认设备归属与授权；临时 Root 与热启动模块仅在当前开机有效，冷重启会失效。\n");
        sb.append("\n说明：离线规则不联网，不掌握最新机型支持情况；方案索引与临时 Root 引擎按你的点击执行，风险自担。");
        return sb.toString();
    }

    static String onlineDiagnose(DeviceInfo d, boolean rootChecked, boolean rootOk, String rootManager,
                                 List<RootBridge.ModuleInfo> modules, String baseUrl, String modelsCsv,
                                 String apiKey, String question) {
        String base = baseUrl == null ? "" : baseUrl.trim();
        String policyError = UrlPolicy.checkBase(base);
        if (policyError != null) return "模型接口地址无效：" + policyError;
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.length() == 0) return "请先填写模型接口地址（Base URL）。";
        String endpoint = base.endsWith("/chat/completions") ? base : base + "/chat/completions";
        String q = question == null || question.trim().length() == 0
                ? "为这台手机判断可用的临时 Root 路线，并说明如何安全地查看/启用模块。" : question.trim();

        StringBuilder moduleNames = new StringBuilder();
        if (modules != null) {
            for (int i = 0; i < modules.size() && i < 20; i++) {
                if (i > 0) moduleNames.append("、");
                moduleNames.append(modules.get(i).id);
            }
        }
        String rootText = !rootChecked ? "尚未检测" : (rootOk ? "已检测到 Root（" + rootManager + "）" : "未检测到 Root");
        String user = "设备信息：\n" + d.summary()
                + "\n\nRoot 状态：" + rootText
                + "\n模块列表：" + (moduleNames.length() == 0 ? "（未读取/无）" : moduleNames.toString())
                + "\n\n公开项目清单（仅作候选，不代表适用）：" + Catalog.promptCatalog()
                + "\n\n问题：" + q;

        String system = "你是安卓临时 Root 与模块管理助手。基于给定设备信息与公开项目清单，"
                + "给出可能路线、必须核对的兼容性条件（内核版本/构建号/页大小/KMI/SELinux 等）、风险与下一步，"
                + "优先引用清单里的项目名与链接。不要生成可直接执行的漏洞利用代码，"
                + "不要建议在未获授权设备上操作；不确定就明确说不确定。用中文分点简洁回答。";

        String[] models = (modelsCsv == null ? "" : modelsCsv).split(",");
        StringBuilder lastErr = new StringBuilder();
        boolean tried = false;
        for (String raw : models) {
            String model = raw.trim();
            if (model.length() == 0) continue;
            tried = true;
            try {
                JSONObject req = new JSONObject();
                req.put("model", model);
                req.put("stream", false);
                req.put("temperature", 0.2);
                req.put("max_tokens", 900);
                JSONArray msgs = new JSONArray();
                JSONObject sys = new JSONObject();
                sys.put("role", "system");
                sys.put("content", system);
                msgs.put(sys);
                JSONObject usr = new JSONObject();
                usr.put("role", "user");
                usr.put("content", user);
                msgs.put(usr);
                req.put("messages", msgs);

                Net.Resp r = Net.request("POST", endpoint, req.toString(), apiKey, "application/json", 65000);
                if (!r.ok()) {
                    String detail = r.error.length() > 0 ? r.error : errorDetail(r.body);
                    lastErr.append(model).append(": ");
                    if (r.code == -1) lastErr.append(detail);
                    else lastErr.append("HTTP ").append(r.code).append(" ").append(detail);
                    lastErr.append("；");
                    continue;
                }
                JSONObject o = new JSONObject(r.body);
                JSONArray ch = o.optJSONArray("choices");
                if (ch == null || ch.length() == 0) {
                    lastErr.append(model).append(": 返回里没有 choices；");
                    continue;
                }
                JSONObject msg = ch.getJSONObject(0).optJSONObject("message");
                if (msg == null) {
                    lastErr.append(model).append(": 返回里没有 message；");
                    continue;
                }
                String content = msg.optString("content", "");
                if (content == null || content.trim().length() == 0) {
                    content = msg.optString("reasoning_content", "");
                }
                if (content == null || content.trim().length() == 0) {
                    lastErr.append(model).append(": 模型返回空内容；");
                    continue;
                }
                return "【联网模型诊断 · " + model + "】\n\n" + content.trim();
            } catch (Exception e) {
                String message = e.getMessage();
                lastErr.append(model).append(": ").append(e.getClass().getSimpleName()).append(" ")
                        .append(message == null ? "" : shorten(message, 120)).append("；");
            }
        }
        if (!tried) return "请填写至少一个模型名（多个用英文逗号分隔）。";
        return "联网诊断失败：" + lastErr;
    }

    private static String errorDetail(String body) {
        if (body == null || body.trim().length() == 0) return "无响应内容";
        try {
            JSONObject o = new JSONObject(body);
            Object err = o.opt("error");
            if (err instanceof JSONObject) {
                String m = ((JSONObject) err).optString("message", "");
                if (m.length() > 0) return shorten(m, 180);
            } else if (err instanceof String && ((String) err).length() > 0) {
                return shorten((String) err, 180);
            }
            String m = o.optString("message", "");
            if (m.length() > 0) return shorten(m, 180);
        } catch (Exception ignored) {}
        return shorten(body, 180);
    }

    private static String shorten(String s, int n) {
        if (s == null) return "";
        s = s.replace('\n', ' ').trim();
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }
}
