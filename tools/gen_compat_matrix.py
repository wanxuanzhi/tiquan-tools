#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""从本机已打包的 profile 索引与方案快照生成离线兼容矩阵。

只读取仓库内 assets，不联网。矩阵里所有内核 release 都必须来自内置 profile 索引；
设备名/代号/SoC/补丁日期来自本地方案文档，属于“线索”而不是本机验证结论。
"""
from __future__ import annotations

import argparse
import html
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
INDEX = ROOT / "assets" / "ghostroot" / "profiles" / "index.tsv"
SCHEMES = ROOT / "assets" / "schemes"
OUT = ROOT / "assets" / "compat" / "matrix.json"

RELEASE_RE = re.compile(r"\b\d+\.\d+\.\d+-android\d+[A-Za-z0-9._+-]*")
SHORT_KERNEL_RE = re.compile(r"\b([4-6])\.(\d{1,2})\.(\d{1,3})\b")
SOC_RES = [
    re.compile(r"\b(?:SM|MT|SDM)\d{3,4}\b"),
    re.compile(r"\bExynos\s*\d{3,4}\b", re.I),
    re.compile(r"\bDimensity\s*\d{3,4}\b", re.I),
    re.compile(r"\bSnapdragon\s+(?:\d+\s*Gen\s*\d+|[A-Za-z0-9+]+)", re.I),
    re.compile(r"\bXRING\s+[A-Za-z0-9]+\b", re.I),
    re.compile(r"\bTensor\s+[A-Za-z0-9]+\b", re.I),
]
SPL_RE = re.compile(r"(?:SPL|security\s+patch|安全补丁)[^0-9]{0,10}(\d{4}-\d{2}-\d{2})", re.I)
STATUS_WORDS = re.compile(r"\b(?:Tested|User Reported|Experimental|Upstream profile|Source)\b")
EVIDENCE_RANK = {"listed": 0, "experimental": 1, "tested": 2, "user-reported": 3}


def read_text(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def load_profiles():
    releases = []
    for line in read_text(INDEX).splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) == 3:
            releases.append(parts[0].strip())
    return releases


def clean_text(text: str) -> str:
    text = re.sub(r"\[([^\]]+)\]\([^)]+\)", r"\1", text or "")
    text = re.sub(r"<[^>]+>", " ", text)
    text = html.unescape(text)
    text = STATUS_WORDS.sub(" ", text)
    text = text.replace("`", "")
    return " ".join(text.split()).strip()


def clean_codename(text: str) -> str:
    value = clean_text(text)
    if re.match(r"^\d+\.\d+\.\d+", value):
        return ""
    return value


def evidence_of(row: str) -> str:
    if "User Reported" in row:
        return "user-reported"
    if re.search(r"\bTested\b", row):
        return "tested"
    if "Experimental" in row:
        return "experimental"
    return "listed"


def soc_of(row: str) -> list[str]:
    found = []
    for pattern in SOC_RES:
        for value in pattern.findall(row):
            value = " ".join(str(value).split())
            if value and value not in found:
                found.append(value)
    return found[:4]


def spl_of(row: str) -> str:
    m = SPL_RE.search(row)
    return m.group(1) if m else ""


def parse_devices(profile_set):
    merged = {}
    for path in sorted(SCHEMES.glob("*.md")):
        if path.name.lower() == "notice.md":
            continue
        for line in read_text(path).splitlines():
            if not line.startswith("|"):
                continue
            cells = [c.strip() for c in line.strip().strip("|").split("|")]
            if len(cells) < 2:
                continue
            hits = [r for r in RELEASE_RE.findall(line) if r in profile_set]
            if not hits:
                continue
            name = clean_text(cells[0])
            if not name:
                continue
            codename = clean_codename(cells[1]) if len(cells) > 1 else ""
            if codename in ("—", "-", "n/a", "N/A"):
                codename = ""
            key = (name.lower(), codename.lower())
            entry = merged.get(key)
            if entry is None:
                entry = {
                    "name": name,
                    "codenameModel": codename,
                    "soc": [],
                    "spl": [],
                    "evidence": "listed",
                    "kernels": set(),
                    "sources": set(),
                }
                merged[key] = entry
            if EVIDENCE_RANK[evidence_of(line)] > EVIDENCE_RANK[entry["evidence"]]:
                entry["evidence"] = evidence_of(line)
            for s in soc_of(line):
                if s not in entry["soc"]:
                    entry["soc"].append(s)
            for s in hits:
                entry["kernels"].add(s)
            spl = spl_of(line)
            if spl and spl not in entry["spl"]:
                entry["spl"].append(spl)
            entry["sources"].add(path.name)
    result = []
    for entry in merged.values():
        result.append({
            "name": entry["name"],
            "codenameModel": entry["codenameModel"],
            "soc": entry["soc"][:4],
            "spl": sorted(entry["spl"])[:4],
            "evidence": entry["evidence"],
            "kernels": sorted(entry["kernels"]),
            "sources": sorted(entry["sources"]),
        })
    result.sort(key=lambda d: (d["name"].lower(), d["codenameModel"].lower()))
    return result


def short_profile_prefixes(profile_set):
    prefixes = set()
    for rel in profile_set:
        m = re.match(r"(\d+\.\d+\.\d+)-", rel)
        if m:
            prefixes.add(m.group(1))
    return prefixes


def parse_short_device_hints(profile_set):
    """Only rows that did not carry an exact built-in release: short kernel hints.

    These are weaker clues (e.g. "5.10.236") and must never be displayed as exact
    profile support. SoC/SPL/codename evidence is more common in these rows.
    """
    prefixes = short_profile_prefixes(profile_set)
    merged = {}
    for path in sorted(SCHEMES.glob("*.md")):
        if path.name.lower() == "notice.md":
            continue
        for line in read_text(path).splitlines():
            if not line.startswith("|"):
                continue
            cells = [c.strip() for c in line.strip().strip("|").split("|")]
            if len(cells) < 2:
                continue
            if any(r in profile_set for r in RELEASE_RE.findall(line)):
                continue
            shorts = []
            for m in SHORT_KERNEL_RE.finditer(line):
                token = m.group(0)
                if token in prefixes and token not in shorts:
                    shorts.append(token)
            if not shorts:
                continue
            socs = soc_of(line)
            if not socs:
                continue
            name = clean_text(cells[0])
            if not name:
                continue
            codename = clean_codename(cells[1]) if len(cells) > 1 else ""
            if codename in ("—", "-", "n/a", "N/A"):
                codename = ""
            key = (name.lower(), codename.lower())
            entry = merged.get(key)
            if entry is None:
                entry = {
                    "name": name,
                    "codenameModel": codename,
                    "soc": [],
                    "spl": [],
                    "evidence": "listed",
                    "shortKernels": [],
                    "sources": set(),
                }
                merged[key] = entry
            ev = evidence_of(line)
            if EVIDENCE_RANK[ev] > EVIDENCE_RANK[entry["evidence"]]:
                entry["evidence"] = ev
            for s in socs:
                if s not in entry["soc"]:
                    entry["soc"].append(s)
            for s in shorts:
                if s not in entry["shortKernels"]:
                    entry["shortKernels"].append(s)
            spl = spl_of(line)
            if spl and spl not in entry["spl"]:
                entry["spl"].append(spl)
            entry["sources"].add(path.name)
    result = []
    for entry in merged.values():
        result.append({
            "name": entry["name"],
            "codenameModel": entry["codenameModel"],
            "soc": entry["soc"][:4],
            "spl": sorted(entry["spl"])[:4],
            "evidence": entry["evidence"],
            "shortKernels": sorted(entry["shortKernels"]),
            "sources": sorted(entry["sources"]),
        })
    result.sort(key=lambda d: (d["name"].lower(), d["codenameModel"].lower()))
    return result


def build():
    releases = load_profiles()
    profile_set = set(releases)
    if len(releases) != len(profile_set):
        raise SystemExit("profile index 有重复 release")
    families = {}
    for rel in releases:
        m = re.match(r"(\d+)\.(\d+)\.(\d+)-android(\d+)", rel)
        if not m:
            continue
        kernel = "%s.%s" % (m.group(1), m.group(2))
        android = "android" + m.group(4)
        patch = int(m.group(3))
        fam = families.setdefault((kernel, android), {
            "kernel": kernel,
            "android": android,
            "patchMin": patch,
            "patchMax": patch,
            "releases": [],
        })
        fam["patchMin"] = min(fam["patchMin"], patch)
        fam["patchMax"] = max(fam["patchMax"], patch)
        fam["releases"].append(rel)

    devices = parse_devices(profile_set)
    short_hints = parse_short_device_hints(profile_set)
    release_to_devices = {}
    for d in devices:
        for k in d["kernels"]:
            release_to_devices.setdefault(k, []).append(d["name"])
    family_list = []
    for fam in sorted(families.values(), key=lambda x: (x["kernel"], x["android"])):
        fam["count"] = len(fam["releases"])
        fam["releases"] = sorted(fam["releases"])
        fam["deviceHintCount"] = len({
            name for rel in fam["releases"] for name in release_to_devices.get(rel, [])
        })
        family_list.append(fam)
    hinted = set()
    for d in devices:
        hinted.update(d["kernels"])
    matrix = {
        "format": 1,
        "note": "From local assets/schemes and built-in GhostLock profile index only; "
                "device/SoC/evidence are local hints, not verification. Only an exact "
                "complete uname release match is executable.",
        "sources": [
            "assets/ghostroot/profiles/index.tsv",
            "assets/schemes/*.md",
        ],
        "profileCount": len(releases),
        "profilesWithoutDeviceHints": len(profile_set - hinted),
        "families": family_list,
        "devices": devices,
        "shortDeviceHints": short_hints,
    }
    return matrix


def render(matrix) -> str:
    return json.dumps(matrix, ensure_ascii=False, indent=2, sort_keys=True) + "\n"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true")
    ap.add_argument("--out", default=str(OUT))
    args = ap.parse_args()
    content = render(build())
    out = Path(args.out)
    if args.check:
        if not out.is_file() or read_text(out) != content:
            print("兼容矩阵与当前 assets 不一致，请运行 python3 tools/gen_compat_matrix.py", file=sys.stderr)
            return 1
        print("兼容矩阵校验通过")
        return 0
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(content, encoding="utf-8")
    m = build()
    print("profile=%d families=%d devices=%d noDeviceHints=%d"
          % (m["profileCount"], len(m["families"]), len(m["devices"]), m["profilesWithoutDeviceHints"]))
    print("写出: %s" % out)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
