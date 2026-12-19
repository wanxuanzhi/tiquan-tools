package com.dsh.perf.root;

import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 受控真机复核入口：由 root 在私有 mount namespace 中用 app_process 加载本 APK，
 * 直接调用与界面相同的 CapabilityExecutor/CapabilityPack/AppliedPack 代码。
 *
 * <p>这不是导出的 Activity/Receiver/Service，也不会被界面调用；它只给验证脚本使用。
 * 不授予任何额外权限：调用者必须已经是 root，并且必须自己处于私有挂载命名空间。
 * 这里不写 App 偏好、不改 App 自身权限、不调用 pm grant/revoke。</p>
 */
public final class CapabilityVerifyMain {
    private static final String HOSTS = "/system/etc/hosts";

    private CapabilityVerifyMain() {}

    public static void main(String[] args) {
        int failed = 0;
        String packId = "";
        try {
            if (args == null || args.length < 2) {
                System.out.println("AEV_FATAL usage: CapabilityVerifyMain <pack.json> <hosts|mount>");
                System.exit(2);
                return;
            }
            String kind = args[1];
            String json = readTextFile(args[0]);
            CapabilityPack.Result parsed = CapabilityPack.parse(json, Build.VERSION.SDK_INT);
            if (!parsed.isValid() || parsed.pack == null) {
                System.out.println("AEV_FATAL invalid pack: " + errors(parsed.errors));
                System.exit(2);
                return;
            }
            CapabilityPack pack = parsed.pack;
            packId = pack.id;
            final CapabilityExecutor.Runner runner = directRunner();
            String id = firstLine(run(runner, "id", 8000));
            if (id == null || id.indexOf("uid=0") < 0) {
                System.out.println("AEV_FATAL not root in private namespace: " + id);
                System.exit(2);
                return;
            }
            HostState before = hostState(runner, HOSTS);
            HostState beforeSource = null;
            String source = "";
            String expectedHosts = null;
            if ("mount".equals(kind)) {
                for (CapabilityPack.Action action : pack.actions) {
                    if ("mount.bind".equals(action.type)) source = action.extra;
                }
                if (source.length() == 0) {
                    System.out.println("AEV_FATAL mount pack has no source");
                    System.exit(2);
                    return;
                }
                beforeSource = hostState(runner, source);
                expectedHosts = readText(runner, "cat " + q(source));
            } else {
                StringBuilder entries = new StringBuilder();
                for (CapabilityPack.Action action : pack.actions) {
                    if ("hosts.add".equals(action.type)) {
                        entries.append(action.target).append(" ").append(action.value).append("\n");
                    }
                }
                expectedHosts = entries.toString();
            }

            CapabilityExecutor.Outcome applied = CapabilityExecutor.apply(pack, runner);
            boolean ok = applied != null && applied.ok;
            failed += check(ok, "apply", applied == null ? "null" : oneLine(applied.message));
            if (ok) {
                String idLine = firstLine(run(runner, "id", 8000));
                String snapshotDir = CapabilityExecutor.snapshotDir(packId);
                String snapshotFile = snapshotDir + "/hosts.orig";
                String snapMeta = firstLine(run(runner, "stat -c '%a %u:%g' " + q(snapshotDir), 8000));
                String fileMeta = firstLine(run(runner, "stat -c '%a %u:%g' " + q(snapshotFile), 8000));
                failed += check("700 0:0".equals(trim(snapMeta)), "snapshot_dir_0700", trim(snapMeta));
                failed += check("600 0:0".equals(trim(fileMeta)), "snapshot_file_0600", trim(fileMeta));
                String snapshotHash = sha(runner, snapshotFile);
                failed += check(before != null && before.sha != null && before.sha.equals(snapshotHash),
                        "snapshot_original_bytes", "before=" + shaVal(before) + " snapshot=" + snapshotHash);

                String nowHosts = readText(runner, "cat " + HOSTS);
                failed += check(nowHosts != null && expectedHosts != null
                                && nowHosts.contains(expectedHosts.trim()),
                        "apply_readback", "hosts_contains_expected=" + (nowHosts != null
                                && expectedHosts != null && nowHosts.contains(expectedHosts.trim())));
                // /data 的挂载源在 mountinfo 里可能显示为 /adb/capability/...；
                // 用本包唯一 id 匹配，避免把宿主路径表示差异误判成未挂载。
                String mountSource = mountSource(runner, packId);
                failed += check(mountSource != null && mountSource.contains(packId),
                        "apply_mount_source", String.valueOf(mountSource));
                if ("mount".equals(kind)) {
                    failed += check(nowHosts != null && nowHosts.equals(readText(runner, "cat " + q(source))),
                            "apply_bind_readback", "hosts_equals_source");
                }

                AppliedPack record = new AppliedPack(pack.id, pack.name, pack.version,
                        pack.sha256, CapabilityExecutor.bootId(), System.currentTimeMillis(),
                        applied.changes, applied.snapshot);
                CapabilityExecutor.Outcome rolled = CapabilityExecutor.rollback(record, runner);
                failed += check(rolled != null && rolled.ok, "rollback",
                        rolled == null ? "null" : oneLine(rolled.message));
                if (rolled != null && rolled.report != null) {
                    failed += check(rolled.report.count(CapabilityReport.FAIL) == 0,
                            "rollback_no_fail", "fail=" + rolled.report.count(CapabilityReport.FAIL));
                    failed += check(rolled.report.count(CapabilityReport.WARN) == 0,
                            "rollback_no_warn", "warn=" + rolled.report.count(CapabilityReport.WARN));
                }

                HostState after = hostState(runner, HOSTS);
                failed += check(after != null && before != null && after.sameAs(before),
                        "hosts_baseline_equal", before == null ? "null" : before.text()
                                + " -> " + (after == null ? "null" : after.text()));
                failed += check(mountSource(runner, null) == null,
                        "post_rollback_unmounted", String.valueOf(mountSource(runner, null)));
                if (beforeSource != null) {
                    HostState afterSource = hostState(runner, source);
                    failed += check(afterSource != null && afterSource.sameAs(beforeSource),
                            "bind_source_restored", beforeSource.text() + " -> "
                                    + (afterSource == null ? "null" : afterSource.text()));
                }
                if (applied.snapshot != null) {
                    failed += check(applied.snapshot.hostsSha256.equals(before == null ? "" : before.sha),
                            "snapshot_hash_metadata", before == null ? "null" : before.sha);
                }
            }
            System.out.println("AEV_SUMMARY fail=" + failed);
            if (failed > 0) System.exit(1);
        } catch (Throwable t) {
            System.out.println("AEV_FATAL " + t.getClass().getSimpleName() + ": " + oneLine(t.getMessage()));
            System.out.println("AEV_SUMMARY fail=" + (failed + 1));
            System.exit(1);
        }
    }

    private static int check(boolean ok, String item, String detail) {
        System.out.println("AEV_RESULT " + item + " " + (ok ? "PASS" : "FAIL") + " " + safe(detail));
        return ok ? 0 : 1;
    }

    private static final class HostState {
        final String sha;
        final String mode;
        final String owner;
        final String context;

        HostState(String sha, String mode, String owner, String context) {
            this.sha = sha == null ? "" : sha;
            this.mode = mode == null ? "" : mode;
            this.owner = owner == null ? "" : owner;
            this.context = context == null ? "" : context;
        }

        boolean sameAs(HostState o) {
            return o != null && sha.equals(o.sha) && mode.equals(o.mode)
                    && owner.equals(o.owner) && context.equals(o.context);
        }

        String text() {
            return "sha=" + sha + " mode=" + mode + " owner=" + owner + " ctx=" + context;
        }
    }

    private static HostState hostState(CapabilityExecutor.Runner runner, String path) {
        String sha = sha(runner, path);
        String meta = firstLine(run(runner, "stat -c '%a %u:%g %C' " + q(path), 8000));
        if (meta == null) return new HostState(sha, "", "", "");
        String[] p = trim(meta).split("\\s+", 3);
        return new HostState(sha, p.length > 0 ? p[0] : "",
                p.length > 1 ? p[1] : "", p.length > 2 ? p[2] : "");
    }

    private static String sha(CapabilityExecutor.Runner runner, String path) {
        String line = firstLine(run(runner, "sha256sum " + q(path), 8000));
        if (line == null) return null;
        int sp = line.indexOf(' ');
        return sp > 0 ? line.substring(0, sp) : line;
    }

    private static String mountSource(CapabilityExecutor.Runner runner, String expectedSource) {
        String all = readText(runner, "cat /proc/self/mountinfo");
        if (all == null) return null;
        for (String line : all.split("\n")) {
            if (line.indexOf(" /system/etc/hosts ") < 0) continue;
            if (expectedSource == null || line.indexOf(expectedSource) >= 0) return line;
        }
        return null;
    }

    private static String errors(List<String> errors) {
        StringBuilder sb = new StringBuilder();
        if (errors != null) {
            for (String e : errors) {
                if (sb.length() > 0) sb.append("; ");
                sb.append(e);
            }
        }
        return sb.toString();
    }

    private static String readTextFile(String path) throws Exception {
        InputStream in = new FileInputStream(path);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }

    private static String readText(CapabilityExecutor.Runner runner, String script) {
        Result r = run(runner, script, 12000);
        return r.ok ? r.out : null;
    }

    private static String firstLine(Result r) {
        if (r == null || !r.ok || r.out == null) return null;
        String s = r.out;
        int n = s.indexOf('\n');
        return trim(n >= 0 ? s.substring(0, n) : s);
    }

    private static Result run(CapabilityExecutor.Runner runner, String script, long timeoutMs) {
        try {
            CapabilityExecutor.Result r = runner.run(script, (int) timeoutMs, false);
            return new Result(r != null && r.ok(), r == null ? "" : r.out);
        } catch (Throwable t) {
            return new Result(false, "");
        }
    }

    private static final class Result {
        final boolean ok;
        final String out;
        Result(boolean ok, String out) { this.ok = ok; this.out = out == null ? "" : out; }
    }

    /**
     * 直连 Runner：调用者已经是 root 且已在私有 mount namespace 中，绝不再嵌套 su，
     * 否则 su 的额外进程/命名空间会破坏受控隔离。命令模板仍由 CapabilityExecutor 生成。
     */
    private static CapabilityExecutor.Runner directRunner() {
        return new CapabilityExecutor.Runner() {
            public CapabilityExecutor.Result run(String script, int timeoutMs, boolean once) {
                Process p = null;
                Thread reader = null;
                final ByteArrayOutputStream out = new ByteArrayOutputStream();
                try {
                    p = new ProcessBuilder("/system/bin/sh", "-c", script)
                            .redirectErrorStream(true).start();
                    final InputStream in = p.getInputStream();
                    reader = new Thread(new Runnable() {
                        public void run() {
                            byte[] buf = new byte[4096];
                            try {
                                int n;
                                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                            } catch (Throwable ignored) {}
                        }
                    }, "aev-reader");
                    reader.setDaemon(true);
                    reader.start();
                    long end = System.currentTimeMillis() + Math.max(1000L, timeoutMs);
                    boolean exited = false;
                    while (System.currentTimeMillis() < end) {
                        try {
                            p.exitValue();
                            exited = true;
                            break;
                        } catch (IllegalThreadStateException ignored) {
                            TimeUnit.MILLISECONDS.sleep(20L);
                        }
                    }
                    if (!exited) {
                        p.destroy();
                        try { p.waitFor(1000L, TimeUnit.MILLISECONDS); } catch (Throwable ignored) {}
                        reader.join(500L);
                        return new CapabilityExecutor.Result(-1, out.toString(), true);
                    }
                    reader.join(1000L);
                    return new CapabilityExecutor.Result(p.exitValue(), out.toString(), false);
                } catch (Throwable t) {
                    if (p != null) {
                        try { p.destroy(); } catch (Throwable ignored) {}
                    }
                    return new CapabilityExecutor.Result(-1, out.toString(), false);
                }
            }
        };
    }

    private static String shaVal(HostState s) {
        return s == null || s.sha == null ? "" : s.sha;
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    private static String oneLine(String s) {
        if (s == null) return "";
        return s.replace('\n', ' ').replace('\r', ' ').trim();
    }

    private static String safe(String s) {
        String v = oneLine(s);
        return v.length() > 300 ? v.substring(0, 300) + "…" : v;
    }

    private static String q(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "'\\''") + "'";
    }
}
