package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;

/** 执行前快照与失败后的有限恢复；不承诺回滚内核 exploit 本身。 */
final class EngineGuard {
    private static final String PREFS = "engine_guard";
    private static final String KEY_ENFORCE = "enforce";
    private static final String KEY_BOOT = "boot_id";
    private static final String KEY_TIME = "time";

    private EngineGuard() {}

    static boolean capture(Context context) {
        try {
            if (context == null) return false;
            String boot = readCmdline("/proc/sys/kernel/random/boot_id");
            String sel = "";
            try {
                ShizukuBridge.init(context);
                RootBridge.CmdResult r = ShizukuBridge.runShellScriptResult("getenforce 2>/dev/null", 5000);
                if (r != null) sel = r.out.trim();
            } catch (Throwable ignored) {}
            if (sel.length() == 0) {
                try { sel = DeviceInfo.collect(context).selinux; } catch (Throwable ignored) {}
            }
            int enforce = -1;
            String l = sel == null ? "" : sel.toLowerCase(java.util.Locale.ROOT);
            if (l.indexOf("enforc") >= 0 || sel.contains("强制")) enforce = 1;
            else if (l.indexOf("permiss") >= 0 || sel.contains("宽容")) enforce = 0;
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            sp.edit().putInt(KEY_ENFORCE, enforce).putString(KEY_BOOT, boot)
                    .putLong(KEY_TIME, System.currentTimeMillis()).apply();
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    static void forceEnforcing(Context context) {
        try {
            if (context == null) return;
            ShizukuBridge.init(context);
            RootBridge.CmdResult r = ShizukuBridge.runRootScriptResult("setenforce 1 2>/dev/null", 5000);
            if (r == null) RootBridge.runRoot("setenforce 1 2>/dev/null", 5000);
        } catch (Throwable ignored) {}
    }

    /**
     * 只把 SELinux 恢复到“强制”状态；绝不执行 setenforce 0 放宽。
     * 策略 patch（ksud sepolicy patch）仍不在此类中执行，也不在本应用任何按钮中执行。
     */
    static void restore(Context context, boolean full) {
        try {
            if (context == null) return;
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            int enforce = sp.getInt(KEY_ENFORCE, -1);
            if (!full && enforce != 1) return; // 失败清理只恢复强制模式；不主动放宽 SELinux
            if (enforce != 1) return; // 快照是 Permissive 或未知时也不主动放宽
            String cmd = "setenforce 1 2>/dev/null";
            ShizukuBridge.init(context);
            RootBridge.CmdResult r = ShizukuBridge.runRootScriptResult(cmd, 5000);
            if (r == null) RootBridge.runRoot(cmd, 5000);
        } catch (Throwable ignored) {}
    }

    static String describe(Context context) {
        try {
            if (context == null) return "";
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            int enforce = sp.getInt(KEY_ENFORCE, -1);
            String sel = enforce == 1 ? "强制 (Enforcing)" : (enforce == 0 ? "宽容 (Permissive)" : "未知");
            long t = sp.getLong(KEY_TIME, 0L);
            return "SELinux 快照：" + sel + "\n"
                    + "启动 ID 快照：" + sp.getString(KEY_BOOT, "") + "\n"
                    + "快照时间：" + (t > 0 ? new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date(t)) : "无");
        } catch (Throwable e) { return ""; }
    }

    private static String readCmdline(String path) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[256];
            int n;
            while ((n = in.read(b)) > 0 && out.size() < 1024) out.write(b, 0, n);
            return new String(out.toByteArray(), "UTF-8").trim();
        } catch (Throwable e) {
            return "";
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }
}
