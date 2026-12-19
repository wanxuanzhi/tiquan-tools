#!/bin/sh
# 后台受控、隔离化回滚验证（宿主端 runner，Ubuntu + adb）。
#
# 用法：
#   sh tools/background_verify.sh [--serial 127.0.0.1:5555]
#                                 [--inject-restore-fail] [--skip-jvm]
#                                 [--device-timeout 300] [--jvm-timeout 300]
#   bash tools/background_verify.sh ...
#
# 说明：
#   * 需要已连接的 root 设备（adb shell su -c 可执行）与 java/javac。
#   * 把 tools/device/background_capability_verify.sh push 到 /data/local/tmp，
#     通过 su 在 unshare -m 私有 mount namespace 中运行；不依赖手机前台页面，
#     不启动/操作目标 App 界面，不改 App 权限/偏好，不做 pm grant，不重启。
#   * 同时后台运行纯 JVM 用例：test/capability/run.sh、test/convert/run.sh、
#     test/selfheal/run.sh（可用 --skip-jvm 跳过）。JVM 结果只是后台 JVM 验证，
#     不代表真机写入。
#   * 运行前后各采集一次设备全局基线（hosts sha/mode/context、mountinfo、
#     /data/adb/capability、App 权限块哈希）并 diff。
#   * 报告：reports/background-verify/<timestamp>/
#       device.log  device-snapshot-diff.txt  jvm.log  summary.md
#   * 退出码：0 = 全部 PASS；2 = 无 FAIL 但有 WARN（例如注入了标签恢复失败）；
#      1 = 存在 FAIL / 缺失结果 / 设备不可用 / 基线变化；3 = 用法错误。
#   * --inject-restore-fail 用于验证“标红/WARN 语义”：设备端测试 2 故意跳过
#     源文件标签恢复，结果为 WARN；清理阶段会补做恢复并单独记录 PASS/FAIL。
#
# 环境变量：ADB（adb 可执行文件，默认 adb）、ADB_SERIAL、BGV_APP_PKG。

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
ADB_BIN=${ADB:-adb}
APP_PKG=${BGV_APP_PKG:-com.dsh.perf.root}
SERIAL=${ADB_SERIAL:-127.0.0.1:5555}
INJECT=0
RUN_JVM=1
DEVICE_TIMEOUT=${BGV_DEVICE_TIMEOUT:-300}
JVM_TIMEOUT=${BGV_JVM_TIMEOUT:-300}

usage() {
  sed -n '2,30p' "$0" 2>/dev/null
}

while [ $# -gt 0 ]; do
  case "$1" in
    --serial)
      [ $# -ge 2 ] || { echo "missing value for --serial" >&2; exit 3; }
      SERIAL=$2
      shift 2
      ;;
    --inject-restore-fail)
      INJECT=1
      shift
      ;;
    --skip-jvm)
      RUN_JVM=0
      shift
      ;;
    --device-timeout)
      [ $# -ge 2 ] || { echo "missing value for --device-timeout" >&2; exit 3; }
      DEVICE_TIMEOUT=$2
      shift 2
      ;;
    --jvm-timeout)
      [ $# -ge 2 ] || { echo "missing value for --jvm-timeout" >&2; exit 3; }
      JVM_TIMEOUT=$2
      shift 2
      ;;
    --help|-h)
      usage
      exit 0
      ;;
    *)
      echo "unknown argument: $1" >&2
      usage >&2
      exit 3
      ;;
  esac
done

DEV_SCRIPT="$ROOT/tools/device/background_capability_verify.sh"
if [ ! -f "$DEV_SCRIPT" ]; then
  echo "missing device script: $DEV_SCRIPT" >&2
  exit 3
fi

TS=$(date +%Y%m%d-%H%M%S)
OUT="$ROOT/reports/background-verify/$TS"
if [ -e "$OUT" ]; then
  OUT="$OUT-$$"
fi
mkdir -p "$OUT" || { echo "cannot create report dir: $OUT" >&2; exit 1; }

REMOTE=""
PUSH_OK=0
DEV_JOB=""
PID_CAP=""
PID_CONV=""
PID_SELF=""
DEVICE_RC=255

cleanup() {
  _rc=$?
  trap - EXIT INT TERM
  [ -n "$DEV_JOB" ] && kill "$DEV_JOB" 2>/dev/null
  for _p in $PID_CAP $PID_CONV $PID_SELF; do
    kill "$_p" 2>/dev/null
  done
  if [ -n "$REMOTE" ] && [ "$PUSH_OK" = 1 ]; then
    "$ADB_BIN" -s "$SERIAL" shell "rm -f '$REMOTE'" >/dev/null 2>&1 || true
  fi
  exit "$_rc"
}
trap 'cleanup' EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

# ---------------------------------------------------------------------------
# 基线采集（设备只读）
# ---------------------------------------------------------------------------
collect_baseline() {
  _file=$1
  _raw="$OUT/.baseline-$(basename "$_file").raw"
  "$ADB_BIN" -s "$SERIAL" shell "su -c 'sh $REMOTE --baseline $APP_PKG'" > "$_raw" 2>&1
  _rc=$?
  grep '^BGV_BASE ' "$_raw" > "$_file" 2>/dev/null || true
  if [ ! -s "$_file" ]; then
    echo "BGV_BASE collection_failed rc=$_rc" > "$_file"
  fi
  return $_rc
}

# ---------------------------------------------------------------------------
# 设备可用性与 push
# ---------------------------------------------------------------------------
if "$ADB_BIN" -s "$SERIAL" get-state > "$OUT/.device-state.log" 2>&1 && \
   [ "$(cat "$OUT/.device-state.log" 2>/dev/null | tr -d '\r\n')" = "device" ]; then
  REMOTE="/data/local/tmp/bgv-host-$(date +%s)-$$.sh"
  if "$ADB_BIN" -s "$SERIAL" push "$DEV_SCRIPT" "$REMOTE" > "$OUT/.push.log" 2>&1; then
    PUSH_OK=1
  fi
else
  echo "device not available: serial=$SERIAL (see .device-state.log)" > "$OUT/.device-state.log"
fi

# ---------------------------------------------------------------------------
# 运行前基线
# ---------------------------------------------------------------------------
BASE_BEFORE_RC=1
if [ "$PUSH_OK" = 1 ]; then
  collect_baseline "$OUT/.before.txt"
  BASE_BEFORE_RC=$?
else
  echo "BGV_BASE collection_failed push_or_device_failed" > "$OUT/.before.txt"
fi

# ---------------------------------------------------------------------------
# 纯 JVM 用例后台运行（与设备测试并发；不影响设备）
# ---------------------------------------------------------------------------
if [ "$RUN_JVM" = 1 ]; then
  (
    cd "$ROOT" || exit 1
    timeout "$JVM_TIMEOUT" sh test/capability/run.sh > "$OUT/.jvm-capability.log" 2>&1
    echo $? > "$OUT/.jvm-capability.rc"
  ) &
  PID_CAP=$!
  (
    cd "$ROOT" || exit 1
    timeout "$JVM_TIMEOUT" sh test/convert/run.sh > "$OUT/.jvm-convert.log" 2>&1
    echo $? > "$OUT/.jvm-convert.rc"
  ) &
  PID_CONV=$!
  (
    cd "$ROOT" || exit 1
    timeout "$JVM_TIMEOUT" sh test/selfheal/run.sh > "$OUT/.jvm-selfheal.log" 2>&1
    echo $? > "$OUT/.jvm-selfheal.rc"
  ) &
  PID_SELF=$!
fi

# ---------------------------------------------------------------------------
# 设备端隔离测试（总时长由 timeout + 后台子进程控制）
# ---------------------------------------------------------------------------
DEV_ARGS=""
[ "$INJECT" = 1 ] && DEV_ARGS="--inject-restore-fail"
if [ "$PUSH_OK" = 1 ]; then
  (
    timeout "$DEVICE_TIMEOUT" "$ADB_BIN" -s "$SERIAL" shell "su -c 'sh $REMOTE $DEV_ARGS'" \
      > "$OUT/.device.raw" 2>&1
    echo $? > "$OUT/.device.rc"
  ) &
  DEV_JOB=$!
  wait "$DEV_JOB" 2>/dev/null
else
  echo "device push failed or device unavailable; device test not run" > "$OUT/.device.raw"
  echo 125 > "$OUT/.device.rc"
fi

if [ -s "$OUT/.device.rc" ]; then
  DEVICE_RC=$(cat "$OUT/.device.rc")
else
  DEVICE_RC=255
fi

{
  echo "# background-verify device log"
  echo "# time: $(date '+%Y-%m-%d %H:%M:%S %Z')"
  echo "# serial: $SERIAL"
  echo "# remote_script: ${REMOTE:-<not pushed>}"
  echo "# inject_restore_fail: $INJECT"
  echo "# device_timeout: ${DEVICE_TIMEOUT}s"
  echo "# device_exit: $DEVICE_RC"
  echo "# --- device script output (stdout+stderr) ---"
  if [ -s "$OUT/.device.raw" ]; then
    cat "$OUT/.device.raw"
  else
    echo "(empty)"
  fi
} > "$OUT/device.log"

# 设备测试结束后再采一次基线
BASE_AFTER_RC=1
if [ "$PUSH_OK" = 1 ]; then
  sleep 1
  collect_baseline "$OUT/.after.txt"
  BASE_AFTER_RC=$?
else
  echo "BGV_BASE collection_failed push_or_device_failed" > "$OUT/.after.txt"
fi

# ---------------------------------------------------------------------------
# 等待 JVM
# ---------------------------------------------------------------------------
if [ "$RUN_JVM" = 1 ]; then
  [ -n "$PID_CAP" ] && wait "$PID_CAP" 2>/dev/null
  [ -n "$PID_CONV" ] && wait "$PID_CONV" 2>/dev/null
  [ -n "$PID_SELF" ] && wait "$PID_SELF" 2>/dev/null
fi

jvm_rc() {
  _f="$OUT/.jvm-$1.rc"
  if [ -f "$_f" ]; then
    cat "$_f"
  else
    echo 127
  fi
}

{
  echo "# background JVM verification (host javac/java; NOT device writes)"
  echo "# time: $(date '+%Y-%m-%d %H:%M:%S %Z')"
  if [ "$RUN_JVM" != 1 ]; then
    echo "# skipped by --skip-jvm"
  else
    for _name in capability convert selfheal; do
      echo ""
      echo "===== $_name: exit=$(jvm_rc "$_name") ====="
      if [ -f "$OUT/.jvm-$_name.log" ]; then
        cat "$OUT/.jvm-$_name.log"
      else
        echo "(no log; test did not run)"
      fi
    done
  fi
} > "$OUT/jvm.log"

# ---------------------------------------------------------------------------
# 全局基线对比
# ---------------------------------------------------------------------------
SNAPSHOT_OK=0
if [ -s "$OUT/.before.txt" ] && [ -s "$OUT/.after.txt" ] && \
   ! grep -q 'collection_failed' "$OUT/.before.txt" && \
   ! grep -q 'collection_failed' "$OUT/.after.txt" && \
   cmp -s "$OUT/.before.txt" "$OUT/.after.txt"; then
  SNAPSHOT_OK=1
fi
{
  echo "# device global snapshot diff"
  echo "# before (adb rc=$BASE_BEFORE_RC)"
  cat "$OUT/.before.txt"
  echo "# after (adb rc=$BASE_AFTER_RC)"
  cat "$OUT/.after.txt"
  echo "# diff (- before, + after)"
  if cmp -s "$OUT/.before.txt" "$OUT/.after.txt"; then
    echo "(no differences)"
  else
    diff -u "$OUT/.before.txt" "$OUT/.after.txt" 2>&1 || true
  fi
  if [ "$SNAPSHOT_OK" = 1 ]; then
    echo "# verdict: PASS (before == after)"
  else
    echo "# verdict: FAIL (snapshot missing, collection failed, or changed)"
  fi
} > "$OUT/device-snapshot-diff.txt"

# ---------------------------------------------------------------------------
# 解析设备结果
# ---------------------------------------------------------------------------
device_item() {
  _item=$1
  _st=$(grep "^BGV_RESULT $_item " "$OUT/device.log" 2>/dev/null | tail -n 1 | awk '{print $3}')
  [ -n "$_st" ] || _st=MISSING
  echo "$_st"
}

device_evidence() {
  _item=$1
  case "$_item" in
    test1_hosts_roundtrip)
      grep -E 'BGV_SNAPSHOT test1 |ITEM END test1_hosts_roundtrip' "$OUT/device.log" 2>/dev/null | head -n 8 || true
      ;;
    test2_mount_bind_label_restore)
      grep -E 'BGV_SNAPSHOT test2 |T2 inject|ITEM END test2_mount_bind_label_restore' "$OUT/device.log" 2>/dev/null | head -n 8 || true
      ;;
    test3_idempotent_failure_branch)
      grep -E 'T3 |BGV_SNAPSHOT test3 |ITEM END test3_idempotent_failure_branch' "$OUT/device.log" 2>/dev/null | head -n 8 || true
      ;;
    cleanup_resource_restore)
      grep -E 'BGV\] CLEANUP|ITEM END cleanup_resource_restore' "$OUT/device.log" 2>/dev/null | head -n 8 || true
      ;;
    global_integrity)
      grep -E 'BGV_SNAPSHOT global |BGV\] GLOBAL|OUTER done|ITEM END global_integrity' "$OUT/device.log" 2>/dev/null | head -n 8 || true
      ;;
  esac
}

snap_val() {
  awk -v k="$2" '$1=="BGV_BASE" && $2==k {print $3}' "$1" 2>/dev/null
}

OVERALL_FAIL=0
OVERALL_WARN=0
WARN_ITEMS=""
FAIL_REASONS=""

if [ "$DEVICE_RC" -ne 0 ]; then
  OVERALL_FAIL=1
  FAIL_REASONS="$FAIL_REASONS
- 设备脚本退出码非零：$DEVICE_RC"
fi

ITEMS="test1_hosts_roundtrip test2_mount_bind_label_restore test3_idempotent_failure_branch cleanup_resource_restore global_integrity"
for _item in $ITEMS; do
  _st=$(device_item "$_item")
  case "$_st" in
    PASS) ;;
    WARN)
      OVERALL_WARN=1
      WARN_ITEMS="$WARN_ITEMS $_item"
      ;;
    *)
      OVERALL_FAIL=1
      FAIL_REASONS="$FAIL_REASONS
- 设备项 $_item = $_st"
      ;;
  esac
done

if [ "$SNAPSHOT_OK" != 1 ]; then
  OVERALL_FAIL=1
  FAIL_REASONS="$FAIL_REASONS
- 运行前后全局基线不一致或采集失败（详见 device-snapshot-diff.txt）"
fi

JVM_CAP_RC=$(jvm_rc capability)
JVM_CONV_RC=$(jvm_rc convert)
JVM_SELF_RC=$(jvm_rc selfheal)
if [ "$RUN_JVM" = 1 ]; then
  [ "$JVM_CAP_RC" -eq 0 ] || { OVERALL_FAIL=1; FAIL_REASONS="$FAIL_REASONS
- 后台 JVM 用例 test/capability/run.sh 退出码 $JVM_CAP_RC"; }
  [ "$JVM_CONV_RC" -eq 0 ] || { OVERALL_FAIL=1; FAIL_REASONS="$FAIL_REASONS
- 后台 JVM 用例 test/convert/run.sh 退出码 $JVM_CONV_RC"; }
  [ "$JVM_SELF_RC" -eq 0 ] || { OVERALL_FAIL=1; FAIL_REASONS="$FAIL_REASONS
- 后台 JVM 用例 test/selfheal/run.sh 退出码 $JVM_SELF_RC"; }
fi

if [ "$OVERALL_FAIL" = 1 ]; then
  OVERALL=FAIL
  EXIT_CODE=1
elif [ "$OVERALL_WARN" = 1 ]; then
  OVERALL=WARN
  EXIT_CODE=2
else
  OVERALL=PASS
  EXIT_CODE=0
fi

# ---------------------------------------------------------------------------
# summary.md
# ---------------------------------------------------------------------------
{
  echo "# 后台受控回滚验证报告"
  echo
  echo "- 时间: $(date '+%Y-%m-%d %H:%M:%S %Z')"
  echo "- 设备: \`$SERIAL\` · App 权限快照包名: \`$APP_PKG\`"
  echo "- 报告目录: \`$OUT\`"
  echo "- 总判定: **$OVERALL**（runner exit=$EXIT_CODE）"
  echo "- 标记: \`真机隔离验证\` = unshare -m 私有 mount namespace 内真实 bind/umount；\`后台 JVM 验证\` = 宿主 javac/java，不代表真机写入"
  if [ "$INJECT" = 1 ]; then
    echo "- 本次启用了 \`--inject-restore-fail\`：测试 2 故意跳过标签恢复以验证 WARN 语义，清理阶段补做恢复"
  fi
  if [ -n "$FAIL_REASONS" ]; then
    echo
    echo "## 失败原因"
    echo "$FAIL_REASONS"
  fi
  echo
  echo "## 1. 真机隔离验证（设备端）"
  echo
  echo "设备脚本 \`tools/device/background_capability_verify.sh\` 以 root 运行，内层通过 \`unshare -m\` 进入私有 mount namespace，并先执行 \`mount --make-rprivate /\`（本设备使用 busybox）。不启动/操作目标 App 界面。设备脚本退出码：\`$DEVICE_RC\`。"
  echo
  echo "| 项目 | 结果 | 说明 |"
  echo "|---|---|---|"
  echo "| test1_hosts_roundtrip | $(device_item test1_hosts_roundtrip) | hosts 合并写入 + bind + 回滚，验证注入内容/SHA-256/mode/context 并确认回滚后恢复 |"
  echo "| test2_mount_bind_label_restore | $(device_item test2_mount_bind_label_restore) | 临时源文件 chcon 到目标 context 后 bind，回滚并恢复源文件原 SELinux 标签/mode/SHA-256 |"
  echo "| test3_idempotent_failure_branch | $(device_item test3_idempotent_failure_branch) | 失败分支（bind 到不存在目标）+ 连续两次 rollback 幂等，确认不误改基线 |"
  echo "| cleanup_resource_restore | $(device_item cleanup_resource_restore) | 清理阶段卸载测试 bind、恢复临时源文件标签、删除 /data/local/tmp 临时目录 |"
  echo "| global_integrity | $(device_item global_integrity) | 退出 namespace 后校验全局 hosts、全局 mountinfo、/data/adb/capability 未变 |"
  echo
  echo "### 设备项证据"
  for _item in $ITEMS; do
    echo
    echo "**$_item — $(device_item "$_item")**"
    echo
    echo '```'
    _ev=$(device_evidence "$_item")
    if [ -n "$_ev" ]; then
      echo "$_ev"
    else
      echo "(device.log 中没有该项证据)"
    fi
    echo '```'
  done
  echo
  echo "### 设备日志关键行"
  echo
  echo '```'
  grep -E '^(\[BGV\]|BGV_)' "$OUT/device.log" 2>/dev/null | head -n 160 || true
  echo '```'
  echo
  echo "完整输出见 \`device.log\`。"
  echo
  echo "## 2. 后台 JVM 验证"
  echo
  echo "以下均在宿主后台运行，不读写设备、不冒充真机写入。"
  echo
  if [ "$RUN_JVM" != 1 ]; then
    echo "- 本次使用 \`--skip-jvm\`，未运行 JVM 用例。"
  else
    echo "| 用例 | 结果 | 退出码 | 覆盖 |"
    echo "|---|---|---|---|"
    if [ "$JVM_CAP_RC" -eq 0 ]; then _s=PASS; else _s=FAIL; fi
    echo "| test/capability/run.sh | $_s | $JVM_CAP_RC | CapabilityPack/AppliedPack/CapabilityExecutor（非法调度失败自动回滚、权限条缺失阻断） |"
    if [ "$JVM_CONV_RC" -eq 0 ]; then _s=PASS; else _s=FAIL; fi
    echo "| test/convert/run.sh | $_s | $JVM_CONV_RC | YAML 子集解析、模块 ZIP → 能力包转换 |"
    if [ "$JVM_SELF_RC" -eq 0 ]; then _s=PASS; else _s=FAIL; fi
    echo "| test/selfheal/run.sh | $_s | $JVM_SELF_RC | 安全自愈计划（可选） |"
    echo
    echo "### JVM 输出末尾"
    echo
    echo '```'
    for _name in capability convert selfheal; do
      echo "== $_name (exit=$(jvm_rc "$_name")) =="
      if [ -f "$OUT/.jvm-$_name.log" ]; then
        tail -n 4 "$OUT/.jvm-$_name.log" 2>/dev/null || true
      else
        echo "(no log)"
      fi
    done
    echo '```'
    echo
    echo "完整输出见 \`jvm.log\`。"
  fi
  echo
  echo "## 3. 全局基线对比（运行前后）"
  echo
  echo "采集命令（root）：设备脚本 \`--baseline\`；对比文件：\`device-snapshot-diff.txt\`。"
  echo
  echo "| 项目 | 运行前 | 运行后 |"
  echo "|---|---|---|"
  echo "| hosts sha256 | \`$(snap_val "$OUT/.before.txt" hosts_sha)\` | \`$(snap_val "$OUT/.after.txt" hosts_sha)\` |"
  echo "| hosts mode | \`$(snap_val "$OUT/.before.txt" hosts_mode)\` | \`$(snap_val "$OUT/.after.txt" hosts_mode)\` |"
  echo "| hosts context | \`$(snap_val "$OUT/.before.txt" hosts_ctx)\` | \`$(snap_val "$OUT/.after.txt" hosts_ctx)\` |"
  echo "| 全局 /system/etc/hosts 挂载行数 | \`$(snap_val "$OUT/.before.txt" hosts_mount_lines)\` | \`$(snap_val "$OUT/.after.txt" hosts_mount_lines)\` |"
  echo "| 全局测试挂载行数（bgv-） | \`$(snap_val "$OUT/.before.txt" test_mount_lines)\` | \`$(snap_val "$OUT/.after.txt" test_mount_lines)\` |"
  echo "| /data/adb/capability | \`$(snap_val "$OUT/.before.txt" capability)\` | \`$(snap_val "$OUT/.after.txt" capability)\` |"
  echo "| App 权限块 sha256 | \`$(snap_val "$OUT/.before.txt" package_perms)\` | \`$(snap_val "$OUT/.after.txt" package_perms)\` |"
  echo "| 基线采集 adb rc | $BASE_BEFORE_RC | $BASE_AFTER_RC |"
  echo
  if [ "$SNAPSHOT_OK" = 1 ]; then
    echo "基线对比结果：**PASS**（前后完全一致）。"
  else
    echo "基线对比结果：**FAIL**（前后不一致/采集失败）。diff："
    echo
    echo '```'
    diff -u "$OUT/.before.txt" "$OUT/.after.txt" 2>&1 || true
    echo '```'
  fi
  echo
  echo "## 4. 需后续真机守护验证 / 暂缓项"
  echo
  echo "- 第三方包真实 \`pm grant\`/\`pm revoke\`：**暂缓**。本次未执行任何真实授权，仅保留能力测试中的纯 JVM 逻辑验证。"
  echo "- bootloop、早期开机（early boot）阶段：**需后续真机守护验证**。本次不重启设备、不修改开机流程。"
  echo "- App 自身权限/偏好变更、前台 UI 交互、目标 App 在后台挂载期间的界面表现：**未验证**。本次只读权限快照、不启动界面。"
  echo "- 重启后挂载残留、其它进程/zygote 是否观测到临时 bind：**需后续真机守护验证**。"
  echo "- 真实权限/标签拒绝分支：本次用“bind 到不存在目标”验证失败分支；标签校验失败分支仅在设备支持时尝试（部分 toybox \`chcon\` 会接受任意上下文，此时记录 not_exercised）。真实 AppOps/权限拒绝未验证。"
  echo "- 若设备没有 busybox（toybox mount 不支持 \`--make-rprivate\`），设备脚本会拒绝挂载并 FAIL；本次日志中的 \`MOUNT_PRIVATE\` 行可确认实际路径。"
  echo
  echo "## 5. 主线与 build.sh 集成建议"
  echo
  echo "- 纯静态自检：\`sh test/background/run.sh\`（已新增，不依赖设备）；建议加入 build.sh 的测试链（例如放在 \`test/isolation/run.sh\` 之后），仅为 sh 静态检查，不增加明显耗时。本次按要求未修改 build.sh。"
  echo "- 设备 runner：\`sh tools/background_verify.sh\` 仅用于连接真机后的隔离验证，不应加入构建流程；结果报告写入 \`reports/background-verify/\`。"
  echo "- 注入 WARN 语义自检：\`sh tools/background_verify.sh --inject-restore-fail\`（预期整体 WARN、runner exit=2，清理项仍 PASS）。"
  echo "- 设备脚本依赖：root、\`unshare\`、\`timeout\`、\`chcon\`、\`sha256sum\`、\`stat\`、\`readlink\`、\`mount\`/\`umount\`，以及用于把挂载传播设为 private 的 busybox（否则安全拒绝挂载）。"
} > "$OUT/summary.md"

# 报告已生成，删除 runner 内部临时文件，目录只保留四个交付文件。
rm -f "$OUT"/.before.txt "$OUT"/.after.txt "$OUT"/.device.raw "$OUT"/.device.rc \
  "$OUT"/.push.log "$OUT"/.device-state.log "$OUT"/.jvm-*.log "$OUT"/.jvm-*.rc \
  "$OUT"/.baseline-*.raw 2>/dev/null || true

echo "background-verify: $OVERALL (exit=$EXIT_CODE)"
echo "report: $OUT/summary.md"
echo "device.log: $OUT/device.log"
echo "device-snapshot-diff.txt: $OUT/device-snapshot-diff.txt"
echo "jvm.log: $OUT/jvm.log"
exit "$EXIT_CODE"
