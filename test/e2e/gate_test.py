#!/usr/bin/env python3
import subprocess, time, re, sys, os
import xml.etree.ElementTree as ET

SERIAL = "emulator-5554"
APK = "/root/workspace/rootapk/out/root.apk"
OUT = "/root/workspace/rootapk/test/e2e"
os.makedirs(OUT, exist_ok=True)
LOG, FAILS = [], []

def log(s):
    print(s, flush=True); LOG.append(s)

def adb(*args, timeout=60, check=True):
    p = subprocess.run(["adb", "-s", SERIAL] + list(args), stdout=subprocess.PIPE,
                       stderr=subprocess.STDOUT, timeout=timeout, text=True,
                       encoding="utf-8", errors="replace")
    if check and p.returncode != 0:
        raise RuntimeError("adb failed: " + " ".join(args) + "\n" + p.stdout)
    return p.stdout

def sh(*a, timeout=60): return adb("shell", *a, timeout=timeout)

def dump():
    for _ in range(3):
        try:
            sh("uiautomator", "dump", "/sdcard/ui.xml", timeout=30)
            root = ET.fromstring(sh("cat", "/sdcard/ui.xml", timeout=30))
            nodes = []
            for n in root.iter("node"):
                m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.attrib.get("bounds", ""))
                if not m: continue
                nodes.append({
                    "text": n.attrib.get("text", ""), "cls": n.attrib.get("class", ""),
                    "enabled": n.attrib.get("enabled", "false") == "true",
                    "checked": n.attrib.get("checked", "false") == "true",
                    "x1": int(m.group(1)), "y1": int(m.group(2)),
                    "x2": int(m.group(3)), "y2": int(m.group(4)),
                })
            return nodes
        except Exception:
            time.sleep(0.6)
    raise RuntimeError("dump failed")

def find(nodes, substr, cls=None, exact=False, enabled=None):
    for n in nodes:
        if cls and n["cls"] != cls: continue
        if exact and n["text"] != substr: continue
        if not exact and substr is not None and substr not in n["text"]: continue
        if enabled is not None and n["enabled"] != enabled: continue
        return n
    return None

def wait_for(substr, timeout=20, cls=None, exact=False, enabled=None, label=""):
    end = time.time() + timeout
    while time.time() < end:
        try: nodes = dump()
        except Exception: time.sleep(0.5); continue
        n = find(nodes, substr, cls=cls, exact=exact, enabled=enabled)
        if n: return n
        time.sleep(0.5)
    raise RuntimeError("timeout: %r %s (remaining labels: %r)" % (
        substr, label, [n["text"] for n in dump() if n["text"]][:20]))

def tap(n):
    sh("input", "tap", str((n["x1"] + n["x2"]) // 2), str((n["y1"] + n["y2"]) // 2))
    time.sleep(0.7)

def tap_text(substr, timeout=20, cls=None, exact=False, enabled=None, label=""):
    n = wait_for(substr, timeout=timeout, cls=cls, exact=exact, enabled=enabled, label=label)
    tap(n); return n

def swipe_up():
    sh("input", "swipe", "540", "1700", "540", "600", "300"); time.sleep(0.7)

def shot(name):
    p = subprocess.run(["adb", "-s", SERIAL, "exec-out", "screencap", "-p"],
                       stdout=subprocess.PIPE, timeout=30)
    open(os.path.join(OUT, name), "wb").write(p.stdout)
    log("screenshot " + name)

def check(cond, name):
    if cond: log("PASS " + name)
    else: FAILS.append(name); log("FAIL " + name)

def accept_button(nodes):
    for n in nodes:
        if n["cls"] == "android.widget.Button" and (
            n["text"] == "同意并进入" or re.fullmatch(r"\dS", n["text"])):
            return n
    return None

def main():
    log("install " + APK)
    adb("install", "-r", APK, timeout=120)
    sh("pm", "clear", "com.dsh.perf.root")
    sh("am", "start", "-n", "com.dsh.perf.root/.MainActivity")
    time.sleep(2.0)

    nodes = dump()
    check(find(nodes, "使用协议") is not None, "single agreement title")
    check(find(nodes, "查看完整说明（设备授权 · 风险自担）") is not None, "details link present")
    check(find(nodes, "查找临时 Root 方案") is None, "main UI not rendered behind gate")
    check(find(nodes, "接受风险") is not None, "accept-risk row present")
    btn = accept_button(nodes)
    check(btn is not None, "countdown/accept button present")
    if btn:
        check(not btn["enabled"], "accept disabled while toggle off")
        log("accept button initial text: " + btn["text"])
    shot("01-gate.png")

    tap_text("查看完整说明", timeout=10)
    wait_for("完整说明", timeout=8)
    nodes = dump()
    check(find(nodes, "设备授权声明（简版）") is not None, "details: device auth doc")
    check(find(nodes, "风险自担声明（简版）") is not None, "details: risk doc")
    check(find(nodes, "本文档结束") is None, "details has no footer")
    shot("02-details.png")
    tap_text("‹ 返回", timeout=8)
    wait_for("使用协议", timeout=8)
    log("back to gate from details")

    time.sleep(4.0)
    nodes = dump()
    sw = find(nodes, None, cls="android.widget.Switch")
    check(sw is not None, "switch present")
    if sw is not None:
        check(not sw["checked"], "switch initially off")
        tap(sw)
        time.sleep(0.5)
        nodes = dump()
        sw2 = find(nodes, None, cls="android.widget.Switch")
        check(sw2 is not None and sw2["checked"], "switch toggled on")
    nodes = dump()
    btn = accept_button(nodes)
    check(btn is not None and btn["enabled"], "accept enabled after 3s + switch")
    if btn is None or not btn["enabled"]:
        raise RuntimeError("accept not enabled")
    tap(btn)
    wait_for("查找临时 Root 方案", timeout=12)
    log("entered main after accepting gate")
    nodes = dump()
    check(find(nodes, "尚未完成本机授权") is not None, "per-device auth still required")
    shot("03-home-unauthorized.png")

    tap_text("授权本机", cls="android.widget.Button", timeout=10)
    wait_for("授权这台设备", timeout=10)
    for i, label in enumerate([
        "我确认这台设备归我所有，或已取得设备所有者的明确授权",
        "我同意把本机型号/代号/内核（组成可编辑搜索词）发送给 GitHub",
        "我理解第三方 Root/漏洞方案可能导致设备损坏",
    ]):
        n = wait_for(label, cls="android.widget.CheckBox", timeout=8)
        tap(n); time.sleep(0.2)
        nodes = dump()
        cb = find(nodes, label, cls="android.widget.CheckBox")
        check(cb is not None and cb["checked"], "auth checkbox %d" % (i + 1))
    tap_text("同意并授权本机", cls="android.widget.Button", timeout=8, enabled=True)
    wait_for("本机授权：已授权", timeout=10)
    log("per-device auth done")
    shot("04-home-authorized.png")

    tap_text("查找临时 Root 方案", cls="android.widget.Button", timeout=10)
    wait_for("公开项目导航（仅供参考）", timeout=10)
    log("solutions page open")
    search_btn = None
    for _ in range(16):
        nodes = dump()
        search_btn = find(nodes, "搜索 GitHub", cls="android.widget.Button")
        if search_btn: break
        swipe_up()
    check(search_btn is not None, "online search button reachable")
    if search_btn:
        shot("05-solutions-search.png")
        tap(search_btn)
        end = time.time() + 30
        msg = None
        while time.time() < end:
            for t in [n["text"] for n in dump() if n["text"]]:
                if "找到 " in t or "GitHub 请求" in t or "请求/解析失败" in t:
                    msg = t; break
            if msg: break
            time.sleep(1.0)
        log("github search message: " + (msg or "(none)"))
        check(msg is not None, "GitHub search result/error message")
    sh("input", "keyevent", "4"); time.sleep(0.8)

    tap_text("模块与进程", cls="android.widget.Button", timeout=10)
    wait_for("Root 状态", timeout=10)
    tap_text("检测 Root", cls="android.widget.Button", timeout=10, enabled=True)
    end = time.time() + 35
    root_done = False
    while time.time() < end:
        txt = "\n".join(n["text"] for n in dump())
        if "未检测到 Root" in txt or "已检测到 Root" in txt:
            root_done = True; break
        time.sleep(1.0)
    check(root_done, "root detection finished")
    shot("06-modules.png")
    sh("input", "keyevent", "4"); time.sleep(0.8)

    tap_text("引擎", cls="android.widget.Button", timeout=10)
    wait_for("本地规则引擎（离线）", timeout=10)
    nodes = dump()
    check(find(nodes, "联网模型诊断") is not None, "engine online block present")
    check(find(nodes, "联网时会发送给模型服务") is not None, "engine data notice present")
    shot("07-engine.png")
    sh("input", "keyevent", "4"); time.sleep(0.8)

    tap_text("协议与授权", cls="android.widget.Button", timeout=10)
    wait_for("首次同意记录", timeout=10)
    nodes = dump()
    check(find(nodes, "查看完整说明（设备授权 · 风险自担）") is not None, "consent page details link")
    check(find(nodes, "逐设备授权记录") is not None, "consent records page")
    rev = None
    for _ in range(8):
        nodes = dump()
        rev = find(nodes, "撤回全部同意并清除记录", cls="android.widget.Button")
        if rev: break
        swipe_up()
    if rev:
        shot("08-consent.png")
        tap(rev)
        wait_for("撤回全部同意？", timeout=8)
        tap_text("撤回", cls="android.widget.Button", exact=True, timeout=8)
        wait_for("使用协议", timeout=10)
        log("revoke returned to gate")
    else:
        check(False, "revoke button reachable")

if __name__ == "__main__":
    try:
        main()
    except Exception as e:
        FAILS.append(repr(e)); log("EXCEPTION " + repr(e))
    finally:
        with open(os.path.join(OUT, "single_gate_run.log"), "w", encoding="utf-8") as f:
            f.write("\n".join(LOG) + "\n")
        if FAILS:
            log("RESULT FAIL " + repr(FAILS)); sys.exit(1)
        log("RESULT PASS")
