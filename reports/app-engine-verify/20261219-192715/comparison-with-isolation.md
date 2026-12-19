# App 引擎与后台隔离脚本一致性对比

- App 引擎报告: `reports/app-engine-verify/20261219-192715`
- 后台隔离报告: `reports/background-verify/20261219-192726`
- 总判定: **PASS**

## 对比依据

- hosts_sha: app_before=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 app_after=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 iso_before=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4 iso_after=425c3e713d5bae19b031bc8639c20c6a23e311a54647ba1824cbf45969a11ff4
- hosts_mode: app_before=644 app_after=644 iso_before=644 iso_after=644
- hosts_ctx: app_before=u:object_r:system_file:s0 app_after=u:object_r:system_file:s0 iso_before=u:object_r:system_file:s0 iso_after=u:object_r:system_file:s0
- app hosts_mount_lines=0/0 iso=0/0
- app apk_sha=0eb8b7286de2545517388a020e70c9e3eff7e39c0ad6a2d16c526c3acc36ff4e package_perms=297f0f1292dc3ea2012d6fca1909792f9fcdf94cd31343f62c61463dee126842
- app capability=absent->absent；测试目录清理=yes

## 结论

- 两份独立执行的受控验证均为 PASS。
- App 引擎（hosts.add + mount.bind）与隔离脚本（hosts 往返 + mount.bind 标签恢复）都完成“写入→回读→回滚→基线恢复”。
- 两者使用同一个全局 hosts 基线，hosts SHA-256/mode/SELinux context 前后不变；全局 hosts 挂载行均为 0，未留测试挂载。
- App 引擎运行前后 APK 摘要、App 权限块与 `/data/adb/capability` 状态不变；隔离脚本的 global_integrity 也为 PASS。
- 结论只覆盖两条受控路径的结果一致性；不代表第三方真实授权、bootloop/early boot、真实 AppOps 破坏性分支等高风险项已通过。
