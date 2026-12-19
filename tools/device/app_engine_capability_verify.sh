#!/system/bin/sh
# App 引擎受控真机复核（最终 APK / 私有 mount namespace）。
#
# 用法：
#   sh app_engine_capability_verify.sh --baseline com.dsh.perf.root
#   su -c 'sh app_engine_capability_verify.sh'
#
# 行为：外层用 unshare -m 进入私有挂载命名空间，把 mount propagation 设为 private；
# 用 app_process 从已安装的最终 APK 加载 CapabilityVerifyMain，调用与界面相同的
# CapabilityExecutor / CapabilityPack / AppliedPack 做 hosts.add 与 mount.bind 的
# 快照→写入→回读→逆序回滚→基线对比。只读取 APK 路径和摘要，不改 App 权限/偏好。
# 不启动 UI、不 pm grant/revoke、不改 App 进程；快照/临时文件位于
# /data/adb/capability/aev.verify.* 与 /data/local/tmp，退出清理。外层的
# pre/post 基线由宿主 runner 对比。

MODE=run
PKG=com.dsh.perf.root
TMP=""
RUNID=""
HS_ID=""
MT_ID=""
BUSYBOX=""
OUTER_TIMEOUT=${AEV_OUTER_TIMEOUT:-300}

case "${1:-}" in
  --baseline)
    MODE=baseline
    [ -n "${2:-}" ] && PKG="$2"
    ;;
  --inner)
    MODE=inner
    TMP="${2:-}"
    RUNID="${3:-}"
    HS_ID="${4:-}"
    MT_ID="${5:-}"
    ;;
  --help|-h)
    sed -n '2,22p' "$0" 2>/dev/null
    exit 0
    ;;
  "") ;;
  *) echo "AEV_FATAL unknown argument: $1" >&2; exit 2 ;;
esac

tmo() { _t="$1"; shift; timeout "$_t" "$@"; }
sha_of() { tmo 10 sha256sum "$1" 2>/dev/null | awk '{print $1}'; }
mode_of() { tmo 10 stat -c '%a' "$1" 2>/dev/null; }
ctx_of() { tmo 10 stat -c '%C' "$1" 2>/dev/null; }

find_busybox() {
  for b in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox /data/adb/ap/bin/busybox; do
    [ -x "$b" ] && { printf '%s' "$b"; return 0; }
  done
  command -v busybox 2>/dev/null | head -n 1
}

apk_path() {
  tmo 25 pm path "$PKG" 2>/dev/null | sed -n 's/^package://p' | head -n 1
}

perms_hash() {
  _pkg="$1"
  _out=$(tmo 30 sh -c "dumpsys package '$_pkg' 2>/dev/null | sed -n '/requested permissions:/,/Queries:/p' | sha256sum" 2>/dev/null | awk '{print $1}')
  [ -n "$_out" ] || _out=hash_failed
  printf '%s' "$_out"
}

baseline_mode() {
  echo "AEV_BASE hosts_sha $(sha_of /system/etc/hosts)"
  echo "AEV_BASE hosts_mode $(mode_of /system/etc/hosts)"
  echo "AEV_BASE hosts_ctx $(ctx_of /system/etc/hosts)"
  _h=$(tmo 5 sh -c "grep -c ' /system/etc/hosts ' /proc/1/mountinfo 2>/dev/null" 2>/dev/null || true)
  [ -n "$_h" ] || _h=0
  echo "AEV_BASE hosts_mount_lines $_h"
  _v=$(tmo 5 sh -c "grep -c 'aev-' /proc/1/mountinfo 2>/dev/null" 2>/dev/null || true)
  [ -n "$_v" ] || _v=0
  echo "AEV_BASE test_mount_lines $_v"
  _cap=absent
  if [ -e /data/adb/capability ]; then
    _cap=$(tmo 5 stat -c 'present:%a:%u:%g:%C' /data/adb/capability 2>/dev/null)
    [ -n "$_cap" ] || _cap=present_unreadable
  fi
  echo "AEV_BASE capability $_cap"
  if tmo 25 sh -c "pm list packages '$PKG' 2>/dev/null | grep -q 'package:$PKG'"; then
    echo "AEV_BASE package_perms $(perms_hash "$PKG")"
    echo "AEV_BASE package_installed 1"
  else
    echo "AEV_BASE package_perms absent"
    echo "AEV_BASE package_installed 0"
  fi
  _apk=$(apk_path)
  if [ -n "$_apk" ] && [ -f "$_apk" ]; then
    echo "AEV_BASE apk_sha $(sha_of "$_apk")"
    echo "AEV_BASE apk_path $_apk"
  else
    echo "AEV_BASE apk_sha absent"
    echo "AEV_BASE apk_path absent"
  fi
}

if [ "$MODE" = "baseline" ]; then
  baseline_mode
  exit 0
fi

if [ "$(id -u)" != "0" ]; then
  echo "AEV_FATAL root required"
  exit 3
fi

NOW=$(date +%s)
RUNID="${NOW}-$$"
HS_ID="aev.verify.hosts.$RUNID"
MT_ID="aev.verify.mount.$RUNID"
TMP="/data/local/tmp/aev-$RUNID"
CAP_ROOT=/data/adb/capability
CAP_PREEXISTED=0
[ -d "$CAP_ROOT" ] && CAP_PREEXISTED=1
BUSYBOX=$(find_busybox)
BUSD=$(command -v unshare 2>/dev/null)

cleanup_outer() {
  _rc=$?
  trap - EXIT INT TERM
  echo "AEV_CLEANUP begin"
  rm -rf "/data/adb/capability/$HS_ID" "/data/adb/capability/$MT_ID" 2>/dev/null
  if [ "$CAP_PREEXISTED" = 0 ]; then
    rmdir "$CAP_ROOT" 2>/dev/null && echo "AEV_CLEANUP capability_root_removed=yes" \
      || echo "AEV_CLEANUP capability_root_removed=no"
  fi
  rm -rf "$TMP" 2>/dev/null
  [ -e "$TMP" ] && echo "AEV_CLEANUP tmp_removed=no" || echo "AEV_CLEANUP tmp_removed=yes"
  echo "AEV_CLEANUP done rc=$_rc"
  exit "$_rc"
}
trap cleanup_outer EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

mkdir -p "$TMP" || { echo "AEV_FATAL cannot create tmp: $TMP"; exit 1; }
chmod 700 "$TMP"

if [ -z "$BUSD" ]; then
  echo "AEV_FATAL unshare not available"
  exit 1
fi
if [ -z "$BUSYBOX" ]; then
  echo "AEV_FATAL busybox not available; refusing to mount without private propagation"
  exit 1
fi

# 内层在 unshare -m 的私有命名空间里运行；绑定挂载不会传播到全局。
cat > "$TMP/inner.sh" <<'__INNER_EOF__'
#!/system/bin/sh
TMP="$1"
RUNID="$2"
HS_ID="$3"
MT_ID="$4"
PKG="$5"
BUSYBOX="$6"

finish() {
  _rc=$?
  trap - EXIT INT TERM
  echo "AEV_INNER_DONE rc=$_rc"
  exit "$_rc"
}
trap finish EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

echo "AEV_INNER namespace begin"
"$BUSYBOX" mount --make-rprivate / || { echo "AEV_FATAL make-rprivate failed"; exit 1; }
meta=$(stat -c '%a %u:%g' "$TMP" 2>/dev/null)
[ "$meta" = "700 0:0" ] || { echo "AEV_FATAL tmp meta=$meta"; exit 1; }

APK=$(pm path "$PKG" 2>/dev/null | sed -n 's/^package://p' | head -n 1)
[ -n "$APK" ] && [ -f "$APK" ] || { echo "AEV_FATAL apk not found for $PKG"; exit 1; }
APP_PROCESS=/system/bin/app_process
[ -x "$APP_PROCESS" ] || APP_PROCESS=/system/bin/app_process64
[ -x "$APP_PROCESS" ] || { echo "AEV_FATAL app_process not found"; exit 1; }
echo "AEV_APK path=$APK sha=$(sha256sum "$APK" 2>/dev/null | awk '{print $1}')"
echo "AEV_APP_PROCESS $APP_PROCESS"
echo "AEV_ID $(id)"

mkdir -p "/data/adb/capability/$MT_ID" || exit 1
printf '127.0.0.1 aev-mount.invalid\n' > "/data/adb/capability/$MT_ID/verify-hosts"
chmod 600 "/data/adb/capability/$MT_ID/verify-hosts"
chown 0:0 "/data/adb/capability/$MT_ID/verify-hosts"

cat > "$TMP/hosts-pack.json" <<__PACK1__
{"format":1,"id":"$HS_ID","name":"App engine hosts verification","version":"1.0","description":"controlled engine verification; private mount namespace only","minSdk":24,"maxSdk":1000,"actions":[{"type":"hosts.add","ip":"127.0.0.1","host":"aev-hosts.invalid"}]}
__PACK1__
cat > "$TMP/mount-pack.json" <<__PACK2__
{"format":1,"id":"$MT_ID","name":"App engine mount verification","version":"1.0","description":"controlled engine verification; private mount namespace only","minSdk":24,"maxSdk":1000,"actions":[{"type":"mount.bind","source":"/data/adb/capability/$MT_ID/verify-hosts","target":"/system/etc/hosts"}]}
__PACK2__

run_case() {
  _kind="$1"
  _pack="$2"
  _name="$3"
  echo "AEV_CASE $_name start kind=$_kind"
  CLASSPATH="$APK" "$APP_PROCESS" /system/bin com.dsh.perf.root.CapabilityVerifyMain "$_pack" "$_kind"
  _rc=$?
  echo "AEV_CASE $_name exit=$_rc"
}

run_case hosts "$TMP/hosts-pack.json" hosts_add
run_case mount "$TMP/mount-pack.json" mount_bind

if grep -F ' /system/etc/hosts ' /proc/self/mountinfo >/dev/null 2>&1; then
  echo "AEV_RESULT inner_hosts_mount_clean FAIL"
  exit 1
else
  echo "AEV_RESULT inner_hosts_mount_clean PASS"
fi
echo "AEV_INNER_SUMMARY done"
__INNER_EOF__
chmod 700 "$TMP/inner.sh"

# 外层 timeout 防止 app_process 卡死；子进程继承 unshare 的私有命名空间。
tmo "$OUTER_TIMEOUT" "$BUSD" -m sh "$TMP/inner.sh" "$TMP" "$RUNID" "$HS_ID" "$MT_ID" "$PKG" "$BUSYBOX"
RC=$?
echo "AEV_OUTER_EXIT $RC"
exit "$RC"
