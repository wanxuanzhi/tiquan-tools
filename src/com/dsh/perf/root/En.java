package com.dsh.perf.root;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * 全应用英文资源入口。英文资源来自 assets/i18n/en.json（中文源片段 → 英文），
 * 仅在语言偏好为英文时启用；中文模式原样返回，不改变中文界面。
 */
final class En {
    private static volatile PhraseCatalog catalog;
    private static volatile boolean loadTried = false;

    private En() {}

    static String t(Context c, String s) {
        if (s == null || s.length() == 0) return s;
        if (c == null || !I18n.english(c)) return s;
        return catalog(c).translate(s);
    }

    static CharSequence t(Context c, CharSequence s) {
        if (s == null) return null;
        if (c == null || !I18n.english(c)) return s;
        if (s instanceof android.text.Spanned) {
            // 带样式的文本通常由 Ui.primaryCapsule 预先本地化；这里只处理纯文本，
            // 避免把 RelativeSizeSpan 等样式丢掉。
            String raw = s.toString();
            String translated = catalog(c).translate(raw);
            return translated.equals(raw) ? s : translated;
        }
        return catalog(c).translate(s.toString());
    }

    static void warm(Context c) {
        if (c == null) return;
        try { catalog(c); } catch (Throwable ignored) {}
    }

    private static PhraseCatalog catalog(Context c) {
        PhraseCatalog local = catalog;
        if (local != null) return local;
        synchronized (En.class) {
            local = catalog;
            if (local != null) return local;
            if (loadTried && local == null) return new PhraseCatalog(null);
            loadTried = true;
            Map<String, String> map = new HashMap<String, String>();
            InputStream in = null;
            try {
                in = c.getAssets().open("i18n/en.json");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                JSONObject root = new JSONObject(new String(out.toByteArray(), "UTF-8"));
                Iterator<String> it = root.keys();
                while (it.hasNext()) {
                    String key = it.next();
                    Object value = root.opt(key);
                    if (value instanceof String) map.put(key, (String) value);
                }
            } catch (Throwable ignored) {
                // 资源缺失时保持原样，不因翻译失败让界面崩溃或静默写错配置。
            } finally {
                if (in != null) {
                    try { in.close(); } catch (Throwable ignored) {}
                }
            }
            catalog = new PhraseCatalog(map);
            return catalog;
        }
    }
}
