package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * v0.30 反检测自检：用已授权 Root 做只读检查，所有分数只代表本地模拟暴露面，
 * 不等同于任何银行/游戏/第三方检测器的真实结果。隐藏动作由 SessionSpoofManager
 * 单独执行（当前仅属性项可临时隐藏；su 路径/包名/挂载不会在本对话框内消失）。
 */
final class AntiDetect {
    private static final String PREFS = "anti_detect_v1";
    private static final String K_BEFORE = "before";
    private static final String K_AFTER = "after";
    private static final String K_RESTORED = "restored";
    private static final String K_SCOPE = "scope";
    private static final String K_MECH = "mechanisms";
    private static final String K_AT = "recorded_at";
    private static final String[] SU_PATHS = {
            "/system/bin/su", "/system/xbin/su", "/system/sbin/su", "/sbin/su",
            "/su/bin/su", "/su/xbin/su", "/vendor/bin/su", "/data/adb/su"
    };
    private static final String[] TRACE_DIRS = {
            "/data/adb/ksu", "/data/adb/magisk", "/sbin/.magisk", "/data/adb/modules"
    };
    private static final String[] PROPS = {
            "ro.debuggable", "ro.secure", "ro.build.tags", "ro.build.type",
            "ro.boot.verifiedbootstate", "ro.boot.flash.locked",
            "ro.boot.vbmeta.device_state", "ro.build.version.security_patch"
    };

    private AntiDetect() {}

    static final class Check {
        final String id;
        final String label;
        final boolean found;
        final int weight;
        final String evidence;

        Check(String id, String label, boolean found, int weight, String evidence) {
            this.id = id == null ? "" : id;
            this.label = label == null ? "" : label;
            this.found = found;
            this.weight = weight;
            this.evidence = evidence == null ? "" : evidence;
        }
    }

    static final class Result {
        final boolean ok;
        final String error;
        final int score;
        final List<Check> checks;

        Result(boolean ok, String error, int score, List<Check> checks) {
            this.ok = ok;
            this.error = error == null ? "" : error;
            this.score = Math.max(0, Math.min(100, score));
            this.checks = checks == null ? new ArrayList<Check>() : checks;
        }

        int foundCount() {
            int n = 0;
            for (Check c : checks) if (c.found) n++;
            return n;
        }
    }

    static Result run(Context c) {
        return runCommand(c, 0);
    }

    static Result runInNamespace(Context c, int pid) {
        if (pid <= 0) return new Result(false, "没有活动的隐藏 helper", 0, null);
        return runCommand(c, pid);
    }

    private static Result runCommand(Context c, int nsPid) {
        if (c == null) return new Result(false, "no context", 0, null);
        if (!AccessGate.canUseRootTools(c)) return new Result(false, "需要先完成本机授权", 0, null);
        try {
            RootBridge.init(c.getApplicationContext());
            ShizukuBridge.init(c.getApplicationContext());
        } catch (Throwable ignored) {}
        String cmd = buildCommand();
        if (nsPid > 0) {
            cmd = "/system/bin/nsenter -t " + nsPid + " -m -- /system/bin/sh -c " + q(cmd);
        }
        RootBridge.CmdResult r = null;
        try { r = RootBridge.runRoot(cmd, 7000); } catch (Throwable ignored) {}
        if (r == null || r.out == null) {
            return new Result(false, nsPid > 0 ? "隐藏会话内自检命令失败" : "Root 自检命令失败", 0, null);
        }
        List<String> su = new ArrayList<String>();
        List<String> dirs = new ArrayList<String>();
        List<String> mounts = new ArrayList<String>();
        List<String> pkgs = new ArrayList<String>();
        List<String> props = new ArrayList<String>();
        String selinux = "";
        String[] lines = r.out.replace("\r", "").split("\n");
        String section = "";
        for (String line : lines) {
            String s = line.trim();
            if (s.length() == 0) continue;
            if (s.startsWith("==S==")) { section = "S"; continue; }
            if (s.startsWith("==D==")) { section = "D"; continue; }
            if (s.startsWith("==M==")) { section = "M"; continue; }
            if (s.startsWith("==P==")) { section = "P"; continue; }
            if (s.startsWith("==K==")) { section = "K"; continue; }
            if (s.startsWith("==L==")) { section = "L"; continue; }
            if ("S".equals(section)) su.add(s);
            else if ("D".equals(section)) dirs.add(s);
            else if ("M".equals(section)) mounts.add(s);
            else if ("P".equals(section)) props.add(s);
            else if ("K".equals(section)) pkgs.add(s);
            else if ("L".equals(section)) selinux = s;
        }
        List<Check> out = new ArrayList<Check>();
        out.add(new Check("su", "su 二进制路径", !su.isEmpty(), 15, join(su)));
        boolean ksu = false, modules = false;
        for (String d : dirs) {
            if (d.contains("/modules")) modules = true; else ksu = true;
        }
        out.add(new Check("ksu_magisk", "KernelSU / Magisk 目录", ksu, 10, join(dirs)));
        out.add(new Check("modules", "模块目录", modules, 5, modules ? "/data/adb/modules" : ""));
        out.add(new Check("mounts", "root / 模块挂载痕迹", !mounts.isEmpty(), 10, join(mounts)));
        String debug = prop(props, "ro.debuggable");
        String secure = prop(props, "ro.secure");
        String tags = prop(props, "ro.build.tags");
        String type = prop(props, "ro.build.type");
        String verified = prop(props, "ro.boot.verifiedbootstate");
        String locked = prop(props, "ro.boot.flash.locked");
        String vbmeta = prop(props, "ro.boot.vbmeta.device_state");
        String patch = prop(props, "ro.build.version.security_patch");
        out.add(new Check("prop_debuggable", "ro.debuggable 可调试", !"0".equals(debug), 8, debug));
        out.add(new Check("prop_secure", "ro.secure 未启用", !"1".equals(secure), 8, secure));
        out.add(new Check("prop_tags", "test-keys 构建", !"release-keys".equals(tags), 5, tags));
        out.add(new Check("prop_type", "非 user 构建", !"user".equals(type), 5, type));
        out.add(new Check("prop_verified", "verified boot 非 green", !"green".equals(verified), 5, verified));
        out.add(new Check("prop_locked", "Bootloader 未锁定", !"1".equals(locked), 5, locked));
        out.add(new Check("prop_vbmeta", "vbmeta 未锁定", !"locked".equals(vbmeta), 5, vbmeta));
        boolean oldPatch = SessionSpoofPolicy.isOldPatch(patch, System.currentTimeMillis());
        out.add(new Check("prop_patch", "安全补丁超过 90 天", oldPatch, 8, patch));
        out.add(new Check("pkg_root", "常见 Root/ADB 管理器包名", !pkgs.isEmpty(), 5, join(pkgs)));
        out.add(new Check("app_pkg", "本应用包名含 root", c.getPackageName().toLowerCase(Locale.US).contains("root"),
                5, c.getPackageName()));
        out.add(new Check("selinux", "SELinux 不是 Enforcing", !"Enforcing".equalsIgnoreCase(selinux), 10, selinux));
        int score = 0;
        for (Check ck : out) if (ck.found) score += ck.weight;
        return new Result(true, "", score, out);
    }

    private static String buildCommand() {
        StringBuilder b = new StringBuilder();
        b.append("echo ==S==; for p in ");
        for (String p : SU_PATHS) b.append(q(p)).append(' ');
        b.append("; do [ -e \"$p\" ] && echo \"$p\"; done;\n");
        b.append("echo ==D==; for p in ");
        for (String p : TRACE_DIRS) b.append(q(p)).append(' ');
        b.append("; do [ -e \"$p\" ] && echo \"$p\"; done;\n");
        b.append("echo ==M==; grep -E 'magisk|ksu|/data/adb' /proc/self/mountinfo 2>/dev/null | head -30;\n");
        b.append("echo ==P==; for k in ");
        for (String p : PROPS) b.append(p).append(' ');
        b.append("; do echo \"$k=$(getprop $k 2>/dev/null)\"; done;\n");
        b.append("echo ==K==; pm list packages 2>/dev/null | grep -E 'magisk|kernelsu|superuser|kingroot|shizuku' | head -20;\n");
        b.append("echo ==L==; getenforce 2>/dev/null;\n");
        return b.toString();
    }

    private static String q(String s) {
        return "'" + (s == null ? "" : s.replace("'", "'\\''")) + "'";
    }

    private static String prop(List<String> props, String key) {
        String prefix = key + "=";
        for (String p : props) if (p.startsWith(prefix)) return p.substring(prefix.length());
        return "";
    }

    private static String join(List<String> list) {
        StringBuilder b = new StringBuilder();
        for (String s : list) {
            if (s == null || s.length() == 0) continue;
            if (b.length() > 0) b.append("; ");
            b.append(s);
        }
        return b.toString();
    }

    static String comparison(Context c, boolean en) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int before = sp.getInt(K_BEFORE, -1);
        int after = sp.getInt(K_AFTER, -1);
        int restored = sp.getInt(K_RESTORED, -1);
        if (before < 0) return en ? "No before/after record yet" : "尚无前后对比记录";
        StringBuilder b = new StringBuilder();
        b.append(en ? "Before " : "隐藏前 ").append(before);
        if (after >= 0) b.append(en ? " → hidden " : " → 隐藏后 ").append(after);
        if (restored >= 0) b.append(en ? " → restored " : " → 恢复后 ").append(restored);
        String scope = sp.getString(K_SCOPE, "");
        if (scope.length() > 0) b.append('\n').append(en ? "Scope: " : "作用域：").append(scope);
        String mech = sp.getString(K_MECH, "");
        if (mech.length() > 0) b.append(en ? "\nMechanisms: " : "\n实际动作：").append(mech);
        long at = sp.getLong(K_AT, 0L);
        if (at > 0L) b.append(en ? "\nRecorded: " : "\n记录时间：")
                .append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(at)));
        return b.toString();
    }

    static void rememberHide(Context c, int before, int after, String scope, String mechanisms) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        sp.edit().putInt(K_BEFORE, before).putInt(K_AFTER, after).remove(K_RESTORED)
                .putString(K_SCOPE, scope == null ? "" : scope)
                .putString(K_MECH, mechanisms == null ? "" : mechanisms)
                .putLong(K_AT, System.currentTimeMillis()).apply();
    }

    static void rememberHide(Context c, int before, int after) {
        rememberHide(c, before, after, "private-helper-namespace + global-runtime-props",
                "overlay whiteout su paths and /data/adb; resetprop -n");
    }

    static void remember(Context c, int before, int after, int restored) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        SharedPreferences.Editor e = sp.edit();
        if (before >= 0) e.putInt(K_BEFORE, before);
        if (after >= 0) e.putInt(K_AFTER, after);
        if (restored >= 0) e.putInt(K_RESTORED, restored);
        e.apply();
    }

    static void clearScores(Context c) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
    }
}
