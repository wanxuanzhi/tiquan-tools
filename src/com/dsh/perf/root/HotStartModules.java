package com.dsh.perf.root;

import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;

/**
 * 当前开机内的有序热启动。
 *
 * 白名单只有四个模块（顺序固定）：
 * zygisk 注入提供者（zygisksu）→ 单次 Zygote 热重启 → zygisk_vector →
 * KernelSU-Tuner → FreePPS。
 *
 * 未知模块、以及“签证/主题认证”等其他模块不会被发现、更不会被执行。
 * 所有步骤都先读证据再决定是否执行；结果写入 root 可读的状态文件，供 UI 回读。
 * 本类只通过 RootBridge 执行；不直接碰设备。
 */
final class HotStartModules {
    static final String ZYGISK = "zygisksu";
    static final String VECTOR = "zygisk_vector";
    static final String TUNER = "KernelSU-Tuner";
    static final String FREEPPS = "FreePPS";

    private static final String HOT_LOG = "/data/local/tmp/dsh_hotstart.log";
    private static final String HOT_SCRIPT = "/data/local/tmp/dsh_hotstart.sh";

    static final class State {
        boolean root;
        boolean zyInstalled, zyEnabled, zyRunning;
        boolean vecInstalled, vecEnabled, vecRunning;
        boolean timedOut;
        String rawError = "";

        // ---- 兼容扩展：只看这些字段的旧调用不会受影响 ----
        String bootId = "";
        int zygotePid = 0;
        boolean zygoteInjected = false;
        boolean zygoteRestartUsed = false;
        boolean vectorNamespaceOk = false;
        boolean vectorInjected = false;
        boolean tunerInstalled = false, tunerEnabled = false;
        boolean tunerRunning = false, tunerApplied = false;
        boolean freeppsInstalled = false, freeppsEnabled = false, freeppsRunning = false;
        boolean planLocked = false;
        String planStatus = "IDLE";
        String planStep = "";
        String planMessage = "";
        String stepZygisksu = "";
        String stepZygote = "";
        String stepVector = "";
        String stepTuner = "";
        String stepFreepps = "";

        /** 保持旧语义：Zygisk 两个进程都在且 Vector 进程在。 */
        boolean hotRunning() {
            return zyRunning && vecRunning;
        }

        /** 保持旧语义：zygisksu 与 zygisk_vector 都已安装且启用。 */
        boolean installReady() {
            return zyInstalled && zyEnabled && vecInstalled && vecEnabled;
        }

        /** Zygisk 提供者进程完整，且当前 Zygote 已经映射了 zygisk。 */
        boolean zygiskReady() {
            return zyRunning && zygoteInjected;
        }

        /** Vector 进程在 init mount namespace 内，且 verbose 日志确认了注入。 */
        boolean vectorReady() {
            return vecRunning && vectorNamespaceOk && vectorInjected;
        }

        /** Tuner 本 boot 已应用预设，且至少一个守护 PID 存活。 */
        boolean tunerReady() {
            return tunerInstalled && tunerEnabled && tunerApplied && tunerRunning;
        }

        /** FreePPS daemon 在运行。 */
        boolean freeppsReady() {
            return freeppsInstalled && freeppsEnabled && freeppsRunning;
        }

        /** 未安装/已停用的可选模块视为“无需拉起”，不影响整条链。 */
        boolean tunerSatisfied() {
            return !tunerInstalled || !tunerEnabled || tunerReady();
        }

        boolean freeppsSatisfied() {
            return !freeppsInstalled || !freeppsEnabled || freeppsReady();
        }

        /** 白名单中所有应运行的模块都已由证据确认就绪。 */
        boolean whitelistReady() {
            return zygiskReady() && vectorReady() && tunerSatisfied() && freeppsSatisfied();
        }

        /** 后台执行器是否仍持有锁。 */
        boolean planActive() {
            return planLocked;
        }
    }

    private HotStartModules() {}

    /**
     * 只读检查：模块安装/启用状态、进程、Zygote maps、vectord namespace、
     * Vector verbose 日志、Tuner PID/.applied、FreePPS PID、上次状态文件。
     * 不修改任何文件，不启动任何模块。
     */
    static State inspect() {
        State s = new State();
        RootBridge.CmdResult r = RootBridge.runRoot(buildInspectScript(), 20000);
        s.root = r.ok() && r.out.contains("HOT_UID=0");
        s.timedOut = r.timedOut;
        if (!s.root) return s;

        boolean zyPtrace = false, zyDaemon = false;
        boolean vecRunning = false;
        boolean vecDisabled = false;
        boolean tunerDisabled = false, freeppsDisabled = false;
        boolean inState = false;
        HashMap<String, String> state = new HashMap<String, String>();

        String[] lines = r.out.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.length() == 0) continue;
            if ("HOT_STATE_BEGIN".equals(line)) {
                inState = true;
                continue;
            }
            if ("HOT_STATE_END".equals(line)) {
                inState = false;
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String key = line.substring(0, eq).trim();
            String val = line.substring(eq + 1).trim();
            if (inState) {
                state.put(key, val);
                continue;
            }
            if ("HOT_BOOT".equals(key)) s.bootId = val;
            else if ("HOT_ZYI".equals(key)) s.zyInstalled = "1".equals(val);
            else if ("HOT_ZYD".equals(key)) s.zyEnabled = !"1".equals(val);
            else if ("HOT_ZYP".equals(key)) zyPtrace = "1".equals(val);
            else if ("HOT_ZYK".equals(key)) zyDaemon = "1".equals(val);
            else if ("HOT_VI".equals(key)) s.vecInstalled = "1".equals(val);
            else if ("HOT_VD".equals(key)) vecDisabled = "1".equals(val);
            else if ("HOT_VR".equals(key)) vecRunning = "1".equals(val);
            else if ("HOT_ZPID".equals(key)) s.zygotePid = parseInt(val);
            else if ("HOT_ZINJ".equals(key)) s.zygoteInjected = "1".equals(val);
            else if ("HOT_RESTARTED".equals(key)) s.zygoteRestartUsed = "1".equals(val);
            else if ("HOT_VNS".equals(key)) s.vectorNamespaceOk = "1".equals(val);
            else if ("HOT_VINJ".equals(key)) s.vectorInjected = "1".equals(val);
            else if ("HOT_TI".equals(key)) s.tunerInstalled = "1".equals(val);
            else if ("HOT_TD".equals(key)) tunerDisabled = "1".equals(val);
            else if ("HOT_TPID".equals(key)) s.tunerRunning = "1".equals(val);
            else if ("HOT_TAPP".equals(key)) s.tunerApplied = "1".equals(val);
            else if ("HOT_FI".equals(key)) s.freeppsInstalled = "1".equals(val);
            else if ("HOT_FD".equals(key)) freeppsDisabled = "1".equals(val);
            else if ("HOT_FPID".equals(key)) s.freeppsRunning = "1".equals(val);
            else if ("HOT_LOCK".equals(key)) s.planLocked = "1".equals(val);
        }
        s.vecEnabled = !vecDisabled;
        s.tunerEnabled = !tunerDisabled;
        s.freeppsEnabled = !freeppsDisabled;
        s.vecRunning = vecRunning;
        s.zyRunning = zyPtrace && zyDaemon;

        String stateBoot = state.get("boot_id");
        if (stateBoot != null && stateBoot.equals(s.bootId)) {
            String ps = state.get("plan_status");
            if (ps != null && ps.length() > 0) s.planStatus = ps;
            String st = state.get("current_step");
            if (st != null) s.planStep = st;
            String msg = state.get("message");
            if (msg != null) s.planMessage = msg;
            s.stepZygisksu = valueOrEmpty(state.get("s_zygisksu"));
            s.stepZygote = valueOrEmpty(state.get("s_zygote"));
            s.stepVector = valueOrEmpty(state.get("s_zygisk_vector"));
            s.stepTuner = valueOrEmpty(state.get("s_tuner"));
            s.stepFreepps = valueOrEmpty(state.get("s_freepps"));
        }
        return s;
    }

    /**
     * 有序拉起白名单模块。只负责校验和启动分离的执行器，立即返回；
     * 实际流程在 root 脚本里进行，可能重启 Zygote 并结束本应用进程，
     * 用户重新打开后通过 {@link #inspect()} / logTail() 查看状态。
     * 未知模块和“签证”不在这里的代码路径中。
     */
    static RootBridge.CmdResult activate() {
        State s = inspect();
        if (!s.root) {
            return new RootBridge.CmdResult(-1, "需要先取得可用的 Root", false);
        }
        if (!s.installReady()) {
            return new RootBridge.CmdResult(-1, "需要已安装且启用的 zygisksu 与 zygisk_vector（热启动模块）", false);
        }
        if (s.planLocked) {
            return new RootBridge.CmdResult(0, "热启动流程正在运行，请稍候", false);
        }
        if (s.whitelistReady()) {
            return new RootBridge.CmdResult(0, "热启动模块已全部就绪（无需重启）", false);
        }
        String b64 = Base64.encodeToString(
                buildActivationScript().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        String cmd = "echo '" + b64 + "' | base64 -d > " + HOT_SCRIPT
                + " && chmod 700 " + HOT_SCRIPT
                + " && setsid sh " + HOT_SCRIPT + " </dev/null >/dev/null 2>&1 &";
        return RootBridge.runRootOnce(cmd, 12000);
    }

    /** 通过 root 读取热启动日志尾部；失败返回空串。保持旧行为。 */
    static String logTail() {
        RootBridge.CmdResult r = RootBridge.runRoot("tail -n 60 " + HOT_LOG + " 2>/dev/null", 12000);
        return r.ok() ? r.out : "";
    }

    // ---------------------------------------------------------------------
    // inspect script
    // ---------------------------------------------------------------------

    private static String buildInspectScript() {
        StringBuilder b = new StringBuilder();
        b.append("echo HOT_UID=$(id -u)\n");
        b.append("BOOT=$(cat /proc/sys/kernel/random/boot_id 2>/dev/null)\n");
        b.append("echo \"HOT_BOOT=$BOOT\"\n");
        b.append("if [ -f /data/adb/modules/zygisksu/module.prop ]; then echo HOT_ZYI=1; else echo HOT_ZYI=0; fi\n");
        b.append("if [ -f /data/adb/modules/zygisksu/disable ]; then echo HOT_ZYD=1; else echo HOT_ZYD=0; fi\n");
        b.append("ZYP=0; if pidof zygisk-ptrace64 >/dev/null 2>&1 || pidof zygisk-ptrace32 >/dev/null 2>&1; then ZYP=1; fi\n");
        b.append("ZYK=0; if pidof zygiskd64 >/dev/null 2>&1 || pidof zygiskd32 >/dev/null 2>&1; then ZYK=1; fi\n");
        b.append("echo \"HOT_ZYP=$ZYP\"\n");
        b.append("echo \"HOT_ZYK=$ZYK\"\n");
        b.append("if [ -f /data/adb/modules/zygisk_vector/module.prop ]; then echo HOT_VI=1; else echo HOT_VI=0; fi\n");
        b.append("if [ -f /data/adb/modules/zygisk_vector/disable ]; then echo HOT_VD=1; else echo HOT_VD=0; fi\n");
        b.append("VP=$(pidof vectord 2>/dev/null | awk '{print $1}')\n");
        b.append("if [ -n \"$VP\" ]; then echo HOT_VR=1; else echo HOT_VR=0; fi\n");
        b.append("VNS=0; if [ -n \"$VP\" ]; then\n");
        b.append("  A=$(stat -c %i /proc/$VP/ns/mnt 2>/dev/null)\n");
        b.append("  B=$(stat -c %i /proc/1/ns/mnt 2>/dev/null)\n");
        b.append("  if [ -n \"$A\" ] && [ -n \"$B\" ] && [ \"$A\" = \"$B\" ]; then VNS=1; fi\n");
        b.append("fi\n");
        b.append("echo \"HOT_VNS=$VNS\"\n");
        appendVectorLoggedHelper(b);
        b.append("if vector_logged; then echo HOT_VINJ=1; else echo HOT_VINJ=0; fi\n");
        b.append("ZP=$(pidof zygote64 2>/dev/null | awk '{print $1}')\n");
        b.append("[ -n \"$ZP\" ] || ZP=$(pidof zygote 2>/dev/null | awk '{print $1}')\n");
        b.append("echo \"HOT_ZPID=$ZP\"\n");
        b.append("if [ -n \"$ZP\" ] && grep -qi zygisk /proc/$ZP/maps 2>/dev/null; then echo HOT_ZINJ=1; else echo HOT_ZINJ=0; fi\n");
        b.append("if [ -n \"$BOOT\" ] && [ -f \"/data/local/tmp/dsh_hotstart/zygote_restart.$BOOT\" ]; then echo HOT_RESTARTED=1; else echo HOT_RESTARTED=0; fi\n");
        b.append("if [ -f /data/adb/modules/KernelSU-Tuner/module.prop ]; then echo HOT_TI=1; else echo HOT_TI=0; fi\n");
        b.append("if [ -f /data/adb/modules/KernelSU-Tuner/disable ]; then echo HOT_TD=1; else echo HOT_TD=0; fi\n");
        b.append("TP=0; for f in autopilot guard appwatch watchdog shield; do\n");
        b.append("  P=$(cat /data/adb/ksu_tuner/$f.pid 2>/dev/null)\n");
        b.append("  if [ -n \"$P\" ] && kill -0 \"$P\" 2>/dev/null; then TP=1; fi\n");
        b.append("done\n");
        b.append("echo \"HOT_TPID=$TP\"\n");
        b.append("if [ -n \"$BOOT\" ] && [ -f \"/data/adb/ksu_tuner/.applied.$BOOT\" ]; then echo HOT_TAPP=1; else echo HOT_TAPP=0; fi\n");
        b.append("if [ -f /data/adb/modules/FreePPS/module.prop ]; then echo HOT_FI=1; else echo HOT_FI=0; fi\n");
        b.append("if [ -f /data/adb/modules/FreePPS/disable ]; then echo HOT_FD=1; else echo HOT_FD=0; fi\n");
        b.append("if pidof FreePPS >/dev/null 2>&1; then echo HOT_FPID=1; else echo HOT_FPID=0; fi\n");
        b.append("LK=0\n");
        b.append("if [ -d /data/local/tmp/dsh_hotstart/lock ]; then\n");
        b.append("  LP=$(cat /data/local/tmp/dsh_hotstart/lock/pid 2>/dev/null)\n");
        b.append("  if [ -n \"$LP\" ] && kill -0 \"$LP\" 2>/dev/null && tr '\\0' ' ' < /proc/$LP/cmdline 2>/dev/null | grep -q dsh_hotstart; then LK=1; fi\n");
        b.append("fi\n");
        b.append("echo \"HOT_LOCK=$LK\"\n");
        b.append("if [ -f /data/local/tmp/dsh_hotstart/state.txt ]; then\n");
        b.append("  echo HOT_STATE_BEGIN\n");
        b.append("  cat /data/local/tmp/dsh_hotstart/state.txt 2>/dev/null\n");
        b.append("  echo HOT_STATE_END\n");
        b.append("fi\n");
        b.append("exit 0\n");
        return b.toString();
    }

    private static String valueOrEmpty(String s) {
        return s == null ? "" : s;
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * A verbose log line alone can be stale after system_server restarts.
     * Require the file containing the injection line to be at least as new as
     * the current system_server start time. If the kernel does not expose
     * btime/starttime, fall back to the grep-only check.
     */
    private static void appendVectorLoggedHelper(StringBuilder b) {
        b.append("vector_logged() {\n");
        b.append("  SS=$(pidof system_server 2>/dev/null | awk '{print $1}')\n");
        b.append("  [ -n \"$SS\" ] || return 1\n");
        b.append("  ST=$(awk '{print $22}' \"/proc/$SS/stat\" 2>/dev/null)\n");
        b.append("  BT=$(awk '/^btime /{print $2}' /proc/stat 2>/dev/null)\n");
        b.append("  for f in /data/adb/lspd/log/verbose_*.log; do\n");
        b.append("    [ -f \"$f\" ] || continue\n");
        b.append("    grep -q 'Injected Vector framework into system_server' \"$f\" 2>/dev/null || continue\n");
        b.append("    if [ -n \"$ST\" ] && [ -n \"$BT\" ]; then\n");
        b.append("      M=$(stat -c %Y \"$f\" 2>/dev/null)\n");
        b.append("      if [ -n \"$M\" ] && [ \"$M\" -ge \"$((BT + ST/100))\" ]; then return 0; fi\n");
        b.append("    else\n");
        b.append("      return 0\n");
        b.append("    fi\n");
        b.append("  done\n");
        b.append("  return 1\n");
        b.append("}\n");
    }

    // ---------------------------------------------------------------------
    // ordered activation script
    // ---------------------------------------------------------------------

    private static String buildActivationScript() {
        StringBuilder b = new StringBuilder();
        b.append("#!/system/bin/sh\n");
        b.append("# Ordered hot-start runner. Only whitelisted IDs are referenced:\n");
        b.append("# zygisksu -> single zygote restart -> zygisk_vector -> KernelSU-Tuner -> FreePPS.\n");
        b.append("BASE=/data/local/tmp/dsh_hotstart\n");
        b.append("LOG=/data/local/tmp/dsh_hotstart.log\n");
        b.append("STATE=$BASE/state.txt\n");
        b.append("LOCK=$BASE/lock\n");
        b.append("ZY=/data/adb/modules/zygisksu\n");
        b.append("VE=/data/adb/modules/zygisk_vector\n");
        b.append("TU=/data/adb/modules/KernelSU-Tuner\n");
        b.append("FP=/data/adb/modules/FreePPS\n");
        b.append("mkdir -p \"$BASE\" 2>/dev/null\n");
        b.append("exec >> \"$LOG\" 2>&1\n");
        b.append("echo \"[hotstart] begin $(date)\"\n");
        // single runner
        b.append("if [ -d \"$LOCK\" ]; then\n");
        b.append("  LP=$(cat \"$LOCK/pid\" 2>/dev/null)\n");
        b.append("  if [ -n \"$LP\" ] && kill -0 \"$LP\" 2>/dev/null && tr '\\0' ' ' < \"/proc/$LP/cmdline\" 2>/dev/null | grep -q dsh_hotstart; then\n");
        b.append("    echo \"[hotstart] already running pid=$LP\"\n");
        b.append("    exit 0\n");
        b.append("  fi\n");
        b.append("  rm -rf \"$LOCK\"\n");
        b.append("fi\n");
        b.append("mkdir \"$LOCK\" 2>/dev/null || { echo '[hotstart] lock busy'; exit 0; }\n");
        b.append("echo $$ > \"$LOCK/pid\"\n");
        b.append("trap 'rm -rf \"$LOCK\"' EXIT\n");
        b.append("BOOT_ID=$(cat /proc/sys/kernel/random/boot_id 2>/dev/null)\n");
        b.append("[ -n \"$BOOT_ID\" ] || { echo '[hotstart] no boot_id'; exit 1; }\n");
        b.append("RESTART_MARK=\"$BASE/zygote_restart.$BOOT_ID\"\n");
        b.append("PLAN_STATUS=RUNNING\n");
        b.append("CURRENT_STEP=preflight\n");
        b.append("PLAN_MESSAGE=starting\n");
        b.append("S_ZY=PENDING\n");
        b.append("S_ZG=PENDING\n");
        b.append("S_VEC=PENDING\n");
        b.append("S_TU=PENDING\n");
        b.append("S_FP=PENDING\n");

        // state helpers
        b.append("state_write() {\n");
        b.append("  TMP=\"$STATE.tmp.$$\"\n");
        b.append("  {\n");
        b.append("    echo \"boot_id=$BOOT_ID\"\n");
        b.append("    echo \"plan_status=$PLAN_STATUS\"\n");
        b.append("    echo \"current_step=$CURRENT_STEP\"\n");
        b.append("    echo \"message=$PLAN_MESSAGE\"\n");
        b.append("    echo \"s_zygisksu=$S_ZY\"\n");
        b.append("    echo \"s_zygote=$S_ZG\"\n");
        b.append("    echo \"s_zygisk_vector=$S_VEC\"\n");
        b.append("    echo \"s_tuner=$S_TU\"\n");
        b.append("    echo \"s_freepps=$S_FP\"\n");
        b.append("    echo \"updated=$(date +%s)\"\n");
        b.append("  } > \"$TMP\" 2>/dev/null && mv -f \"$TMP\" \"$STATE\" 2>/dev/null\n");
        b.append("}\n");
        b.append("mark_fail() {\n");
        b.append("  case \"$CURRENT_STEP\" in\n");
        b.append("    zygisksu) S_ZY=FAILED ;;\n");
        b.append("    zygote) S_ZG=FAILED ;;\n");
        b.append("    zygisk_vector) S_VEC=FAILED ;;\n");
        b.append("    KernelSU-Tuner) S_TU=FAILED ;;\n");
        b.append("    FreePPS) S_FP=FAILED ;;\n");
        b.append("  esac\n");
        b.append("}\n");
        b.append("fail() {\n");
        b.append("  PLAN_STATUS=FAILED\n");
        b.append("  PLAN_MESSAGE=\"$1\"\n");
        b.append("  mark_fail\n");
        b.append("  state_write\n");
        b.append("  echo \"[hotstart] FAILED step=$CURRENT_STEP: $1\"\n");
        b.append("  exit 1\n");
        b.append("}\n");

        // helpers
        b.append("zy_running() {\n");
        b.append("  if pidof zygisk-ptrace64 >/dev/null 2>&1 || pidof zygisk-ptrace32 >/dev/null 2>&1; then\n");
        b.append("    if pidof zygiskd64 >/dev/null 2>&1 || pidof zygiskd32 >/dev/null 2>&1; then return 0; fi\n");
        b.append("  fi\n");
        b.append("  return 1\n");
        b.append("}\n");
        b.append("zygote_pid() {\n");
        b.append("  Z=$(pidof zygote64 2>/dev/null | awk '{print $1}')\n");
        b.append("  [ -n \"$Z\" ] || Z=$(pidof zygote 2>/dev/null | awk '{print $1}')\n");
        b.append("  echo \"$Z\"\n");
        b.append("}\n");
        b.append("zy_injected() {\n");
        b.append("  Z=$(zygote_pid)\n");
        b.append("  [ -n \"$Z\" ] && grep -qi zygisk \"/proc/$Z/maps\" 2>/dev/null\n");
        b.append("}\n");
        b.append("vector_ns_ok() {\n");
        b.append("  V=$(pidof vectord 2>/dev/null | awk '{print $1}')\n");
        b.append("  [ -n \"$V\" ] || return 1\n");
        b.append("  A=$(stat -c %i \"/proc/$V/ns/mnt\" 2>/dev/null)\n");
        b.append("  B=$(stat -c %i \"/proc/1/ns/mnt\" 2>/dev/null)\n");
        b.append("  [ -n \"$A\" ] && [ -n \"$B\" ] && [ \"$A\" = \"$B\" ]\n");
        b.append("}\n");
       appendVectorLoggedHelper(b);
        b.append("vector_logged_after() {\n");
        b.append("  [ -n \"$1\" ] || return 1\n");
        b.append("  for f in /data/adb/lspd/log/verbose_*.log; do\n");
        b.append("    [ -f \"$f\" ] || continue\n");
        b.append("    M=$(stat -c %Y \"$f\" 2>/dev/null)\n");
        b.append("    if [ -n \"$M\" ] && [ \"$M\" -ge \"$1\" ] && grep -q 'Injected Vector framework into system_server' \"$f\" 2>/dev/null; then return 0; fi\n");
        b.append("  done\n");
        b.append("  return 1\n");
        b.append("}\n");
        b.append("tuner_pid_ok() {\n");
        b.append("  for f in autopilot guard appwatch watchdog shield; do\n");
        b.append("    P=$(cat \"/data/adb/ksu_tuner/$f.pid\" 2>/dev/null)\n");
        b.append("    if [ -n \"$P\" ] && kill -0 \"$P\" 2>/dev/null; then return 0; fi\n");
        b.append("  done\n");
        b.append("  return 1\n");
        b.append("}\n");
        b.append("tuner_applied() { [ -n \"$BOOT_ID\" ] && [ -f \"/data/adb/ksu_tuner/.applied.$BOOT_ID\" ]; }\n");
        b.append("tuner_ready() { tuner_applied && tuner_pid_ok; }\n");
        b.append("freepps_running() { pidof FreePPS >/dev/null 2>&1; }\n");

        // preflight
        b.append("CURRENT_STEP=preflight\n");
        b.append("[ \"$(id -u)\" = 0 ] || fail 'not root'\n");
        b.append("[ -f \"$ZY/module.prop\" ] || fail 'zygisksu missing'\n");
        b.append("[ -f \"$ZY/disable\" ] && fail 'zygisksu disabled'\n");
        b.append("[ -f \"$ZY/late-load.sh\" ] || fail 'zygisksu late-load.sh missing'\n");
        b.append("[ -f \"$VE/module.prop\" ] || fail 'zygisk_vector missing'\n");
        b.append("[ -f \"$VE/disable\" ] && fail 'zygisk_vector disabled'\n");
        b.append("[ -f \"$VE/daemon.apk\" ] || fail 'Vector daemon.apk missing'\n");
        b.append("if [ ! -f \"$TU/module.prop\" ] || [ -f \"$TU/disable\" ]; then S_TU=SKIPPED; fi\n");
        b.append("if [ ! -f \"$FP/module.prop\" ] || [ -f \"$FP/disable\" ]; then S_FP=SKIPPED; fi\n");
        b.append("state_write\n");

        // STEP 1
        b.append("# STEP 1: zygisksu\n");
        b.append("CURRENT_STEP=zygisksu\n");
        b.append("if zy_running && zy_injected; then\n");
        b.append("  S_ZY=SKIPPED\n");
        b.append("  echo '[hotstart] zygisksu already running; zygote already injected'\n");
        b.append("else\n");
        b.append("  if ! zy_running; then\n");
        b.append("    echo '[hotstart] starting zygisksu late-load'\n");
        b.append("    setsid nohup sh \"$ZY/late-load.sh\" >> \"$LOG\" 2>&1 &\n");
        b.append("    i=0\n");
        b.append("    while [ $i -lt 80 ]; do\n");
        b.append("      zy_running && break\n");
        b.append("      i=$((i+1)); sleep 0.25\n");
        b.append("    done\n");
        b.append("    zy_running || fail 'zygisksu processes did not start'\n");
        b.append("  fi\n");
        b.append("  S_ZY=OK\n");
        b.append("fi\n");
        b.append("state_write\n");

        // STEP 2
        b.append("# STEP 2: at most one zygote hot restart per boot\n");
        b.append("CURRENT_STEP=zygote\n");
        b.append("if zy_injected; then\n");
        b.append("  S_ZG=SKIPPED\n");
        b.append("  echo '[hotstart] zygote already has zygisk'\n");
        b.append("else\n");
        b.append("  if [ -f \"$RESTART_MARK\" ]; then fail 'zygote restart already attempted this boot and injection is absent'; fi\n");
        b.append("  : > \"$RESTART_MARK\"\n");
        b.append("  OLD_ZP=$(zygote_pid)\n");
        b.append("  state_write\n");
        b.append("  echo '[hotstart] restarting zygote once (temp root kept)'\n");
        b.append("  setprop ctl.restart zygote\n");
        b.append("  i=0; OK=0\n");
        b.append("  while [ $i -lt 240 ]; do\n");
        b.append("    NZ=$(zygote_pid)\n");
        b.append("    if [ -n \"$NZ\" ] && [ \"$NZ\" != \"$OLD_ZP\" ] && grep -qi zygisk \"/proc/$NZ/maps\" 2>/dev/null; then OK=1; break; fi\n");
        b.append("    i=$((i+1)); sleep 0.25\n");
        b.append("  done\n");
        b.append("  [ \"$OK\" = 1 ] || fail 'zygote injection not confirmed after restart'\n");
        b.append("  S_ZG=OK\n");
        b.append("  i=0\n");
        b.append("  while [ $i -lt 120 ]; do\n");
        b.append("    [ -n \"$(pidof system_server 2>/dev/null)\" ] && break\n");
        b.append("    i=$((i+1)); sleep 0.25\n");
        b.append("  done\n");
        b.append("  [ -n \"$(pidof system_server 2>/dev/null)\" ] || fail 'system_server did not start after zygote restart'\n");
        b.append("fi\n");
        b.append("state_write\n");

        // STEP 3
        b.append("# STEP 3: zygisk_vector\n");
        b.append("CURRENT_STEP=zygisk_vector\n");
        b.append("if ! zy_injected; then fail 'zygote is not injected before Vector'; fi\n");
        b.append("if vector_ns_ok && vector_logged; then\n");
        b.append("  S_VEC=SKIPPED\n");
        b.append("  echo '[hotstart] vectord already in init namespace with bridge evidence'\n");
        b.append("else\n");
        b.append("  if pidof vectord >/dev/null 2>&1; then\n");
        b.append("    if ! vector_ns_ok; then\n");
        b.append("      echo '[hotstart] removing vectord from wrong mount namespace'\n");
        b.append("      for VP in $(pidof vectord 2>/dev/null); do\n");
        b.append("        CMD=$(tr '\\0' ' ' < \"/proc/$VP/cmdline\" 2>/dev/null)\n");
        b.append("        case \"$CMD\" in *VectorDaemon*|*daemon.apk*) kill -9 \"$VP\" 2>/dev/null ;; esac\n");
        b.append("      done\n");
        b.append("      i=0; while [ $i -lt 40 ] && pidof vectord >/dev/null 2>&1; do i=$((i+1)); sleep 0.25; done\n");
        b.append("    else\n");
        b.append("      i=0; OK=0\n");
        b.append("      while [ $i -lt 120 ]; do\n");
        b.append("        if vector_logged; then OK=1; break; fi\n");
        b.append("        i=$((i+1)); sleep 0.25\n");
        b.append("      done\n");
        b.append("      [ \"$OK\" = 1 ] || fail 'vectord exists but bridge was not confirmed'\n");
        b.append("      S_VEC=OK\n");
        b.append("    fi\n");
        b.append("  fi\n");
        b.append("  if [ \"$S_VEC\" != \"OK\" ]; then\n");
        b.append("    if pidof vectord >/dev/null 2>&1; then fail 'vectord still running in wrong namespace'; fi\n");
        b.append("    ZP=$(zygote_pid)\n");
        b.append("    [ -n \"$ZP\" ] || fail 'no zygote for vectord'\n");
        b.append("    BOOTCP=$(cat \"/proc/$ZP/environ\" 2>/dev/null | tr '\\0' '\\n' | grep '^BOOTCLASSPATH=' | head -n 1)\n");
        b.append("    DEX2OAT=$(cat \"/proc/$ZP/environ\" 2>/dev/null | tr '\\0' '\\n' | grep '^DEX2OATBOOTCLASSPATH=' | head -n 1)\n");
        b.append("    [ -n \"$BOOTCP\" ] || fail 'no BOOTCLASSPATH on new zygote'\n");
        b.append("    [ -n \"$DEX2OAT\" ] || fail 'no DEX2OATBOOTCLASSPATH on new zygote'\n");
        b.append("    rm -f /data/adb/lspd/monitor /data/adb/lspd/lock\n");
        b.append("    VSTART=$(date +%s)\n");
        b.append("    echo '[hotstart] starting vectord in init mount namespace'\n");
        b.append("    setsid nsenter -t 1 -m -- /system/bin/sh -c \"cd $VE; export $BOOTCP; export $DEX2OAT; exec /system/bin/app_process -Djava.class.path=$VE/daemon.apk -Xnoimage-dex2oat /system/bin --nice-name=vectord org.matrix.vector.daemon.VectorDaemon\" </dev/null >> \"$LOG\" 2>&1 &\n");
        b.append("    i=0; OK=0\n");
        b.append("    while [ $i -lt 360 ]; do\n");
        b.append("      if vector_ns_ok && vector_logged_after \"$VSTART\"; then OK=1; break; fi\n");
        b.append("      i=$((i+1)); sleep 0.25\n");
        b.append("    done\n");
        b.append("    [ \"$OK\" = 1 ] || fail 'vectord bridge not confirmed'\n");
        b.append("    S_VEC=OK\n");
        b.append("  fi\n");
        b.append("fi\n");
        b.append("state_write\n");

        // STEP 4
        b.append("# STEP 4: KernelSU-Tuner\n");
        b.append("CURRENT_STEP=KernelSU-Tuner\n");
        b.append("if [ ! -f \"$TU/module.prop\" ] || [ -f \"$TU/disable\" ]; then\n");
        b.append("  S_TU=SKIPPED\n");
        b.append("elif tuner_ready; then\n");
        b.append("  S_TU=SKIPPED\n");
        b.append("  echo '[hotstart] Tuner already applied and daemon alive'\n");
        b.append("else\n");
        b.append("  echo '[hotstart] starting KernelSU-Tuner service'\n");
        b.append("  sh \"$TU/service.sh\" >> \"$LOG\" 2>&1\n");
        b.append("  i=0; OK=0\n");
        b.append("  while [ $i -lt 160 ]; do\n");
        b.append("    if tuner_ready; then OK=1; break; fi\n");
        b.append("    i=$((i+1)); sleep 0.25\n");
        b.append("  done\n");
        b.append("  [ \"$OK\" = 1 ] || fail 'Tuner PID/.applied evidence not ready'\n");
        b.append("  S_TU=OK\n");
        b.append("fi\n");
        b.append("state_write\n");

        // STEP 5
        b.append("# STEP 5: FreePPS\n");
        b.append("CURRENT_STEP=FreePPS\n");
        b.append("if [ ! -f \"$FP/module.prop\" ] || [ -f \"$FP/disable\" ]; then\n");
        b.append("  S_FP=SKIPPED\n");
        b.append("elif freepps_running; then\n");
        b.append("  S_FP=SKIPPED\n");
        b.append("  echo '[hotstart] FreePPS already running'\n");
        b.append("else\n");
        b.append("  BC=$(getprop sys.boot_completed 2>/dev/null)\n");
        b.append("  i=0\n");
        b.append("  while [ \"$BC\" != \"1\" ] && [ $i -lt 240 ]; do\n");
        b.append("    i=$((i+1)); sleep 0.25; BC=$(getprop sys.boot_completed 2>/dev/null)\n");
        b.append("  done\n");
        b.append("  [ \"$BC\" = \"1\" ] || fail 'system is not boot completed'\n");
        b.append("  setsid nohup sh \"$FP/service.sh\" >> \"$LOG\" 2>&1 &\n");
        b.append("  i=0; OK=0\n");
        b.append("  while [ $i -lt 200 ]; do\n");
        b.append("    if freepps_running; then OK=1; break; fi\n");
        b.append("    i=$((i+1)); sleep 0.25\n");
        b.append("  done\n");
        b.append("  [ \"$OK\" = 1 ] || fail 'FreePPS process not running'\n");
        b.append("  S_FP=OK\n");
        b.append("fi\n");
        b.append("state_write\n");

        // finish
        b.append("CURRENT_STEP=done\n");
        b.append("PLAN_STATUS=DONE\n");
        b.append("PLAN_MESSAGE=all whitelisted modules ready\n");
        b.append("state_write\n");
        b.append("echo \"[hotstart] done $(date)\"\n");
        b.append("exit 0\n");
        return b.toString();
    }
}
