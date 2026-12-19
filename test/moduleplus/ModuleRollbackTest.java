package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 纯 JVM：最近一次安装记录的唯一判定、摘要与序列化。 */
public final class ModuleRollbackTest {
    private static int checks = 0;

    public static void main(String[] args) {
        ModuleRollback.ModuleRef a = ref("local.a", "1.0", true);
        ModuleRollback.ModuleRef b = ref("local.b", "2.0", false);
        ModuleRollback.ModuleRef c = ref("local.c", "3.0", true);

        List<ModuleRollback.ModuleRef> before = list(a, b);
        List<ModuleRollback.ModuleRef> after = list(a, b, c);

        ModuleRollback.Decision d = ModuleRollback.determineNewInstall(before, after);
        check(d.ok, "恰好新增一个模块时应可判定");
        check("local.c".equals(d.id), "应判定为新增的 local.c");
        check(d.message.length() > 0, "判定应带说明");

        ModuleRollback.Decision none = ModuleRollback.determineNewInstall(before, before);
        check(!none.ok, "无新增 id 时不得猜测");
        check(none.message.contains("不提供猜测式回滚"), "无新增时应明确不给猜测式回滚");
        check(none.id.isEmpty(), "失败时不应返回模块 id");

        // 更新/重装：同名模块版本变化不算新装，不能据此卸载。
        List<ModuleRollback.ModuleRef> updated = list(a, ref("local.b", "2.1", false));
        ModuleRollback.Decision upd = ModuleRollback.determineNewInstall(before, updated);
        check(!upd.ok, "仅版本变化不算新装");
        check(upd.message.contains("不提供猜测式回滚"), "更新场景应明确不给猜测式回滚");

        ModuleRollback.Decision many =
                ModuleRollback.determineNewInstall(before, list(a, b, c, ref("local.d", "1", true)));
        check(!many.ok, "多个新增 id 时不得猜测");
        check(many.message.contains("多个"), "多个新增应说明原因");

        ModuleRollback.Decision unknownBefore =
                ModuleRollback.determineNewInstall(null, after);
        check(!unknownBefore.ok, "安装前清单不可读时不得猜测");
        ModuleRollback.Decision unknownAfter =
                ModuleRollback.determineNewInstall(before, null);
        check(!unknownAfter.ok, "安装后清单不可读时不得猜测");

        // 安装前确实为空时，唯一新增仍可判定。
        ModuleRollback.Decision fromEmpty =
                ModuleRollback.determineNewInstall(new ArrayList<ModuleRollback.ModuleRef>(), list(c));
        check(fromEmpty.ok && "local.c".equals(fromEmpty.id), "空清单到唯一模块应可判定");

        // 非法或重复条目不会干扰判定。
        ModuleRollback.Decision dirty = ModuleRollback.determineNewInstall(
                list(a, ref("bad id", "1", true), a),
                list(a, ref("bad id", "1", true), c, a, c));
        check(dirty.ok && "local.c".equals(dirty.id), "非法/重复清单项应被忽略");

        String sum1 = ModuleRollback.summarize(before);
        String sum2 = ModuleRollback.summarize(list(b, a));
        check(sum1.equals(sum2), "摘要应与输入顺序无关");
        check(sum1.matches("^n=2;sha256=[0-9a-f]{64}$"), "摘要格式应为 n=数量;sha256=哈希");
        String sum3 = ModuleRollback.summarize(after);
        check(!sum1.equals(sum3), "条目变化后摘要应变化");
        check(!sum1.contains("local.a"), "摘要不应包含模块名/脚本正文");

        ModuleRollback.Record rec = ModuleRollback.createRecord(before, after, 1700000000000L);
        check(rec != null, "可唯一判定时应生成记录");
        check("local.c".equals(rec.id), "记录 id 错误");
        check(rec.installedAt == 1700000000000L, "记录时间错误");
        check(rec.beforeSummary.equals(sum1), "安装前摘要错误");
        check(rec.afterSummary.equals(sum3), "安装后摘要错误");

        ModuleRollback.Record round = ModuleRollback.Record.decode(rec.encode());
        check(round != null, "记录应可往返序列化");
        check("local.c".equals(round.id) && round.installedAt == rec.installedAt, "往返 id/时间丢失");
        check(round.beforeSummary.equals(rec.beforeSummary), "往返前摘要丢失");
        check(round.afterSummary.equals(rec.afterSummary), "往返后摘要丢失");

        check(ModuleRollback.Record.decode("") == null, "空串应解析失败");
        check(ModuleRollback.Record.decode("not-a-record") == null, "非法文本应解析失败");
        check(ModuleRollback.Record.decode(rec.encode().replace("local.c", "bad id")) == null,
                "非法 id 应解析失败");
        check(ModuleRollback.Record.decode(rec.encode().replace("1700000000000", "-1")) == null,
                "负时间应解析失败");
        check(ModuleRollback.Record.decode(rec.encode().replace("sha256=", "sha=")) == null,
                "摘要格式错误应解析失败");

        ModuleRollback.InstallOutcome noRecord =
                ModuleRollback.recordInstall(before, before, 1L);
        check(!noRecord.ok && noRecord.record == null, "无法判定时不应生成记录");
        check(noRecord.message.contains("不提供猜测式回滚"), "失败说明应明确");
        check(ModuleRollback.createRecord(before, before, 1L) == null, "无法判定时 createRecord 应为 null");

        ModuleRollback.InstallOutcome okRecord =
                ModuleRollback.recordInstall(before, after, 2L);
        check(okRecord.ok && okRecord.record != null, "可判定时应返回记录");
        check(ModuleRollback.isValidId("local.c"), "合法 id 应通过");
        check(!ModuleRollback.isValidId("../evil"), "路径穿越 id 应拒绝");
        check(!ModuleRollback.isValidId(""), "空 id 应拒绝");

        System.out.println("ModuleRollbackTest: " + checks + " 项通过");
    }

    private static ModuleRollback.ModuleRef ref(String id, String version, boolean enabled) {
        return new ModuleRollback.ModuleRef(id, version, enabled);
    }

    private static List<ModuleRollback.ModuleRef> list(ModuleRollback.ModuleRef... refs) {
        return new ArrayList<ModuleRollback.ModuleRef>(Arrays.asList(refs));
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }
}
