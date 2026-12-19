package com.dsh.perf.root;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URL;
import java.util.Locale;

/**
 * 可选的 OpenAI 兼容“AI 复核”客户端。只做用户确认后的单次请求，不自动重试/
 * 不后台轮询；固定检查脱敏内容后由调用方决定是否发送。失败时调用方保留本地结果。
 */
final class AiEnhancer {
    static final int MAX_RESPONSE_CHARS = 16000;
    static final String SYSTEM_PROMPT =
            "你是本地日志诊断的复核助手。用户会给出手机/内核摘要、本地规则诊断结果和一段已脱敏日志。"
                    + "请指出可能遗漏的失败原因、需要补充的证据和下一步排查顺序，优先给只读、可撤稿的步骤；"
                    + "不要生成可直接执行的漏洞利用代码，不要建议绕过安全检测，不确定就明确说不确定。"
                    + "回答用中文、简洁分点；用户本地诊断结果是主要依据，你只能作为复核建议。";
    static final String CAPABILITY_AUDIT_PROMPT =
            "你是 Android 声明式能力包的安全审计助手。用户会给出一个只包含属性/调度/挂载/授权声明的"
                    + " JSON 能力包摘要（不是可执行脚本）。请只基于给出的动作清单，指出：可能造成权限"
                    + "或稳定性风险的动作、需要人工核对的目标/值、与“只在本次开机生效/可回滚”承诺"
                    + "不一致的地方，以及建议用户先做的只读验证。不要生成可直接执行的漏洞利用代码、"
                    + "不要建议绕过安全检测、不要假定未给出的设备状态；不确定就明确说不确定。"
                    + "回答用中文、简洁分点。审计建议不能替代本地校验和用户确认。";
    static final String PROFILE_SUGGEST_PROMPT =
            "你是 Android 临时 Root 临时内核 profile 的兼容性分析助手。用户会给出设备摘要、当前内核、"
                    + "本地只读匹配器给出的少量候选 profile 和分数。请说明这些候选的先后风险、还必须"
                    + "人工核对的兼容性条件（完整内核 release、页大小、KMI、SELinux、补丁号、构建号等），"
                    + "以及如果信息不足应怎样补齐证据。不得编造 offset、符号、支持状态或“可执行”"
                    + "结论；不精确候选只能用于人工核对，不能直接执行；不要生成利用代码或绕过检测的步骤。"
                    + "回答用中文、简洁分点。";

    static final class Result {
        final boolean ok;
        final String text;
        final String error;
        final String model;
        final int inputTokens;
        final int maxTokens;

        Result(boolean ok, String text, String error, String model,
               int inputTokens, int maxTokens) {
            this.ok = ok;
            this.text = text == null ? "" : text;
            this.error = error == null ? "" : error;
            this.model = model == null ? "" : model;
            this.inputTokens = inputTokens;
            this.maxTokens = maxTokens;
        }
    }

    private AiEnhancer() {}

    static Result analyze(String baseUrl, String modelsCsv, String apiKey,
                          String userContent, int maxTokens) {
        return analyzeWithPrompt(SYSTEM_PROMPT, baseUrl, modelsCsv, apiKey,
                userContent, maxTokens);
    }

    /** 允许不同只读审计场景使用各自的固定系统提示；仍然只做一次用户确认后的请求。 */
    static Result analyzeWithPrompt(String systemPrompt, String baseUrl, String modelsCsv,
                                    String apiKey, String userContent, int maxTokens) {
        String system = systemPrompt == null || systemPrompt.trim().length() == 0
                ? SYSTEM_PROMPT : systemPrompt.trim();
        int budget = AiBudget.clampTokens(maxTokens);
        String base = baseUrl == null ? "" : baseUrl.trim();
        String policy = UrlPolicy.checkBase(base);
        if (policy != null) return fail("接口地址无效：" + policy, "", budget);
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.length() == 0) return fail("请先填写接口地址（Base URL）", "", budget);
        if (!isLoopbackBase(base) && (apiKey == null || apiKey.trim().length() == 0)) {
            return fail("未配置 API Key（非本机接口）；已保留本地诊断结果", "", budget);
        }
        String endpoint = base.endsWith("/chat/completions") ? base : base + "/chat/completions";
        String content = userContent == null ? "" : userContent;
        int inputTokens = AiBudget.estimateTokens(system) + AiBudget.estimateTokens(content);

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
                req.put("max_tokens", budget);
                JSONArray msgs = new JSONArray();
                JSONObject sys = new JSONObject();
                sys.put("role", "system");
                sys.put("content", system);
                msgs.put(sys);
                JSONObject usr = new JSONObject();
                usr.put("role", "user");
                usr.put("content", content);
                msgs.put(usr);
                req.put("messages", msgs);

                Net.Resp r = Net.request("POST", endpoint, req.toString(), apiKey,
                        "application/json", 65000);
                if (!r.ok()) {
                    lastErr.append(model).append(": ");
                    if (r.code == -1) lastErr.append(r.error);
                    else lastErr.append("HTTP ").append(r.code).append(' ').append(shorten(r.body, 160));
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
                String ans = msg.optString("content", "");
                if (ans == null || ans.trim().length() == 0) {
                    ans = msg.optString("reasoning_content", "");
                }
                if (ans == null || ans.trim().length() == 0) {
                    lastErr.append(model).append(": 模型返回空内容；");
                    continue;
                }
                ans = ans.trim();
                if (ans.length() > MAX_RESPONSE_CHARS) {
                    ans = ans.substring(0, MAX_RESPONSE_CHARS) + "\n…（内容过长，已截断）";
                }
                return new Result(true, ans, "", model, inputTokens, budget);
            } catch (Throwable e) {
                String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                lastErr.append(model).append(": ").append(shorten(m, 140)).append("；");
            }
        }
        if (!tried) return fail("没有填写模型名（多个用英文逗号分隔）", "", budget);
        return fail("AI 接口调用失败：" + shorten(lastErr.toString(), 300)
                + "；本地诊断结果仍保留", "", budget);
    }

    static boolean isLoopbackBase(String base) {
        try {
            String host = new URL(base).getHost();
            if (host == null) return false;
            host = host.toLowerCase(Locale.ROOT);
            return host.equals("127.0.0.1") || host.equals("localhost")
                    || host.equals("::1") || host.equals("10.0.2.2");
        } catch (Throwable e) {
            return false;
        }
    }

    private static Result fail(String msg, String model, int maxTokens) {
        return new Result(false, "", msg, model, 0, maxTokens);
    }

    private static String shorten(String s, int max) {
        if (s == null) return "";
        String t = s.replace('\n', ' ').replace('\r', ' ').trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }
}
