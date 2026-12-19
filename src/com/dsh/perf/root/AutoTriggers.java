package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 可选的本地触发任务：只在用户开启 Phoenix 前台服务时由它的工作线程检查。
 *
 * <p>不是内置的 CPU/GPU 调优器：它只执行用户从本地脚本库选定、且在配置时确认过的
 * “非高风险”脚本。这样不会偷偷写 sysfs，也不会为不同机型猜测节点。充电/断开与
 * 过温/冷却使用上升沿/下降沿，每个条件每轮只触发一次，失败限次重试。</p>
 */
final class AutoTriggers {
    static final String PREFS = "auto_triggers_v1";
    static final String K_CHARGE_ENABLED = "charge_enabled";
    static final String K_CHARGE_SCRIPT = "charge_script";
    static final String K_CHARGE_RESTORE = "charge_restore";
    static final String K_HEAT_ENABLED = "heat_enabled";
    static final String K_HEAT_THRESHOLD = "heat_threshold";
    static final String K_HEAT_SCRIPT = "heat_script";
    static final String K_COOL_SCRIPT = "cool_script";

    private static final String K_CHARGING_ACTIVE = "charging_active";
    private static final String K_HEAT_ACTIVE = "heat_active";
    private static final String K_CHARGE_ATTEMPTS = "charge_attempts";
    private static final String K_HEAT_ATTEMPTS = "heat_attempts";
    private static final String K_CHARGE_LAST = "charge_last_attempt";
    private static final String K_HEAT_LAST = "heat_last_attempt";
    private static final String K_LAST_RESULT = "last_result";
    private static final String K_LAST_TIME = "last_time";

    private static final int MAX_ATTEMPTS_PER_EPISODE = 3;
    private static final long RETRY_MIN_MS = 45000L;
    private static final Object LOCK = new Object();

    private AutoTriggers() {}

    // ---------------------------------------------------------------- 配置

    static boolean chargeEnabled(Context c) { return bool(c, K_CHARGE_ENABLED, false); }
    static boolean heatEnabled(Context c) { return bool(c, K_HEAT_ENABLED, false); }
    static String chargeScript(Context c) { return str(c, K_CHARGE_SCRIPT); }
    static String chargeRestoreScript(Context c) { return str(c, K_CHARGE_RESTORE); }
    static String heatScript(Context c) { return str(c, K_HEAT_SCRIPT); }
    static String coolScript(Context c) { return str(c, K_COOL_SCRIPT); }
    static int heatThreshold(Context c) {
        int v = 75;
        try { v = sp(c).getInt(K_HEAT_THRESHOLD, 75); } catch (Throwable ignored) {}
        return v < 40 ? 40 : (v > 100 ? 100 : v);
    }
    static boolean anyEnabled(Context c) {
        return chargeEnabled(c) || heatEnabled(c);
    }

    static void setChargeEnabled(Context c, boolean on) { putBool(c, K_CHARGE_ENABLED, on); }
    static void setHeatEnabled(Context c, boolean on) { putBool(c, K_HEAT_ENABLED, on); }
    static void setChargeScript(Context c, String id) { putStr(c, K_CHARGE_SCRIPT, id); }
    static void setChargeRestoreScript(Context c, String id) { putStr(c, K_CHARGE_RESTORE, id); }
    static void setHeatScript(Context c, String id) { putStr(c, K_HEAT_SCRIPT, id); }
    static void setCoolScript(Context c, String id) { putStr(c, K_COOL_SCRIPT, id); }
    static void setHeatThreshold(Context c, int value) {
        if (c == null) return;
        int v = value < 40 ? 40 : (value > 100 ? 100 : value);
        try { sp(c).edit().putInt(K_HEAT_THRESHOLD, v).apply(); } catch (Throwable ignored) {}
    }

    static void disableAll(Context c) {
        if (c == null) return;
        try {
            sp(c).edit().putBoolean(K_CHARGE_ENABLED, false)
                    .putBoolean(K_HEAT_ENABLED, false)
                    .putBoolean(K_CHARGING_ACTIVE, false)
                    .putBoolean(K_HEAT_ACTIVE, false)
                    .apply();
        } catch (Throwable ignored) {}
    }

    /** 修改配置后清掉上一轮条件的边沿状态，避免带着旧状态误触发。 */
    static void resetEpisodes(Context c) {
        if (c == null) return;
        try {
            sp(c).edit().putBoolean(K_CHARGING_ACTIVE, false)
                    .putBoolean(K_HEAT_ACTIVE, false)
                    .putInt(K_CHARGE_ATTEMPTS, 0)
                    .putInt(K_HEAT_ATTEMPTS, 0)
                    .putLong(K_CHARGE_LAST, 0L)
                    .putLong(K_HEAT_LAST, 0L)
                    .apply();
        } catch (Throwable ignored) {}
    }

    /** 高风险脚本不能用于自动触发（必须在配置时由用户明确逐次确认的命令）。 */
    static boolean scriptAllowed(ScriptLibrary.Script s) {
        return s != null && TriggerPolicy.allowed(s.name, s.riskNote, s.body);
    }

    /** 供 UI 显示最近一次触发结果；没有时返回空串。 */
    static String lastResult(Context c) {
        return str(c, K_LAST_RESULT);
    }

    static String describe(Context c) {
        StringBuilder b = new StringBuilder();
        b.append("充电触发：").append(chargeEnabled(c) ? "开" : "关");
        if (chargeEnabled(c)) {
            ScriptLibrary.Script s = ScriptLibrary.findById(c, chargeScript(c));
            b.append(" · 优化脚本=").append(s == null ? "未选择" : s.name)
                    .append(" · 恢复脚本=").append(scriptName(c, chargeRestoreScript(c)));
        }
        b.append('\n').append("过温触发：").append(heatEnabled(c) ? "开" : "关")
                .append(" · 阈值=").append(heatThreshold(c)).append("°C");
        if (heatEnabled(c)) {
            b.append(" · 降频脚本=").append(scriptName(c, heatScript(c)))
                    .append(" · 冷却脚本=").append(scriptName(c, coolScript(c)));
        }
        b.append("\n仅在 Phoenix 前台守护运行时检查；关闭 Phoenix 后不会触发。");
        return b.toString();
    }

    private static String scriptName(Context c, String id) {
        ScriptLibrary.Script s = ScriptLibrary.findById(c, id);
        return s == null ? "未设置" : s.name;
    }

    // ---------------------------------------------------------------- 触发

    /**
     * 由 PhoenixService 在每轮通道探测后调用。plan 为 null 时不做任何动作。
     * 可能需要 Root 的脚本只在 plan.anyRootUsable 时尝试；不会为触发任务重新探测或发起授权。
     */
    static void onTick(Context context, ChannelSupervisor.Plan plan) {
        if (context == null || plan == null || !anyEnabled(context)) return;
        synchronized (LOCK) {
            Context app = context.getApplicationContext() == null
                    ? context : context.getApplicationContext();
            SharedPreferences sp = sp(app);
            BatteryReader.State battery = null;
            float soc = -1f;
            try { battery = BatteryReader.read(app); } catch (Throwable ignored) {}
            try {
                ThermalReader.Snapshot t = ThermalReader.parse(ThermalReader.readDirect(), null);
                if (t.available) soc = t.socC;
            } catch (Throwable ignored) {}
            float temp = soc >= 0f ? soc
                    : (battery != null && battery.tempC >= 0f ? battery.tempC : -1f);
            boolean chargingNow = battery != null
                    && (battery.status == android.os.BatteryManager.BATTERY_STATUS_CHARGING
                    || battery.status == android.os.BatteryManager.BATTERY_STATUS_FULL);
            long now = System.currentTimeMillis();

            // 充电：上升沿优化；断开时运行恢复脚本（若设置）。
            boolean chargeOn = chargeEnabled(app);
            boolean chargeActive = sp.getBoolean(K_CHARGING_ACTIVE, false);
            int chargeAttempts = sp.getInt(K_CHARGE_ATTEMPTS, 0);
            long chargeLast = sp.getLong(K_CHARGE_LAST, 0L);
            if (chargeOn) {
                if (chargingNow && !chargeActive) {
                    ScriptLibrary.Script s = ScriptLibrary.findById(app, chargeScript(app));
                    if (s != null && scriptAllowed(s)) {
                        if (canRun(plan, s) && now - chargeLast >= RETRY_MIN_MS
                                && chargeAttempts < MAX_ATTEMPTS_PER_EPISODE) {
                            boolean ok = run(app, s);
                            sp.edit().putLong(K_CHARGE_LAST, now).apply();
                            if (ok) {
                                sp.edit().putBoolean(K_CHARGING_ACTIVE, true)
                                        .putInt(K_CHARGE_ATTEMPTS, 0).apply();
                                record(app, "充电触发优化脚本：" + s.name + " → 成功");
                            } else {
                                sp.edit().putInt(K_CHARGE_ATTEMPTS, chargeAttempts + 1).apply();
                                record(app, "充电触发优化脚本：" + s.name + " → 失败（"
                                        + (chargeAttempts + 1) + "/" + MAX_ATTEMPTS_PER_EPISODE + "）");
                            }
                        }
                    } else {
                        if (s != null) record(app, "充电优化脚本被跳过：包含高风险命令或为空");
                    }
                } else if (!chargingNow && chargeActive) {
                    ScriptLibrary.Script restore = ScriptLibrary.findById(app, chargeRestoreScript(app));
                    if (restore != null && scriptAllowed(restore) && canRun(plan, restore)
                            && now - chargeLast >= RETRY_MIN_MS) {
                        boolean ok = run(app, restore);
                        sp.edit().putLong(K_CHARGE_LAST, now).apply();
                        if (ok) {
                            sp.edit().putBoolean(K_CHARGING_ACTIVE, false)
                                    .putInt(K_CHARGE_ATTEMPTS, 0).apply();
                            record(app, "断开充电恢复脚本：" + restore.name + " → 成功");
                        } else {
                            record(app, "断开充电恢复脚本：" + restore.name + " → 失败，下次重试");
                        }
                    } else {
                        sp.edit().putBoolean(K_CHARGING_ACTIVE, false)
                                .putInt(K_CHARGE_ATTEMPTS, 0).apply();
                        if (restore != null && !scriptAllowed(restore)) {
                            record(app, "充电恢复脚本被跳过：包含高风险命令");
                        }
                    }
                }
            }

            // 过温：上升沿降频脚本；回落到阈值-3°C 以下执行冷却脚本（若设置）。
            boolean heatOn = heatEnabled(app);
            boolean heatActive = sp.getBoolean(K_HEAT_ACTIVE, false);
            int threshold = heatThreshold(app);
            int heatAttempts = sp.getInt(K_HEAT_ATTEMPTS, 0);
            long heatLast = sp.getLong(K_HEAT_LAST, 0L);
            if (heatOn && temp >= 0f) {
                if (temp >= threshold && !heatActive) {
                    ScriptLibrary.Script s = ScriptLibrary.findById(app, heatScript(app));
                    if (s != null && scriptAllowed(s)) {
                        if (canRun(plan, s) && now - heatLast >= RETRY_MIN_MS
                                && heatAttempts < MAX_ATTEMPTS_PER_EPISODE) {
                            boolean ok = run(app, s);
                            sp.edit().putLong(K_HEAT_LAST, now).apply();
                            if (ok) {
                                sp.edit().putBoolean(K_HEAT_ACTIVE, true)
                                        .putInt(K_HEAT_ATTEMPTS, 0).apply();
                                record(app, "过温触发降频脚本：" + s.name + " → 成功（"
                                        + String.format(java.util.Locale.US, "%.1f", temp) + "°C）");
                            } else {
                                sp.edit().putInt(K_HEAT_ATTEMPTS, heatAttempts + 1).apply();
                                record(app, "过温触发降频脚本：" + s.name + " → 失败（"
                                        + (heatAttempts + 1) + "/" + MAX_ATTEMPTS_PER_EPISODE + "）");
                            }
                        }
                    } else if (s != null) {
                        record(app, "过温降频脚本被跳过：包含高风险命令或为空");
                    }
                } else if (heatActive && temp <= threshold - 3f) {
                    ScriptLibrary.Script cool = ScriptLibrary.findById(app, coolScript(app));
                    if (cool != null && scriptAllowed(cool) && canRun(plan, cool)
                            && now - heatLast >= RETRY_MIN_MS) {
                        boolean ok = run(app, cool);
                        sp.edit().putLong(K_HEAT_LAST, now).apply();
                        if (ok) {
                            sp.edit().putBoolean(K_HEAT_ACTIVE, false)
                                    .putInt(K_HEAT_ATTEMPTS, 0).apply();
                            record(app, "冷却后恢复脚本：" + cool.name + " → 成功");
                        } else {
                            record(app, "冷却后恢复脚本：" + cool.name + " → 失败，下次重试");
                        }
                    } else {
                        sp.edit().putBoolean(K_HEAT_ACTIVE, false)
                                .putInt(K_HEAT_ATTEMPTS, 0).apply();
                        if (cool != null && !scriptAllowed(cool)) {
                            record(app, "冷却恢复脚本被跳过：包含高风险命令");
                        }
                    }
                }
            }
        }
    }

    private static boolean canRun(ChannelSupervisor.Plan plan, ScriptLibrary.Script s) {
        if (s == null) return false;
        if (s.mode == 0) {
            return plan.status(ChannelSupervisor.Channel.SHIZUKU_SHELL)
                    == ChannelSupervisor.ProbeStatus.AVAILABLE;
        }
        return plan.anyRootUsable;
    }

    private static boolean run(Context app, ScriptLibrary.Script s) {
        try {
            RootBridge.CmdResult r;
            if (s.mode == 0) {
                r = ShizukuBridge.runShellScriptResult(s.body, 30000);
            } else {
                r = RootBridge.runRoot(s.body, 30000);
            }
            return r != null && !r.timedOut && r.code == 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void record(Context app, String text) {
        try {
            sp(app).edit().putString(K_LAST_RESULT, text)
                    .putLong(K_LAST_TIME, System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {}
        try { SecurityLog.add(app, "auto-trigger", text); } catch (Throwable ignored) {}
    }

    // ---------------------------------------------------------------- prefs helpers

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
    private static boolean bool(Context c, String k, boolean fallback) {
        try { return sp(c).getBoolean(k, fallback); } catch (Throwable ignored) { return fallback; }
    }
    private static String str(Context c, String k) {
        try { return sp(c).getString(k, ""); } catch (Throwable ignored) { return ""; }
    }
    private static void putBool(Context c, String k, boolean v) {
        if (c == null) return;
        try { sp(c).edit().putBoolean(k, v).apply(); } catch (Throwable ignored) {}
    }
    private static void putStr(Context c, String k, String v) {
        if (c == null) return;
        try { sp(c).edit().putString(k, v == null ? "" : v).apply(); } catch (Throwable ignored) {}
    }
}
