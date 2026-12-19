# App 引擎受控真机复核报告

- 时间: 2026-12-19 19:27:24 CST
- 设备: `127.0.0.1:5555` · 安装包: `com.dsh.perf.root`
- 总判定: **PASS**（runner exit=0）
- 预期最终 APK SHA-256: `0eb8b7286de2545517388a020e70c9e3eff7e39c0ad6a2d16c526c3acc36ff4e`
- 设备 APK 实际 SHA-256: `0eb8b7286de2545517388a020e70c9e3eff7e39c0ad6a2d16c526c3acc36ff4e`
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
- `apply_mount_source` — PASS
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
- `apply_mount_source` — PASS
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

- `hosts_add`: 0
- `mount_bind`: 0

## 全局基线对比

- `apk_path`: /data/app/~~6JQdYiVMmrwUKc0QlMhEnw==/com.dsh.perf.root-mJlR-h3zfEY3wh5zL2Ts5Q==/base.apk → /data/app/~~6JQdYiVMmrwUKc0QlMhEnw==/com.dsh.perf.root-mJlR-h3zfEY3wh5zL2Ts5Q==/base.apk
- `apk_sha`: 0eb8b7286de2545517388a020e70c9e3eff7e39c0ad6a2d16c526c3acc36ff4e → 0eb8b7286de2545517388a020e70c9e3eff7e39c0ad6a2d16c526c3acc36ff4e
- `capability`: absent → absent
- `hosts_ctx`: u:object_r:system_file:s0 → u:object_r:system_file:s0
- `hosts_mode`: 644 → 644
- `hosts_mount_lines`: 0 → 0
- `hosts_sha`: 425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 → 425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4
- `package_installed`: 1 → 1
- `package_perms`: 297f0f1292dc3ea2012d6fca1909792f9fcdf94cd31343f62c61463dee126842 → 297f0f1292dc3ea2012d6fca1909792f9fcdf94cd31343f62c61463dee126842
- `test_mount_lines`: 0 → 0

## 结论

- 私有挂载命名空间内 App 引擎 hosts.add / mount.bind 两条受控链全部 PASS。
- 全局 hosts、全局 mountinfo、/data/adb/capability、App 权限块与 APK 摘要前后不变。

设备日志见 `device.log`；基线 diff 见 `device-snapshot-diff.txt`。
