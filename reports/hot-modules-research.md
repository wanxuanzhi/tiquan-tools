# KernelSU late-load 下“热启动模块”调查

2026-12-18；只读调研；未操作设备、未改源码。**定义**：①**零重启**＝官方 hot install，连 Zygote 都不重启；②**热启动**＝当前 boot 内激活、不冷重启，允许重启 Zygote/system_server（late-load 与临时 root 保留）；③**冷重启**＝丢临时 root、本产品不可用。

## 结论
1. KernelSU 官方没有“热启动模块”，只有 **hot install（热安装）**，v3.3.2 才加入（[PR #3901](https://github.com/tiann/KernelSU/pull/3901)，2026-10-15 合并；[v3.3.2](https://github.com/tiann/KernelSU/releases/tag/v3.3.2)）。模块须在 `customize.sh` 导出 `MODULE_HOT_INSTALL_REQUEST=true`，即时生效范围很窄（详见 §1 与[模块指南](https://kernelsu.org/zh_CN/guide/module.html)）。已核对的 Vector、KernelSU-Tuner、FreePPS 公开版本均未声明；zygisksu 依赖 Zygote，即便请求也不能零重启，**严格零重启清单为空**。
2. 社区“热启动模块”是另一回事：[酷安月虹教程](https://www.coolapk.com/feed/74055237)（2026-09）教用户先装目标模块、不重启，再装一个单独的“热启动模块”，成功后 KSU 自动退出、重开显示模块已加载。教程未公开原理；推断是重放 late-load/service 阶段（[源码](https://github.com/tiann/KernelSU/blob/main/userspace/ksud/src/late_load.rs)显示已加载时重跑会跳过 ko 但继续跑各阶段并重启管理器）。它是非官方 workaround，不是模块分类，也不能给已运行的 Zygote 补注入。
3. 本机已有成功实证：[临时root-LSPosed-热重启方案.md](</root/workspace/临时root-LSPosed-热重启方案.md>)（小米 14/HyperOS 3/A16/late-load，2026-12-13）：zygisksu 与 zygisk_vector 通过重启 Zygote/system_server 在当前 boot 激活，未冷重启，uptime 连续、`su` 保留。KernelSU-Tuner、FreePPS 是纯用户态，不依赖 Zygote，可手动拉起（需实测）。

## 1. 阶段与 late-load（已证实）
模块位于 `/data/adb/modules/<id>`，`module.prop` 字段 `id/name/version/versionCode/author/description`（可选 `updateJson/actionIcon/webuiIcon`）；目录含 `system/`（有 `skip_mount` 则不挂载）、`system.prop`、`sepolicy.rule`、`initrc/`、`preinit/`、`post-fs-data.sh`、`post-mount.sh`、`service.sh`、`boot-completed.sh`、`late-load.sh`、`webroot/`、`action.sh`。`preinit` 在 SELinux 策略加载前由内核执行，`webroot/` 提供 WebUI。

- 正常开机：preinit → initrc 注入 → post-fs-data → Zygote → service → boot-completed。
- late-load（[文档](https://github.com/tiann/KernelSU/pull/3258)、[指南](https://kernelsu.org/zh_CN/guide/module.html)）：**无 initrc 注入、无 preinit、无 ksud kprobe 钩子、无安全模式检测、无 boot 日志捕获、无 Magisk 共存检查、跳过 post-fs-data 事件**；`post-fs-data.sh` 被 `late-load` 阶段替代（`late-load.sh`/`late-load.d`）；`system.prop`、OverlayFS、post-mount、service、boot-completed 仍跑；`KSU_LATE_LOAD=1`。
- hot install：仅 installer.sh 可请求（ZIP 自带标记文件会被删）；立即生效文件、WebUI、`action.sh`、`module.prop`、`sepolicy.rule` 与可选 hot-run 脚本；`system/`、`system.prop`、`initrc`、`preinit`、boot 脚本等下次 boot。旧目录入 trash、旧 daemon 不停止、更新不跑 `uninstall.sh`；metamodule/安全模式回退到重启。
- `ksud soft-reboot` 会重跑 userspace 启动阶段并保留 late-load 内核模块，但不重跑 initrc/preinit；社区有 Zygisk Next 下软重启卡死的报告（[社区记录](https://github.com/AzirX1337/CVE-2026-98260-OnePlus16-PYB110-Jailbreak)）。

## 2. 模块分类与判定
| 层级 | 条件/例子 | 当前设备 |
|---|---|---|
| A 零重启 | KSU≥3.3.2；ZIP 请求 hot install；无 system 覆盖、`system.prop`、`initrc/preinit`、boot 阶段依赖、Zygote/Xposed、内核驱动、分区写入 | 无 |
| B 热启动（不冷重启） | 用户态 daemon/service，或需重启 Zygote/system_server 的框架 | zygisksu、zygisk_vector、KernelSU-Tuner、FreePPS |
| C 只能冷重启/不可用 | `initrc/`、`preinit/`、必须在早期 boot 生效、内核驱动、写分区 | 未验证的早期阶段模块 |

具体：**zygisksu** 起 `late-load.sh` 后需重启 Zygote（本机已证）；**zygisk_vector** 在 Zygote 重启后须在 init mount namespace 起 vectord，daemon 自己重启 system_server；**KernelSU-Tuner** 的 initrc 在 late-load 不可用，README 写明 service.sh 兜底，可手动 `tuner.sh apply`/service.sh；**FreePPS** 由 service.sh 起用户态 daemon、`action.sh` 切开关；两者非零重启模块，需实测。**HyperCeiler.apk** 是 Xposed 模块 APK，不是 KSU 模块，随 Vector 启用、scope 需 force-stop 目标 App；**LSPosed 与 Vector 互斥**（Vector 安装会 disable `zygisk_lsposed`）；**KriZygisk** 首次安装需重启（更新可 hot install+Apply），未验证热重启。

**筛选规则**：先查 `ksud --version`≥3.3.2 与 `ksud debug info` 的 `late_load/runtime_mode`（[源码](https://github.com/tiann/KernelSU/blob/main/userspace/ksud/src/cli.rs)）；再静态扫 ZIP：白名单仅 files/webroot/action/module.prop/sepolicy.rule（hot-run 脚本须审计）且请求 hot install；出现 `zygisk/`、`libzygisk.so`、service.sh 拉起 zygiskd/lspd/vectord、模块 ID 为 zygisksu/zygisk_vector/zygisk_lsposed → B，必须单独确认 Zygote 重启；出现 `preinit/`、`initrc/`、`*.ko`、`insmod`、写分区、非 skip_mount 的 `system/`、`system.prop`、boot 脚本、metamodule → B/C。名称只是启发式；`MODULE_HOT_INSTALL_REQUEST` 可由脚本计算，最终以 `ksud module install` 输出（“Hot install requested”/“Reboot to apply the module”）为准。

**验证**：`ksud module list` 的 JSON 含 `enabled/update/web/action/mount/preinit`（[源码](https://github.com/tiann/KernelSU/blob/main/userspace/ksud/src/module.rs)）；hot install 后 `update` 标记应消失、`.ksu_hot_install` 已消费；进程查 `zygisk-ptrace64`/`zygiskd64`、`/proc/<zygote>/maps` 含 zygisk、vectord PID 与 `/proc/<pid>/ns/mnt` 与 init 相同、`/data/adb/lspd/log/verbose_*.log` 出现 system_server 注入、Vector `modules_*.log` 出现目标模块；Tuner/FreePPS 查 daemon/日志；`ksud debug info`、`/proc/modules` 确认 KernelSU 仍在线。**“模块在列表里”不等于已生效。**

## 3. 注册表与安全
- [modules.kernelsu.org](https://modules.kernelsu.org) 的 `module.json` 只有 `metamodule/summary/sourceUrl/additionalAuthors` 等，没有热安装字段；[awesome-temporary-root 模块表](https://github.com/fynks/awesome-temporary-root/blob/main/docs/modules/index.md)只有测试状态、无热启动字段，并明确临时 root 通常不支持早期 boot、boot 脚本替换、内核驱动、写分区。目前没有可直接拉取并可靠分类“热启动”的注册表，产品需本地白名单+扫描。
- 风险：模块 ZIP 是 root 执行代码，官方未定义统一签名/发布者字段；`updateJson` 可被替换；脚本可联网、`insmod`、写分区，`preinit` 在 SELinux 之前；热安装的 sepolicy 只增不减，metamodule 冲突；late-load 关闭安全模式，卡死后往往只能冷重启并丢 root。运行前应固定仓库/tag/SHA-256，检查 ZIP 内全部脚本，禁用 preinit/initrc/system/内核驱动类，一次一个，保留 loader 禁用开关与 root 恢复通道；不要自动下载网盘里的“热启动模块”。

## 4. 产品实现与最少步骤
- 分类展示：默认只允许 A；B 明确写“需要重启 Zygote/框架，非零重启”，单独确认（会黑屏/UI 重建、无线调试端口变化、本应用可能被杀）；C 不展示或标注不可用。不要从社区列表自动拉取、自动安装。
- 流程：检测 KSU 版本/运行时 → 仅展示已审核白名单 → 用户确认 → **用项目现有 root 通道（`su`）**；Shizuku（ADB 模式）只给 shell uid 2000，不是 root（[KsuLateLoad](https://github.com/NanoTurtle1145/KsuLateLoad)）→ 已安装模块走模块专属拉起适配器；新模块用 `ksud module install <zip>` 并解析 stdout → 回读进程/日志/`ksud module list`。
- 本机最少拉起：zygisksu → 后台跑 `late-load.sh`、重启 Zygote、确认注入；zygisk_vector → init namespace 起 vectord、等 system_server 注入、force-stop 目标 App；KernelSU-Tuner/FreePPS → 跑各自 service/apply/action，不重启 Zygote。完整命令见[本机热重启方案](</root/workspace/临时root-LSPosed-热重启方案.md>)。
- 回滚/卸载是写 `disable`/`remove` 标记，通常下次 boot 生效，不能承诺立即回滚；保留旧版 ZIP 与恢复脚本。
- **不承诺**：所有模块免重启；Zygisk/Xposed 零重启；initrc/preinit 在 late-load 可用；热启动模块是官方机制；Shizuku 可提权/装模块；Zygote 重启或软重启一定成功；冷重启后 root/模块仍在；回滚即时生效。
