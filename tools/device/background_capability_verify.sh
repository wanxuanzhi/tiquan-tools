#!/system/bin/sh
# 后台受控、隔离化回滚验证（设备端，必须 root）。
#
# 用法（由宿主 tools/background_verify.sh 自动调用，也可手工执行）：
#   adb push tools/device/background_capability_verify.sh /data/local/tmp/bgv-device.sh
#   adb shell su -c 'sh /data/local/tmp/bgv-device.sh'
#   adb shell su -c 'sh /data/local/tmp/bgv-device.sh --inject-restore-fail'
#   adb shell su -c 'sh /data/local/tmp/bgv-device.sh --baseline com.dsh.perf.root'
#
# 行为：
#   * 外层进程在 /data/local/tmp 建私有临时目录，并用 `unshare -m` 启动内层；
#   * 内层把挂载传播设为 private（需要 busybox mount --make-rprivate；
#     找不到 busybox 时不会冒险挂载，直接 FAIL），再在私有 mount namespace 内
#     做 bind 测试；全局 mount namespace 不受影响；
#   * 内层带 180s 看门狗（后台 sleep 后 TERM 主进程），INT/TERM/EXIT 均清理；
#   * 退出前还原临时源文件标签、卸载测试 bind、删除临时目录；
#   * 不启动/操作任何前台 UI，不执行 pm grant/revoke/install，不修改
#     /data/adb/capability、不改 App 权限与偏好、不重启。
#
# 输出约定（供宿主 runner 解析）：
#   BGV_RESULT <item> <PASS|WARN|FAIL>
#   BGV_SNAPSHOT <item> <phase> key=value ...
#   BGV_BASE <key> <value>            （仅 --baseline）
#   BGV_SUMMARY pass=N warn=N fail=N  （仅内层）
# 退出码：0 全部 PASS 或仅 WARN；1 存在 FAIL/执行受限；2 参数错误；3 非 root。

MODE=run
INJECT=0
BGV_PKG=com.dsh.perf.root
TMP=""
WATCHDOG_SECS=${BGV_WATCHDOG_SECS:-180}
OUTER_TIMEOUT=${BGV_OUTER_TIMEOUT:-210}

case "${1:-}" in
  --inner)
    MODE=inner
    TMP="${2:-}"
    [ "${3:-}" = "--inject-restore-fail" ] && INJECT=1
    ;;
  --baseline)
    MODE=baseline
    BGV_PKG="${2:-$BGV_PKG}"
    ;;
  --inject-restore-fail)
    INJECT=1
    ;;
  --help|-h)
    sed -n '2,30p' "$0" 2>/dev/null
    exit 0
    ;;
  "")
    ;;
  --inner-*|--outer-*)
    echo "[BGV] internal option only" >&2
    exit 2
    ;;
  *)
    echo "[BGV] unknown argument: $1" >&2
    exit 2
    ;;
esac

# 所有外部命令都经 timeout 包裹，防止单点卡死。
tmo() {
  _tmo_secs="$1"
  shift
  timeout "$_tmo_secs" "$@"
}

sha_of() { tmo 10 sha256sum "$1" 2>/dev/null | awk '{print $1}'; }
mode_of() { tmo 10 stat -c '%a' "$1" 2>/dev/null; }
ctx_of() { tmo 10 stat -c '%C' "$1" 2>/dev/null; }
ug_of() { tmo 10 stat -c '%u:%g' "$1" 2>/dev/null; }
lsz_of() { tmo 10 ls -lZ "$1" 2>/dev/null | head -n 1; }
cat_of() { tmo 10 cat "$1" 2>/dev/null; }

contains() {
  case "$1" in
    *"$2"*) return 0 ;;
    *) return 1 ;;
  esac
}

MOUNTED=0
SRC_PATH=""
SRC_ORIG_CTX=""
SRC_ORIG_MODE=""
SRC_ORIG_SHA=""
BASE_SHA=""
BASE_MODE=""
BASE_CTX=""
TMP_MARK=""
CLEANUP_DONE=0
CLEANUP_RESTORE_OK=na
CLEANUP_TMP_OK=na
CLEANUP_MOUNT_OK=na
WATCHDOG_PID=""
MAIN_PID=""
PASS_N=0
WARN_N=0
FAIL_N=0
ITEM_NAME=""
ITEM_START=0

usage_note() {
  echo "[BGV] mode=$MODE"
}

# ---------------------------------------------------------------------------
# 只看不写的全局基线（宿主 runner 也用它做运行前后对比）
# ---------------------------------------------------------------------------
baseline_mode() {
  echo "BGV_BASE hosts_sha $(sha_of /system/etc/hosts)"
  echo "BGV_BASE hosts_mode $(mode_of /system/etc/hosts)"
  echo "BGV_BASE hosts_ctx $(ctx_of /system/etc/hosts)"
  _hosts_lines=$(tmo 5 sh -c "grep -c ' /system/etc/hosts ' /proc/1/mountinfo 2>/dev/null" || true)
  [ -n "$_hosts_lines" ] || _hosts_lines=0
  echo "BGV_BASE hosts_mount_lines $_hosts_lines"
  _test_lines=$(tmo 5 sh -c "grep -c 'bgv-' /proc/1/mountinfo 2>/dev/null" || true)
  [ -n "$_test_lines" ] || _test_lines=0
  echo "BGV_BASE test_mount_lines $_test_lines"

  _cap=absent
  if [ -e /data/adb/capability ]; then
    _cap=$(tmo 5 stat -c 'present:%a:%u:%g:%C' /data/adb/capability 2>/dev/null)
    [ -n "$_cap" ] || _cap=present_unreadable
  fi
  echo "BGV_BASE capability $_cap"

  if tmo 25 sh -c "pm list packages '$BGV_PKG' 2>/dev/null | grep -q 'package:$BGV_PKG'"; then
    _perms=$(tmo 30 sh -c "dumpsys package '$BGV_PKG' 2>/dev/null | sed -n '/requested permissions:/,/Queries:/p' | sha256sum" | awk '{print $1}')
    [ -n "$_perms" ] || _perms=hash_failed
    echo "BGV_BASE package_perms $_perms"
  else
    echo "BGV_BASE package_perms absent"
  fi
}

# ---------------------------------------------------------------------------
# 内层：命名空间内测试
# ---------------------------------------------------------------------------
item_start() {
  ITEM_NAME="$1"
  ITEM_START=$(date +%s)
  echo "[BGV] ITEM START $ITEM_NAME ts=$ITEM_START"
}

item_end() {
  _res="$1"
  _now=$(date +%s)
  _dur=$((_now - ITEM_START))
  case "$_res" in
    PASS) PASS_N=$((PASS_N + 1)) ;;
    WARN) WARN_N=$((WARN_N + 1)) ;;
    *) FAIL_N=$((FAIL_N + 1)) ;;
  esac
  echo "[BGV] ITEM END $ITEM_NAME result=$_res duration=${_dur}s"
  echo "BGV_RESULT $ITEM_NAME $_res"
}

start_watchdog() {
  MAIN_PID=$$
  (
    # 子 shell 内再放一个 sleep，收到 TERM 时先杀 sleep 再退出，避免残留。
    sleep "$WATCHDOG_SECS" &
    _wd_sleep=$!
    trap 'kill "$_wd_sleep" 2>/dev/null; exit 0' TERM INT
    wait "$_wd_sleep"
    echo "[BGV] WATCHDOG timeout after ${WATCHDOG_SECS}s, terminating test" >&2
    kill -TERM "$MAIN_PID" 2>/dev/null
  ) >/dev/null &
  WATCHDOG_PID=$!
}

stop_watchdog() {
  if [ -n "$WATCHDOG_PID" ]; then
    kill -TERM "$WATCHDOG_PID" 2>/dev/null
    WATCHDOG_PID=""
  fi
}

on_signal() {
  echo "[BGV] SIGNAL caught, exiting for cleanup" >&2
  exit 124
}

on_exit() {
  _rc=$?
  trap - EXIT
  cleanup_resources
  exit "$_rc"
}

# 测试 bind 是否仍在当前 namespace 中（mountinfo 行里带临时目录名）。
hosts_mountinfo_has_test() {
  [ -n "$TMP_MARK" ] || return 1
  tmo 5 sh -c "grep -F ' /system/etc/hosts ' /proc/self/mountinfo 2>/dev/null | grep -F '$TMP_MARK' >/dev/null 2>&1"
}

# 幂等回滚：只有确实存在我们的测试 bind（或本脚本记录 MOUNTED=1）时才 umount，
# 绝不盲卸 /system/etc/hosts 上原有的系统挂载。
rollback_hosts_mount() {
  _tag="$1"
  if hosts_mountinfo_has_test; then
    echo "[BGV] ROLLBACK $_tag umount /system/etc/hosts"
    tmo 15 umount /system/etc/hosts
    _rr=$?
    if [ "$_rr" -eq 0 ]; then
      MOUNTED=0
    else
      echo "[BGV] ROLLBACK $_tag umount_rc=$_rr" >&2
    fi
    return "$_rr"
  fi
  if [ "$MOUNTED" = 1 ]; then
    echo "[BGV] ROLLBACK $_tag mountinfo marker missing, umount tracked bind once"
    tmo 15 umount /system/etc/hosts
    _rr=$?
    [ "$_rr" -eq 0 ] && MOUNTED=0
    return "$_rr"
  fi
  echo "[BGV] ROLLBACK $_tag no test bind present, nothing to umount (idempotent)"
  return 0
}

cleanup_resources() {
  [ "$CLEANUP_DONE" = 1 ] && return 0
  CLEANUP_DONE=1
  stop_watchdog

  if [ "$MOUNTED" = 1 ] || hosts_mountinfo_has_test; then
    echo "[BGV] CLEANUP rollback active test bind"
    rollback_hosts_mount cleanup
  fi
  if hosts_mountinfo_has_test; then
    CLEANUP_MOUNT_OK=no
  else
    CLEANUP_MOUNT_OK=yes
  fi

  if [ -n "$SRC_PATH" ] && [ -f "$SRC_PATH" ] && [ -n "$SRC_ORIG_CTX" ]; then
    _cur=$(ctx_of "$SRC_PATH")
    if [ "$_cur" = "$SRC_ORIG_CTX" ]; then
      CLEANUP_RESTORE_OK=yes
      echo "[BGV] CLEANUP source_label restored=yes already ctx=$_cur"
    else
      tmo 10 chcon "$SRC_ORIG_CTX" "$SRC_PATH" 2>/dev/null
      _rc=$?
      _cur2=$(ctx_of "$SRC_PATH")
      if [ "$_rc" -eq 0 ] && [ "$_cur2" = "$SRC_ORIG_CTX" ]; then
        CLEANUP_RESTORE_OK=yes
        echo "[BGV] CLEANUP source_label restored=yes via chcon was=$_cur"
      else
        CLEANUP_RESTORE_OK=no
        echo "[BGV] CLEANUP source_label restored=no rc=$_rc ctx=$_cur2 expected=$SRC_ORIG_CTX" >&2
      fi
    fi
  fi

  if [ -n "$TMP" ] && [ -d "$TMP" ]; then
    tmo 20 rm -rf "$TMP" 2>/dev/null
    if [ -d "$TMP" ]; then
      CLEANUP_TMP_OK=no
    else
      CLEANUP_TMP_OK=yes
    fi
    echo "[BGV] CLEANUP tmp_removed=$CLEANUP_TMP_OK path=$TMP"
  fi
}

make_mount_private() {
  _bb=""
  for _cand in "${BGV_BUSYBOX:-}" /data/adb/ksu/bin/busybox /data/adb/magisk/busybox /system/bin/busybox; do
    [ -n "$_cand" ] || continue
    if [ -x "$_cand" ]; then
      _bb="$_cand"
      break
    fi
  done
  if [ -z "$_bb" ]; then
    _bb=$(command -v busybox 2>/dev/null)
  fi

  if [ -n "$_bb" ]; then
    echo "[BGV] MOUNT_PRIVATE using busybox=$_bb"
    tmo 10 "$_bb" mount --make-rprivate / 2>&1
    echo "[BGV] MOUNT_PRIVATE busybox_rc=$?"
  else
    # toybox mount 不支持 --make-rprivate；不可用时绝不能继续挂载，避免传播到全局。
    echo "[BGV] MOUNT_PRIVATE busybox not found; trying toybox mount --make-rprivate" >&2
    tmo 10 mount --make-rprivate / 2>&1
    echo "[BGV] MOUNT_PRIVATE toybox_rc=$?"
  fi

  _rootline=$(tmo 5 sh -c "grep -F ' / / ' /proc/self/mountinfo 2>/dev/null | head -n 1")
  case "$_rootline" in
    ""|*shared:*)
      echo "[BGV] MOUNT_PRIVATE private=no root_mountinfo=$_rootline" >&2
      return 1
      ;;
    *)
      echo "[BGV] MOUNT_PRIVATE private=yes root_mountinfo=$_rootline"
      return 0
      ;;
  esac
}

test1_hosts_roundtrip() {
  item_start test1_hosts_roundtrip
  _ok=1

  _b_sha=$(sha_of /system/etc/hosts)
  _b_mode=$(mode_of /system/etc/hosts)
  _b_ctx=$(ctx_of /system/etc/hosts)
  _b_ug=$(ug_of /system/etc/hosts)
  _b_ls=$(lsz_of /system/etc/hosts)
  echo "BGV_SNAPSHOT test1 before sha=$_b_sha mode=$_b_mode ctx=$_b_ctx uidgid=$_b_ug lsZ=[$_b_ls]"

  if [ -z "$_b_sha" ] || [ "$_b_sha" != "$BASE_SHA" ] || [ "$_b_mode" != "$BASE_MODE" ] || [ "$_b_ctx" != "$BASE_CTX" ]; then
    echo "[BGV] T1 baseline mismatch at start" >&2
    _ok=0
  fi

  _merged="$TMP/hosts.t1"
  tmo 10 cp /system/etc/hosts "$_merged"
  _rc=$?
  if [ "$_rc" -ne 0 ]; then
    echo "[BGV] T1 cp hosts failed rc=$_rc" >&2
    _ok=0
  fi
  tmo 5 chmod 644 "$_merged" || _ok=0
  tmo 5 chown 0:0 "$_merged" || _ok=0
  printf '127.0.0.1 bgv-%s.invalid # bgv-hosts-test-%s\n' "$NONCE" "$NONCE" >> "$_merged"
  tmo 10 chcon "$BASE_CTX" "$_merged" 2>/dev/null
  _rc=$?
  if [ "$_rc" -ne 0 ]; then
    echo "[BGV] T1 chcon merged hosts failed rc=$_rc" >&2
    _ok=0
  fi
  _exp_sha=$(sha_of "$_merged")
  echo "[BGV] T1 merged_hosts file=$_merged sha=$_exp_sha mode=$(mode_of "$_merged") ctx=$(ctx_of "$_merged")"

  tmo 15 mount --bind "$_merged" /system/etc/hosts
  _mrc=$?
  if [ "$_mrc" -eq 0 ]; then
    MOUNTED=1
  else
    echo "[BGV] T1 mount --bind failed rc=$_mrc" >&2
    _ok=0
  fi

  if [ "$_mrc" -eq 0 ]; then
    _a_sha=$(sha_of /system/etc/hosts)
    _a_mode=$(mode_of /system/etc/hosts)
    _a_ctx=$(ctx_of /system/etc/hosts)
    _a_ug=$(ug_of /system/etc/hosts)
    _a_ls=$(lsz_of /system/etc/hosts)
    _content=$(cat_of /system/etc/hosts)
    _marker=no
    contains "$_content" "bgv-hosts-test-$NONCE" && _marker=yes
    echo "BGV_SNAPSHOT test1 apply sha=$_a_sha mode=$_a_mode ctx=$_a_ctx uidgid=$_a_ug marker=$_marker lsZ=[$_a_ls]"
    echo "[BGV] T1 cat /system/etc/hosts (apply):"
    echo "$_content"
    if [ "$_a_sha" != "$_exp_sha" ] || [ "$_a_mode" != "644" ] || [ "$_a_ug" != "0:0" ] || [ "$_a_ctx" != "$BASE_CTX" ] || [ "$_marker" != yes ]; then
      echo "[BGV] T1 apply verification failed" >&2
      _ok=0
    fi
  fi

  rollback_hosts_mount test1
  _rc=$?
  if [ "$_rc" -ne 0 ]; then
    _ok=0
  fi

  _r_sha=$(sha_of /system/etc/hosts)
  _r_mode=$(mode_of /system/etc/hosts)
  _r_ctx=$(ctx_of /system/etc/hosts)
  _r_ug=$(ug_of /system/etc/hosts)
  _r_ls=$(lsz_of /system/etc/hosts)
  echo "BGV_SNAPSHOT test1 after_rollback sha=$_r_sha mode=$_r_mode ctx=$_r_ctx uidgid=$_r_ug lsZ=[$_r_ls]"
  if [ "$_r_sha" != "$BASE_SHA" ] || [ "$_r_mode" != "$BASE_MODE" ] || [ "$_r_ctx" != "$BASE_CTX" ] || [ "$_r_ug" != "0:0" ]; then
    echo "[BGV] T1 rollback baseline mismatch" >&2
    _ok=0
  fi
  if hosts_mountinfo_has_test; then
    echo "[BGV] T1 test bind still present after rollback" >&2
    _ok=0
  fi

  if [ "$_ok" = 1 ]; then item_end PASS; else item_end FAIL; fi
}

test2_mount_bind_label_restore() {
  item_start test2_mount_bind_label_restore
  _ok=1
  _res=PASS

  SRC_PATH="$TMP/mount_bind_src"
  printf '127.0.0.1 bgv-bind-%s.invalid # bgv-bind-test-%s\n' "$NONCE" "$NONCE" > "$SRC_PATH"
  tmo 5 chmod 644 "$SRC_PATH" || _ok=0
  tmo 5 chown 0:0 "$SRC_PATH" || _ok=0
  SRC_ORIG_CTX=$(ctx_of "$SRC_PATH")
  SRC_ORIG_MODE=$(mode_of "$SRC_PATH")
  SRC_ORIG_SHA=$(sha_of "$SRC_PATH")
  _orig_ls=$(lsz_of "$SRC_PATH")
  echo "BGV_SNAPSHOT test2 source_before sha=$SRC_ORIG_SHA mode=$SRC_ORIG_MODE ctx=$SRC_ORIG_CTX lsZ=[$_orig_ls]"
  if [ -z "$SRC_ORIG_CTX" ] || [ -z "$SRC_ORIG_SHA" ]; then
    echo "[BGV] T2 cannot record source baseline" >&2
    _ok=0
  fi

  tmo 10 chcon "$BASE_CTX" "$SRC_PATH" 2>/dev/null
  _rc=$?
  _ch_ctx=$(ctx_of "$SRC_PATH")
  if [ "$_rc" -ne 0 ] || [ "$_ch_ctx" != "$BASE_CTX" ]; then
    echo "[BGV] T2 chcon source to target ctx failed rc=$_rc ctx=$_ch_ctx" >&2
    _ok=0
  fi
  echo "[BGV] T2 source relabeled ctx=$_ch_ctx (target=$BASE_CTX)"

  tmo 15 mount --bind "$SRC_PATH" /system/etc/hosts
  _mrc=$?
  if [ "$_mrc" -eq 0 ]; then
    MOUNTED=1
  else
    echo "[BGV] T2 mount --bind failed rc=$_mrc" >&2
    _ok=0
  fi

  if [ "$_mrc" -eq 0 ]; then
    _a_sha=$(sha_of /system/etc/hosts)
    _a_mode=$(mode_of /system/etc/hosts)
    _a_ctx=$(ctx_of /system/etc/hosts)
    _a_ug=$(ug_of /system/etc/hosts)
    _a_ls=$(lsz_of /system/etc/hosts)
    _content=$(cat_of /system/etc/hosts)
    _marker=no
    contains "$_content" "bgv-bind-test-$NONCE" && _marker=yes
    echo "BGV_SNAPSHOT test2 apply sha=$_a_sha mode=$_a_mode ctx=$_a_ctx uidgid=$_a_ug marker=$_marker lsZ=[$_a_ls]"
    echo "[BGV] T2 cat /system/etc/hosts (apply):"
    echo "$_content"
    if [ "$_a_sha" != "$SRC_ORIG_SHA" ] || [ "$_a_mode" != "$SRC_ORIG_MODE" ] || [ "$_a_ug" != "0:0" ] || [ "$_a_ctx" != "$BASE_CTX" ] || [ "$_marker" != yes ]; then
      echo "[BGV] T2 apply verification failed" >&2
      _ok=0
    fi
  fi

  rollback_hosts_mount test2
  _rc=$?
  if [ "$_rc" -ne 0 ]; then
    _ok=0
  fi

  _r_sha=$(sha_of /system/etc/hosts)
  _r_mode=$(mode_of /system/etc/hosts)
  _r_ctx=$(ctx_of /system/etc/hosts)
  echo "BGV_SNAPSHOT test2 hosts_after_rollback sha=$_r_sha mode=$_r_mode ctx=$_r_ctx"
  if [ "$_r_sha" != "$BASE_SHA" ] || [ "$_r_mode" != "$BASE_MODE" ] || [ "$_r_ctx" != "$BASE_CTX" ]; then
    echo "[BGV] T2 hosts baseline mismatch after rollback" >&2
    _ok=0
  fi

  if [ "$INJECT" = 1 ] && [ "$_ok" = 1 ]; then
    # 有意跳过标签恢复，验证 WARN 语义；清理阶段必须补救并如实记录。
    _cur=$(ctx_of "$SRC_PATH")
    if [ "$_cur" != "$SRC_ORIG_CTX" ]; then
      echo "BGV_SNAPSHOT test2 restore_injected_fail restored=no actual_ctx=$_cur expected_ctx=$SRC_ORIG_CTX"
      echo "[BGV] T2 inject: source label left at $_cur (expected $SRC_ORIG_CTX); cleanup must restore, result=WARN" >&2
      _res=WARN
    else
      echo "[BGV] T2 inject requested but source ctx already equals original; failure branch not exercised" >&2
      _res=WARN
    fi
  else
    tmo 10 chcon "$SRC_ORIG_CTX" "$SRC_PATH" 2>/dev/null
    _rc=$?
    _cur=$(ctx_of "$SRC_PATH")
    _cur_mode=$(mode_of "$SRC_PATH")
    _cur_sha=$(sha_of "$SRC_PATH")
    echo "BGV_SNAPSHOT test2 restore restored_rc=$_rc restored_ctx=$_cur expected_ctx=$SRC_ORIG_CTX mode=$_cur_mode sha=$_cur_sha"
    if [ "$_rc" -ne 0 ] || [ "$_cur" != "$SRC_ORIG_CTX" ] || [ "$_cur_mode" != "$SRC_ORIG_MODE" ] || [ "$_cur_sha" != "$SRC_ORIG_SHA" ]; then
      echo "[BGV] T2 source label/mode/sha restore failed" >&2
      _res=FAIL
    fi
  fi

  if [ "$_ok" != 1 ]; then
    _res=FAIL
  fi
  item_end "$_res"
}

test3_idempotent_failure_branch() {
  item_start test3_idempotent_failure_branch
  _ok=1

  _t3="$TMP/t3_src"
  printf '127.0.0.1 bgv-t3-%s.invalid # bgv-t3-test-%s\n' "$NONCE" "$NONCE" > "$_t3"
  tmo 5 chmod 644 "$_t3" || _ok=0
  tmo 5 chown 0:0 "$_t3" || _ok=0
  _t3_ctx=$(ctx_of "$_t3")

  # 标签失败分支仅作观察：部分设备/toybox 的 chcon 会接受任意上下文字符串，
  # 这时不能把“chcon 失败”当作可靠断言，恢复原标签后记录 not_exercised。
  tmo 10 chcon 'u:object_r:bgv_invalid_test_label:s0' "$_t3" 2>/dev/null
  _bad_rc=$?
  _bad_ctx=$(ctx_of "$_t3")
  if [ "$_bad_rc" -ne 0 ] && [ "$_bad_ctx" = "$_t3_ctx" ]; then
    echo "[BGV] T3 label_failure_branch=exercised rc=$_bad_rc ctx_unchanged=$_bad_ctx"
  else
    echo "[BGV] T3 label_failure_branch=not_exercised rc=$_bad_rc ctx=$_bad_ctx (chcon accepted invalid context, restoring)"
    tmo 10 chcon "$_t3_ctx" "$_t3" 2>/dev/null
  fi

  # 真正的失败分支：向不存在的目标 bind，必须失败且不改变基线。
  tmo 15 mount --bind "$_t3" /system/etc/bgv-no-such-target 2>/dev/null
  _fail_rc=$?
  if [ "$_fail_rc" -ne 0 ]; then
    echo "[BGV] T3 mount_to_missing_target rejected rc=$_fail_rc (good)"
  else
    echo "[BGV] T3 mount_to_missing_target unexpectedly succeeded" >&2
    tmo 15 umount /system/etc/bgv-no-such-target 2>/dev/null
    _ok=0
  fi

  # 再绑一次，然后连续 rollback 两次，验证第二次幂等且基线不被误改。
  tmo 10 chcon "$BASE_CTX" "$_t3" 2>/dev/null
  tmo 15 mount --bind "$_t3" /system/etc/hosts
  _mrc=$?
  if [ "$_mrc" -eq 0 ]; then
    MOUNTED=1
    _content=$(cat_of /system/etc/hosts)
    _marker=no
    contains "$_content" "bgv-t3-test-$NONCE" && _marker=yes
    echo "BGV_SNAPSHOT test3 apply marker=$_marker sha=$(sha_of /system/etc/hosts) mode=$(mode_of /system/etc/hosts) ctx=$(ctx_of /system/etc/hosts)"
    if [ "$_marker" != yes ]; then
      _ok=0
    fi
  else
    echo "[BGV] T3 mount --bind failed rc=$_mrc" >&2
    _ok=0
  fi

  rollback_hosts_mount t3-first
  _rc1=$?
  _present1=no
  hosts_mountinfo_has_test && _present1=yes
  rollback_hosts_mount t3-second
  _rc2=$?
  _present2=no
  hosts_mountinfo_has_test && _present2=yes
  echo "[BGV] T3 rollback_first_rc=$_rc1 test_mount_after_first=$_present1 rollback_second_rc=$_rc2 test_mount_after_second=$_present2"
  if [ "$_rc1" -ne 0 ] || [ "$_rc2" -ne 0 ] || [ "$_present1" = yes ] || [ "$_present2" = yes ]; then
    _ok=0
  fi

  _f_sha=$(sha_of /system/etc/hosts)
  _f_mode=$(mode_of /system/etc/hosts)
  _f_ctx=$(ctx_of /system/etc/hosts)
  echo "BGV_SNAPSHOT test3 after_rollback sha=$_f_sha mode=$_f_mode ctx=$_f_ctx"
  if [ "$_f_sha" != "$BASE_SHA" ] || [ "$_f_mode" != "$BASE_MODE" ] || [ "$_f_ctx" != "$BASE_CTX" ]; then
    echo "[BGV] T3 baseline altered after repeated rollback" >&2
    _ok=0
  fi

  # 临时源文件删除前恢复原标签，保持“只改临时文件”的语义。
  tmo 10 chcon "$_t3_ctx" "$_t3" 2>/dev/null

  if [ "$_ok" = 1 ]; then item_end PASS; else item_end FAIL; fi
}

inner_main() {
  if [ -z "$TMP" ] || [ ! -d "$TMP" ]; then
    echo "[BGV] inner: invalid temp dir '$TMP'" >&2
    exit 2
  fi
  TMP_MARK=${TMP##*/}
  trap 'on_exit' EXIT
  trap 'on_signal INT' INT
  trap 'on_signal TERM' TERM
  start_watchdog

  NONCE="$(date +%s)-$$"
  echo "[BGV] INNER start pid=$$ tmp=$TMP watchdog=${WATCHDOG_SECS}s"
  echo "[BGV] NS inner_mnt=$(tmo 5 readlink /proc/self/ns/mnt 2>/dev/null)"
  echo "[BGV] INNER self_context=$(tmo 5 cat /proc/self/attr/current 2>/dev/null)"

  BASE_SHA=$(sha_of /system/etc/hosts)
  BASE_MODE=$(mode_of /system/etc/hosts)
  BASE_CTX=$(ctx_of /system/etc/hosts)
  echo "BGV_SNAPSHOT hosts global_baseline sha=$BASE_SHA mode=$BASE_MODE ctx=$BASE_CTX"

  _priv=1
  make_mount_private || _priv=0

  if [ "$_priv" = 1 ]; then
    test1_hosts_roundtrip
    test2_mount_bind_label_restore
    test3_idempotent_failure_branch
  else
    echo "[BGV] private mount propagation unavailable; refusing to bind-mount" >&2
    item_start test1_hosts_roundtrip
    item_end FAIL
    item_start test2_mount_bind_label_restore
    item_end FAIL
    item_start test3_idempotent_failure_branch
    item_end FAIL
  fi

  # 正常结束时先做清理，再汇总，确保清理失败会体现在结果里。
  cleanup_resources

  item_start cleanup_resource_restore
  if [ "$CLEANUP_RESTORE_OK" = no ] || [ "$CLEANUP_TMP_OK" = no ] || [ "$CLEANUP_MOUNT_OK" = no ]; then
    echo "[BGV] CLEANUP verdict mount=$CLEANUP_MOUNT_OK label=$CLEANUP_RESTORE_OK tmp=$CLEANUP_TMP_OK"
    item_end FAIL
  else
    echo "[BGV] CLEANUP verdict mount=$CLEANUP_MOUNT_OK label=$CLEANUP_RESTORE_OK tmp=$CLEANUP_TMP_OK"
    item_end PASS
  fi

  echo "[BGV] SUMMARY pass=$PASS_N warn=$WARN_N fail=$FAIL_N"
  echo "BGV_SUMMARY pass=$PASS_N warn=$WARN_N fail=$FAIL_N"
  if [ "$FAIL_N" -gt 0 ]; then
    exit 1
  fi
  exit 0
}

# ---------------------------------------------------------------------------
# 外层：全局只读基线、unshare 隔离运行、全局完整性检查
# ---------------------------------------------------------------------------
cap_state() {
  if [ -e /data/adb/capability ]; then
    tmo 5 stat -c 'present:%a:%u:%g:%C' /data/adb/capability 2>/dev/null
  else
    echo absent
  fi
}

global_mount_lines() {
  tmo 5 sh -c "grep -c ' /system/etc/hosts ' /proc/1/mountinfo 2>/dev/null" || true
}

outer_cleanup() {
  _rc=$?
  trap - EXIT
  if [ -n "$TMP" ] && [ -d "$TMP" ]; then
    tmo 20 rm -rf "$TMP" 2>/dev/null
    if [ -d "$TMP" ]; then
      echo "[BGV] CLEANUP outer_tmp_removed=no path=$TMP" >&2
    else
      echo "[BGV] CLEANUP outer_tmp_removed=yes path=$TMP"
    fi
  fi
  stop_watchdog
  exit "$_rc"
}

outer_main() {
  for _tool in unshare timeout chcon sha256sum stat readlink mount umount cp chmod chown grep awk; do
    if ! command -v "$_tool" >/dev/null 2>&1; then
      echo "[BGV] missing required tool: $_tool" >&2
      exit 1
    fi
  done

  TMP="/data/local/tmp/bgv-$(date +%s)-$$"
  tmo 10 mkdir -p "$TMP" || { echo "[BGV] cannot create temp dir $TMP" >&2; exit 1; }
  TMP_MARK=${TMP##*/}
  trap 'outer_cleanup' EXIT
  trap 'exit 143' TERM
  trap 'exit 130' INT

  _cap_before=$(cap_state)
  _hosts_before_sha=$(sha_of /system/etc/hosts)
  _hosts_before_mode=$(mode_of /system/etc/hosts)
  _hosts_before_ctx=$(ctx_of /system/etc/hosts)
  _hosts_before_ug=$(ug_of /system/etc/hosts)
  _mounts_before=$(global_mount_lines)
  [ -n "$_mounts_before" ] || _mounts_before=0
  echo "[BGV] NS outer_mnt=$(tmo 5 readlink /proc/self/ns/mnt 2>/dev/null)"
  echo "BGV_SNAPSHOT global before hosts_sha=$_hosts_before_sha mode=$_hosts_before_mode ctx=$_hosts_before_ctx uidgid=$_hosts_before_ug hosts_mount_lines=$_mounts_before capability=$_cap_before"

  if [ "$INJECT" = 1 ]; then
    tmo "$OUTER_TIMEOUT" unshare -m sh "$0" --inner "$TMP" --inject-restore-fail
    INNER_RC=$?
  else
    tmo "$OUTER_TIMEOUT" unshare -m sh "$0" --inner "$TMP"
    INNER_RC=$?
  fi
  echo "[BGV] OUTER inner_exit=$INNER_RC"

  item_start global_integrity
  _ok=1
  _hosts_after_sha=$(sha_of /system/etc/hosts)
  _hosts_after_mode=$(mode_of /system/etc/hosts)
  _hosts_after_ctx=$(ctx_of /system/etc/hosts)
  _hosts_after_ug=$(ug_of /system/etc/hosts)
  _mounts_after=$(global_mount_lines)
  [ -n "$_mounts_after" ] || _mounts_after=0
  _cap_after=$(cap_state)
  _test_mounts=$(tmo 5 sh -c "grep -c '$TMP_MARK' /proc/1/mountinfo 2>/dev/null" || true)
  [ -n "$_test_mounts" ] || _test_mounts=0
  echo "BGV_SNAPSHOT global after hosts_sha=$_hosts_after_sha mode=$_hosts_after_mode ctx=$_hosts_after_ctx uidgid=$_hosts_after_ug hosts_mount_lines=$_mounts_after test_mount_lines=$_test_mounts capability=$_cap_after"

  if [ "$_hosts_after_sha" != "$_hosts_before_sha" ] || [ "$_hosts_after_mode" != "$_hosts_before_mode" ] || [ "$_hosts_after_ctx" != "$_hosts_before_ctx" ] || [ "$_hosts_after_ug" != "$_hosts_before_ug" ]; then
    echo "[BGV] GLOBAL hosts baseline changed" >&2
    _ok=0
  fi
  if [ "$_mounts_after" != "$_mounts_before" ] || [ "$_test_mounts" != 0 ]; then
    echo "[BGV] GLOBAL mountinfo shows leftover test mount (hosts_lines=$_mounts_after test_lines=$_test_mounts)" >&2
    _ok=0
  fi
  if [ "$_cap_after" != "$_cap_before" ]; then
    echo "[BGV] GLOBAL /data/adb/capability state changed" >&2
    _ok=0
  fi
  if [ "$_ok" = 1 ]; then
    item_end PASS
  else
    item_end FAIL
  fi

  echo "[BGV] OUTER done inner_exit=$INNER_RC global_integrity=$_ok"
  if [ "$INNER_RC" -eq 0 ] && [ "$_ok" = 1 ]; then
    exit 0
  fi
  exit 1
}

if [ "$MODE" = baseline ]; then
  baseline_mode
  exit 0
fi

if [ "$(id -u)" != 0 ]; then
  echo "[BGV] must run as root (id=$(id -u)); use: adb shell su -c 'sh /data/local/tmp/...sh'" >&2
  exit 3
fi

if [ "$MODE" = inner ]; then
  inner_main
  exit $?
fi

outer_main
exit $?
