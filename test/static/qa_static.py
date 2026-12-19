#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""调频·Root 的可重复静态 QA 审计（只读源码/APK，写 reports/qa-static.md）。

用法：
    python3 test/static/qa_static.py
    python3 test/static/qa_static.py --report reports/qa-static.md

退出码：0 = 无 FAIL（可有 WARN）；1 = 至少一个 FAIL；2 = 脚本自身/报告写入异常。
"""
from __future__ import annotations

import argparse
import hashlib
import re
import shutil
import subprocess
import sys
import json
import zipfile
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path
from typing import List, Optional, Sequence, Tuple

ROOT = Path(__file__).resolve().parents[2]
DEFAULT_REPORT = ROOT / "reports" / "qa-static.md"
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"

PASS, FAIL, WARN = "PASS", "FAIL", "WARN"


# --------------------------------------------------------------------------
# 基础工具
# --------------------------------------------------------------------------

def read_text(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def rel(path: Path) -> str:
    try:
        return str(path.relative_to(ROOT))
    except ValueError:
        return str(path)


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def line_of(src: str, pos: int) -> int:
    return src.count("\n", 0, max(0, pos)) + 1


def line_text(src: str, pos: int, limit: int = 180) -> str:
    start = src.rfind("\n", 0, pos) + 1
    end = src.find("\n", pos)
    if end < 0:
        end = len(src)
    text = src[start:end].strip()
    return text if len(text) <= limit else text[: limit - 1] + "…"


def find_line(src: str, pattern: str, start: int = 0) -> Optional[int]:
    m = re.search(pattern, src[start:])
    return line_of(src, start + m.start()) if m else None


def mask_range(chars: List[str], start: int, end: int) -> None:
    for i in range(start, min(end, len(chars))):
        if chars[i] not in "\r\n":
            chars[i] = " "


def sanitize_java(src: str, keep_strings: bool = False) -> str:
    """等长净化 Java 源码：去注释；keep_strings=False 时把字符串/字符字面量也清空。"""
    out = list(src)
    n = len(src)
    i = 0
    while i < n:
        c = src[i]
        if c == "/" and i + 1 < n and src[i + 1] == "/":
            j = i
            while j < n and src[j] not in "\r\n":
                j += 1
            mask_range(out, i, j)
            i = j
        elif c == "/" and i + 1 < n and src[i + 1] == "*":
            j = i + 2
            while j + 1 < n and not (src[j] == "*" and src[j + 1] == "/"):
                j += 1
            end = min(n, j + 2) if j + 1 < n else n
            mask_range(out, i, end)
            i = end
        elif c in ('"', "'"):
            quote = c
            j = i + 1
            while j < n:
                if src[j] == "\\":
                    j += 2
                    continue
                if src[j] == quote:
                    j += 1
                    break
                if src[j] in "\r\n" and quote == '"':
                    # 未闭合字符串：在行末止损，避免误吞整份文件。
                    break
                j += 1
            if not keep_strings:
                mask_range(out, i, j)
            i = j
        else:
            i += 1
    return "".join(out)


def find_matching_brace(src: str, open_idx: int, open_ch: str = "{", close_ch: str = "}") -> int:
    depth = 0
    for i in range(open_idx, len(src)):
        if src[i] == open_ch:
            depth += 1
        elif src[i] == close_ch:
            depth -= 1
            if depth == 0:
                return i
    return -1


@dataclass
class Span:
    name: str
    start: int
    open: int
    end: int

    @property
    def line(self) -> int:
        return 0  # filled by caller when needed


def method_span(clean: str, name: str) -> Optional[Span]:
    """在净化后的源码中找方法声明并返回方法整体 [start, end] 及方法体大括号位置。"""
    pat = re.compile(
        r"(?m)^[ \t]*(?:(?:public|protected|private|static|final|synchronized|abstract|native|strictfp)\s+)*"
        r"[\w.$<>\[\], ?]+\s+" + re.escape(name) + r"\s*\([^;{}]*\)"
        r"\s*(?:throws\s+[^{;]+)?\{"
    )
    m = pat.search(clean)
    if not m:
        return None
    open_idx = clean.rfind("{", m.start(), m.end())
    if open_idx < 0:
        return None
    end = find_matching_brace(clean, open_idx)
    if end < 0:
        return None
    return Span(name=name, start=m.start(), open=open_idx, end=end)


def first_method_line(src: str, span: Span) -> int:
    return line_of(src, span.start)


@dataclass
class Result:
    id: str
    section: str
    title: str
    status: str
    detail: str
    evidence: List[str] = field(default_factory=list)


class Audit:
    def __init__(self) -> None:
        self.results: List[Result] = []

    def add(self, ident: str, section: str, title: str, status: str,
            detail: str, evidence: Optional[Sequence[str]] = None) -> None:
        if status not in (PASS, FAIL, WARN):
            status = FAIL
        self.results.append(Result(ident, section, title, status, detail,
                                   list(evidence or [])))

    def counts(self) -> Tuple[int, int, int]:
        p = sum(1 for r in self.results if r.status == PASS)
        f = sum(1 for r in self.results if r.status == FAIL)
        w = sum(1 for r in self.results if r.status == WARN)
        return p, f, w


# --------------------------------------------------------------------------
# 1) Manifest
# --------------------------------------------------------------------------

def check_manifest(audit: Audit, root: Path) -> dict:
    manifest = root / "AndroidManifest.xml"
    info = {"package": None, "minSdk": None, "targetSdk": None, "permissions": [],
            "versionName": None, "versionCode": None}
    section = "1) Manifest"
    try:
        import xml.etree.ElementTree as ET
        tree = ET.parse(manifest)
        el = tree.getroot()
    except Exception as e:
        audit.add("MANIFEST_PARSE", section, "Manifest XML 可解析", FAIL,
                  "解析失败：%s: %s" % (type(e).__name__, e), [rel(manifest)])
        for ident, title in [
            ("MANIFEST_PACKAGE_SDK", "包名 com.dsh.perf.root 与 minSdk 24 / targetSdk 28"),
            ("MANIFEST_PERMISSIONS", "申请 INTERNET、Shizuku API_V23、启动历史、安装 APK、可选通知与悬浮球权限"),
            ("MANIFEST_BACKUP", "allowBackup=false"),
            ("MANIFEST_EXPORTED", "MainActivity、ShizukuProvider 与系统绑定磁贴 Service exported=true 且仅 MainActivity 带 LAUNCHER"),
            ("SHIZUKU_PROVIDER_META", "ShizukuProvider 受系统权限保护且 V3_SUPPORT meta-data=true"),
        ]:
            audit.add(ident, section, title, FAIL, "Manifest 解析失败，无法校验", [rel(manifest)])
        return info

    def a(el_, name: str) -> Optional[str]:
        return el_.get(ANDROID_NS + name)

    package = el.get("package")
    info["package"] = package
    uses_sdk = el.find("uses-sdk")
    min_sdk = a(uses_sdk, "minSdkVersion") if uses_sdk is not None else None
    target_sdk = a(uses_sdk, "targetSdkVersion") if uses_sdk is not None else None
    info["minSdk"], info["targetSdk"] = min_sdk, target_sdk
    info["versionName"] = a(el, "versionName")
    info["versionCode"] = a(el, "versionCode")
    src_manifest = manifest.read_text(encoding="utf-8", errors="replace")

    pkg_ok = package == "com.dsh.perf.root"
    sdk_ok = min_sdk == "24" and target_sdk == "28"
    audit.add(
        "MANIFEST_PACKAGE_SDK", section,
        "包名 com.dsh.perf.root 与 minSdk 24 / targetSdk 28",
        PASS if (pkg_ok and sdk_ok) else FAIL,
        "package=%s，minSdk=%s，targetSdk=%s" % (package, min_sdk, target_sdk),
        ["%s: package=%s, minSdk=%s, targetSdk=%s" % (rel(manifest), package, min_sdk, target_sdk)],
    )

    perm_els = list(el.findall("uses-permission")) + list(el.findall("uses-permission-sdk-23"))
    perms = [a(p, "name") for p in perm_els]
    info["permissions"] = [p for p in perms if p]
    expected_perms = {"android.permission.INTERNET", "moe.shizuku.manager.permission.API_V23",
                      "android.permission.RECEIVE_BOOT_COMPLETED",
                      "android.permission.REQUEST_INSTALL_PACKAGES",
                      "android.permission.POST_NOTIFICATIONS",
                      "android.permission.SYSTEM_ALERT_WINDOW",
                      "android.permission.FOREGROUND_SERVICE"}
    perms_ok = bool(perms) and set(perms) == expected_perms and set(info["permissions"]) == expected_perms
    perm_lines = []
    for m in re.finditer(r"<uses-permission[^>]*android:name\s*=\s*\"([^\"]+)\"", src_manifest):
        perm_lines.append("%s:%d uses-permission %s" % (rel(manifest), line_of(src_manifest, m.start()), m.group(1)))
    audit.add(
        "MANIFEST_PERMISSIONS", section, "申请 INTERNET、Shizuku API_V23、启动历史、安装 APK、可选通知与悬浮球权限",
        PASS if perms_ok else FAIL,
        "声明的权限：%s" % (perms if perms else "（无）"),
        perm_lines or [rel(manifest)],
    )

    app = el.find("application")
    allow_backup = a(app, "allowBackup") if app is not None else None
    audit.add(
        "MANIFEST_BACKUP", section, "allowBackup=false",
        PASS if allow_backup == "false" else FAIL,
        "application android:allowBackup=%s" % allow_backup,
        ["%s: application android:allowBackup=%s" % (rel(manifest), allow_backup)],
    )

    expected_main = "com.dsh.perf.root.MainActivity"
    exported_true = []
    system_bound_exported = []
    launcher_components = []
    main_exported = False
    main_launcher = False
    if app is not None:
        for tag in ("activity", "activity-alias", "service", "receiver", "provider"):
            for comp in app.findall(tag):
                raw_name = a(comp, "name") or ""
                if raw_name.startswith("."):
                    full = (package or "") + raw_name
                elif "." not in raw_name:
                    full = (package or "") + "." + raw_name
                else:
                    full = raw_name
                if a(comp, "exported") == "true":
                    exported_true.append(full)
                    if tag == "service" and a(comp, "permission") == "android.permission.BIND_QUICK_SETTINGS_TILE":
                        has_tile = False
                        for inf in comp.findall("intent-filter"):
                            actions = {(a(x, "name") or "") for x in inf.findall("action")}
                            if "android.service.quicksettings.action.QS_TILE" in actions:
                                has_tile = True
                        if has_tile:
                            system_bound_exported.append(full)
                has_launcher = False
                for inf in comp.findall("intent-filter"):
                    actions = {(a(x, "name") or "") for x in inf.findall("action")}
                    cats = {(a(x, "name") or "") for x in inf.findall("category")}
                    if "android.intent.action.MAIN" in actions and "android.intent.category.LAUNCHER" in cats:
                        has_launcher = True
                if has_launcher:
                    launcher_components.append(full)
                if full == expected_main and tag == "activity":
                    main_exported = a(comp, "exported") == "true"
                    main_launcher = has_launcher
    expected_exported = sorted([expected_main, "rikka.shizuku.ShizukuProvider"] + system_bound_exported)
    exported_ok = sorted(set(exported_true)) == expected_exported and main_exported \
        and main_launcher and launcher_components == [expected_main]
    detail = "exported=true: %s；带 MAIN/LAUNCHER: %s；MainActivity exported=true: %s，带 LAUNCHER: %s" % (
        exported_true or "无", launcher_components or "无", main_exported, main_launcher)
    ev = []
    for pat in (r"android:name\s*=\s*\"\.MainActivity\"", r"android:exported\s*=\s*\"true\"",
                r"android.intent.category.LAUNCHER"):
        ln = find_line(src_manifest, pat)
        if ln:
            ev.append("%s:%d %s" % (rel(manifest), ln, pat))
    audit.add(
        "MANIFEST_EXPORTED", section, "MainActivity、ShizukuProvider 与系统绑定磁贴 Service exported=true 且仅 MainActivity 带 LAUNCHER",
        PASS if exported_ok else FAIL, detail, ev or [rel(manifest)],
    )

    # ShizukuProvider 的 manifest 配置：exported 已由上面覆盖，这里补权限、authority 与 V3_SUPPORT。
    providers = []
    if app is not None:
        providers = [p for p in app.findall("provider")
                     if (a(p, "name") or "") == "rikka.shizuku.ShizukuProvider"]
    v3_support = None
    if app is not None:
        for meta in app.findall("meta-data"):
            if (a(meta, "name") or "") == "moe.shizuku.client.V3_SUPPORT":
                v3_support = a(meta, "value")
    provider_problems: List[str] = []
    if len(providers) != 1:
        provider_problems.append("ShizukuProvider 数量为 %d（应为 1）" % len(providers))
    else:
        prov = providers[0]
        expected_authority = (package or "") + ".shizuku"
        authority = a(prov, "authorities") or ""
        if authority not in (expected_authority, "${applicationId}.shizuku"):
            provider_problems.append("authorities=%s（应为 %s 或 ${applicationId}.shizuku）" % (
                authority, expected_authority))
        if a(prov, "exported") != "true":
            provider_problems.append("exported=%s（应为 true）" % a(prov, "exported"))
        if a(prov, "enabled") != "true":
            provider_problems.append("enabled=%s（应为 true）" % a(prov, "enabled"))
        if a(prov, "multiprocess") != "false":
            provider_problems.append("multiprocess=%s（应为 false）" % a(prov, "multiprocess"))
        if a(prov, "permission") != "android.permission.INTERACT_ACROSS_USERS_FULL":
            provider_problems.append(
                "permission=%s（应为 android.permission.INTERACT_ACROSS_USERS_FULL）" % a(prov, "permission"))
    if v3_support != "true":
        provider_problems.append("moe.shizuku.client.V3_SUPPORT meta-data=%s（应为 true）" % v3_support)
    shizuku_manifest_ok = not provider_problems
    ev = []
    for pat in (r"rikka\.shizuku\.ShizukuProvider", r"android:permission\s*=\s*\"android\.permission\.INTERACT_ACROSS_USERS_FULL\"",
                r"moe\.shizuku\.client\.V3_SUPPORT", r"android:authorities\s*=\s*\"com\.dsh\.perf\.root\.shizuku\""):
        ln = find_line(src_manifest, pat)
        if ln:
            ev.append("%s:%d %s" % (rel(manifest), ln, pat))
    audit.add(
        "SHIZUKU_PROVIDER_META", section,
        "ShizukuProvider 受系统权限保护且 V3_SUPPORT meta-data=true",
        PASS if shizuku_manifest_ok else FAIL,
        ("Provider 配置完整：authorities=%s，exported=true，enabled=true，multiprocess=false，"
         "permission=INTERACT_ACROSS_USERS_FULL；meta-data V3_SUPPORT=true。"
         "API_V23 以 uses-permission 声明，由 MANIFEST_PERMISSIONS 单独校验。"
         % ((a(providers[0], "authorities") if len(providers) == 1 else "N/A")))
        if shizuku_manifest_ok else "；".join(provider_problems),
        ev or [rel(manifest)],
    )
    return info


# --------------------------------------------------------------------------
# 2) assets/legal 与 LegalDocs
# --------------------------------------------------------------------------

PLACEHOLDER_RE = re.compile(r"\[([^\[\]\n]{1,60})\]")
LEGAL_EXPECTED_FILES = ["01-device-auth.md", "02-risk.md"]


def check_legal(audit: Audit, root: Path) -> None:
    section = "2) 协议与 assets/legal"
    legal_src = root / "src/com/dsh/perf/root/LegalDocs.java"
    files: List[str] = []
    titles: List[str] = []
    legal_title = "LegalDocs.FILES 恰好 2 份协议（01-device-auth / 02-risk）且 TITLES 对齐"
    if legal_src.exists():
        nocomment = sanitize_java(legal_src.read_text(encoding="utf-8"), keep_strings=True)
        m = re.search(r"\bFILES\s*=\s*\{(.*?)\}\s*;", nocomment, re.S)
        if m:
            files = re.findall(r'"([^"]+)"', m.group(1))
        tm = re.search(r"\bTITLES\s*=\s*\{(.*?)\}\s*;", nocomment, re.S)
        if tm:
            titles = re.findall(r'"([^"]+)"', tm.group(1))
        decl_ok = (files == LEGAL_EXPECTED_FILES and len(set(files)) == len(files)
                   and len(titles) == len(files))
        audit.add(
            "LEGAL_FILES_DECL", section, legal_title,
            PASS if decl_ok else FAIL,
            "解析到 %d 个文件条目：%s；TITLES %d 个：%s" % (
                len(files), files, len(titles), titles),
            ["%s:%d" % (rel(legal_src), find_line(legal_src.read_text(encoding="utf-8"), r"\bFILES\s*=") or 0)],
        )
    else:
        audit.add("LEGAL_FILES_DECL", section, legal_title, FAIL,
                  "找不到 LegalDocs.java", [rel(legal_src)])

    assets_dir = root / "assets/legal"
    actual: List[str] = []
    problems: List[str] = []
    chars = 0
    if assets_dir.is_dir():
        actual = sorted(p.name for p in assets_dir.iterdir() if p.is_file())
        missing = sorted(set(LEGAL_EXPECTED_FILES) - set(actual))
        extra = sorted(set(actual) - set(LEGAL_EXPECTED_FILES))
        if missing:
            problems.append("assets 缺少：%s" % missing)
        if extra:
            problems.append("assets 多出：%s" % extra)
        if files != LEGAL_EXPECTED_FILES:
            problems.append("LegalDocs.FILES 与预期两份协议不一致")
        for name in sorted(set(LEGAL_EXPECTED_FILES) & set(actual)):
            p = assets_dir / name
            try:
                data = p.read_bytes()
                text = data.decode("utf-8", errors="strict")
                if not data or not text.strip():
                    problems.append("%s 为空" % name)
                else:
                    chars += len(text)
            except Exception as e:
                problems.append("%s 不是有效非空 UTF-8：%s" % (name, e))
    else:
        problems.append("assets/legal 不存在")
    assets_ok = (not problems and files == LEGAL_EXPECTED_FILES
                 and sorted(actual) == sorted(LEGAL_EXPECTED_FILES))
    audit.add(
        "LEGAL_ASSETS", section, "2 份协议文件与 FILES 一一对应且为非空 UTF-8",
        PASS if assets_ok else FAIL,
        ("%d 个文件，合计 %d 字符；%s" % (len(actual), chars, "均非空且 UTF-8 有效" if assets_ok
         else "；".join(problems))),
        ["%s: %s" % (rel(assets_dir), actual)],
    )

    # 占位符（WARN，不阻塞）
    placeholder_hits: List[Tuple[int, int, str, str]] = []
    for p in sorted(assets_dir.glob("*.md")) if assets_dir.is_dir() else []:
        try:
            text = p.read_text(encoding="utf-8", errors="replace")
        except Exception:
            continue
        for m in PLACEHOLDER_RE.finditer(text):
            content = m.group(1)
            after = text[m.end():m.end() + 1]
            if after in ("(", "["):
                continue
            if re.fullmatch(r"\s*[xX]?\s*", content) or re.fullmatch(r"\d+", content.strip()):
                continue
            placeholder_hits.append((0, line_of(text, m.start()), p.name, content))
    # TODO/待填 等额外占位提示
    todo_hits: List[Tuple[str, int, str]] = []
    for p in sorted(assets_dir.glob("*.md")) if assets_dir.is_dir() else []:
        try:
            text = p.read_text(encoding="utf-8", errors="replace")
        except Exception:
            continue
        for m in re.finditer(r"TODO|FIXME|待填|占位符", text):
            todo_hits.append((p.name, line_of(text, m.start()), line_text(text, m.start(), 100)))
    ph_ev = ["%s:%d [%s]" % (name, ln, content) for _, ln, name, content in placeholder_hits[:30]]
    if len(placeholder_hits) > 30:
        ph_ev.append("……共 %d 处占位符（仅展示前 30 处）" % len(placeholder_hits))
    ph_ev += ["%s:%d %s" % (name, ln, txt) for name, ln, txt in todo_hits[:10]]
    ph_detail = "发现 %d 处方括号占位符" % len(placeholder_hits)
    if todo_hits:
        ph_detail += "，另有 %d 处 TODO/待填/占位符文字" % len(todo_hits)
    audit.add(
        "LEGAL_PLACEHOLDERS", section, "协议中占位符检查（应为 WARN）",
        WARN if placeholder_hits else PASS,
        ph_detail + ("；" + "，".join(sorted({c for _, _, _, c in placeholder_hits})) if placeholder_hits else "；未发现"),
        ph_ev or ["assets/legal/*.md"],
    )

    docs_dir = root / "docs"
    if not docs_dir.exists():
        audit.add("DOCS_COUNT", section, "docs/ 文件数量", WARN,
                  "docs/ 目录不存在", [rel(docs_dir)])
    else:
        doc_files = sorted(p for p in docs_dir.rglob("*") if p.is_file())
        names = [str(p.relative_to(docs_dir)) for p in doc_files]
        audit.add(
            "DOCS_COUNT", section, "docs/ 文件数量",
            PASS if doc_files else WARN,
            "当前 %d 个文件%s" % (len(doc_files), "" if doc_files else "（目录存在但为空；任务未给最低数量，记为 WARN）"),
            (["docs/" + n for n in names[:20]] or [rel(docs_dir)]),
        )


# --------------------------------------------------------------------------
# 3) 首次门禁静态不变量
# --------------------------------------------------------------------------

FORBIDDEN_FIRST_GATE = [
    ("DeviceInfo.collect", r"\bDeviceInfo\s*\.\s*collect\b"),
    ("RootBridge", r"\bRootBridge\b"),
    ("Net.request", r"\bNet\s*\.\s*request\b"),
    ("Shizuku.requestPermission", r"\bShizukuBridge\s*\.\s*requestPermission\b|\bShizuku\s*\.\s*requestPermission\b"),
    ("Shizuku.bind", r"\bShizukuBridge\s*\.\s*bind\b|\bShizuku\s*\.\s*bindUserService\b"),
    ("Build.MODEL", r"\bBuild\s*\.\s*(?:MODEL|BRAND|DEVICE|PRODUCT|HARDWARE|FINGERPRINT|VERSION|SUPPORTED_ABIS)\b"),
    ("getprop", r"\bgetprop\b|\bgetProp\s*\("),
    ("openUrl", r"\bopenUrl\s*\("),
]


def first_gate_hits(clean: str, span: Span, src: str) -> List[Tuple[int, str, str]]:
    hits: List[Tuple[int, str, str]] = []
    body = clean[span.open:span.end + 1]
    for label, pat in FORBIDDEN_FIRST_GATE:
        for m in re.finditer(pat, body):
            pos = span.open + m.start()
            hits.append((pos, label, line_text(src, pos)))
    hits.sort(key=lambda x: x[0])
    return hits


def consent_guard_blocks(clean: str) -> Tuple[List[Tuple[int, int]], List[Tuple[int, int, int]]]:
    """返回 (positive_blocks, early_return_blocks)；early 元素为 (if_pos, open, close)。"""
    pos_blocks: List[Tuple[int, int]] = []
    early_blocks: List[Tuple[int, int, int]] = []
    pos_re = re.compile(r"\bif\s*\(\s*consentValid\s*\(\s*\)\s*\)\s*\{")
    neg_re = re.compile(r"\bif\s*\(\s*!\s*consentValid\s*\(\s*\)\s*\)\s*\{")
    for m in pos_re.finditer(clean):
        open_idx = clean.find("{", m.start(), m.end())
        close = find_matching_brace(clean, open_idx)
        if close > 0:
            pos_blocks.append((open_idx, close))
    for m in neg_re.finditer(clean):
        open_idx = clean.find("{", m.start(), m.end())
        close = find_matching_brace(clean, open_idx)
        if close > 0 and re.search(r"\b(?:return|throw)\b", clean[open_idx:close + 1]):
            early_blocks.append((m.start(), open_idx, close))
    return pos_blocks, early_blocks


def is_first_gate_guarded(pos: int, pos_blocks: Sequence[Tuple[int, int]],
                          early_blocks: Sequence[Tuple[int, int, int]]) -> bool:
    if any(a <= pos <= b for a, b in pos_blocks):
        return True
    # 早退式：if (!consentValid()) { ... return/throw ... } 之后的代码视为已过门禁。
    if any(start < pos and close < pos for start, _open, close in early_blocks):
        return True
    return False


def click_ranges(clean: str) -> List[Tuple[int, int]]:
    pat = re.compile(
        r"setOnClickListener\s*\(\s*(?:new\s+[A-Za-z_$][\w.$]*\s*\(\s*\)\s*\{|[A-Za-z_$][\w$]*\s*->\s*\{)"
    )
    ranges: List[Tuple[int, int]] = []
    for m in pat.finditer(clean):
        open_idx = clean.find("{", m.start(), m.end())
        close = find_matching_brace(clean, open_idx)
        if close > 0:
            ranges.append((open_idx, close))
    return ranges


def return_guards(clean: str, start: int, end: int) -> List[Tuple[int, str]]:
    """找出 [start, end) 内形如 if (...ready...isChecked...) return; 的入口守卫。"""
    guards: List[Tuple[int, str]] = []
    for m in re.finditer(r"\bif\s*\(", clean[start:end]):
        open_paren = start + m.end() - 1
        close_paren = find_matching_brace(clean, open_paren, "(", ")")
        if close_paren < 0 or close_paren > end:
            continue
        cond = clean[open_paren + 1:close_paren]
        tail = clean[close_paren + 1:min(end, close_paren + 60)]
        if "ready" in cond and "isChecked" in cond and re.match(r"\s*(?:\{\s*)?return\s*;", tail):
            guards.append((start + m.start(), cond.strip()))
    return guards


def check_release_consistency(audit: Audit, root: Path, manifest_info: dict) -> None:
    section = "6b) 文档与发布一致性"
    version = (manifest_info or {}).get("versionName") or ""
    code = (manifest_info or {}).get("versionCode") or ""
    readme = root / "README.md"
    release = root / "RELEASE.txt"
    security = root / "SECURITY.md"
    problems: List[str] = []
    evid: List[str] = []

    if not version or not code:
        problems.append("Manifest 缺少 versionName/versionCode")
    if readme.exists():
        first = readme.read_text(encoding="utf-8", errors="replace").splitlines()[:1]
        if not first or ("）" + version) not in first[0]:
            problems.append("README 标题版本与 Manifest 不一致（期望 %s）" % version)
        evid.append(rel(readme) + ": " + (first[0] if first else "（空）"))
    else:
        problems.append("缺少 README.md")

    if release.exists():
        text = release.read_text(encoding="utf-8", errors="replace")
        if version and ("提权tools " + version) not in text:
            problems.append("RELEASE.txt 未包含版本 %s" % version)
        if code and ("versionCode: " + code) not in text:
            problems.append("RELEASE.txt 的 versionCode 与 Manifest 不一致（期望 %s）" % code)
        if "APK SHA-256:" not in text:
            problems.append("RELEASE.txt 缺少 APK SHA-256")
        apk = root / "out" / "root.apk"
        if apk.exists():
            actual = sha256_file(apk)
            m = re.search(r"^APK SHA-256:\s*([0-9a-f]{64})\s*$", text, re.M)
            if not m or m.group(1) != actual:
                problems.append("RELEASE.txt 的 APK SHA-256 与 out/root.apk 不一致（实际 %s）" % actual)
            size = apk.stat().st_size
            ms = re.search(r"^APK 大小:\s*(\d+)\s*bytes", text, re.M)
            if not ms or int(ms.group(1)) != size:
                problems.append("RELEASE.txt 的 APK 大小与 out/root.apk 不一致（实际 %d）" % size)
            evid.append("APK sha256=%s size=%d" % (actual, size))
        else:
            evid.append("out/root.apk 不存在，跳过哈希/大小比对")
    else:
        problems.append("缺少 RELEASE.txt")

    placeholder = "https://github.com/placeholder/root-tools"
    for doc in (readme, security):
        if not doc.exists():
            continue
        t = doc.read_text(encoding="utf-8", errors="replace")
        if placeholder not in t:
            problems.append("%s 未标注当前占位仓库地址" % rel(doc))
        evid.append(rel(doc) + " 占位 URL 标注=" + ("有" if placeholder in t else "无"))
    about = root / "src" / "com" / "dsh" / "perf" / "root" / "AboutActivity.java"
    if about.exists():
        a = about.read_text(encoding="utf-8", errors="replace")
        if "placeholder" not in a and placeholder not in a:
            problems.append("AboutActivity 没有占位 URL 常量/标注")
        evid.append(rel(about) + " 占位 URL 常量/标注=" + ("有" if ("placeholder" in a or placeholder in a) else "无"))
    license_file = root / "LICENSE"
    if license_file.exists():
        lic = license_file.read_text(encoding="utf-8", errors="replace")
        if "Apache License" not in lic or "Version 2.0" not in lic:
            problems.append("LICENSE 不是 Apache-2.0 文本")
        evid.append(rel(license_file) + " Apache-2.0=" + ("是" if "Apache License" in lic and "Version 2.0" in lic else "否"))

    audit.add("DOCS_RELEASE_CONSISTENCY", section, "README/RELEASE/Manifest 版本、APK 哈希、占位 URL 与 LICENSE 一致",
              PASS if not problems else FAIL,
              "version=%s versionCode=%s；%s" % (version, code, "一致" if not problems else "；".join(problems)), evid)


def check_background_harness(audit: Audit, root: Path) -> None:
    section = "6c) 后台回滚验证与边界文档"
    problems: List[str] = []
    evid: List[str] = []
    required = [
        "tools/background_verify.sh",
        "tools/device/background_capability_verify.sh",
        "test/background/run.sh",
        "docs/BACKGROUND_VERIFY.md",
        "docs/SELINUX_BOUNDARY.md",
    ]
    for rel_path in required:
        fp = root / rel_path
        if not fp.exists():
            problems.append("缺少 " + rel_path)
        else:
            evid.append(rel_path + " (%d bytes)" % fp.stat().st_size)
    dev = root / "tools/device/background_capability_verify.sh"
    runner = root / "tools/background_verify.sh"
    if dev.exists():
        t = dev.read_text(encoding="utf-8", errors="replace")
        for pat, desc in [
            ("unshare -m", "私有 mount namespace"),
            ("--make-rprivate", "关闭挂载传播"),
            ("trap ", "异常清理 trap"),
            ("watchdog", "看门狗"),
            ("timeout ", "命令超时"),
            ("chcon", "SELinux 标签恢复"),
            ("sha256sum", "SHA-256 校验"),
            ("BGV_SNAPSHOT", "快照对比输出"),
        ]:
            if pat not in t:
                problems.append("设备脚本缺少 %s（%s）" % (pat, desc))
        clean = "\n".join(line.split("#", 1)[0] for line in t.splitlines())
        for pat, desc in [
            ("pm grant", "真实授权"), ("pm revoke", "真实撤销"), ("am start", "前台 UI"),
            ("input tap", "前台 UI 点击"), ("input text", "前台 UI 输入"),
        ]:
            if pat in clean:
                problems.append("设备脚本出现禁止项 %s（%s）" % (pat, desc))
    if runner.exists():
        t = runner.read_text(encoding="utf-8", errors="replace")
        for pat in ["reports/background-verify", "device.log", "jvm.log", "summary.md"]:
            if pat not in t:
                problems.append("宿主 runner 缺少 " + pat)
    selinux_doc = root / "docs/SELINUX_BOUNDARY.md"
    if selinux_doc.exists():
        t = selinux_doc.read_text(encoding="utf-8", errors="replace")
        for pat in ["不 apply", "全局", "load_policy", "哈希", "只检查"]:
            if pat not in t:
                problems.append("SELINUX_BOUNDARY.md 缺少边界说明：" + pat)
    audit.add("BACKGROUND_HARNESS_BOUNDARY", section,
              "后台隔离回滚脚本、静态自检、SELinux 边界文档齐全且无前台 UI/真实授权",
              PASS if not problems else FAIL,
              "齐全" if not problems else "；".join(problems), evid or [rel(root)])



def java_string_value(raw: str) -> str:
    """把 Java 字符串字面量内容（不含外层引号）还原成运行时字符串。"""
    out: List[str] = []
    i = 0
    n = len(raw)
    while i < n:
        c = raw[i]
        if c != "\\":
            out.append(c)
            i += 1
            continue
        i += 1
        if i >= n:
            break
        c = raw[i]
        i += 1
        if c == "n":
            out.append("\n")
        elif c == "r":
            out.append("\r")
        elif c == "t":
            out.append("\t")
        elif c == "b":
            out.append("\b")
        elif c == "f":
            out.append("\f")
        elif c == "0":
            out.append("\0")
        elif c == "u" and i + 4 <= n:
            try:
                out.append(chr(int(raw[i:i + 4], 16)))
                i += 4
            except ValueError:
                out.append("\\u")
        else:
            out.append(c)
    return "".join(out)


def chinese_java_literals(root: Path) -> List[Tuple[str, str]]:
    """提取源码里带汉字的双引号字面量，返回 (运行时字符串, 文件) 去重列表。"""
    found: List[Tuple[str, str]] = []
    seen = set()
    for path in java_files(root):
        try:
            src = path.read_text(encoding="utf-8", errors="replace")
        except Exception:
            continue
        clean = sanitize_java(src, keep_strings=True)
        for m in re.finditer(r'"((?:[^"\\]|\\.)*)"', clean, re.S):
            value = java_string_value(m.group(1))
            if re.search(r"[\u4e00-\u9fff]", value) and value not in seen:
                seen.add(value)
                found.append((value, rel(path)))
    return found


def check_i18n_and_engine_verify(audit: Audit, root: Path) -> None:
    section = "6d) 全应用英文、权限受限与 App 引擎受控复核"
    problems: List[str] = []
    evid: List[str] = []

    en_path = root / "assets/i18n/en.json"
    catalog: dict = {}
    if not en_path.exists():
        problems.append("缺少 assets/i18n/en.json")
    else:
        try:
            catalog = json.loads(en_path.read_text(encoding="utf-8"))
            evid.append("assets/i18n/en.json: %d keys, %d bytes" % (len(catalog), en_path.stat().st_size))
        except Exception as e:
            problems.append("en.json 不是合法 JSON：%s" % e)

    if catalog:
        bad_values = [k for k, v in catalog.items() if not isinstance(v, str) or not v]
        cjk_values = [k for k, v in catalog.items() if isinstance(v, str) and re.search(r"[\u4e00-\u9fff]", v)]
        if bad_values:
            problems.append("英文资源有空值/非字符串值：%s" % bad_values[:5])
        if cjk_values:
            problems.append("英文资源仍含汉字：%s" % cjk_values[:5])
        lits = chinese_java_literals(root)
        missing = sorted({v for v, _ in lits if v not in catalog})
        if missing:
            problems.append("源码中文串缺英文资源（%d）：%s" % (len(missing), " / ".join(repr(x)[:60] for x in missing[:8])))
        evid.append("源码中文串 %d 个；英文资源缺 %d 个" % (len(lits), len(missing)))

    # 所有普通文本控件、Toast 与抽屉 Builder 必须走统一本地化入口。
    direct = []
    for path in java_files(root):
        src = path.read_text(encoding="utf-8", errors="replace")
        clean = sanitize_java(src)
        for pat in [r"new\s+TextView\s*\(", r"new\s+Button\s*\(", r"new\s+CheckBox\s*\(",
                    r"new\s+EditText\s*\(", r"new\s+AlertDialog\.Builder\s*\("]:
            if re.search(pat, clean):
                direct.append(rel(path) + ":" + pat)
    if direct:
        problems.append("存在绕过本地化控件的直接创建：" + "；".join(direct[:8]))
    for rel_path, needles in [
        ("src/com/dsh/perf/root/LocalizedViews.java", ["class LTextView", "class LButton", "class LCheckBox", "setText("]),
        ("src/com/dsh/perf/root/Ui.java", ["new LTextView", "new LButton", "new LCheckBox", "En.t(c, hint)"]),
        ("src/com/dsh/perf/root/GlassSheet.java", ["En.t(context, title)", "En.t(context, message)",
                                                   "En.t(context, text)", "setItems(CharSequence[]"]),
        ("src/com/dsh/perf/root/PhraseCatalog.java", ["startsWith(key.source", "exact.get(source)"]),
        ("src/com/dsh/perf/root/En.java", ["i18n/en.json", "I18n.english(c)"]),
    ]:
        fp = root / rel_path
        if not fp.exists():
            problems.append("缺少本地化实现 " + rel_path)
            continue
        t = fp.read_text(encoding="utf-8", errors="replace")
        for n in needles:
            if n not in t:
                problems.append("%s 缺少本地化接线：%s" % (rel_path, n))
        evid.append(rel_path)

    # 设置/主题页不能再声明旧页面仍为中文。
    for rel_path, forbidden in [
        ("src/com/dsh/perf/root/SettingsActivity.java", ["旧工具页仍为中文", "remain Chinese"]),
        ("src/com/dsh/perf/root/ThemeActivity.java", ["仍未覆盖所有旧工具页", "still incomplete"]),
    ]:
        fp = root / rel_path
        if fp.exists():
            t = fp.read_text(encoding="utf-8", errors="replace")
            for f in forbidden:
                if f in t:
                    problems.append("%s 仍保留未完成英文声明：%s" % (rel_path, f))

    # 权限受限分支：悬浮窗从系统设置返回后必须回读并明确提示；自动化也要明确标记。
    main = root / "src/com/dsh/perf/root/MainActivity.java"
    if main.exists():
        t = main.read_text(encoding="utf-8", errors="replace")
        for n in ["consumePendingDenied", "权限受限：未授予悬浮窗权限", "权限受限：需要悬浮窗权限",
                  "权限受限：需要通知权限", "showOverlayPermissionDenied"]:
            if n not in t:
                problems.append("MainActivity 缺少权限受限路径：" + n)
    auto = root / "src/com/dsh/perf/root/AutomationActivity.java"
    if auto.exists():
        t = auto.read_text(encoding="utf-8", errors="replace")
        if "权限受限：需要通知权限" not in t:
            problems.append("AutomationActivity 缺少权限受限提示")
    fbs = root / "src/com/dsh/perf/root/FloatingBallService.java"
    if fbs.exists() and "consumePendingDenied" not in fbs.read_text(encoding="utf-8", errors="replace"):
        problems.append("FloatingBallService 缺少拒绝标记消费逻辑")

    # App 引擎受控复核：最终 APK 内的类 + 私有命名空间脚本 + app_process；不能有 UI/授权副作用。
    verify_main = root / "src/com/dsh/perf/root/CapabilityVerifyMain.java"
    dev = root / "tools/device/app_engine_capability_verify.sh"
    runner = root / "tools/app_engine_verify.sh"
    for fp in [verify_main, dev, runner]:
        if not fp.exists():
            problems.append("缺少受控引擎复核文件 " + rel(fp))
        else:
            evid.append(rel(fp) + " (%d bytes)" % fp.stat().st_size)
    if verify_main.exists():
        t = verify_main.read_text(encoding="utf-8", errors="replace")
        for n in ["CapabilityExecutor.apply(pack, runner)", "CapabilityExecutor.rollback(record, runner)",
                  "snapshotDir", "hosts.orig", "AEV_RESULT"]:
            if n not in t:
                problems.append("CapabilityVerifyMain 缺少引擎整链调用：" + n)
        vclean = sanitize_java(t)
        if "pm grant" in vclean or "pm revoke" in vclean:
            problems.append("CapabilityVerifyMain 不得执行 pm grant/revoke")
    if dev.exists():
        t = dev.read_text(encoding="utf-8", errors="replace")
        for n in ["unshare", "--make-rprivate", "app_process", "CapabilityVerifyMain", "--baseline",
                  "AEV_RESULT", "cleanup_outer", "rm -rf"]:
            if n not in t:
                problems.append("App 引擎设备脚本缺少：" + n)
        clean = "\n".join(line.split("#", 1)[0] for line in t.splitlines())
        for pat in ["pm grant", "pm revoke", "am start", "input tap", "input text", "pm install"]:
            if pat in clean:
                problems.append("App 引擎设备脚本出现禁止项：" + pat)
    if runner.exists():
        t = runner.read_text(encoding="utf-8", errors="replace")
        for n in ["reports/app-engine-verify", "device.log", "device-snapshot-diff.txt", "summary.md",
                  "expected_apk_sha", "package_perms"]:
            if n not in t:
                problems.append("App 引擎宿主 runner 缺少：" + n)
    manifest = root / "AndroidManifest.xml"
    if manifest.exists() and "CapabilityVerifyMain" in manifest.read_text(encoding="utf-8", errors="replace"):
        problems.append("CapabilityVerifyMain 不得注册为 Activity/Service/Receiver")

    # 权限拒绝/隐藏要求必须由测试覆盖，真实第三方授权继续保持待单测标注。
    test = root / "test/capability/CapabilityExecutorTest.java"
    if test.exists():
        t = test.read_text(encoding="utf-8", errors="replace")
        for n in ["testAuthorizeDeniedByAppOpsRollsBackHosts", "denyGrant", "testAuthorizeMissingEntryBlocksWholePack"]:
            if n not in t:
                problems.append("权限拒绝/缺条目测试缺少：" + n)
    i18n_run = root / "test/i18n/run.sh"
    if not i18n_run.exists() or "PhraseCatalogTest" not in i18n_run.read_text(encoding="utf-8", errors="replace"):
        problems.append("语言测试未接入 PhraseCatalogTest")

    # 最终 APK 必须打包英文资源（若 out/root.apk 已构建）。
    apk = root / "out/root.apk"
    if apk.exists() and en_path.exists():
        try:
            with zipfile.ZipFile(apk) as z:
                packed = z.read("assets/i18n/en.json")
            import hashlib
            if hashlib.sha256(packed).hexdigest() != sha256_file(en_path):
                problems.append("out/root.apk 内 en.json 与源码资源哈希不一致")
            else:
                evid.append("out/root.apk 已打包 en.json（SHA-256 一致）")
        except Exception as e:
            problems.append("out/root.apk 未打包英文资源：%s" % e)

    audit.add("I18N_ENGINE_PERMISSION_VERIFY", section,
              "英文资源全覆盖、控件接线、权限受限分支、APK 内探针与私有命名空间复核脚本",
              PASS if not problems else FAIL,
              "齐全" if not problems else "；".join(problems), evid or [rel(root)])

def check_first_gate(audit: Audit, root: Path) -> None:
    section = "3) 首次门禁静态不变量"
    ma = root / "src/com/dsh/perf/root/MainActivity.java"
    if not ma.exists():
        for ident in ("GATE_WELCOME", "GATE_ONCREATE", "GATE_CONSENT_VALID", "GATE_RENDER",
                      "GATE_SAVE_CONSENT_CLICK", "GATE_WELCOME_SINGLE",
                      "GATE_COUNTDOWN_3S", "GATE_COLLECT_SITES"):
            audit.add(ident, section, "首次门禁", FAIL, "找不到 MainActivity.java", [rel(ma)])
        return
    src = ma.read_text(encoding="utf-8")
    clean = sanitize_java(src, keep_strings=False)
    nocomment = sanitize_java(src, keep_strings=True)
    path_ev = rel(ma)

    # consentValid 定义与核心条件
    cv = method_span(clean, "consentValid")
    all_ok = True
    ev: List[str] = []
    if not cv:
        all_ok = False
        ev.append("%s: 未找到 consentValid()" % path_ev)
    else:
        body_clean = clean[cv.open:cv.end + 1]
        body_nc = nocomment[cv.open:cv.end + 1]
        accepted_ok = "getBoolean" in body_clean and '"accepted"' in body_nc
        terms_ok = "TERMS_VERSION" in body_clean and '"terms_version"' in body_nc
        docs_ok = "docs_hash" in body_nc and "docsHash" in body_clean
        all_ok = accepted_ok and terms_ok and docs_ok
        ev.append("%s:%d consentValid()：accepted、TERMS_VERSION、docs_hash 三项=%s" % (
            path_ev, first_method_line(src, cv), all_ok))
        if not accepted_ok:
            ev.append("  缺少 accepted 布尔检查")
        if not terms_ok:
            ev.append("  缺少 TERMS_VERSION / terms_version 检查")
        if not docs_ok:
            ev.append("  缺少 docs_hash / docsHash 检查")
    audit.add(
        "GATE_CONSENT_VALID", section, "consentValid() 门禁存在并绑定 accepted/版本/文档哈希",
        PASS if all_ok else FAIL,
        "consentValid() 检查已接受标志、协议版本与 2 份协议整体哈希" if all_ok
        else "consentValid() 缺失或不完整",
        ev,
    )

    # buildWelcome：页面加载路径不得出现禁用调用；用户点击回调内的调用单独列出，
    # 是否合规由 GATE_SAVE_CONSENT_CLICK / GATE_COUNTDOWN_3S / GATE_COLLECT_SITES 校验。
    bw = method_span(clean, "buildWelcome")
    if not bw:
        audit.add("GATE_WELCOME", section, "buildWelcome() 页面加载路径不调用设备/网络/提权代码", FAIL,
                  "未找到 buildWelcome()", [path_ev])
    else:
        clicks = click_ranges(clean)
        all_hits = first_gate_hits(clean, bw, src)
        load_hits = [h for h in all_hits
                     if not any(r[0] <= h[0] <= r[1] for r in clicks)]
        click_hits = [h for h in all_hits if h not in load_hits]
        ev = ["%s:%d [%s] %s" % (path_ev, line_of(src, pos), label, text)
              for pos, label, text in load_hits]
        ev += ["%s:%d [%s]（用户点击回调内）%s" % (
            path_ev, line_of(src, pos), label, text) for pos, label, text in click_hits]
        if not load_hits and not click_hits:
            ev = ["%s:%d buildWelcome() 未命中禁用标识" % (
                path_ev, first_method_line(src, bw))]
        if load_hits:
            status = FAIL
            detail = "页面加载路径命中 %d 处禁用标识" % len(load_hits)
        elif click_hits:
            status = PASS
            detail = ("页面加载路径未命中；%d 处位于用户点击回调内，"
                      "交由点击门禁/3 秒倒计时/采集点检查验证" % len(click_hits))
        else:
            status = PASS
            detail = "页面加载路径未命中 DeviceInfo.collect/RootBridge/Net.request/Shizuku 请求/Build.*/getprop/openUrl"
        audit.add(
            "GATE_WELCOME", section, "buildWelcome() 页面加载路径不调用设备/网络/提权代码",
            status, detail,
            ev,
        )

    # onCreate：禁用调用只允许在 consentValid 正分支/早退保护之后
    oc = method_span(clean, "onCreate")
    if not oc:
        audit.add("GATE_ONCREATE", section, "onCreate() 的设备读取受 consentValid 保护", FAIL,
                  "未找到 onCreate()", [path_ev])
    else:
        hits = first_gate_hits(clean, oc, src)
        pos_blocks, early_blocks = consent_guard_blocks(clean)
        unguarded = []
        ev = []
        for pos, label, text in hits:
            guarded = is_first_gate_guarded(pos, pos_blocks, early_blocks)
            if not guarded:
                unguarded.append((pos, label))
            ev.append("%s:%d [%s]%s %s" % (
                path_ev, line_of(src, pos), label,
                "（已由 consentValid 守卫）" if guarded else "（未守卫）", text))
        if not hits:
            ev = ["%s:%d onCreate() 未命中禁用标识" % (path_ev, first_method_line(src, oc))]
        if hits and not unguarded:
            detail = "命中 %d 处，均位于 consentValid 守卫内；首次启动不读取设备/不联网" % len(hits)
            status = PASS
        elif not hits:
            detail = "未出现禁用标识（首次启动安全）"
            status = PASS
        else:
            detail = "发现 %d 处未守卫的禁用标识：%s" % (
                len(unguarded), ", ".join("%s@L%d" % (lab, line_of(src, p)) for p, lab in unguarded))
            status = FAIL
        audit.add(
            "GATE_ONCREATE", section, "onCreate() 的设备读取受 consentValid 保护",
            status, detail, ev,
        )

    # render：进入主页任何分支前先校验 consentValid
    rn = method_span(clean, "render")
    if not rn:
        audit.add("GATE_RENDER", section, "render() 在设备读取前重置未同意页面", FAIL,
                  "未找到 render()", [path_ev])
    else:
        body = clean[rn.open:rn.end + 1]
        guard = re.search(
            r"if\s*\(\s*page\s*>=\s*P_HOME\s*&&\s*!\s*consentValid\s*\(\s*\)\s*\)\s*(?:\{\s*)?page\s*=\s*P_WELCOME\s*;",
            body,
        )
        collects = list(re.finditer(r"\bDeviceInfo\s*\.\s*collect\b", body))
        first_collect = collects[0].start() if collects else -1
        guard_pos = rn.open + guard.start() if guard else -1
        collect_pos = rn.open + first_collect if first_collect >= 0 else -1
        if not guard:
            status, detail = FAIL, "未找到 `if (page >= P_HOME && !consentValid()) page = P_WELCOME` 守卫"
            ev = ["%s:%d render()" % (path_ev, first_method_line(src, rn))]
        elif collect_pos >= 0 and guard_pos > collect_pos:
            status, detail = FAIL, "DeviceInfo.collect 出现在 consentValid 重置之前"
            ev = ["%s:%d guard" % (path_ev, line_of(src, guard_pos)),
                  "%s:%d DeviceInfo.collect" % (path_ev, line_of(src, collect_pos))]
        else:
            status = PASS
            detail = "检测到 page>=P_HOME && !consentValid() → P_WELCOME；设备读取位于守卫之后" + (
                "（L%d）" % line_of(src, collect_pos) if collect_pos >= 0 else "（render 内无直接 collect）")
            ev = ["%s:%d consentValid/P_WELCOME 守卫" % (path_ev, line_of(src, guard_pos))]
            if collect_pos >= 0:
                ev.append("%s:%d DeviceInfo.collect（守卫之后）" % (path_ev, line_of(src, collect_pos)))
        audit.add("GATE_RENDER", section, "render() 在设备读取前重置未同意页面", status, detail, ev)

    # saveConsent：只在用户点击回调内调用；点击回调里的设备读取在点击/保存之后
    sc = method_span(clean, "saveConsent")
    calls = []
    if sc:
        for m in re.finditer(r"\bsaveConsent\s*\(", clean):
            # 排除方法声明头部里的方法名
            if sc.start <= m.start() <= sc.open:
                continue
            calls.append(m.start())
    clicks = click_ranges(clean)
    problems: List[str] = []
    ev: List[str] = []
    if not sc:
        problems.append("未找到 saveConsent()")
    if not calls:
        problems.append("未找到 saveConsent(...) 调用点")
    call_in_click = []
    for pos in calls:
        inside = [r for r in clicks if r[0] <= pos <= r[1]]
        if not inside:
            problems.append("saveConsent 调用不在点击回调内（L%d）" % line_of(src, pos))
            continue
        call_in_click.append((pos, inside[0]))
        ev.append("%s:%d saveConsent() 位于点击回调内" % (path_ev, line_of(src, pos)))
        r0, r1 = inside[0]
        # 点击回调里，同意前不应该已经读取设备
        pre_collect = [m for m in re.finditer(r"\bDeviceInfo\s*\.\s*collect\b", clean[r0:r1])
                       if r0 + m.start() < pos]
        post_collect = [m for m in re.finditer(r"\bDeviceInfo\s*\.\s*collect\b", clean[r0:r1])
                        if r0 + m.start() > pos]
        if pre_collect:
            problems.append("点击回调内在 saveConsent 之前读取设备（L%d）" %
                            line_of(src, r0 + pre_collect[0].start()))
        for m in post_collect[:2]:
            ev.append("%s:%d 点击后 DeviceInfo.collect" % (path_ev, line_of(src, r0 + m.start())))
    # saveConsent 内若有 Build.* 读取，也只能随点击调用发生
    if sc:
        build_uses = list(re.finditer(r"\bBuild\s*\.\s*\w+", clean[sc.open:sc.end + 1]))
        for m in build_uses[:2]:
            ev.append("%s:%d saveConsent 内 %s（仅由点击调用）" % (
                path_ev, line_of(src, sc.open + m.start()),
                line_text(src, sc.open + m.start()).split(";")[0][:80]))
    status = PASS if not problems else FAIL
    detail = "所有 saveConsent 调用均在点击回调内，未在点击/保存之前读取设备" if not problems \
        else "；".join(problems)
    audit.add(
        "GATE_SAVE_CONSENT_CLICK", section, "saveConsent 与设备读取仅发生在用户点击之后",
        status, detail, ev or [path_ev],
    )

    # 单页「使用协议」：P_WELCOME + 风险开关；完整说明经 P_DETAILS 打开。
    # 旧 7 文档滚动流程（P_DOC/P_FINAL/buildDoc/buildFinal）应已删除。
    problems = []
    ev = []
    if not bw:
        problems.append("未找到 buildWelcome()")
        bw_clean, bw_nc = "", ""
    else:
        bw_clean = clean[bw.open:bw.end + 1]
        bw_nc = nocomment[bw.open:bw.end + 1]
    if not re.search(r"\bP_WELCOME\s*=\s*\d+\s*;", clean):
        problems.append("缺少 P_WELCOME 常量")
    if not re.search(r"\bP_DETAILS\s*=\s*\d+\s*;", clean):
        problems.append("缺少 P_DETAILS 常量")
    if not re.search(r"case\s+P_DETAILS\s*:", clean):
        problems.append("render() 缺少 case P_DETAILS")
    if not re.search(r"case\s+P_WELCOME\s*:", clean) and not re.search(r"default\s*:\s*v\s*=\s*buildWelcome", clean):
        problems.append("render() 缺少 P_WELCOME 构建分支（case P_WELCOME 或 default → buildWelcome）")
    bd = method_span(clean, "buildDetails")
    if not bd:
        problems.append("缺少 buildDetails()")
    elif not re.search(r"LegalDocs\s*\.\s*FILES", nocomment[bd.open:bd.end + 1]):
        problems.append("buildDetails() 未遍历 LegalDocs.FILES")
    details_click = False
    if bw:
        for r0, r1 in clicks:
            if bw.open <= r0 and r1 <= bw.end and re.search(
                    r"page\s*=\s*P_DETAILS\s*;", clean[r0:r1 + 1]):
                details_click = True
                break
    if not details_click:
        problems.append("buildWelcome 中没有点击打开 P_DETAILS 的完整说明入口")
    for label, needle in (("「使用协议」", "使用协议"),
                          ("「接受风险」开关", "接受风险"),
                          ("「查看完整说明」入口", "查看完整说明")):
        if needle not in bw_nc:
            problems.append("buildWelcome 缺少 %s" % label)
    if not re.search(r"\bSwitch\s+sw\s*=\s*new\s+Switch\s*\(\s*this\s*\)", bw_clean):
        problems.append("缺少接受风险 Switch 控件")
    if not re.search(r"\bsw\s*\.\s*setChecked\s*\(\s*false\s*\)", bw_clean):
        problems.append("接受风险开关默认未设为未勾选")
    if not re.search(r'sw\s*\.\s*setContentDescription\s*\(\s*"接受风险"\s*\)', bw_nc):
        problems.append("Switch 缺少「接受风险」内容描述")
    for label, pat in (
            ("P_DOC 常量", r"\bP_DOC\s*="),
            ("P_FINAL 常量", r"\bP_FINAL\s*="),
            ("P_DOC 分支", r"\bcase\s+P_DOC\s*:"),
            ("P_FINAL 分支", r"\bcase\s+P_FINAL\s*:"),
            ("buildWelcome → P_DOC", r"page\s*=\s*P_DOC\s*;"),
            ("buildDoc → P_FINAL", r"page\s*=\s*P_FINAL\s*;")):
        ln = find_line(clean, pat)
        if ln:
            problems.append("仍保留旧流程标识 %s（L%d）" % (label, ln))
    for name in ("buildDoc", "buildFinal"):
        old = method_span(clean, name)
        if old:
            problems.append("仍保留旧方法 %s()（L%d）" % (name, first_method_line(src, old)))
    for pat in (r"\bP_WELCOME\s*=", r"\bP_DETAILS\s*=", r"case\s+P_DETAILS\s*:"):
        ln = find_line(clean, pat)
        if ln:
            ev.append("%s:%d %s" % (path_ev, ln, pat))
    for pat in (r'"使用协议"', r'"接受风险"', r'"查看完整说明'):
        ln = find_line(nocomment, pat)
        if ln:
            ev.append("%s:%d %s" % (path_ev, ln, pat))
    audit.add(
        "GATE_WELCOME_SINGLE", section,
        "单页「使用协议」与风险开关/完整说明入口（P_DETAILS），旧 7 文档流程已移除",
        PASS if not problems else FAIL,
        "P_WELCOME 单页使用协议，风险开关默认关闭，完整说明经 P_DETAILS 打开并遍历 LegalDocs.FILES；"
        "P_DOC/P_FINAL/buildDoc/buildFinal 均已移除" if not problems else "；".join(problems),
        ev or [path_ev],
    )

    # 接受风险开关 + 3 秒倒计时 + 明确点击守卫 + saveConsent 先于 DeviceInfo.collect
    problems = []
    ev = []
    bw_clean = clean[bw.open:bw.end + 1] if bw else ""
    bw_nc = nocomment[bw.open:bw.end + 1] if bw else ""
    if not bw:
        problems.append("未找到 buildWelcome()")
    checks = [
        ("倒计时初值 3 秒", r"\bsecondsLeft\s*=\s*\{\s*3\s*\}\s*;"),
        ("ready 初值 false", r"\bready\s*=\s*\{\s*false\s*\}\s*;"),
        ("倒计时递减", r"\bsecondsLeft\s*\[\s*0\s*\]\s*--"),
        ("倒计时结束后 ready=true", r"\bready\s*\[\s*0\s*\]\s*=\s*true\s*;"),
        ("按钮初始禁用", r"Ui\s*\.\s*setEnabled\s*\(\s*accept\s*,\s*false\s*\)"),
        ("按钮仅在 ready 且开关勾选时启用", r"ready\s*\[\s*0\s*\]\s*&&\s*sw\s*\.\s*isChecked\s*\(\s*\)"),
    ]
    for label, pat in checks:
        if not re.search(pat, bw_clean):
            problems.append("缺少 " + label)
    step_ms = re.findall(r"\bpostDelayed\s*\(\s*(?:tick|this)\s*,\s*1000\s*\)", bw_clean)
    if len(step_ms) < 2:
        problems.append("缺少完整的 1 秒倒计时循环（初始 + 续期 postDelayed(1000)）")
    if "3S" not in bw_nc:
        problems.append("接受按钮初始文案不是「3S」")
    if "同意并进入" not in bw_nc:
        problems.append("倒计时结束按钮文案不是「同意并进入」")
    for label, pat in (("3 秒初值", r"\bsecondsLeft\s*=\s*\{\s*3\s*\}\s*;"),
                       ("1 秒步进", r"\bpostDelayed\s*\(\s*(?:tick|this)\s*,\s*1000\s*\)"),
                       ("倒计时完成", r"\bready\s*\[\s*0\s*\]\s*=\s*true\s*;")):
        ln = find_line(clean, pat) if bw else None
        if ln:
            ev.append("%s:%d %s" % (path_ev, ln, label))
    if "3S" in bw_nc:
        ln = find_line(nocomment, r'"3S"')
        if ln:
            ev.append("%s:%d 按钮初始文案 3S" % (path_ev, ln))
    if "同意并进入" in bw_nc:
        ln = find_line(nocomment, r'"同意并进入"')
        if ln:
            ev.append("%s:%d 倒计时结束按钮文案" % (path_ev, ln))
    accept_clicks = []
    if bw:
        for r0, r1 in clicks:
            if bw.open <= r0 and r1 <= bw.end and re.search(
                    r"\bsaveConsent\s*\(", clean[r0:r1 + 1]):
                accept_clicks.append((r0, r1))
    if len(accept_clicks) != 1:
        problems.append("buildWelcome 中调用 saveConsent 的点击回调数量为 %d（应为 1）" % len(accept_clicks))
    else:
        r0, r1 = accept_clicks[0]
        body = clean[r0:r1 + 1]
        sc_m = re.search(r"\bsaveConsent\s*\(", body)
        if not sc_m:
            problems.append("accept 点击内缺少 saveConsent()")
        else:
            guards = return_guards(clean, r0, r0 + sc_m.start())
            if not guards:
                problems.append("「同意并进入」点击内 saveConsent 前缺少 ready/isChecked 入口守卫")
            else:
                ev.append("%s:%d 点击入口守卫 %s" % (
                    path_ev, line_of(src, guards[0][0]), guards[0][1]))
            collect_m = re.search(r"\bDeviceInfo\s*\.\s*collect\b", body[sc_m.end():])
            if not collect_m:
                problems.append("saveConsent 之后未找到 DeviceInfo.collect（点击通过门禁后才读取设备）")
            else:
                ev.append("%s:%d saveConsent 之后 DeviceInfo.collect" % (
                    path_ev, line_of(src, r0 + sc_m.end() + collect_m.start())))
    audit.add(
        "GATE_COUNTDOWN_3S", section,
        "「同意并进入」需 3 秒倒计时 + 接受风险开关，点击后先 saveConsent 再读取设备",
        PASS if not problems else FAIL,
        "secondsLeft 初值 3、1 秒步进、完成后 ready=true；按钮初始禁用，点击内先校验 ready 与开关，"
        "再 saveConsent()，之后才 DeviceInfo.collect" if not problems else "；".join(problems),
        ev or [path_ev],
    )

    # 所有 DeviceInfo.collect 只允许出现在 consentValid 守卫内或带门禁的用户点击路径中。
    problems = []
    ev = []
    pos_blocks, early_blocks = consent_guard_blocks(clean)
    oc = method_span(clean, "onCreate")
    rn = method_span(clean, "render")
    collect_sites = list(re.finditer(r"\bDeviceInfo\s*\.\s*collect\b", clean))
    oc_pos = [b for b in pos_blocks if oc and oc.open <= b[0] and b[1] <= oc.end] if oc else []
    oc_early = [b for b in early_blocks if oc and oc.open <= b[0] and b[2] <= oc.end] if oc else []
    for m in collect_sites:
        pos = m.start()
        why = None
        if oc and oc.open <= pos <= oc.end:
            if any(a <= pos <= b for a, b in oc_pos) or any(s < pos and b < pos for s, _a, b in oc_early):
                why = "onCreate() 的 consentValid 守卫之后"
        if why is None and rn and rn.open <= pos <= rn.end:
            g = re.search(
                r"if\s*\(\s*page\s*>=\s*P_HOME\s*&&\s*!\s*consentValid\s*\(\s*\)\s*\)"
                r"\s*(?:\{\s*)?page\s*=\s*P_WELCOME\s*;",
                clean[rn.open:rn.end + 1])
            if g and pos > rn.open + g.end():
                why = "render() 的 consentValid/P_WELCOME 守卫之后"
        if why is None:
            for r0, r1 in clicks:
                if r0 <= pos <= r1:
                    body = clean[r0:r1 + 1]
                    sc_m = re.search(r"\bsaveConsent\s*\(", body)
                    if (sc_m and r0 + sc_m.end() < pos
                            and return_guards(clean, r0, r0 + sc_m.start())):
                        why = "用户点击回调内 saveConsent() 之后（带 ready/开关守卫）"
                        break
        if why:
            ev.append("%s:%d DeviceInfo.collect — %s" % (path_ev, line_of(src, pos), why))
        else:
            problems.append("DeviceInfo.collect 出现在不允许的路径（L%d）" % line_of(src, pos))
    audit.add(
        "GATE_COLLECT_SITES", section,
        "所有 DeviceInfo.collect 仅在 consentValid 守卫或带门禁的用户点击路径中",
        PASS if not problems else FAIL,
        ("扫描到 %d 处 DeviceInfo.collect，均位于 consentValid 守卫内或通过 3 秒倒计时/开关守卫的点击路径"
         % len(collect_sites)) if not problems else "；".join(problems),
        ev or [path_ev],
    )


# --------------------------------------------------------------------------
# 4) 逐设备授权守卫
# --------------------------------------------------------------------------

AUTH_GUARD_RE = re.compile(
    r"\b(?:hasDeviceAuth|authEpoch|deviceAuth\w*|(?:require|ensure|check|is|has|validate)[A-Za-z]*Auth[A-Za-z]*)\b",
    re.IGNORECASE,
)


def auth_guard_positions(clean_body: str) -> List[int]:
    """返回方法内可视为授权守卫的标识位置。

    只把以下形式算作守卫：
      * 显式调用 hasDeviceAuth()（或 require/ensure/check/validate/is/has*Auth*()）；
      * 出现在 if 条件或三元表达式里的 authEpoch / deviceAuthOk 等标识。
    单纯赋值 `final long epoch = authEpoch;` 只用于异步结果的新鲜度检查，不算入口守卫。
    """
    positions = set()
    call_re = re.compile(
        r"\b(?:hasDeviceAuth|(?:require|ensure|check|validate|is|has|can)[A-Za-z]*Auth[A-Za-z]*)\s*\(",
        re.IGNORECASE,
    )
    for m in call_re.finditer(clean_body):
        positions.add(m.start())
    token_re = re.compile(r"\b(?:authEpoch|deviceAuth(?:Ok|Valid|Granted)?)\b", re.IGNORECASE)
    for m in token_re.finditer(clean_body):
        stmt_start = max(
            clean_body.rfind(";", 0, m.start()),
            clean_body.rfind("{", 0, m.start()),
            clean_body.rfind("}", 0, m.start()),
        ) + 1
        prefix = clean_body[stmt_start:m.end()]
        if re.search(r"\bif\s*\(", prefix) or "?" in prefix:
            positions.add(m.start())
    return sorted(positions)


def check_auth(audit: Audit, root: Path) -> None:
    section = "4) 逐设备授权守卫"
    ma = root / "src/com/dsh/perf/root/MainActivity.java"
    if not ma.exists():
        for ident, title in [
            ("AUTH_DEFINITION", "授权守卫定义存在"),
            ("AUTH_CHECKROOT", "checkRoot() 授权守卫"),
            ("AUTH_STARTSEARCH", "startSearch() 授权守卫"),
            ("AUTH_ONLINE", "doOnlineDiagnose() 授权守卫"),
            ("AUTH_MODULE_READ", "模块读取路径授权守卫"),
        ]:
            audit.add(ident, section, title, FAIL, "找不到 MainActivity.java", [rel(ma)])
        return
    src = ma.read_text(encoding="utf-8")
    clean = sanitize_java(src, keep_strings=False)
    path_ev = rel(ma)

    # 守卫定义（优先 hasDeviceAuth；也接受同类 helper/epoch）
    guard_methods = []
    for m in re.finditer(r"(?m)^[ \t]*(?:(?:public|protected|private|static|final|synchronized)\s+)*"
                         r"[\w.$<>\[\], ?]+\s+([A-Za-z_$][\w$]*Auth[\w$]*|authEpoch\w*)\s*\([^;{}]*\)\s*\{",
                         clean):
        guard_methods.append((m.group(1), line_of(src, m.start())))
    auth_span = method_span(clean, "hasDeviceAuth")
    if auth_span:
        ev = ["%s:%d hasDeviceAuth() 定义" % (path_ev, first_method_line(src, auth_span))]
        body = clean[auth_span.open:auth_span.end + 1]
        if "deviceKey" in body or "device_auth_key" in sanitize_java(src, True)[auth_span.open:auth_span.end + 1]:
            ev.append("  绑定 deviceKey/device_auth_key（逐设备指纹）")
        audit.add("AUTH_DEFINITION", section, "授权守卫定义存在（hasDeviceAuth / 同类 helper）",
                  PASS, "hasDeviceAuth() 存在；当前匹配 hasDeviceAuth/authEpoch 等标识", ev)
    elif guard_methods:
        name, ln = guard_methods[0]
        audit.add("AUTH_DEFINITION", section, "授权守卫定义存在（hasDeviceAuth / 同类 helper）",
                  PASS, "未找到 hasDeviceAuth()，但找到同类守卫 %s()" % name,
                  ["%s:%d %s()" % (path_ev, ln, name)])
    else:
        audit.add("AUTH_DEFINITION", section, "授权守卫定义存在（hasDeviceAuth / 同类 helper）",
                  FAIL, "未找到 hasDeviceAuth() 或 auth*/authEpoch 守卫方法", [path_ev])

    targets = [
        ("AUTH_CHECKROOT", "checkRoot", "checkRoot() 授权守卫",
         r"\bRootBridge\b", "RootBridge / su 调用"),
        ("AUTH_STARTSEARCH", "startSearch", "startSearch() 授权守卫",
         r"\bNet\s*\.\s*request\b", "Net.request 网络请求"),
        ("AUTH_ONLINE", "doOnlineDiagnose", "doOnlineDiagnose() 授权守卫",
         r"\bEngine\s*\.\s*onlineDiagnose\b", "Engine.onlineDiagnose 联网诊断"),
        ("AUTH_MODULE_READ", "loadModulesAsync", "模块读取路径 loadModulesAsync() 授权守卫",
         r"\bRootBridge\s*\.\s*(?:listModules|listProcesses)\b", "RootBridge 模块/进程读取"),
    ]
    for ident, method, title, risk_pat, risk_label in targets:
        span = method_span(clean, method)
        if not span:
            audit.add(ident, section, title, WARN, "未找到方法 %s()，可能已重构，请人工复核" % method, [path_ev])
            continue
        body = clean[span.open:span.end + 1]
        guard_positions = auth_guard_positions(body)
        first_guard = guard_positions[0] if guard_positions else -1
        risk_m = re.search(risk_pat, body)
        ev = []
        if first_guard >= 0:
            ev.append("%s:%d 守卫命中 %s" % (
                path_ev, line_of(src, span.open + first_guard),
                line_text(src, span.open + first_guard)))
        if risk_m:
            ev.append("%s:%d 风险操作 %s" % (
                path_ev, line_of(src, span.open + risk_m.start()), risk_label))
        if first_guard < 0:
            detail = "方法内未发现 hasDeviceAuth/authEpoch 等授权守卫"
            if risk_m:
                detail += "；风险调用在 L%d" % line_of(src, span.open + risk_m.start())
            # 附上页面层门禁信息，便于分清 UI 门禁与方法自身门禁
            page = "buildEngine" if method == "doOnlineDiagnose" else (
                "buildModules" if method == "loadModulesAsync" else None)
            if page:
                ps = method_span(clean, page)
                if ps:
                    pm = AUTH_GUARD_RE.search(clean[ps.open:ps.end + 1])
                    if pm:
                        detail += "；页面 %s() 有 UI 层门禁（L%d），但方法自身仍缺少直接守卫" % (
                            page, line_of(src, ps.open + pm.start()))
                        ev.append("%s:%d %s() UI 层门禁" % (
                            path_ev, line_of(src, ps.open + pm.start()), page))
            status = FAIL
        elif risk_m and first_guard > risk_m.start():
            status = FAIL
            detail = ("找到授权标识，但位于风险调用之后（L%d 风险先执行；L%d 才检查）；"
                      "异步回调后的 epoch/auth 校验不能替代入口守卫" % (
                          line_of(src, span.open + risk_m.start()),
                          line_of(src, span.open + first_guard)))
            # 即便页面层有 UI 门禁，也注明以便人工判断
            page = "buildEngine" if method == "doOnlineDiagnose" else (
                "buildModules" if method == "loadModulesAsync" else None)
            if page:
                ps = method_span(clean, page)
                if ps:
                    pm = AUTH_GUARD_RE.search(clean[ps.open:ps.end + 1])
                    if pm:
                        detail += "；页面 %s() 有 UI 层门禁（L%d），但方法自身仍缺少入口守卫" % (
                            page, line_of(src, ps.open + pm.start()))
                        ev.append("%s:%d %s() UI 层门禁" % (
                            path_ev, line_of(src, ps.open + pm.start()), page))
        else:
            status = PASS
            detail = "方法内先校验授权守卫，再调用 %s" % risk_label
        audit.add(ident, section, title, status, detail, ev or [path_ev])

    # 基线匹配说明：如源码使用 authEpoch，记录其出现位置；若没有也不单独判失败
    epoch_lines = []
    for m in re.finditer(r"\bauthEpoch\b", clean):
        epoch_lines.append(line_of(src, m.start()))
    if epoch_lines:
        audit.add("AUTH_BASELINE_NOTE", section, "授权匹配基线（helper/epoch）", PASS,
                  "源码中出现 authEpoch，核验时按 hasDeviceAuth/authEpoch 等标识匹配",
                  ["%s:%d authEpoch" % (path_ev, ln) for ln in epoch_lines[:10]])
    else:
        audit.add("AUTH_BASELINE_NOTE", section, "授权匹配基线（helper/epoch）", PASS,
                  "当前基线未出现 authEpoch；脚本按 hasDeviceAuth 及同类授权标识匹配并注明基线时间",
                  ["%s: hasDeviceAuth 出现 %d 次" % (path_ev, len(re.findall(r"\bhasDeviceAuth\b", clean)))])


# --------------------------------------------------------------------------
# 4b) Shizuku（ADB）接入
# --------------------------------------------------------------------------

SHIZUKU_JARS = (
    "shizuku-api-13.1.5.jar",
    "shizuku-provider-13.1.5.jar",
    "shizuku-aidl-13.1.5.jar",
    "shizuku-shared-13.1.5.jar",
)


def check_shizuku(audit: Audit, root: Path) -> None:
    section = "4b) Shizuku（ADB）接入"

    # 构建与依赖：AIDL 生成 UserService 接口，打包 API 13.1.5 四个 jar。
    build = root / "build.sh"
    aidl = root / "src/com/dsh/perf/root/IShellService.aidl"
    problems: List[str] = []
    ev: List[str] = []
    if not build.exists():
        problems.append("build.sh 不存在")
    else:
        build_text = read_text(build)
        if not re.search(r"\$AIDL\b[^\n]*IShellService\.aidl", build_text):
            problems.append("build.sh 未调用 $AIDL 处理 IShellService.aidl")
        if not re.search(r"-o\s+gen\b", build_text):
            problems.append("build.sh 的 AIDL 输出目录不是 gen")
        for name in SHIZUKU_JARS:
            if not (root / "libs" / name).is_file():
                problems.append("缺少 libs/%s" % name)
            if name not in build_text:
                problems.append("build.sh 未打包 %s" % name)
        if not aidl_ok(aidl):
            problems.append("缺少有效 IShellService.aidl 接口")
        if not problems:
            for name in SHIZUKU_JARS:
                ev.append("%s: 打包 libs/%s" % (rel(build), name))
            ev.append("%s: AIDL 生成 IShellService" % rel(aidl))
    audit.add(
        "SHIZUKU_BUILD", section,
        "build.sh 走 AIDL 并打包 Shizuku API 13.1.5（api/provider/aidl/shared）",
        PASS if not problems else FAIL,
        "AIDL 编译 IShellService.aidl，四件套 jar 13.1.5 均在 libs/ 且被 build.sh 打包"
        if not problems else "；".join(problems),
        ev or [rel(build)],
    )

    # 权限申请：仅由用户点击发起，且先过本机授权；bind 需已有权限。
    ma = root / "src/com/dsh/perf/root/MainActivity.java"
    if not ma.exists():
        audit.add("SHIZUKU_PERMISSION_FLOW", section,
                  "Shizuku 权限申请仅在点击且本机授权后发起，绑定需已授权", FAIL,
                  "找不到 MainActivity.java", [rel(ma)])
    else:
        src = read_text(ma)
        clean = sanitize_java(src, keep_strings=False)
        path_ev = rel(ma)
        problems = []
        ev = []
        rsp = method_span(clean, "requestShizukuPermission")
        if not rsp:
            problems.append("未找到 requestShizukuPermission()")
        else:
            body = clean[rsp.open:rsp.end + 1]
            guards = auth_guard_positions(body)
            perm_m = re.search(r"\bShizukuBridge\s*\.\s*requestPermission\b", body)
            if not guards:
                problems.append("requestShizukuPermission() 内无 hasDeviceAuth 守卫")
            if not perm_m:
                problems.append("requestShizukuPermission() 内未找到 ShizukuBridge.requestPermission")
            if guards and perm_m and guards[0] > perm_m.start():
                problems.append("Shizuku 权限申请出现在本机授权守卫之前（L%d）" % line_of(
                    src, rsp.open + perm_m.start()))
            if guards:
                ev.append("%s:%d requestShizukuPermission() 授权守卫" % (
                    path_ev, line_of(src, rsp.open + guards[0])))
            if perm_m:
                ev.append("%s:%d ShizukuBridge.requestPermission" % (
                    path_ev, line_of(src, rsp.open + perm_m.start())))
        calls = []
        for m in re.finditer(r"\brequestShizukuPermission\s*\(", clean):
            if rsp and rsp.start <= m.start() <= rsp.open:
                continue
            calls.append(m.start())
        clicks = click_ranges(clean)
        if not calls:
            problems.append("未找到 requestShizukuPermission() 调用点")
        for pos in calls:
            if not any(a <= pos <= b for a, b in clicks):
                problems.append("requestShizukuPermission 调用不在点击回调内（L%d）" % line_of(src, pos))
            else:
                ev.append("%s:%d requestShizukuPermission 位于点击回调内" % (path_ev, line_of(src, pos)))
        bs = method_span(clean, "bindShizuku")
        if not bs:
            problems.append("未找到 bindShizuku()")
        else:
            body = clean[bs.open:bs.end + 1]
            guard_positions = [m.start() for m in re.finditer(
                r"\bhasDeviceAuth\s*\(\s*\)|\bShizukuBridge\s*\.\s*hasPermission\s*\(", body)]
            bind_m = re.search(r"\bShizukuBridge\s*\.\s*bind\b", body)
            if not guard_positions:
                problems.append("bindShizuku() 内缺少 hasDeviceAuth/hasPermission 守卫")
            if not bind_m:
                problems.append("bindShizuku() 内未找到 ShizukuBridge.bind")
            if guard_positions and bind_m:
                if min(guard_positions) > bind_m.start():
                    problems.append("bindShizuku() 的授权/权限检查位于绑定之后")
                else:
                    ev.append("%s:%d bindShizuku() 授权/权限守卫" % (
                        path_ev, line_of(src, bs.open + min(guard_positions))))
                if not re.search(r"\bhasDeviceAuth\s*\(", body):
                    problems.append("bindShizuku() 缺少 hasDeviceAuth 本机授权检查")
                if not re.search(r"\bShizukuBridge\s*\.\s*hasPermission\s*\(", body):
                    problems.append("bindShizuku() 缺少 ShizukuBridge.hasPermission 检查")
        audit.add(
            "SHIZUKU_PERMISSION_FLOW", section,
            "Shizuku 权限申请仅在点击且本机授权后发起，绑定需已授权",
            PASS if not problems else FAIL,
            "requestShizukuPermission() 先检查 hasDeviceAuth，且调用点位于点击回调；"
            "bindShizuku() 先检查本机授权与 Shizuku 权限" if not problems else "；".join(problems),
            ev or [path_ev],
        )

    # ShizukuBridge：绑定前检查 binder/权限；读取只在已绑定 service 上进行。
    sb = root / "src/com/dsh/perf/root/ShizukuBridge.java"
    if not sb.exists():
        audit.add("SHIZUKU_BIND_GUARD", section,
                  "Shizuku 绑定前检查 binder 与权限，读取仅在已绑定 UserService 上进行", FAIL,
                  "找不到 ShizukuBridge.java", [rel(sb)])
    else:
        sb_src = read_text(sb)
        sb_clean = sanitize_java(sb_src, keep_strings=False)
        problems = []
        ev = []
        hp = method_span(sb_clean, "hasPermission")
        if not hp:
            problems.append("ShizukuBridge.hasPermission() 不存在")
        else:
            hp_body = sb_clean[hp.open:hp.end + 1]
            if "binderAlive" not in hp_body or "checkSelfPermission" not in hp_body \
                    or "PERMISSION_GRANTED" not in hp_body:
                problems.append("hasPermission() 未同时检查 binderAlive/checkSelfPermission/PERMISSION_GRANTED")
            else:
                ev.append("%s:%d hasPermission() = binderAlive + checkSelfPermission" % (
                    rel(sb), first_method_line(sb_src, hp)))
        bd = method_span(sb_clean, "bind")
        if not bd:
            problems.append("ShizukuBridge.bind() 不存在")
        else:
            bd_body = sb_clean[bd.open:bd.end + 1]
            guard_m = re.search(
                    r"if\s*\(\s*!\s*binderAlive\s*\(\s*\)\s*\|\|\s*!\s*hasPermission\s*\(\s*\)\s*\)\s*return\s*;",
                    bd_body)
            if not guard_m:
                problems.append("bind() 在 bindUserService 前缺少 !binderAlive() || !hasPermission() 守卫")
            bind_svc = re.search(r"\bShizuku\s*\.\s*bindUserService\s*\(", bd_body)
            if not bind_svc:
                problems.append("bind() 未调用 Shizuku.bindUserService")
            elif guard_m and guard_m.start() > bind_svc.start():
                problems.append("bind() 的 binder/权限检查位于 bindUserService 之后")
            ev.append("%s:%d bind() 入口检查" % (rel(sb), first_method_line(sb_src, bd)))
        read_names = re.findall(
            r"(?m)^\s*static\s+[^\n;{}]+\s+(read[A-Za-z0-9_]*)\s*\([^;{}]*\)\s*\{",
            sb_clean)
        if not read_names:
            problems.append("未找到 ShizukuBridge.read*() 读取方法")
        for name in read_names:
            rd = method_span(sb_clean, name)
            if not rd:
                problems.append("缺少读取方法 %s()" % name)
                continue
            rd_body = sb_clean[rd.open:rd.end + 1]
            if not re.search(r"if\s*\(\s*s\s*==\s*null\s*\)\s*return\s+null\s*;", rd_body):
                problems.append("%s() 未在 service 为空时返回 null" % name)
        audit.add(
            "SHIZUKU_BIND_GUARD", section,
            "Shizuku 绑定前检查 binder 与权限，读取仅在已绑定 UserService 上进行",
            PASS if not problems else FAIL,
            "bind() 要求 binderAlive 且 hasPermission；读取方法在 service 绑定时才调用" if not problems
            else "；".join(problems),
            ev or [rel(sb)],
        )

    # 撤回全部同意时的纵深防御：释放已绑定的 Shizuku UserService（当前仅 onDestroy 释放）。
    if ma.exists():
        src = read_text(ma)
        clean = sanitize_java(src, keep_strings=False)
        bc = method_span(clean, "buildConsent")
        revoke_found = False
        unbind_ok = False
        ev = []
        if bc:
            for r0, r1 in click_ranges(clean):
                if bc.open <= r0 and r1 <= bc.end:
                    body = clean[r0:r1 + 1]
                    clr = re.search(r"sp\s*\.\s*edit\s*\(\s*\)\s*\.\s*clear\s*\(", body)
                    if clr:
                        revoke_found = True
                        ev.append("%s:%d 撤回路径 sp.edit().clear()" % (
                            rel(ma), line_of(src, r0 + clr.start())))
                        if re.search(r"\bShizukuBridge\s*\.\s*unbind\s*\(", body):
                            unbind_ok = True
        if revoke_found and unbind_ok:
            audit.add(
                "SHIZUKU_REVOKE_UNBIND", section,
                "撤回全部同意时释放 Shizuku UserService 绑定",
                PASS, "撤回点击回调内调用 ShizukuBridge.unbind()", ev,
            )
        else:
            od = method_span(clean, "onDestroy")
            if od:
                ev.append("%s:%d 仅在 onDestroy() 内释放绑定" % (
                    rel(ma), first_method_line(src, od)))
            audit.add(
                "SHIZUKU_REVOKE_UNBIND", section,
                "撤回全部同意时释放 Shizuku UserService 绑定",
                WARN,
                ("未找到撤回路径的 sp.edit().clear()，无法核验" if not revoke_found else
                 "撤回路径未调用 ShizukuBridge.unbind()；同一进程内旧的 UserService 绑定会保留到 onDestroy，"
                 "重新同意后即使未重新做本机授权，性能监视仍可能经由旧绑定读取。建议在撤回回调中解绑（本轮未改 app）。"),
                ev or [rel(ma)],
            )


def aidl_ok(aidl_path: Path) -> bool:
    if not aidl_path.is_file():
        return False
    text = read_text(aidl_path)
    return bool(re.search(r"\binterface\s+IShellService\b", text)
                and re.search(r"\breadCpuStat\s*\(", text))


# --------------------------------------------------------------------------
# 5) 密钥 / 网络
# --------------------------------------------------------------------------

def java_files(root: Path) -> List[Path]:
    return sorted((root / "src").rglob("*.java"))


def find_log_key_hits(path: Path, src: str) -> List[Tuple[int, str]]:
    clean = sanitize_java(src, keep_strings=False)
    hits: List[Tuple[int, str]] = []
    log_re = re.compile(r"\b(?:Log\s*\.\s*[vdiew]|System\s*\.\s*out\s*\.\s*print\w*|System\s*\.\s*err\s*\.\s*print\w*)\s*\(")
    secret_re = re.compile(r"\b(?:apiKey|eKey|engine_key|Authorization|Bearer)\b", re.IGNORECASE)
    for m in log_re.finditer(clean):
        semi = clean.find(";", m.start())
        end = semi if 0 <= semi <= m.start() + 500 else min(len(clean), m.start() + 500)
        snippet = clean[m.start():end]
        found = secret_re.search(snippet)
        if found:
            hits.append((line_of(src, m.start()),
                         "%s（%s）" % (line_text(src, m.start()), found.group(0))))
    return hits


def check_keys_network(audit: Audit, root: Path) -> None:
    section = "5) 密钥 / 网络"
    jf = java_files(root)
    ma_path = root / "src/com/dsh/perf/root/MainActivity.java"

    # 5.1 日志打印 API key
    log_hits: List[str] = []
    for p in jf:
        try:
            src = p.read_text(encoding="utf-8")
        except Exception as e:
            log_hits.append("%s 读取失败：%s" % (rel(p), e))
            continue
        for ln, text in find_log_key_hits(p, src):
            log_hits.append("%s:%d %s" % (rel(p), ln, text[:160]))
    audit.add(
        "KEY_LOGS", section, "源码中无 Log.*key / System.out 打印 API Key",
        PASS if not log_hits else FAIL,
        "未发现日志/标准输出包含 apiKey/eKey/engine_key/Authorization/Bearer" if not log_hits
        else "发现 %d 处可能打印密钥的日志" % len(log_hits),
        log_hits[:20] or ["src/**/*.java：扫描 %d 个 Java 文件" % len(jf)],
    )

    # 5.2 engine_key 明文写入（SecretStore 内部的加密持久化不作为 FAIL）
    write_hits: List[str] = []
    secret_allowed: List[str] = []
    put_re = re.compile(r'putString\s*\([^;\n]*?(?:"engine_key"|\beKey\b|\bapiKey\b)[^;\n]*?\)')
    for p in jf:
        try:
            src = p.read_text(encoding="utf-8")
        except Exception:
            continue
        nocomment = sanitize_java(src, keep_strings=True)
        seen = set()
        for m in put_re.finditer(nocomment):
            ln = line_of(src, m.start())
            if ln in seen:
                continue
            seen.add(ln)
            context = nocomment[max(0, m.start() - 400):min(len(nocomment), m.end() + 400)]
            if p.name == "SecretStore.java" and re.search(
                    r"Cipher|encrypt|encrypted|decrypt|KeyStore|AndroidKeyStore|Base64|doFinal", context, re.I):
                secret_allowed.append("%s:%d %s" % (rel(p), ln, line_text(src, m.start(), 140)))
                continue
            write_hits.append("%s:%d %s" % (rel(p), ln, line_text(src, m.start(), 180)))
    audit.add(
        "KEY_PLAINTEXT_WRITE", section, "engine_key 不以明文写入 SharedPreferences（SecretStore 内部加密持久化除外）",
        PASS if not write_hits else FAIL,
        "未发现明文 engine_key 写入" if not write_hits
        else "发现 %d 处直接 putString engine_key/apiKey（未经过加密包装）" % len(write_hits),
        write_hits[:20] + secret_allowed[:5] or ["src/**/*.java：扫描 %d 个 Java 文件" % len(jf)],
    )

    # 5.3 loadEnginePrefs 是否经 SecretStore
    ma_src = ma_path.read_text(encoding="utf-8") if ma_path.exists() else ""
    ma_clean = sanitize_java(ma_src, keep_strings=False) if ma_src else ""
    ma_nc = sanitize_java(ma_src, keep_strings=True) if ma_src else ""
    lp = method_span(ma_clean, "loadEnginePrefs") if ma_clean else None
    if not lp:
        audit.add("KEY_LOAD_PREFS", section, "loadEnginePrefs 读取 API Key 经 SecretStore", WARN,
                  "未找到 loadEnginePrefs()，跳过", [rel(ma_path)])
    else:
        body_clean = ma_clean[lp.open:lp.end + 1]
        body_nc = ma_nc[lp.open:lp.end + 1]
        ev = ["%s:%d loadEnginePrefs()" % (rel(ma_path), first_method_line(ma_src, lp))]
        has_secretstore = "SecretStore" in body_clean
        has_direct = '"engine_key"' in body_nc and "getString" in body_clean
        if has_secretstore:
            status, detail = PASS, "loadEnginePrefs() 通过 SecretStore 读取 API Key"
            for m in re.finditer(r"SecretStore\s*\.", body_clean):
                ev.insert(0, "%s:%d %s" % (rel(ma_path), line_of(ma_src, lp.open + m.start()),
                                           line_text(ma_src, lp.open + m.start(), 140)))
        elif has_direct:
            status, detail = WARN, "loadEnginePrefs() 仍直接从 SharedPreferences 读取 engine_key（未走 SecretStore，明文遗留读取）"
            m = re.search(r'getString\s*\([^;\n]*"engine_key"', body_nc)
            if m:
                ev.insert(0, "%s:%d %s" % (rel(ma_path), line_of(ma_src, lp.open + m.start()),
                                           line_text(ma_src, lp.open + m.start(), 160)))
        else:
            status, detail = WARN, "loadEnginePrefs() 未发现 SecretStore，也未发现 engine_key 读取，请人工复核"
        audit.add("KEY_LOAD_PREFS", section, "loadEnginePrefs 读取 API Key 经 SecretStore", status, detail, ev)

    # 5.4 SecretStore 实现/关键模式
    ss_path = root / "src/com/dsh/perf/root/SecretStore.java"
    if not ss_path.exists():
        audit.add("KEY_SECRETSTORE", section, "SecretStore 实现关键模式", WARN,
                  "SecretStore.java 不存在", [rel(ss_path)])
    else:
        ss_src = ss_path.read_text(encoding="utf-8")
        ss_clean = sanitize_java(ss_src, keep_strings=False)
        ss_nc = sanitize_java(ss_src, keep_strings=True)
        if re.search(r"\bSTUB\b", ss_src):
            audit.add("KEY_SECRETSTORE", section, "SecretStore 实现关键模式", WARN,
                      "SecretStore 仍是 STUB（接口占位），尚未实现 Android Keystore 加密",
                      ["%s:%d %s" % (rel(ss_path), line_of(ss_src, re.search(r"\bSTUB\b", ss_src).start()),
                                     line_text(ss_src, re.search(r"\bSTUB\b", ss_src).start(), 120))])
        else:
            has_keystore = bool(re.search(r"AndroidKeyStore|KeyStore\s*\.\s*getInstance|KeyGenParameterSpec|KeyGenerator", ss_nc))
            has_crypto = bool(re.search(r"\bCipher\b|doFinal|encrypt|decrypt|Base64", ss_nc, re.I))
            # 接入情况
            wired = any("SecretStore" in sanitize_java(p.read_text(encoding="utf-8"), False)
                        for p in jf if p.name != "SecretStore.java")
            if has_keystore and has_crypto:
                status, detail = PASS, "已实现；检测到 Android Keystore/KeyStore 与加解密模式；主线%s引用 SecretStore" % (
                    "已" if wired else "尚未")
                if not wired:
                    audit.add("KEY_SECRETSTORE", section, "SecretStore 实现关键模式", WARN,
                              detail, ["%s: Keystore+Cipher 模式存在，但 MainActivity 等源码尚未调用 SecretStore" % rel(ss_path)])
                else:
                    audit.add("KEY_SECRETSTORE", section, "SecretStore 实现关键模式", PASS, detail,
                              ["%s:%d Keystore/Cipher 关键模式" % (rel(ss_path), find_line(ss_src, r"AndroidKeyStore|KeyStore\s*\.\s*getInstance|Cipher") or 1)])
            else:
                audit.add("KEY_SECRETSTORE", section, "SecretStore 实现关键模式", FAIL,
                          "非 STUB，但未同时发现 Keystore 与加解密关键模式（可能仍在明文存储）",
                          ["%s: keystore=%s crypto=%s" % (rel(ss_path), has_keystore, has_crypto)])

    # 5.5 openUrl 仅允许 https
    if ma_clean:
        ou = method_span(ma_clean, "openUrl")
        if not ou:
            audit.add("NET_OPENURL", section, "openUrl 仅允许 https", WARN,
                      "未找到 openUrl()，可能已重构，请人工复核", [rel(ma_path)])
        else:
            body_nc = ma_nc[ou.open:ou.end + 1]
            http_occ = list(re.finditer(r'startsWith\s*\(\s*"http://"', body_nc))
            allowed_http: List[int] = []
            for m in http_occ:
                # 同一语句/条件里同时出现 https 与 http，通常表示将两者都作为允许协议
                stmt_start = body_nc.rfind(";", 0, m.start()) + 1
                stmt_end = body_nc.find(";", m.start())
                stmt = body_nc[stmt_start:stmt_end if stmt_end >= 0 else len(body_nc)]
                if "https://" in stmt:
                    allowed_http.append(m.start())
                    continue
                # 单独出现 http 时，看后续分支是否明确拒绝（return/toast/throw）
                tail = body_nc[m.start():m.start() + 300]
                if not re.search(r"\b(?:return|throw)\b|toast\s*\(", tail, re.I):
                    allowed_http.append(m.start())
            has_scheme_guard = bool(re.search(
                r'startsWith\s*\(\s*"https://"|getScheme\s*\(\s*\)|'
                r'equals\s*\(\s*"https"|equalsIgnoreCase\s*\(\s*"https"|UrlPolicy',
                body_nc))
            has_https_literal = '"https://"' in body_nc or '"https"' in body_nc
            ev = ["%s:%d openUrl()" % (rel(ma_path), first_method_line(ma_src, ou))]
            if http_occ:
                for pos in (allowed_http or [http_occ[0].start()])[:3]:
                    ev.append("%s:%d %s" % (rel(ma_path), line_of(ma_src, ou.open + pos),
                                            line_text(ma_src, ou.open + pos, 160)))
            if allowed_http:
                status = FAIL
                detail = "openUrl 的校验允许 http://（应仅允许 https://）"
            elif has_scheme_guard and has_https_literal:
                status = PASS
                detail = "校验仅允许 https://；未见放行 http:// 的分支"
            else:
                status = FAIL
                detail = "未识别到明确的 https-only scheme 校验"
            audit.add("NET_OPENURL", section, "openUrl 仅允许 https", status, detail, ev)

            # 补充：buildSolutions 等入口在打开前通常调用 openUrl；不要求逐一审计。
    else:
        audit.add("NET_OPENURL", section, "openUrl 仅允许 https", WARN, "无法读取 MainActivity.java", [rel(ma_path)])

    # 5.6 UrlPolicy 实现/关键模式
    up_path = root / "src/com/dsh/perf/root/UrlPolicy.java"
    if not up_path.exists():
        audit.add("NET_URLPOLICY", section, "UrlPolicy 实现关键模式与接入", WARN,
                  "UrlPolicy.java 不存在", [rel(up_path)])
    else:
        up_src = up_path.read_text(encoding="utf-8")
        up_clean = sanitize_java(up_src, keep_strings=False)
        up_nc = sanitize_java(up_src, keep_strings=True)
        if re.search(r"\bSTUB\b", up_src):
            audit.add("NET_URLPOLICY", section, "UrlPolicy 实现关键模式与接入", WARN,
                      "UrlPolicy 仍是 STUB（checkBase 恒返回 null），尚未实现 URL 策略",
                      ["%s:%d %s" % (rel(up_path), line_of(up_src, re.search(r"\bSTUB\b", up_src).start()),
                                     line_text(up_src, re.search(r"\bSTUB\b", up_src).start(), 120))])
        else:
            has_https = "https" in up_nc.lower()
            has_check_call = any("UrlPolicy" in sanitize_java(p.read_text(encoding="utf-8"), False)
                                 for p in jf if p.name != "UrlPolicy.java")
            # 检查是否看到拒绝非 https / 回环例外等关键模式
            has_reject = bool(re.search(r"\breturn\b", up_clean))
            if has_https and has_reject:
                if has_check_call:
                    audit.add("NET_URLPOLICY", section, "UrlPolicy 实现关键模式与接入", PASS,
                              "UrlPolicy 已实现（含 https 限制/拒绝路径），且被其他源码调用",
                              ["%s:%d UrlPolicy 关键模式" % (rel(up_path),
                                                           find_line(up_src, r"https|UrlPolicy|return") or 1)])
                else:
                    audit.add("NET_URLPOLICY", section, "UrlPolicy 实现关键模式与接入", WARN,
                              "UrlPolicy 已实现（含 https 限制/拒绝路径），但源码中未见调用点（未接入）",
                              ["%s:%d UrlPolicy 关键模式" % (rel(up_path),
                                                           find_line(up_src, r"https|UrlPolicy|return") or 1)])
            else:
                audit.add("NET_URLPOLICY", section, "UrlPolicy 实现关键模式与接入", FAIL,
                          "非 STUB，但未发现 https 限制/拒绝路径关键模式",
                          ["%s: has_https=%s has_reject=%s" % (rel(up_path), has_https, has_reject)])


# --------------------------------------------------------------------------
# 6) out/root.apk 只读校验
# --------------------------------------------------------------------------

def find_tool(name: str) -> Optional[str]:
    p = shutil.which(name)
    if p:
        return p
    for base in (Path("/usr/lib/android-sdk/build-tools"), Path("/opt/android-sdk/build-tools"),
                 Path("/usr/local/android-sdk/build-tools")):
        if base.is_dir():
            for cand in sorted(base.glob("*/" + name)):
                if cand.is_file():
                    return str(cand)
    return None


def run_cmd(cmd: Sequence[str], timeout: int = 40) -> Tuple[int, str, str]:
    try:
        p = subprocess.run(list(cmd), stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                           timeout=timeout, text=True, encoding="utf-8", errors="replace")
        return p.returncode, p.stdout, p.stderr
    except subprocess.TimeoutExpired:
        return -1, "", "timeout after %ss" % timeout
    except Exception as e:
        return -1, "", "%s: %s" % (type(e).__name__, e)


def check_apk(audit: Audit, root: Path, manifest_info: dict) -> None:
    section = "6) out/root.apk 只读校验（基线）"
    apk = root / "out/root.apk"
    if not apk.exists():
        audit.add("APK_BASELINE", section, "out/root.apk 存在并校验", WARN,
                  "未发现 out/root.apk，跳过 APK 校验（仅基线，不要求当前存在）", [rel(apk)])
        return

    digest = sha256_file(apk)
    aapt = find_tool("aapt")
    badging_fields = None
    if not aapt:
        audit.add("APK_BASELINE", section, "out/root.apk 存在并校验", WARN,
                  "未找到 aapt，无法 dump badging；SHA-256=%s" % digest, [rel(apk)])
    else:
        rc, out, err = run_cmd([aapt, "dump", "badging", str(apk)])
        if rc != 0:
            audit.add("APK_BASELINE", section, "out/root.apk 存在并校验", FAIL,
                      "aapt dump badging 失败（rc=%s）：%s" % (rc, (err or out).strip()[:300]),
                      [rel(apk), "sha256=%s" % digest])
        else:
            pkg_m = re.search(r"package:\s+name='([^']*)'\s+versionCode='([^']*)'\s+versionName='([^']*)'", out)
            min_m = re.search(r"sdkVersion:'(\d+)'", out)
            tgt_m = re.search(r"targetSdkVersion:'(\d+)'", out)
            launch_m = re.search(r"launchable-activity:\s+name='([^']*)'", out)
            perms = re.findall(r"uses-permission:\s+name='([^']*)'", out)
            pkg = pkg_m.group(1) if pkg_m else None
            vcode = pkg_m.group(2) if pkg_m else None
            vname = pkg_m.group(3) if pkg_m else None
            min_sdk = min_m.group(1) if min_m else None
            tgt_sdk = tgt_m.group(1) if tgt_m else None
            launch = launch_m.group(1) if launch_m else None
            badging_fields = dict(package=pkg, versionCode=vcode, versionName=vname,
                                  minSdk=min_sdk, targetSdk=tgt_sdk, launchable=launch, perms=perms)
            detail = ("package=%s versionCode=%s versionName=%s minSdk=%s targetSdk=%s "
                      "launchable=%s perms=%s；SHA-256=%s" % (
                          pkg, vcode, vname, min_sdk, tgt_sdk, launch, perms, digest))
            ev = ["%s  sha256=%s" % (rel(apk), digest),
                  "aapt dump badging: " + " ".join((out.splitlines() or [""])[:3])]
            audit.add("APK_BASELINE", section, "out/root.apk 存在并校验", PASS, detail, ev)

    # Manifest vs APK 一致性（仅信息性 WARN）
    if badging_fields:
        mismatches = []
        if manifest_info.get("package") and badging_fields["package"] != manifest_info["package"]:
            mismatches.append("package %s != %s" % (badging_fields["package"], manifest_info["package"]))
        if manifest_info.get("minSdk") and badging_fields["minSdk"] != manifest_info["minSdk"]:
            mismatches.append("minSdk %s != %s" % (badging_fields["minSdk"], manifest_info["minSdk"]))
        if manifest_info.get("targetSdk") and badging_fields["targetSdk"] != manifest_info["targetSdk"]:
            mismatches.append("targetSdk %s != %s" % (badging_fields["targetSdk"], manifest_info["targetSdk"]))
        m_perms = set(manifest_info.get("permissions") or [])
        a_perms = set(badging_fields["perms"])
        if m_perms and a_perms != m_perms:
            mismatches.append("permissions %s != %s" % (sorted(a_perms), sorted(m_perms)))
        audit.add(
            "APK_MANIFEST_MATCH", section, "基线 APK 与当前 Manifest 关键字段一致",
            WARN if mismatches else PASS,
            "；".join(mismatches) if mismatches else "package/minSdk/targetSdk/权限一致（TLS 配置等不在 badging 对比范围）",
            [rel(apk)],
        )

    # apksigner 验证
    apksigner = find_tool("apksigner")
    if not apksigner:
        audit.add("APK_SIGNATURE", section, "apksigner verify 验签", WARN,
                  "未找到 apksigner，无法验签；SHA-256=%s" % digest, [rel(apk)])
    else:
        rc, out, err = run_cmd([apksigner, "verify", "--verbose", str(apk)])
        combined = (out or "") + ("\n" + err if err else "")
        verifies = rc == 0 and re.search(r"(?m)^Verifies\s*$", combined) is not None
        lines = [l.strip() for l in combined.splitlines() if l.strip()][:10]
        audit.add(
            "APK_SIGNATURE", section, "apksigner verify 验签",
            PASS if verifies else FAIL,
            "验签通过" if verifies else ("验签失败（rc=%s）：%s" % (rc, " | ".join(lines[:3]))),
            ["%s  sha256=%s" % (rel(apk), digest)] + ["apksigner: " + l for l in lines],
        )

    # APK 是否早于当前源码/Manifest（仅作基线提示）
    newer: List[str] = []
    apk_mtime = apk.stat().st_mtime
    watch = [root / "AndroidManifest.xml"] + java_files(root)
    for p in watch:
        if p.exists() and p.stat().st_mtime > apk_mtime + 1:
            newer.append(rel(p))
    if newer:
        audit.add(
            "APK_STALENESS", section, "基线 APK 与当前源码的新旧关系", WARN,
            "out/root.apk 早于当前工作树中的 %d 个源码/清单文件；它只是当时构建的基线，不代表当前或最终产物" % len(newer),
            ["out/root.apk mtime=%s" % datetime.fromtimestamp(apk_mtime).astimezone().isoformat(timespec="seconds")]
            + ["较新：%s" % x for x in newer[:12]],
        )
    else:
        audit.add("APK_STALENESS", section, "基线 APK 与当前源码的新旧关系", PASS,
                  "out/root.apk 不早于当前清单/Java 源码（仍仅为当前快照，不代表最终发布产物）",
                  [rel(apk)])


# --------------------------------------------------------------------------
# 报告
# --------------------------------------------------------------------------

def git_info(root: Path) -> List[str]:
    info: List[str] = []
    try:
        p = subprocess.run(["git", "-C", str(root), "rev-parse", "--short", "HEAD"],
                           stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=10,
                           text=True, encoding="utf-8", errors="replace")
        if p.returncode == 0 and p.stdout.strip():
            info.append("git HEAD: `%s`" % p.stdout.strip())
        p2 = subprocess.run(["git", "-C", str(root), "status", "--porcelain"],
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=10,
                            text=True, encoding="utf-8", errors="replace")
        if p2.returncode == 0:
            dirty = [l for l in p2.stdout.splitlines() if l.strip()]
            info.append("git 工作树：%s" % ("有未提交改动（" + "；".join(dirty[:15]) + "）" if dirty else "干净"))
    except Exception as e:
        info.append("git 状态不可用：%s" % e)
    return info


def source_snapshots(root: Path) -> List[Tuple[str, str]]:
    paths: List[Path] = []
    manifest = root / "AndroidManifest.xml"
    if manifest.exists():
        paths.append(manifest)
    paths += java_files(root)
    for p in sorted((root / "assets/legal").glob("*.md")) if (root / "assets/legal").is_dir() else []:
        paths.append(p)
    result = []
    for p in paths:
        try:
            result.append((rel(p), sha256_file(p)))
        except Exception:
            result.append((rel(p), "（读取失败）"))
    return result


def md_cell(text: str, limit: int = 220) -> str:
    text = str(text).replace("|", "\\|").replace("\r", " ").replace("\n", "<br>")
    return text if len(text) <= limit else text[: limit - 1] + "…"


def render_report(audit: Audit, root: Path, report_path: Path, started_at: str,
                  git_lines: Sequence[str], snapshots: Sequence[Tuple[str, str]]) -> str:
    p, f, w = audit.counts()
    overall = "FAIL" if f else "PASS"
    lines: List[str] = []
    lines.append("# 调频·Root 静态 QA 审计报告")
    lines.append("")
    lines.append("- 生成时间（本机时区）：%s" % started_at)
    lines.append("- 项目目录：`%s`" % root)
    lines.append("- 脚本：`%s`" % rel(Path(__file__).resolve()))
    lines.append("- 运行方式：`python3 test/static/qa_static.py`（从项目根目录或任意目录均可）")
    lines.append("- 汇总：**%s** — PASS %d / FAIL %d / WARN %d；脚本退出码 %d" % (
        overall, p, f, w, 1 if f else 0))
    lines.append("")
    for g in git_lines:
        lines.append("- " + g)
    lines.append("- 授权守卫匹配基线：按 `hasDeviceAuth`、`authEpoch` 及同类 `*Auth*` 标识静态匹配；"
                 "当前快照未发现 `authEpoch` 时以 `hasDeviceAuth` 为准（源码若有并发修改，请以本报告 SHA-256 快照为准并重跑）。")
    lines.append("")
    lines.append("> **基线说明**：本报告是脚本运行瞬间对工作树与 `out/root.apk` 的只读快照。"
                 "`out/root.apk` 仅代表运行当时已存在的构建产物（可能早于当前源码），不代表最终构建。"
                 "源码若在审计后继续改动，请重新运行脚本。")
    lines.append("")
    lines.append("## 结果汇总")
    lines.append("")
    lines.append("| 编号 | 结果 | 检查项 | 说明 |")
    lines.append("| --- | --- | --- | --- |")
    for r in audit.results:
        lines.append("| `%s` | **%s** | %s | %s |" % (
            r.id, r.status, md_cell(r.title, 90), md_cell(r.detail, 200)))
    lines.append("")
    lines.append("## 源码快照 SHA-256")
    lines.append("")
    lines.append("| 文件 | SHA-256 |")
    lines.append("| --- | --- |")
    for path, digest in snapshots:
        lines.append("| `%s` | `%s` |" % (md_cell(path, 100), digest))
    lines.append("")
    lines.append("## 证据明细")
    lines.append("")
    current_section = None
    for r in audit.results:
        if r.section != current_section:
            current_section = r.section
            lines.append("### %s" % current_section)
            lines.append("")
        lines.append("#### [%s] `%s` — %s" % (r.status, r.id, r.title))
        lines.append("")
        lines.append("- 说明：%s" % r.detail)
        if r.evidence:
            lines.append("- 证据：")
            for ev in r.evidence:
                lines.append("    - `%s`" % str(ev).replace("`", "\\`"))
        lines.append("")
    lines.append("## 解释与边界")
    lines.append("")
    lines.append("- 首次门禁：脚本将 `buildWelcome()` 页面加载路径中的禁用标识判 FAIL；位于 `setOnClickListener` "
                 "回调内的 `DeviceInfo.collect` 单独校验，仅允许出现在「接受风险」开关已勾选、3 秒倒计时结束并先调用 "
                 "`saveConsent()` 的点击路径中。`onCreate()` 中位于 `if (consentValid())` 正分支内的禁用调用视为已守卫并列出命中行；"
                 "`render()` 要求先执行 `page >= P_HOME && !consentValid() → P_WELCOME` 再读取设备。")
    lines.append("- 单页协议：校验 `LegalDocs.FILES`/`TITLES` 为 `01-device-auth.md`、`02-risk.md` 两份；旧 "
                 "`P_DOC/P_FINAL/buildDoc/buildFinal` 流程已删除；`P_WELCOME` 单页含风险开关与 3 秒倒计时，"
                 "完整说明经 `P_DETAILS` 打开。")
    lines.append("- Shizuku：校验 Provider 受 `INTERACT_ACROSS_USERS_FULL` 保护、`moe.shizuku.client.V3_SUPPORT=true` "
                 "meta-data、`API_V23`（以 uses-permission 声明，不是 meta-data）、AIDL/13.1.5 依赖，以及权限申请仅在点击且"
                 "本机授权后发起；静态检查不证明运行时权限/绑定状态。撤回路径未释放 UserService 绑定时记为 WARN，不阻塞退出码。")
    lines.append("- 授权守卫：只做方法内静态先后检查（先出现守卫标识、后出现风险调用），不是完整的数据流/并发证明；"
                 "页面层 UI 门禁会在说明中注明，但不替代方法自身的直接守卫。")
    lines.append("- 协议占位符按 WARN 处理，不导致非零退出码；`docs/` 当前为空也按 WARN 记录（任务未给最低数量）。")
    lines.append("- 密钥检查只覆盖：日志/标准输出中的 API Key 变量、`engine_key` 的明文 `putString`、"
                 "`loadEnginePrefs` 是否走 SecretStore、SecretStore/UrlPolicy 的关键模式与是否接入；不构成完整安全审计。")
    lines.append("- `out/root.apk` 校验只读执行 `aapt dump badging` 与 `apksigner verify --verbose`，不运行 `build.sh`，不写 `out/`。")
    lines.append("")
    return "\n".join(lines)


# --------------------------------------------------------------------------
# main
# --------------------------------------------------------------------------

def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="调频·Root 静态 QA 审计")
    parser.add_argument("--report", default=str(DEFAULT_REPORT),
                        help="报告输出路径（默认 reports/qa-static.md）")
    args = parser.parse_args(argv)
    report_path = Path(args.report)
    if not report_path.is_absolute():
        report_path = ROOT / report_path

    started_at = datetime.now().astimezone().isoformat(timespec="seconds")
    audit = Audit()

    # 每段独立捕获异常，避免单段解析异常导致无报告。
    def section_guard(section: str, fn) -> None:
        try:
            fn()
        except Exception as e:
            audit.add("INTERNAL_" + section[:2], section, "审计脚本内部异常", FAIL,
                      "%s: %s" % (type(e).__name__, e), ["请修复脚本或源码读取问题后重跑"])

    manifest_info = {}
    try:
        manifest_info = check_manifest(audit, ROOT)
    except Exception as e:
        audit.add("INTERNAL_MANIFEST", "1) Manifest", "审计脚本内部异常", FAIL,
                  "%s: %s" % (type(e).__name__, e))

    section_guard("2) 协议与 assets/legal", lambda: check_legal(audit, ROOT))
    section_guard("3) 首次门禁静态不变量", lambda: check_first_gate(audit, ROOT))
    section_guard("4) 逐设备授权守卫", lambda: check_auth(audit, ROOT))
    section_guard("4b) Shizuku（ADB）接入", lambda: check_shizuku(audit, ROOT))
    section_guard("5) 密钥 / 网络", lambda: check_keys_network(audit, ROOT))
    section_guard("6) out/root.apk 只读校验（基线）", lambda: check_apk(audit, ROOT, manifest_info))
    section_guard("6b) 文档与发布一致性", lambda: check_release_consistency(audit, ROOT, manifest_info))
    section_guard("6c) 后台回滚验证与边界文档", lambda: check_background_harness(audit, ROOT))
    section_guard("6d) 全应用英文、权限受限与 App 引擎受控复核", lambda: check_i18n_and_engine_verify(audit, ROOT))

    git_lines = git_info(ROOT)
    snapshots = source_snapshots(ROOT)
    report = render_report(audit, ROOT, report_path, started_at, git_lines, snapshots)

    # 打印摘要
    p, f, w = audit.counts()
    overall = "FAIL" if f else "PASS"
    for r in audit.results:
        line = "[%s] %s: %s — %s" % (r.status, r.id, r.title, r.detail)
        if len(line) > 300:
            line = line[:299] + "…"
        print(line)
        if r.status in (FAIL, WARN) or r.id.startswith("APK"):
            for ev in r.evidence[:6]:
                print("    - " + str(ev)[:260])
            if len(r.evidence) > 6:
                print("    - ……共 %d 条证据，见报告" % len(r.evidence))
    print("")
    print("SUMMARY: %s — PASS=%d FAIL=%d WARN=%d (exit %d)" % (overall, p, f, w, 1 if f else 0))

    # 写报告（仅 reports/qa-static.md）
    try:
        report_path.parent.mkdir(parents=True, exist_ok=True)
        report_path.write_text(report, encoding="utf-8")
    except Exception as e:
        print("ERROR: 无法写入报告 %s: %s" % (report_path, e), file=sys.stderr)
        return 2
    print("REPORT: %s" % report_path)
    return 1 if f else 0


if __name__ == "__main__":
    sys.exit(main())
