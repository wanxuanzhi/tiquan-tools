# App 引擎受控真机复核报告

- 时间: 2026-12-19 19:06:40 CST
- 设备: `127.0.0.1:5555` · 安装包: `com.dsh.perf.root`
- 总判定: **FAIL**（runner exit=1）
- 预期最终 APK SHA-256: `35facbefef0a6a50b10ad46e9cafeca699141b8484fd78e2acdd3c17a40a3f48`
- 设备 APK 实际 SHA-256: `35facbefef0a6a50b10ad46e9cafeca699141b8484fd78e2acdd3c17a40a3f48`
- 设备端超时: `360s`

## 复核方法

设备脚本以 root 在 `unshare -m` + `mount --make-rprivate /` 私有挂载命名空间中运行；
`app_process` 从已安装 APK 加载 `CapabilityVerifyMain`，调用与界面相同的
`CapabilityPack` / `CapabilityExecutor` / `AppliedPack` 执行 hosts.add 与 mount.bind，
覆盖执行前快照（hosts.orig 0600、snapshot 目录 0700）、写入回读、固定阶段逆序回滚、
hosts SHA/mode/owner/context 与 mount.bind 源标签基线对比。测试不启动 UI、不改 App
自身权限/偏好，不执行 pm grant/revoke，不写全局 hosts。

## 断言结果

- `apply` — PASS
- `snapshot_dir_0700` — PASS
- `snapshot_file_0600` — PASS
- `snapshot_original_bytes` — PASS
- `apply_readback` — PASS
- `apply_mount_source` — FAIL
- `rollback` — PASS
- `rollback_no_fail` — PASS
- `rollback_no_warn` — PASS
- `hosts_baseline_equal` — PASS
- `post_rollback_unmounted` — PASS
- `snapshot_hash_metadata` — PASS
- `apply` — PASS
- `snapshot_dir_0700` — PASS
- `snapshot_file_0600` — PASS
- `snapshot_original_bytes` — PASS
- `apply_readback` — PASS
- `apply_mount_source` — FAIL
- `apply_bind_readback` — PASS
- `rollback` — PASS
- `rollback_no_fail` — PASS
- `rollback_no_warn` — PASS
- `hosts_baseline_equal` — PASS
- `post_rollback_unmounted` — PASS
- `bind_source_restored` — PASS
- `snapshot_hash_metadata` — PASS
- `inner_hosts_mount_clean` — PASS

## 用例退出码

- `hosts_add`: 1
- `mount_bind`: 1

## 全局基线对比

- `apk_path`: /data/app/~~vBB02GpjpV8y-tVayKkjYA==/com.dsh.perf.root-VKKUEJ-2tGX2GMOCcWmcuA==/base.apk → /data/app/~~vBB02GpjpV8y-tVayKkjYA==/com.dsh.perf.root-VKKUEJ-2tGX2GMOCcWmcuA==/base.apk
- `apk_sha`: 35facbefef0a6a50b10ad46e9cafeca699141b8484fd78e2acdd3c17a40a3f48 → 35facbefef0a6a50b10ad46e9cafeca699141b8484fd78e2acdd3c17a40a3f48
- `capability`: absent → absent
- `hosts_ctx`: u:object_r:system_file:s0 → u:object_r:system_file:s0
- `hosts_mode`: 644 → 644
- `hosts_mount_lines`: 0 → 0
- `hosts_sha`: 425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 → 425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4
- `package_installed`: 1 → 1
- `package_perms`: d44cdf44d5892334da18a681000f0e288802023befea9154e1485ca24e4f2d68 → d44cdf44d5892334da18a681000f0e288802023befea9154e1485ca24e4f2d68
- `test_mount_lines`: 0 → 0

## 结论

- FAIL: app engine case exit non-zero or missing
- FAIL: failed assertions: apply_mount_source
- FAIL: missing assertions: apply_mount_source

设备日志见 `device.log`；基线 diff 见 `device-snapshot-diff.txt`。
