package com.dsh.perf.root;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;

import rikka.shizuku.Shizuku;

/**
 * 通过 Shizuku（ADB / shell uid 2000）提供只读性能采样。
 * 不主动申请权限；申请动作由用户在界面上点击后发起。
 */
final class ShizukuBridge {
    static final String PACKAGE = "moe.shizuku.privileged.api";

    private static volatile IShellService service;
    private static Shizuku.UserServiceArgs args;
    private static ServiceConnection connection;
    private static boolean binding;
    private static Runnable pending;
    private static Context appContext;

    static void init(Context c) {
        if (c == null) return;
        try {
            appContext = c.getApplicationContext();
        } catch (Throwable ignored) {}
    }

    private ShizukuBridge() {}

    private static boolean officialBuild() {
        Context c = appContext;
        return c == null || AppIntegrity.isOfficial(c);
    }

    static boolean isInstalled(Context c) {
        if (c == null) return false;
        try {
            c.getPackageManager().getPackageInfo(PACKAGE, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean binderAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable e) {
            return false;
        }
    }

    static boolean hasPermission() {
        try {
            return binderAlive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable e) {
            return false;
        }
    }

    static void requestPermission(int requestCode) {
        try {
            Shizuku.requestPermission(requestCode);
        } catch (Throwable ignored) {}
    }

    static boolean isBinding() {
        return binding;
    }

    static boolean isServiceReady() {
        IShellService s = service;
        return s != null && s.asBinder() != null && s.asBinder().pingBinder();
    }

    static String readCpuStat() {
        IShellService s = service;
        if (s == null) return null;
        try {
            return s.readCpuStat();
        } catch (Throwable e) {
            service = null;
            return null;
        }
    }

    static String readGpuBusy() {
        IShellService s = service;
        if (s == null) return null;
        try {
            return s.readGpuBusy();
        } catch (Throwable e) {
            service = null;
            return null;
        }
    }

    static String readGpuModel() {
        IShellService s = service;
        if (s == null) return null;
        try {
            return s.readGpuModel();
        } catch (Throwable e) {
            service = null;
            return null;
        }
    }

    static String readThermal() {
        IShellService s = service;
        if (s == null) return null;
        try {
            return s.readThermal();
        } catch (Throwable e) {
            service = null;
            return null;
        }
    }

    /**
     * 通过 Shizuku shell 服务固定探针，检查 shell uid 是否能 su。
     * 必须在工作线程调用；没有 Shizuku 权限/服务时返回空串。
     */
    static String probeRoot(Context c, long waitMs) {
        if (c == null) return "";
        try {
            if (!binderAlive() || !hasPermission()) return "";
            if (!isServiceReady() && !isBinding()) bind(c, null);
            long end = System.currentTimeMillis() + Math.max(500L, waitMs);
            while (!isServiceReady() && System.currentTimeMillis() < end) {
                try { Thread.sleep(100L); } catch (InterruptedException ie) { return ""; }
            }
            IShellService s = service;
            if (s == null) return "";
            return s.probeRoot();
        } catch (Throwable e) {
            return "";
        }
    }

    /**
     * 在当前 shell 服务通道内用 su 执行固定由本应用传入的脚本（临时 Root 回退通道）。
     * 必须在工作线程调用；无 Shizuku 权限/服务或 su 不可用时返回 null。
     */
    static RootBridge.CmdResult runRootScriptResult(String script, int timeoutMs) {
        if (!officialBuild()) return new RootBridge.CmdResult(-1, "非官方签名，已禁用 Root 通道", false);
        if (script == null || script.length() > 65536) return null;
        try {
            if (!binderAlive() || !hasPermission()) return null;
            if (!isServiceReady() && !isBinding()) {
                Context c = appContext;
                if (c == null) return null;
                bind(c, null);
            }
            long end = System.currentTimeMillis() + 4000L;
            while (!isServiceReady() && System.currentTimeMillis() < end) {
                try { Thread.sleep(100L); } catch (InterruptedException ie) { return null; }
            }
            IShellService s = service;
            if (s == null) return null;
            String raw = s.runRootScript(script, timeoutMs);
            RootScriptFrame.Decoded d = RootScriptFrame.parse(raw);
            if (d != null) return new RootBridge.CmdResult(d.code, d.out, d.timedOut);
            if (raw != null && raw.startsWith("__DSH_ROOT_V2__")) {
                return new RootBridge.CmdResult(-1, "root 脚本结果帧损坏/截断，无法确认结果", false);
            }
            if (raw != null) {
                // 兼容尚未随更新重启的旧 UserService：旧契约只在成功时返回裸输出。
                return new RootBridge.CmdResult(0, raw, false);
            }
            return null;
        } catch (Throwable e) {
            return null;
        }
    }

    /** 通过 Shizuku UserService 以 ADB shell (uid 2000) 身份执行命令。必须在工作线程调用。 */
    static RootBridge.CmdResult runShellScriptResult(String script, int timeoutMs) {
        if (!officialBuild()) return new RootBridge.CmdResult(-1, "非官方签名，已禁用 shell 通道", false);
        if (script == null || script.length() > 65536) {
            return new RootBridge.CmdResult(-1, "命令过长（上限 65536 字符）", false);
        }
        try {
            if (!binderAlive() || !hasPermission()) {
                return new RootBridge.CmdResult(-1, "Shizuku 不可用或未授权", false);
            }
            int uid;
            try { uid = Shizuku.getUid(); } catch (Throwable e) { uid = -1; }
            if (uid != 2000) {
                return new RootBridge.CmdResult(-1, uid == 0
                        ? "Shizuku 当前以 root 身份运行，无法保证 ADB(uid 2000)；请使用 Root 模式"
                        : "Shizuku 身份不是 ADB shell(uid 2000)，无法使用 ADB 模式", false);
            }
            if (!isServiceReady() && !isBinding()) {
                Context c = appContext;
                if (c == null) return new RootBridge.CmdResult(-1, "应用上下文不可用", false);
                bind(c, null);
            }
            long end = System.currentTimeMillis() + 12000L;
            while (!isServiceReady() && System.currentTimeMillis() < end) {
                try { Thread.sleep(100L); } catch (InterruptedException ie) {
                    return new RootBridge.CmdResult(-1, "等待 Shizuku 服务被中断", false);
                }
            }
            if (!isServiceReady()) {
                return new RootBridge.CmdResult(-1, "Shizuku 服务尚未就绪，请稍后重试", false);
            }
            IShellService s = service;
            if (s == null) return new RootBridge.CmdResult(-1, "Shizuku 服务不可用", false);
            String raw = s.runShellScript(script, timeoutMs);
            RootScriptFrame.Decoded d = RootScriptFrame.parse(raw);
            if (d != null) return new RootBridge.CmdResult(d.code, d.out, d.timedOut);
            return new RootBridge.CmdResult(-1, raw != null && raw.startsWith("__DSH_ROOT_V2__")
                    ? "shell 结果帧损坏/截断，无法确认结果"
                    : "Shizuku 返回了无法识别的结果（可能仍是旧版服务，请重试）", false);
        } catch (Throwable e) {
            return new RootBridge.CmdResult(-1, "ADB 执行失败: " + e.getClass().getSimpleName(), false);
        }
    }

    static synchronized void bind(Context c, final Runnable onReady) {
        init(c);
        if (isServiceReady()) {
            if (onReady != null) onReady.run();
            return;
        }
        if (!binderAlive() || !hasPermission()) return;
        if (binding) {
            pending = onReady;
            return;
        }
        binding = true;
        pending = onReady;
        try {
            if (args == null) {
                args = new Shizuku.UserServiceArgs(new ComponentName(
                        c.getPackageName(), ShellService.class.getName()))
                        .daemon(false)
                        .processNameSuffix("shell" + android.os.Process.myUid())
                        .debuggable(false)
                        .version(9);
            }
            if (connection == null) {
                connection = new ServiceConnection() {
                    @Override
                    public void onServiceConnected(ComponentName name, IBinder binder) {
                        IShellService svc = null;
                        if (binder != null && binder.pingBinder()) {
                            svc = IShellService.Stub.asInterface(binder);
                        }
                        service = svc;
                        synchronized (ShizukuBridge.class) {
                            binding = false;
                            Runnable r = pending;
                            pending = null;
                            if (r != null) r.run();
                        }
                    }

                    @Override
                    public void onServiceDisconnected(ComponentName name) {
                        service = null;
                        binding = false;
                    }
                };
            }
            Shizuku.bindUserService(args, connection);
        } catch (Throwable e) {
            binding = false;
            pending = null;
        }
    }

    static synchronized void unbind() {
        try {
            if (args != null && connection != null) {
                Shizuku.unbindUserService(args, connection, true);
            }
        } catch (Throwable ignored) {}
        service = null;
        binding = false;
        pending = null;
    }
}
