# SELinux 边界定稿（只检查、不 apply）

本应用不会在产品路径中修改 SELinux 策略或主动关闭 Enforcing。页面里的 `selinux_session` 只做语法/兼容性检查；`EngineGuard.restore` 仅在快照为 Enforcing 时执行 `setenforce 1`，不再执行 `setenforce 0`。

## 已验证的事实（真机）

在测试机（Xiaomi 23127PN0CC，Android 16，KernelSU 3.3.1，SELinux Enforcing）上验证：

1. `ksud sepolicy patch` 可以改变某条白名单规则的 `/access` 判定；`load_policy` 后有效访问可以回到原值。
2. 但 KernelSU 的 live policy 是**全局、内核态、只增不撤**：patch 影响所有域，不能按应用或会话隔离；没有可靠的“撤销单条规则”接口。
3. `ksud` 的退出码不能证明规则已经全部生效；策略加载的并发/时序会造成部分生效或额外变更。
4. `/sys/fs/selinux/policy` 文件在 `load_policy` 后可能不刷新（同一文件哈希无法证明当前内存策略）；该哈希不能用作恢复判据。
5. 设备上可能已有其它模块的规则；只读快照可能已经被历史改动污染，不能用来证明“完全还原”。
6. 即便以 root 加载整个 policy 文件，也无法排除其它模块/内核在同一时间修改策略；恢复结果不可靠审计。

## 产品边界

- 不执行 `sepolicy patch`、`load_policy`、`setenforce 0`。
- 不提供“临时 SELinux 放行”或“会话级 SELinux 沙箱”。
- 只读取 `getenforce`、策略哈希（诊断用，非恢复判据）、规则语法检查结果。
- 持久化能力包、自愈、模块管理都不触碰 SELinux policy。
- 测试后有效状态保持 Enforcing，策略不因产品动作而改变。

## 为什么不能用“保存文件哈希 → 加载恢复”替代

- 文件哈希只覆盖磁盘/文件接口返回的内容，不覆盖内存中的 `policyload` 状态、avc 缓存与 per-rule 访问判定；真机出现过文件哈希不刷新但 `/access` 已变化的情况。
- 即使回写同一文件，`load_policy` 仍是全局切换，不能证明每个域/每条规则的最终判定与快照一致。
- `ksud sepolicy patch` 的规则可能叠加在其他模块的规则之后；回退整份 policy 会同时抹掉其它模块的合法规则，或者因时序被再次覆盖。

因此本应用明确标注 SELinux 为“只检查，不 apply”，而不是“已实现可回滚策略”。若未来内核/管理器提供可证明的 per-rule 撤销与快照校验接口，再重新评估。
