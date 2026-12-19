package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 本机成功/失败记忆（纯 Java，可用 SharedPreferences 持久化）。
 *
 * <p>只保存哈希后的设备键、引擎 id、profile release 和计数，不保存序列号、
 * 账号、原始日志或任何密钥。记忆只用于本机排序和推荐，不会上传。</p>
 */
final class LocalMemory {
    private static final String HEADER = "v1";
    private static final int MAX_ENTRIES = 240;

    static final class Entry {
        final String deviceKey;
        final String profile;
        final String engine;
        int ok;
        int fail;
        long lastAt;

        Entry(String deviceKey, String profile, String engine, int ok, int fail, long lastAt) {
            this.deviceKey = deviceKey;
            this.profile = profile;
            this.engine = engine;
            this.ok = ok;
            this.fail = fail;
            this.lastAt = lastAt;
        }
    }

    private final List<Entry> entries = new ArrayList<Entry>();

    static LocalMemory empty() { return new LocalMemory(); }

    static LocalMemory parse(String text) {
        LocalMemory m = new LocalMemory();
        if (text == null || text.trim().length() == 0) return m;
        String[] lines = text.split("\n", -1);
        for (String line : lines) {
            if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
            if (line.length() == 0 || HEADER.equals(line.trim())) continue;
            String[] f = line.split("\t", -1);
            if (f.length != 6) continue;
            try {
                int ok = Integer.parseInt(f[3]);
                int fail = Integer.parseInt(f[4]);
                long last = Long.parseLong(f[5]);
                if (ok < 0 || fail < 0) continue;
                m.entries.add(new Entry(clean(f[0]), clean(f[1]), clean(f[2]), ok, fail, last));
            } catch (Throwable ignored) {}
        }
        return m;
    }

    String serialize() {
        StringBuilder sb = new StringBuilder(HEADER).append('\n');
        List<Entry> copy = new ArrayList<Entry>(entries);
        Collections.sort(copy, new Comparator<Entry>() {
            public int compare(Entry a, Entry b) {
                if (a.lastAt != b.lastAt) return b.lastAt > a.lastAt ? 1 : -1;
                return a.profile.compareTo(b.profile);
            }
        });
        int limit = Math.min(copy.size(), MAX_ENTRIES);
        for (int i = 0; i < limit; i++) {
            Entry e = copy.get(i);
            sb.append(clean(e.deviceKey)).append('\t')
                    .append(clean(e.profile)).append('\t')
                    .append(clean(e.engine)).append('\t')
                    .append(e.ok).append('\t').append(e.fail).append('\t')
                    .append(e.lastAt).append('\n');
        }
        return sb.toString();
    }

    void record(String deviceKey, String profile, String engine, boolean success, long now) {
        String dk = clean(deviceKey);
        String p = clean(profile);
        String en = clean(engine);
        if (dk.length() == 0) return;
        if (p.length() == 0) p = "-";
        Entry found = null;
        for (Entry e : entries) {
            if (e.deviceKey.equals(dk) && e.profile.equals(p) && e.engine.equals(en)) {
                found = e;
                break;
            }
        }
        if (found == null) {
            found = new Entry(dk, p, en, 0, 0, now);
            entries.add(found);
        }
        if (success) found.ok++;
        else found.fail++;
        found.lastAt = now;
        if (entries.size() > MAX_ENTRIES) {
            Collections.sort(entries, new Comparator<Entry>() {
                public int compare(Entry a, Entry b) {
                    if (a.lastAt == b.lastAt) return 0;
                    return a.lastAt < b.lastAt ? 1 : -1;
                }
            });
            while (entries.size() > MAX_ENTRIES) entries.remove(entries.size() - 1);
        }
    }

    /** 同一设备、同一 profile 的历史成功/失败计数。 */
    int okCount(String deviceKey, String profile) {
        int n = 0;
        for (Entry e : entries) {
            if (e.deviceKey.equals(clean(deviceKey)) && e.profile.equals(clean(profile))) n += e.ok;
        }
        return n;
    }

    int failCount(String deviceKey, String profile) {
        int n = 0;
        for (Entry e : entries) {
            if (e.deviceKey.equals(clean(deviceKey)) && e.profile.equals(clean(profile))) n += e.fail;
        }
        return n;
    }

    /**
     * 候选排序加分：成功越多越高，失败会扣分；只在同设备同 profile 上生效。
     * 返回范围约 -6..20。
     */
    int bonusForProfile(String deviceKey, String profile) {
        int ok = Math.min(okCount(deviceKey, profile), 5);
        int fail = Math.min(failCount(deviceKey, profile), 3);
        return ok * 4 - fail * 2;
    }

    /** 某个引擎在本机最近一次成功过的 profile；没有返回空串。 */
    String bestProfile(String deviceKey, String engine) {
        Entry best = null;
        for (Entry e : entries) {
            if (!e.deviceKey.equals(clean(deviceKey))) continue;
            if (!e.engine.equals(clean(engine))) continue;
            if (e.ok <= e.fail || "-".equals(e.profile)) continue;
            if (best == null || e.ok > best.ok
                    || (e.ok == best.ok && e.lastAt > best.lastAt)) best = e;
        }
        return best == null ? "" : best.profile;
    }

    List<Entry> entriesFor(String deviceKey) {
        List<Entry> out = new ArrayList<Entry>();
        String dk = clean(deviceKey);
        for (Entry e : entries) if (e.deviceKey.equals(dk)) out.add(e);
        Collections.sort(out, new Comparator<Entry>() {
            public int compare(Entry a, Entry b) {
                if (a.ok != b.ok) return b.ok - a.ok;
                if (a.lastAt != b.lastAt) return a.lastAt < b.lastAt ? 1 : -1;
                return a.profile.compareTo(b.profile);
            }
        });
        return out;
    }

    /** 人类可读的本机记忆摘要，不含原始设备标识。 */
    String display(String deviceKey, int limit) {
        List<Entry> list = entriesFor(deviceKey);
        if (list.isEmpty()) return "本机还没有成功/失败记录。";
        StringBuilder sb = new StringBuilder();
        int n = Math.min(limit, list.size());
        for (int i = 0; i < n; i++) {
            Entry e = list.get(i);
            sb.append(e.ok > 0 ? "✓ " : "✗ ").append(e.engine)
                    .append(" 成功 ").append(e.ok).append(" / 失败 ").append(e.fail);
            if (!"-".equals(e.profile)) sb.append("\n   ").append(e.profile);
            if (e.lastAt > 0) {
                sb.append("\n   最近 ")
                        .append(new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
                                .format(new java.util.Date(e.lastAt)));
            }
            sb.append('\n');
        }
        if (list.size() > n) sb.append("…共 ").append(list.size()).append(" 条");
        return sb.toString().trim();
    }

    private static String clean(String s) {
        if (s == null) return "";
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim();
    }
}
