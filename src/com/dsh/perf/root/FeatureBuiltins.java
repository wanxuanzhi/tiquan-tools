package com.dsh.perf.root;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

/**
 * 把现有功能收进注册表。以后接入 OverlayFS、属性伪装、SELinux 会话策略、温控/IO/网络调优时，
 * 只需新增 FeaturePlugin 实现并在这里（或运行时扫描器）注册，不需要改首页。
 */
final class FeatureBuiltins {
    private static boolean registered = false;

    private FeatureBuiltins() {}

    static synchronized void registerAll() {
        if (registered) return;
        registered = true;
        register(new Simple("quick_center", "快捷控制中心", "Quick control center", "⚡",
                "快捷", "Quick", "磁贴与悬浮球共用的小面板：实时频率/温度、四档预设、锁频台、自动化与清理。",
                "Shared panel for tile and floating ball: live clocks/temp, presets, tuner, automation, cleanup.",
                FeatureMeta.Risk.TEMP_ROOT, true, "快捷", 1,
                "Root (su)（应用预设时）", "cpu_tuner") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a != null) a.startActivity(new Intent(a, QuickCenterActivity.class));
            }
        });
        register(new Simple("automation", "本地自动化", "Local automation", "⏱",
                "快捷", "Quick", "息屏省电、游戏性能、高温均衡、充电降温；前台服务，MetricBus 采样，写前备份。",
                "Screen-off powersave, game performance, thermal balanced, charging cool-down; foreground service with MetricBus and backup.",
                FeatureMeta.Risk.SYSTEM_WRITE, true, "快捷", 2,
                "Root (su) · 通知（前台服务）", "quick_center", "cpu_tuner") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a != null) a.startActivity(new Intent(a, AutomationActivity.class));
            }

            @Override
            public void onEnabledChanged(Context c, boolean enabled) {
                AutomationService.reconcile(c);
            }
        });
        register(new Simple("engine", "超级引擎", "Engine wizard", "◇",
                "引擎与方案", "Engines", "查看可用 Root 引擎、兼容性和一次性执行入口。",
                "Inspect root engines, compatibility, and one-shot execution.",
                FeatureMeta.Risk.TEMP_ROOT, true, "引擎", 10,
                "Root 或 Shizuku", "engine", "compat") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a != null) a.startActivity(new Intent(a, EngineWizardActivity.class));
            }
        });
        register(new Simple("modules", "模块与进程", "Modules & processes", "▤",
                "引擎与方案", "Engines", "查看 /data/adb/modules 与相关进程，启用/停用模块前先保存状态快照并回读。",
                "Inspect modules/processes; snapshot before toggling and read back afterward.",
                FeatureMeta.Risk.SYSTEM_WRITE, true, "引擎", 20,
                "Root (su)", "modules", "engine") {
            public void open(Context c) {
                MainActivity.openSecondary(c, "modules");
            }
        });
        register(new Simple("cpu_tuner", "CPU / GPU 锁频台", "CPU / GPU lock bench", "🎛",
                "调校", "Tuning", "读取当前 CPU 簇与 GPU 频率，四档预设、写前备份、写后回读和一键恢复。",
                "Live CPU clusters and GPU clock; presets with backup, read-back, and restore.",
                FeatureMeta.Risk.SYSTEM_WRITE, true, "调校", 30,
                "Root (su)", "cpu_tuner") {
            public void open(Context c) {
                CpuGpuBench.showLockBench(c);
            }
        });
        register(new Simple("platform_tune", "内存回收与 IO", "Memory & IO tuning", "🧹",
                "调校", "Tuning", "swappiness、cache pressure、ZRAM 与块设备调度器/预读；写前备份、可恢复。",
                "Swappiness, cache pressure, ZRAM, block scheduler/read-ahead with backup and restore.",
                FeatureMeta.Risk.SYSTEM_WRITE, true, "调校", 40,
                "Root (su)", "platform") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a != null) a.startActivity(new Intent(a, PlatformTuneActivity.class));
            }
        });
        register(new Simple("capability", "能力包（本地 JSON）", "Capability packs", "📦",
                "扩展", "Extensions", "本地 JSON 清单，严格白名单校验，只执行属性和调度节点，逐项回滚。",
                "Local JSON manifests with strict whitelists, prop/scheduler execution, per-item rollback.",
                FeatureMeta.Risk.SYSTEM_WRITE, false, "扩展", 50,
                "Root (su)（执行时）", "platform", "capability") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a != null) a.startActivity(new Intent(a, CapabilityActivity.class));
            }
        });
        register(new Simple("scripts", "脚本库", "Script library", "⌨",
                "扩展", "Extensions", "模板与自定义脚本，执行前展示内容和高风险提示，统一滑动确认。",
                "Template/custom scripts with content preview, risk hints, and slide confirmation.",
                FeatureMeta.Risk.SYSTEM_WRITE, true, "扩展", 60,
                "Root (su) 或 Shizuku", "terminal", "scripts") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a == null) return;
                Intent i = new Intent(a, ToolboxActivity.class);
                i.putExtra("screen", "scripts");
                a.startActivity(i);
            }
        });
        register(new Simple("phoenix", "Phoenix 通道热备", "Phoenix channel hot standby", "🔥",
                "安全与守护", "Safety", "可选前台守护，按 rootd → shell su → su 探测/切换，记录心跳与死亡原因。",
                "Optional foreground guard with channel fallback, heartbeat, and failure cause.",
                FeatureMeta.Risk.TEMP_ROOT, false, "安全与守护", 70,
                "通知权限（可选）", "phoenix", "bootguard") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a != null) a.startActivity(new Intent(a, PhoenixActivity.class));
            }
        });
        register(new Simple("bootguard", "启动守卫与一键恢复", "Boot guard & safe mode", "🛡",
                "安全与守护", "Safety", "记录启动稳定性；连续失败只给安全模式建议，一键恢复只还原本应用记录的状态。",
                "Boot stability history and one-tap restore of app-recorded state.",
                FeatureMeta.Risk.SYSTEM_WRITE, true, "安全与守护", 80,
                "Root (su)", "bootguard", "engine") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a != null) a.startActivity(new Intent(a, BootGuardActivity.class));
            }
        });
        register(new Simple("isolation", "隔离面只读自检", "Read-only exposure audit", "🔎",
                "诊断", "Diagnostics", "只读检查 su/管理器路径、挂载、属性和 SELinux；临时伪装/隐藏在独立的会话伪装功能中。",
                "Read-only su/manager paths, mounts, properties, and SELinux; temporary spoof/hide lives in the separate session-spoof feature.",
                FeatureMeta.Risk.READ_ONLY, false, "诊断", 90,
                "无新增权限", "isolation") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a != null) a.startActivity(new Intent(a, IsolationActivity.class));
            }
        });
        register(new Simple("local_diag", "离线诊断矩阵", "Offline diagnostics", "🧠",
                "诊断", "Diagnostics", "粘贴 dmesg/logcat/SELinux/引擎日志，用内置规则矩阵离线定位问题。",
                "Paste kernel/app/SELinux logs and run the built-in offline rule matrix.",
                FeatureMeta.Risk.READ_ONLY, false, "诊断", 100,
                "无新增权限", "local_diag", "compat") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a != null) a.startActivity(new Intent(a, DiagnosticActivity.class));
            }
        });
        register(new Simple("theme", "显示主题", "Display theme", "🎨",
                "界面与 AI", "Theme & AI", "纯黑 OLED、高对比度、应用内字号与中英外壳；不改系统主题。",
                "OLED black, high contrast, in-app font scale and shell language; no system change.",
                FeatureMeta.Risk.READ_ONLY, false, "界面与 AI", 110,
                "无新增权限", "theme") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a != null) a.startActivity(new Intent(a, ThemeActivity.class));
            }
        });
        register(new Simple("ai", "AI 诊断增强", "AI diagnosis enhancer", "✨",
                "界面与 AI", "Theme & AI", "可选 OpenAI 兼容接口，每次发送前展示内容并确认，默认关闭。",
                "Optional OpenAI-compatible endpoint; shows payload and asks before every call.",
                FeatureMeta.Risk.READ_ONLY, false, "界面与 AI", 120,
                "网络（可选）", "ai") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a != null) a.startActivity(new Intent(a, AiSettingsActivity.class));
            }
        });
        register(new Simple("overlay_session", "会话挂载 / OverlayFS", "Session mounts / OverlayFS", "🧱",
                "会话伪装", "Session spoof", "仅在独立 root helper 的私有 mount namespace 内临时挂载白名单 hosts、/system/etc 与 /vendor/etc；其他应用和本应用进程不可见；退出或超时自动卸载。",
                "Allowlisted hosts, /system/etc and /vendor/etc only inside a separate root helper's private mount namespace; invisible to other apps and this app's process; auto-unmounted on exit/timeout.",
                FeatureMeta.Risk.EXPERIMENTAL, true, "会话伪装", 140,
                "Root (su) · mount namespace", "modules", "compat") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a != null) a.startActivity(new Intent(a, SessionSpoofActivity.class));
            }

            @Override
            public FeatureData data(Context c) { return SessionSpoofManager.dataFor(c, "overlay"); }

            @Override
            public java.util.List<String> metricKeys() {
                return java.util.Arrays.asList(MetricBus.SESSION_ACTIVE, MetricBus.SESSION_OVERLAY);
            }
        });
        register(new Simple("prop_spoof", "ro.* 属性伪装", "ro.* property spoof", "🏷",
                "会话伪装", "Session spoof", "白名单 ro.* 仅用 resetprop -n 临时改内存值；保存旧值、回读校验、退出/超时恢复；禁止 persist.*。",
                "Allowlisted ro.* in memory only via resetprop -n; saves old values, verifies, restores on exit/timeout; no persist.*.",
                FeatureMeta.Risk.EXPERIMENTAL, true, "会话伪装", 150,
                "Root (su) · resetprop", "capability", "isolation") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a != null) a.startActivity(new Intent(a, SessionSpoofActivity.class));
            }

            @Override
            public FeatureData data(Context c) { return SessionSpoofManager.dataFor(c, "prop"); }

            @Override
            public java.util.List<String> metricKeys() {
                return java.util.Arrays.asList(MetricBus.SESSION_ACTIVE, MetricBus.SESSION_PROP);
            }
        });
        register(new Simple("selinux_session", "SELinux 策略微调（仅检查）", "SELinux micro-policy (check only)", "🧩",
                "会话伪装", "Session spoof", "KernelSU 的 sepolicy apply 会立即修改全局策略，无法可靠按会话撤销；本机只做 check 语法解析，不验证类型/权限、不执行 apply，保持 Enforcing。",
                "KernelSU sepolicy apply changes the global policy immediately and cannot be reliably reverted per session; this device only parses syntax, does not validate types/permissions, never applies, and stays Enforcing.",
                FeatureMeta.Risk.EXPERIMENTAL, true, "会话伪装", 160,
                "Root (su) · ksud sepolicy check", "engine", "isolation") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a != null) a.startActivity(new Intent(a, SessionSpoofActivity.class));
            }

            @Override
            public FeatureData data(Context c) { return SessionSpoofManager.dataFor(c, "selinux"); }

            @Override
            public java.util.List<String> metricKeys() {
                return java.util.Collections.singletonList(MetricBus.SESSION_SELINUX);
            }
        });
        register(new Simple("anti_detect", "反检测自检（本地）", "Anti-detection self-test", "🕵",
                "会话伪装", "Session spoof", "只读检查 su、Root 管理器、模块、挂载、属性、包名；逐项打分，并支持在本会话 helper 私有 namespace 内白化 su/数据目录 + 内存属性的真实隐藏/恢复对比。",
                "Read-only su/manager/module/mount/property/package checks with scoring and a session-helper private-namespace whiteout of su/data dirs plus memory-property real hide/restore comparison.",
                FeatureMeta.Risk.EXPERIMENTAL, true, "会话伪装", 170,
                "Root (su)", "isolation", "prop_spoof") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a != null) a.startActivity(new Intent(a, SessionSpoofActivity.class));
            }

            @Override
            public FeatureData data(Context c) { return SessionSpoofManager.dataFor(c, "anti"); }

            @Override
            public java.util.List<String> metricKeys() {
                return java.util.Arrays.asList(MetricBus.SESSION_ACTIVE, MetricBus.SESSION_HIDE,
                        MetricBus.SESSION_PROP, MetricBus.DETECT_SCORE);
            }
        });
        register(new Simple("about", "开源与构建审计", "Open source & build audit", "📜",
                "关于", "About", "APK/证书哈希、第三方许可证、安全策略和构建说明。",
                "APK/certificate hashes, third-party licenses, security policy, and build notes.",
                FeatureMeta.Risk.READ_ONLY, false, "关于", 130,
                "无新增权限", "about") {
            public void open(Context c) {
                Activity a = needActivity(c);
                if (a != null) a.startActivity(new Intent(a, AboutActivity.class));
            }
        });
    }

    private static void register(FeaturePlugin p) {
        FeatureRegistry.INSTANCE.register(p);
    }

    private static Activity needActivity(Context c) {
        if (c instanceof Activity) return (Activity) c;
        return Ui.findActivity(c);
    }

    /** 小工具：只让新功能声明元数据和入口，卡片/抽屉/固定由统一渲染器生成。 */
    private abstract static class Simple implements FeaturePlugin {
        private final FeatureMeta meta;

        Simple(String id, String zh, String en, String glyph, String catZh, String catEn,
               String summaryZh, String summaryEn, FeatureMeta.Risk risk, boolean root,
               String categoryZh, int order, String permissions, String... deps) {
            this.meta = FeatureMeta.builder(id, zh, en)
                    .summary(summaryZh, summaryEn)
                    .glyph(glyph)
                    .category(categoryZh, catEn)
                    .risk(risk)
                    .requiresRoot(root)
                    .pinnable(true)
                    .authorizationRequired(true)
                    .permissions(permissions)
                    .dependencies(deps)
                    .order(order)
                    .build();
        }

        public FeatureMeta meta() { return meta; }

        public boolean available(Context context) { return true; }

        @Override
        public Intent tileIntent(Context c) {
            return FeatureTileIntents.forFeature(c, meta.id);
        }
    }
}
