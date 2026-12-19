package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 本地脚本模板与用户录制脚本（仅应用私有 prefs，不联网、不自动执行）。
 *
 * <p>脚本正文不经过白名单过滤——它等价于终端里用户输入的任意命令，因此执行前必须由
 * 用户明确确认，并经过 {@link TerminalGuard} 的高风险提示。这里不偷偷执行、不计划任务、
 * 不持久化运行；只保存最多 40 条、每条最多 8000 字符。</p>
 */
final class ScriptLibrary {
    static final int MAX_SCRIPTS = 40;
    static final int MAX_BODY_CHARS = 8000;
    static final int MAX_NAME_CHARS = 64;
    private static final String PREFS = "script_library_v1";
    private static final String KEY = "scripts";

    static final class Script {
        final String id;
        final String name;
        final String body;
        final int mode; // 0 ADB/Shizuku shell, 1 Root
        final boolean custom;
        final String riskNote;

        Script(String id, String name, String body, int mode, boolean custom, String riskNote) {
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
            this.body = body == null ? "" : body;
            this.mode = mode == 0 ? 0 : 1;
            this.custom = custom;
            this.riskNote = riskNote == null ? "" : riskNote;
        }

        int lineCount() {
            if (body.trim().length() == 0) return 0;
            return body.split("\\n", -1).length;
        }
    }

    private ScriptLibrary() {}

    /** 内置模板：只读/诊断类为主；SystemUI 重启与清空 logcat 明确标为高风险。 */
    static List<Script> templates() {
        List<Script> list = new ArrayList<Script>();
        add(list, "tpl_channels", "查看 Root 通道 / SELinux / 相关进程",
                "id; getenforce 2>/dev/null; ps -A 2>/dev/null | grep -E 'rootd|ksud|shizuku' | head -n 20",
                1, "");
        add(list, "tpl_avc", "查看近期 AVC 拒绝",
                "dmesg 2>/dev/null | grep 'avc: denied' | tail -n 30", 1, "");
        add(list, "tpl_logcat", "导出最近 logcat（终端预览）",
                "logcat -d -t 2000", 1, "");
        add(list, "tpl_mount", "查看挂载与只读状态",
                "mount 2>/dev/null | head -n 80", 1, "");
        add(list, "tpl_hosts", "查看 hosts",
                "cat /system/etc/hosts 2>/dev/null", 1, "");
        add(list, "tpl_modules", "查看模块目录",
                "ls -la /data/adb/modules 2>/dev/null | head -n 80", 1, "");
        add(list, "tpl_sysui", "重启 SystemUI（会短暂黑屏/界面重启）",
                "killall com.android.systemui 2>/dev/null || pkill -x com.android.systemui",
                1, "会结束系统界面进程，系统通常会自行重启它；可能短暂黑屏或丢当前界面状态。");
        add(list, "tpl_logcat_clear", "清空 logcat 缓冲区（高风险）",
                "logcat -c", 1, "会清空系统日志缓冲区，可能影响事后排障；不可恢复。");
        return list;
    }

    private static void add(List<Script> list, String id, String name, String body,
                            int mode, String risk) {
        list.add(new Script(id, name, body, mode, false, risk));
    }

    static Script findById(Context context, String id) {
        if (id == null || id.length() == 0) return null;
        for (Script s : templates()) if (s.id.equals(id)) return s;
        for (Script s : custom(context)) if (s.id.equals(id)) return s;
        return null;
    }

    static List<Script> custom(Context context) {
        if (context == null) return Collections.emptyList();
        List<Script> out = new ArrayList<Script>();
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONArray arr = new JSONArray(sp.getString(KEY, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "");
                String name = o.optString("name", "");
                String body = o.optString("body", "");
                int mode = o.optInt("mode", 1);
                if (id.length() == 0 || body.trim().length() == 0 || body.length() > MAX_BODY_CHARS) continue;
                out.add(new Script(id, safeName(name), body, mode, true, "用户录制/保存的任意命令"));
            }
        } catch (Throwable ignored) {}
        return out;
    }

    static boolean saveCustom(Context context, String name, String body, int mode) {
        if (context == null || body == null) return false;
        String b = body.trim();
        if (b.length() == 0 || b.length() > MAX_BODY_CHARS) return false;
        List<Script> old = new ArrayList<Script>(custom(context));
        if (old.size() >= MAX_SCRIPTS) old.remove(0);
        String id = "s_" + Long.toHexString(System.nanoTime());
        old.add(0, new Script(id, safeName(name), b, mode == 0 ? 0 : 1, true, "用户录制/保存的任意命令"));
        return saveAll(context, old);
    }

    static boolean delete(Context context, String id) {
        if (context == null || id == null) return false;
        List<Script> old = new ArrayList<Script>(custom(context));
        boolean removed = false;
        for (int i = old.size() - 1; i >= 0; i--) {
            if (old.get(i).id.equals(id)) { old.remove(i); removed = true; }
        }
        if (!removed) return false;
        return saveAll(context, old);
    }

    private static boolean saveAll(Context context, List<Script> scripts) {
        try {
            JSONArray arr = new JSONArray();
            for (Script s : scripts) {
                JSONObject o = new JSONObject();
                o.put("id", s.id);
                o.put("name", s.name);
                o.put("body", s.body);
                o.put("mode", s.mode);
                arr.put(o);
                if (arr.length() >= MAX_SCRIPTS) break;
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY, arr.toString()).commit();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static String safeName(String name) {
        String n = name == null ? "" : name.replace('\n', ' ').replace('\r', ' ').trim();
        if (n.length() == 0) n = "未命名脚本";
        return n.length() > MAX_NAME_CHARS ? n.substring(0, MAX_NAME_CHARS) : n;
    }
}
