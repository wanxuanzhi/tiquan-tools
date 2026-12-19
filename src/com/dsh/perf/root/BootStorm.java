package com.dsh.perf.root;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * RescueX 式“启动风暴”提醒的本地、只读分析。只能看到成功启动的记录，无法发现卡在
 * 开机早期阶段的故障；因此输出始终是“提示”，不是诊断，不触发任何自动禁用/重启动作。
 */
final class BootStorm {
    static final int WINDOW_MINUTES = 20;
    static final int THRESHOLD = 3;

    static final class Result {
        final int recentCount;
        final boolean suspected;
        final boolean buildChanged;
        final List<ModuleSafety.BootRecord> recent;

        Result(int recentCount, boolean suspected, boolean buildChanged,
               List<ModuleSafety.BootRecord> recent) {
            this.recentCount = recentCount;
            this.suspected = suspected;
            this.buildChanged = buildChanged;
            this.recent = recent == null ? Collections.<ModuleSafety.BootRecord>emptyList() : recent;
        }
    }

    private BootStorm() {}

    static Result analyze(List<ModuleSafety.BootRecord> history, long now) {
        List<ModuleSafety.BootRecord> recs = new ArrayList<ModuleSafety.BootRecord>();
        if (history != null) for (ModuleSafety.BootRecord r : history) if (r != null) recs.add(r);
        Collections.sort(recs, new Comparator<ModuleSafety.BootRecord>() {
            public int compare(ModuleSafety.BootRecord a, ModuleSafety.BootRecord b) {
                return a.wallTimeMs < b.wallTimeMs ? -1 : (a.wallTimeMs > b.wallTimeMs ? 1 : 0);
            }
        });
        long cutoff = now - WINDOW_MINUTES * 60L * 1000L;
        List<ModuleSafety.BootRecord> recent = new ArrayList<ModuleSafety.BootRecord>();
        String lastFp = "";
        boolean changed = false;
        for (ModuleSafety.BootRecord r : recs) {
            if (r.wallTimeMs < cutoff || r.wallTimeMs > now + 60_000L) continue;
            recent.add(r);
            String fp = r.buildFingerprint == null ? "" : r.buildFingerprint.trim();
            if (fp.length() > 0) {
                if (lastFp.length() == 0) lastFp = fp;
                else if (!lastFp.equals(fp)) changed = true;
            }
        }
        boolean suspected = recent.size() >= THRESHOLD;
        return new Result(recent.size(), suspected, changed, recent);
    }

    static String summary(Result r) {
        if (r == null) return "启动历史不可用";
        StringBuilder b = new StringBuilder();
        b.append("最近 ").append(WINDOW_MINUTES).append(" 分钟记录到 ")
                .append(r.recentCount).append(" 次成功启动");
        if (r.suspected) b.append("，达到提醒阈值（").append(THRESHOLD)
                .append(" 次）——疑似启动风暴，但这只是提醒，不是诊断。");
        else b.append("，未达到提醒阈值（").append(THRESHOLD).append(" 次）。");
        if (r.buildChanged) {
            b.append("\n相邻成功启动的构建指纹不同：可能是系统/OTA 更新，不能据此断定是模块问题。");
        }
        b.append("\n窗口按系统墙上时间统计；开机后校时/改时间可能造成漏报或误报。");
        b.append("\n本应用只能在系统成功开机并运行后记录；真正卡在开机早期的故障无法由这些记录发现。");
        return b.toString();
    }

    static String recordsText(List<ModuleSafety.BootRecord> recs) {
        StringBuilder b = new StringBuilder();
        if (recs == null || recs.isEmpty()) return "（暂无记录）";
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US);
        for (int i = recs.size() - 1; i >= 0; i--) {
            ModuleSafety.BootRecord r = recs.get(i);
            if (r == null) continue;
            b.append("· ").append(fmt.format(new Date(r.wallTimeMs)))
                    .append("  bootCount=").append(r.bootCount)
                    .append("  uptime=").append(r.uptimeSeconds).append("s");
            if (r.buildFingerprint.length() > 0) {
                String fp = r.buildFingerprint;
                b.append("  build=").append(fp.length() > 24 ? fp.substring(0, 24) + "…" : fp);
            }
            b.append('\n');
        }
        return b.toString().trim();
    }
}
