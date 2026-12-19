#!/bin/sh
# 最终 APK 的 App 引擎受控真机复核（宿主端 runner）。
#
# 用法：
#   sh tools/app_engine_verify.sh [--serial 127.0.0.1:5555]
#                                 [--device-timeout 360]
#                                 [--expected-apk-sha <sha256>]
#
# 设备脚本使用 unshare -m 私有 mount namespace + /data/local/tmp 临时目录，
# 通过 app_process 从已安装 APK 加载 CapabilityVerifyMain，调用 App 自身
# CapabilityExecutor 做 hosts.add / mount.bind 的快照→写入回读→逆序回滚→基线对比。
# 不改 App 权限/偏好，不启动 UI，不 pm grant/revoke；测试目录在退出时清理。
# 报告：reports/app-engine-verify/<timestamp>/summary.md + device.log +
#       device-snapshot-diff.txt。退出码：0 全 PASS；1 有 FAIL/缺失/基线变化/设备不可用；
#       3 用法错误。
SET_SERIAL=${ADB_SERIAL:-127.0.0.1:5555}
ADB_BIN=${ADB:-adb}
APP_PKG=${AEV_APP_PKG:-com.dsh.perf.root}
DEVICE_TIMEOUT=${AEV_DEVICE_TIMEOUT:-360}
EXPECTED_SHA=""
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)

usage() { sed -n '2,17p' "$0" 2>/dev/null; }
while [ $# -gt 0 ]; do
  case "$1" in
    --serial) [ $# -ge 2 ] || { echo "missing --serial value" >&2; exit 3; }; SET_SERIAL=$2; shift 2 ;;
    --device-timeout) [ $# -ge 2 ] || { echo "missing --device-timeout value" >&2; exit 3; }; DEVICE_TIMEOUT=$2; shift 2 ;;
    --expected-apk-sha) [ $# -ge 2 ] || { echo "missing --expected-apk-sha value" >&2; exit 3; }; EXPECTED_SHA=$2; shift 2 ;;
    --help|-h) usage; exit 0 ;;
    *) echo "unknown argument: $1" >&2; usage; exit 3 ;;
  esac
done
if [ -z "$EXPECTED_SHA" ] && [ -f "$ROOT/out/root.apk" ]; then
  EXPECTED_SHA=$(sha256sum "$ROOT/out/root.apk" | awk '{print $1}')
fi
DEV_SCRIPT="$ROOT/tools/device/app_engine_capability_verify.sh"
[ -f "$DEV_SCRIPT" ] || { echo "missing device script: $DEV_SCRIPT" >&2; exit 3; }

TS=$(date +%Y%m%d-%H%M%S)
OUT="$ROOT/reports/app-engine-verify/$TS"
mkdir -p "$OUT" || exit 1
REMOTE=""
PUSH_OK=0
PID=""
cleanup() {
  _rc=$?
  trap - EXIT INT TERM
  [ -n "$PID" ] && kill "$PID" 2>/dev/null
  if [ -n "$REMOTE" ] && [ "$PUSH_OK" = 1 ]; then
    "$ADB_BIN" -s "$SET_SERIAL" shell "rm -f '$REMOTE'" >/dev/null 2>&1 || true
  fi
  exit "$_rc"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

collect_baseline() {
  _f="$1"
  _raw="$OUT/.baseline-$2.raw"
  "$ADB_BIN" -s "$SET_SERIAL" shell "su -c 'sh $REMOTE --baseline $APP_PKG'" > "$_raw" 2>&1
  grep '^AEV_BASE ' "$_raw" > "$_f" 2>/dev/null || true
  if [ ! -s "$_f" ]; then echo "AEV_BASE collection_failed" > "$_f"; fi
}

if "$ADB_BIN" -s "$SET_SERIAL" get-state > "$OUT/.device-state.log" 2>&1 \
   && [ "$(tr -d '\r\n' < "$OUT/.device-state.log")" = "device" ]; then
  REMOTE="/data/local/tmp/aev-host-$(date +%s)-$$.sh"
  if "$ADB_BIN" -s "$SET_SERIAL" push "$DEV_SCRIPT" "$REMOTE" > "$OUT/.push.log" 2>&1; then
    PUSH_OK=1
  fi
fi
if [ "$PUSH_OK" != 1 ]; then
  echo "device unavailable or push failed" > "$OUT/.device.raw"
  echo 125 > "$OUT/.device.rc"
else
  collect_baseline "$OUT/.before.txt" before
  (
    timeout "$DEVICE_TIMEOUT" "$ADB_BIN" -s "$SET_SERIAL" shell "su -c 'sh $REMOTE'" \
      > "$OUT/.device.raw" 2>&1
    echo $? > "$OUT/.device.rc"
  ) &
  PID=$!
  wait "$PID" 2>/dev/null
  DEV_RC=$(cat "$OUT/.device.rc" 2>/dev/null || echo 255)
  collect_baseline "$OUT/.after.txt" after
fi

{
  echo "# app-engine-verify device log"
  echo "# time: $(date '+%Y-%m-%d %H:%M:%S %Z')"
  echo "# serial: $SET_SERIAL"
  echo "# expected_apk_sha: ${EXPECTED_SHA:-<none>}"
  echo "# device_exit: $(cat "$OUT/.device.rc" 2>/dev/null || echo 255)"
  echo "# --- device output ---"
  cat "$OUT/.device.raw" 2>/dev/null || echo "(empty)"
} > "$OUT/device.log"

# 基线对比：只比较应保持不变的项目，APK 摘要单独核对。
python3 - "$OUT/.before.txt" "$OUT/.after.txt" "$OUT/device-snapshot-diff.txt" <<'PYDIFF'
import sys
before={}; after={}
for line in open(sys.argv[1],encoding='utf-8',errors='replace'):
    p=line.rstrip('\n').split(' ',2)
    if len(p)==3 and p[0]=='AEV_BASE': before[p[1]]=p[2]
for line in open(sys.argv[2],encoding='utf-8',errors='replace'):
    p=line.rstrip('\n').split(' ',2)
    if len(p)==3 and p[0]=='AEV_BASE': after[p[1]]=p[2]
keys=sorted(set(before)|set(after))
changed=[k for k in keys if before.get(k)!=after.get(k)]
with open(sys.argv[3],'w',encoding='utf-8') as f:
    f.write('# global baseline diff\n')
    for k in keys:
        f.write('%s: %s -> %s%s\n' % (k, before.get(k), after.get(k), ' [CHANGED]' if before.get(k)!=after.get(k) else ''))
    f.write('changed_count=%d\n' % len(changed))
PYDIFF

python3 - "$OUT" "$SET_SERIAL" "$DEVICE_TIMEOUT" "$EXPECTED_SHA" <<'PYSUM'
import sys, os, re
out,serial,timeout,expected=sys.argv[1:5]
log=open(os.path.join(out,'device.log'),encoding='utf-8',errors='replace').read()
before=open(os.path.join(out,'.before.txt'),encoding='utf-8',errors='replace').read()
after=open(os.path.join(out,'.after.txt'),encoding='utf-8',errors='replace').read()
def lines(prefix,text):
    return [l for l in text.splitlines() if l.startswith(prefix)]
res=[]
for l in lines('AEV_RESULT ',log):
    p=l.split()
    if len(p)>=3: res.append((p[1],p[2]))
b=dict(l.split(' ',2)[1:] for l in lines('AEV_BASE ',before) if len(l.split(' ',2))==3)
a=dict(l.split(' ',2)[1:] for l in lines('AEV_BASE ',after) if len(l.split(' ',2))==3)
changed=[k for k in sorted(set(b)|set(a)) if b.get(k)!=a.get(k)]
fatal=lines('AEV_FATAL ',log)
cases={}
for l in lines('AEV_CASE ',log):
    m=re.match(r'AEV_CASE (\S+) exit=(-?\d+)',l)
    if m: cases[m.group(1)]=int(m.group(2))
apk_sha=''
for l in lines('AEV_APK ',log):
    m=re.search(r'sha=([0-9a-f]{64})',l)
    if m: apk_sha=m.group(1)
base_apk=b.get('apk_sha','')
# required assertions by case; shared item names must appear for both cases, mount-specific once.
required_common={'apply','snapshot_dir_0700','snapshot_file_0600','snapshot_original_bytes','apply_readback','apply_mount_source','rollback','rollback_no_fail','rollback_no_warn','hosts_baseline_equal','post_rollback_unmounted'}
need={}
for n in ['hosts_add','mount_bind']:
    for k in required_common: need.setdefault(k,[]).append(n)
need.setdefault('apply_bind_readback',[]).append('mount_bind')
need.setdefault('bind_source_restored',[]).append('mount_bind')
# resource clean check
counts={}
for k,v in res:
    counts.setdefault(k,[0,0])
    counts[k][0 if v=='PASS' else 1]+=1
missing=[]
for k,cs in need.items():
    if counts.get(k,[0,0])[0] < len(cs): missing.append(k)
fails=[k for k,v in res if v!='PASS']
clean_ok=any(k=='inner_hosts_mount_clean' and v=='PASS' for k,v in res)
cleanup_tmp=('AEV_CLEANUP tmp_removed=yes' in log)
cap_cleanup_ok = True
if b.get('capability')=='absent':
    cap_cleanup_ok=('AEV_CLEANUP capability_root_removed=yes' in log)

problems=[]
if fatal: problems.append('device fatal lines present')
if changed: problems.append('global baseline changed: '+','.join(changed))
if not cases or any(v!=0 for v in cases.values()): problems.append('app engine case exit non-zero or missing')
if fails: problems.append('failed assertions: '+','.join(sorted(set(fails))))
if missing: problems.append('missing assertions: '+','.join(missing))
if not clean_ok: problems.append('inner namespace hosts mount not clean')
if not cleanup_tmp: problems.append('device temp cleanup missing')
if not cap_cleanup_ok: problems.append('capability root cleanup missing')
if expected and apk_sha and apk_sha!=expected: problems.append('installed APK sha != expected final APK')
if expected and base_apk and base_apk!=expected: problems.append('baseline APK sha != expected final APK')
if base_apk!=a.get('apk_sha'): problems.append('APK changed during run')
if b.get('package_installed')!='1': problems.append('app not installed')
if b.get('package_perms')!=a.get('package_perms'): problems.append('app permission block changed')
status='PASS' if not problems else 'FAIL'
rc=0 if not problems else 1
with open(os.path.join(out,'summary.md'),'w',encoding='utf-8') as f:
    f.write('# App 引擎受控真机复核报告\n\n')
    f.write('- 时间: %s\n' % __import__('time').strftime('%Y-%m-%d %H:%M:%S %Z'))
    f.write('- 设备: `%s` · 安装包: `%s`\n' % (serial,'com.dsh.perf.root'))
    f.write('- 总判定: **%s**（runner exit=%d）\n' % (status,rc))
    f.write('- 预期最终 APK SHA-256: `%s`\n' % (expected or '<未提供>'))
    f.write('- 设备 APK 实际 SHA-256: `%s`\n' % (apk_sha or '<未取得>'))
    f.write('- 设备端超时: `%ss`\n\n' % timeout)
    f.write('## 复核方法\n\n')
    f.write('设备脚本以 root 在 `unshare -m` + `mount --make-rprivate /` 私有挂载命名空间中运行；\n')
    f.write('`app_process` 从已安装 APK 加载 `CapabilityVerifyMain`，调用与界面相同的\n')
    f.write('`CapabilityPack` / `CapabilityExecutor` / `AppliedPack` 执行 hosts.add 与 mount.bind，\n')
    f.write('覆盖执行前快照（hosts.orig 0600、snapshot 目录 0700）、写入回读、固定阶段逆序回滚、\n')
    f.write('hosts SHA/mode/owner/context 与 mount.bind 源标签基线对比。测试不启动 UI、不改 App\n')
    f.write('自身权限/偏好，不执行 pm grant/revoke，不写全局 hosts。\n\n')
    f.write('## 断言结果\n\n')
    for k,v in res: f.write('- `%s` — %s\n' % (k,v))
    f.write('\n## 用例退出码\n\n')
    for k,v in cases.items(): f.write('- `%s`: %s\n' % (k,v))
    f.write('\n## 全局基线对比\n\n')
    for k in sorted(set(b)|set(a)):
        f.write('- `%s`: %s → %s\n' % (k,b.get(k),a.get(k)))
    f.write('\n## 结论\n\n')
    if problems:
        for p in problems: f.write('- FAIL: %s\n' % p)
    else:
        f.write('- 私有挂载命名空间内 App 引擎 hosts.add / mount.bind 两条受控链全部 PASS。\n')
        f.write('- 全局 hosts、全局 mountinfo、/data/adb/capability、App 权限块与 APK 摘要前后不变。\n')
    f.write('\n设备日志见 `device.log`；基线 diff 见 `device-snapshot-diff.txt`。\n')
sys.exit(rc)
PYSUM
RC=$?
echo "app-engine-verify runner result: $(cat "$OUT/summary.md" | sed -n 's/^- 总判定: //p' | head -n 1) rc=$RC"
exit "$RC"
