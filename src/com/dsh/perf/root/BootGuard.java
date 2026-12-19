package com.dsh.perf.root;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Boot Guard：本应用自己的“待定启动 → 稳定标记”记录器。
 *
 * <p>它只在系统已成功开机并投递 BOOT_COMPLETED 之后工作：先把本次启动记为待定，
 * 再用 AlarmManager 安排约 2.5 分钟后的显式广播；稳定广播到达且 boot_id 仍匹配时，
 * 才算本次启动成功并清零连续失败。下一次启动若发现上一条仍待定且 boot_id 不同，
 * 计一次失败；连续失败达到阈值（默认 3）只给出“建议安全模式”状态。</p>
 *
 * <p>默认只记录/建议，不会自动重启、卸载应用、修改挂载或执行提权；不要求新权限，也不依赖
 * Android 12+ 的新 API。只有用户在本应用显式开启“自动禁用最近安装模块”后，才可能在本类
 * 判定达到阈值、存在最近安装记录且 Root 通道可用时，写入单个模块的 disable 标记（可撤销、有审计、
 * 受核心模块保护）；无 Root 时只记录并提示。真实 bootloop 中本类可能永远没有机会运行，
 * 因此它不能阻止早期 bootloop，只能在下一次能成功开机时读取并记录失败。</p>
 */
final class BootGuard {
    static final String ACTION_BOOT_STABLE = "com.dsh.perf.root.action.BOOT_STABLE";
    /** 开机后 2.5 分钟再标记稳定；使用非精确闹钟，系统省电可能延迟。 */
    static final long STABLE_DELAY_MS = 150_000L;
    static final int DEFAULT_FAILURE_THRESHOLD = BootGuardCore.DEFAULT_FAILURE_THRESHOLD;

    private static final String PREFS = "boot_guard_v1";
    private static final String KEY_STATE = "state";
    private static final String KEY_THRESHOLD = "failure_threshold";
    private static final String KEY_AUTO_DISABLE = "auto_disable_recent";
    private static final String KEY_SAFETY_DISABLED_ID = "safety_disabled_id";
    private static final String KEY_SAFETY_DISABLED_AT = "safety_disabled_at";
    private static final int REQUEST_STABLE = 4011;
    private static final Object LOCK = new Object();

    private BootGuard() {}

    /**
     * 处理 BOOT_COMPLETED：记录待定启动，并在本次启动仍待定时安排稳定广播。
     * 同一 boot_id 的重复广播不会重复计失败。
     */
    static BootGuardCore.Step onBootCompleted(Context context) {
        if (context == null) {
            return new BootGuardCore.Step(BootGuardCore.fresh(), false, false, false, false,
                    "缺少 Context");
        }
        Context app = app(context);
        synchronized (LOCK) {
            BootGuardCore.State old = loadState(app);
            long now = System.currentTimeMillis();
            BootGuardCore.Step step = BootGuardCore.beginBoot(old,
                    BootHistory.currentBootId(), now);
            if (step.state.pendingBootId.length() > 0) {
                // 同一启动的重复广播也重新安排；新启动则从现在开始计时。
                boolean armed = scheduleStabilityAlarm(app);
                if (!armed) {
                    step.state.lastResult = step.message
                            + "；稳定广播安排失败，下次启动可能被计为失败";
                }
            }
            // 连续失败达到阈值时：记录“建议禁用最近安装模块”；是否自动禁用由显式开关决定。
            BootGuardCore.State next = step.state;
            try {
                BootGuardCore.DisableAdvice advice = disableAdvice(app, next);
                if (advice.suggested && advice.moduleId.length() > 0) {
                    next = BootGuardCore.recordDisableSuggestion(next, advice.moduleId, now);
                    if (!advice.moduleId.equals(old.lastDisableSuggestedModule)) {
                        SecurityLog.add(app, "bootguard",
                                "disable-suggested " + advice.moduleId + " failures="
                                        + next.consecutiveFailures);
                    }
                    if (advice.autoAttemptAllowed) {
                        ModuleInstaller.Result r = ModuleInstaller.setDisabled(app,
                                advice.moduleId, true, true);
                        boolean ok = r != null && r.ok;
                        SecurityLog.add(app, "bootguard", "auto-disable " + advice.moduleId
                                + (ok ? (r.changed ? " ok" : " already-disabled") : " failed"));
                        if (ok && r.changed) {
                            recordSafetyDisabled(app, advice.moduleId, now);
                        }
                    }
                    if (next.lastResult.indexOf(advice.message) < 0) {
                        next.lastResult = next.lastResult + "；" + advice.message;
                    }
                }
            } catch (Throwable ignored) {
                // 建议/自动禁用失败不能影响启动记录本身；失败已由 setDisabled 返回，不谎报成功。
            }
            step = new BootGuardCore.Step(next, step.bootRecorded, step.failureCounted,
                    step.stable, step.duplicate, step.message);
            saveState(app, step.state);
            return step;
        }
    }

    /**
     * 处理稳定广播。只有当前 boot_id 与待定记录一致才算成功；否则忽略且不改状态。
     */
    static BootGuardCore.Step onStableBroadcast(Context context) {
        if (context == null) {
            return new BootGuardCore.Step(BootGuardCore.fresh(), false, false, false, false,
                    "缺少 Context");
        }
        Context app = app(context);
        synchronized (LOCK) {
            BootGuardCore.State old = loadState(app);
            BootGuardCore.Step step = BootGuardCore.markStable(old,
                    BootHistory.currentBootId(), System.currentTimeMillis());
            if (step.stable) saveState(app, step.state);
            return step;
        }
    }

    /** 安排一条显式广播（指向本应用 BootReceiver），不需要精确闹钟权限。 */
    static boolean scheduleStabilityAlarm(Context context) {
        if (context == null) return false;
        Context app = app(context);
        try {
            AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return false;
            Intent intent = new Intent(app, BootReceiver.class);
            intent.setAction(ACTION_BOOT_STABLE);
            PendingIntent pi = PendingIntent.getBroadcast(app, REQUEST_STABLE, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            long at = System.currentTimeMillis() + STABLE_DELAY_MS;
            try {
                // setAndAllowWhileIdle 在 API 23 已存在；Doze 下仍可能被延迟。
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } catch (Throwable e) {
                am.set(AlarmManager.RTC_WAKEUP, at, pi);
            }
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** 仅取消本应用自己的稳定广播；不清除待定记录。 */
    static void cancelStabilityAlarm(Context context) {
        if (context == null) return;
        Context app = app(context);
        try {
            AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent intent = new Intent(app, BootReceiver.class);
            intent.setAction(ACTION_BOOT_STABLE);
            PendingIntent pi = PendingIntent.getBroadcast(app, REQUEST_STABLE, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.cancel(pi);
        } catch (Throwable ignored) {}
    }

    /** 是否允许达到阈值后自动禁用最近安装模块；默认关闭，需用户显式开启。 */
    static boolean autoDisableEnabled(Context context) {
        try {
            return app(context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_AUTO_DISABLE, false);
        } catch (Throwable e) {
            return false;
        }
    }

    /** 只保存自动禁用开关；不会立即禁用任何模块。调用方应先让用户确认。 */
    static void setAutoDisableEnabled(Context context, boolean enabled) {
        if (context == null) return;
        try {
            Context app = app(context);
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_AUTO_DISABLE, enabled).apply();
            SecurityLog.add(app, "bootguard", "auto-disable-setting " + (enabled ? "on" : "off"));
        } catch (Throwable ignored) {}
    }

    /** 最近一次由自动禁用写入 disable 标记的模块 id；没有则为空。 */
    static String safetyDisabledModule(Context context) {
        try {
            return app(context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_SAFETY_DISABLED_ID, "");
        } catch (Throwable e) {
            return "";
        }
    }

    static long safetyDisabledAt(Context context) {
        try {
            return app(context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getLong(KEY_SAFETY_DISABLED_AT, 0L);
        } catch (Throwable e) {
            return 0L;
        }
    }

    /** 当前建议（仅建议，不会触发 root 或修改模块）。 */
    static BootGuardCore.DisableAdvice disableAdvice(Context context) {
        if (context == null) {
            return BootGuardCore.disableAdvice(BootGuardCore.fresh(), "", DEFAULT_FAILURE_THRESHOLD,
                    false, false);
        }
        Context app = app(context);
        try {
            return disableAdvice(app, loadState(app));
        } catch (Throwable e) {
            return BootGuardCore.disableAdvice(BootGuardCore.fresh(), "", DEFAULT_FAILURE_THRESHOLD,
                    false, false);
        }
    }

    /** 撤销最近一次自动禁用：只移除本应用写入的 disable 标记，不删除模块数据。 */
    static UndoResult undoAutoDisable(Context context, boolean confirmed) {
        if (context == null) return new UndoResult(false, "缺少 Context，未执行撤销。");
        if (!confirmed) return new UndoResult(false, "撤销必须由用户确认后调用；未执行任何操作。");
        Context app = app(context);
        String id = safetyDisabledModule(app);
        if (id.length() == 0) {
            return new UndoResult(false, "没有由本应用自动禁用产生的可撤销记录。");
        }
        ModuleInstaller.Result r;
        try {
            r = ModuleInstaller.setDisabled(app, id, false, true);
        } catch (Throwable e) {
            r = new ModuleInstaller.Result(false, "撤销异常：" + e.getClass().getSimpleName(), "");
        }
        boolean ok = r != null && r.ok;
        SecurityLog.add(app, "bootguard", "undo-auto-disable " + id
                + (ok ? (r.changed ? " ok" : " marker-already-absent") : " failed"));
        if (!ok) {
            return new UndoResult(false, "撤销未成功：" + (r == null ? "没有返回结果" : r.message)
                    + "；记录保留，可在检查后重试。");
        }
        try {
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .remove(KEY_SAFETY_DISABLED_ID).remove(KEY_SAFETY_DISABLED_AT).commit();
        } catch (Throwable ignored) {}
        return new UndoResult(true, "已移除模块 " + id + " 的 disable 标记并回读确认；"
                + "未删除模块文件。重启后生效/是否完全生效需再核对。");
    }

    static final class UndoResult {
        final boolean ok;
        final String message;

        UndoResult(boolean ok, String message) {
            this.ok = ok;
            this.message = message == null ? "" : message;
        }
    }

    private static void recordSafetyDisabled(Context context, String id, long now) {
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_SAFETY_DISABLED_ID, id)
                    .putLong(KEY_SAFETY_DISABLED_AT, now).commit();
        } catch (Throwable ignored) {}
    }

    private static BootGuardCore.DisableAdvice disableAdvice(Context app, BootGuardCore.State state) {
        String recent = "";
        try {
            ModuleRollback.Record rec = ModuleRollback.load(app);
            if (rec != null) recent = rec.id;
        } catch (Throwable ignored) {}
        boolean already = recent.length() > 0 && recent.equals(safetyDisabledModule(app));
        boolean auto = autoDisableEnabled(app) && !already;
        boolean root = auto && BootGuardCore.safeModeSuggested(state, threshold(app)) && rootUsable();
        return BootGuardCore.disableAdvice(state, recent, threshold(app), auto, root);
    }

    private static boolean rootUsable() {
        try {
            RootBridge.CmdResult r = RootBridge.runRoot("id", 8000);
            return r != null && !r.timedOut && r.code == 0 && r.out != null
                    && r.out.contains("uid=0");
        } catch (Throwable e) {
            return false;
        }
    }

    static int consecutiveFailures(Context context) {
        try {
            return BootGuardCore.recentFailureCount(loadState(app(context)));
        } catch (Throwable e) {
            return 0;
        }
    }

    static boolean isSafeModeSuggested(Context context) {
        try {
            Context app = app(context);
            return BootGuardCore.safeModeSuggested(loadState(app), threshold(app));
        } catch (Throwable e) {
            return false;
        }
    }

    /** 连续失败阈值，默认 3，范围 1..10；作为建议安全模式的判定依据。 */
    static int threshold(Context context) {
        try {
            int n = app(context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getInt(KEY_THRESHOLD, DEFAULT_FAILURE_THRESHOLD);
            return BootGuardCore.clampThreshold(n);
        } catch (Throwable e) {
            return DEFAULT_FAILURE_THRESHOLD;
        }
    }

    /** 仅保存阈值偏好，不改变当前失败计数或任何系统状态。 */
    static void setThreshold(Context context, int threshold) {
        if (context == null) return;
        try {
            app(context).getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putInt(KEY_THRESHOLD, BootGuardCore.clampThreshold(threshold)).apply();
        } catch (Throwable ignored) {}
    }

    /** 最近记录（最多 20 条）的只读副本。 */
    static List<BootGuardCore.Record> recentRecords(Context context) {
        try {
            return BootGuardCore.recentRecords(loadState(app(context)));
        } catch (Throwable e) {
            return BootGuardCore.recentRecords(BootGuardCore.fresh());
        }
    }

    /** 给未来 UI 的“最近记录”文本，最近一条在最上面。 */
    static String recentRecordsText(Context context) {
        List<BootGuardCore.Record> recs = recentRecords(context);
        if (recs.isEmpty()) return "（暂无启动记录）";
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US);
        StringBuilder b = new StringBuilder();
        for (int i = recs.size() - 1; i >= 0; i--) {
            BootGuardCore.Record r = recs.get(i);
            b.append("· ").append(fmt.format(new Date(r.at)))
                    .append("  待定前是否已待定=").append(r.previousPending ? "是" : "否")
                    .append("  计失败=").append(r.countedFailure ? "是" : "否")
                    .append("  累计=").append(r.failuresAfter)
                    .append("  结果=").append(resultLabel(r.result))
                    .append('\n');
        }
        return b.toString().trim();
    }

    /** 给未来 UI 的摘要。 */
    static String statusText(Context context) {
        try {
            Context app = app(context);
            BootGuardCore.State s = loadState(app);
            int n = threshold(app);
            StringBuilder b = new StringBuilder();
            b.append("连续失败：").append(s.consecutiveFailures)
                    .append(" / 阈值 ").append(n).append('\n');
            b.append("建议安全模式：")
                    .append(BootGuardCore.safeModeSuggested(s, n) ? "是（仅建议，不自动执行）" : "否")
                    .append('\n');
            if (s.pendingBootId.length() > 0) {
                b.append("当前待定启动：").append(shortId(s.pendingBootId))
                        .append("（").append(fmt(s.pendingAt)).append("）\n");
            } else {
                b.append("当前待定启动：无\n");
            }
            b.append("最近稳定启动：").append(s.lastStableBootId.length() > 0
                    ? shortId(s.lastStableBootId) + "（" + fmt(s.lastStableAt) + "）" : "无")
                    .append('\n');
            if (s.lastDisableSuggestedModule.length() > 0) {
                b.append("最近建议禁用模块：").append(s.lastDisableSuggestedModule)
                        .append("（").append(fmt(s.lastDisableSuggestedAt)).append("）\n");
            }
            String safetyDisabled = safetyDisabledModule(app);
            if (safetyDisabled.length() > 0) {
                b.append("自动禁用记录：").append(safetyDisabled)
                        .append("（").append(fmt(safetyDisabledAt(app))).append("；可撤销）\n");
            }
            b.append("最近结果：").append(s.lastResult.length() > 0 ? s.lastResult : "无");
            b.append("\n说明：只能记录成功开机后的启动；真正卡在开机早期的 bootloop 不会产生记录。");
            return b.toString();
        } catch (Throwable e) {
            return "Boot Guard 状态不可用";
        }
    }

    private static String resultLabel(String result) {
        if ("stable".equals(result)) return "稳定";
        if ("pending".equals(result)) return "待定";
        return result == null || result.length() == 0 ? "未知" : result;
    }

    private static String shortId(String id) {
        if (id == null) return "";
        return id.length() > 8 ? id.substring(0, 8) + "…" : id;
    }

    private static String fmt(long t) {
        if (t <= 0L) return "时间未知";
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(t));
    }

    private static Context app(Context context) {
        try {
            Context c = context.getApplicationContext();
            return c == null ? context : c;
        } catch (Throwable e) {
            return context;
        }
    }

    private static BootGuardCore.State loadState(Context context) {
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String raw = sp.getString(KEY_STATE, "");
            if (raw == null || raw.trim().length() == 0) return BootGuardCore.fresh();
            JSONObject o = new JSONObject(raw);
            BootGuardCore.State s = BootGuardCore.fresh();
            s.pendingBootId = o.optString("pendingBootId", "");
            s.pendingAt = o.optLong("pendingAt", 0L);
            s.pendingPreviousPending = o.optBoolean("pendingPreviousPending", false);
            s.consecutiveFailures = o.optInt("consecutiveFailures", 0);
            s.lastStableBootId = o.optString("lastStableBootId", "");
            s.lastStableAt = o.optLong("lastStableAt", 0L);
            s.lastBootId = o.optString("lastBootId", "");
            s.lastBootAt = o.optLong("lastBootAt", 0L);
            s.lastResult = o.optString("lastResult", "");
            s.lastDisableSuggestedModule = o.optString("lastDisableSuggestedModule", "");
            s.lastDisableSuggestedAt = o.optLong("lastDisableSuggestedAt", 0L);
            JSONArray arr = o.optJSONArray("records");
            if (arr != null) {
                int start = Math.max(0, arr.length() - BootGuardCore.MAX_RECORDS);
                for (int i = start; i < arr.length(); i++) {
                    JSONObject r = arr.optJSONObject(i);
                    if (r == null) continue;
                    s.records.add(new BootGuardCore.Record(
                            r.optString("bootId", ""),
                            r.optLong("at", 0L),
                            r.optBoolean("previousPending", false),
                            r.optBoolean("countedFailure", false),
                            r.optInt("failuresAfter", 0),
                            r.optString("result", "")));
                }
            }
            return s;
        } catch (Throwable e) {
            return BootGuardCore.fresh();
        }
    }

    private static void saveState(Context context, BootGuardCore.State s) {
        if (context == null || s == null) return;
        try {
            JSONObject o = new JSONObject();
            o.put("pendingBootId", s.pendingBootId);
            o.put("pendingAt", s.pendingAt);
            o.put("pendingPreviousPending", s.pendingPreviousPending);
            o.put("consecutiveFailures", s.consecutiveFailures);
            o.put("lastStableBootId", s.lastStableBootId);
            o.put("lastStableAt", s.lastStableAt);
            o.put("lastBootId", s.lastBootId);
            o.put("lastBootAt", s.lastBootAt);
            o.put("lastResult", s.lastResult);
            o.put("lastDisableSuggestedModule", s.lastDisableSuggestedModule);
            o.put("lastDisableSuggestedAt", s.lastDisableSuggestedAt);
            JSONArray arr = new JSONArray();
            for (BootGuardCore.Record r : s.records) {
                if (r == null) continue;
                JSONObject ro = new JSONObject();
                ro.put("bootId", r.bootId);
                ro.put("at", r.at);
                ro.put("previousPending", r.previousPending);
                ro.put("countedFailure", r.countedFailure);
                ro.put("failuresAfter", r.failuresAfter);
                ro.put("result", r.result);
                arr.put(ro);
            }
            o.put("records", arr);
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_STATE, o.toString()).commit();
        } catch (Throwable ignored) {}
    }
}
