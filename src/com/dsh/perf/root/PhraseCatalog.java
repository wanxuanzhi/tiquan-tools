package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 英文短语目录：优先整句命中；动态拼接的消息再按最长短语替换。
 *
 * <p>目录键必须是源码里的完整中文界面片段。这样日志/结果消息用字符串拼接时，
 * 也能把固定片段翻成英文而保留路径、包名和数值。本类不依赖 Android，可在
 * 纯 JVM 回归里验证。</p>
 */
final class PhraseCatalog {
    private final Map<String, String> exact;
    private final Map<Character, List<Key>> byFirst = new HashMap<Character, List<Key>>();

    private static final class Key {
        final String source;
        final String target;
        Key(String source, String target) {
            this.source = source;
            this.target = target;
        }
    }

    PhraseCatalog(Map<String, String> source) {
        Map<String, String> copy = new HashMap<String, String>();
        if (source != null) {
            for (Map.Entry<String, String> e : source.entrySet()) {
                if (e.getKey() == null || e.getKey().length() == 0) continue;
                if (e.getValue() == null) continue;
                copy.put(e.getKey(), e.getValue());
                Character first = e.getKey().charAt(0);
                List<Key> list = byFirst.get(first);
                if (list == null) {
                    list = new ArrayList<Key>();
                    byFirst.put(first, list);
                }
                list.add(new Key(e.getKey(), e.getValue()));
            }
        }
        for (List<Key> list : byFirst.values()) {
            Collections.sort(list, new Comparator<Key>() {
                public int compare(Key a, Key b) {
                    if (a.source.length() != b.source.length()) {
                        return b.source.length() - a.source.length();
                    }
                    return a.source.compareTo(b.source);
                }
            });
        }
        this.exact = Collections.unmodifiableMap(copy);
    }

    int size() {
        return exact.size();
    }

    String exact(String source) {
        return source == null ? null : exact.get(source);
    }

    /** 英文模式下把任意显示字符串中的中文片段替换为英文；没有命中时原样返回。 */
    String translate(String source) {
        if (source == null || source.length() == 0) return source;
        String hit = exact.get(source);
        if (hit != null) return tidyJoinedPunctuation(hit);
        if (!hasCjk(source)) return source;

        StringBuilder out = new StringBuilder(source.length() + 16);
        int i = 0;
        while (i < source.length()) {
            List<Key> list = byFirst.get(source.charAt(i));
            boolean matched = false;
            if (list != null) {
                for (Key key : list) {
                    if (key.source.length() > 0 && source.startsWith(key.source, i)) {
                        out.append(key.target);
                        i += key.source.length();
                        matched = true;
                        break;
                    }
                }
            }
            if (!matched) {
                out.append(source.charAt(i));
                i++;
            }
        }
        return tidyJoinedPunctuation(out.toString());
    }

    /**
     * 中文片段拼接成英文时，常见分号后紧跟英文单词。只在原本含中文的界面串上加一个
     * 空格，避免 "tools;It" 一类粘连；不改英文/命令/路径原样数据。
     */
    private static String tidyJoinedPunctuation(String s) {
        if (s == null || s.indexOf(';') < 0) return s;
        StringBuilder b = new StringBuilder(s.length() + 4);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            b.append(c);
            if (c == ';' && i + 1 < s.length()) {
                char next = s.charAt(i + 1);
                if ((next >= 'A' && next <= 'Z') || (next >= 'a' && next <= 'z')) b.append(' ');
            }
        }
        return b.toString();
    }

    static boolean hasCjk(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x3400 && c <= 0x9fff) return true;
        }
        return false;
    }
}
