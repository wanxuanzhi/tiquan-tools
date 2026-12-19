# 夜间调研：临时 Root / 模块管理里还有哪些组件值得独立实现

- 调研时间：2026-12-19 凌晨（Asia/Shanghai），文件名为 lead 指定的 `0100`。
- 范围：RescueX、ZAMR/ZAMRM、Veyra Root、InfinityLock、HOneClick、KsuLateLoad、RootMyVivo，并补充 Universal Recovery Manager、VD-Backup。
- 方法：只读查看官方 GitHub 仓库、README、LICENSE、Release 页面，以及本工作区已有报告和源码；没有安装 APK、没有操作手机/模拟器、没有运行 exploit、没有改源码。
- 工作区快照：约 00:17。此时 `DiagnosticsSummary.java` 和 `ModuleInstaller.java` 已由其他并行工作加入。报告中的“已有能力”以这批文件为准，不把它们再当成本轮从零实现项。
- 版本和许可证以 2026-12-19 页面核对为准；不是法律意见。

## 0. 先给结论

1. **RescueX 真正值得搬的是“有主事务的恢复”和只读预览（DRY_RUN/`--apply`），不是把一个自动救砖模块搬进 APK。** 普通 App 只能在 `BOOT_COMPLETED` 后运行，真 bootloop 时根本没有机会执行；没有早于系统的常驻守护，就不存在“自动禁用问题模块并恢复系统”。本夜不建议把“自动救砖”写进产品承诺。
2. **当前最值得立即补的是模块快照语义。** 现有 `MainActivity` 的备份只有 `id + enabled`，恢复时遍历整份快照直接写 disable 标记；更关键的是 `confirmToggle()` 在用户每次切换模块前调用 `saveModuleStateBackup()`，会覆盖上一次手工备份。这样既没有版本/摘要校验，也没有“哪些改动是本应用做的”的事务归属。
3. **ZAMR/ZAMRM 的若干工程行为值得借：** 读 `updateJson` 比较 `versionCode`、只读更新检查、动作/输出、备份轮换、安装前兼容性检查、下载哈希/SHA-256 校验、离线缓存。它们的高价值部分大多是**用户明确点击后的只读检查或显式操作**；不应借的是后台自动 Root 备份、自动更新/安装、自动恢复模块和 WebUI 桥接面。
4. **Veyra 的“证据优先/支持包”方向已经被本应用部分实现。** 00:17 已有 `DiagnosticsSummary.collect()` 汇总设备、Shizuku、直接 su、Root 管理器、引擎账本、启动历史、模块列表和工具箱状态。候选里不再重复“做一个诊断摘要”，只保留“状态分级与来源证据增量”。
5. **本夜建议前三：**
   - **P1：事务型模块快照 2.0**（手工快照与自动撤销分离、摘要/版本校验、恢复预览、只撤销本应用写过的自动事务）。
   - **P2：启动风暴提示 + 快照差异**（扩展 `BootHistory`；只提示与展示差异，不自动写模块、不自动重启）。
   - **P3：模块更新只读检查 + 来源域名变更提示**（显式点击，`updateJson` / `versionCode`，不下载、不安装、不轮询）。

> 自动救砖、模块 WebUI、action.sh 自动执行、模块数据自动备份/恢复、下载并安装更新都放进“暂缓/不做”，理由见 §3 和 §5。

---

## 1. 当前应用现状核对（00:17 左右）

| 能力 | 现状 | 与本轮候选的关系 |
|---|---|---|
| 启动历史 | [`BootHistory.java`](/root/workspace/rootapk/src/com/dsh/perf/root/BootHistory.java) 记录 boot_id、wall、bootCount、uptime，保留 20 条；[`BootReceiver.java`](/root/workspace/rootapk/src/com/dsh/perf/root/BootReceiver.java) 只在 `BOOT_COMPLETED` / `LOCKED_BOOT_COMPLETED` 后记录，不做开机自动 Root | P2 的直接落点；只能看到“成功启动”，看不到启动失败的 boot |
| 模块状态备份 | [`MainActivity.java`](/root/workspace/rootapk/src/com/dsh/perf/root/MainActivity.java#L1788-L1915) 只保存 `id/enabled`；恢复时逐个写 disable 标记、跳过 `zygisksu`/`zygisk_vector`；`confirmToggle()` 在切换前自动调用保存 | P1 的直接落点；现有语义会覆盖手工备份，也缺少版本/事务归属 |
| Root/Shizuku 通道 | [`RootBridge.java`](/root/workspace/rootapk/src/com/dsh/perf/root/RootBridge.java#L142-L240) 顺序为直接 su → 自建 daemon → Shizuku shell su；`ShizukuBridge` 另有 probe 与受限脚本通道 | 所有需要读取/修改 `/data/adb` 的候选都受它约束 |
| 模块审计/安装 | `ModuleSafety` + `ModuleProbe` 做 ZIP 预检和快照；00:16 左右新增 [`ModuleInstaller.java`](/root/workspace/rootapk/src/com/dsh/perf/root/ModuleInstaller.java) 通过 ksud 安装 | 不要重复做 ZIP 预检/安装；更新、action、WebUI、数据备份仍是空白 |
| 诊断摘要 | 00:17 左右新增 [`DiagnosticsSummary.java`](/root/workspace/rootapk/src/com/dsh/perf/root/DiagnosticsSummary.java)，Toolbox 已入口；不联网、可复制 | Veyra 证据包的“第一版”已经存在；C6 降级为增量改进项 |
| 方案索引 | `SchemeIndex` 当前从上游可变 `main` 拉 Markdown，raw 失败后依次走 jsDelivr、GitHub Contents API，再回退缓存/内置快照 | C8 的落点；已有回退，缺 commit/摘要等来源证据 |
| 运行账本 | `MainActivity` 已有 `engine_state`、`engine_attempts`、boot_id、开始/结束时间、`INTERRUPTED` 判定和退出码说明 | C7 已有大半，只缺“失败后的再确认/冷却”策略 |
| 工具箱 | 已有系统属性、电池、温度、启动信息、应用、日志抓取/分享、APK 安装助手、诊断摘要 | 可承载证据展示，不需要新权限 |

---

## 2. 项目速览：许可证与可借边界

| 项目（页面核对） | 许可证 | 值得借 | 不搬 / 高风险 |
|---|---|---|---|
| [RescueX](https://github.com/jiayuxuan123/RescueX) v3.5.11 | **MIT** | 连续重启阈值、开机超时、三级渐进救援、白名单、已知良好模块、快照、**跨 Root 事务归属恢复**、默认 `DRY_RUN=true`、CLI 只读命令默认不改状态 | 早启动 shell/守护、自动禁用与重启、WebUI 脚本、OTA 识别脚本；普通 APK 不具备它的执行时机 |
| [ZAMR · Module Manager](https://github.com/zelect0r/zamr-app) v0.1.11 / [ZAMRM](https://github.com/zelect0r/zamrm) v0.6.0 | **Apache-2.0**（App）；仓库内各模块另有各自许可证，例如有 GPL-3.0 模块 | 安装/更新/卸载、`action.sh` 按钮与输出、WebUI、SHA-256、RSA/SHA-256 签名 feed、兼容性检查、多选、显式备份/恢复、备份轮换、离线缓存、`updateJson` 检查 | 后台周备、自动安装/更新、自动重启、3 次 boot 后自动恢复全部模块、直接复制 WebUI 资产；模块 ZIP 的许可证不能随 App 的 Apache-2.0 一起带走 |
| [Veyra Root](https://github.com/ctrl-mietze/Veyra) v2.0.0 | **Apache-2.0**（上游 Root My Galaxy Next 等另有 NOTICE） | 只认实际 UID 0 的证据、区分管理器已安装与本应用有 su、Root 状态分级、支持包/证据报告、精确 boot/kernel 证据、分析-only 明确拒绝 | 反篡改/调试检测、ReleaseGuard、权限代理、强制更新、payload 与 exploit；这些超出模块管理范围 |
| [InfinityLock](https://github.com/kailashrs/infinitylock-app) v1.1.0-rc.10 | **Apache-2.0** | 设备型号 + 固件版本 + 完整内核三元组精确门禁、每 boot 一次尝试、尝试状态、失败可能 crash/restart 的明确说明、残留清理、禁止写受保护分区、可选 Diagnostics | Vivo X200 Ultra 专属 exploit、payload、临时 shell、自动开机 Root、内部函数绑定；不要把这个机型验证模型泛化成通用承诺 |
| [HOneClick](https://github.com/superboyyy/HOneClick)（2026-12-09 仓库状态） | **MIT**（仅原创部分）；第三方组件与 exploit 上游另有许可/部分无明确许可 | 完整 `uname -r` 精确匹配表、多管理器选择、主应用不申请 `INTERNET`、运行进度和日志、5–10 分钟上限、应用内不提供软重启 | 漏洞链、原生 helper、管理器 APK 资产、CVE 代码；其第三方/漏洞代码不能重新表述为 MIT |
| [KsuLateLoad](https://github.com/NanoTurtle1145/KsuLateLoad) v1.2 | **MIT**；Shizuku API 为 Apache-2.0 | 已有临时 Root/helper + ksud 才允许 late-load；检查 `shell uid=2000`、helper root、ksud 存在、`kernelsu ... Live` 与 SELinux；App 本身不含 exploit | helper、ksud、kernel module；不要把 late-load 按钮做成无条件可用，也不要重复加载 |
| [RootMyVivo](https://github.com/zenyxx-xd/RootMyVivo) v1.5.6 | **无 LICENSE（无许可证即不能复制代码/资源/字符串）** | 设备/内核/KMI 检测、payload 目录、实时日志、运行历史、支持设备页、实际 `su` 输出校验、失败文案 | 整段/片段代码、UI 资源、payload、自动开机 Root、管理器自动安装；只可借鉴产品设计并独立实现 |
| [Universal Recovery Manager](https://github.com/arash25363/Universal-Recovery-Manager) v1.3.1（补充） | **MIT** | 恢复分区检测、镜像备份、镜像校验、回读 SHA-256 的流程；备份前的边界提示 | 刷 recovery、写分区、设备专属分区名；本应用不做分区写操作 |
| [VD-Backup](https://github.com/VD171/VD-Backup)（补充） | **AGPL-3.0-or-later** | 显式备份、备份轮换、导入/恢复前校验的产品思路 | 不复制代码（强 copyleft）；不做全量 App 数据备份/Root WebUI 数据备份，避免凭据、用户数据和存储膨胀 |

---

## 3. 候选特性评估

> 成本口径：纯 Java、无新依赖、无设备实测的前提下，S ≤ 0.5 天，M ≈ 0.5–1.5 天，L > 1.5 天；真机验证另计。
> 权限口径：只列本应用需要新增的 Android 权限；Root/Shizuku 授权状态单独说明。当前 App 没有 `QUERY_ALL_PACKAGES`、存储权限、`MANAGE_EXTERNAL_STORAGE`、悬浮窗等权限，不建议为此轮新增。

### C1. 事务型模块快照与撤销（建议 P1）

- **来源/许可：** [RescueX](https://github.com/jiayuxuan123/RescueX) 的快照与“跨 Root 救砖事务恢复”、[ZAMRM](https://github.com/zelect0r/zamrm) 的备份/恢复；MIT / Apache-2.0。只能独立实现同类数据结构和交互，不导入其早启动脚本或模块。
- **可借：** 快照记录模块标识、启用状态、`module.prop` 摘要、时间、boot_id、Root 通道；事务/撤销只处理“本应用确实写过”的条目；白名单只作为“默认不碰”，不是自动放行；修改前先展示差异并二次确认；默认只读预览。
- **不能抄：** RescueX 的自动救援判定和脚本；ZAMRM 的 WebUI、备份压缩实现、恢复流程代码；两侧都没有必要在本夜引入早启动守护。
- **需要的权限：** **无新增 Android 权限**。需要现有 Root 通道（直接 su / 自建 daemon / Shizuku shell su）才能读模块和写 disable；只有 Shizuku、没有 su 时不可用，只能看本机缓存。
- **可行性：**
  - 多机型：模块目录、disable 标记是 Magisk/KernelSU/APatch 的通用形态；但管理器安装路径、ksud 可用性不同，不能假设一种管理器。
  - 无 Root：仅展示既有快照/上次结果，明确“当前无法读取或恢复”。
  - Shizuku：ADB shell（uid 2000）通常读不到 `/data/adb/modules`；只有 shell 内 `su` 可用时才真正可用。
  - late-load：可以写标记，但通常要重启/重新加载才生效；冷重启后临时 Root 消失，自动恢复不可依赖。
- **成本：** S–M。
- **结论：** 直接实现。先把“手工快照永远不被自动覆盖”和“恢复前显示差异”做好，不做自动救砖。

### C2. 启动风暴提示与上次快照差异（建议 P2）

- **来源/许可：** [RescueX](https://github.com/jiayuxuan123/RescueX) 的连续重启阈值、已知良好模块、用户重启宽限；[ZAMRM](https://github.com/zelect0r/zamrm) 的 boot 计数保护；MIT / Apache-2.0。只借观测与提示设计，不借自动禁用/恢复。
- **可借：** 记录每次成功启动；在短时间多次启动时提醒；把当前模块与上一次用户标记/保存的快照比较，显示新增、消失、版本变化、启停变化；系统构建指纹变化时标注“可能是系统更新”，减少误报；把是否手动重启等判断交回用户。
- **不能抄：** RescueX 的自动救砖脚本、bootloop 检测逻辑（它运行在 Root 模块早启动阶段）；ZAMRM 的 safe-mode boot 计数自动恢复。
- **需要的权限：** **无新增**；复用现有 `RECEIVE_BOOT_COMPLETED`。读取模块和写快照仍需现有 Root/Shizuku+su。
- **可行性：**
  - 多机型：`BootHistory` 使用标准 boot_id、Settings.Global.boot_count、uptime；厂商可能没有 boot_count，现有代码已有派生回退。
  - 无 Root：只能展示启动次数/时间，不能读当前模块，不能给出模块差异；可显示上次保存的摘要。
  - Shizuku：同上，没有 su 时读不到模块目录。
  - late-load：只记录能成功启动后的历史；启动失败阶段通常根本没有任何本应用记录。
- **成本：** S–M。
- **结论：** 做“提示 + 差异 + 证据”，不做“自动修复”。必须把“无法检测未完成的启动”写进 UI 文案。

### C3. 模块更新只读检查与来源域名变更提示（建议 P3）

- **来源/许可：** [ZAMR](https://github.com/zelect0r/zamr-app) / [ZAMRM](https://github.com/zelect0r/zamrm) 的 `updateJson` 更新检测、第三方更新默认关闭；Apache-2.0。只借字段和交互，独立实现请求/解析。
- **可借：** 用户点某个模块后才读取它的 `updateJson`；读 `versionCode`/`version`/`zipUrl`/`changelog`；只比较版本、展示来源主机与更新说明；记录上次看到的来源主机，主机变了就高亮；不下载 ZIP、不自动安装。第三方更新开关默认关，符合 ZAMRM 的做法。
- **不能抄：** ZAMRM 的 feed 签名实现、下载/安装代码、更新通知/调度代码；不要引入 ZAMRM feed 作为本应用的可信来源，除非以后单独做公钥与信任模型。
- **需要的权限：** **无新增**；复用现有 `INTERNET`；读取模块需要现有 Root/Shizuku+su。
- **可行性：**
  - 多机型：`updateJson` 是模块生态的常见可选字段，但并非所有模块都有；无该字段就隐藏入口。
  - 无 Root：读不到模块元数据，无法检查。
  - Shizuku：没有 su 时只能看到管理器里已有的模块名，读不到 `module.prop` 的 `updateJson`，应禁用。
  - late-load：与更新检查无直接冲突；但不要把“已安装模块”当成“当前已生效”。
- **成本：** S–M。
- **结论：** 做只读检查即可。不接自动下载/安装，不轮询，不发通知；网络异常、字段缺失都按“未知”显示，不把失败当“已是最新”。

### C4. 模块 action.sh 受控入口 / 模块 WebUI

- **来源/许可：** [ZAMR](https://github.com/zelect0r/zamr-app) / [ZAMRM](https://github.com/zelect0r/zamrm) 的 Actions、WebUI、KSU/APatch bridge；Apache-2.0。
- **可借：** 只读展示“该模块有 action.sh / webroot”；action 执行前先显示模块、脚本摘要和审计结果，执行后保留有上限的输出，用户一次一确认；WebUI 如果做，必须把它当不可信内容，隔离 origin、避免把本应用能力暴露给任意 JS。
- **不能抄：** ZAMRM 的 WebUI bridge 代码、`WebViewAssetLoader` 页面注入、前端资源；action.sh 不代表安全，任何模块脚本都是 root 代码执行。
- **需要的权限：** **无新增**；Root 才能执行 action；WebUI 还需要 WebView（现有 `INTERNET`，但模块页面可能联网）。不建议新增 `QUERY_ALL_PACKAGES` 等权限。
- **可行性：**
  - 多机型：Magisk/KernelSU/APatch 的 action 语义、模块上下文和 WebUI 规范不完全一致；管理器不统一，所以“存在 action.sh”不等于可安全执行。
  - 无 Root：不可用。
  - Shizuku：只有 shell su 时才能访问模块；普通 Shizuku 不行。
  - late-load：action 依赖的环境/initrc/daemon 可能不存在；执行结果不能证明长期有效。
- **成本：** action 入口 S–M；WebUI L（还需要 WebView 安全审计与测试）。
- **结论：** 本夜暂缓。若后续做，先只做 action.sh 的“查看与审计入口”，WebUI 另立项。

### C5. 模块数据显式冷备、校验与恢复

- **来源/许可：** [ZAMRM](https://github.com/zelect0r/zamrm) 的模块数据 tar.gz、备份轮换、恢复；[VD-Backup](https://github.com/VD171/VD-Backup) 的全量数据备份（AGPL-3.0-or-later，仅作思路参考）。
- **可借：** 手工选择模块数据目录，打包前估算大小、排除日志/缓存/凭据类内容，生成后给出 SHA-256；轮换只保留最近几份；恢复前做清单/摘要核对和二次确认，先保留当前数据的回退副本；默认拒绝自动恢复。
- **不能抄：** ZAMRM 的自动周备/后台服务、恢复脚本；VD-Backup 的代码（AGPL）、数据库/凭据备份、WebUI。不要把 `tar.gz` 备份等同于“可救砖”。
- **需要的权限：** **无新增**；用 SAF 选择输出位置，不需要 `WRITE_EXTERNAL_STORAGE`；Root 读取模块数据。
- **可行性：**
  - 多机型：模块目录通用，但 `webroot`、`files`、模块自定义数据位置差异大；体积可能几十 MB 到数百 MB，必须设上限并显式选择。
  - 无 Root：不可用；Shizuku 只在 shell su 下可用。
  - late-load：部分模块的配置目录/挂载状态可能不是最终状态；备份的是磁盘文件，不代表包含当前所有运行期变化。
- **成本：** M–L。
- **结论：** 本轮不做。若以后实现，先做“清单/SHA-256 导出”，不要直接开放任意目录打包和恢复覆盖。

### C6. 证据优先的 Root / late-load 状态机与支持包增量

- **来源/许可：** [Veyra](https://github.com/ctrl-mietze/Veyra) 的 evidence-first、UID 0 验证与支持包；[InfinityLock](https://github.com/kailashrs/infinitylock-app) 的尝试状态、失败边界与 Diagnostics；[HOneClick](https://github.com/superboyyy/HOneClick) 的精确内核门禁；[KsuLateLoad](https://github.com/NanoTurtle1145/KsuLateLoad) 的前置/后置验证；[RootMyVivo](https://github.com/zenyxx-xd/RootMyVivo) 的真实 `su` 输出校验（无 LICENSE，只借思路）；许可证见 §2。
- **可借：** 把“管理器已安装”“应用没有 su”“shell su 可用”“临时 Root helper 存在”“KSU 模块已 Live”区分，不用一个布尔值代替；读不到就显示未知；把 KernelSU、SELinux、boot_id、最后尝试结果和模块摘要写入可复制的支持包；精确到完整内核/构建/固件时才允许执行。
- **不能抄：** 任何 exploit/loader 代码；Veyra 的防火墙、ReleaseGuard、反调试/反注入；InfinityLock 的机型门禁表不适用于其他机型；RootMyVivo 的自动 Root/管理器自动安装。
- **需要的权限：** **无新增**；`/proc/modules`、`/data/adb` 等读取依赖现有 Root/Shizuku 通道；不能用 `QUERY_ALL_PACKAGES` 硬扫管理器。
- **可行性：**
  - 多机型：证据字段和“未知”状态通用；不同厂商可能遮蔽 `/proc/modules`、boot reason、内核模块列表。
  - 无 Root：只能证明“本应用不能获得 su”，不能证明设备未 Root；管理器存在也不代表该设备已 Root。
  - Shizuku：可证明 shell uid 和应用可见性；不能把 Shizuku 已授权当 Root。
  - late-load：只对当前 boot 有效；重启后状态全部需要重新验证。
- **成本：** S–M；但 **基础部分已完成**（`DiagnosticsSummary`）。下一步若做，只做“状态字段补齐 + 支持包中的方案来源/上次运行证据”，不要重写。
- **结论：** 作为增量候选，不是本夜主候选。

### C7. 每 boot 尝试预算与失败后的再确认

- **来源/许可：** [InfinityLock](https://github.com/kailashrs/infinitylock-app) 的每 boot 一次尝试，[HOneClick](https://github.com/superboyyy/HOneClick) 的失败后不要立即重试，[KsuLateLoad](https://github.com/NanoTurtle1145/KsuLateLoad) 的仅当前 boot，[RescueX](https://github.com/jiayuxuan123/RescueX) 的用户重启宽限；Apache-2.0 / MIT。
- **可借：** 把 boot_id、尝试次数、最后结果、是否中断写入持久账本；同一 boot 失败/中断后再次运行时，先显示上次结果，要求重新确认；如果上游明确说“失败后必须重启”，界面应给出冷重启建议；不自动重试，不后台 Root。对不同引擎要分别定义策略，不能把一个竞态的“一次机会”硬套到全部路径。
- **不能抄：** InfinityLock 的 reservation/临时文件机制、HOneClick 的 98260 失败时序、KsuLateLoad 的 helper 调用；这些都与具体漏洞绑定。
- **需要的权限：** **无新增**；现有 `BOOT_COMPLETED` 与本地存储即可。
- **可行性：** 多机型只依赖 boot_id；无 Root/未运行引擎时只展示历史；Shizuku 本身不触发尝试；late-load 下一个 boot 预算更重要。注意 `engine_attempts` 只覆盖当前 `MainActivity` 的流程，不能替代所有外部加载器的计数。
- **成本：** S；当前 `engine_state`/`engine_attempts` 已完成大半。
- **结论：** 建议作为 P1 的附带小改（失败后再确认、文案提示），不做硬性“一次即禁”。

### C8. 方案源固定、内容摘要与镜像一致性

- **来源/许可：** [Veyra](https://github.com/ctrl-mietze/Veyra) 的证据记录、[ZAMRM](https://github.com/zelect0r/zamrm) 的签名 feed/校验思路，以及本应用 [`SchemeIndex`](/root/workspace/rootapk/src/com/dsh/perf/root/SchemeIndex.java) 现有的 raw → jsDelivr → GitHub Contents API → 缓存/内置快照回退；Apache-2.0 / MIT。
- **可借：** 把方案数据抓取固定到上游 commit（或记录本次解析时的 commit/ETag/SHA-256）；展示 fetch source、镜像、解析时间和内容摘要；多个镜像返回内容不一致时拒绝替换“已验证缓存”，回到内置快照；刷新失败不影响已显示数据。这是“证据化”，不是“签名”。
- **不能抄：** ZAMRM 的 RSA 签名验证代码、证书 pinning、feed 结构；Veyra 的 ReleaseGuard/签名身份 pinning；没有私钥信任模型时不要写“已签名/可信”。
- **需要的权限：** **无新增**；只用现有 `INTERNET`。
- **可行性：** 多机型/无 Root/Shizuku/late-load 均不影响方案读取；但这不解决模块权限。注意 raw `main` 可变；commit/内容摘要只是溯源，不能证明上游未被攻陷。
- **成本：** M。上一份 `temp-root-feature-survey.md` 已提出过同类建议，当前 `SchemeIndex.Result` 仍只有 `fromCache/refreshed/updatedAt/error`，未带来源/commit/摘要。
- **结论：** 安全性上有价值，但这不是模块管理功能；本夜不做，列为后续“来源证据”专项。

---

## 4. 本夜建议优先 3 项及最小实现方案

### P1（最高优先级）：事务型模块快照 2.0

**解决的现存问题**

- `confirmToggle()` 在切换前自动 `saveModuleStateBackup()`，会悄悄覆盖用户上次备份；这会让“应急备份”失去时间点意义。
- 现有恢复只凭 `id + enabled` 写入所有条目，无法发现模块版本、`module.prop`、用户手工操作的变化，也无法判断哪些是应用自己造成的。
- 只保存开关状态本身没问题，但需要把“手工快照”“自动撤销事务”“自动重启恢复”三件事分开。

**最小改动范围**

1. 在 `MainActivity` 现有备份结构上升级 schema（建议 version=2），快照包含：`takenAt`、`bootId`、`rootChannel`、每个模块的 `id/enabled/name/version/modulePropTextSha256`；模块缺失与读取失败分开记录。
2. **不要把手工备份继续当自动撤销用。** `saveModuleStateBackup()` 只用于用户点“备份当前开关”；`confirmToggle()` 改存到单独的“操作前自动快照/撤销事务”，至少包含 `{id, before, after, at, bootId}`。如果时间有限，最低限度要做到“切换不会覆盖手工备份”。
3. 恢复前先做差异预览：仅列出快照中存在且当前仍存在的模块；`module.prop` 摘要变化、模块不存在、Root 不可用、受保护模块分别标记并跳过/默认不勾选；用户确认后才写入。备选方案是给“撤销本应用最后一次切换”一个独立按钮，它只处理事务里记录的那个模块，不再遍历整份快照。
4. 不自动在下次启动恢复。没有 Root 时显示上次快照和“当前无法恢复”，不显示可点击的恢复按钮。
5. 测试：快照往返、旧 schema 兼容、自动撤销只包含本应用写入、受保护模块跳过、摘要变化/模块消失不写入、无 Root 时无写动作。可以放 `test/module` 或 `test/root` 的纯 JVM 用例里。

**验收标准**

- 任意次数的开关切换不会再覆盖用户手工快照。
- 恢复前的确认文本能列出“将改 N 个、跳过 M 个（原因）”。
- 任何自动/撤销路径都不会触碰非本应用写入的模块或受保护模块。
- 不新增 Android 权限，不读模块文件正文，不自动重启。

**建议落点**：先把 `ModuleStateSnapshot` 做成纯 Java 数据结构/差异函数；`MainActivity` 只负责采集、预览与确认；`RootBridge` 继续做唯一的 disable 写入通道。成本约 0.5 天。

### P2：启动风暴提示 + 上次快照差异

**最小改动范围**

1. 扩展 `BootHistory` 记录：保存 `Build.FINGERPRINT` 摘要（或必要构建字段）、Root 通道/是否读取到模块、`lastSnapshotAt` 等可选字段。不能记录 token/序列号/账号。
2. 在 App 打开时做**纯本地**判断：最近窗口（建议先用“3 次启动 / 20 分钟内”，并在 UI 上说明是提醒不是诊断）出现多次新 boot；若相邻启动的构建指纹不同，标注“可能是系统/OTA 更新”。不要使用“必然 bootloop”的措辞，也不要把 `bootCount` 厂商差异当唯一依据。
3. 发现疑似启动风暴时，卡片展示：最近启动时间、当前 boot_id 是否已记录、构建指纹是否变化、当前模块与“最近一次用户手工快照”的差异。构建变化时单独提示“可能是系统/OTA 更新，不能据此断定模块问题”。
4. 提供按钮：查看启动历史、查看/保存模块快照（复用 P1）、生成诊断摘要（复用 Toolbox 的 `DiagnosticsSummary`）。**不提供**“自动停用所有模块”“自动重启”“下次启动自动恢复”。
5. `BootReceiver` 保持只记录、不自动 Root、不联网。没有 Root 时只展示可用的启动历史，不伪造模块差异。
6. 测试：时间窗/次数阈值、boot_id 去重、构建变化提示、无 Root 降级、不会触发任何模块写操作。

**验收标准**

- 不新增权限，不引入后台常驻/轮询，不在启动时写模块。
- 任意提示都能回到“用户查看”和“手工快照”两个动作。
- UI 明确写“只看到成功启动的记录；真正卡在开机阶段的故障无法由本应用发现”。
- 功能不依赖 Shizuku；模块读取需要现有 Root/Shizuku+su，不存在时降级。

**建议落点**：`BootHistory` 增加 `buildFingerprint` 等字段；`MainActivity` 启动时显示一次性横幅；不新增 Activity/服务。成本约 0.5 天。

### P3：模块更新只读检查与来源域名变更提示

**最小改动范围**

1. 读取已安装模块的 `module.prop`（现有 `ModuleProbe`/`ModuleSafety` 快照已有 props），仅当存在 `updateJson` 时显示“检查更新（只读）”。无该字段不显示入口。
2. 用户点击后，后台线程请求该 URL：只允许 HTTPS（延续 `UrlPolicy`），限制响应体（例如 256 KiB）、超时（例如 8 秒）；若现有 `Net` 自动跟随重定向，需要校验最终 URL 仍满足 HTTPS 策略。请求不带凭据、不带 Cookie，不把 URL 参数中的内容记录到日志。
3. 解析 JSON 的 `version`、`versionCode`、`zipUrl`、`changelog`；与本地 `module.prop` 的版本比较。字段缺失/类型不对/无法比较时明确显示“无法判断”。只展示；**不请求 `zipUrl`，不校验 ZIP，不下载，不安装，不弹出安装器**。
4. 在本地保存“最近一次检查的 host + version”用于显示来源域名变更；首次没有历史就不警告。更新说明只展示截断文本，不渲染 HTML。
5. 不加后台轮询、通知、WorkManager/定时任务；不批量检查全部模块。保持“用户点一个、检查一个”。
6. 测试：JSON 解析、数字/字符串版本、缺失字段、HTTPS/重定向拒绝、响应上限、域名变化提示；网络失败不显示“已是最新”。

**验收标准**

- 不新增权限，不自动下载/安装/重启，不把外部 JSON 当可信代码。
- 无 Root 或只有普通 Shizuku 时入口不可用，并说明需要 Root/Shizuku shell su 读取模块。
- 屏幕明确显示“来源主机”和“本地版本 → 远端版本”，不展示虚假的“已验证更新”。

**建议落点**：新增纯 Java `ModuleUpdateCheck`（解析/比较/结果模型）与 `MainActivity` 的模块卡入口；网络只走现有 `Net`/`UrlPolicy`。成本约 0.5–1 天。

### 本夜附带小改（可选）：失败后再确认

`MainActivity` 已有 `engine_state`/`engine_attempts`。如果时间允许，在再次运行同一引擎前，把“上次结果 + 本次开机已尝试次数”放到确认框；`FAILED/INTERRUPTED/UNVERIFIED` 后必须二次确认，文案优先建议“冷重启后重试”，不自动重试。不要直接把“每 boot 只能一次”设为全局硬限制——InfinityLock/HOneClick 的结论与其特定漏洞链绑定，不能无依据套到本应用所有路径。成本约 1 小时内。

---

## 5. 本夜不做、以后也要谨慎

1. **自动救砖 / 自动禁用非白名单模块 / 自动重启**：普通 APK 无法在 `BOOT_COMPLETED` 之前运行；做它需要早启动 Root 模块/守护，属于新的持久特权组件，和当前“仅当前 boot 临时 Root、冷重启丢失、所有高风险操作用户确认”的边界冲突。RescueX 的合理性来自它是 Magisk/KSU/APatch 模块，不是普通 App。
2. **模块 WebUI**：需要 WebViewAssetLoader + 虚拟 origin + `ksu` JS bridge，等于把模块页面放进本应用进程内；任意模块页面都是不可信代码。成本 L，且一旦做要单独做安全设计和测试。
3. **自动执行 action.sh / 自动热加载**：action.sh 是 root 脚本；当前只有 static audit 与用户手工流程。本夜最多做“存在性/审计摘要展示”，不要自动执行。任何外部模块脚本都不能因“来自 GitHub”而视为可信。
4. **自动模块更新、后台下载/安装、自动恢复全部模块**：ZAMRM/ZAMR 的产品能力是面向 root 模块管理器的强功能，它们有更完整的 root 生命周期、WebUI、更新和权限假设；本应用应继续保持“审计后由用户触发 ksud”。不要引入静默自动提权/自动安装。
5. **模块数据自动周备与自动恢复**：会涉及账号/token/数据库等敏感数据，且需要后台 Root；本应用没有开机服务。最多做显式导出、大小上限和 SHA-256。
6. **刷 recovery/分区、Samsung Odin、OEM 专属节点、厂商升级拦截**：Universal Recovery Manager 的镜像备份/回读 SHA 模式可借鉴，但分区刷写属于破坏性、厂商/分区布局专属功能，不符合当前定位。
7. **InfinityLock/HOneClick/RootMyVivo 的 exploit、helper、payload、管理器自动安装、自动开机 Root**：只借门禁、证据、失败状态与清理思路，不搬攻击链；RootMyVivo 没有许可证，连其代码片段/资源/字符串都不能用。
8. **Shizuku 万能化**：普通 Shizuku 是 shell uid 2000，不等于 Root；只有 shell 内存在可用 `su` 时才能读写 `/data/adb`。新功能不得暗示“装了 Shizuku 就一定能读模块”。不要自动申请/升级 Shizuku/权限，不要新增 `QUERY_ALL_PACKAGES`、外部存储、悬浮窗等权限；若要做查看器/导出，优先 SAF。

---

## 6. 多机型 / 无 Root / Shizuku / late-load 的通用硬边界

- **多机型：** 只用标准 Android API、标准 `/data/adb/modules` 语义、完整 `uname -r`；不引入小米/荣耀/vivo/三星专属节点或包名。Magisk、KernelSU（及变体）、APatch 的模块路径、ksud/apd 可用性、管理器授权界面不同，读取失败时显示“不可用/未知”，不要回退成“无模块/已停用”。
- **无 Root：** Root 类候选只能展示缓存/历史；不能写 disable、读模块文件或执行 action。不能把“没有检测到 Root”写成“设备未 Root”。
- **普通 Shizuku：** 提供 shell uid 和受限读能力；没有 shell su 时不能读 `/data/adb`，也不是 Root。不要把 Shizuku 授权当 Root。
- **late-load：** 无 initrc 注入、无 preinit、无安全模式检测、无内核日志捕获；冷重启后临时 Root/KSU/daemon 消失。模块 disable 标记通常下次重启才生效，不能承诺即时回滚或自动恢复。
- **执行时机：** `BOOT_COMPLETED`/`LOCKED_BOOT_COMPLETED` 都在系统启动之后；App 没有能力感知未完成的启动。任何“启动风暴”提示都是事后证据，不是救砖。
- **备份边界：** 记录 disable 标记不等于备份模块文件；记录模块安全状态不等于能恢复系统；模块数据备份也不能替代救砖/刷机方案。

---

## 7. 来源与复核入口

- RescueX：[仓库](https://github.com/jiayuxuan123/RescueX)、[v3.5.11 Release](https://github.com/jiayuxuan123/RescueX/releases/tag/v3.5.11)、[MIT LICENSE](https://github.com/jiayuxuan123/RescueX/blob/main/LICENSE)。
- ZAMR / ZAMRM：[ZAMR App](https://github.com/zelect0r/zamr-app)、[ZAMRM](https://github.com/zelect0r/zamrm)、[ZAMR 仓库主页（Apache-2.0 声明）](https://github.com/zelect0r/zamr-app)。具体模块 ZIP 的许可证以各模块仓库为准。
- Veyra：[仓库](https://github.com/ctrl-mietze/Veyra)、[Apache-2.0 LICENSE](https://github.com/ctrl-mietze/Veyra/blob/main/LICENSE)、[NOTICE](https://github.com/ctrl-mietze/Veyra/blob/main/NOTICE)。
- InfinityLock：[仓库](https://github.com/kailashrs/infinitylock-app)、[v1.1.0-rc.10 Release](https://github.com/kailashrs/infinitylock-app/releases/tag/v1.1.0-rc.10)、[Apache-2.0 LICENSE](https://github.com/kailashrs/infinitylock-app/blob/main/LICENSE)。
- HOneClick：[仓库](https://github.com/superboyyy/HOneClick)、[许可证声明（原创 MIT，第三方/exploit 不重新授权）](https://github.com/superboyyy/HOneClick#许可证)。
- KsuLateLoad：[仓库](https://github.com/NanoTurtle1145/KsuLateLoad)、[LICENSE](https://github.com/NanoTurtle1145/KsuLateLoad/blob/main/LICENSE)、[CORRECTIONS](https://github.com/NanoTurtle1145/KsuLateLoad/blob/main/CORRECTIONS.md)。
- RootMyVivo：[仓库](https://github.com/zenyxx-xd/RootMyVivo)。**无 LICENSE，仅借鉴设计。**
- Universal Recovery Manager：[仓库](https://github.com/arash25363/Universal-Recovery-Manager)。
- VD-Backup：[仓库](https://github.com/VD171/VD-Backup)。
- 本工作区前序研究：`reports/temp-root-feature-survey.md`、`reports/module-safety.md`、`reports/hot-modules-research.md`（只读引用；本报告不重复其结论）。

**一句话给后续实现：** 先把“手工快照、自动撤销、重启提示”三件事做扎实，并把“快照只恢复状态、App 无法自动救砖”写在界面上；更新检查可以增加，但永远不要自动下载、自动安装或自动执行模块。
