package com.dsh.perf.root;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 生成脱敏诊断包 zip，并通过只读 ContentProvider 分享。 */
final class DiagnosticPack {
    private DiagnosticPack() {}

    static File build(Context context, String rootSummary) throws Exception {
        File dir = new File(context.getCacheDir(), "diagnostics");
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new Exception("无法创建诊断目录");
        }
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File zip = new File(dir, "tiquan-diagnostics-" + stamp + ".zip");
        ZipOutputStream z = null;
        try {
            z = new ZipOutputStream(new FileOutputStream(zip));
            put(z, "README.txt", "提权tools 脱敏诊断包\n生成时间：" + stamp
                    + "\n内容：设备摘要、Root/SELinux 状态、最近日志、执行前快照、dmesg/模块摘要（如可用）、"
                    + "通道热备与启动守卫状态、GPU 频率采样（来源节点/最近成功/失败原因）、"
                    + "本地自动化状态（规则/基线/脱敏失败建议）、"
                    + "会话伪装/反检测摘要（仅隔离命名空间/内存属性/看门狗与前后分，无原始属性值）、"
                    + "触发任务摘要、最近一次向导日志（含失败时的本地规则诊断）。\n"
                    + "能力包执行/回滚报告（capability-report.txt）：仅最近 20 次，已脱敏，"
                    + "不含 hosts 原始字节、属性/调度原值或令牌。\n"
                    + "持久化路线摘要（persist.txt）：仅最近一次 Dry-Run 的脱敏结论，不含 boot_id；本版没有持久化执行器。\n"
                    + "常见 serial/IMEI/Android ID/MAC/IP 已自动替换；设备指纹可能仍在 device.txt 中，分享前请复核。\n");
            put(z, "device.txt", PrivacyRedact.redact(DeviceInfo.collect(context).summary()));
            put(z, "gpu-frequency.txt", PrivacyRedact.redact(GpuClockSampler.diagnosticText(context)));
            put(z, "automation.txt", PrivacyRedact.redact(DiagnosticsSummary.automationText(context)));
            put(z, "session-spoof.txt", PrivacyRedact.redact(SessionSpoofManager.diagnosticText(context)));
            put(z, "persist.txt", PrivacyRedact.redact(PersistActivity.diagnosticText(context)));
            put(z, "root-status.txt", PrivacyRedact.redact(rootSummary == null ? "" : rootSummary));
            put(z, "snapshot.txt", EngineGuard.describe(context));
            put(z, "latest-log.txt", latestLog(context));
            put(z, "wizard-last-attempt.txt",
                    PrivacyRedact.redact(MemoryStore.lastAttempt(context)));
            put(z, "dmesg.txt", dmesg(context));
            put(z, "modules.txt", modules());
            put(z, "channel.txt", PrivacyRedact.redact(channelText(context)));
            put(z, "boot-guard.txt", PrivacyRedact.redact(bootGuardText(context)));
            put(z, "auto-triggers.txt", PrivacyRedact.redact(triggerText(context)));
            put(z, "ai-status.txt", "AI 增强默认关闭；当前 enabled="
                    + AiSettings.isEnabled(context) + "。诊断包不包含 API Key 或调用原文。\n");
            put(z, "security-log.txt", SecurityLog.read(context));
            put(z, "capability-report.txt",
                    PrivacyRedact.redact(CapabilityReportStore.diagnosticText(context)));
        } finally {
            if (z != null) try { z.close(); } catch (Throwable ignored) {}
        }
        return zip;
    }

    private static void put(ZipOutputStream z, String name, String text) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        byte[] data = (text == null ? "" : text).getBytes("UTF-8");
        z.write(data);
        z.closeEntry();
    }

    private static String latestLog(Context context) {
        try {
            java.util.List<LogTools.LogEntry> list = LogTools.list(context);
            if (list == null || list.isEmpty()) return "尚无已抓取日志。\n";
            String text = LogTools.read(list.get(0).file);
            return text == null ? "日志读取失败。\n" : text;
        } catch (Throwable e) {
            return "日志读取失败。\n";
        }
    }

    private static String dmesg(Context context) {
        try {
            ShizukuBridge.init(context);
            if (ShizukuBridge.hasPermission()) {
                RootBridge.CmdResult r = ShizukuBridge.runRootScriptResult("dmesg 2>/dev/null | tail -n 200", 8000);
                if (r != null && r.out != null && r.out.length() > 0) {
                    return PrivacyRedact.redact(r.out);
                }
            }
        } catch (Throwable ignored) {}
        return "本次未获取到 dmesg（可能需要 Root/受限）。\n";
    }

    private static String modules() {
        try {
            java.util.List<RootBridge.ModuleInfo> list = RootBridge.listModules();
            if (list == null || list.isEmpty()) return "未读取到模块列表。\n";
            StringBuilder sb = new StringBuilder();
            for (RootBridge.ModuleInfo m : list) {
                sb.append(m.id).append(" | ").append(m.name).append(" | ")
                        .append(m.enabled ? "enabled" : "disabled").append("\n");
            }
            return sb.toString();
        } catch (Throwable e) {
            return "模块列表读取失败。\n";
        }
    }

    private static String channelText(Context context) {
        try {
            ChannelSupervisor sup = ChannelRuntime.load(context);
            StringBuilder sb = new StringBuilder();
            sb.append("最近一次探测记录（读取自本机偏好，不在此重新探测；可能已过期）\n");
            sb.append("当前主通道：").append(sup.primary() == null ? "无" : sup.primary().label()).append('\n');
            for (ChannelSupervisor.Channel c : ChannelSupervisor.Config.defaultOrder()) {
                ChannelSupervisor.ProbeStatus st = sup.status(c);
                sb.append("- ").append(c.label()).append("：").append(st)
                        .append("；可用性失败=").append(sup.failures(c))
                        .append("；命令失败=").append(sup.commandFailures(c))
                        .append("；detail=").append(sup.detail(c)).append('\n');
            }
            sb.append("切换事件（最近）：\n");
            java.util.List<String> events = sup.switchEvents();
            int start = Math.max(0, events.size() - 12);
            for (int i = start; i < events.size(); i++) sb.append("- ").append(events.get(i)).append('\n');
            return sb.toString();
        } catch (Throwable e) {
            return "通道状态读取失败：" + e.getClass().getSimpleName() + "\n";
        }
    }

    private static String bootGuardText(Context context) {
        try {
            return PrivacyRedact.redact(BootGuard.statusText(context) + "\n\n"
                    + BootGuard.recentRecordsText(context));
        } catch (Throwable e) {
            return "启动守卫状态读取失败：" + e.getClass().getSimpleName() + "\n";
        }
    }

    private static String triggerText(Context context) {
        try {
            String last = AutoTriggers.lastResult(context);
            return AutoTriggers.describe(context) + "\n\n最近结果："
                    + (last.length() == 0 ? "尚无" : last) + "\n";
        } catch (Throwable e) {
            return "触发任务状态读取失败：" + e.getClass().getSimpleName() + "\n";
        }
    }

    static Uri uriFor(Context context, File file) {
        return new Uri.Builder().scheme("content").authority(DiagnosticProvider.AUTHORITY)
                .appendPath(file.getName()).build();
    }

    static void share(Activity activity, File file) {
        Uri uri = uriFor(activity, file);
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("application/zip");
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.putExtra(Intent.EXTRA_SUBJECT, "提权tools 脱敏诊断包");
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newUri(activity.getContentResolver(), "diagnostics", uri));
        activity.startActivity(Intent.createChooser(send, "分享诊断包"));
    }
}
