package com.dsh.perf.root;

import android.content.Context;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;

/** 读取 APK 内置的诊断规则；缺失或损坏时返回空规则库，不联网补规则。 */
final class DiagAssets {
    static final String RULES_ASSET = "diag/rules.tsv";

    private DiagAssets() {}

    static DiagEngine load(Context context) throws IOException {
        InputStream in = null;
        try {
            in = context.getAssets().open(RULES_ASSET);
            return DiagEngine.load(new InputStreamReader(in, "UTF-8"));
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }
}
