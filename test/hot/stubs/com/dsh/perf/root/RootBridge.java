package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

/** Host-only stub for RootBridge. It records scripts and returns scripted responses. */
final class RootBridge {
    static final class CmdResult {
        final int code;
        final String out;
        final boolean timedOut;

        CmdResult(int code, String out, boolean timedOut) {
            this.code = code;
            this.out = out == null ? "" : out;
            this.timedOut = timedOut;
        }

        boolean ok() {
            return !timedOut && code == 0;
        }
    }

    static final List<String> scripts = new ArrayList<String>();
    private static final LinkedList<CmdResult> responses = new LinkedList<CmdResult>();

    private RootBridge() {}

    static void reset() {
        scripts.clear();
        responses.clear();
    }

    static void reply(int code, String out, boolean timedOut) {
        responses.add(new CmdResult(code, out, timedOut));
    }

    static CmdResult runRoot(String script, int timeoutMs) {
        scripts.add(script);
        if (!responses.isEmpty()) return responses.removeFirst();
        return new CmdResult(0, "", false);
    }

    static CmdResult runRootOnce(String script, int timeoutMs) {
        return runRoot(script, timeoutMs);
    }
}
