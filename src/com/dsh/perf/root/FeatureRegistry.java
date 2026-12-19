package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 进程内功能注册表。只做声明/索引，不解析 APK、不执行网络或 Root。
 * 未来功能通过 FeatureRegistry.register(...) 进入，不需要修改首页布局。
 */
final class FeatureRegistry {
    static final FeatureRegistry INSTANCE = new FeatureRegistry();

    private final Map<String, FeaturePlugin> plugins = new LinkedHashMap<String, FeaturePlugin>();

    synchronized void register(FeaturePlugin plugin) {
        if (plugin == null || plugin.meta() == null) throw new IllegalArgumentException("feature is null");
        FeatureMeta m = plugin.meta();
        if (!m.id.matches("[a-z][a-z0-9_.-]{1,63}")) {
            throw new IllegalArgumentException("invalid feature id: " + m.id);
        }
        if (m.titleZh.length() == 0) throw new IllegalArgumentException("feature title is empty: " + m.id);
        if (m.writesSystem() && (!m.snapshotRequired || !m.verifyRequired || !m.rollbackRequired)) {
            throw new IllegalArgumentException("system-writing feature lacks snapshot/verify/rollback: " + m.id);
        }
        if (m.writesSystem() && m.permissions.isEmpty()) {
            throw new IllegalArgumentException("system-writing feature must declare permissions: " + m.id);
        }
        if (plugins.containsKey(m.id)) throw new IllegalArgumentException("duplicate feature id: " + m.id);
        plugins.put(m.id, plugin);
    }

    synchronized void registerAll(List<FeaturePlugin> list) {
        if (list == null) return;
        for (FeaturePlugin p : list) register(p);
    }

    synchronized FeaturePlugin find(String id) {
        return id == null ? null : plugins.get(id);
    }

    synchronized List<FeaturePlugin> all() {
        List<FeaturePlugin> out = new ArrayList<FeaturePlugin>(plugins.values());
        Collections.sort(out, new Comparator<FeaturePlugin>() {
            public int compare(FeaturePlugin a, FeaturePlugin b) {
                int c = a.meta().order - b.meta().order;
                if (c != 0) return c;
                c = a.meta().categoryZh.compareTo(b.meta().categoryZh);
                if (c != 0) return c;
                return a.meta().id.compareTo(b.meta().id);
            }
        });
        return out;
    }

    /** 纯元数据搜索；未来功能多起来时只增加索引，不增加首页高度。 */
    synchronized List<FeaturePlugin> search(String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.US);
        List<FeaturePlugin> out = new ArrayList<FeaturePlugin>();
        for (FeaturePlugin p : all()) {
            FeatureMeta m = p.meta();
            String hay = (m.id + " " + m.titleZh + " " + m.titleEn + " "
                    + m.summaryZh + " " + m.summaryEn + " "
                    + m.categoryZh + " " + m.categoryEn + " " + m.risk.zh + " " + m.risk.en
                    + " " + m.permissions + " " + m.dependencies)
                    .toLowerCase(Locale.US);
            if (q.length() == 0 || hay.indexOf(q) >= 0) out.add(p);
        }
        return out;
    }

    synchronized List<String> categories(boolean english) {
        List<String> out = new ArrayList<String>();
        for (FeaturePlugin p : all()) {
            String c = p.meta().category(english);
            if (!out.contains(c)) out.add(c);
        }
        return out;
    }

    synchronized int size() {
        return plugins.size();
    }
}
