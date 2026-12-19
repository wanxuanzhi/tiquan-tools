package com.dsh.perf.root;

import java.util.Locale;

/** 可选的 AI 增强预算计算：纯本地估算，不调用任何接口。 */
final class AiBudget {
    static final int MIN_TOKENS = 64;
    static final int MAX_TOKENS = 2048;
    static final int DEFAULT_TOKENS = 600;

    private AiBudget() {}

    /**
     * 粗略 token 估算：CJK/假名/谚文每字约 1 token，其它字符约 4 字符/token。
     * 只用于预览和费用量级估计，不等于服务商的真实 tokenizer。
     */
    static int estimateTokens(String text) {
        if (text == null || text.length() == 0) return 0;
        int cjk = 0;
        int other = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < text.length()
                    && Character.isLowSurrogate(text.charAt(i + 1))) {
                i++;
                other++;
                continue;
            }
            if ((c >= 0x2E80 && c <= 0x9FFF) || (c >= 0xAC00 && c <= 0xD7AF)
                    || (c >= 0xF900 && c <= 0xFAFF) || (c >= 0xFF00 && c <= 0xFFEF)) {
                cjk++;
            } else {
                other++;
            }
        }
        int t = cjk + (other + 3) / 4;
        return t == 0 ? 1 : t;
    }

    static int clampTokens(int value) {
        if (value < MIN_TOKENS) return MIN_TOKENS;
        if (value > MAX_TOKENS) return MAX_TOKENS;
        return value;
    }

    /** 最坏情况估算：输入按实际估算，输出按 maxTokens 上限。单价单位为“每百万 token”。 */
    static double estimateMaxCost(int inputTokens, int maxOutputTokens,
                                  double priceInPerMillion, double priceOutPerMillion) {
        double in = Math.max(0, inputTokens) * Math.max(0.0, priceInPerMillion) / 1000000.0;
        double out = Math.max(0, maxOutputTokens) * Math.max(0.0, priceOutPerMillion) / 1000000.0;
        return in + out;
    }

    static String formatCost(double value) {
        if (value <= 0.0) return "0";
        if (value >= 1.0) return String.format(Locale.US, "%.4f", value);
        return String.format(Locale.US, "%.6f", value);
    }
}
