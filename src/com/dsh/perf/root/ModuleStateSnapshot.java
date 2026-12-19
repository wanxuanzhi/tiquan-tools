package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 手工模块开关快照（schema v2）。RescueX 等救砖工具强调“有归属的手工快照 + 恢复前差异预览”；
 * 本类只保存 id/name/version/enabled，不读模块文件正文，不写系统；写入仍由 RootBridge 完成。
 * 纯 Java，便于主机测试。格式为带版本头的行文本，避免测试/旧代码依赖 org.json。
 */
final class ModuleStateSnapshot {
    static final int VERSION = 2;

    static final class Entry {
        final String id, name, version;
        final boolean enabled;

        Entry(String id, String name, String version, boolean enabled) {
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
            this.version = version == null ? "" : version;
            this.enabled = enabled;
        }
    }

    static final class Snapshot {
        final int version;
        final long takenAt;
        final String bootId;
        final String channel;
        final List<Entry> entries;

        Snapshot(int version, long takenAt, String bootId, String channel, List<Entry> entries) {
            this.version = version;
            this.takenAt = takenAt;
            this.bootId = bootId == null ? "" : bootId;
            this.channel = channel == null ? "" : channel;
            List<Entry> copy = new ArrayList<Entry>();
            if (entries != null) for (Entry e : entries) if (e != null) copy.add(e);
            this.entries = Collections.unmodifiableList(copy);
        }
    }

    static final class Change {
        final String id, name;
        final boolean before, after;

        Change(String id, String name, boolean before, boolean after) {
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
            this.before = before;
            this.after = after;
        }
    }

    static final class Diff {
        final List<Change> changes = new ArrayList<Change>();
        final List<String> skipped = new ArrayList<String>();
        int unchanged = 0;
    }

    private static final String[] PROTECTED = {"zygisksu", "zygisk_vector"};

    private ModuleStateSnapshot() {}

    private static boolean isProtected(String id) {
        if (id == null) return false;
        for (int i = 0; i < PROTECTED.length; i++) if (PROTECTED[i].equals(id)) return true;
        return false;
    }

    static Snapshot capture(long takenAt, String bootId, String channel, List<Entry> entries) {
        return new Snapshot(VERSION, takenAt, bootId, channel, entries);
    }

    /** 把快照序列化为行文本；字段会做反斜杠/制表/换行转义。 */
    static String serialize(Snapshot s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        b.append(VERSION).append('\n');
        b.append(s.takenAt).append('\n');
        b.append(escape(s.bootId)).append('\n');
        b.append(escape(s.channel)).append('\n');
        for (Entry e : s.entries) {
            b.append(escape(e.id)).append('\t')
                    .append(e.enabled ? '1' : '0').append('\t')
                    .append(escape(e.name)).append('\t')
                    .append(escape(e.version)).append('\n');
        }
        return b.toString();
    }

    /** 解析当前 schema；格式错误或版本不符返回 null。 */
    static Snapshot parse(String text) {
        if (text == null) return null;
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        if (lines.length < 4) return null;
        int version;
        long at;
        try {
            version = Integer.parseInt(lines[0].trim());
            at = Long.parseLong(lines[1].trim());
        } catch (Throwable e) {
            return null;
        }
        if (version != VERSION) return null;
        String bootId = unescape(lines[2]);
        String channel = unescape(lines[3]);
        List<Entry> entries = new ArrayList<Entry>();
        for (int i = 4; i < lines.length; i++) {
            String line = lines[i];
            if (line.length() == 0) continue;
            String[] p = line.split("\t", -1);
            if (p.length < 4) continue;
            String id = unescape(p[0]);
            if (id.length() == 0) continue;
            boolean enabled = "1".equals(p[1].trim()) || "true".equalsIgnoreCase(p[1].trim());
            entries.add(new Entry(id, unescape(p[2]), unescape(p[3]), enabled));
        }
        return new Snapshot(version, at, bootId, channel, entries);
    }

    /**
     * 只对“快照中存在且当前仍存在、版本相同、非核心保护”的模块生成变更。
     * 当前存在但快照里没有的模块不会被动；核心模块不参与。
     */
    static Diff preview(Snapshot snapshot, List<Entry> current) {
        Diff d = new Diff();
        if (snapshot == null || snapshot.entries == null || snapshot.entries.isEmpty()) {
            return d;
        }
        Map<String, Entry> now = new LinkedHashMap<String, Entry>();
        if (current != null) {
            for (Entry e : current) {
                if (e != null && e.id.length() > 0 && !now.containsKey(e.id)) now.put(e.id, e);
            }
        }
        for (Entry e : snapshot.entries) {
            if (e == null || e.id.length() == 0) continue;
            if (isProtected(e.id)) {
                d.skipped.add(e.id + "：核心框架模块，跳过");
                continue;
            }
            Entry cur = now.get(e.id);
            if (cur == null) {
                d.skipped.add(e.id + "：当前未安装或无法读取，跳过");
                continue;
            }
            String sv = normVersion(e.version);
            String cv = normVersion(cur.version);
            // 旧格式快照没有版本字段时仍允许；但快照有版本、当前读不到/不同则保守跳过。
            if (sv.length() > 0 && !sv.equals(cv)) {
                d.skipped.add(e.id + "：版本已变化（备份 " + e.version
                        + "，当前 " + (cur.version.length() > 0 ? cur.version : "未知") + "），跳过");
                continue;
            }
            if (e.enabled == cur.enabled) {
                d.unchanged++;
                continue;
            }
            d.changes.add(new Change(e.id, cur.name.length() > 0 ? cur.name : e.name,
                    cur.enabled, e.enabled));
        }
        return d;
    }

    static String diffText(Diff d) {
        if (d == null) return "";
        StringBuilder b = new StringBuilder();
        b.append("将修改 ").append(d.changes.size()).append(" 个，跳过 ")
                .append(d.skipped.size()).append(" 个，无需变更 ").append(d.unchanged).append(" 个。");
        int n = 0;
        for (Change c : d.changes) {
            if (n++ >= 20) { b.append("\n…更多变更已省略"); break; }
            b.append("\n· ").append(c.id).append("（")
                    .append(c.name.length() > 0 ? c.name : "未命名").append("）：")
                    .append(c.before ? "启用" : "停用").append(" → ")
                    .append(c.after ? "启用" : "停用");
        }
        int m = 0;
        for (String s : d.skipped) {
            if (m++ >= 20) { b.append("\n…更多跳过项已省略"); break; }
            b.append("\n· 跳过 ").append(s);
        }
        return b.toString();
    }

    private static String escape(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': b.append("\\\\"); break;
                case '\t': b.append("\\t"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                default: b.append(c);
            }
        }
        return b.toString();
    }

    private static String unescape(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) {
                b.append(c);
                continue;
            }
            char n = s.charAt(++i);
            switch (n) {
                case 't': b.append('\t'); break;
                case 'n': b.append('\n'); break;
                case 'r': b.append('\r'); break;
                case '\\': b.append('\\'); break;
                default: b.append('\\').append(n);
            }
        }
        return b.toString();
    }

    static String channelLabel(boolean rootTemporary, boolean rootShellOnly, String rootManager) {
        String m = rootManager == null ? "" : rootManager.trim();
        if (m.length() > 0) return m;
        if (rootTemporary) return "late-load";
        if (rootShellOnly) return "shizuku-shell";
        return "unknown";
    }

    /** 只用于测试/显示：把版本号字符串规范化，避免空格差异。 */
    static String normVersion(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.US);
    }
}
