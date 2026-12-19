package com.dsh.perf.root;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/** 注册所有 RootEngine，并给出探测结果与推荐引擎。 */
final class EngineRegistry {
    private static final RootEngine[] ENGINES = {
            new TempRootEngine(),
            new GhostLockEngine(),
            new ShizukuEngine()
    };

    private EngineRegistry() {}

    static List<RootEngine.Probe> probeAll(Context context) {
        List<RootEngine.Probe> out = new ArrayList<RootEngine.Probe>();
        for (RootEngine e : ENGINES) {
            try { out.add(e.probe(context)); } catch (Throwable ignored) {}
        }
        return out;
    }

    static RootEngine find(String id) {
        if (id == null) return null;
        for (RootEngine e : ENGINES) if (id.equals(e.id())) return e;
        return null;
    }

    static RootEngine recommend(List<RootEngine.Probe> probes) {
        if (probes == null) return null;
        RootEngine ghost = null;
        RootEngine shizuku = null;
        for (RootEngine.Probe p : probes) {
            if (p == null || !p.available) continue;
            if ("temp-root".equals(p.engineId)) return find(p.engineId);
            if ("ghostlock".equals(p.engineId)) ghost = find(p.engineId);
            if ("shizuku".equals(p.engineId)) shizuku = find(p.engineId);
        }
        return ghost != null ? ghost : shizuku;
    }
}
