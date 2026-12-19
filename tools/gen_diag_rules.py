#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成提权tools本地日志诊断规则矩阵 assets/diag/rules.tsv。

输出为 8 列 TSV，无表头、无空行：
id category cause priority regex keywords advice next

规则内容为项目独立整理，依据公开 Android/kernel 日志语义，仅用于本地离线匹配。
用法：python3 tools/gen_diag_rules.py
"""

from collections import Counter
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "assets" / "diag" / "rules.tsv"

CATEGORIES = {
    "dmesg", "logcat", "selinux", "exit", "mount",
    "permission", "engine", "patch", "su", "module",
}
CAUSES = {
    "OFFSET", "SYMBOL", "SELINUX", "FIXED", "PERM",
    "DRIVER", "MOUNT", "PATCH_CONFLICT", "VENDOR",
}

RULES = []


def add(category, cause, priority, regex, keywords, advice, nxt):
    RULES.append({
        "id": "",
        "category": category,
        "cause": cause,
        "priority": priority,
        "regex": regex,
        "keywords": keywords,
        "advice": advice,
        "next": nxt,
    })


def group(category, cause, priority, items, advice, nxt):
    """items: [(regex, keywords)] 或 [(regex, keywords, priority)]。"""
    for item in items:
        if len(item) == 2:
            regex, keywords = item
            p = priority
        elif len(item) == 3:
            regex, keywords, p = item
        else:
            raise ValueError("bad item: %r" % (item,))
        add(category, cause, p, regex, keywords, advice, nxt)


# ---------------------------------------------------------------------------
# SELinux
# ---------------------------------------------------------------------------

def _selinux_advice(cls, perm):
    if perm in {"open", "openat"}:
        return ("先只读确认被拒路径与对象上下文，再核对 %s 类 open 权限，保持 enforcing "
                "并按最小权限修订策略。" % cls)
    if perm in {"sys_admin", "sys_module", "sys_ptrace", "dac_override",
                "dac_read_search", "net_admin"}:
        return ("先只读确认调用方与 %s capability 需求，再核对是否存在更小的替代权限，"
                "保持 enforcing。" % perm)
    if perm == "setenforce":
        return ("先只读确认当前 enforcing 状态与调用进程，再核对 security 类 setenforce 权限，"
                "保持 enforcing 不做全局放行。")
    if perm == "mount":
        return ("先只读核对挂载点、文件系统类型与上下文，再检查 filesystem 类 mount 权限，"
                "备份后做最小策略修订。")
    if perm == "ptrace":
        return ("先只读确认被调试进程与 uid，再核对 process 类 ptrace 权限是否需要，"
                "保持 enforcing 并按最小权限处理。")
    return ("先只读确认 %s 对象与 scontext/tcontext，再核对 %s 权限需求，保持 enforcing "
            "并按最小权限修订策略。" % (cls, perm))


def _selinux_next(cls, perm):
    return ("先保存完整 avc 行|核对 %s 目标与 scontext/tcontext|检查已有 allow 规则|"
            "按最小权限修订策略|复测并回读" % cls)


def build_selinux():
    matrix = [
        # target, permission, regex alternation, priority
        ("file", "open", "open|openat", 4),
        ("file", "read", "read", 3),
        ("file", "write", "write", 4),
        ("file", "execute", "execute", 5),
        ("file", "execute_no_trans", "execute_no_trans", 4),
        ("file", "ioctl", "ioctl", 4),
        ("file", "unlink", "unlink", 4),
        ("file", "getattr", "getattr", 3),
        ("file", "create", "create", 4),

        ("dir", "open", "open|openat", 4),
        ("dir", "read", "read", 3),
        ("dir", "write", "write", 4),
        ("dir", "search", "search", 3),
        ("dir", "getattr", "getattr", 3),
        ("dir", "create", "create", 4),
        ("dir", "unlink", "unlink", 4),

        ("process", "ptrace", "ptrace", 5),
        ("process", "signal", "signal", 4),
        ("process", "getattr", "getattr", 3),
        ("process", "dyntransition", "dyntransition", 4),

        ("unix_stream_socket", "connect", "connect", 4),
        ("unix_stream_socket", "read", "read", 3),
        ("unix_stream_socket", "write", "write", 4),
        ("unix_stream_socket", "ioctl", "ioctl", 4),
        ("unix_stream_socket", "getattr", "getattr", 3),

        ("binder", "call", "call", 4),
        ("binder", "transfer", "transfer", 4),
        ("binder", "ioctl", "ioctl", 4),
        ("binder", "read", "read", 3),
        ("binder", "write", "write", 4),

        ("sysfs", "read", "read", 3),
        ("sysfs", "write", "write", 4),
        ("sysfs", "open", "open|openat", 3),
        ("sysfs", "getattr", "getattr", 3),

        ("property", "read", "read", 3),
        ("property", "write", "write", 4),
        ("property", "set", "set", 4),
        ("property", "getattr", "getattr", 3),

        ("service", "find", "find", 3),
        ("service", "add", "add", 4),
        ("service", "list", "list", 3),

        ("filesystem", "mount", "mount", 5),
        ("filesystem", "remount", "remount", 5),
        ("filesystem", "unmount", "unmount", 4),
        ("filesystem", "getattr", "getattr", 3),

        ("capability", "sys_admin", "sys_admin", 5),
        ("capability", "sys_module", "sys_module", 5),
        ("capability", "sys_ptrace", "sys_ptrace", 5),
        ("capability", "dac_override", "dac_override", 5),
        ("capability", "dac_read_search", "dac_read_search", 4),
        ("capability", "net_admin", "net_admin", 4),

        ("security", "setenforce", "setenforce", 5),
        ("security", "setcurrent", "setcurrent", 4),
        ("security", "setbool", "setbool", 4),
        ("security", "load_policy", "load_policy", 5),
        ("security", "check_context", "check_context", 4),

        ("packet_socket", "send", "send", 4),
        ("packet_socket", "receive", "receive", 4),
        ("packet_socket", "create", "create", 4),
        ("packet_socket", "ioctl", "ioctl", 4),

        ("fd", "use", "use", 4),

        ("lnk_file", "read", "read", 3),
        ("lnk_file", "getattr", "getattr", 3),

        ("sock_file", "read", "read", 3),
        ("sock_file", "write", "write", 4),
        ("sock_file", "unlink", "unlink", 4),

        ("kernel", "module_load", "module_load", 5),
        ("kernel", "module_request", "module_request", 5),
        ("kernel", "syslog", "syslog", 4),

        ("kmem", "read", "read", 5),
        ("kmem", "write", "write", 5),

        ("key", "read", "read", 3),
        ("key", "write", "write", 4),
        ("key", "search", "search", 3),
    ]
    for cls, perm, alt, prio in matrix:
        regex = r"avc: denied \{ (?:" + alt + r") \}.*tclass=" + cls + r"\b"
        keywords = "avc: denied|%s|tclass=%s" % (perm, cls)
        add("selinux", "SELINUX", prio, regex, keywords,
            _selinux_advice(cls, perm), _selinux_next(cls, perm))

    avc = r"avc: denied \{ [^}]+ \}.*"
    generic_advice = ("先只读保存完整 avc 行，核对调用进程、目标上下文与缺失权限，"
                      "保持 enforcing 并按最小权限修订策略。")
    generic_next = "先保存完整 avc 行|核对 scontext 与 tcontext|检查已有 allow 规则|按最小权限修订策略|复测并回读"
    domain_advice = ("先只读确认拒绝来自哪个域与进程，核对是否需要放行或是否用错标签，"
                     "保持 enforcing 并先备份策略。")
    domain_next = "先保存完整 avc 行|确认 comm 与 scontext|检查该域最小所需权限|备份后修订策略|复测并回读"

    for comm, prio in [
        ("ksud", 5), ("su", 5), ("magisk", 5), ("sh", 4), ("init", 4),
        ("adbd", 4), ("system_server", 4), ("installd", 4), ("vold", 4), ("zygote", 4),
    ]:
        add("selinux", "SELINUX", prio, avc + r'comm="' + comm + r'"',
            "avc: denied|comm=%s|SELinux" % comm, domain_advice, domain_next)

    for sctx, prio in [
        ("u:r:untrusted_app:s0", 3), ("u:r:priv_app:s0", 3), ("u:r:shell:s0", 4),
        ("u:r:su:s0", 5), ("u:r:ksu:s0", 5), ("u:r:init:s0", 4),
        ("u:r:adbd:s0", 4), ("u:r:system_server:s0", 4),
    ]:
        add("selinux", "SELINUX", prio, avc + r"scontext=" + sctx,
            "avc: denied|scontext=%s|SELinux" % sctx, domain_advice, domain_next)

    add("selinux", "SELINUX", 5, avc + r'name="kallsyms"',
        'avc: denied|name="kallsyms"|kallsyms|SELinux',
        "先只读确认读取 kallsyms 的调用方与用途，优先使用合法公开接口，"
        "保持 enforcing 并核对最小权限。",
        "先保存完整 avc 行|核对读取 kallsyms 的进程|确认是否有合法替代接口|按最小权限修订策略|复测并回读")
    add("selinux", "SELINUX", 5, avc + r'name="modules"',
        'avc: denied|name="modules"|/proc/modules|SELinux',
        "先只读确认访问 /proc/modules 的调用方，核对模块状态查询是否必须，"
        "保持 enforcing 并按最小权限处理。",
        "先保存完整 avc 行|确认查询模块的进程|检查已有 allow 规则|按最小权限修订策略|复测并回读")
    add("selinux", "SELINUX", 5, avc + r'name="su"',
        'avc: denied|name="su"|execute|SELinux',
        "先只读核对 su 路径、属主与文件上下文，确认调用方确有执行需求，"
        "保持 enforcing 并按最小权限修订策略。",
        "先保存完整 avc 行|核对 su 路径与上下文|确认调用方与授权|备份后按最小权限修订策略|复测并回读")
    add("selinux", "SELINUX", 4, avc + r'path="/data/adb',
        'avc: denied|/data/adb|SELinux',
        "先只读核对 /data/adb 下目标路径的标签与属主，确认访问是否必要，"
        "保持 enforcing 并按最小权限修订策略。",
        "先保存完整 avc 行|核对 /data/adb 目标路径|检查文件标签与属主|备份后按最小权限修订策略|复测并回读")
    add("selinux", "SELINUX", 4, avc + r'name="module\.prop"',
        'avc: denied|module.prop|SELinux',
        "先只读核对 module.prop 的位置、标签与读取方，确认模块元数据访问是否必要，"
        "保持 enforcing 并按最小权限处理。",
        "先保存完整 avc 行|核对 module.prop 路径与标签|确认读取方|备份后按最小权限修订策略|复测并回读")
    add("selinux", "SELINUX", 4, avc + r'tclass=property.*name="ro\.debuggable"',
        'avc: denied|ro.debuggable|tclass=property|SELinux',
        "先只读确认读取 ro.debuggable 的进程与用途，优先使用公开 API，"
        "保持 enforcing 并核对 property 类最小权限。",
        "先保存完整 avc 行|确认读取属性的进程|检查是否有公开 API 可替代|按最小权限修订策略|复测并回读")
    add("selinux", "SELINUX", 5, avc + r'tclass=file.*name="kcore"',
        'avc: denied|name="kcore"|tclass=file|SELinux',
        "先只读确认访问 /proc/kcore 的进程与调试需求，评估是否为必要调试场景，"
        "保持 enforcing 并避免扩大全局策略。",
        "先保存完整 avc 行|确认访问 kcore 的进程|核对是否为必要调试|备份后按最小权限修订策略|复测并回读")

    add("selinux", "SELINUX", 3, r"avc: denied.*permissive=1",
        "avc: denied|permissive=1|SELinux",
        "当前 AVC 记录为 permissive 期间产生，仅作审计线索，不代表策略已放行，"
        "保持 enforcing 并核对缺失规则。",
        "先保存完整 avc 行|确认当前 enforcing 状态|核对缺失的 allow 规则|修订策略后保持 enforcing|复测并回读")
    add("selinux", "SELINUX", 2, r"avc: denied.*audit_lost=\d+",
        "avc: denied|audit_lost|SELinux",
        "先只读保存 avc 行并记录 audit_lost，说明审计有丢失，需缩小复现场景后再判断缺失规则。",
        "先保存完整 avc 行与 audit_lost|减少复现操作|核对 scontext 与 tcontext|按最小权限修订策略|复测并回读")
    add("selinux", "SELINUX", 3, r"SELinux: avc: denied",
        "SELinux: avc: denied|avc: denied|SELinux",
        "先只读保存 dmesg 中的完整 avc 行，核对 scontext 与 tcontext 后按最小权限修订策略。",
        "先保存完整 avc 行|核对 scontext 与 tcontext|检查已有 allow 规则|按最小权限修订策略|复测并回读")
    add("selinux", "SELINUX", 3, r"type=1400 audit.*avc: denied",
        "type=1400|audit|avc: denied|SELinux",
        "先只读保存完整审计记录，结合 comm、scontext 与 tclass 判断缺失权限，再按最小权限修订策略。",
        "先保存完整审计行|核对 comm 与 scontext|检查已有 allow 规则|按最小权限修订策略|复测并回读")
    add("selinux", "SELINUX", 5, r"setenforce [^\n]*(?:Permission denied|Operation not permitted)",
        "setenforce|Permission denied|Operation not permitted|SELinux",
        "先只读确认当前 enforcing 状态与调用进程，不要通过全局放宽策略来规避，"
        "按最小权限修订策略。",
        "先保存 setenforce 报错|核对当前 enforcing 状态|确认调用进程权限|备份后按最小权限修订策略|复测并回读")
    add("selinux", "SELINUX", 4, r"selinux_android_restorecon.*(?:failed|Permission denied)",
        "selinux_android_restorecon|failed|SELinux",
        "先只读确认 restorecon 的目标路径、上下文与失败点，核对标签是否应恢复，"
        "备份后再做最小修正。",
        "先保存完整报错|核对目标路径与当前标签|检查上下文定义|备份后修正标签|复测并回读")
    add("selinux", "SELINUX", 3, r"restorecon.*(?:failed|Permission denied)",
        "restorecon|failed|Permission denied|SELinux",
        "先只读确认 restorecon 的目标路径与当前标签，核对上下文定义，备份后再做最小修正。",
        "先保存完整报错|核对目标路径与当前标签|检查上下文定义|备份后修正标签|复测并回读")
    add("selinux", "SELINUX", 4, r"(?:load_policy|LoadPolicy).*failed",
        "load_policy|LoadPolicy|failed|SELinux",
        "先只读确认策略加载失败的具体行与策略文件来源，备份当前策略后再核对格式与版本。",
        "先保存完整报错|核对策略文件来源与版本|检查策略格式|备份当前策略后单次复测|回读日志确认")
    add("selinux", "SELINUX", 4, r"selinuxfs.*(?:Permission denied|failed)",
        "selinuxfs|Permission denied|failed|SELinux",
        "先只读确认访问 selinuxfs 的进程与具体节点，核对是否存在公开接口，保持 enforcing 并按最小权限处理。",
        "先保存完整报错|确认访问 selinuxfs 的进程|核对是否有公开接口|按最小权限修订策略|复测并回读")


# ---------------------------------------------------------------------------
# dmesg（内核日志）
# ---------------------------------------------------------------------------

def build_dmesg():
    n_symbol = "先保存 dmesg 报错行|核对当前内核版本与 kallsyms|检查模块 vermagic 与符号表|换用匹配当前 boot 的模块|复测并回读 dmesg"
    group("dmesg", "SYMBOL", 4, [
        (r"Unknown symbol [A-Za-z0-9_]+", "Unknown symbol|module|symbol"),
        (r"Unknown symbol .*\(err -2\)", "Unknown symbol|err -2|module"),
        (r"no symbol version for [A-Za-z0-9_]+", "no symbol version|module|symbol"),
        (r"disagrees about version of symbol [A-Za-z0-9_]+", "disagrees about version of symbol|module_layout|symbol"),
        (r"unresolved symbol [A-Za-z0-9_]+", "unresolved symbol|module|symbol"),
        (r"[Ff]ailed to resolve symbol [A-Za-z0-9_]+", "failed to resolve symbol|module|symbol"),
        (r"cannot resolve symbol [A-Za-z0-9_]+", "cannot resolve symbol|module|symbol"),
        (r"undefined symbol [A-Za-z0-9_]+", "undefined symbol|module|symbol"),
        (r"kallsyms_lookup_name.*(?:not found|not exported|not available)", "kallsyms_lookup_name|not found|kallsyms"),
        (r"symbol [A-Za-z0-9_]+ not found", "symbol not found|module|symbol"),
        (r"no symbol table", "no symbol table|module|symbol"),
        (r"Unknown relocation", "Unknown relocation|module|symbol"),
        (r"relocation .* out of range", "relocation|out of range|module"),
        (r"unexpected relocation type", "unexpected relocation|module|symbol"),
    ], "先只读核对未解析符号与当前内核 kallsyms 是否匹配，再换用与当前 boot 对应的模块，不要强行加载。", n_symbol)

    n_driver = "先只读核对内核版本与模块 vermagic|确认模块签名与当前 boot 匹配|备份当前 boot 与模块|换用匹配的模块后单次复测|回读 dmesg 确认"
    group("dmesg", "DRIVER", 4, [
        (r"exec format error", "exec format error|module|kernel", 5),
        (r"invalid module format", "invalid module format|module|kernel"),
        (r"module verification failed", "module verification failed|module|kernel"),
        (r"Kernel module verification failed", "Kernel module verification failed|module|kernel", 5),
        (r"module: version magic .* should be", "version magic|should be|module"),
        (r"version magic .* (?:differs|mismatch)", "version magic|differs|mismatch"),
        (r"Loading of unsigned module is rejected", "unsigned module|rejected|module", 5),
        (r"module is not signed", "module is not signed|signature|module", 5),
        (r"Required key not available", "Required key not available|signature|module", 5),
        (r"(?:insmod|finit_module|init_module).*No such device", "insmod|finit_module|No such device"),
        (r"(?:insmod|finit_module|init_module).*Invalid argument", "insmod|finit_module|Invalid argument"),
        (r"(?:insmod|finit_module|init_module).*Bad address", "insmod|finit_module|Bad address"),
        (r"section [A-Za-z0-9_.]+ mismatch", "section|mismatch|module"),
        (r"bad module magic", "bad module magic|module|kernel"),
        (r"Lockdown:.*unsigned module", "Lockdown|unsigned module|signature", 5),
    ], "先只读核对内核版本、vermagic 与模块签名要求，确认模块和当前 boot 完全匹配，再换用匹配的模块。", n_driver)

    n_offset = "先只读核对设备型号与内核版本|精确匹配 profile 与 offset 表|备份当前 boot 与 profile|只使用与当前 boot 对应的 offset|复测并回读日志"
    group("dmesg", "OFFSET", 5, [
        (r"offset (?:table )?not found", "offset|not found|profile"),
        (r"invalid offset", "invalid offset|offset|profile"),
        (r"failed to find .* offset", "failed to find|offset|profile"),
        (r"cannot find .* offset", "cannot find|offset|profile"),
        (r"could not locate .* offset", "could not locate|offset|profile"),
        (r"unexpected offset", "unexpected offset|offset|profile"),
        (r"offset mismatch", "offset mismatch|offset|profile"),
        (r"wrong offset", "wrong offset|offset|profile"),
        (r"offset table (?:missing|not found)", "offset table|missing|not found"),
        (r"sys_call_table.*(?:not found|unknown)", "sys_call_table|not found|offset"),
        (r"kernel offset.*(?:not found|invalid)", "kernel offset|not found|invalid"),
        (r"profile.*offset.*(?:not found|missing|mismatch)", "profile|offset|mismatch"),
        (r"unknown (?:symbol )?offset for", "unknown offset|offset|profile"),
        (r"offset for .* not found", "offset for|not found|profile"),
        (r"no valid offset", "no valid offset|offset|profile"),
    ], "先只读核对设备型号、内核版本与 profile，精确匹配当前 boot 的 offset 表，不要套用其他版本。", n_offset)

    n_mount = "先只读查看挂载点与 /proc/mounts|核对文件系统类型与只读状态|备份当前挂载与模块|修正挂载参数后单次复测|回读挂载结果"
    group("dmesg", "MOUNT", 4, [
        (r"failed to mount .*Read-only file system", "failed to mount|Read-only file system|mount", 5),
        (r"overlayfs: .*failed", "overlayfs|failed|mount", 5),
        (r"overlayfs: .*not supported as upperdir", "overlayfs|not supported|upperdir"),
        (r"VFS: Cannot open root device", "VFS|Cannot open root device|mount", 5),
        (r"VFS: Unable to mount root fs", "VFS|Unable to mount root fs|mount", 5),
        (r"Kernel panic - not syncing: VFS: Unable to mount root fs", "Kernel panic|VFS|root fs", 5),
        (r"failed to mount /(?:system|vendor|product|data|metadata|debug_ramdisk)", "failed to mount|system|vendor|mount", 5),
        (r"magisk: .*mount.*failed", "magisk|mount|failed"),
        (r"KernelSU: .*mount.*failed", "KernelSU|mount|failed"),
        (r"EXT4-fs .* (?:error|remounting filesystem read-only)", "EXT4-fs|error|read-only"),
    ], "先只读查看挂载点、文件系统类型与 /proc/mounts，确认只读或设备缺失原因，备份后再最小修正挂载参数。", n_mount)

    n_perm = "先只读确认执行进程的 uid 与 capability|核对目标对象权限|备份相关文件与配置|按最小权限修正后单次复测|回读 dmesg 确认"
    group("dmesg", "PERM", 4, [
        (r"insmod: .*Operation not permitted", "insmod|Operation not permitted|module", 5),
        (r"finit_module.*(?:Operation not permitted|Permission denied)", "finit_module|Operation not permitted|Permission denied", 5),
        (r"init_module.*(?:Operation not permitted|Permission denied)", "init_module|Operation not permitted|Permission denied", 5),
        (r"capable\(CAP_SYS_MODULE\).*failed", "CAP_SYS_MODULE|capable|failed", 5),
        (r"capable\(CAP_SYS_ADMIN\).*failed", "CAP_SYS_ADMIN|capable|failed", 5),
        (r"mount.*Permission denied", "mount|Permission denied|dmesg"),
        (r"setenforce.*Permission denied", "setenforce|Permission denied|SELinux"),
        (r"sysctl: .*Permission denied", "sysctl|Permission denied|proc"),
    ], "先只读确认执行进程的 uid/capability 与目标对象权限，再核对是否缺少最小权限，备份后修正，不要提升全局权限。", n_perm)

    n_fixed = "先只读确认模块当前状态|核对版本号与构建指纹|避免重复加载同一模块|仅记录已生效证据|需要时再走回滚方案"
    group("dmesg", "FIXED", 3, [
        (r"module .* already (?:loaded|in use)", "module|already loaded|already in use"),
        (r"module is already loaded", "module|already loaded|kernel"),
        (r"KernelSU: .*already loaded", "KernelSU|already loaded|module"),
        (r"feature already enabled", "feature|already enabled|kernel"),
    ], "先只读确认模块或补丁已经处于目标状态，不要重复加载或重复打补丁。", n_fixed)


# ---------------------------------------------------------------------------
# logcat（通用 Java / native / 安装日志）
# ---------------------------------------------------------------------------

def build_logcat():
    n_perm = "先保存完整 logcat 行|核对 uid 与目标路径权限|确认管理器授权状态|按最小权限修正后单次复测|回读 logcat 确认"
    group("logcat", "PERM", 4, [
        (r"E/(?:ksu|KernelSU|ksud|libksud):.*Permission denied", "E/ksu|KernelSU|Permission denied"),
        (r"E/(?:Magisk|APatch):.*(?:Permission denied|su: denied)", "Magisk|APatch|Permission denied"),
        (r"(?:open|fopen) failed: EACCES \(Permission denied\)", "open failed|EACCES|Permission denied"),
        (r"android\.system\.ErrnoException:.*EACCES", "ErrnoException|EACCES|Permission denied"),
        (r"java\.io\.FileNotFoundException:.*Permission denied", "FileNotFoundException|Permission denied|java.io"),
        (r"java\.lang\.SecurityException:.*(?:permission|denied)", "SecurityException|permission|denied"),
        (r"java\.io\.IOException:.*Permission denied", "IOException|Permission denied|java.io"),
        (r"W/System\.err:.*Permission denied", "System.err|Permission denied|logcat"),
        (r"Access denied for uid \d+", "Access denied|uid|logcat"),
        (r"denied by uid \d+", "denied by uid|uid|logcat"),
        (r"not allowed to (?:open|write|read)", "not allowed|open|write|read"),
        (r"EPERM \(Operation not permitted\)", "EPERM|Operation not permitted|logcat"),
        (r"EACCES \(Permission denied\)", "EACCES|Permission denied|logcat"),
        (r"su: (?:permission denied|access denied)", "su|permission denied|access denied", 5),
        (r"Manager:.*(?:denied|not allowed)", "Manager|denied|not allowed"),
        (r"KernelSU:.*(?:denied|not allowed)", "KernelSU|denied|not allowed"),
        (r"Magisk:.*su.*denied", "Magisk|su|denied"),
        (r"Permission Denial:.*requires", "Permission Denial|requires|logcat"),
        (r"E/AppOps:.*denied", "E/AppOps|denied|logcat"),
        (r"E/installd:.*Permission denied", "E/installd|Permission denied|logcat"),
        (r"E/vold:.*Permission denied", "E/vold|Permission denied|logcat"),
    ], "先只读核对日志中的 uid、路径与调用方，确认是普通权限不足还是管理器拒绝，备份后再做最小授权。", n_perm)

    n_selinux = "先保存完整 avc 行|核对 scontext 与 tcontext|检查已有 allow 规则|按最小权限修订策略|复测并回读"
    group("logcat", "SELINUX", 4, [
        (r"E/SELinux:.*avc: denied", "E/SELinux|avc: denied|SELinux"),
        (r"E/audit:.*avc: denied", "E/audit|avc: denied|SELinux"),
        (r"W/auditd:.*avc: denied", "auditd|avc: denied|SELinux"),
        (r"avc: denied.*permissive=0", "avc: denied|permissive=0|SELinux", 5),
    ], "先只读确认日志中的 avc 行、scontext 与 tcontext，按最小权限修订策略，保持 enforcing。", n_selinux)

    n_driver = "先只读核对内核版本与模块 vermagic|确认管理器与当前系统匹配|备份当前配置|换用匹配版本后单次复测|回读 logcat 确认"
    group("logcat", "DRIVER", 4, [
        (r"KernelSU:.*(?:unsupported|not supported).*kernel", "KernelSU|unsupported|kernel"),
        (r"KernelSU:.*kernel version.*mismatch", "KernelSU|kernel version|mismatch"),
        (r"ksud:.*version magic", "ksud|version magic|module"),
        (r"ksud:.*unsupported", "ksud|unsupported|kernel"),
        (r"Magisk:.*unsupported", "Magisk|unsupported|version"),
        (r"APatch:.*unsupported", "APatch|unsupported|kernel"),
        (r"Manager:.*unsupported device", "Manager|unsupported device|model"),
        (r"KMI.*mismatch", "KMI|mismatch|kernel"),
        (r"vermagic.*mismatch", "vermagic|mismatch|module"),
        (r"aborting:.*kernel", "aborting|kernel|mismatch"),
    ], "先只读核对内核版本、KMI 与模块 vermagic，确认管理器与当前系统匹配，再换用对应版本。", n_driver)

    n_symbol = "先只读确认缺失的库或符号|核对当前安装包与系统架构|备份当前版本|使用与系统匹配的完整包|单次复测并回读 logcat"
    group("logcat", "SYMBOL", 4, [
        (r"dlopen failed:.*library.*not found", "dlopen failed|library|not found"),
        (r"dlopen failed:.*cannot locate symbol", "dlopen failed|cannot locate symbol|linker"),
        (r"java\.lang\.UnsatisfiedLinkError", "UnsatisfiedLinkError|lib|linker"),
        (r"java\.lang\.NoClassDefFoundError", "NoClassDefFoundError|class|logcat"),
        (r"ClassNotFoundException", "ClassNotFoundException|class|logcat"),
        (r"CANNOT LINK EXECUTABLE", "CANNOT LINK EXECUTABLE|linker|symbol"),
        (r"error: only position independent executables", "position independent executables|PIE|linker"),
        (r"sh: .*: not found", "sh|not found|command"),
        (r"sh: .*: inaccessible or not found", "sh|inaccessible|not found"),
        (r"E/linker:.*(?:not found|symbol)", "E/linker|not found|symbol"),
        (r"libksud\.so.*not found", "libksud.so|not found|KernelSU"),
    ], "先只读确认缺失的库、符号或可执行文件路径，核对安装包与系统架构，再使用完整匹配的版本。", n_symbol)

    n_fixed = "先只读确认目标状态与版本|核对返回证据|避免重复安装或重复授权|仅记录已生效结果|需要时再走回滚方案"
    group("logcat", "FIXED", 3, [
        (r"I/KernelSU:.*already patched", "I/KernelSU|already patched|patch"),
        (r"I/ksud:.*already installed", "I/ksud|already installed|module"),
        (r"I/Magisk:.*already mounted", "I/Magisk|already mounted|overlay"),
        (r"Manager:.*already rooted", "Manager|already rooted|root"),
        (r"I/GhostLock:.*succeed(?:ed|s)?", "I/GhostLock|succeeded|root"),
        (r"su:.*root access granted", "su|root access granted|allow"),
    ], "先只读确认目标状态已经达成，不要重复安装、加载或授权。", n_fixed)

    n_patch = "先只读核对补丁目标与版本|备份当前文件|精确匹配 hunks 后人工合并|单次应用并回读 logcat|确认结果"
    group("logcat", "PATCH_CONFLICT", 4, [
        (r"E/KernelSU:.*patch.*(?:failed|conflict)", "E/KernelSU|patch|failed|conflict"),
        (r"E/ksud:.*patch.*failed", "E/ksud|patch|failed"),
        (r"hunk.*FAILED", "hunk|FAILED|patch"),
    ], "先只读核对补丁目标版本与当前文件状态，备份后再精确匹配 hunks 并人工合并。", n_patch)

    n_mount = "先只读查看挂载点与 /proc/mounts|核对文件系统与只读状态|备份当前挂载与模块|修正挂载参数后单次复测|回读 logcat 确认"
    group("logcat", "MOUNT", 4, [
        (r"E/ksud:.*mount.*failed", "E/ksud|mount|failed"),
        (r"E/Magisk:.*mount.*failed", "E/Magisk|mount|failed"),
        (r"failed to mount.*overlay", "failed to mount|overlay|mount"),
        (r"mount.*Read-only file system", "mount|Read-only file system|failed"),
    ], "先只读确认挂载点、文件系统类型与只读状态，备份后再修正挂载参数。", n_mount)

    n_offset = "先只读核对设备型号与内核版本|精确匹配 profile 与 offset|备份当前配置|仅使用匹配当前 boot 的 offset|复测并回读"
    group("logcat", "OFFSET", 5, [
        (r"GhostLock:.*offset.*(?:not found|missing|mismatch)", "GhostLock|offset|not found"),
        (r"KernelSU:.*offset.*not found", "KernelSU|offset|not found"),
        (r"ksud:.*offset.*not found", "ksud|offset|not found"),
        (r"W/ksu:.*cannot find offset", "W/ksu|cannot find offset|profile"),
        (r"E/GhostLock:.*invalid offset", "E/GhostLock|invalid offset|profile"),
        (r"profile.*offset.*mismatch", "profile|offset|mismatch"),
    ], "先只读核对设备型号、内核版本与 profile，精确匹配当前 boot 的 offset 表。", n_offset)


# ---------------------------------------------------------------------------
# exit（返回码 / errno）
# ---------------------------------------------------------------------------

def build_exit():
    n_selinux = "先保存完整退出码与 avc 行|核对 errno 13 对应的策略拒绝|检查 scontext 与 tcontext|按最小权限修订策略|单次复测并回读"
    group("exit", "SELINUX", 5, [
        (r"avc: denied.*exit=-13", "avc: denied|exit=-13|EACCES"),
        (r"(?:ksud|ksu).*?(?:rc|exit|code)[=: ]+-13", "ksud|rc=-13|EACCES"),
        (r"insmod.*?(?:rc|exit)[=: ]+-13", "insmod|rc=-13|EACCES"),
        (r"errno=13.*(?:ksud|insmod|finit_module|mount)", "errno=13|EACCES|ksud"),
        (r"EACCES.*rc=-13", "EACCES|rc=-13|exit"),
        (r"exit code 13.*(?:ksud|insmod|mount)", "exit code 13|ksud|mount"),
    ], "先只读核对 avc 行与退出码 -13，确认是策略拒绝后按最小权限修订策略，保持 enforcing。", n_selinux)

    n_perm = "先保存完整退出码与 errno|核对当前 uid 与操作对象|检查权限位与最小 capability|备份后修正|单次复测并回读"
    group("exit", "PERM", 4, [
        (r"errno=1\b.*(?:ksud|insmod|finit_module|mount)", "errno=1|EPERM|ksud"),
        (r"(?:ksud|insmod|finit_module).*?(?:rc|exit|code)[=: ]+-1\b", "ksud|rc=-1|EPERM"),
        (r"(?:finit_module|init_module|insmod).*rc=-1.*(?:EPERM|Operation not permitted)", "finit_module|rc=-1|Operation not permitted"),
        (r"exit code 126.*(?:Permission denied|not executable)", "exit code 126|Permission denied|not executable"),
        (r"Permission denied.*exit code 1", "Permission denied|exit code 1|failed"),
        (r"su:.*exit code [1-9]", "su|exit code|failed", 5),
        (r"(?:rc|exit|code)[=: ]+1\b.*Permission denied", "rc=1|Permission denied|exit"),
        (r"EACCES.*exit=1", "EACCES|exit=1|failed"),
    ], "先只读确认 uid 与 errno 1/13 的上下文，检查权限位与最小 capability，备份后再修正。", n_perm)

    n_driver = "先保存完整退出码与 errno|核对内核版本与模块 vermagic|确认 errno 22 对应的参数或格式|备份后换用匹配模块|单次复测并回读"
    group("exit", "DRIVER", 4, [
        (r"errno=22.*(?:insmod|finit_module|init_module)", "errno=22|EINVAL|module"),
        (r"(?:insmod|finit_module|init_module).*?(?:rc|exit)[=: ]+-22", "insmod|rc=-22|EINVAL"),
        (r"EINVAL.*(?:insmod|finit_module|module)", "EINVAL|insmod|module"),
        (r"errno=19.*(?:insmod|module)", "errno=19|ENODEV|module"),
        (r"errno=14.*(?:insmod|finit_module|module)", "errno=14|EFAULT|module"),
        (r"errno=8.*(?:exec|module|ksud)", "errno=8|ENOEXEC|exec"),
        (r"ENOEXEC", "ENOEXEC|exec format|module"),
        (r"errno=95.*(?:mount|module|ksud)", "errno=95|EOPNOTSUPP|module"),
        (r"errno=38.*(?:mount|module|ksud)", "errno=38|ENOSYS|module"),
        (r"exec format error.*exit", "exec format error|exit|module"),
    ], "先只读核对 errno 与内核/模块版本，确认是否 vermagic、架构或格式不匹配，再换用匹配的模块。", n_driver)

    n_symbol = "先保存完整退出码与缺失符号|核对当前内核 kallsyms|确认模块与当前 boot 匹配|备份后换用匹配模块|单次复测并回读"
    group("exit", "SYMBOL", 4, [
        (r"errno=2.*(?:Unknown symbol|module|insmod)", "errno=2|ENOENT|module"),
        (r"Unknown symbol.*err -2", "Unknown symbol|err -2|symbol"),
        (r"(?:ksud|insmod).*?(?:rc|exit)[=: ]+-2\b", "ksud|rc=-2|ENOENT"),
        (r"ENOENT.*(?:symbol|module)", "ENOENT|symbol|module"),
        (r"exit code 127.*not found", "exit code 127|not found|command"),
    ], "先只读核对缺失符号或可执行文件与当前内核 kallsyms，再换用与当前 boot 匹配的模块。", n_symbol)

    n_offset = "先只读核对设备 profile 与 offset 表|确认 errno 22 的参数来源|备份当前配置|仅使用精确匹配的 offset|单次复测并回读"
    group("exit", "OFFSET", 5, [
        (r"offset.*?(?:rc|exit|errno)[=: ]+-22", "offset|rc=-22|EINVAL"),
        (r"(?:rc|exit|errno)[=: ]+-22.*offset", "rc=-22|offset|EINVAL"),
        (r"Invalid argument.*offset", "Invalid argument|offset|profile", 5),
        (r"offset.*not found.*exit", "offset|not found|exit"),
    ], "先只读核对设备 profile 与 offset 表，确认参数错误来自不匹配的配置，再使用精确匹配项。", n_offset)

    n_mount = "先保存完整退出码与挂载点|核对 /proc/mounts 与文件系统状态|备份当前挂载与模块|修正挂载参数后单次复测|回读结果"
    group("exit", "MOUNT", 4, [
        (r"mount.*exit code 32", "mount|exit code 32|failed", 5),
        (r"mount.*rc=-30", "mount|rc=-30|EROFS", 5),
        (r"errno=30.*mount", "errno=30|EROFS|mount", 5),
        (r"errno=16.*mount", "errno=16|EBUSY|mount"),
        (r"mount.*exit code 1", "mount|exit code 1|failed"),
    ], "先只读确认挂载点、文件系统与只读状态，备份后再修正挂载参数。", n_mount)

    n_patch = "先保存完整退出码与失败行|核对补丁目标版本|备份当前文件|精确匹配 hunks 后人工合并|单次应用并回读"
    group("exit", "PATCH_CONFLICT", 4, [
        (r"patch.*exit code 1", "patch|exit code 1|failed"),
        (r"patch.*rc=1", "patch|rc=1|failed"),
        (r"hunk FAILED.*exit", "hunk FAILED|exit|patch"),
    ], "先只读核对补丁目标与版本，备份后精确匹配 hunks 再人工合并，不要重复应用。", n_patch)

    n_fixed = "先只读确认返回码 0 与目标状态|核对版本与构建指纹|避免重复加载或重复打补丁|仅记录已生效证据|需要时再走回滚方案"
    group("exit", "FIXED", 3, [
        (r"finit_module.*rc=0", "finit_module|rc=0|loaded"),
        (r"(?:ksud|insmod).*?(?:rc|exit)[=: ]+0\b", "ksud|rc=0|loaded"),
        (r"module loaded.*exit 0", "module loaded|exit 0|success"),
        (r"patch applied.*exit 0", "patch applied|exit 0|success"),
        (r"su.*exit 0.*granted", "su|exit 0|granted"),
    ], "先只读确认返回码 0 与目标状态已生效，不要重复加载或重复打补丁。", n_fixed)


# ---------------------------------------------------------------------------
# mount（挂载失败）
# ---------------------------------------------------------------------------

def build_mount():
    n_mount = "先只读查看挂载点与 /proc/mounts|核对文件系统类型与只读状态|备份当前挂载与模块|修正挂载参数后单次复测|回读挂载结果"
    group("mount", "MOUNT", 4, [
        (r"mount: .* failed: Read-only file system", "mount|failed|Read-only file system", 5),
        (r"mount: .* failed: Invalid argument", "mount|failed|Invalid argument", 5),
        (r"mount: .* failed: No such file or directory", "mount|failed|No such file or directory"),
        (r"mount: .* failed: No such device", "mount|failed|No such device"),
        (r"mount: .* failed: Device or resource busy", "mount|failed|Device or resource busy"),
        (r"mount: .* failed: File exists", "mount|failed|File exists"),
        (r"mount: .* failed: Structure needs cleaning", "mount|failed|Structure needs cleaning"),
        (r"mount: .* failed: Function not implemented", "mount|failed|Function not implemented"),
        (r"mount: .* failed: Not a directory", "mount|failed|Not a directory"),
        (r"mount: .* failed: Is a directory", "mount|failed|Is a directory"),
        (r"mount: .* failed: Too many levels of symbolic links", "mount|failed|Too many levels of symbolic links"),
        (r"mount: .* failed: No space left on device", "mount|failed|No space left on device"),
        (r"mount: .* failed: Unknown error", "mount|failed|Unknown error"),
        (r"mount point .* does not exist", "mount point|does not exist|mount"),
        (r"mount: .* is not a block device", "mount|not a block device|device"),
        (r"mount: .* not mounted", "mount|not mounted|failed"),
        (r"mount: can't find .* in /proc/mounts", "can't find|/proc/mounts|mount"),
        (r"mount: .* not in /proc/mounts", "not in /proc/mounts|mount|failed"),
        (r"mount: wrong fs type, bad option, bad superblock", "wrong fs type|bad option|bad superblock"),
        (r"mount: mounting .* on .* failed", "mount|mounting|failed"),
        (r"overlayfs: failed to resolve", "overlayfs|failed to resolve|mount"),
        (r"overlayfs: upper fs does not support xattr", "overlayfs|upper fs|xattr"),
        (r"overlayfs: filesystem on .* not supported as upperdir", "overlayfs|upperdir|not supported"),
        (r"overlayfs: missing upperdir", "overlayfs|missing upperdir|mount"),
        (r"overlayfs: failed to get index dir", "overlayfs|index dir|failed"),
        (r"failed to mount overlay", "failed to mount|overlay|mount", 5),
        (r"failed to mount /system", "failed to mount|/system|mount", 5),
        (r"failed to mount /vendor", "failed to mount|/vendor|mount", 5),
        (r"failed to mount /product", "failed to mount|/product|mount", 5),
        (r"failed to mount /data/adb/modules", "failed to mount|/data/adb/modules|module", 5),
        (r"remount.*failed", "remount|failed|mount"),
        (r"remount.*Read-only file system", "remount|Read-only file system|failed", 5),
        (r"/system is read-only", "/system|read-only|mount"),
        (r"Read-only file system.*mount", "Read-only file system|mount|failed"),
    ], "先只读确认挂载点、文件系统类型与只读状态，核对 /proc/mounts 后再备份并修正挂载参数。", n_mount)

    n_perm = "先只读确认执行 uid 与挂载点属主|核对是否缺少 CAP_SYS_ADMIN|备份当前挂载配置|按最小权限修正后单次复测|回读结果"
    group("mount", "PERM", 4, [
        (r"mount: .* failed: Permission denied", "mount|failed|Permission denied", 5),
        (r"mount: .* failed: Operation not permitted", "mount|failed|Operation not permitted", 5),
        (r"mount: only root can use \"--options\" option", "mount|only root|--options"),
        (r"mount: only root can do that", "mount|only root|Permission denied"),
        (r"mount: must be superuser to use mount", "mount|must be superuser|Permission denied"),
    ], "先只读确认当前 uid、是否有 CAP_SYS_ADMIN 以及挂载点属主，备份后再按最小权限处理。", n_perm)

    n_driver = "先只读确认内核是否启用对应文件系统与驱动|核对模块版本与当前 boot|备份当前配置|换用支持的挂载方案后单次复测|回读结果"
    group("mount", "DRIVER", 4, [
        (r"unknown filesystem type 'overlay'", "unknown filesystem type|overlay|kernel"),
        (r"unknown filesystem type", "unknown filesystem type|mount|kernel"),
        (r"mount: .* failed: Unknown error 95", "mount|Unknown error 95|EOPNOTSUPP"),
    ], "先只读确认内核是否启用对应文件系统与驱动，核对模块版本与当前 boot 后再换用支持的方案。", n_driver)

    n_fixed = "先只读确认挂载点当前状态|核对 /proc/mounts 中的已有挂载|避免重复挂载同一路径|仅记录已生效证据|需要时再走回滚方案"
    group("mount", "FIXED", 3, [
        (r"already mounted on", "already mounted|mount|/proc/mounts"),
        (r"mount .* already mounted", "mount|already mounted|exists"),
        (r"is already mounted", "is already mounted|mount|exists"),
    ], "先只读确认挂载点已经处于目标状态，避免重复挂载同一路径。", n_fixed)


# ---------------------------------------------------------------------------
# permission（权限拒绝）
# ---------------------------------------------------------------------------

def build_permission():
    n_perm = "先保存完整报错行|核对当前 uid 与目标路径权限|检查文件属主与 capability|备份后按最小权限修正|单次复测并回读"
    group("permission", "PERM", 4, [
        (r"(?:open|openat|fopen) [^\n]*: (?:Permission denied|EACCES)", "open|Permission denied|EACCES"),
        (r"(?:read|write) [^\n]*: (?:Permission denied|EACCES)", "read|write|Permission denied|EACCES"),
        (r"exec(?:ve|l)? [^\n]*: Permission denied", "exec|Permission denied|failed"),
        (r"ioctl [^\n]*: Permission denied", "ioctl|Permission denied|failed"),
        (r"chmod [^\n]*: (?:Permission denied|Operation not permitted)", "chmod|Permission denied|failed"),
        (r"chown [^\n]*: (?:Permission denied|Operation not permitted)", "chown|Permission denied|failed"),
        (r"mknod [^\n]*: (?:Permission denied|Operation not permitted)", "mknod|Permission denied|failed"),
        (r"kill [^\n]*: (?:Permission denied|Operation not permitted)", "kill|Permission denied|EPERM"),
        (r"ptrace [^\n]*: (?:Permission denied|Operation not permitted)", "ptrace|Permission denied|EPERM", 5),
        (r"setprop [^\n]*: (?:Permission denied|failed to set property)", "setprop|Permission denied|property"),
        (r"setenforce [^\n]*: Permission denied", "setenforce|Permission denied|SELinux", 5),
        (r"insmod [^\n]*: Operation not permitted", "insmod|Operation not permitted|module", 5),
        (r"finit_module [^\n]*: (?:Operation not permitted|Permission denied)", "finit_module|Operation not permitted|module", 5),
        (r"init_module [^\n]*: (?:Operation not permitted|Permission denied)", "init_module|Operation not permitted|module", 5),
        (r"mkdir [^\n]*: Permission denied", "mkdir|Permission denied|failed"),
        (r"rm [^\n]*: Permission denied", "rm|Permission denied|failed"),
        (r"ln [^\n]*: Permission denied", "ln|Permission denied|failed"),
        (r"stat [^\n]*: Permission denied", "stat|Permission denied|failed"),
        (r"access [^\n]*: Permission denied", "access|Permission denied|failed"),
        (r"cannot create [^\n]*: Permission denied", "cannot create|Permission denied|failed"),
        (r"failed to open [^\n]*: Permission denied", "failed to open|Permission denied|failed"),
        (r"failed to write [^\n]*: Permission denied", "failed to write|Permission denied|failed"),
        (r"failed to read [^\n]*: Permission denied", "failed to read|Permission denied|failed"),
        (r"unable to open [^\n]*: Permission denied", "unable to open|Permission denied|failed"),
        (r"Access denied", "Access denied|permission|failed", 3),
        (r"not permitted for uid", "not permitted|uid|permission"),
        (r"uid \d+ .* not allowed", "uid|not allowed|permission"),
        (r"requires (?:CAP_SYS_MODULE|CAP_SYS_ADMIN)", "requires|CAP_SYS_MODULE|CAP_SYS_ADMIN", 5),
        (r"missing permission", "missing permission|permission|denied"),
        (r"\bPermission denied\b", "Permission denied|permission|failed", 2),
        (r"\bOperation not permitted\b", "Operation not permitted|EPERM|permission", 2),
    ], "先只读确认 uid、目标路径与权限位，检查最小 capability 与文件属主，备份后再按最小权限修正。", n_perm)

    n_selinux = "先保存完整报错与 avc 行|核对 scontext 与 tcontext|检查已有 allow 规则|按最小权限修订策略|复测并回读"
    group("permission", "SELINUX", 4, [
        (r"Permission denied.*avc: denied", "Permission denied|avc: denied|SELinux", 5),
        (r"EACCES.*selinux", "EACCES|selinux|denied"),
        (r"selinux.*Permission denied", "selinux|Permission denied|denied"),
    ], "先只读核对 avc 行与 scontext/tcontext，按最小权限修订策略，保持 enforcing。", n_selinux)

    n_fixed = "先只读确认权限已经授予|核对目标文件与调用方|避免重复授权|仅记录已生效证据|需要时再走回滚方案"
    group("permission", "FIXED", 3, [
        (r"permission granted", "permission granted|granted|success"),
        (r"already has permission", "already has permission|permission|granted"),
    ], "先只读确认权限已经正确授予且能复现，避免重复授权。", n_fixed)


# ---------------------------------------------------------------------------
# vendor（厂商内核节点 / OEM 驱动节点拒绝）
# ---------------------------------------------------------------------------

OEM = ("(?:oplus|oppo|oneplus|miui|xiaomi|vivo|iqoo|honor|huawei|kirin|qualcomm|qcom|msm|"
       "mediatek|mtk|sprd|unisoc|exynos|samsung|realme|meizu|flyme|coloros|oxygenos|hyperos|"
       "game_opt|gameopt|ppm|ged)")


def build_vendor():
    """厂商节点拒绝：日志里通常没有 avc，而是节点 open/write/ioctl 返回 EACCES/EPERM 或被 OEM 主动拒绝。"""
    n_node = ("先只读核对被拒节点路径、调用进程与 uid|确认该机型/内核是否允许访问该节点|"
              "不要改 SELinux 或放宽全局权限|换用官方支持的接口或回滚本应用改动|单次复测并保存日志")
    group("permission", "VENDOR", 5, [
        (r"(?:open|openat|fopen|access|stat|write|read|ioctl)[^\n]*/(?:proc|sys|dev)/[^\n]*"
         + OEM + r"[^\n]*(?:Permission denied|EACCES|EPERM|Operation not permitted|denied)",
         "Permission denied|/proc|vendor|denied"),
        (r"(?:Permission denied|EACCES|EPERM|Operation not permitted|denied)[^\n]*"
         r"/(?:proc|sys|dev)/[^\n]*" + OEM,
         "Permission denied|/proc|EACCES|vendor"),
        (r"openat?\([^\n]*/(?:proc|sys|dev)/[^\n]*" + OEM
         + r"[^\n]*\)\s*=\s*-1\s*(?:EACCES|EPERM)",
         "openat|EACCES|/proc|strace"),
        (r"(?:read|write|ioctl)\([^\n]*/(?:proc|sys|dev)/[^\n]*" + OEM
         + r"[^\n]*\)\s*=\s*-1\s*(?:EACCES|EPERM)",
         "write|EACCES|/sys|strace"),
        (r"(?:open|openat|fopen|write|read|ioctl|access)[^\n]*(?:/vendor/|/odm/)[^\n]*"
         r"(?:Permission denied|EACCES|EPERM|Operation not permitted|denied)",
         "/vendor/|Permission denied|vendor|denied"),
        (r"vendor[^\n]*(?:node|proc|sysfs|ioctl|driver)[^\n]*(?:Permission denied|EACCES|EPERM|"
         r"denied|not allowed|rejected|refused)",
         "vendor|node|denied|not allowed"),
        (r"(?:vendor|\u5382\u5546)[^\n]*(?:\u8282\u70b9|node)[^\n]*(?:\u62d2\u7edd|denied|"
         r"not allowed|not supported|rejected)",
         "vendor|node|denied|\u62d2\u7edd"),
        (r"(?:vendord|vendor_init|vendor_modprobe|vendor\.[A-Za-z0-9_./-]+)[^\n]*"
         r"(?:Permission denied|failed|denied|Operation not permitted)",
         "vendor_init|Permission denied|failed|denied"),
        (r"(?:msm|kgsl|mdss|adreno|mali|ged|qcom|mtk|exynos|sprd|unisoc)[^\n]*"
         r"(?:ioctl|node|proc|sysfs)[^\n]*(?:Permission denied|EACCES|EPERM|denied|not allowed|rejected)",
         "ioctl|denied|msm|mtk|Permission denied"),
        (r"(?:E|W)/[A-Za-z0-9_.-]*(?:vendor|oplus|oppo|miui|xiaomi|vivo|iqoo|honor|huawei|msm|"
         r"mtk|qcom)[A-Za-z0-9_.-]*:[^\n]*(?:Permission denied|EACCES|EPERM|denied|fail(?:ed)?)",
         "E/|Permission denied|vendor|denied"),
        (r"(?:failed|unable) to (?:open|read|write|access|ioctl) /(?:vendor|odm)/[^\n]*"
         r"(?:Permission denied|EACCES|EPERM|denied)",
         "failed to open|/vendor/|Permission denied"),
        (r"init: [^\n]*(?:/vendor/|/odm/)[^\n]*(?:Permission denied|Operation not permitted|"
         r"EACCES|failed)",
         "init|/vendor/|Permission denied|failed"),
        (r"(?:vendor|odm) (?:service|daemon|hal|process)[^\n]*(?:Permission denied|denied|"
         r"not allowed|failed)",
         "vendor service|denied|not allowed|failed"),
        (r"(?:cannot|failed to) (?:open|read|write|access) [^\n]*(?:/proc|/sys)/"
         + OEM + r"[^\n]*(?:Permission denied|EACCES|EPERM|denied)",
         "cannot open|/proc|Permission denied|denied"),
        (r"(?:EACCES|EPERM)[^\n]*(?:/proc|/sys|/dev)/[^\n]*" + OEM,
         "EACCES|/dev/|vendor|denied"),
        (r"(?:open|access) /(?:proc|sys)/" + OEM + r"[A-Za-z0-9_./-]* "
         r"(?:failed|denied|not permitted)",
         "open|/proc|failed|denied"),
    ], "厂商内核节点或 OEM 驱动拒绝了这次访问；先只读核对节点路径、调用进程与机型/内核是否支持该接口，不要靠放宽全局权限硬闯。", n_node)

    n_vendor = ("先只读核对厂商节点路径与调用进程|确认内核版本与该 OEM 接口的实现|不要改 SELinux 或全局权限|"
                "换用官方接口或回滚本应用改动|单次复测并保存日志")
    group("dmesg", "VENDOR", 4, [
        (r"(?:qcom|msm|mtk|mediatek|exynos|sprd|unisoc|oplus|miui|xiaomi)[^\n]*"
         r"(?:fail(?:ed)?|denied|reject(?:ed)?)[^\n]*(?:node|proc|sysfs|ioctl|/proc/|/sys/)",
         "fail|denied|node|/proc/|mtk"),
        (r"(?:node|proc|sysfs)[^\n]*(?:not allowed|denied|rejected)[^\n]*"
         r"(?:vendor|oem|platform|chipset)",
         "node|denied|vendor|oem"),
        (r"(?:ioctl|write|read)[^\n]*(?:/proc|/sys)[^\n]*(?:ret|return|err)\s*[=:]?\s*-1[23]\b",
         "ioctl|err|/proc|EPERM"),
        (r"(?:vendor|oem|platform) (?:node|interface|driver)[^\n]*"
         r"(?:denied|rejected|refused|not allowed)",
         "vendor|denied|rejected|node"),
        (r"(?:\u5199|\u8bfb|\u6253\u5f00)[^\n]*(?:/proc|/sys)[^\n]*(?:\u62d2\u7edd|\u65e0\u6743\u9650|"
         r"Permission denied|failed)",
         "/proc|Permission denied|\u62d2\u7edd|failed"),
    ], "厂商内核节点拒绝了这次读写；先只读核对节点路径与调用进程，确认该机型是否开放该接口，不要修改 SELinux 全局策略。", n_vendor)


# ---------------------------------------------------------------------------
# engine（GhostLock / profile / offset / 引擎）
# ---------------------------------------------------------------------------

def build_engine():
    n_offset = "先只读核对设备型号与内核版本|精确匹配 profile 与 offset 表|备份当前 boot 与 profile|只使用与当前设备匹配的配置|单次复测并回读"
    group("engine", "OFFSET", 5, [
        (r"GhostLock.*offset.*(?:not found|missing|mismatch)", "GhostLock|offset|not found"),
        (r"GhostLock.*(?:no suitable|invalid|wrong) offset", "GhostLock|invalid offset|profile"),
        (r"offset (?:0x[0-9a-fA-F]+ )?not found for (?:kernel|profile|device)", "offset|not found|profile"),
        (r"cannot find offset for", "cannot find offset|offset|profile"),
        (r"failed to find offset for", "failed to find offset|offset|profile"),
        (r"invalid offset for", "invalid offset|offset|profile"),
        (r"wrong offset for", "wrong offset|offset|profile"),
        (r"kernel_offset.*not found", "kernel_offset|not found|offset"),
        (r"sys_call_table.*offset.*(?:not found|invalid)", "sys_call_table|offset|not found"),
        (r"profile checksum mismatch", "profile|checksum|mismatch"),
        (r"profile version mismatch", "profile|version|mismatch"),
        (r"unknown profile", "unknown profile|profile|device"),
        (r"no profile found", "no profile|profile|device"),
        (r"device profile not found", "device profile|not found|profile"),
        (r"profile not supported for", "profile|not supported|device"),
        (r"kernel build .* not matched", "kernel build|not matched|profile"),
        (r"unsupported kernel version", "unsupported|kernel version|profile"),
        (r"unsupported kernel build", "unsupported|kernel build|profile"),
    ], "先只读核对设备型号、内核版本与 profile，精确匹配当前 boot 的 offset 表，不要套用其他版本。", n_offset)

    n_symbol = "先只读核对当前内核 kallsyms 与所需符号|确认 profile 与内核完全匹配|备份当前配置|换用匹配的 profile 后单次复测|回读日志"
    group("engine", "SYMBOL", 4, [
        (r"GhostLock.*symbol.*(?:not found|missing)", "GhostLock|symbol|not found"),
        (r"symbol not found in kallsyms", "symbol|kallsyms|not found"),
        (r"kallsyms.*not found", "kallsyms|not found|symbol"),
        (r"cannot find symbol", "cannot find symbol|symbol|profile"),
        (r"required symbol .* missing", "required symbol|missing|profile"),
        (r"vmlinux.*symbol.*(?:not found|missing)", "vmlinux|symbol|not found"),
        (r"CONFIG_KALLSYMS.*not enabled", "CONFIG_KALLSYMS|not enabled|kernel"),
        (r"kallsyms_lookup_name.*not exported", "kallsyms_lookup_name|not exported|symbol"),
    ], "先只读核对当前内核 kallsyms 与所需符号，确认 profile 与内核完全匹配后再继续。", n_symbol)

    n_driver = "先只读核对设备型号、内核版本与驱动|确认支持列表与 KMI|备份当前配置|选择对应设备的方案后单次复测|回读日志"
    group("engine", "DRIVER", 4, [
        (r"unsupported device", "unsupported device|device|profile"),
        (r"device not supported", "device|not supported|profile", 5),
        (r"no driver for", "no driver|driver|device"),
        (r"driver mismatch", "driver|mismatch|device"),
        (r"kernel .* not supported", "kernel|not supported|device"),
        (r"Android version .* not supported", "Android version|not supported|device"),
        (r"API level .* not supported", "API level|not supported|device"),
        (r"fingerprint .* not matched", "fingerprint|not matched|profile"),
        (r"unexpected kernel version", "unexpected|kernel version|device"),
        (r"vermagic mismatch", "vermagic|mismatch|module"),
    ], "先只读核对设备型号、内核版本与驱动/KMI 是否匹配，确认支持范围后再选择对应方案。", n_driver)

    n_fixed = "先只读确认目标状态与返回证据|核对设备与版本|避免重复执行利用或加载|仅记录已生效结果|需要时再走回滚方案"
    group("engine", "FIXED", 3, [
        (r"GhostLock: .*succeed(?:ed|s)?", "GhostLock|succeeded|root"),
        (r"exploit succeeded", "exploit|succeeded|root", 4),
        (r"root acquired", "root acquired|root|success", 4),
        (r"temporary root active", "temporary root|active|root"),
        (r"late-load loaded", "late-load|loaded|module"),
        (r"profile already installed", "profile|already installed|success"),
        (r"gain root successfully", "gain root|successfully|root"),
    ], "先只读确认已取得目标状态与返回证据，不要重复执行利用或加载。", n_fixed)

    n_patch = "先只读核对内核版本与补丁目标|备份当前 boot 与补丁|精确匹配补丁 hunks|按冲突位置人工合并后单次复测|回读日志确认"
    group("engine", "PATCH_CONFLICT", 5, [
        (r"exploit failed: patch conflict", "exploit failed|patch conflict|kernel"),
        (r"kernel patch conflict", "kernel patch|conflict|kernel"),
        (r"conflicting patch", "conflicting patch|patch|conflict"),
        (r"patch .* rejected", "patch|rejected|kernel"),
        (r"failed to patch .*kernel", "failed to patch|kernel|patch"),
    ], "先只读核对内核版本与补丁目标，备份后再精确匹配补丁，不要强行加载不匹配的补丁。", n_patch)

    n_perm = "先只读确认当前 uid 与 root shell|检查 su 与管理器授权|确认目标进程权限|备份后按最小权限修正|单次复测并回读"
    group("engine", "PERM", 4, [
        (r"GhostLock.*Permission denied", "GhostLock|Permission denied|root"),
        (r"not running as root", "not running as root|root|uid"),
        (r"requires root", "requires root|root|permission"),
        (r"root shell not available", "root shell|not available|root"),
        (r"su not available", "su not available|root|permission"),
        (r"not root, aborting", "not root|aborting|uid"),
    ], "先只读确认当前 uid、su 与 root shell 状态，检查管理器授权，不要提升全局权限。", n_perm)

    n_selinux = "先保存完整 avc 行|核对 scontext 与 tcontext|检查已有 allow 规则|按最小权限修订策略|复测并回读"
    group("engine", "SELINUX", 5, [
        (r"GhostLock.*avc: denied", "GhostLock|avc: denied|SELinux"),
        (r"exploit.*selinux.*denied", "exploit|selinux|denied"),
    ], "先只读核对 avc 行与 scontext/tcontext，按最小权限修订策略，保持 enforcing。", n_selinux)

    n_mount = "先只读查看挂载点与 /proc/mounts|核对 profile 分区与文件系统|备份当前挂载与配置|修正挂载参数后单次复测|回读结果"
    group("engine", "MOUNT", 4, [
        (r"profile partition.*mount.*failed", "profile partition|mount|failed"),
        (r"failed to mount.*profile", "failed to mount|profile|mount"),
    ], "先只读确认 profile 所在分区与挂载状态，备份后再修正挂载参数。", n_mount)


# ---------------------------------------------------------------------------
# patch（补丁状态）
# ---------------------------------------------------------------------------

def build_patch():
    n_conflict = "先只读核对补丁目标文件与内核版本|备份当前文件与补丁|精确匹配 hunks 与行号|按冲突位置人工合并后单次应用|回读结果"
    group("patch", "PATCH_CONFLICT", 4, [
        (r"patch: \*\*\*\* .* hunk FAILED", "patch|hunk FAILED|conflict", 5),
        (r"Hunk #\d+ FAILED at", "Hunk|FAILED at|patch", 5),
        (r"patch does not apply", "patch does not apply|patch|conflict", 5),
        (r"Reversed \(or previously applied\) patch detected", "Reversed|previously applied|patch", 4),
        (r"failed to apply patch", "failed to apply patch|patch|failed"),
        (r"patch failed", "patch failed|patch|failed"),
        (r"apply_patch.*failed", "apply_patch|failed|patch"),
        (r"malformed patch", "malformed patch|patch|invalid"),
        (r"corrupt patch", "corrupt patch|patch|invalid"),
        (r"Only garbage was found in the patch input", "Only garbage|patch input|patch"),
        (r"unexpected hunk", "unexpected hunk|patch|conflict"),
        (r"sepolicy.*patch.*failed", "sepolicy|patch|failed"),
        (r"magiskpolicy.*failed", "magiskpolicy|failed|sepolicy"),
        (r"policy.*conflict", "policy|conflict|sepolicy"),
        (r"kernel patch.*conflict", "kernel patch|conflict|kernel"),
        (r"patch conflict", "patch conflict|patch|kernel", 5),
        (r"patch rejected", "patch|rejected|conflict"),
        (r"cannot apply patch", "cannot apply patch|patch|failed"),
        (r"patch: .*FAILED", "patch|FAILED|conflict"),
        (r"patch.*does not match", "patch|does not match|conflict"),
    ], "先只读核对补丁目标文件与版本，备份后精确匹配 hunks 并人工合并，不要重复应用。", n_conflict)

    n_fixed = "先只读确认补丁是否已经存在|核对目标文件与版本|避免重复应用同一补丁|仅记录已生效证据|需要时再走回滚方案"
    group("patch", "FIXED", 3, [
        (r"already applied", "already applied|patch|skip"),
        (r"previously applied", "previously applied|patch|skip"),
        (r"already patched", "already patched|patch|skip", 4),
        (r"patch already present", "patch already present|patch|skip"),
        (r"no patch needed", "no patch needed|patch|skip"),
        (r"skip(?:ping)? .*patch", "skip|patch|already"),
        (r"patch applied successfully", "patch applied|successfully|done", 4),
        (r"successfully applied", "successfully applied|patch|done"),
        (r"fixed by patch", "fixed by patch|patch|done"),
        (r"patch installed", "patch installed|patch|done"),
        (r"already fixed", "already fixed|fixed|skip"),
        (r"no changes needed", "no changes needed|patch|skip"),
        (r"nothing to patch", "nothing to patch|patch|skip"),
    ], "先只读确认补丁已经存在或目标状态已达成，避免重复应用同一补丁。", n_fixed)

    n_offset = "先只读核对补丁行号与目标文件版本|备份当前文件|用精确上下文重新生成补丁|单次应用并回读|确认结果"
    group("patch", "OFFSET", 4, [
        (r"Hunk #\d+ succeeded at .* offset", "Hunk|succeeded|offset"),
        (r"offset -?\d+ lines", "offset|lines|patch"),
        (r"patch applied with offset", "patch applied|offset|patch"),
        (r"fuzz \d+", "fuzz|patch|offset"),
        (r"hunk.*offset.*adjusted", "hunk|offset|adjusted"),
    ], "先只读核对补丁行号与目标文件版本，备份后用精确上下文重新生成补丁。", n_offset)

    n_perm = "先只读确认补丁文件与目标路径权限|核对当前 uid|备份当前文件与补丁|按最小权限修正后单次应用|回读结果"
    group("patch", "PERM", 4, [
        (r"patch: Permission denied", "patch|Permission denied|failed"),
        (r"can't write .*patch", "can't write|patch|Permission denied"),
        (r"failed to write patch", "failed to write patch|patch|failed"),
    ], "先只读确认补丁文件与目标路径权限，备份后再按最小权限修正。", n_perm)

    n_driver = "先只读核对内核版本与补丁适用分支|确认源码版本匹配|备份当前文件与补丁|换用对应分支的补丁后单次应用|回读结果"
    group("patch", "DRIVER", 4, [
        (r"patch.*kernel version mismatch", "patch|kernel version|mismatch"),
        (r"patch.*unsupported kernel", "patch|unsupported kernel|version"),
    ], "先只读核对内核版本与补丁适用分支，确认版本匹配后再换用对应补丁。", n_driver)

    n_symbol = "先只读核对补丁前后符号表与内核版本|确认补丁目标符号存在|备份当前文件|使用与当前 boot 匹配的补丁|单次应用并回读"
    group("patch", "SYMBOL", 4, [
        (r"patch.*symbol.*not found", "patch|symbol|not found"),
        (r"symbol.*missing.*patch", "symbol|missing|patch"),
    ], "先只读核对补丁前后符号表与内核版本，使用与当前 boot 匹配的补丁。", n_symbol)


# ---------------------------------------------------------------------------
# su
# ---------------------------------------------------------------------------

def build_su():
    n_perm = "先只读核对 su 路径与权限位|检查管理器授权列表与调用 uid|确认 su 二进制属主与上下文|备份后按最小授权修正|单次复测并回读"
    group("su", "PERM", 4, [
        (r"su: permission denied", "su|permission denied|denied", 5),
        (r"su: access denied", "su|access denied|denied", 5),
        (r"su: denied by policy", "su|denied by policy|policy", 5),
        (r"su: request rejected", "su|request rejected|denied"),
        (r"su: authentication failed", "su|authentication failed|denied"),
        (r"su: invalid user", "su|invalid user|uid"),
        (r"su: must be suid to work properly", "su|suid|Permission denied", 5),
        (r"su: cannot set user id", "su|cannot set user id|setuid", 5),
        (r"su: setuid failed", "su|setuid|failed", 5),
        (r"su: setgid failed", "su|setgid|failed"),
        (r"su: can't set groups", "su|set groups|failed"),
        (r"su: cannot open passwd", "su|cannot open passwd|failed"),
        (r"su: user root does not exist", "su|root|does not exist"),
        (r"su: no password entry", "su|no password entry|root"),
        (r"su: caller is not allowed", "su|caller|not allowed"),
        (r"root access denied", "root access|denied|su", 5),
        (r"root request denied", "root request|denied|su", 5),
        (r"superuser denied", "superuser|denied|su", 5),
        (r"su request denied", "su request|denied|su", 5),
        (r"Manager:.*su request denied", "Manager|su request|denied"),
        (r"KernelSU:.*su denied", "KernelSU|su|denied"),
        (r"KernelSU:.*not allowed", "KernelSU|not allowed|su"),
        (r"Magisk:.*su: denied", "Magisk|su|denied"),
        (r"APatch:.*denied", "APatch|denied|su"),
        (r"su: too many requests", "su|too many requests|denied"),
        (r"su: request timed out", "su|timed out|denied"),
        (r"su: unknown package", "su|unknown package|uid"),
        (r"su: uid .* not allowed", "su|uid|not allowed"),
        (r"su: package .* not allowed", "su|package|not allowed"),
        (r"su: not in allowlist", "su|not in allowlist|denied"),
        (r"su: allowlist .* missing", "su|allowlist|missing"),
    ], "先只读核对 su 路径与权限位、管理器授权列表和调用 uid，备份后再按最小授权修正。", n_perm)

    n_driver = "先只读核对 su 二进制架构与签名|确认管理器版本与系统匹配|备份当前 su 与管理器|换用匹配版本后单次复测|回读结果"
    group("su", "DRIVER", 4, [
        (r"su: signature mismatch", "su|signature|mismatch"),
        (r"su: invalid signature", "su|invalid signature|verify"),
        (r"su: exec format error", "su|exec format error|binary", 5),
        (r"su: unsupported architecture", "su|unsupported architecture|binary"),
    ], "先只读核对 su 二进制架构与签名、管理器版本，确认与当前系统匹配后再替换。", n_driver)

    n_symbol = "先只读确认 su 二进制路径与架构|核对管理器是否正确安装|检查 /system/bin 与 /system/xbin|备份后使用完整匹配版本|单次复测并回读"
    group("su", "SYMBOL", 4, [
        (r"su: not found", "su|not found|binary", 5),
        (r"su binary not found", "su binary|not found|root", 5),
        (r"/system/bin/su: not found", "/system/bin/su|not found|binary"),
        (r"/system/xbin/su: not found", "/system/xbin/su|not found|binary"),
    ], "先只读确认 su 二进制是否存在、路径与架构，核对管理器是否正确安装，不要盲目重刷。", n_symbol)

    n_selinux = "先保存完整 avc 行|核对 su 的 scontext 与目标上下文|检查已有 allow 规则|按最小权限修订策略|复测并回读"
    group("su", "SELINUX", 5, [
        (r"su: .*context.*failed", "su|context|failed"),
        (r"su: setcon.*failed", "su|setcon|failed"),
        (r"su: selinux.*failed", "su|selinux|failed"),
    ], "先只读核对 su 相关 avc 行与上下文，按最小权限修订策略，保持 enforcing。", n_selinux)

    n_fixed = "先只读确认 su 已授权且能成功执行|核对管理器记录|避免重复授权或替换|仅记录已生效证据|需要时再走回滚方案"
    group("su", "FIXED", 3, [
        (r"su:.*already granted", "su|already granted|allow"),
        (r"su: root access granted", "su|root access granted|allow", 4),
        (r"grant root succeeded", "grant root|succeeded|allow"),
    ], "先只读确认 su 已授权且能成功执行，不要重复授权或替换。", n_fixed)

    n_patch = "先只读核对 su 补丁与管理器版本|备份当前 su 与补丁|精确匹配补丁 hunks|按冲突位置人工合并后单次应用|回读结果"
    group("su", "PATCH_CONFLICT", 4, [
        (r"su: patch.*conflict", "su|patch|conflict"),
        (r"su: patch.*failed", "su|patch|failed"),
    ], "先只读核对 su 补丁与管理器版本，备份后再精确匹配补丁。", n_patch)


# ---------------------------------------------------------------------------
# module
# ---------------------------------------------------------------------------

def build_module():
    n_mount = "先只读查看 module.prop 与安装日志|核对挂载点与 /proc/mounts|备份当前模块目录|修正挂载状态后单次复测|回读模块列表确认"
    group("module", "MOUNT", 4, [
        (r"failed to mount module", "failed to mount|module|mount", 5),
        (r"module .* mount failed", "module|mount|failed", 5),
        (r"overlay mount for module .* failed", "overlay mount|module|failed", 5),
        (r"failed to mount overlay for", "failed to mount|overlay|module"),
        (r"module .* Read-only file system", "module|Read-only file system|failed", 5),
        (r"module .* overlayfs.*failed", "module|overlayfs|failed"),
        (r"failed to mount .*/data/adb/modules", "failed to mount|/data/adb/modules|module"),
        (r"module .* mount point.*missing", "module|mount point|missing"),
        (r"mount .* module .* failed", "mount|module|failed"),
    ], "先只读确认模块挂载点、文件系统与只读状态，备份当前模块目录后再修正挂载参数。", n_mount)

    n_perm = "先只读确认 /data/adb/modules 与模块目录属主|核对当前 uid|备份当前模块目录|按最小权限修正后单次复测|回读模块列表确认"
    group("module", "PERM", 4, [
        (r"module .* permission denied", "module|permission denied|failed", 5),
        (r"module .* Operation not permitted", "module|Operation not permitted|failed", 5),
        (r"failed to create module directory.*Permission denied", "module directory|Permission denied|failed"),
        (r"cannot write to /data/adb/modules", "cannot write|/data/adb/modules|Permission denied"),
        (r"module install.*Permission denied", "module install|Permission denied|failed"),
        (r"failed to copy .*module.*Permission denied", "failed to copy|module|Permission denied"),
    ], "先只读确认模块目录属主与当前 uid，备份后再按最小权限修正。", n_perm)

    n_selinux = "先保存完整 avc 行|核对模块目录与上下文|检查已有 allow 规则|按最小权限修订策略|复测并回读"
    group("module", "SELINUX", 5, [
        (r"avc: denied.*(?:/data/adb/modules|module\.prop)", "avc: denied|/data/adb/modules|module.prop"),
        (r"avc: denied.*(?:ksud|magisk).*module", "avc: denied|ksud|magisk|module"),
    ], "先只读核对模块相关 avc 行与 scontext/tcontext，按最小权限修订策略，保持 enforcing。", n_selinux)

    n_driver = "先只读核对 module.prop 与内核版本|确认模块结构与 zip 完整性|备份当前模块目录|换用匹配版本后单次复测|回读模块列表确认"
    group("module", "DRIVER", 4, [
        (r"module .* version mismatch", "module|version mismatch|kernel"),
        (r"module .* unsupported kernel", "module|unsupported kernel|version"),
        (r"module .* invalid", "module|invalid|install"),
        (r"module .* zip.*invalid", "module|zip|invalid"),
        (r"module .* signature.*failed", "module|signature|failed"),
        (r"module .* requires kernel", "module|requires kernel|version"),
        (r"failed to extract module", "failed to extract|module|zip"),
        (r"unzip: .* failed", "unzip|failed|module"),
    ], "先只读核对模块模块结构与 zip 完整性、内核版本，备份后再换用匹配版本。", n_driver)

    n_patch = "先只读核对模块文件与已有模块列表|备份当前模块目录|确认冲突模块与版本|移出冲突项后单次复测|回读模块列表确认"
    group("module", "PATCH_CONFLICT", 4, [
        (r"module .* conflict", "module|conflict|install", 5),
        (r"conflicting module", "conflicting module|conflict|install", 5),
        (r"duplicate module", "duplicate module|conflict|install"),
    ], "先只读核对模块文件与已有模块列表，备份后再处理冲突，不要重复覆盖。", n_patch)

    n_fixed = "先只读确认模块当前状态|核对模块目录与版本|避免重复安装或覆盖|仅记录已生效证据|需要时再走回滚方案"
    group("module", "FIXED", 3, [
        (r"module .* already installed", "module|already installed|skip"),
        (r"module .* already exists", "module|already exists|skip"),
        (r"module .* installed successfully", "module|installed successfully|done"),
        (r"module .* already enabled", "module|already enabled|skip"),
    ], "先只读确认模块已正确安装并处于目标状态，避免重复安装或覆盖。", n_fixed)

    n_symbol = "先只读确认模块依赖与脚本路径|核对模块目录结构|备份当前模块目录|补齐缺失依赖后单次复测|回读模块列表确认"
    group("module", "SYMBOL", 4, [
        (r"module .* required binary not found", "module|required binary|not found"),
        (r"module .* command not found", "module|command not found|script"),
        (r"install\.sh: .* not found", "install.sh|not found|module"),
        (r"module\.prop .* missing", "module.prop|missing|module"),
        (r"module .* not installed", "module|not installed|failed"),
    ], "先只读确认模块依赖、脚本与 module.prop，备份后再补齐缺失项。", n_symbol)

    n_other = "先只读查看安装日志与可用空间|核对 module.prop 与模块结构|备份当前模块目录|定位具体失败步骤后单次复测|回读模块列表确认"
    group("module", "PERM", 3, [
        (r"No space left on device.*module", "No space left on device|module|install"),
        (r"module .* no space left", "module|no space left|install"),
    ], "先只读确认模块目录与分区可用空间，备份后再清理或换用足够空间的位置。", n_other)


def build_all():
    build_selinux()
    build_dmesg()
    build_logcat()
    build_exit()
    build_mount()
    build_permission()
    build_vendor()
    build_engine()
    build_patch()
    build_su()
    build_module()


# ---------------------------------------------------------------------------
# 校验与输出
# ---------------------------------------------------------------------------

def validate(rules):
    errors = []
    if len(rules) < 500:
        errors.append("规则数不足 500：%d" % len(rules))

    seen_ids = set()
    seen_regex = {}
    for idx, row in enumerate(rules, 1):
        rid = "D%03d" % idx
        row["id"] = rid
        if row["category"] not in CATEGORIES:
            errors.append("%s 非法 category: %r" % (rid, row["category"]))
        if row["cause"] not in CAUSES:
            errors.append("%s 非法 cause: %r" % (rid, row["cause"]))
        if not isinstance(row["priority"], int) or not (1 <= row["priority"] <= 5):
            errors.append("%s 非法 priority: %r" % (rid, row["priority"]))
        if not row["regex"] or len(row["regex"]) > 400:
            errors.append("%s regex 为空或超过 400 字符（%d）" % (rid, len(row["regex"])))
        if "\\t" in row["regex"]:
            errors.append("%s regex 含 \\t" % rid)
        kw = row["keywords"].split("|")
        if not (2 <= len(kw) <= 5) or any(not k.strip() for k in kw):
            errors.append("%s keywords 不是 2-5 个有效词: %r" % (rid, row["keywords"]))
        if not row["advice"] or not row["next"]:
            errors.append("%s advice/next 为空" % rid)
        if "|" not in row["next"]:
            errors.append("%s next 缺少 | 分隔" % rid)
        if any(ch in row["next"] for ch in [";", "；", "→", "->"]):
            errors.append("%s next 含不允许的分隔符/箭头" % rid)
        for col in ("category", "cause", "regex", "keywords", "advice", "next"):
            value = row[col]
            if "\t" in value or "\n" in value or "\r" in value:
                errors.append("%s %s 含 tab/换行" % (rid, col))
        bad_phrases = ["关闭 SELinux", "关闭selinux", "禁用 SELinux", "绕过", "自动重试", "关闭 selinux"]
        for phrase in bad_phrases:
            if phrase in row["advice"] or phrase in row["next"]:
                errors.append("%s advice/next 含不安全措辞: %s" % (rid, phrase))
        if row["regex"] in seen_regex:
            errors.append("%s regex 与 %s 重复" % (rid, seen_regex[row["regex"]]))
        seen_regex[row["regex"]] = rid
        # Java 正则常见危险/不兼容写法的显式拦截
        for bad in ["(?P<", "(?#", "\\Q", "\\E", "\\p{Lower}", "\\p{Upper}", "[[:", "(?i)", "(?m)", "(?s)"]:
            if bad in row["regex"]:
                errors.append("%s regex 含不兼容写法: %s" % (rid, bad))
        if "(?<" in row["regex"]:
            errors.append("%s regex 含命名/后顾组，需要人工确认" % rid)
        if rid in seen_ids:
            errors.append("ID 重复: %s" % rid)
        seen_ids.add(rid)

    # 额外检查 ID 连续（当前按加入顺序重新编号，天然连续）
    expected = {"D%03d" % i for i in range(1, len(rules) + 1)}
    if seen_ids != expected:
        errors.append("ID 不连续")
    return errors


def write_tsv(rules):
    columns = ["id", "category", "cause", "priority", "regex", "keywords", "advice", "next"]
    lines = []
    for row in rules:
        lines.append("\t".join(str(row[c]) for c in columns))
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text("\n".join(lines) + "\n", encoding="utf-8")


def main():
    build_all()
    errors = validate(RULES)
    if errors:
        for e in errors:
            print("ERROR:", e)
        print("校验失败，未写出规则文件", file=sys.stderr)
        return 1

    write_tsv(RULES)
    cats = Counter(r["category"] for r in RULES)
    causes = Counter(r["cause"] for r in RULES)
    print("规则数: %d" % len(RULES))
    print("category: " + ", ".join("%s=%d" % (k, cats[k]) for k in sorted(cats)))
    print("cause: " + ", ".join("%s=%d" % (k, causes[k]) for k in sorted(causes)))
    print("已写出: %s" % OUT)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
