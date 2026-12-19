package com.dsh.perf.root;

import android.content.Context;

/** 统一提权引擎接口：探测、准备、注入、验证、恢复、清理。 */
interface RootEngine {
    String id();
    String displayName();
    String summary();

    Probe probe(Context context);
    boolean prepare(Context context);
    Result inject(Context context, Listener listener);
    boolean verify(Context context);
    void recover(Context context, Result result);
    void cleanup(Context context, Result result);

    interface Listener {
        void onStep(String step, int percent, String detail);
        void onLog(String line);
    }

    final class Probe {
        final String engineId;
        final String name;
        final boolean available;
        final boolean recommended;
        final String rootType;
        final int risk; // 1 low, 2 medium, 3 high
        final String detail;
        final String profile;

        Probe(String engineId, String name, boolean available, boolean recommended,
              String rootType, int risk, String detail, String profile) {
            this.engineId = engineId == null ? "" : engineId;
            this.name = name == null ? "" : name;
            this.available = available;
            this.recommended = recommended;
            this.rootType = rootType == null ? "" : rootType;
            this.risk = risk;
            this.detail = detail == null ? "" : detail;
            this.profile = profile == null ? "" : profile;
        }
    }

    final class Result {
        final boolean invoked;
        final boolean success;
        final boolean timedOut;
        final boolean cancelled;
        final int exitCode;
        final String message;
        final String log;
        final long elapsedMs;

        Result(boolean invoked, boolean success, boolean timedOut, boolean cancelled,
               int exitCode, String message, String log, long elapsedMs) {
            this.invoked = invoked;
            this.success = success;
            this.timedOut = timedOut;
            this.cancelled = cancelled;
            this.exitCode = exitCode;
            this.message = message == null ? "" : message;
            this.log = log == null ? "" : log;
            this.elapsedMs = elapsedMs;
        }
    }
}
