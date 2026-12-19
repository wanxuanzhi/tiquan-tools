# 最终 APK 的 App 引擎受控真机复核（0.35.1）

## 这是什么

这次复核不是 UI 自动化，也不是把 App 进程送进私有命名空间（普通 Android App 无法由外部命令改挂载命名空间）。它使用 **最终 APK 内的引擎类**：

1. root 在 `unshare -m` 中创建私有挂载命名空间，并用 busybox `mount --make-rprivate /` 关闭传播；
2. 用 `/system/bin/app_process` 从已安装 APK 的 `base.apk` 加载 `com.dsh.perf.root.CapabilityVerifyMain`；
3. 该类调用与界面完全相同的 `CapabilityPack`、`CapabilityExecutor.apply`、`AppliedPack` 和 `CapabilityExecutor.rollback`；
4. 设备侧运行在 root、私有命名空间里；**不是 App UID 的 UI 进程**。这证明最终 APK 内置的引擎及快照/回滚链路，不把结果冒充为普通 App UID 前台操作已经验证。

## 运行方式

```
# 宿主端（会自动 push 设备脚本并采集运行前后全局基线）
sh tools/app_engine_verify.sh --serial 127.0.0.1:5555

# 只读查看 App 引擎与既有隔离脚本的一致性（两个报告目录）
python3 tools/compare_engine_isolation.py \
  --app-report reports/app-engine-verify/<ts> \
  --isolation-report reports/background-verify/<ts> \
  --out reports/.../comparison-with-isolation.md
```

设备脚本：`tools/device/app_engine_capability_verify.sh`。报告在 `reports/app-engine-verify/<timestamp>/`：
`summary.md`、`device.log`、`device-snapshot-diff.txt`，以及运行前后的 `.before.txt`/`.after.txt`。`comparison-with-isolation.md` 由对比工具输出。

## 每条受控链覆盖什么

- **hosts.add**：安装的最终 APK 加载引擎，先生成快照（`/data/adb/capability/<id>/snapshot` 0700、`hosts.orig` 0600），记录 hosts SHA/mode/owner/context；写入合并 hosts 并 bind；引擎回读内容；随后卸载、还原 hosts 字节/权限/owner/context；再次逐项比对基线。
- **mount.bind**：源文件位于测试 id 的 `/data/adb/capability/<id>/` 下，执行前记录源 mode/SELinux 标签与目标基线；执行后挂载、回读 hosts 与 mountinfo 源；逆序回滚并核对源 mode/标签、hosts 基线、无挂载残留。

复核还检查：`/proc/self/mountinfo` 的目标挂载源属于当前 id；写入后的 hosts 含预期测试条目；回滚报告 FAIL=0/WARN=0；退出后测试目录与 `/data/adb/capability`（若测试前不存在）清理；App 权限块、APK 摘要和全局 hosts/mountinfo 前后不变。

## 最终结果（0.35.1）

- 最终 APK SHA-256：`0eb8b7286de2545517388a020e70c9e3eff7e39c0ad6a2d16c526c3acc36ff4e`。
- `reports/app-engine-verify/20261219-192715/summary.md`：**PASS**（runner exit=0）。
- 与 `reports/background-verify/20261219-192726` 的对比：**PASS**（`comparison-with-isolation.md`）。
- 运行后的全局：全局 hosts SHA/mode/context 不变，挂载行 0，`/data/adb/capability` 恢复 absent，App 权限块和 APK 摘要不变。

## 安全边界

- `CapabilityVerifyMain` 不注册到 Manifest，不是导出的 Activity/Service/Receiver，也不由 UI 调用；它只在 root 已进入私有命名空间的条件下用 `app_process` 加载。它不提供额外权限：root 调用者本来就能调用 App 引擎；界面上的滑动确认不适用于这条受控验证路径，不能把它当成用户确认流程。
- 测试只做 `hosts.add`/`mount.bind`，不执行 `pm grant/revoke`、不启动 UI、不改 App 偏好/权限、不重启；测试结束清理自己创建的目录。
- 依赖 busybox（私有传播）和 `app_process`；缺失时安全失败，不伪造 PASS。
- 不代表 bootloop/early boot、重启后挂载残留、其它进程 namespace、真实 AppOps 破坏性分支或第三方真实授权已经验证。
