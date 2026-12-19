package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.List;

/**
 * 测试桩：只为纯 JVM 测试提供 RootBridge 的最小接口，不访问设备、不执行命令。
 * runRoot 可注入固定返回，供 ModuleLogAggregator.capture 验证命令与失败处理。
 */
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

    static final class ModuleInfo {
        final String id, name, version;
        final boolean enabled;

        ModuleInfo(String id, String name, String version, boolean enabled) {
            this.id = id;
            this.name = name;
            this.version = version;
            this.enabled = enabled;
        }
    }

    static volatile CmdResult nextResult;
    static volatile String lastScript = "";
    static volatile int calls = 0;

    private RootBridge() {}

    static void reset() {
        nextResult = null;
        lastScript = "";
        calls = 0;
    }

    static CmdResult runRoot(String script, int timeoutMs) {
        calls++;
        lastScript = script == null ? "" : script;
        CmdResult r = nextResult;
        return r != null ? r : new CmdResult(-1, "", false);
    }

    static List<ModuleInfo> listModules() {
        return new ArrayList<ModuleInfo>();
    }

    static boolean isProtectedModule(String id) {
        return "zygisksu".equals(id) || "zygisk_vector".equals(id);
    }
}
