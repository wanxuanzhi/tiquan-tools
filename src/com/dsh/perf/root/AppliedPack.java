package com.dsh.perf.root;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 当前已启用能力包的本机记录：元数据 + 每一项修改前的旧值/基线摘要。
 *
 * <p>只用于本机回滚，随 SharedPreferences 存在应用私有目录。记录不包含脚本、
 * 不包含任意命令，也不保存 hosts 原文等外部文件内容（只保存 SHA-256 基线摘要）。
 * 回滚前仍会按白名单再次校验目标和类型。</p>
 *
 * <p>format 2 在 v1 的 prop.set / scheduler.set 基础上增加 hosts.add / mount.bind /
 * authorize.package 的 Change 以及可选 source 字段；format 1/2 旧记录仍可读。</p>
 *
 * <p>format 3 增加执行前本机快照的引用与元数据（snapshot）：快照目录
 * /data/adb/capability/&lt;packId&gt;/snapshot/、hosts 原始字节文件（root 0600）、
 * hosts 的模式/所有者/SELinux 上下文以及 mount.bind 源文件原始模式/上下文。
 * 原始 hosts 字节只保存在 root 0600 的单独文件里，绝不写入 SharedPreferences。</p>
 */
final class AppliedPack {
    static final int FORMAT = 3;
    static final int SNAPSHOT_FORMAT = 2;
    static final int LEGACY_FORMAT = 1;
    private static final int MAX_CHANGES = 64;
    private static final int MAX_VALUE_CHARS = 512;
    private static final Pattern ID = Pattern.compile("^[a-z][a-z0-9._-]{2,63}$");
    private static final Pattern VERSION = Pattern.compile("^[0-9]+(\\.[0-9]+){0,3}$");
    private static final Pattern PROP = Pattern.compile("^debug\\.[A-Za-z0-9_][A-Za-z0-9_.-]{0,79}$");
    private static final Pattern PROP_VALUE = Pattern.compile("^[A-Za-z0-9_.,:@/+\\-=]{0,96}$");
    private static final Pattern RO_VALUE = Pattern.compile("^[A-Za-z0-9_.,:@/+\\-=]{1,96}$");
    private static final Pattern SCHED = Pattern.compile(
            "^/sys/devices/system/cpu/cpu(?:[0-9]|[12][0-9]|3[01])/cpufreq/"
                    + "(?:scaling_governor|scaling_min_freq|scaling_max_freq)$"
                    + "|^/sys/class/kgsl/kgsl-3d0/(?:max_pwrlevel|min_pwrlevel)$");
    private static final Pattern GOV_VALUE = Pattern.compile("^[a-z][a-z0-9_-]{0,23}$");
    private static final Pattern NUM_VALUE = Pattern.compile("^[0-9]{1,12}$");
    private static final Pattern HASH = Pattern.compile("^[0-9a-f]{64}$");
    private static final Pattern HOSTS_TARGET = Pattern.compile("^/system/etc/hosts$");
    private static final Pattern PACKAGE =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$");
    private static final Pattern PERMISSION =
            Pattern.compile("^android\\.permission\\.[A-Z][A-Z0-9_]{1,79}$");
    private static final Pattern MOUNT_REMAINDER = Pattern.compile("^[A-Za-z0-9._/-]+$");
    private static final Pattern SNAPSHOT_MODE = Pattern.compile("^0?[0-7]{3,4}$");
    private static final Pattern SNAPSHOT_OWNER = Pattern.compile("^[0-9]{1,6}:[0-9]{1,6}$");
    private static final Pattern SNAPSHOT_CONTEXT = Pattern.compile("^[A-Za-z0-9_.:@+-]{1,120}$");
    private static final int MAX_BINDS = 8;

    static final class Change {
        final String type;
        final String target;
        final String oldValue;
        final String newValue;
        /** 附加信息：mount source / authorize permission / hosts 生成文件路径。 */
        final String source;

        Change(String type, String target, String oldValue, String newValue) {
            this(type, target, oldValue, newValue, "");
        }

        Change(String type, String target, String oldValue, String newValue, String source) {
            this.type = type == null ? "" : type;
            this.target = target == null ? "" : target;
            this.oldValue = oldValue == null ? "" : oldValue;
            this.newValue = newValue == null ? "" : newValue;
            this.source = source == null ? "" : source;
        }
    }

    /** mount.bind 源文件的原始模式/SELinux 上下文（用于回滚还原，不保存源文件内容）。 */
    static final class BindSnapshot {
        final String target;
        final String source;
        final String sourceMode;
        final String sourceContext;

        BindSnapshot(String target, String source, String sourceMode, String sourceContext) {
            this.target = target == null ? "" : target;
            this.source = source == null ? "" : source;
            this.sourceMode = sourceMode == null ? "" : sourceMode;
            this.sourceContext = sourceContext == null ? "" : sourceContext;
        }
    }

    /** 执行前快照的引用与元数据。hosts 原始字节在 hostsFile 指向的 root 0600 文件中。 */
    static final class Snapshot {
        final String dir;
        final String hostsFile;
        final String hostsSha256;
        final String hostsMode;
        final String hostsOwner;
        final String hostsContext;
        final List<BindSnapshot> binds;
        /** 应用前目标挂载状态基线；执行器只在目标未挂载时应用，因此恒为 true。 */
        final boolean targetUnmounted;

        Snapshot(String dir, String hostsFile, String hostsSha256, String hostsMode,
                 String hostsOwner, String hostsContext, List<BindSnapshot> binds) {
            this(dir, hostsFile, hostsSha256, hostsMode, hostsOwner, hostsContext, binds, true);
        }

        Snapshot(String dir, String hostsFile, String hostsSha256, String hostsMode,
                 String hostsOwner, String hostsContext, List<BindSnapshot> binds,
                 boolean targetUnmounted) {
            this.dir = dir == null ? "" : dir;
            this.hostsFile = hostsFile == null ? "" : hostsFile;
            this.hostsSha256 = hostsSha256 == null ? "" : hostsSha256;
            this.hostsMode = hostsMode == null ? "" : hostsMode;
            this.hostsOwner = hostsOwner == null ? "" : hostsOwner;
            this.hostsContext = hostsContext == null ? "" : hostsContext;
            this.binds = Collections.unmodifiableList(
                    binds == null ? new ArrayList<BindSnapshot>() : new ArrayList<BindSnapshot>(binds));
            this.targetUnmounted = targetUnmounted;
        }

        boolean hasHosts() {
            return hostsFile.length() > 0;
        }
    }

    final String packId;
    final String packName;
    final String packVersion;
    final String sha256;
    final String bootId;
    final long appliedAt;
    final List<Change> changes;
    final Snapshot snapshot;

    AppliedPack(String packId, String packName, String packVersion, String sha256,
                String bootId, long appliedAt, List<Change> changes) {
        this(packId, packName, packVersion, sha256, bootId, appliedAt, changes, null);
    }

    AppliedPack(String packId, String packName, String packVersion, String sha256,
                String bootId, long appliedAt, List<Change> changes, Snapshot snapshot) {
        this.packId = packId;
        this.packName = packName;
        this.packVersion = packVersion;
        this.sha256 = sha256 == null ? "" : sha256;
        this.bootId = bootId == null ? "" : bootId;
        this.appliedAt = appliedAt;
        this.changes = Collections.unmodifiableList(
                changes == null ? new ArrayList<Change>() : new ArrayList<Change>(changes));
        this.snapshot = snapshot;
    }

    String toJson() {
        try {
            JSONObject o = new JSONObject();
            // 没有快照的旧式记录仍按 format 2 序列化，确保旧读取方与既有测试语义不变。
            o.put("format", snapshot != null ? FORMAT : 2);
            o.put("packId", packId);
            o.put("packName", packName);
            o.put("packVersion", packVersion);
            o.put("sha256", sha256);
            o.put("bootId", bootId);
            o.put("appliedAt", appliedAt);
            JSONArray a = new JSONArray();
            for (Change c : changes) {
                JSONObject co = new JSONObject();
                co.put("type", c.type);
                co.put("target", c.target);
                co.put("oldValue", c.oldValue);
                co.put("newValue", c.newValue);
                if (c.source != null && c.source.length() > 0) co.put("source", c.source);
                a.put(co);
            }
            o.put("changes", a);
            if (snapshot != null) {
                JSONObject so = new JSONObject();
                so.put("format", SNAPSHOT_FORMAT);
                so.put("dir", snapshot.dir);
                so.put("targetUnmounted", snapshot.targetUnmounted);
                if (snapshot.hostsFile.length() > 0) {
                    so.put("hostsFile", snapshot.hostsFile);
                    so.put("hostsSha256", snapshot.hostsSha256);
                    so.put("hostsMode", snapshot.hostsMode);
                    so.put("hostsOwner", snapshot.hostsOwner);
                    so.put("hostsContext", snapshot.hostsContext);
                }
                JSONArray ba = new JSONArray();
                for (BindSnapshot b : snapshot.binds) {
                    JSONObject bo = new JSONObject();
                    bo.put("target", b.target);
                    bo.put("source", b.source);
                    bo.put("sourceMode", b.sourceMode);
                    bo.put("sourceContext", b.sourceContext);
                    ba.put(bo);
                }
                so.put("binds", ba);
                o.put("snapshot", so);
            }
            return o.toString();
        } catch (Throwable e) {
            return "";
        }
    }

    /** 解析失败返回 null；对目标类型/正则/取值做二次白名单校验。 */
    static AppliedPack fromJson(String json) {
        try {
            if (json == null || json.length() == 0) return null;
            JSONObject o = new JSONObject(json);
            int format = o.optInt("format", -1);
            if (format != FORMAT && format != 2 && format != LEGACY_FORMAT) return null;
            String id = o.getString("packId");
            String name = o.getString("packName");
            String version = o.getString("packVersion");
            String sha = o.optString("sha256", "");
            String boot = o.getString("bootId");
            long appliedAt = o.getLong("appliedAt");
            if (!ID.matcher(id).matches() || !VERSION.matcher(version).matches()) return null;
            if (name.length() == 0 || name.length() > 80 || hasControl(name)) return null;
            if (appliedAt <= 0L) return null;
            if (!safeText(boot, 160) || !safeText(sha, 64)) return null;
            JSONArray a = o.getJSONArray("changes");
            if (a.length() < 1 || a.length() > MAX_CHANGES) return null;
            List<Change> changes = new ArrayList<Change>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject c = a.getJSONObject(i);
                String type = c.getString("type");
                String target = c.getString("target");
                String old = c.getString("oldValue");
                String nw = c.getString("newValue");
                String source = c.optString("source", "");
                Change change = new Change(type, target, old, nw, source);
                if (!validChange(change, format, id)) return null;
                changes.add(change);
            }
            Snapshot snapshot = null;
            if (format == FORMAT) {
                Object raw = o.opt("snapshot");
                if (!(raw instanceof JSONObject)) return null;
                snapshot = parseSnapshot((JSONObject) raw);
                if (!validSnapshot(snapshot, id)) return null;
                boolean needsHosts = false;
                for (Change c : changes) {
                    if ("hosts.add".equals(c.type) || "mount.bind".equals(c.type)) needsHosts = true;
                }
                if (needsHosts && (snapshot == null || !snapshot.hasHosts())) return null;
            }
            return new AppliedPack(id, name, version, sha, boot, appliedAt, changes, snapshot);
        } catch (Throwable e) {
            return null;
        }
    }

    private static Snapshot parseSnapshot(JSONObject so) {
        try {
            String dir = so.getString("dir");
            String hostsFile = so.optString("hostsFile", "");
            String hostsSha = so.optString("hostsSha256", "");
            String hostsMode = so.optString("hostsMode", "");
            String hostsOwner = so.optString("hostsOwner", "");
            String hostsContext = so.optString("hostsContext", "");
            boolean targetUnmounted = so.optBoolean("targetUnmounted", true);
            List<BindSnapshot> binds = new ArrayList<BindSnapshot>();
            JSONArray ba = so.optJSONArray("binds");
            if (ba != null) {
                if (ba.length() > MAX_BINDS) return null;
                for (int i = 0; i < ba.length(); i++) {
                    JSONObject bo = ba.getJSONObject(i);
                    binds.add(new BindSnapshot(bo.getString("target"), bo.getString("source"),
                            bo.getString("sourceMode"), bo.getString("sourceContext")));
                }
            }
            return new Snapshot(dir, hostsFile, hostsSha, hostsMode, hostsOwner, hostsContext, binds,
                    targetUnmounted);
        } catch (Throwable e) {
            return null;
        }
    }

    /** 回滚前再次按白名单校验一条记录（按最新格式处理，并绑定到所属能力包 id）。 */
    static boolean validChange(Change c, String packId) {
        return c != null && validChange(c, FORMAT, packId);
    }

    private static boolean validChange(Change c, int format, String packId) {
        if (c == null || c.type == null || c.target == null) return false;
        if ("prop.set".equals(c.type)) {
            boolean debug = PROP.matcher(c.target).matches();
            boolean ro = SessionSpoofPolicy.isAllowedProp(c.target);
            if (!debug && !ro) return false;
            if (ro) {
                if (!c.newValue.equals(c.newValue.trim())
                        || !SessionSpoofPolicy.validValue(c.target, c.newValue)) return false;
                if (!RO_VALUE.matcher(c.oldValue).matches()) return false;
            } else {
                if (!PROP_VALUE.matcher(c.newValue).matches()) return false;
                if (!restorable(c.oldValue)) return false;
            }
            return restorable(c.oldValue);
        }
        if ("scheduler.set".equals(c.type)) {
            if (!SCHED.matcher(c.target).matches()) return false;
            if (!restorable(c.oldValue) || !restorable(c.newValue)) return false;
            if (c.target.endsWith("/scaling_governor")) {
                return GOV_VALUE.matcher(c.newValue).matches();
            }
            return NUM_VALUE.matcher(c.newValue).matches();
        }
        if (format < 2) return false;
        if ("hosts.add".equals(c.type)) {
            if (!HOSTS_TARGET.matcher(c.target).matches()) return false;
            if (!HASH.matcher(c.oldValue).matches() || !HASH.matcher(c.newValue).matches()) return false;
            return validCapabilityPath(c.source, packId, true);
        }
        if ("mount.bind".equals(c.type)) {
            if (!HOSTS_TARGET.matcher(c.target).matches()) return false;
            if (!HASH.matcher(c.oldValue).matches() || !HASH.matcher(c.newValue).matches()) return false;
            return validCapabilityPath(c.source, packId, false);
        }
        if ("authorize.package".equals(c.type)) {
            if (!PACKAGE.matcher(c.target).matches()) return false;
            if (!("true".equals(c.oldValue) || "false".equals(c.oldValue))) return false;
            if (!"true".equals(c.newValue)) return false;
            return PERMISSION.matcher(c.source).matches();
        }
        return false;
    }

    /** 校验快照引用/元数据：目录与 hosts 文件必须固定在本包 snapshot/ 下，模式/上下文严格白名单。 */
    static boolean validSnapshot(Snapshot s, String packId) {
        if (s == null || packId == null || !ID.matcher(packId).matches()) return false;
        if (!s.targetUnmounted) return false;
        String dir = "/data/adb/capability/" + packId + "/snapshot";
        if (!dir.equals(s.dir)) return false;
        boolean hasHosts = s.hostsFile.length() > 0;
        if (hasHosts) {
            if (!(dir + "/hosts.orig").equals(s.hostsFile)) return false;
            if (!HASH.matcher(s.hostsSha256).matches()) return false;
            if (!SNAPSHOT_MODE.matcher(s.hostsMode).matches()) return false;
            if (!SNAPSHOT_OWNER.matcher(s.hostsOwner).matches()) return false;
            if (!SNAPSHOT_CONTEXT.matcher(s.hostsContext).matches()) return false;
        } else if (s.hostsSha256.length() > 0 || s.hostsMode.length() > 0
                || s.hostsOwner.length() > 0 || s.hostsContext.length() > 0) {
            return false;
        }
        if (s.binds.size() > MAX_BINDS) return false;
        for (BindSnapshot b : s.binds) {
            if (b == null) return false;
            if (!HOSTS_TARGET.matcher(b.target).matches()) return false;
            if (!validCapabilityPath(b.source, packId, false)) return false;
            if (!SNAPSHOT_MODE.matcher(b.sourceMode).matches()) return false;
            if (!SNAPSHOT_CONTEXT.matcher(b.sourceContext).matches()) return false;
        }
        return true;
    }

    /**
     * 校验 source 位于 /data/adb/capability/&lt;packId&gt;/ 下、由受限字符组成且不含 ..。
     * hostsGenerated=true 时要求正是该包的 hosts 生成文件；false 时接受包目录下任意文件。
     */
    static boolean validCapabilityPath(String source, String packId, boolean hostsGenerated) {
        if (source == null || packId == null || packId.length() == 0) return false;
        String prefix = "/data/adb/capability/" + packId + "/";
        if (!source.startsWith(prefix)) return false;
        String remainder = source.substring(prefix.length());
        if (remainder.length() == 0 || remainder.contains("..")) return false;
        if (!MOUNT_REMAINDER.matcher(remainder).matches()) return false;
        String[] parts = remainder.split("/", -1);
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].length() == 0 || ".".equals(parts[i])) return false;
        }
        return !hostsGenerated || "hosts".equals(remainder);
    }

    private static boolean restorable(String s) {
        return s != null && s.length() <= MAX_VALUE_CHARS && !hasControl(s);
    }

    private static boolean safeText(String s, int max) {
        return s != null && s.length() <= max && !hasControl(s);
    }

    private static boolean hasControl(String s) {
        if (s == null) return true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7f) return true;
        }
        return false;
    }
}
