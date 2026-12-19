#!/bin/sh
# 后台受控回滚验证工具的纯静态自检（不连设备、不改设备）。
# 用法：sh test/background/run.sh
#
# 检查点：
#   - 脚本语法（sh / bash -n）
#   - 设备脚本：unshare -m、私有挂载传播、watchdog + trap、timeout 包裹、
#     hosts sha/mode/context 验证、chcon 标签恢复、/data/local/tmp 临时目录清理
#   - 设备脚本禁止项：前台 UI 操作、真实 pm grant/revoke/install、重启、
#     写入 /data/adb/capability
#   - 宿主 runner：timeout/后台子进程、push + su、前后基线、报告文件、
#     三个 JVM 用例、WARN 注入参数
set -eu

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
DEV="$ROOT/tools/device/background_capability_verify.sh"
RUN="$ROOT/tools/background_verify.sh"
PASS_N=0
FAIL_N=0

pass() { PASS_N=$((PASS_N + 1)); }
fail() {
  FAIL_N=$((FAIL_N + 1))
  echo "FAIL: $*" >&2
}

check_has() {
  # check_has FILE PATTERN DESC
  if grep -q -- "$2" "$1"; then
    pass
  else
    fail "$3 (missing pattern: $2)"
  fi
}

check_absent_code() {
  # 去掉整行注释与行尾注释后再查禁止项，避免说明文字误报。
  if sed 's/#.*$//' "$1" | grep -qE -- "$2"; then
    fail "$3 (forbidden pattern: $2)"
  else
    pass
  fi
}

for f in "$DEV" "$RUN"; do
  if [ ! -f "$f" ]; then
    echo "missing file: $f" >&2
    exit 1
  fi
done

# ---------------------------------------------------------------- 语法
if sh -n "$DEV"; then pass; else fail "sh -n device script"; fi
if sh -n "$RUN"; then pass; else fail "sh -n runner"; fi
if command -v bash >/dev/null 2>&1; then
  if bash -n "$DEV"; then pass; else fail "bash -n device script"; fi
  if bash -n "$RUN"; then pass; else fail "bash -n runner"; fi
fi

# ---------------------------------------------------------------- 设备脚本必备结构
check_has "$DEV" "trap 'on_exit' EXIT" "设备脚本 EXIT trap"
check_has "$DEV" "trap 'on_signal INT' INT" "设备脚本 INT trap"
check_has "$DEV" "trap 'on_signal TERM' TERM" "设备脚本 TERM trap"
check_has "$DEV" 'sleep "$WATCHDOG_SECS"' "设备脚本 watchdog sleep"
check_has "$DEV" 'kill -TERM "$MAIN_PID"' "设备脚本 watchdog 发 TERM"
check_has "$DEV" "unshare -m" "设备脚本使用私有 mount namespace"
check_has "$DEV" "--make-rprivate" "设备脚本关闭挂载传播"
check_has "$DEV" "mount --bind" "设备脚本使用 bind mount"
check_has "$DEV" "umount /system/etc/hosts" "设备脚本回滚 umount hosts"
check_has "$DEV" "chcon" "设备脚本使用 chcon"
check_has "$DEV" "sha256sum" "设备脚本校验 SHA-256"
check_has "$DEV" "stat -c '%a'" "设备脚本记录 mode"
check_has "$DEV" "stat -c '%C'" "设备脚本记录 SELinux context"
check_has "$DEV" "ls -lZ" "设备脚本记录 ls -Z"
check_has "$DEV" "timeout \"\$_tmo_secs\"" "设备脚本统一 timeout 包裹"
check_has "$DEV" "tmo 15 mount --bind" "设备脚本 mount 经 timeout"
check_has "$DEV" "tmo 15 umount /system/etc/hosts" "设备脚本 umount 经 timeout"
check_has "$DEV" "tmo 10 chcon" "设备脚本 chcon 经 timeout"
check_has "$DEV" "/data/local/tmp/bgv-" "设备脚本临时目录位于 /data/local/tmp"
check_has "$DEV" 'rm -rf "$TMP"' "设备脚本清理临时目录"
check_has "$DEV" "--baseline" "设备脚本支持只读基线模式"
check_has "$DEV" "--inject-restore-fail" "设备脚本支持 WARN 注入"
check_has "$DEV" "BGV_RESULT" "设备脚本输出机器可读结果"
check_has "$DEV" "test1_hosts_roundtrip" "测试 1 存在"
check_has "$DEV" "test2_mount_bind_label_restore" "测试 2 存在"
check_has "$DEV" "test3_idempotent_failure_branch" "测试 3 存在"
check_has "$DEV" "global_integrity" "全局完整性检查存在"
check_has "$DEV" "BGV_SNAPSHOT" "设备脚本输出 before/apply/after 快照"
if grep -q '^set -e' "$DEV"; then
  fail "设备脚本不应 set -e（失败时必须继续清理）"
else
  pass
fi

# ---------------------------------------------------------------- 设备脚本禁止项
check_absent_code "$DEV" '(^|[^[:alnum:]_])(am start|am force-stop|input tap|input text|input keyevent|uiautomator|monkey)([^[:alnum:]_]|$)' "设备脚本不得操作前台 UI"
check_absent_code "$DEV" 'pm (grant|revoke|install|uninstall)' "设备脚本不得执行 pm grant/revoke/install/uninstall"
check_absent_code "$DEV" '(^|[^[:alnum:]_])reboot([^[:alnum:]_]|$)' "设备脚本不得重启"
check_absent_code "$DEV" '(^|[^[:alnum:]_])(svc power|settings put|setprop)([^[:alnum:]_]|$)' "设备脚本不得改系统设置"
check_absent_code "$DEV" '(rm -rf|mkdir -p|cp |mv |touch |chmod |chown |>>?)[^#]*/data/adb/capability' "设备脚本不得写入 /data/adb/capability"
check_absent_code "$DEV" '(rm -rf|mkdir -p|cp |mv |touch |chmod |chown |>>?)[^#]*/data/adb' "设备脚本不得写入 /data/adb"
if sed 's/#.*$//' "$DEV" | grep -E '/data/adb/capability' | grep -qE '(rm |cp |mv |mkdir |touch |chmod |chown )[^|;]*/data/adb/capability|>>?[[:space:]]*/data/adb/capability'; then
  fail "设备脚本 /data/adb/capability 引用必须是只读检查"
else
  pass
fi

# ---------------------------------------------------------------- runner 必备结构
check_has "$RUN" "reports/background-verify" "runner 报告目录"
check_has "$RUN" "device.log" "runner 产出 device.log"
check_has "$RUN" "device-snapshot-diff.txt" "runner 产出 device-snapshot-diff.txt"
check_has "$RUN" "jvm.log" "runner 产出 jvm.log"
check_has "$RUN" "summary.md" "runner 产出 summary.md"
check_has "$RUN" "timeout \"\$DEVICE_TIMEOUT\"" "runner 设备总超时"
check_has "$RUN" "timeout \"\$JVM_TIMEOUT\"" "runner JVM 超时"
check_has "$RUN" ") &" "runner 使用后台子进程"
check_has "$RUN" "wait " "runner 等待后台子进程"
check_has "$RUN" "test/capability/run.sh" "runner 运行 capability JVM 用例"
check_has "$RUN" "test/convert/run.sh" "runner 运行 convert JVM 用例"
check_has "$RUN" "test/selfheal/run.sh" "runner 运行 selfheal JVM 用例"
check_has "$RUN" "test/capability/run.sh" "runner 后台 JVM：capability"
check_has "$RUN" "push \"\$DEV_SCRIPT\" \"\$REMOTE\"" "runner push 设备脚本"
check_has "$RUN" "su -c" "runner 经 root 运行设备脚本"
check_has "$RUN" "--baseline" "runner 采集前后基线"
check_has "$RUN" "BGV_BASE" "runner 解析全局基线"
check_has "$RUN" "BGV_RESULT" "runner 解析设备结果"
check_has "$RUN" "--inject-restore-fail" "runner 支持 WARN 注入"
check_has "$RUN" "collection_failed" "runner 对基线采集失败不写 PASS"
check_has "$RUN" "FAIL_REASONS" "runner 记录失败原因"
if sed 's/#.*$//' "$RUN" | grep -qE '(am start|input tap|input keyevent|uiautomator|monkey)'; then
  fail "runner 不得操作前台 UI"
else
  pass
fi
if sed 's/#.*$//' "$RUN" | grep -qE 'su -c .*pm (grant|revoke|install|uninstall)'; then
  fail "runner 不得经 su 执行 pm grant/revoke/install"
else
  pass
fi

# ---------------------------------------------------------------- 报告
echo "background static tests: $PASS_N passed, $FAIL_N failed"
if [ "$FAIL_N" -gt 0 ]; then
  exit 1
fi
exit 0
