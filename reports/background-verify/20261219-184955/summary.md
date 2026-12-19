# 后台受控回滚验证报告

- 时间: 2026-12-19 18:50:02 CST
- 设备: `127.0.0.1:5555` · App 权限快照包名: `com.dsh.perf.root`
- 报告目录: `/root/workspace/rootapk/reports/background-verify/20261219-184955`
- 总判定: **WARN**（runner exit=2）
- 标记: `真机隔离验证` = unshare -m 私有 mount namespace 内真实 bind/umount；`后台 JVM 验证` = 宿主 javac/java，不代表真机写入
- 本次启用了 `--inject-restore-fail`：测试 2 故意跳过标签恢复以验证 WARN 语义，清理阶段补做恢复

## 1. 真机隔离验证（设备端）

设备脚本 `tools/device/background_capability_verify.sh` 以 root 运行，内层通过 `unshare -m` 进入私有 mount namespace，并先执行 `mount --make-rprivate /`（本设备使用 busybox）。不启动/操作目标 App 界面。设备脚本退出码：`0`。

| 项目 | 结果 | 说明 |
|---|---|---|
| test1_hosts_roundtrip | PASS | hosts 合并写入 + bind + 回滚，验证注入内容/SHA-256/mode/context 并确认回滚后恢复 |
| test2_mount_bind_label_restore | WARN | 临时源文件 chcon 到目标 context 后 bind，回滚并恢复源文件原 SELinux 标签/mode/SHA-256 |
| test3_idempotent_failure_branch | PASS | 失败分支（bind 到不存在目标）+ 连续两次 rollback 幂等，确认不误改基线 |
| cleanup_resource_restore | PASS | 清理阶段卸载测试 bind、恢复临时源文件标签、删除 /data/local/tmp 临时目录 |
| global_integrity | PASS | 退出 namespace 后校验全局 hosts、全局 mountinfo、/data/adb/capability 未变 |

### 设备项证据

**test1_hosts_roundtrip — PASS**

```
BGV_SNAPSHOT test1 before sha=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 mode=644 ctx=u:object_r:system_file:s0 uidgid=0:0 lsZ=[-rw-r--r-- 1 root root u:object_r:system_file:s0  56 2009-01-01 08:00 /system/etc/hosts]
BGV_SNAPSHOT test1 apply sha=4fb42f3ef758752a9e665b7be47e15f81fe8835b4eadb93b4b0551429414441a mode=644 ctx=u:object_r:system_file:s0 uidgid=0:0 marker=yes lsZ=[-rw-r--r-- 1 root root u:object_r:system_file:s0  129 2026-12-19 18:49 /system/etc/hosts]
BGV_SNAPSHOT test1 after_rollback sha=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 mode=644 ctx=u:object_r:system_file:s0 uidgid=0:0 lsZ=[-rw-r--r-- 1 root root u:object_r:system_file:s0  56 2009-01-01 08:00 /system/etc/hosts]
[BGV] ITEM END test1_hosts_roundtrip result=PASS duration=1s
```

**test2_mount_bind_label_restore — WARN**

```
BGV_SNAPSHOT test2 source_before sha=f3d47e3f4b30c4d34aef2eda6d3f769a662b7c002b0daa04b78c924fed0defd3 mode=644 ctx=u:object_r:shell_data_file:s0 lsZ=[-rw-r--r-- 1 root root u:object_r:shell_data_file:s0  77 2026-12-19 18:49 /data/local/tmp/bgv-1797677395-21778/mount_bind_src]
BGV_SNAPSHOT test2 apply sha=f3d47e3f4b30c4d34aef2eda6d3f769a662b7c002b0daa04b78c924fed0defd3 mode=644 ctx=u:object_r:system_file:s0 uidgid=0:0 marker=yes lsZ=[-rw-r--r-- 1 root root u:object_r:system_file:s0  77 2026-12-19 18:49 /system/etc/hosts]
BGV_SNAPSHOT test2 hosts_after_rollback sha=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 mode=644 ctx=u:object_r:system_file:s0
BGV_SNAPSHOT test2 restore_injected_fail restored=no actual_ctx=u:object_r:system_file:s0 expected_ctx=u:object_r:shell_data_file:s0
[BGV] T2 inject: source label left at u:object_r:system_file:s0 (expected u:object_r:shell_data_file:s0); cleanup must restore, result=WARN
[BGV] ITEM END test2_mount_bind_label_restore result=WARN duration=2s
```

**test3_idempotent_failure_branch — PASS**

```
[BGV] T3 label_failure_branch=not_exercised rc=0 ctx=u:object_r:bgv_invalid_test_label:s0 (chcon accepted invalid context, restoring)
[BGV] T3 mount_to_missing_target rejected rc=1 (good)
BGV_SNAPSHOT test3 apply marker=yes sha=252c15e35bd6fbd37905a00cfeb3b566cbb08f3610d4f5cab5f040c5418984f5 mode=644 ctx=u:object_r:system_file:s0
[BGV] T3 rollback_first_rc=0 test_mount_after_first=no rollback_second_rc=0 test_mount_after_second=no
BGV_SNAPSHOT test3 after_rollback sha=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 mode=644 ctx=u:object_r:system_file:s0
[BGV] ITEM END test3_idempotent_failure_branch result=PASS duration=1s
```

**cleanup_resource_restore — PASS**

```
[BGV] CLEANUP source_label restored=yes via chcon was=u:object_r:system_file:s0
[BGV] CLEANUP tmp_removed=yes path=/data/local/tmp/bgv-1797677395-21778
[BGV] CLEANUP verdict mount=yes label=yes tmp=yes
[BGV] ITEM END cleanup_resource_restore result=PASS duration=0s
```

**global_integrity — PASS**

```
BGV_SNAPSHOT global before hosts_sha=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 mode=644 ctx=u:object_r:system_file:s0 uidgid=0:0 hosts_mount_lines=1 capability=absent
BGV_SNAPSHOT global after hosts_sha=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 mode=644 ctx=u:object_r:system_file:s0 uidgid=0:0 hosts_mount_lines=1 test_mount_lines=0 capability=absent
[BGV] ITEM END global_integrity result=PASS duration=1s
[BGV] OUTER done inner_exit=0 global_integrity=1
```

### 设备日志关键行

```
[BGV] NS outer_mnt=mnt:[4026532656]
BGV_SNAPSHOT global before hosts_sha=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 mode=644 ctx=u:object_r:system_file:s0 uidgid=0:0 hosts_mount_lines=1 capability=absent
[BGV] INNER start pid=21899 tmp=/data/local/tmp/bgv-1797677395-21778 watchdog=180s
[BGV] NS inner_mnt=mnt:[4026535449]
[BGV] INNER self_context=u:r:ksu:s0
BGV_SNAPSHOT hosts global_baseline sha=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 mode=644 ctx=u:object_r:system_file:s0
[BGV] MOUNT_PRIVATE using busybox=/data/adb/ksu/bin/busybox
[BGV] MOUNT_PRIVATE busybox_rc=0
[BGV] MOUNT_PRIVATE private=yes root_mountinfo=21978 21977 254:16 / / ro,relatime - erofs /dev/block/dm-16 ro,seclabel,user_xattr,acl,cache_strategy=readaround
[BGV] ITEM START test1_hosts_roundtrip ts=1797677396
BGV_SNAPSHOT test1 before sha=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 mode=644 ctx=u:object_r:system_file:s0 uidgid=0:0 lsZ=[-rw-r--r-- 1 root root u:object_r:system_file:s0  56 2009-01-01 08:00 /system/etc/hosts]
[BGV] T1 merged_hosts file=/data/local/tmp/bgv-1797677395-21778/hosts.t1 sha=4fb42f3ef758752a9e665b7be47e15f81fe8835b4eadb93b4b0551429414441a mode=644 ctx=u:object_r:system_file:s0
BGV_SNAPSHOT test1 apply sha=4fb42f3ef758752a9e665b7be47e15f81fe8835b4eadb93b4b0551429414441a mode=644 ctx=u:object_r:system_file:s0 uidgid=0:0 marker=yes lsZ=[-rw-r--r-- 1 root root u:object_r:system_file:s0  129 2026-12-19 18:49 /system/etc/hosts]
[BGV] T1 cat /system/etc/hosts (apply):
[BGV] ROLLBACK test1 umount /system/etc/hosts
BGV_SNAPSHOT test1 after_rollback sha=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 mode=644 ctx=u:object_r:system_file:s0 uidgid=0:0 lsZ=[-rw-r--r-- 1 root root u:object_r:system_file:s0  56 2009-01-01 08:00 /system/etc/hosts]
[BGV] ITEM END test1_hosts_roundtrip result=PASS duration=1s
BGV_RESULT test1_hosts_roundtrip PASS
[BGV] ITEM START test2_mount_bind_label_restore ts=1797677397
BGV_SNAPSHOT test2 source_before sha=f3d47e3f4b30c4d34aef2eda6d3f769a662b7c002b0daa04b78c924fed0defd3 mode=644 ctx=u:object_r:shell_data_file:s0 lsZ=[-rw-r--r-- 1 root root u:object_r:shell_data_file:s0  77 2026-12-19 18:49 /data/local/tmp/bgv-1797677395-21778/mount_bind_src]
[BGV] T2 source relabeled ctx=u:object_r:system_file:s0 (target=u:object_r:system_file:s0)
BGV_SNAPSHOT test2 apply sha=f3d47e3f4b30c4d34aef2eda6d3f769a662b7c002b0daa04b78c924fed0defd3 mode=644 ctx=u:object_r:system_file:s0 uidgid=0:0 marker=yes lsZ=[-rw-r--r-- 1 root root u:object_r:system_file:s0  77 2026-12-19 18:49 /system/etc/hosts]
[BGV] T2 cat /system/etc/hosts (apply):
[BGV] ROLLBACK test2 umount /system/etc/hosts
BGV_SNAPSHOT test2 hosts_after_rollback sha=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 mode=644 ctx=u:object_r:system_file:s0
BGV_SNAPSHOT test2 restore_injected_fail restored=no actual_ctx=u:object_r:system_file:s0 expected_ctx=u:object_r:shell_data_file:s0
[BGV] T2 inject: source label left at u:object_r:system_file:s0 (expected u:object_r:shell_data_file:s0); cleanup must restore, result=WARN
[BGV] ITEM END test2_mount_bind_label_restore result=WARN duration=2s
BGV_RESULT test2_mount_bind_label_restore WARN
[BGV] ITEM START test3_idempotent_failure_branch ts=1797677399
[BGV] T3 label_failure_branch=not_exercised rc=0 ctx=u:object_r:bgv_invalid_test_label:s0 (chcon accepted invalid context, restoring)
[BGV] T3 mount_to_missing_target rejected rc=1 (good)
BGV_SNAPSHOT test3 apply marker=yes sha=252c15e35bd6fbd37905a00cfeb3b566cbb08f3610d4f5cab5f040c5418984f5 mode=644 ctx=u:object_r:system_file:s0
[BGV] ROLLBACK t3-first umount /system/etc/hosts
[BGV] ROLLBACK t3-second no test bind present, nothing to umount (idempotent)
[BGV] T3 rollback_first_rc=0 test_mount_after_first=no rollback_second_rc=0 test_mount_after_second=no
BGV_SNAPSHOT test3 after_rollback sha=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 mode=644 ctx=u:object_r:system_file:s0
[BGV] ITEM END test3_idempotent_failure_branch result=PASS duration=1s
BGV_RESULT test3_idempotent_failure_branch PASS
[BGV] CLEANUP source_label restored=yes via chcon was=u:object_r:system_file:s0
[BGV] CLEANUP tmp_removed=yes path=/data/local/tmp/bgv-1797677395-21778
[BGV] ITEM START cleanup_resource_restore ts=1797677400
[BGV] CLEANUP verdict mount=yes label=yes tmp=yes
[BGV] ITEM END cleanup_resource_restore result=PASS duration=0s
BGV_RESULT cleanup_resource_restore PASS
[BGV] SUMMARY pass=3 warn=1 fail=0
BGV_SUMMARY pass=3 warn=1 fail=0
[BGV] OUTER inner_exit=0
[BGV] ITEM START global_integrity ts=1797677400
BGV_SNAPSHOT global after hosts_sha=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 mode=644 ctx=u:object_r:system_file:s0 uidgid=0:0 hosts_mount_lines=1 test_mount_lines=0 capability=absent
[BGV] ITEM END global_integrity result=PASS duration=1s
BGV_RESULT global_integrity PASS
[BGV] OUTER done inner_exit=0 global_integrity=1
```

完整输出见 `device.log`。

## 2. 后台 JVM 验证

以下均在宿主后台运行，不读写设备、不冒充真机写入。

| 用例 | 结果 | 退出码 | 覆盖 |
|---|---|---|---|
| test/capability/run.sh | PASS | 0 | CapabilityPack/AppliedPack/CapabilityExecutor（非法调度失败自动回滚、权限条缺失阻断） |
| test/convert/run.sh | PASS | 0 | YAML 子集解析、模块 ZIP → 能力包转换 |
| test/selfheal/run.sh | PASS | 0 | 安全自愈计划（可选） |

### JVM 输出末尾

```
== capability (exit=0) ==
通过项数：1753
AppliedPackTest: 44 项通过
CapabilityExecutorTest: 107 项通过
== convert (exit=0) ==
CapabilityYamlTest 通过项数：371
ModuleCapabilityConverterTest 通过项数：107
== selfheal (exit=0) ==
SelfHealPlanTest: 289 项通过
```

完整输出见 `jvm.log`。

## 3. 全局基线对比（运行前后）

采集命令（root）：设备脚本 `--baseline`；对比文件：`device-snapshot-diff.txt`。

| 项目 | 运行前 | 运行后 |
|---|---|---|
| hosts sha256 | `425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4` | `425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4` |
| hosts mode | `644` | `644` |
| hosts context | `u:object_r:system_file:s0` | `u:object_r:system_file:s0` |
| 全局 /system/etc/hosts 挂载行数 | `1` | `1` |
| 全局测试挂载行数（bgv-） | `0` | `0` |
| /data/adb/capability | `absent` | `absent` |
| App 权限块 sha256 | `d44cdf44d5892334da18a681000f0e288802023befea9154e1485ca24e4f2d68` | `d44cdf44d5892334da18a681000f0e288802023befea9154e1485ca24e4f2d68` |
| 基线采集 adb rc | 0 | 0 |

基线对比结果：**PASS**（前后完全一致）。

## 4. 需后续真机守护验证 / 暂缓项

- 第三方包真实 `pm grant`/`pm revoke`：**暂缓**。本次未执行任何真实授权，仅保留能力测试中的纯 JVM 逻辑验证。
- bootloop、早期开机（early boot）阶段：**需后续真机守护验证**。本次不重启设备、不修改开机流程。
- App 自身权限/偏好变更、前台 UI 交互、目标 App 在后台挂载期间的界面表现：**未验证**。本次只读权限快照、不启动界面。
- 重启后挂载残留、其它进程/zygote 是否观测到临时 bind：**需后续真机守护验证**。
- 真实权限/标签拒绝分支：本次用“bind 到不存在目标”验证失败分支；标签校验失败分支仅在设备支持时尝试（部分 toybox `chcon` 会接受任意上下文，此时记录 not_exercised）。真实 AppOps/权限拒绝未验证。
- 若设备没有 busybox（toybox mount 不支持 `--make-rprivate`），设备脚本会拒绝挂载并 FAIL；本次日志中的 `MOUNT_PRIVATE` 行可确认实际路径。

## 5. 主线与 build.sh 集成建议

- 纯静态自检：`sh test/background/run.sh`（已新增，不依赖设备）；建议加入 build.sh 的测试链（例如放在 `test/isolation/run.sh` 之后），仅为 sh 静态检查，不增加明显耗时。本次按要求未修改 build.sh。
- 设备 runner：`sh tools/background_verify.sh` 仅用于连接真机后的隔离验证，不应加入构建流程；结果报告写入 `reports/background-verify/`。
- 注入 WARN 语义自检：`sh tools/background_verify.sh --inject-restore-fail`（预期整体 WARN、runner exit=2，清理项仍 PASS）。
- 设备脚本依赖：root、`unshare`、`timeout`、`chcon`、`sha256sum`、`stat`、`readlink`、`mount`/`umount`，以及用于把挂载传播设为 private 的 busybox（否则安全拒绝挂载）。
