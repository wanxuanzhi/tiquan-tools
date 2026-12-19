package com.dsh.perf.root;

import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 能力包执行/回滚的基线对比报告。只保存哈希、模式、所有者、SELinux 上下文、挂载/授权
 * 状态与错误摘要；不保存 hosts 原始字节，属性/调度值在脱敏文本中只显示哈希。
 */
final class CapabilityReport {
    static final String OK = "OK";
    static final String RESTORED = "RESTORED";
    static final String SKIPPED = "SKIPPED";
    static final String WARN = "WARN";
    static final String FAIL = "FAIL";

    private static final int MAX_FIELD = 600;
    private static final int MAX_TEXT = 24000;

    static final class Row {
        final String phase;
        final String target;
        final String before;
        final String after;
        final String status;
        final String note;
        final String beforeSafe;
        final String afterSafe;

        Row(String phase, String target, String before, String after, String status, String note,
            String beforeSafe, String afterSafe) {
            this.phase = phase == null ? "" : phase;
            this.target = target == null ? "" : target;
            this.before = before == null ? "" : before;
            this.after = after == null ? "" : after;
            this.status = status == null ? FAIL : status;
            this.note = note == null ? "" : note;
            this.beforeSafe = beforeSafe == null ? this.before : beforeSafe;
            this.afterSafe = afterSafe == null ? this.after : afterSafe;
        }
    }

    final String operation;
    final String packId;
    final long time;
    private final List<Row> rows = new ArrayList<Row>();
    private final List<String> warnings = new ArrayList<String>();
    private boolean ok = true;

    CapabilityReport(String operation, String packId, long time) {
        this.operation = operation == null ? "" : operation;
        this.packId = packId == null ? "" : packId;
        this.time = time;
    }

    Row add(String phase, String target, String before, String after, String status, String note) {
        return add(phase, target, before, after, status, note, null, null);
    }

    Row add(String phase, String target, String before, String after, String status, String note,
            String beforeSafe, String afterSafe) {
        Row r = new Row(phase, target, before, after, status, note, beforeSafe, afterSafe);
        rows.add(r);
        if (FAIL.equals(r.status) || WARN.equals(r.status)) ok = false;
        if (WARN.equals(r.status) && r.note.length() > 0) warnings.add(clean(r.note, 400));
        return r;
    }

    void setOk(boolean value) {
        this.ok = value;
    }

    boolean ok() {
        return ok;
    }

    int count(String status) {
        int n = 0;
        for (Row r : rows) if (r.status.equals(status)) n++;
        return n;
    }

    int rowCount() {
        return rows.size();
    }

    List<Row> rows() {
        return rows;
    }

    List<String> warnings() {
        return warnings;
    }

    String toText() {
        return render(false);
    }

    /** 脱敏文本：属性/调度原值由调用方以哈希形式写入，hosts 只保留哈希/模式/上下文。 */
    String toDiagnosticText() {
        return render(true);
    }

    private String render(boolean safe) {
        StringBuilder sb = new StringBuilder();
        sb.append(safe ? "能力包诊断报告（脱敏）" : "能力包执行/回滚报告").append('\n');
        sb.append("操作：").append(clean(operation, 32)).append('\n');
        sb.append("能力包：").append(clean(packId, 80)).append('\n');
        sb.append("时间：").append(formatTime(time)).append('\n');
        int fail = count(FAIL);
        int warn = count(WARN);
        boolean bad = !ok || fail > 0 || warn > 0;
        sb.append("结论：").append(bad ? "存在警告或失败，不能声称完全还原" : "完成").append('\n');
        sb.append("统计：OK ").append(count(OK))
                .append("，RESTORED ").append(count(RESTORED))
                .append("，SKIPPED ").append(count(SKIPPED))
                .append("，WARN ").append(warn)
                .append("，FAIL ").append(fail).append('\n');
        boolean rollback = operation.contains("rollback");
        String beforeLabel = rollback ? "基线: " : "执行前: ";
        String afterLabel = rollback ? "回滚后: " : "执行后: ";
        String phase = null;
        for (Row r : rows) {
            if (!r.phase.equals(phase)) {
                phase = r.phase;
                sb.append('[').append(clean(phase, 40)).append("]\n");
            }
            sb.append("  ").append(r.status).append(" | ").append(clean(r.target, 200)).append('\n');
            sb.append("      ").append(beforeLabel)
                    .append(safe ? clean(r.beforeSafe, MAX_FIELD) : clean(r.before, MAX_FIELD)).append('\n');
            sb.append("      ").append(afterLabel)
                    .append(safe ? clean(r.afterSafe, MAX_FIELD) : clean(r.after, MAX_FIELD)).append('\n');
            if (r.note.length() > 0) {
                sb.append("      说明: ").append(clean(r.note, 400)).append('\n');
            }
        }
        if (!warnings.isEmpty()) {
            sb.append("警告：\n");
            for (String w : warnings) sb.append("  - ").append(clean(w, 400)).append('\n');
        }
        if (safe) {
            sb.append("说明：本报告已脱敏，不包含 hosts 原始字节、属性/调度原值或令牌；仅保留哈希、模式、上下文、状态与错误摘要。\n");
        }
        if (sb.length() > MAX_TEXT) sb.setLength(MAX_TEXT);
        return sb.toString();
    }

    /** 属性/调度值在诊断中的脱敏形式。 */
    static String redactValue(String value) {
        if (value == null) return "?";
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            byte[] h = d.digest(value.getBytes("UTF-8"));
            StringBuilder b = new StringBuilder();
            int n = Math.min(12, h.length);
            for (int i = 0; i < n; i++) {
                int v = h[i] & 0xff;
                if (v < 16) b.append('0');
                b.append(Integer.toHexString(v));
            }
            return "sha256:" + b + "…";
        } catch (Throwable e) {
            return "sha256:?";
        }
    }

    private static String formatTime(long t) {
        try {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(t));
        } catch (Throwable e) {
            return String.valueOf(t);
        }
    }

    private static String clean(String s, int max) {
        if (s == null) return "";
        int limit = Math.min(s.length(), max);
        StringBuilder b = new StringBuilder(limit);
        for (int i = 0; i < limit; i++) {
            char c = s.charAt(i);
            b.append(c < 0x20 || c == 0x7f ? '?' : c);
        }
        return b.toString();
    }
}
