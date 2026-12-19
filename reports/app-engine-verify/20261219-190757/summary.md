# App 引擎受控真机复核报告

- 时间: 2026-12-19 19:08:06 CST
- 设备: `127.0.0.1:5555` · 安装包: `com.dsh.perf.root`
- 总判定: **PASS**（runner exit=0）
- 预期最终 APK SHA-256: `06f4b7f5caedfc8723d18fa49b8b79f38b25e3652f9f827c37ebf939a482aee9`
- 设备 APK 实际 SHA-256: `06f4b7f5caedfc8723d18fa49b8b79f38b25e3652f9f827c37ebf939a482aee9`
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

- `apk_path`: /data/app/~~wKi1nRYaeDG9D32JkTa0pA==/com.dsh.perf.root-P9ZoK1_-g2zsSfu2O2s2Vg==/base.apk → /data/app/~~wKi1nRYaeDG9D32JkTa0pA==/com.dsh.perf.root-P9ZoK1_-g2zsSfu2O2s2Vg==/base.apk
- `apk_sha`: 06f4b7f5caedfc8723d18fa49b8b79f38b25e3652f9f827c37ebf939a482aee9 → 06f4b7f5caedfc8723d18fa49b8b79f38b25e3652f9f827c37ebf939a482aee9
- `capability`: absent → absent
- `hosts_ctx`: u:object_r:system_file:s0 → u:object_r:system_file:s0
- `hosts_mode`: 644 → 644
- `hosts_mount_lines`: 0 → 0
- `hosts_sha`: 425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 → 425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4
- `package_installed`: 1 → 1
- `package_perms`: d44cdf44d5892334da18a681000f0e288802023befea9154e1485ca24e4f2d68 → d44cdf44d5892334da18a681000f0e288802023befea9154e1485ca24e4f2d68
- `test_mount_lines`: 0 → 0

## 结论

- 私有挂载命名空间内 App 引擎 hosts.add / mount.bind 两条受控链全部 PASS。
- 全局 hosts、全局 mountinfo、/data/adb/capability、App 权限块与 APK 摘要前后不变。

设备日志见 `device.log`；基线 diff 见 `device-snapshot-diff.txt`。
