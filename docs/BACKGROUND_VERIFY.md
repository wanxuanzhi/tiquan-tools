# 后台受控、隔离化回滚验证

这套工具用于在真机后台（不依赖前台 UI）验证“hosts / mount 绑定写入 + 回滚”以及 SELinux 标签恢复，并把纯 JVM 用例结果一并汇总。它**不是** App 功能路径，也不改动 App 源码、Manifest、权限或偏好。

## 文件

| 文件 | 作用 |
|---|---|
| `tools/device/background_capability_verify.sh` | 设备端（root）：在 `unshare -m` 私有 mount namespace 内执行测试，带 watchdog 与清理；`--baseline` 只读采集全局基线 |
| `tools/background_verify.sh` | 宿主端（Ubuntu + adb）：push/运行设备脚本、运行前后基线 diff、并发跑 JVM 用例、生成报告 |
| `test/background/run.sh` | 纯静态自检（不连设备）：检查脚本语法、必备安全结构、禁止项 |
| `reports/background-verify/<timestamp>/` | 每次运行的报告：`device.log`、`device-snapshot-diff.txt`、`jvm.log`、`summary.md` |

## 安全边界

- 设备端只在 `unshare -m` 创建的私有 mount namespace 内挂载；先把挂载传播设为 private（`mount --make-rprivate /`），退出后全局 mount namespace 不受影响。
- 临时文件只放在 `/data/local/tmp/bgv-*`，由 trap 清理；宿主的远程脚本也在退出时删除。
- 不启动/操作目标 App 界面，不执行 `pm grant/revoke/install/uninstall`，不改 App 权限/偏好，不改 `/data/adb/capability`，不重启设备。
- 设备端不 `set -e`，单项失败不会跳过清理；watchdog 到时会 TERM 主进程，由 EXIT trap 收尾。
- 若设备没有 busybox（toybox `mount` 不支持 `--make-rprivate`），脚本会拒绝执行挂载测试并记为 FAIL，而不是冒险让 bind 传播到全局。

## 用法

```sh
# 1) 静态自检（不需要设备）
sh test/background/run.sh

# 2) 完整验证：设备隔离测试 + 后台 JVM 用例 + 基线对比 + 报告
sh tools/background_verify.sh --serial 127.0.0.1:5555

# 3) 验证 WARN/标红语义：测试 2 故意跳过标签恢复，预期整体 WARN、exit=2，
#    清理阶段补做恢复并记录 cleanup_resource_restore=PASS
sh tools/background_verify.sh --inject-restore-fail

# 4) 只看设备、不跑 JVM
sh tools/background_verify.sh --skip-jvm

# 也可直接手工跑设备脚本
adb push tools/device/background_capability_verify.sh /data/local/tmp/bgv-dev.sh
adb shell su -c 'sh /data/local/tmp/bgv-dev.sh'
adb shell su -c 'sh /data/local/tmp/bgv-dev.sh --baseline com.dsh.perf.root'
```

`--device-timeout` / `--jvm-timeout` 可调（默认 300s）。runner 退出码：`0` 全部 PASS，`2` 无 FAIL 但存在 WARN，`1` 存在 FAIL/缺结果/基线变化/设备不可用，`3` 用法错误。

## 设备端测试项

1. **test1_hosts_roundtrip**：记录 `/system/etc/hosts` 基线 sha256/mode/uidgid/context；生成合并 hosts（含测试记录，root 0644，chcon 为目标 context），`mount --bind` 到 `/system/etc/hosts`，用 `cat`/`stat`/`ls -Z` 验证内容、sha256、mode、context；`umount` 后验证基线恢复。输出 before/apply/after-rollback 快照。
2. **test2_mount_bind_label_restore**：在临时目录准备源文件，保存其原 SELinux 标签/mode/sha256；chcon 到目标 context 后 bind，验证可读、内容、mode、context；`umount` 后 `chcon` 回原标签并验证。结果为 PASS（已恢复）或 WARN（注入/无法恢复，清理阶段再尝试并如实记录）。
3. **test3_idempotent_failure_branch**：向不存在的目标 bind，确认失败且不改基线；再 bind 后连续 rollback 两次，确认第二次幂等、不会误卸原有系统挂载。
4. **cleanup_resource_restore**：汇总清理阶段结果（bind 是否卸净、临时源文件标签是否恢复、临时目录是否删除）。
5. **global_integrity**：退出 namespace 后由外层校验全局 `/system/etc/hosts`、全局 `/proc/1/mountinfo`、`/data/adb/capability` 未变。

设备脚本兼容 mksh（`/system/bin/sh`）与 POSIX sh；所有外部命令经 `timeout` 包裹。

## 宿主 runner 的基线对比

运行前后各执行一次设备脚本 `--baseline`（root、只读），比较：

- `/system/etc/hosts` 的 sha256/mode/context；
- `/proc/1/mountinfo` 中 `/system/etc/hosts` 挂载行数与含 `bgv-` 的测试挂载行数；
- `/data/adb/capability` 是否存在/stat；
- `com.dsh.perf.root` 的 requested/install/runtime 权限块 sha256（`dumpsys package` 截取）。

任何一项变化、采集失败或设备不可用都会让总判定变为 FAIL，不会写成 PASS。

## JVM 用例

runner 并发启动（后台子进程）：

- `sh test/capability/run.sh`：CapabilityPack / AppliedPack / CapabilityExecutor（非法调度失败自动回滚、权限条缺失阻断等）；
- `sh test/convert/run.sh`：YAML 子集与模块 → 能力包转换；
- `sh test/selfheal/run.sh`：安全自愈计划（可选）。

这些是宿主 `javac/java` 的**后台 JVM 验证**，不代表真机写入；报告里单独列出，不冒充设备结果。

## 未覆盖 / 需后续真机守护验证

- 第三方包真实 `pm grant/revoke`：未执行，暂缓。
- bootloop、早期开机（early boot）阶段：需真机守护验证；本工具不重启设备。
- App 自身权限/偏好变更、前台 UI 交互、目标 App 在临时挂载期间的界面表现：未触碰、未验证。
- 重启后的挂载残留、其它进程 namespace 是否观测到临时 bind：需专门的真机守护验证。
- 真实权限/AppOps 拒绝分支：未验证；标签失败分支在部分设备上无法用 `chcon` 触发（实测某些 toybox `chcon` 接受任意上下文字符串），此时脚本如实记录 `label_failure_branch=not_exercised`，不伪造 FAIL/PASS。

## 与 build.sh 的集成建议

按要求本次未修改 `build.sh`。建议只在构建测试链中加入纯静态检查 `sh test/background/run.sh`（不依赖设备、耗时很短，例如放在 `test/isolation/run.sh` 之后）；设备 runner `tools/background_verify.sh` 需要真机 root，不应放进构建流程，按需在连接设备后单独运行并把 `reports/background-verify/` 作为验证证据。
