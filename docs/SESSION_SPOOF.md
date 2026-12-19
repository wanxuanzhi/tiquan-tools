# 会话伪装 / 反检测接口契约（v0.30.1）

本文件描述 `overlay_session`、`prop_spoof`、`selinux_session`、`anti_detect` 的对外与内部契约。实现入口是 `SessionSpoofManager`；所有功能都经 `FeatureRegistry` 注册、由 `FeatureStore` 默认禁用，并使用 `MetricBus`、`FeatureData`、`SlideConfirmDialog`、`SessionProfile` 与脱敏诊断。

## 1. 作用域（必须如实）

- **挂载/白化**：`unshare -m` 启动独立 root helper，`mount --make-rprivate /` 后由 `nsenter -t <pid> -m` 操作。挂载只对该 helper 及 nsenter 子进程可见；**其他应用和本应用进程都看不到**。反检测的真实隐藏通过 nsenter 把检测命令送进该 helper。
- **属性**：`resetprop -n` 修改的是系统属性服务内存值，**所有进程可见**，直到恢复/重启；不写分区、不用 `-p`、不写 `persist.*`。
- **SELinux**：v0.30.1 **不执行 apply**。`ksud sepolicy patch/apply` 是全局 live policy，命令退出码不证明规则生效；实测 `load_policy` 后有效访问可恢复，但 `/sys/fs/selinux/policy` 文件哈希可能不刷新，且快照可能被其他模块/本机历史污染。因此仅保留 `check`，且文案只称“语法解析”，不称类型/权限兼容检查。
- **包名/全局挂载**：不在本功能隐藏范围内。`pm list packages` 和 `/proc/self/mountinfo` 的全局视图不能被安全、会话级地隐藏。

## 2. 命令与快照

- 白名单挂载：`/system/etc/hosts`（bind）、`/system/etc`、`/vendor/etc`（overlay，upper/work 在 tmpfs `/dev/dsh-session-*`）。
- 反检测白化（`SessionHideMask`）：按存在的路径对 `/system/bin`、`/system/xbin`、`/system/sbin`、`/sbin`、`/vendor/bin`、`/su`、`/data` 建 overlay，白化 `su`、`.magisk`、`su/bin`、`su/xbin`、`adb`。`/data` 必须最后挂载。
- 属性白名单：9 个 `ro.*`；旧值保存在 `session_spoof_v1.old_props`；写后逐项回读。
- 快照/恢复：
  - helper PID 写入会话目录 `pid` / `hide_pid`；
  - watchdog 脚本在会话目录内、root 所有、0700（v0.30.1 从应用私有目录移出），`/dev/dsh-session-*` 为 0700；
  - watchdog 每 20 秒检查心跳、TTL（1800 秒）、helper/hide helper 存活；心跳 90 秒未更新或 helper 退出即恢复属性、kill -9 helper、删除会话目录与 `files/session_alive`；
  - 应用进程的 heartbeat 线程每 20 秒检查 `id -u`，root 通道丢失时停止心跳，让 watchdog 恢复；
  - `restoreAll` 恢复属性并回读、kill 两个 helper、等待退出、删除目录与 prefs。
- `session_alive`：应用私有 files 内的标记；会话开始时创建，看门狗恢复完成后删除。`SessionSpoofManager.consumeEndedIfNeeded` 据此清理过期偏好，避免 UI 仍显示活动。

## 3. 状态与指标

- `SharedPreferences`：`session_spoof_v1`（`session_id`、`boot_id`、`session_dir`、`helper_pid`、`hide_pid`、`hide_targets`、`hide_before_hash`、`watchdog_pid`、`watchdog_script`、`old_props`、`mount_targets`）；`anti_detect_v1`（`before`、`after`、`restored`、`scope`、`mechanisms`、`recorded_at`）。
- `MetricBus`：`session.active`、`session.hide`、`session.overlay`、`session.prop`、`session.selinux`、`detect.score`。
- 诊断：`DiagnosticPack` 的 `session-spoof.txt`，仅摘要/profile/目标/数量/能力/前后分/作用域/动作/时间，不含原始属性值或 hosts 内容；`DiagnosticsSummary` 和一键复制同样加入。
- 已验证隐藏记录：`before=48`、`after=10`、`restored=48`（本机，作用域为 helper 私有 namespace + 全局内存属性；`su`、KernelSU、模块目录、补丁旧值不再计入；包名两项仍计入）。

## 4. 异常与失败关闭

- 能力不足/未命中精确 profile：拒绝执行并显示“仅实验性”。
- 挂载/白化失败或 namespace 校验失败：kill helper、清理会话、保留/恢复基线。
- 属性写入失败或回读不一致：回滚已写项，保留基线。
- helper 被杀：watchdog 在下一轮（约 20 秒）检测到并恢复；应用进程可通过 `session_alive` 清理状态。
- 应用 force-stop：心跳停止，90 秒后 watchdog 恢复。
- 权限丢失（实测撤销 Shizuku 运行权限）：心跳线程 `id -u` 失败并停止心跳，watchdog 在 90 秒后恢复属性、清理 helper；权限恢复后应用可重新探测。
- 失败后不把 UI 的“旧活动状态”当作系统仍然活动的证据；`session_alive` 和 helper 存活用于对账。

## 5. v0.31 扩展点

0.31 的持久化编排器应实现 `PersistRoute`/`PersistCondition`/`PersistPlan` 等纯 JVM 契约（见 `docs/PERSIST_EXTENSION.md`），不要直接调用 shell，也不要改本文件的会话语义。可复用的入口：

- `SessionProfile`：精确 profile 判定；
- `SessionSpoofManager`：当前 boot/helper/watchdog 对账、快照/恢复语义；
- `SessionHideMask` / `SessionSpoofPolicy`：纯策略，可作为路线前置/白名单检查；
- `ChannelSupervisor` / `RootBridge` / `ShizukuBridge`：前置通道与探测；路线只在用户确认后调用白名单适配器；
- `ModuleSafety` / `ModuleInstaller` / `ModuleRollback`：若路线涉及模块，先静态安全检查、再滑动确认、再回读，禁止路线 JSON 自带任意 shell/URL。

长期持久化（跨冷启动）必须证明有可启动载体，并单独评审；当前由本机实测与代码审计确认没有这样的载体，不能把当前会话伪装/属性内存写入称为“持久化 Root”。
