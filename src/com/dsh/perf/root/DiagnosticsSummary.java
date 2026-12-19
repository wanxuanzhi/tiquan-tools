package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Veyra Root 一类工具强调“证据优先 / 支持包”。这里提供不联网、不含 API Key/token 的本机摘要，
 * 方便用户复制后求助，也方便开发者在不读取敏感数据的情况下排查设备/通道/模块/引擎状态。
 * 功能是项目独立实现，没有复制第三方代码。
 */
final class DiagnosticsSummary {
    private DiagnosticsSummary() {}

    static List<String> collect(Context context) {
        List<String> out = new ArrayList<String>();
        try {
            Context app = context.getApplicationContext();
            if (app == null) app = context;
            out.add("提权tools 本机诊断摘要（不联网、不含 API Key / token）");
            out.add("生成时间：" + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(new Date()));
            try {
                PackageInfo pi = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
                out.add("应用版本：" + (pi.versionName == null ? "" : pi.versionName)
                        + " (" + pi.versionCode + ")");
            } catch (Throwable e) {
                out.add("应用版本：读取失败");
            }
            try {
                DeviceInfo dev = DeviceInfo.collect(app);
                out.add("");
                out.add("【设备】");
                out.add(dev.summary());
            } catch (Throwable e) {
                out.add("设备信息：读取失败（" + e.getClass().getSimpleName() + "）");
            }

            out.add("");
            out.add("【GPU 频率】");
            try {
                String gpu = GpuClockSampler.diagnosticText(app);
                String[] lines = gpu.replace("\r", "").split("\n");
                for (int i = 0; i < lines.length; i++) out.add(lines[i]);
            } catch (Throwable e) {
                out.add("GPU 频率：读取失败（" + e.getClass().getSimpleName() + "）");
            }

            out.add("");
            out.add("【本地自动化】");
            try {
                String automation = automationText(app);
                String[] lines = automation.replace("\r", "").split("\n");
                for (int i = 0; i < lines.length; i++) out.add(lines[i]);
            } catch (Throwable e) {
                out.add("本地自动化：读取失败（" + e.getClass().getSimpleName() + "）");
            }

            out.add("");
            out.add("【会话伪装 / 反检测】");
            try {
                String session = SessionSpoofManager.diagnosticText(app);
                String[] lines = session.replace("\r", "").split("\n");
                for (int i = 0; i < lines.length; i++) out.add(lines[i]);
            } catch (Throwable e) {
                out.add("会话伪装：读取失败（" + e.getClass().getSimpleName() + "）");
            }

            out.add("");
            out.add("【Shizuku】");
            try {
                out.add("已安装=" + ShizukuBridge.isInstalled(app)
                        + "，Binder=" + ShizukuBridge.binderAlive()
                        + "，本应用权限=" + ShizukuBridge.hasPermission()
                        + "，UserService就绪=" + ShizukuBridge.isServiceReady());
            } catch (Throwable e) {
                out.add("读取失败：" + e.getClass().getSimpleName());
            }

            out.add("");
            out.add("【Root / 通道】");
            out.add("直接 su / Root 管理器探测：未主动触发（避免在未授权/已拒绝的设备上弹出管理器授权框；请先在首页“检测 Root”）。");
            try {
                if (RootBootstrap.configFile(app).isFile()) {
                    RootDaemonClient d = null;
                    try {
                        d = RootDaemonClient.open(app);
                        out.add("自建 Root 守护=" + (d != null && d.isAlive() ? "可用（当前开机）" : "不可用"));
                    } catch (Throwable e) {
                        out.add("自建 Root 守护=不可用（" + e.getClass().getSimpleName() + "）");
                    } finally {
                        if (d != null) try { d.close(); } catch (Throwable ignored) {}
                    }
                } else {
                    out.add("自建 Root 守护：尚未准备配置（未运行过带 ksud 的引擎）");
                }
            } catch (Throwable e) {
                out.add("自建 Root 守护：检查失败（" + e.getClass().getSimpleName() + "）");
            }
            try {
                SharedPreferences sp = app.getSharedPreferences("rootkit", Context.MODE_PRIVATE);
                out.add("本机授权标记=" + sp.getBoolean("network_consent", false));
                out.add("临时 Root 引擎账本：state=" + sp.getString("engine_state", "")
                        + "，boot=" + (sp.getString("engine_boot", "").length() > 0 ? "有" : "")
                        + "，本 boot 尝试=" + sp.getInt("engine_attempts", 0)
                        + "，detail=" + sp.getString("engine_detail", ""));
                List<ModuleSafety.BootRecord> bh = BootHistory.load(app);
                out.add("本地启动历史条数=" + bh.size()
                        + "（仅保留本地；不做后台 Root 自动启动）");
                if (bh.size() > 0) {
                    ModuleSafety.BootRecord last = bh.get(bh.size() - 1);
                    out.add("最近启动记录：bootCount=" + last.bootCount + "，uptime=" + last.uptimeSeconds + "s");
                }
            } catch (Throwable e) {
                out.add("本机状态读取失败：" + e.getClass().getSimpleName());
            }
            try {
                ChannelSupervisor sup = ChannelRuntime.load(app);
                StringBuilder ch = new StringBuilder();
                for (ChannelSupervisor.Channel c : ChannelSupervisor.Config.defaultOrder()) {
                    if (ch.length() > 0) ch.append("；");
                    ch.append(c.label()).append("=").append(sup.status(c));
                }
                out.add("通道热备主通道=" + (sup.primary() == null ? "无" : sup.primary().label())
                        + "；" + ch);
            } catch (Throwable e) {
                out.add("通道热备：读取失败（" + e.getClass().getSimpleName() + "）");
            }
            try {
                out.add("启动守卫：连续失败=" + BootGuard.consecutiveFailures(app)
                        + "；建议安全模式=" + BootGuard.isSafeModeSuggested(app)
                        + "（仅建议，不自动禁用模块）");
            } catch (Throwable e) {
                out.add("启动守卫：读取失败（" + e.getClass().getSimpleName() + "）");
            }
            try {
                out.add("触发任务：充电=" + AutoTriggers.chargeEnabled(app)
                        + "；过温=" + AutoTriggers.heatEnabled(app)
                        + "；最近结果=" + (AutoTriggers.lastResult(app).length() == 0 ? "无"
                        : AutoTriggers.lastResult(app)));
            } catch (Throwable e) {
                out.add("触发任务：读取失败（" + e.getClass().getSimpleName() + "）");
            }
            try {
                out.add("AI 增强（可选）：enabled=" + AiSettings.isEnabled(app)
                        + "（诊断摘要不包含接口、Key 或调用原文）");
            } catch (Throwable e) {
                out.add("AI 增强：读取失败（" + e.getClass().getSimpleName() + "）");
            }

            out.add("");
            out.add("【模块】");
            out.add("模块状态：未主动读取（诊断摘要不发起 su/Shizuku 授权；请先在首页检测 Root，再到模块页查看）。");

            out.add("");
            out.add("【工具箱】");
            try {
                out.add("已抓取日志文件数=" + LogTools.list(app).size());
                // 刻意不在这里调用 AppInventory.list：它在部分 ROM 上会弹“允许读取已安装的应用信息”，
                // 让支持包收集被系统权限询问卡住。应用列表留给工具箱“应用管理”由用户自己触发。
                out.add("应用清单：未主动读取（避免触发系统“获取已安装的应用信息”询问；可在工具箱 → 应用管理中按需查看）。");
            } catch (Throwable e) {
                out.add("工具箱摘要读取失败：" + e.getClass().getSimpleName());
            }
            out.add("");
            out.add("说明：诊断摘要仅本地生成；如要分享，请自行检查其中可能包含的型号/版本/模块名等信息。");
            return out;
        } catch (Throwable e) {
            out.add("诊断摘要生成失败：" + e.getClass().getSimpleName());
            return out;
        }
    }

    /** 控制面板/诊断摘要/诊断包共用的自动化状态，失败文本已脱敏并附本地规则建议。 */
    static String automationText(Context context) {
        StringBuilder b = new StringBuilder();
        b.append("总开关：").append(AutomationStore.isEnabled(context) ? "开" : "关")
                .append("；服务：").append(AutomationService.isRunning() ? "运行中" : "未运行")
                .append("；engaged：").append(AutomationStore.engaged(context))
                .append("；基线存在：").append(Tuner.hasAutomationBaseline(context)).append('\n');
        b.append("规则：息屏→省电=").append(AutomationStore.screenOff(context) ? "开" : "关")
                .append("，高温→均衡=").append(AutomationStore.thermal(context) ? "开（≥" + AutomationStore.threshold(context) + "°C）" : "关")
                .append("，游戏→性能=").append(AutomationStore.game(context) ? "开" : "关")
                .append("，充电→省电=").append(AutomationStore.charging(context) ? "开" : "关").append('\n');
        String last = AutomationFailure.ensureReadable(AutomationStore.lastResult(context), false);
        b.append("最近结果：").append(last.length() == 0 ? "无" : last).append('\n');
        if (AutomationFailure.looksLikeFailure(last)) {
            b.append("本地规则建议：").append(AutomationFailure.advice(
                    AutomationStore.lastResult(context), false));
        } else {
            b.append("本地规则建议：无"); 
        }
        return b.toString();
    }
}
