package com.dsh.perf.root;

/** 纯 JVM：模块日志按行过滤、上下文、去重、截断、严重级别与固定采集命令。 */
public final class ModuleLogAggregatorTest {
    private static int checks = 0;

    public static void main(String[] args) {
        check("error".equals(ModuleLogAggregator.classify(
                "12-19 12:00:00.000  1  1 E Tag: failed")), "logcat E 应为 error");
        check("error".equals(ModuleLogAggregator.classify("kernel panic - not syncing")),
                "panic 应为 error");
        check("warning".equals(ModuleLogAggregator.classify(
                "12-19 12:00:00.000  1  1 W Tag: warning here")), "logcat W 应为 warning");
        check("info".equals(ModuleLogAggregator.classify(
                "12-19 12:00:00.000  1  1 I Tag: started")), "logcat I 应为 info");
        check("debug".equals(ModuleLogAggregator.classify(
                "12-19 12:00:00.000  1  1 D Tag: detail")), "logcat D 应为 debug");
        check("unknown".equals(ModuleLogAggregator.classify("plain line")),
                "无级别线索应为 unknown");

        String raw = "irrelevant-before\n"
                + "12-19 12:00:00.100  1  1 I ModuleX: started\n"
                + "12-19 12:00:00.200  1  1 E ModuleX: failed open\n"
                + "12-19 12:00:00.300  1  1 W ModuleX: warning here\n"
                + "12-19 12:00:00.400  1  1 D ModuleX: debug detail\n"
                + "12-19 12:00:00.400  1  1 D ModuleX: debug detail\n"
                + "irrelevant-after\n";
        ModuleLogAggregator.Result r = ModuleLogAggregator.aggregate(
                "modulex", "", "logcat", raw, 100, 1, 100);
        check(r.captureOk, "本地过滤应视为采集成功");
        check(r.found, "应发现匹配行");
        check(r.scannedLines == 7, "应扫描 7 行");
        check(r.matchedLines == 5, "过滤应命中 5 行（含 1 条重复）");
        check(r.duplicatesRemoved == 1, "应去掉 1 条重复匹配行");
        check(r.uniqueMatchedLines == 4, "唯一匹配行应为 4");
        check(r.errorCount == 1 && r.warningCount == 1 && r.infoCount == 1
                && r.debugCount == 1 && r.unknownCount == 0, "严重级别计数错误");
        check(r.returnedLines == 5, "应输出 4 条匹配行加 1 条前置上下文，重复上下文不再输出");
        int matchedHits = 0;
        boolean hasContext = false;
        for (int i = 0; i < r.hits.size(); i++) {
            ModuleLogAggregator.Hit h = r.hits.get(i);
            if (h.matched) matchedHits++;
            if ("context".equals(h.severity)) hasContext = true;
        }
        check(matchedHits == 4, "输出中匹配行数错误");
        check(hasContext, "应包含上下文行");
        check(r.hits.get(0).lineNumber == 1 && r.hits.get(0).text.equals("irrelevant-before"),
                "首行应为原始第 1 行前置上下文");
        check(!r.limited && !r.truncated, "未超限时不应标记受限/截断");
        check(!r.notice.contains("采集受限"), "未超限时不应出现采集受限");
        check(r.notice.contains("不代表该模块的全部日志"), "应说明日志范围有限");
        check(count(r.text(), "debug detail") == 1, "去重后重复正文只应输出一次");

        // 按模块名称匹配、未发现。
        ModuleLogAggregator.Result none = ModuleLogAggregator.aggregate(
                "nomatch", "NoSuchName", "logcat", raw);
        check(!none.found && none.returnedLines == 0, "无匹配时不应返回行");
        check(none.notice.contains("未发现"), "无匹配时应明确写未发现");
        check(!none.limited, "输入未截断且本地过滤不应标记采集受限");

        // 输入行数上限：只扫描末尾 N 行，并标明采集受限。
        String many = "ModuleX old1\nModuleX old2\nModuleX new1\nModuleX new2\nModuleX new3\n";
        ModuleLogAggregator.Result cut = ModuleLogAggregator.aggregate(
                "modulex", "", "logcat", many, 2, 0, 100);
        check(cut.scannedLines == 2 && cut.matchedLines == 2, "应只扫描末尾 2 行");
        check(cut.limited, "输入截断应标记受限");
        check(cut.notice.contains("采集受限") && cut.notice.contains("末尾"), "应说明输入截断");
        check(cut.hits.get(0).lineNumber == 4, "截断后行号仍应指向原始文本");
        check(!cut.text().contains("old1"), "被截断的旧行不应出现");

        // 输出行数上限：截断并标记。
        String five = "ModuleX a\nModuleX b\nModuleX c\nModuleX d\nModuleX e\n";
        ModuleLogAggregator.Result outCut = ModuleLogAggregator.aggregate(
                "modulex", "", "logcat", five, 100, 0, 2);
        check(outCut.matchedLines == 5, "匹配计数应基于完整扫描");
        check(outCut.returnedLines == 2, "输出应受上限限制");
        check(outCut.truncated && outCut.limited, "输出截断应标记 truncated/limited");
        check(outCut.notice.contains("已截断"), "应说明输出已截断");

        // 单行过长：截断并保留省略号。
        StringBuilder longLine = new StringBuilder("ModuleX ");
        for (int i = 0; i < 1500; i++) longLine.append('a');
        ModuleLogAggregator.Result lineCut = ModuleLogAggregator.aggregate(
                "modulex", "", "logcat", longLine.toString(), 100, 0, 10);
        check(lineCut.hits.size() == 1, "应输出 1 行");
        check(lineCut.hits.get(0).text.length() == ModuleLogAggregator.MAX_LINE_CHARS + 1,
                "超长行应被截断到上限并附省略号");
        check(lineCut.hits.get(0).text.endsWith("…"), "截断行应以省略号结尾");
        check(lineCut.truncated && lineCut.limited, "单行截断应标记");

        // 过短过滤词应提示可能误匹配。
        ModuleLogAggregator.Result shortTerm = ModuleLogAggregator.aggregate(
                "m", "", "logcat", "ModuleX line\n");
        check(shortTerm.found, "单字符过滤词仍按包含匹配");
        check(shortTerm.notice.contains("过滤词过短"), "过短过滤词应明确提示");

        // 缺少过滤条件、非法来源：不扫描、不执行命令。
        ModuleLogAggregator.Result noFilter = ModuleLogAggregator.aggregate(
                "", "  ", "logcat", raw);
        check(!noFilter.captureOk && !noFilter.found, "无过滤条件应拒绝");
        check(noFilter.notice.contains("缺少模块"), "应说明缺少模块 id/名称");
        ModuleLogAggregator.Result badSource = ModuleLogAggregator.aggregate(
                "modulex", "", "file", raw);
        check(!badSource.captureOk, "非法来源应拒绝");
        check(badSource.notice.contains("不支持的日志来源"), "应说明来源不支持");

        // 运行时采集只允许固定只读命令。
        RootBridge.reset();
        RootBridge.nextResult = new RootBridge.CmdResult(0, raw, false);
        ModuleLogAggregator.Result cap = ModuleLogAggregator.capture("modulex", "", "logcat");
        check(RootBridge.calls == 1, "logcat 采集应只执行一次固定命令");
        check("logcat -d -t 2000".equals(RootBridge.lastScript), "logcat 命令必须固定为 -d -t 2000");
        check(cap.captureOk && cap.found, "采集成功应能过滤出匹配行");
        check(cap.limited && cap.notice.contains("采集受限"), "logcat 尾行采集应标注采集受限");
        check(cap.notice.contains("2000"), "应说明 logcat 只取末尾 2000 行");

        RootBridge.reset();
        RootBridge.nextResult = new RootBridge.CmdResult(0, "dmesg ModuleX panic\n", false);
        ModuleLogAggregator.Result dm = ModuleLogAggregator.capture("modulex", "", "dmesg");
        check("dmesg".equals(RootBridge.lastScript) && RootBridge.calls == 1,
                "dmesg 命令必须固定为 dmesg");
        check(dm.captureOk && dm.found && dm.errorCount == 1, "dmesg 应能过滤并识别 error");
        check(dm.limited, "dmesg 采集应标注采集受限");

        RootBridge.reset();
        RootBridge.nextResult = new RootBridge.CmdResult(1, "permission denied", false);
        ModuleLogAggregator.Result fail = ModuleLogAggregator.capture("modulex", "", "logcat");
        check(!fail.captureOk && !fail.found, "采集失败不能谎称未发现");
        check(fail.limited && fail.notice.contains("采集失败"), "应明确采集失败");
        check(!fail.notice.contains("未发现"), "采集失败不应写成未发现");

        RootBridge.reset();
        RootBridge.nextResult = new RootBridge.CmdResult(0, "partial", true);
        ModuleLogAggregator.Result timeout = ModuleLogAggregator.capture("modulex", "", "logcat");
        check(!timeout.captureOk && timeout.notice.contains("超时"), "超时应明确失败");

        // 脱敏：展示/导出文本不得原样带出序列号、Android ID、IP、MAC。
        String secrets = "ModuleX serialno=ABC12345 android_id=0123456789abcdef "
                + "ip=192.168.1.23 mac=aa:bb:cc:dd:ee:ff failed\n";
        ModuleLogAggregator.Result red = ModuleLogAggregator.aggregate(
                "modulex", "", "logcat", secrets);
        String shown = red.text();
        check(shown.contains("ModuleX"), "脱敏后仍保留模块匹配行");
        check(!shown.contains("ABC12345"), "序列号已脱敏");
        check(!shown.contains("192.168.1.23"), "IPv4 已脱敏");
        check(!shown.contains("aa:bb:cc:dd:ee:ff"), "MAC 已脱敏");
        check(!shown.contains("0123456789abcdef"), "Android ID 已脱敏");
        check(shown.contains("[REDACTED]") || shown.contains("[IP]") || shown.contains("[MAC]"),
                "脱敏应留下可见占位符");
        check(red.rawText().contains("ABC12345"), "原始文本仍供内部逻辑使用");
        String exported = red.exportText();
        check(exported.contains("已脱敏") && exported.contains("范围："), "导出文本应带脱敏与范围说明");
        check(!exported.contains("ABC12345") && !exported.contains("aa:bb:cc"), "导出内容不得泄露原文");

        RootBridge.reset();
        ModuleLogAggregator.Result noRun = ModuleLogAggregator.capture("modulex", "", "other");
        check(RootBridge.calls == 0 && !noRun.captureOk, "非法来源不得执行任何命令");

        RootBridge.reset();
        ModuleLogAggregator.Result noRun2 = ModuleLogAggregator.capture("", "", "logcat");
        check(RootBridge.calls == 0 && !noRun2.captureOk, "缺少过滤条件不得执行命令");

        System.out.println("ModuleLogAggregatorTest: " + checks + " 项通过");
    }

    private static int count(String text, String needle) {
        int n = 0, at = 0;
        while ((at = text.indexOf(needle, at)) >= 0) {
            n++;
            at += needle.length();
        }
        return n;
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }
}
