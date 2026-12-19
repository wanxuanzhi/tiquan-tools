# 提权tools（com.dsh.perf.root）0.35.2

> 📦 **下载**：<https://wanxuanzhi.github.io/tiquan-tools/> · [直接下载 APK](https://github.com/wanxuanzhi/tiquan-tools/releases/download/v0.35.2/root.apk)

独立的 Root/模块管理应用，不修改也不替代原来的“调频”。目标是把设备识别、工具箱、临时 Root 引擎、当前开机的自建 Root 通道、模块兼容/安全审计、有序热启动、运行账本和方案索引做成一个入口。高风险操作都需要用户主动点击；不保证任何机型成功，也不保证不变砖。

当前是 0.35.2 小版本：只解决“会话伪装实验功能无启用入口、便捷性差”。保留 0.35.1 的英文资源、权限引导、后台隔离与回滚成果；新增引擎中心顶部“实验性能力（极客模式）”总闸、4 张会话伪装卡、详情抽屉、可点击 Snackbar、控制台角标与关键词搜索直达。真实“新手机只装本 APK”的完整链路仍需逐项真机验证。

> 0.35.0 及更早章节是历史记录；其中“旧工具页完整英文未补齐”“App 引擎未在最终 APK 上做整链真机写入”已在 0.35.1 收口。

## 0.35.2：实验性能力总闸与会话伪装卡入口

- **顶部总闸**：引擎中心顶部增加“实验性能力（极客模式）”总开关，默认关闭；开启需先通过 `GlassSheet` 风险确认并向右滑动确认，提示仅限会话级/私有 mount namespace/白名单目录/本地检查或模拟，不承诺冷启动持久化、不全局修改 SELinux、不改本应用自身权限。总闸旁显示“已启用 x/4”，并提供“一键全部停用并清理还原”（滑动确认后恢复所有临时属性/私有挂载并核验）。
- **4 张会话伪装卡**：`overlay_session`（会话挂载 / OverlayFS）、`prop_spoof`（ro.* 属性伪装）、`selinux_session`（SELinux 策略微调，仅检查）、`anti_detect`（反检测自检，本地）。状态文案区分“未启用·实验 / 已启用·实验 / 只读·检查”；每卡有开关，点卡进入毛玻璃抽屉查看作用域、前置条件、动作、快照/回滚与当前会话状态，并可启用、停用清理或打开完整会话面板。无 Root/无载体/未匹配 profile 时置灰并显示原因。
- **门禁与 Snackbar 跳转**：总闸未开时点击启用不直接写入，而是弹出带“前往启用”动作的毛玻璃 Snackbar；点击后先完成总闸滑动确认，再继续该项的启用滑动确认。所有写入复用 v0.30.1 `SessionSpoofManager` 快照/回读/失败回滚/退出或超时恢复；SELinux 仍只做本地语法检查，不 apply 全局策略。
- **便捷性**：控制台首页与引擎页显示“实验已开 x/4”角标，点按直达引擎中心总闸；引擎中心与设置页搜索支持 `OverlayFS`、`属性伪装`、`反检测`、`SELinux`、`实验` 关键词直达对应总闸/卡片抽屉。启用/停用带触感反馈与统一毛玻璃 Snackbar。
- **测试**：新增 `test/experimental/run.sh`（纯 JVM，默认关闭、4 卡状态文案、门禁决策、Snackbar 跳转路由、搜索直达），接入 `build.sh`。真机冒烟：总闸开启→单卡启用→停用→清理还原；设置/引擎页无截断、无测试残留。详见 `reports/qa-static-0.35.2.md` 与验证记录。
- **边界不变**：持久化执行器仍无冷启动载体（Dry-Run）；SELinux 只检查不 apply；不批量修改第三方应用权限；不重启设备。

## 0.35.1：全应用英文资源、App 引擎受控整链复核与权限受限闭环

### 全应用英文资源（旧工具页不再回落中文）

- 新增 `assets/i18n/en.json`：当前源码全部 5131 个含中文的字符串字面量均有英文条目（0 缺失）；全部英文值不含汉字。资源覆盖旧工具页正文、结果/错误消息、对话框、Toast/Snackbar、列表项和无障碍文本。
- 统一界面入口：`Ui` 使用 `LTextView` / `LButton` / `LCheckBox` / `LEditText`；`GlassSheet.Builder` 本地化标题、正文、列表项与按钮；`Ui.toast`、`GlassSnackbar` 同样走 `En.t`。直接创建原生文本控件会被静态 QA 拒绝。
- `PhraseCatalog` 支持整句命中和动态拼接消息的最长中文片段替换；只有原本含中文的界面串会被处理，路径、包名、命令、版本号和用户/系统载荷保持原文。原有 `I18n.t` 双语入口继续作为显式覆盖。
- 根据真机 135% 字号复核修复实际截断：工具箱卡片标题、指标和状态从单行省略改为可换行（3/2/3 行上限）；`GlassSheet` 标题和底部按钮允许换行。英文 135% + 高对比 + 纯黑 OLED 的设置页、主题页和工具箱截图见 `reports/0.35.1-visual/`。
- 设置页/主题页不再声明“旧工具页仍为中文”。语言切换仍由 `ThemeSettings`/`LanguagePolicy` 归一化，英文模式下全应用文案读取英文资源。
- 边界：系统命令/终端输出、用户输入、日志与第三方载荷是数据，不保证全部变成英文，也不修改数据本身；界面 chrome、按钮、提示和本应用自己的结果文案不回落中文。

### 最终 APK 的 App 引擎受控真机复核（私有命名空间）

- 新增 `CapabilityVerifyMain`（不注册为 Activity/Service/Receiver，只供 root 验证脚本调用）和 `tools/device/app_engine_capability_verify.sh`、`tools/app_engine_verify.sh`、`tools/compare_engine_isolation.py`。
- 设备脚本以 root 在 `unshare -m` + `mount --make-rprivate /` 的私有挂载命名空间内，用 `app_process` 从“已安装的最终 APK”加载上述类，调用与界面相同的 `CapabilityPack` / `CapabilityExecutor` / `AppliedPack`。这不是 App UID 的 UI 进程；它是最终 APK 的引擎代码在 root 私有命名空间中执行。脚本不启动 UI，不改 App 偏好/权限，不执行 `pm grant/revoke`，不写全局 hosts。
- 两条受控链：`hosts.add` 和 `mount.bind`，每项核验执行前快照（snapshot 0700、hosts.orig 0600）、写入回读、固定阶段逆序回滚、hosts SHA-256/mode/owner/SELinux context 与源文件标签/模式基线；退出后清理测试目录。
- 最终 APK（SHA-256 `0eb8b7286de2545517388a020e70c9e3eff7e39c0ad6a2d16c526c3acc36ff4e`）真机结果：`reports/app-engine-verify/20261219-192715/summary.md`，**PASS**；与后台隔离脚本的 hosts 基线、回滚恢复、无挂载残留和全局完整性对比为 **PASS**（同目录 `comparison-with-isolation.md`）。
- 边界：验证入口需要 root；运行身份不是 App UID。它证明最终 APK 内的引擎逻辑与快照/回滚链路，不证明 App 前台 UI 在普通 UID 下的同一操作；后者仍由 JVM 用例和既有隔离脚本分层覆盖。`app_process` 依赖设备已有的 Android runtime；失败时安全退出，不伪造 PASS。

### 权限引导、权限受限与拒绝分支

- 悬浮窗未授权时，安全与清理页的入口显示“权限受限：需要悬浮窗权限”并引导去系统设置；从系统设置返回仍无权限时，`consumePendingDenied` 消费待启用标记并显示“权限受限：未授予悬浮窗权限”，不再静默停住。实际测试中打开系统悬浮窗权限页；MIUI 系统页的开关对脚本点击未改变 AppOps（记录为系统限制），因此以系统 AppOps 临时 `allow` 做功能验证，返回后悬浮球自动开启、状态行刷新；长按、上滑均打开快捷控制中心，“清理并退出”只进入滑动确认页且未执行清理；测试后恢复 `SYSTEM_ALERT_WINDOW=ignore` 和关闭悬浮球。此结果不冒充“用户手动点系统开关已通过”。
- 通知权限缺失时，状态通知与自动化页均显示“权限受限：需要通知权限/未授予”并给出设置入口。自动化权限受限分支通过受控撤销 `POST_NOTIFICATIONS` 运行时权限后触发验证，随后恢复 `granted`；自动化实际调度写入未在本轮执行。
- 自动化/能力包自身权限仍遵守“不批量修改真实第三方应用”：AppOps 拒绝 `pm grant` 时先写入的 hosts 自动回滚由 JVM 假执行器覆盖；权限条目缺失在写入前拒绝由 JVM 覆盖。真实第三方授权成功路径仍标“需真实目标包单测”。

### 本轮明确未做/高风险未验证

- bootloop / early boot、重启后挂载残留、其它进程 namespace 观测、真实 AppOps 破坏性分支：继续只做后台隔离/JVM，不真机触发。
- 第三方真实 `pm grant/revoke` 成功路径：不做批量授权，保持“需真实目标包单测”。
- `mount.bind` 源标签恢复失败：设备 toybox `chcon` 接受任意上下文，真机无法自然触发；保留 JVM 分支和真机 WARN 注入说明。
- 自动化真实调度写入/限时恢复：未在本轮重做；仅验证权限引导与权限受限分支。
- 持久化执行器仍无冷启动载体，执行/一键撤销继续置灰 Dry-Run；SELinux 继续只检查、不 apply。
- 悬浮窗系统设置页的手动开关路径未被脚本成功触发，记录为系统/自动化限制，详见验证记录。

## 0.35.0：快照/逆序幂等回滚引擎与后台隔离验证定稿

### 回滚引擎（AppliedPack format 3）

- **执行前快照**：在可用性/冲突/挂载预检之后、任何写入之前生成，保存在 root:root 0700 的 `/data/adb/capability/<packId>/snapshot/`，主机 hosts 原文字节单独保存为 root 0600 的 `hosts.orig`；记录 hosts 的 SHA-256/mode/owner/SELinux context、bind 源路径/mode/context、目标未挂载基线；属性/调度旧值与授权 granted 状态仍在 `AppliedPack.changes`。prefs 只保存路径/哈希/模式/上下文，不保存 hosts 原文。旧 format 1/2 继续可读。
- **固定逆序回滚**：① 卸载 hosts/mount.bind 挂载 → ② 还原 hosts 字节/权限/所有者/上下文及 bind 源模式/原 SELinux 标签 → ③ 恢复属性/调度 → ④ 恢复授权。每阶段内逆序；每步独立 try/catch，失败/告警后继续后续阶段；重复调用幂等（已卸载/已恢复/已撤销记 SKIPPED 且不重复写）。
- **不假称完全还原**：bind 源标签恢复失败、目标仍被其他来源挂载导致无法还原、hosts 字节/上下文不一致等都会输出 WARN/FAIL 并保留原记录；`Outcome.ok=false`，消息明确“回滚未完全成功、记录保留”，不会把 WARN 当成功。本应用自身授权项在回滚时只 WARN 跳过（`pm revoke` 自身权限会杀进程）。
- **基线对比报告**：`CapabilityReport` 逐项记录执行前/回滚后的哈希、模式、上下文、挂载/授权状态；`CapabilityReportStore` 保留最近 20 份脱敏报告；诊断包新增 `capability-report.txt`。执行/回滚仍在 Activity 的后台线程内调用，每步固定超时并捕获异常，不启动弹窗或前台辅助流程。
- **依赖变化**：快照需要 cp/stat/ls（toybox 常规自带），缺失时 availability 检查会直接报缺命令，不跳过快照。

### 后台隔离验证（不依赖前台 UI）

- 新增 `tools/device/background_capability_verify.sh`：root 下 `unshare -m` 进入私有 mount namespace，使用 `/data/local/tmp` 临时目录，180 秒看门狗 + INT/TERM/EXIT trap 清理；不操作前台 UI、不 `pm grant/revoke`、不改 `/data/adb/capability`、不重启、不改 App 自身权限/偏好。
- 新增 `tools/background_verify.sh`：宿主 timeout 控制、push+su 后台执行、运行前后全局基线对比；产出 `device.log`、`device-snapshot-diff.txt`、`jvm.log`、`summary.md` 到 `reports/background-verify/<timestamp>/`。另有 `test/background/run.sh`（63 项静态自检，已加入 build.sh）。
- **最新真机隔离结果（2026-12-19 18:57:39，runner exit=0）**：`test1_hosts_roundtrip PASS`（before/apply/after_rollback 的 SHA-256、mode=644、context=system_file 完全一致）；`test2_mount_bind_label_restore PASS`（源文件原标签 `shell_data_file:s0` → 绑定时 `system_file` → 回滚恢复 `shell_data_file`）；`test3_idempotent_failure_branch PASS`（无效目标 bind 被拒绝，连续两次回滚幂等；本机 toybox chcon 接受任意上下文，标签失败分支 `not_exercised`，恢复原标签并如实记录）；`cleanup_resource_restore PASS`；`global_integrity PASS`（全局 hosts/mountinfo/`/data/adb/capability` 前后不变，无测试挂载残留）。
- **WARN 注入验证（18:49:55，runner exit=2）**：故意让标签恢复失败后设备返回 WARN 而非 PASS，清理阶段恢复标签，证明“失败不冒充完全还原”；报告保留在 `reports/background-verify/`。
- **后台 JVM 验证**：`test/capability`（CapabilityPack 1753 / AppliedPack 63 / CapabilityExecutor 107 / CapabilityRollback 102）、`test/convert`（YAML 371 / 转换 107）、`test/selfheal` 289 全绿；`build.sh` 中的 `test/background` 63 项全绿。
- **明确暂缓/需后续真机守护验证**：第三方包真实 `pm grant/revoke` 未执行（只在后台 JVM 中验证授权快照/缺权限阻断；需真机守护后续验证）；bootloop/early boot/重启后挂载残留/其它进程 namespace 观测未测；真实 AppOps 拒绝分支未测。设备端 mount 命名空间依赖 busybox（本机 `/data/adb/ksu/bin/busybox` 可用；缺失时脚本安全拒绝并 FAIL，不伪造）。

### 边界定稿

- `docs/SELINUX_BOUNDARY.md` 记录只检查、不 apply 的实测原因：KernelSU live policy 全局且只增不撤、ksud 退出码不可靠、`/sys/fs/selinux/policy` 哈希在 load 后不刷新、快照可能被其它模块污染，因此不做“会话级 SELinux”或哈希恢复。
- 持久化仍无冷启动载体：执行与一键撤销永久置灰；Dry-Run 步骤级报告（`docs/PERSIST_ROUTES.md`、`reports/`）完整可导出。`docs/SESSION_SPOOF.md`、`docs/BACKGROUND_VERIFY.md`、`docs/CAPABILITY_YAML.md` 保持更新。
- 诊断自愈：576 条规则命中后只给本应用白名单内、可恢复的动作；`RecoveryCoordinator` 固定步骤已在后台线程执行；成功/失败记忆走现有 `LocalMemory`；不执行任意 shell、不自动重试内核 exploit、不后台定时。脱敏诊断包含新 `capability-report.txt`。
- 仓库 URL 仍为统一占位常量（AboutActivity.REPO_URL），QA 新增文档/版本/哈希/占位 URL 一致性检查；LICENSE Apache-2.0、README/SECURITY/RELEASE 同步本版。
- **仍未完成**：旧工具页完整英文未补齐（本轮未改老页面文案，仅维持既有主题页双语与设置页说明）；应用内字号/高对比/纯黑 OLED 的最新一轮回归记录见历史报告，本轮未重做全部截图；悬浮球/自动化未重做真机触发。没有把这些未做项写成已通过。

## 0.34.0：能力包真实白名单执行、YAML、模块反向转换与诊断自愈闭环

### 能力包真实执行（v0.32 收口）

- **五种动作真实执行**：`prop.set`（`debug.*` 用 setprop；新增 9 个只读 `ro.*` 白名单用 `resetprop -n`）、`scheduler.set`、`hosts.add`（合并原 `/system/etc/hosts` 生成 `/data/adb/capability/<id>/hosts`，设为 0644 并用 chcon 采用 `/system/etc/hosts` 当前 SELinux 标签，再 `mount --bind` 到 `/system/etc/hosts`）、`mount.bind`（仅允许 `/data/adb/capability/<id>/` 下的普通文件绑定到 `/system/etc/hosts`）、`authorize.package`（`dumpsys` 快照 → `pm grant` → 回读；回滚仅在应用前未授予时 `pm revoke`）。全部需 Root；应用执行前检查 Root、resetprop、pm/dumpsys、mount/umount/sha256sum 等是否可用，缺工具时启用按钮置灰并给通俗原因。
- **默认安全**：执行前强制快照（属性/调度旧值、hosts 合并哈希、挂载源、权限 granted 状态），写入后逐项回读；任何失败自动逆序回滚并保留基线。hosts/bind 应用前要求 `/system/etc/hosts` 未被其他来源挂载；回滚只卸载源属于本能力包的挂载；重启后挂载消失、属性/调度重置，而授权项跨重启仍需实际撤销。全部动作为固定命令模板 + 参数单引号转义 + 二次白名单校验；不执行能力包自带脚本，不支持任意 shell。
- **自授权保护**：最终版禁止能力包修改本应用自身**已声明**的权限（`pm grant/revoke` 可能终止本应用进程并打断回滚）；未声明权限仍按“权限条目不存在”失败。外部包权限授予/撤销与回滚逻辑由真机/假执行器用例覆盖；本应用自身已声明权限改由系统设置处理。
- **SELinux 标签**：bind 挂载生成的 hosts 文件若不改标签会保留 `adb_data_file`，应用可能读不到。hosts.add 在生成后按 `/system/etc/hosts` 当前标签 chcon；mount.bind 在挂载前把源文件改为同一标签（源文件位于本能力包目录，标签变更不随卸载回滚；原内容不变）。真机验证 `cat /system/etc/hosts` 可读且标签为 `u:object_r:system_file:s0`。
- **界面与日志**：统一滑动确认文案按动作类型列出系统级影响；执行结果逐项显示；SecurityLog 只记类型/包 id/动作类型/结果，不写 hosts 条目或属性原值。保存的 `AppliedPack` 升为 format 2，兼容读取旧 v1 记录；只保存哈希/状态/白名单目标，不保存 hosts/属性原文。
- **导出仍受限**：能力包 → 模块 ZIP 仍只转换 `prop.set`/`scheduler.set`；含 hosts/mount/authorize 的包整体拒绝导出，避免生成不受本应用白名单执行器约束的脚本。

### YAML 与模块反向转换

- **YAML**：新增纯 Java 安全子集解析器（块映射/序列、引号/注释、单行流式、单文档），解析结果再走与 JSON 完全相同的严格 schema 校验。拒绝锚点/别名、标签、多文档、块标量、tab、重复 key、未闭合引号等；不引入第三方解析库，不执行任何内容。界面文件按钮与提示已更新为 JSON/YAML。
- **模块 → 能力包（受限）**：新增工具箱 → “模块转能力包（受限）”。只读模块 ZIP，识别 `system.prop` 中 `debug.*` / 受限 `ro.*`、`system/etc/hosts` 条目、脚本中单行 `setprop`、`resetprop -n`、`pm grant`；脚本文件本身永不复制进新包。未识别/非白名单属性、curl/wget、mount/remount、重定向、管道、su、循环等进入“可疑/未转换（红名单）”，界面逐条标出；可导出 JSON 到应用外部私有目录 `capability-convert/`，不自动启用/安装/执行。转换不代表原模块完整行为或安全。
- **内置演示模板（仅测试）**：新增“失败回滚”与“权限条目缺失”演示包；前者先写一个 debug 属性再写非法调度值触发失败，用于观察自动回滚；后者验证权限条目缺失错误。不要把演示模板用于生产。

### 真机验收（0.34.0 本轮）

- **成功**：能力包 `hosts.add` 将 `127.0.0.1 ads.example.com` 注入 `/system/etc/hosts`（/proc/self/mountinfo 显示源为 `/adb/capability/local.hosts.audit/hosts`），逐项回读通过；滑动回滚后 mount 消失、hosts 恢复两行基线。YAML 演示包写入 `debug.dsh.yamltest=1` 并回滚清除。
- **失败回滚**：失败演示包写入 `debug.dsh.selftest=1` 后写非法 `scaling_governor=zzzz` 失败；结果“写入调度节点失败；已自动回滚 1 项”，属性为空、governor 仍为 walt。
- **权限类失败**：权限条目缺失演示包返回“权限条目不存在：com.dsh.perf.root / android.permission.CAMERA”，未写入任何状态。
- **授权实测（最终版前）**：对自身 `POST_NOTIFICATIONS` 走 `pm grant` 成功、回读确认；回滚时 `pm revoke` 成功，但撤销自身运行时权限会杀掉本应用进程，导致记录未及清除。最终版因此加入“禁止修改本应用自身已声明权限”的保护，清理测试记录并恢复权限；外部包授权逻辑由假执行器用例与上述真实 `pm grant/revoke` 行为共同验证。
- **模块反向转换**：真机选择含 `debug.convert.test`、`ro.debuggable`、hosts 条目、`setprop`、`pm grant`、`curl`、`mount --bind` 的测试 ZIP，转换生成声明式动作并把 `persist.sys.unsupported`、curl、mount 列入红名单；展示 JSON 并导出 `capability-convert/convert-probe.json`（702 bytes），未启用/未执行。
- **主题回归**：应用内字号 110%、高对比与纯黑 OLED 在设置/显示主题页开启后重新进入页面确认；页面背景变为纯黑（不绘制动态光晕），文字与描边变亮；测试后已恢复 100% / 普通 / 非 OLED。具体截图和说明见 `reports/v0.34.0-验证.md`。

### 持久化推演报告（v0.31 继续安全留口）

- 持久化仍**只有契约/模拟，没有真实执行器**；执行持久化与一键撤销持久化按钮继续永久置灰并解释原因。
- Dry-Run 升级为步骤级报告：前置条件逐项、步骤推演（适配器/计划动作/失败时预计恢复点）、快照项、预计恢复点、风险等级、重启/进程退出影响、未验证/模板/阻塞声明；脱敏后（boot_id 一律 `<boot_id>`、通道 detail 与模块列表不导出）可导出 Markdown + JSON 到 `persist-reports/` 供社区验证。报告是推演，不是实测背书。

### 诊断自愈闭环（v0.33 收口）

- 本地诊断结果下新增“安全自愈（白名单 + 快照回滚）”卡片：只恢复本应用自己记录的可控项（限时会话、能力包、自动化基线、Tuner 快照、Enforcing 快照、rootd 状态），复用 `RecoveryCoordinator` 与 `Tuner` 既有实现；逐项显示成功/失败/跳过，不把失败说成成功。内核/OFFSET/符号/SELinux 权限/驱动/厂商节点等没有安全自动修复，明确标注“仅建议”；不自动重试内核 exploit、不新增任意 shell、不后台定时。成功策略记忆按现有 `LocalMemory` 复用并优先展示。
- 诊断页新增“导出脱敏诊断包”入口，仍走现有 `DiagnosticPack`；AI 保持默认关闭、发送前预览脱敏摘要、失败/断网回退本地规则。

### 回归与边界

- 构建：`sh build.sh` 通过（含 `test/capability`、`test/convert`、`test/selfheal`、`test/persist` 等）；静态 QA 见 `reports/qa-static-0.34.0.md`。
- 新增用例：`CapabilityYamlTest` 371、`ModuleCapabilityConverterTest` 107、`CapabilityExecutorTest` 107（含失败回滚、缺 Root/resetprop/pm、hosts 挂载源、授权回滚、记录白名单）、`SelfHealPlanTest` 289、`PersistReportTest` 582 等。
- 尚未完成：旧工具页完整英文仍未补齐（本轮仅修复主题页文案并双语化；设置页仍提示旧工具页为中文）；悬浮球/自动化本轮未重做真机复测；SELinux 策略 apply 继续不执行；持久化真实执行未实现；能力包不能修改本应用自身已声明权限；能力包导出仍拒绝 hosts/mount/authorize。
- 仓库 URL 仍统一来自 `AboutActivity.REPO_URL` 的占位地址，发布前替换并同步 README/SECURITY/RELEASE；灵动岛/超级岛仍标“实验/待办，未实现”。

## 0.33.0：v0.31 持久化契约、v0.32 模块安全与 v0.33 本地诊断合并交付

本版把连续三轮合并成一个安装包（versionCode 56）。**先说结论**：v0.31 落地的是“契约/模拟闭环”，不是持久化 Root；v0.32 的模块扫描/哈希/冲突/审计与可选安全模式自动禁用已接上，但能力包执行器仍只执行属性与调度；v0.33 规则扩到 576 条并补齐厂商节点拒绝。没有真机验证的能力均在界面和文档中标注，不宣称已生效。

### v0.31 持久化编排器（仅契约/模拟，未真机验证）

- **新增入口**：工具箱 → “持久化编排器（仅契约/模拟）”。界面固定标注“未真机验证”，真实执行与“一键撤销持久化”按钮永久置灰，并给出通俗原因；只保留占位，等有真实冷启动载体后再补端到端验证。
- **严格 JSON Schema**：`format=1`、id/version、中英标题、摘要、scope(`CURRENT_BOOT/WARM_REBOOT/COLD_BOOT`)、carrier、evidenceLevel（只接受 `DOCUMENTED/TEMPLATE/BLOCKED`，声明 `VERIFIED` 直接拒绝）、risk、requiresRoot/requiresReboot、内核/KMI/补丁/SoC/BL/GKI 匹配、sources、preconditions、steps、snapshot、rollback、monitor、signature。未知字段、未知适配器、超限（64KB/32 步/24 条件/16 回滚/8 来源等）一律拒绝；条件/步骤只允许枚举白名单，不含任意 shell 或下载字段。
- **导入/导出与哈希/签名**：本地选择 JSON（≤64KB），同时显示文件 SHA-256 与“去 signature 后规范化 JSON”的 SHA-256；可填预期 SHA-256，不匹配直接拒绝。签名固定 `SHA256withECDSA`（P-256），公钥内嵌在 APK，不信任路线自带公钥；keyId 不在白名单即拒绝导入。无签名只能以 `TEMPLATE/BLOCKED` 使用；签名通过也只证明来源，不代表本机验证通过。可导出模板到应用外部目录 `persist-templates/`。
- **Dry-Run**：只读采集 boot_id、内核版本/KMI、SoC、BL、通道缓存、Boot Guard、模块目录与 FILE_EXISTS，逐项给出 PASS/FAIL/WAIT/SIM 与通俗原因/下一步；步骤永远只是模拟，不执行任何注入。COLD_BOOT 一律阻断（本机 KernelSU 为临时 late-load，重启后没有自动 Root 入口）；补丁/GKI 状态未知时不会猜通过；通道只读缓存，不重新探测。
- **模板与边界**：内置 `dirtyfrag-lkm` 与 `dfreroot-systemuid` 两个 BLOCKED 模板（已签名，sources 标 UNVERIFIED，未声称实测）。Schema、复签命令与边界见 `docs/PERSIST_ROUTES.md`。私钥在 APK 外 `/root/.dsh/keys/persist-route-ec.pem`，不入库/不入源码包。Dry-Run 摘要写入诊断包 `persist.txt`（不含 boot_id）。
- **回归**：`test/persist` 的 `PersistRouteTest` 190 项、`PersistDryRunTest` 186 项通过；`build.sh` 已接入。

### v0.32 能力包 2.0 + 模块安全沙箱（增量）

- **ZIP 预检**：保留写入路径、脚本、权限、依赖、联网/改分区/读隐私等启发式扫描；新增模块依赖声明检查、模块目录冲突、重复安装/降级提示。**安装前强制哈希**：预检记录 ZIP SHA-256，安装确认时用 `ModuleInstaller.install(context, zip, expectedSha256, confirmed=true)` 复算比对，不一致/缺失直接拒绝，不调用 ksud。
- **冲突检测**：新增能力包 `prop.set` 对模块 `system.prop`、`hosts.add/mount.bind` 对 `system/etc/hosts` 的只读冲突检查；调度节点冲突在能采集脚本文本时也可检出（页面当前不总是采集，纯逻辑与单测覆盖）。不会自动修改冲突项。
- **Boot Guard**：保留“只建议安全模式”的默认行为。新增默认关闭的“连续失败自动禁用最近安装模块”开关：只有用户开启且有 Root 通道时，才给最近安装模块写入单个 `disable` 标记（不删目录/不删数据），回读确认并写审计；可一键撤销该标记。需注意：冷启动无 Root 时只记录/提示，不能自动改 `/data/adb/modules`；连 `BOOT_COMPLETED` 都到不了的早期 bootloop 捕获不到。
- **日志聚合**：模块日志导出新增脱敏文本（常见序列号/Android ID/IMEI/MEID/MAC/IPv4），仍是正则式，不保证覆盖全部敏感信息。
- **能力包解释器边界（0.33.0 历史；0.34.0 已更新）**：0.33.0 只解析 JSON，YAML 被拒绝，执行器只执行 prop/scheduler，hosts/mount/authorize 只校验。0.34.0 起改为真实白名单执行、YAML 子集解析与模块 → 能力包受限转换；本应用自身已声明权限不可改。
- **回归**：`test/module` 140 项、`test/moduleplus`（含冲突 21、日志脱敏 66）、`test/bootguard` 72 项、`test/capability` 1674 项均通过；`CapabilityConflictCheck.java` 新增并由通配编译自动编入。

### v0.33 本地规则诊断 2.0

- **规则矩阵**：从 555 扩到 576 条（新增 VENDOR 厂商节点拒绝 21 条），覆盖 dmesg/logcat/SELinux/内核返回码/offset/符号/补丁已修/驱动/权限/挂载/模块/厂商节点；每条含正则、类别、优先级、原因、建议、下一步顺序，规则加载逐条校验。原因/建议/下一步仍由本地 `DiagEngine` 输出，不联网补规则。
- **自动定位与失败处理**：失败时按规则库给出通俗原因、修复建议与下一步尝试顺序；既有状态机退避/清理、备用通道和本地成功策略记忆沿用，本轮没有新增自动执行高危修复。新规则只读匹配，不代表对具体机型漏洞的断言。
- **AI 外挂**：维持默认关闭、用户自填 Key、发送前预览脱敏摘要、断网/失败回退本地规则；本轮未做真实联网调用验证。
- **回归**：`test/diag` 11651 项通过；规则 576 条、`invalid=0`；AI/弹性测试继续通过。

### 体验与合规

- **GPU 频率**：保持多源采样（KGSL/devfreq/厂商节点）+ 缓存 + 3 次失败门限；**空闲（0）时不再显示 0 MHz**，只显示“空闲”角标与“—”，真实读数保留在诊断里。`GpuClockPolicyTest` 已改断言并通过。
- **SELinux**：策略 apply 仍不产品化；本轮进一步收紧 `EngineGuard.restore`，**不再执行 `setenforce 0`**，只在快照为 Enforcing 时恢复 Enforcing。策略 patch、会话级 SELinux 和哈希恢复仍不声称完成。
- **反检测**：0.30.1 的独立 helper 私有挂载/属性隐藏与异常回滚保持不变；0.30.1 真机记录 48→10→48 仍以 `reports/v0.30.1-验证.md` 为准，本轮未重新做隐藏真机实验。
- **占位仓库 URL**：应用内仍由 `AboutActivity.REPO_URL` 单一常量提供，README/SECURITY/RELEASE 明示“占位，发布前替换”；本轮未编造真实仓库。
- **灵动岛**：仍标注“实验/待办，未实现”，不把悬浮球或状态胶囊冒充灵动岛。
- **已知未完成**：旧工具页与诊断/能力包/持久化等页面仍以中文为主，完整英文界面没有补齐；悬浮球与自动化的真机复测未在本轮重做；没有新增真机持久化路线。

## 0.30.1：反检测真实隐藏、回滚硬化与 SELinux 边界收口

- **纠正 0.30.0 的作用域表述**：私有挂载属于**独立 root helper 的 mount namespace**，只有该 helper 与 nsenter 子进程可见；其他应用和本应用进程都看不到。0.30.0 文档里“本应用私有 namespace”的写法已在此修正。
- **反检测一键真实隐藏**：`anti_detect` 仍只读检查，但“一键真实隐藏”现在会在会话 helper 的私有 namespace 内用 overlay 白化 `su` 路径、`/data/adb`（覆盖 `/system/bin`、`/system/xbin`、`/system/sbin`、`/sbin`、`/vendor/bin`、`/su`、`/data` 中存在的条目），并用 `resetprop -n` 修改内存属性。隐藏后的检测命令经 `nsenter -t <hide_pid> -m` 在同一 namespace 内执行；包名、SELinux 模式与全局挂载仍不隐藏。真机对比：隐藏前 48 → 隐藏后 10 → 恢复后 48（10 分只剩 Shizuku 包名与本应用包名两项）；记录保存了 before/after/restored、作用域、实际动作和时间。
- **异常回滚硬化**：
  - watchdog 脚本从应用私有目录移到 `/dev/dsh-session-*`，root 所有、0700；应用 UID 不能再篡改 root 将执行的脚本。
  - watchdog 每 20 秒检查心跳、TTL 与 helper/hide helper 存活；helper 被杀或心跳停止（含应用 force-stop、root 权限丢失）后恢复属性、kill -9 helper、删除会话目录与 `files/session_alive`。
  - 心跳线程每次用 `id -u` 检查 Root；权限丢失时停止更新心跳，交给 root watchdog 恢复。真机撤销 Shizuku 权限后约 90 秒恢复成功，权限随后已重新授予。
  - `restoreAll` 在删除会话前 `kill -9` 并等待两个 helper 退出；应用重新打开/下次检测通过 `session_alive` 清理过期偏好。
  - 异常实测：kill -9 隐藏 helper、`am force-stop`、撤销 Shizuku 权限三条路径都恢复 `ro.build.version.security_patch=2026-08-01`，helper/watchdog/会话目录为空；在私有 namespace 中手工模拟厂商 overlay 拒绝返回 255 且无全局泄漏，管理器失败分支复用同一 rollback 清理；`ro.vendor.*` 被属性白名单拒绝。
- **SELinux 仍只检查、不 apply**：0.30.1 在真机用 `ksud sepolicy patch` 验证了一条白名单读规则；`/access` 显示有效访问从 0 变为 0x40012，`load_policy` 后有效访问回到 0、SELinux 仍 Enforcing。但 KernelSU 的规则是全局且只增不撤，`ksud` 返回码不等于全部生效，`/sys/fs/selinux/policy` 文件哈希在 `load_policy` 后不刷新，快照也可能被其他模块污染。因此 v0.30.1 **没有交付** apply/restore 产品路径，页面只做语法解析，不校验类型/权限；这一缺口在 README/SECURITY 中明确标注，不用“临时放行”文案冒充已完成。
- **接口与 0.31 扩展点**：新增 `docs/SESSION_SPOOF.md`（会话挂载/属性/隐藏/看门狗/诊断/异常矩阵）和 `docs/PERSIST_EXTENSION.md`（v0.31 路线元数据、条件、步骤、回滚、监控、导入导出/哈希签名）。当前审计确认本机没有冷启动持久化载体；v0.31 的持久化路线只能先以 `TEMPLATE`/`BLOCKED` 交付，未实现、未虚报。
- **诊断**：最终导出的诊断包包含 `session-spoof.txt`，其中 `session_active=false`、`hide_active=false`，并保留隐藏记录（48→10→48）、作用域、实际动作与记录时间；`profile`、`policy_hash` 前缀和能力探测结果一并入包，不含原始属性值或 hosts 文本。
- **回归**：`test/spoof` 从 16 项扩展到 `SessionSpoofPolicyTest` 17、`SessionHideMaskTest` 14、`FeatureDefaultTest` 5；`build.sh` 全量自检通过；静态 QA 结果见 `reports/qa-static-0.30.1.md`。真机验收记录见 `reports/v0.30.1-验证.md`。

## 0.30.0：会话级系统伪装与反检测（实验性、默认关闭）

- **入口**：引擎中心 → “会话伪装”分类，长按功能卡进入统一详情抽屉后点“启用这个功能”；四个功能默认关闭，启用后卡片可点击进入。FeatureStore 对四个 id 的默认值设为 false，不依赖用户先前保存的偏好。
- **新增四个注册功能**：`overlay_session`、`prop_spoof`、`selinux_session`、`anti_detect`，全部进入 `FeatureRegistry`，使用 `MetricBus` 指标键、统一 `FeatureData` 双列抽屉、`SlideConfirmDialog` 滑动确认、快照/回读/回滚和脱敏诊断。总设置中无新增 Android 权限；默认离线。
- **会话挂载（OverlayFS）**：仅允许 `/system/etc/hosts`（bind）和 `/system/etc`、`/vendor/etc`（overlay，upperdir/workdir 在 `tmpfs` 的 `/dev/dsh-session-*`）三个白名单目标。通过 `unshare -m` 建立私有 mount namespace，启动后先用 BusyBox `mount --make-rprivate /` 阻止传播，再以 `nsenter -t <pid> -m` 应用挂载；挂载只对该独立 helper 的私有命名空间可见，**其他应用和本应用进程都看不到**。启动前记录 mountinfo 哈希；helper 30 分钟超时，心跳消失 90 秒或结束会话时由 watchdog `kill -9` + 删除会话目录；不写 `/system`、`/vendor`、`/product` 分区，不做全局挂载。
- **ro.* 属性伪装**：只允许 9 个白名单 `ro.*` 属性（verified boot、bootloader、vbmeta、debuggable、secure、ADB、build.type、build.tags、安全补丁日期），值按各自枚举/日期格式校验；只调用 KernelSU `resetprop -n`，明确禁止 `-p` 和 `persist.*`。写前读取旧值，写后逐项回读；失败自动恢复。旧值保存在会话快照，退出、结束会话或心跳超时由 watchdog 恢复并校验。
- **SELinux 策略微调**：保持 Enforcing；本机 KernelSU 的 `ksud sepolicy patch/apply` 是全局策略、无法证明可按会话恢复原策略，因此 **v0.30 只调用 `sepolicy check` 做语法/兼容检查，不执行 apply**。页面显示策略哈希，不把它描述成可回滚的会话沙箱。
- **反检测自检**：通过已授权 Root 只读检查 su 路径、KernelSU/Magisk/模块目录、挂载痕迹、属性、Root/ADB 管理器包名、本应用包名和 SELinux，按权重给出 0–100 的本地暴露分。支持“一键临时隐藏”（仅应用可用的临时属性）和“恢复并复测”，保存隐藏前/隐藏后/恢复后的对比；**su 路径、包名和全局挂载不会因此消失**，分数不等同于银行/游戏/第三方检测结果。
- **兼容 profile**：仅把当前已验证的 `Xiaomi/houji/houji:16/BP2A.250605.031.A3/OS3.0.307.0.WNCCNXM:user/release-keys` 标为精确 profile；其它设备显示“仅实验性、不保证通用”。精确 profile 也只覆盖已测的私有挂载命名空间和 resetprop；SELinux 永不标为精确。
- **安全护栏**：每一步前保存旧值/快照；写失败或回读不一致自动回滚；所有写操作都需要滑动确认；helper/watchdog 使用独立根进程，退出/重启/心跳超时自动恢复；诊断包新增 `session-spoof.txt`（只含状态摘要、profile、挂载目标、属性数量和前后分，不含原始属性值或用户内容）。本功能不静默安装、不自动关闭安全机制、不新增联网上传。
- **验证**：新增 `test/spoof`（`SessionSpoofPolicy` 16 项）纯 JVM 测试；`build.sh` 全量自检与静态 QA（PASS 37 / FAIL 0 / WARN 0）通过。真机验证了默认禁用与引擎中心启用、hosts + `/system/etc` + `/vendor/etc` 三个私有挂载（全局 mountinfo 无泄漏）、watchdog PID 与 `kill -9` 清理、属性隐藏/恢复、`onDestroy` 自动恢复、`am force-stop` 后约 90 秒看门狗自动恢复，以及重新打开应用后恢复。反检测基准为 48 分，仅属性隐藏后 40 分，恢复后 48 分。`ksud sepolicy check` 用真实模块规则语法只读验证通过；SELinux 策略 apply 未在真机执行。导出诊断包已验证包含 `session-spoof.txt`，无活动会话时 `session_active=false`，且不含旧属性值或 hosts 文本。
- **限制**：私有命名空间挂载不会隐藏其他应用看到的 su/模块痕迹；属性伪装只持续到退出、结束会话、心跳超时或重启；不保证绕过任何第三方检测。看门狗依赖应用心跳文件，进程被强杀后最长约 90 秒恢复；helper 最长 30 分钟。其它 ROM/内核/管理器需要重新探测，未匹配 profile 时明确提示实验性。
- **边界变更说明**：0.29.1 及更早章节中“不会实现会话级 OverlayFS/属性伪装/反检测”的陈述是当时版本的边界；0.30.0 起由本节取代。持久化改分区、全局 SELinux 关闭、静默安装和自动关闭安全机制仍然不实现。

## 0.29.1：GPU 稳定性、失败可读化与控制面板收尾

- **GPU 频率**：`GpuClockSampler` 依次探测 KGSL、devfreq、`/sys/kernel/gpu/gpu_clock` 和厂商节点；应用 UID 被 SELinux/DAC 拒绝时改用已授权 Root 只读通道，1.2 秒超时、最多 2 次、失败退避 5 秒。0 是有效“空闲”读数；1~2 次失败保留最近值并标“缓存”，连续 3 次才显示“不可用”；GPU 标题会显示“缓存/空闲/未授权/权限不足/SELinux 拒绝”等小标。节点路径、最近成功时间、失败原因、SELinux 和候选节点进入诊断摘要、`gpu-frequency.txt` 与 `automation.txt`。
- **自动化失败可读化**：写入/恢复失败不再把 `ERR|/sys/...`、异常类名或原始 `getMessage()` 直接展示。`AutomationFailure` 统一转换为“温控/其它调频模块占用”“Root/SELinux 权限被拒绝”“写入超时”“基线损坏”等通俗原因，并附本地规则建议；基线在成功恢复前始终保留。控制面板、自动化页、通知和诊断使用同一套脱敏文本。
- **一键复制脱敏诊断**：新增 `DiagnosticClipboard`，控制面板与自动化页的按钮在后台收集诊断、经 `PrivacyRedact` 处理后在主线程复制并显示 Snackbar；工具箱诊断摘要的“复制原文”也改为脱敏文本。
- **悬浮球与面板**：权限页点“去设置”会记录一次性期望，授权返回后自动开启悬浮球；QuickCenter/危险确认页在前台时临时收起悬浮球，避免遮挡标题和复制按钮。QuickCenter 仍是 28dp 圆角毛玻璃，支持手势下拉关闭、按压/手势轻震动、复制 Snackbar；固定入口会过滤 `quick_center`、`automation`、`cpu_tuner` 等与固定按钮重复的功能。面板“清理并退出”会先关闭面板再进入滑动确认。
- **外壳双语**：控制台首页（标题、状态胶囊、CTA、核心卡片、引擎摘要）与工具箱根页（标题、搜索、分类、工具卡标题/状态/风险标签）按外壳语言切换；新增 `LanguagePolicy`，损坏/未知语言值回到上次已知语言，读取异常不再静默掉回中文。**旧工具详情页正文仍是中文**，这一边界在 README 与 SECURITY 中明确保留，不把它宣传为全应用双语。
- **仓库地址占位**：当前统一使用 `https://github.com/wanxuanzhi/tiquan-tools`，唯一代码来源是 `AboutActivity.REPO_URL`；README、SECURITY、RELEASE 与 About 页都标注“占位仓库地址，正式发布时替换”。替换该常量并同步文档即可，未猜测真实仓库地址。
- **灵动岛/超级岛胶囊**：仓库中尚无实现，0.29.1 明确列为“实验/待办，未实现”，不把现有通用状态胶囊或悬浮球冒充灵动岛。
- **回归与真机**：新增 `AutomationFailureTest`（19 checks）、`GpuClockPolicyTest`（50 checks）、`LanguagePolicyTest`（9 checks）、`MetricBus` 单采样结构回归（5 checks）；`build.sh` 自检通过，静态 QA PASS 37 / FAIL 0 / WARN 0。真机复测了悬浮球权限返回自动开启、长按/上滑打开面板、面板下拉关闭、清理确认、游戏规则（`com.antutu.benchmark.full`）、高温规则（阈值 45°C）、自动化基线恢复，以及 0.29.0 设置页的 18dp 分组间距/68dp 条目/24dp 底栏安全区。

## 0.29.0：控制中心磁贴、悬浮球快捷入口与本地自动化

- **状态磁贴**：`PinnedTileService` 监听期间订阅 `MetricBus`，磁贴文字实时显示 Root 概要、CPU 当前最高频和最高温度（例如“R临时 2.19G 81.4°”）；点击打开 `QuickCenterActivity` 毛玻璃小面板。磁贴只在快捷设置面板监听时更新，不常驻采样。小米控制中心的“编辑/已添加”页已验证能看到该磁贴。
- **快捷控制面板**：`QuickCenterActivity` 实时显示 CPU/GPU/最高温度/电池、Root 摘要、自动化状态；四个性能预设、锁频台、本地自动化、清理并退出、从引擎中心固定的快捷功能都在同一面板。预设仍走滑动确认，写入复用 `Tuner` 的真实节点、备份和回读。
- **悬浮球**：`FloatingBallService` 不再自带 4 秒传感器线程，改为订阅 `MetricBus`；长按或快速上滑打开快捷控制面板，面板新增省电/性能/脚本快捷按钮，清理仍打开滑动确认页。MetricBus 订阅 Token 现在强引用回调，避免匿名监听器被 GC 后页面指标停止更新。
- **本地自动化**：新增 `AutomationPolicy`（纯 Java 判定）、`AutomationStore`、`AutomationService`（前台服务）、`AutomationActivity`。
  - 规则：息屏→省电、高温→均衡、游戏前台→性能、充电→省电；优先级从高到低为息屏、高温、游戏、充电。高温默认 75°C（可调 45–100°C），使用 3°C 回差。
  - 游戏规则只匹配用户填写的包名白名单（每行/逗号一个，最多 20 个）；前台包名通过已授权 Root 的固定 `dumpsys window/activity` 读只读信息，只用它做字符串比较，不当作命令执行。无可用 Root/Shizuku 时该规则失败关闭。
  - 首次自动写入前保存独立的 `automation_baseline_v1` 快照（不占用/覆盖手动调频 `tuner_backup_v1`）；规则全部解除或从页面关闭自动恢复该快照（含 CPU/GPU 调度器），成功后删除、失败保留并明确报错。自动写入不创建手动恢复点。
  - 服务为 OPT-IN 前台服务，有常驻通知；没有订阅时不采样，不监听开机广播（重启后打开应用才恢复），不执行脚本/任意命令，不使用无障碍或通知读取权限，不新增 Android 权限。
  - 自动化总开关需滑动确认；规则开关即时生效但只有总开关打开后才可能写入。关闭自动化（页面按钮）会停止服务并恢复自动化前快照。
- **注册表**：新增快捷控制中心与本地自动化两个 FeaturePlugin；前者只进入面板，后者声明 SYSTEM_WRITE、Root 权限和快照/校验/回滚字段。功能详情里的“固定到快捷面板”改为把功能放进快捷面板，不再让磁贴直接绕过面板。
- **回归**：新增 `test/automation`（规则优先级、3°C 回差、关闭规则、dumpsys 包名解析，22 项）；`test/feature` 21 项继续通过；`build.sh` 仍跑原有 diag/wizard/capability/compat/ai/session/resilience/bootguard/moduleplus/module/scheme/isolation/platform/terminal；静态 QA PASS 37 / FAIL 0 / WARN 0（`reports/qa-static-0.29.0.md`）。
- **本版真机验证**：
  - 小米 23127PN0CC（Android 16）：控制中心能看到“提权控制中心”磁贴，文字随 CPU/温度变化；点击进入快捷控制面板。面板显示实时 CPU/GPU/温度/电池与全部入口。
  - 通过 UI 滑动开启自动化，只开“充电→省电”，用 `dumpsys battery set ac 1/status 2` 模拟充电后，CPU/GPU 真实节点被写入省电档；`dumpsys battery reset` 模拟断电后，自动化基线成功恢复原 CPU 调度器/频率/最小最大值与 GPU。写入前后使用独立的自动化基线快照，没有占用或覆盖手动调频恢复点。
  - 息屏规则实测能触发省电写入；该次在屏幕被系统/充电自动点亮、厂商节点部分拒绝写回的边界下，恢复失败被明确记录并保留基线，没有伪装成功（恢复重试逻辑在充电规则用例中成功恢复过）。
  - 快捷设置面板、充电自动化、自动化基线恢复、`MetricBus` 实时值、控制中心磁贴点击与快捷面板打开已实机验证。
  - 本轮未重新开启悬浮球：当前系统“显示在其他应用上层”授权是拒绝状态；长按/上滑手势做了代码检查，未在本轮真机触达。游戏前台规则、温度阈值规则与省电/性能预设的“面板按钮点击”未逐项真机走完，仅规则单测与自动化充电/息屏路径覆盖。
- **仍需说明**：注册仍是编译期注册；中英只覆盖四 Tab/引擎/设置/快捷面板/部分自动化文案，旧工具页和自动化页面多数说明仍为中文；磁贴需要用户在快捷设置编辑页手动添加；0.29.1 起仓库 URL 使用统一占位地址 `https://github.com/wanxuanzhi/tiquan-tools`，正式发布前替换，未编造真实仓库。

## 0.28.0：四 Tab 固定骨架、功能注册表与锁频台

- **固定 4 Tab**：控制台 / 引擎 / 工具箱 / 设置。根页面共用自绘玻璃底栏，子页面不再显示底栏；Tab 切换只发生在根 Activity 之间，不把功能越堆越高。控制台首页改成「状态胶囊 + CPU/GPU 锁频台 + 唯一主 CTA + 2×2 核心卡片」的有限槽位；设备指纹、环境自检、状态中心与清理移入「安全与清理」二级页。新增一行横向滚动的固定功能条，条数再多也不增加首页高度。
- **功能注册表**：新增 `FeatureMeta`、`FeaturePlugin`、`FeatureRegistry`、`FeatureStore`。新功能声明 id、标题（中/英）、图标、分类、权限、风险、是否需要 Root、依赖、是否可固定、实验性等；系统写功能必须提供权限并通过快照/校验/回滚字段校验。注册表提供 id 查找、分类索引和全字段搜索；引擎 Tab 的「搜索全部功能」与可折叠分组都由注册表生成，不再改控制台布局。
- **统一动态卡片/抽屉**：`FeatureUi` 只读元数据和 `FeatureData`，统一渲染毛玻璃卡片、风险标签、固定星标、双列详情、原始数据折叠、固定/取消固定、设为通知栏磁贴、启停（滑动确认）。后续功能只注册数据源和入口，不需要复制界面代码。
- **指标总线**：新增进程内 `MetricBus` + 单后台采样线程 `DeviceMetrics`，统一发布 CPU/GPU 频率、温度、电池、内存与守护心跳；订阅回调切到主线程，没有订阅时停止采样。首页锁频台和工具箱已接入同一电池采样通道，不再各自在主线程高频读取。GPU 节点只有 Root 可读时，采样线程会通过已授权的现有 Root 通道用固定只读命令低频回退（成功约 6 秒、失败约 30 秒冷却）；未完成授权时不尝试，也不接受用户输入的命令。
- **CPU/GPU 锁频台**：首页常驻实时 CPU 最高频率、GPU 频率、最高温度、电池与功率；点击打开锁频台，读取每个 CPU 簇与 GPU 真实节点，四档预设写入前自动备份、写后回读，一键恢复也走滑动确认。只影响本次开机；不发明设备不支持的频率档位。
- **Quick Tile 与固定**：`PinnedTileService` 是单个系统快捷磁贴，指向引擎中心里设置的功能（只导航，真正写入仍由目标功能的滑动确认执行）。首页固定条和引擎中心都可取消固定；不在引擎中心固定时功能自动收在分组/搜索里。
- **安全统一**：模块启用/停用、通知栏「清理并退出」、悬浮球「清理」、会话立即清理改为滑动确认；通知/悬浮球通过新的 `DangerActionActivity` 进入确认页，不再在广播或后台服务里静默清理。注册表对系统写功能的快照/校验/回滚声明做硬校验；每个功能详情显示权限、依赖、风险和实时状态。
- **设置与合规**：新增设置 Tab，收拢主题、应用内字号 85%–135%、外壳中英切换、安全/授权、Phoenix/Boot Guard、AI、诊断与许可证。根目录新增 `LICENSE`（Apache-2.0）及内置副本，About 页和 SECURITY 同步说明；Quick Tile、四 Tab、设置与锁频台为双语，旧工具页仍保持中文。
- **测试基线**：`build.sh` 新增 `test/feature`（注册表/元数据 21 项）并补跑既有 `test/module`、`test/scheme`。注册表核心与搜索不需要 Android 运行时即可回归。
- **本版验证**：`sh build.sh` 通过，原 6270 项继续通过；新增 feature 21 项、scheme 162 项、module 安全 111 checks 及其他 4 组 module 回归通过；静态 QA PASS 37 / FAIL 0 / WARN 0（`reports/qa-static-0.28.0.md`）。真机验证首页锁频台（CPU 与 GPU 实测值）、四 Tab 切换、引擎分组折叠与搜索、固定/取消固定、通知栏磁贴指向、锁频台预设的滑动确认、设置页双语切换与字号 100±5%、通用双列数据抽屉、安全与清理二级页及紧凑图标条。

**本版明确的边界**：注册是编译期注册（`FeatureBuiltins.registerAll()`），不加载外部 APK/DEX 插件；固定只对注册表功能有效；通知栏磁贴需要在系统快捷设置里手动添加，且不同 ROM 对 TileService 的行为可能不同；背景模糊仍是 API 31+ 的尽力尝试；完整旧页面英文、真实 OverlayFS/属性伪装/SELinux 会话策略、开机自动临时 Root、绕过检测能力仍未实现。快捷磁贴为了在 android-23 编译 SDK 下使用 API 24 的 `TileService`，只在 `build.sh` 中编译一个不进 APK 的 `tools/stubs` 桩，运行时用系统真实类。

## 0.27.0：底部抽屉、工具箱卡片网格与首页开始区重构

- **全量弹窗迁移**：所有 `new AlertDialog.Builder(...)` 创建点已换成 `GlassSheet.Builder`（65 处），`ProgressDialog` 换成 `GlassLoading`；`.create()` 调用清零。原生灰色 AlertDialog / ProgressDialog 不再由本应用创建；旧调用点保留 `AlertDialog.Builder` 变量类型以保持兼容。全局 `Ui.toast` 在 Activity 内改走玻璃 Snackbar。
- **毛玻璃底部抽屉**：`GlassSheet` 从底部升起，半透明深色渐变玻璃、28dp 顶部圆角、高光描边、背景压暗；顶部 36×4dp 拖拽条、可复制图标、关闭“×”；列表/长正文可滚动并以屏高约 58% 限高；底部胶囊按钮主/次/危险样式。支持点击遮罩、返回、标题/正文顶部下拉，位移超过面板高度约 25% 或下滑速度超过阈值则关闭，否则回弹；进入/退出 240/220ms 缓动。Android 12+ 通过反射尝试 `FLAG_BLUR_BEHIND` + `setBlurBehindRadius` 真正模糊背景；不支持或低于 API 31 时回退为半透明渐变 + dim。
- **工具箱重构**：顶部紧凑搜索框 + 横向分类胶囊（全部 / 电池与充电 / 屏幕显示 / 相机传感器 / 系统属性，另加运行与工具 / 应用与安装 / 日志诊断）；27 个工具迁入两列卡片，图标徽章 + 标题 + 实时/静态 metric + 风险标签 + 小箭头，小组标题分组。电池卡 2.5 秒刷新；点击电池卡打开专用底部抽屉：环形电量、充电状态/电池端功率粗算、双列等宽网格（电压/温度/健康度/循环次数/电流/充电计数器/技术/外接电源），“查看原始数据”默认折叠；保留原有点击、权限门禁、长按复制摘要。温度传感器归到“电池与充电”，不再误归相机。
- **电池数据**：新增 `BatteryDetailHelper`，只读粘性广播/BatteryManager/可读 sysfs；电量、温度、健康、电压、外接电源、技术、电流、充电计数器、循环次数读不到时显示“不可用”，不伪造；功率只是在电压与电流均可用时的 `|mV×µA|/1e9` 粗算，不是 SoC 功耗。
- **首页开始区**：高饱和蓝主按钮替换为毛玻璃 CTA 卡（左侧图标、标题、当前 Root/引擎摘要、右侧状态与箭头、低饱和蓝描边）；6 个入口换成 3×2 紧凑图标网格（一键向导/模块与进程/超级引擎/终端/检测 Root/协议与授权），保留原权限门禁；安全清理改为 5 行紧凑操作/开关（恢复 SELinux、清理并退出、状态通知、悬浮球、会话与限时清理），长说明收进 ⓘ，Switch 保持真实权限状态。
- **反馈与动效**：`Ui.attachPressSpring` 增加轻震动；Snackbar 替换 Activity 内 Toast；`AppTheme` 启用页面淡入上移/淡出转场（200–220ms）；电池等数值更新可微闪（`Ui.flashValue`）。动画幅度克制，不做夸张弹跳。
- **保留边界**：没有新增权限、没有改 Root/模块/安全边界。背景模糊在 API 31+ 是尽力而为、未保证所有 ROM 支持；全量数据页（除电池外的系统属性/启动信息等仍是可滚动文字抽屉）的专用指标卡、全量英文界面尚未做；底部抽屉的长文本信息页仍可能显示段落文字，但已不再是原生灰底 AlertDialog。

自检仍为 6270 项；静态 QA PASS 36/FAIL 0/WARN 1。真机已验证底部抽屉进出/下拉关闭、电池环形抽屉与原始数据折叠、搜索输入过滤、分类切换、工具箱指标卡、首页 CTA/3×2/安全清理、滑动确认抽屉与 Snackbar；长按复制、软键盘弹出时抽屉位移和逐页动画观感仍需逐项复查。

## 0.26.0：纯黑 OLED / 高对比度主题与更多滑动确认

- **可选主题**：工具箱 → 显示主题。`ThemeSettings` 保存两个本机偏好：纯黑 OLED 背景（不绘制弥散光晕/背景动画）与高对比度文字/描边（更亮的正文、次要文字、强调色和分隔线）。本页切换后立即重建；其他已打开页面需要重新进入后生效，不修改系统主题/无障碍设置。高对比度只覆盖 `Ui` 通用颜色，硬编码在部分自定义视图/按钮中的颜色不保证全部改变，不保证达到 WCAG。
- **更多滑动确认**：模块 ZIP 安装改为红色边框滑动确认，取消/返回时继续清理待安装缓存；脚本库运行脚本也改为滑动确认（脚本正文、模式、行数和风险仍在滑动前展示）。脚本删除移到脚本库的“管理自定义脚本（删除）…”入口，删除本地脚本仍用普通确认，不等同于执行系统操作。
- **仍未全量滑动**：模块启停（写 disable 标志）、通知栏快捷清理等仍是普通按钮/系统通知动作；脚本删除也不是滑动确认；不能称为“所有危险操作全量滑动”。
- **仍未实现**：完整中英双语切换、应用内独立字体缩放；字体仍随系统 sp 缩放。真实 OverlayFS/属性伪装/SELinux 会话策略、开机自动重新取得临时 Root 仍不在本版范围。

`build.sh` 自检仍为 6270 项（本次未新增纯 JVM 测试；主题颜色依赖 Android 资源，未做无设备单测）。

## 0.25.0：危险操作滑动确认

- 新增红色边框滑动确认控件：必须按住滑轨中的圆点、向右拖动至少约 92% 的轨道后松手才会触发；轻点、短拖、中途离开或使用取消都不会执行。没有可在对话框里直接点“确认”的旁路按钮（除滑动控件外仅保留“取消”）。
- 已接入的高危确认：首页清理 SELinux/清理并退出临时 Root、模块卸载与最近安装回滚、能力包启用与回滚、终端高风险命令、内存/IO 模板应用与快照恢复、启动守卫一键恢复、充电/过温触发配置保存。
- 仍未接入滑动确认的危险操作：模块 ZIP 安装（仍为按钮式二次确认并保留取消清理）、部分模块启停、通知栏快捷清理等。通知动作本身是用户点选的通知按钮，不经过 Activity 对话框；这些边界不会被当作“全量滑动确认”宣传。
- 滑动确认只改变确认交互，不改变实际执行逻辑、Root 通道、回读校验或清理边界；它不能阻止用户强行批准自己不理解的操作。
- 仍未实现：完整中英双语切换、高对比度/纯黑 OLED 主题切换；字体缩放沿用系统 sp 缩放，未做额外应用内控制。逐页真机验证及其他未实现项以 0.24.0 和 SECURITY.md 的限制为准。

本轮新增 `SlidePolicyTest`（7 项）并补上 `TriggerPolicyTest`（6 项，覆盖“高风险”名称/说明的自动触发拒绝）；`build.sh` 自检合计 6270 项。

## 0.24.0：内存/IO 调校、功耗估算、脚本录制与触发任务、AI 审计扩展

- **内存 / IO 调校（`PlatformTuneActivity`）**：工具箱 → 内存回收与 IO 调度。只读扫描 `swappiness`、`vfs_cache_pressure`、ZRAM 信息（容量/已用/压缩算法/mm_stat）以及 `/sys/block/*/queue` 下的调度器、当前调度器和预读；可应用三档内存模板（均衡 100/100、少换出 60/50、积极回收 150/150），可切换块设备调度器与 128/256/512/1024 KiB 预读。写入走现有 Root 通道；首次修改保存旧值，写入后回读，失败尝试恢复；可恢复本页快照。只影响本次开机；不修改 ZRAM 压缩算法/容量/swap，不写任意路径。设备名和调度器经白名单/当前支持列表校验。
- **功耗估算（性能监视页）**：`BatteryManager` 电流与电池广播电压计算电池端功率并画 60 秒曲线；同时显示 SoC/电池温度与 CPU 当前最高频率。接近高温（SoC ≥ 75°C 或电池 ≥ 42°C）时只给“可能温控降频”的文字提示，不自动改频。**边界**：是电池端电压×电流的粗算，不是 SoC 瞬时功耗，未计充电效率/双电芯差异；设备不提供电流/电压时显示不可用，不猜测。
- **脚本模板与录制**：终端页新增“脚本模板 / 自定义”。内置模板包含只读的通道/AVC/logcat/挂载/hosts/模块目录检查，以及明确标为高风险的 SystemUI 重启与清空 logcat；不提供“挂载读写”或“临时改 hosts”模板。可新建自定义脚本（名称、正文、ADB 或 Root 模式）；可点击“开始录制”把之后在终端执行的命令（按录制时的固定模式）保存到本机脚本库；录制中不能切换模式；离开终端/Activity 时尽量自动保存。脚本库最多 40 条、每条 8 KB；执行前总是展示脚本、行数、模式和风险提示并确认；脚本正文等价于用户输入的任意命令，不经过命令白名单。
- **触发任务**：工具箱 → 充电 / 过温触发脚本。充电/断开、达到温度阈值/冷却（回落到阈值−3°C）的边沿可执行脚本库里的“非高风险”脚本；用户配置时显式选择并保存。**只在 Phoenix 前台守护运行时**由它的线程检查；通道不可用/无权限时不执行、不为了触发任务重新申请授权；每个条件每轮最多尝试 3 次、约 45 秒间隔。温度优先取 SoC/CPU/GPU 最热有效 thermal_zone，读不到回退电池温度。不含内置 CPU/GPU 写入，不会开机自动提权；由任意模板/自定义脚本定义具体动作。高风险脚本（下载/安装/删除/改系统设置/重启/杀进程等）被拒绝用于触发。
- **AI 审计扩展**：`AiEnhancer` 支持按场景注入固定系统提示，除原有日志复核外新增（1）能力包结构化摘要审计建议（不发送原文件/脚本/设备数据）；（2）候选 profile 只读核对建议（不发送日志，只发送设备摘要与本地候选列表；明确不生成 offset、不把相近候选当可执行）。两者都默认关闭、每次显示将发送内容/模型/输入 token/输出上限/费用上限估算并手动确认；失败保留本地结果；调用日志仍最多 20 条、不保存原文。没有新增原生 Anthropic 协议，仍需 OpenAI 兼容接口。
- **脱敏诊断包升级**：新增 `channel.txt`（通道状态/切换事件，不重新探测）、`boot-guard.txt`（待定/稳定启动与失败记录）、`auto-triggers.txt`（触发配置摘要与最近结果）、`wizard-last-attempt.txt`（最近向导日志/失败时的本地规则诊断）和 `ai-status.txt`（仅 enabled，不含接口/Key）。诊断摘要同时显示通道主通道、Boot Guard 连续失败、触发任务与 AI 开关；仍不主动读取模块或触发 su。
- **风险标签**：工具箱每个工具卡统一显示“只读 / 临时提权 / 系统修改 / 实验性 / 可选联网”标签（按标题保守归类，具体边界仍以描述为准）。新增页面/写入操作也继续使用原有二次确认、脱敏安全日志和回读校验。
- **仍未实现/明确边界**：中英双语全量切换尚未实现（新增页面仍以中文为主）；危险操作尚未全部改为“滑动确认”，多数仍是按钮式二次确认；真实 OverlayFS/临时挂载、ro.* 属性伪装和会话级 SELinux 策略注入仍未实现；开机自动重新取得临时 Root 不可能在无用户交互下完成，本版只由 Boot Guard 记录启动，不自动提权；早期 bootloop 仍无法由应用内机制阻止；触发任务只执行用户脚本，不内置自动调频。

新增自检：`test/platform`（17 项）与 `test/terminal`（10 项）。`build.sh` 自检合计 6257 项；真实设备需要分别验证内存/IO 写入回读、触发任务、脚本录制与 AI 预览确认。

## 0.23.0：不死鸟通道层、启动守卫与只读隔离自检

- **通道热备与 rootd 守护（Phoenix）**：工具箱 → 运行与恢复 → Phoenix 通道热备与守护。按自建 rootd → Shizuku shell su → 直接 su 的顺序探测；Shizuku shell(uid 2000) 只作为降级 shell。主通道不可用但备用 Root 通道可用时，以 daemon-only 方式复用现有 wrapper 重启 rootd（不再次执行 GhostLock/漏洞链）；失败按 15/30/60 秒退避，最多 3 次。所有 Root 通道失效时复位本应用临时 Root 偏好，并每 5 分钟最多重试一次 SELinux 快照恢复；不杀进程、不卸载模块、不改分区。
- **可选前台守护**：默认关闭；用户显式开启并允许通知后启动，低重要性常驻通知里显示主通道与最近探测时间，间隔 15–120 秒。不做开机自启、不使用精确闹钟、不使用 START_STICKY；进程被系统回收后只有重新打开本应用且开关仍开时才尝试恢复。通知里可停止守护。
- **rootd 心跳与死亡分类**：rootd 每 15 秒写心跳，干净/主动退出时写退出标记；应用侧按 pid、socket、45 秒内心跳与退出标记分类为 clean / shutdown / killed-or-oom / unknown。`killed-or-oom` 只表示“可能被杀或突然终止”，不宣称已确认 OOM；日志证据取不到时记录为 none。该分类和切换事件写入本机脱敏安全日志。
- **内核异常脉冲**：向导在注入前通过已授权的 shell 只读采集 pstore / last_kmsg / dmesg 基线，注入期间每 2 秒低频比较，只在新出现 panic、Oops/BUG、soft/hard lockup、watchdog、hung task 等致命信号时中止/标记；GhostLock 引擎收到取消请求会终止本次 native 注入。AVC denied 只作为警告，不单独触发中止。**限制**：没有可读内核日志源时明确显示“监控未生效”；真正发生 panic/soft lockup 时应用可能已无法运行，不能保证回滚，只做尽力中止/标记。
- **启动守卫与一键恢复**：每次 BOOT_COMPLETED 记录待定启动，约 2.5 分钟后由本应用非精确闹钟标记稳定；下一次启动若上一条仍待定就计一次失败，连续失败（默认 3）只给“建议安全模式”，**不会自动禁用模块、不会重启**。一键恢复只还原本应用记录过的项：取消限时会话、能力包属性、CPU/GPU 快照、SELinux 快照、本应用 Root 偏好，最后停止 rootd；逐项报告 ok/fail/skip，无 Root 通道时跳过而不是假报成功。不恢复模块、外部授权、未知挂载或分区修改。
- **模块回滚 / 日志聚合**：模块页新增“最近安装回滚”：仅当安装前后清单恰好新增 1 个 id 时记录；回滚调用 ksud 卸载并回读确认，不能恢复被更新模块的旧文件；核心模块保护；失败不会假装成功。模块日志按 id/名称过滤 logcat 最近 2000 行或 dmesg，显示匹配/上下文/级别计数和截断限制；不是模块全部日志，不读模块私有日志文件，不执行模块脚本。
- **能力包导出**：只把可白名单执行的 prop.set / scheduler.set 转成最小模块 ZIP（module.prop、service.sh、README.md、capability-pack.json）；含 hosts.add / mount.bind / authorize.package 的包整体拒绝导出。导出文件保存在应用外部私有目录；**导出后的外部模块不再受本应用白名单执行器约束**，安装/启用由外部管理器另行确认。导出不安装、不启用、不联网。
- **只读隔离自检**：展示 su/管理器路径、模块挂载痕迹、常见系统属性、SELinux、调试开关和常见管理器包名，逐项给证据；可手动采样 pstore/last_kmsg/dmesg 中的内核异常。该页自身不执行隐藏；0.30.0 起单独的会话伪装功能提供临时属性/私有挂载（见顶部），但本页仍不把调试开关或 Shizuku 标为恶意。
- **开源与构建审计**：只读展示本机 APK 的 SHA-256、签名证书指纹/主题、官方签名是否匹配、第三方依赖与许可证入口、可复现构建说明和安全策略。Shizuku API 的许可证按上游为 MIT（旧版本 README 误写为 Apache-2.0，本版修正）。GitHub 仓库 URL 统一来自 `AboutActivity.REPO_URL`；0.29.1 为占位地址，正式发布前替换，不猜测跳转。项目自身源码许可证已明确为 Apache-2.0。
- **明确未实现/不实现（0.23.0 时）**：0.30.0 起新增实验性会话级私有挂载/内存属性/反检测（见顶部）；但仍不对 /system、/vendor、/product 做持久化改写，不做全局 SELinux 关闭/策略 apply，不承诺规避银行/游戏检测。启动守卫不能阻止连 BOOT_COMPLETED 都到不了的早期 bootloop；也不自动禁用可疑模块。

新增自检：`test/resilience`（68 项）、`test/bootguard`（89 项）、`test/moduleplus`（160 项）、`test/isolation`（1077 项）。真机已验证 0.23.0 安装后主界面与工具箱新入口可见、Phoenix 手动探测能从 rootd 不可用切换到 Shizuku shell su 并显示 rootd 的 killed-or-oom 分类；其余前台守护续跑、注入中止与恢复流程仍需真机逐项验证。

## 0.22.0：收尾与交付总览

- 通知开关与实际权限对齐：系统通知权限被重装/收回后，残留的“已开启”开关会自动关闭，按钮显示真实状态；需要时再点“开启状态通知”按指引授权。
- AI 设置新增“清空接口与 Key”（AI 关闭时可用），方便删除测试配置；已开启时仍禁止清空。
- 本轮收尾后，免费本地主路径为：本地诊断（576 条规则）→ 候选 profile/本机成功记忆 → 带超时/重试/清理的状态机向导 → 声明式能力包（本版执行 prop/scheduler 白名单动作）→ 模块预检/安装/启停/卸载/操作日志 → 离线兼容矩阵 → 通知/悬浮球/会话与限时清理。
- 可选外挂为：用户自填 OpenAI 兼容接口、默认关闭、每次发送前预览确认的 AI 日志复核；失败/断网自动保留本地结果。不会自动发送或后台轮询。
- 仍明确未做/不可做：不列出或撤销 KernelSU/APatch/Shizuku 对其他 App 的授权（外部管理器职责）；不冒充 Root 管理器；能力包的 hosts/mount/authorize 仅校验不执行；不凭空生成新 offset；AI 未接入能力包审计/诊断包总结/offset 候选；不直接实现 Anthropic 原生协议；不保证任何机型/内核成功。

## 0.21.0：本机会话与限时清理（“一键撤销”的安全子集）

- 工具箱与首页安全清理卡片新增“会话与限时清理”。页面列出本应用自己的当前通道与开关：包名/UID、Root、引擎、SELinux、内存、Shizuku、状态通知、悬浮球、AI 增强、已启用能力包和外部授权边界。
- 限时清理支持 15/30/60 分钟（内部允许 5–240 分钟）；使用 `AlarmManager.setAndAllowWhileIdle`，不使用精确闹钟权限，因此系统省电/Doze 可能延迟；设备重启后旧定时失效。到点通过本应用接收器执行 `RootQuickActions`：停止自建 Root 守护、按已保存快照恢复 SELinux，并清掉定时。任何来源的手动清理也会取消这个定时。
- 页面还提供“立即清理并退出”：效果与通知/悬浮球的清理相同，只是本应用自己的清理；不会删除模块、卸载应用或改分区。清理后重新读取本机状态。
- 明确边界：**不能列出或撤销 KernelSU/APatch/Shizuku 对其他 App 的授权**（那由外部管理器维护，本应用不冒充 Root 管理器）。这里的“限时/撤销”只覆盖本应用自己的 Root 守护与 SELinux 快照恢复；已加载的 KernelSU/漏洞链需重启后才完全退出。没有新增权限。

## 0.20.0：可选 AI 增强（默认关闭，免费本地功能完整保留）

- 工具箱新增“AI 增强（可选，默认关闭）”。所有本地规则、诊断、能力包、模块、兼容矩阵功能不依赖 AI，不填 Key 也完整可用。
- 设置页可自行填写 OpenAI 兼容接口的 Base URL、模型列表（多个按顺序回退）和 API Key；地址只允许 HTTPS 或本机回环 HTTP。接口/模型/Key 使用独立于原有“联网模型诊断”的存储（Key 仍是 Android Keystore AES-GCM，独立别名），两个页面不会互相覆盖。Claude 等非 OpenAI 原生协议需要你自己提供 OpenAI 兼容网关；本应用不保证第三方模型准确性或计费。
- 当前只接入“本地诊断 → AI 深度分析”：必须先对当前粘贴日志点“分析文本”，再点“AI 深度分析（先预览）”。预览会显示将发送的脱敏设备摘要、本地规则定位/建议/命中规则、日志摘录（最近 3600 字符）和固定系统提示说明；只有你点“发送本次”才会真正请求。不会后台调用、轮询或自动重试（仅按模型列表回退）。
- 发送内容只包含品牌/型号、代号/产品、Android/SDK/安全补丁、SoC/ABI、内核、SELinux、本地规则诊断、命中规则 ID 与脱敏日志摘录；不发送完整系统指纹、序列号、IMEI、账号或文件。日志与拼装后的内容会再走一次 `PrivacyRedact`，仍不保证自动脱敏覆盖所有敏感内容，发送前请人工查看预览。固定系统提示只要求复核诊断，不包含你的设备数据。
- Token/费用：最大输出 token 64–2048（默认 600），输入按日志摘录上限截断；可在设置里填输入/输出单价（每百万 token，任意币种），预览会显示约输入 token、输出上限和费用上限估算。单价只用于本地估算，实际以服务商为准。
- 调用日志只保存时间、模型、token 估算、成功/失败和截断的短错误，最多 20 条，不保存输入输出原文；可在设置页清空。AI 结果只显示在当前页面内存中，不落盘。
- 无 Key（非本机接口）、额外未开启、接口地址/模型未配置、断网或接口失败时，都保留本地诊断结果并显示原因；不会因为 AI 不可用而丢失或阻止本地诊断。
- 边界：本版 AI 尚未接入能力包审计建议、诊断包深度总结和冷门机型 offset/profile 候选生成；这些位置仍只用本地规则。原生 Anthropic/Claude 协议未直接实现。

## 0.19.0：离线兼容矩阵与本地设备/SoC 线索

- 工具箱新增“离线兼容矩阵”（`CompatActivity`，exported=false）。数据完全来自 APK 内的 `assets/compat/matrix.json`；不联网、不执行任何 Root/模块操作。
- 矩阵包含：本机 DeviceInfo（型号/代号/SoC/Android/安全补丁/内核）与当前内置 profile 的**精确**匹配结果；内置 82 个 profile 的 5 个内核族（5.10/android12、5.15/android13、6.1/android14、6.6/android15、6.12/android16），按补丁号范围和每族设备线索数分类；从 `assets/schemes/*.md` 本地快照提取的 86 个“完整 release”设备线索和 13 个“短版本 + SoC”线索。
- 证据文字严格来自本地文档：`Tested` / `User Reported` / `Experimental` / “来源文档列出”，不代表本应用逐机验证；有完整 release 线索只表示该设备曾在文档里与这个内核字符串一起出现，不保证同一链、同一机型、同一构建可用。页面明确标出“短版本线索不是 profile 支持证明”，执行入口仍只接受完整 release 精确匹配。
- 数据生成器 `tools/gen_compat_matrix.py` 只读本地 `assets/ghostroot/profiles/index.tsv` 与 `assets/schemes/*.md`，可确定性重建 `assets/compat/matrix.json`；构建自检会同时运行 `--check` 和主机测试，防止矩阵与内置 profile 索引不一致。
- 页面可查看全部设备线索，并可复制矩阵 JSON（只含本机兼容线索，不含日志、设备序列号、账号或密钥）。没有加入网络抓取或自动更新；矩阵的 SoC 信息只来自文档中出现过的少数短版本线索，未出现的仍显示“未知”。
- 边界：短版本线索只用于人工核对 SoC/代号，不能用于选 profile 执行；设备/内核矩阵不是“兼容保证”，也不能替代本机成功记忆和精确匹配。

## 0.18.0：可选悬浮球（前台服务）

- 首页“安全清理”卡片新增“开启/关闭悬浮球”。开启前需要“显示在其他应用上层”权限；未授权时说明原因并打开系统对应设置，不会后台偷偷申请。
- 悬浮球是一个 46dp 小圆球，默认显示实时温度（读不到时显示 R）；可拖动。点按展开面板：Root、引擎、SELinux、内存、温度，以及“打开/刷新/清理/关闭悬浮球”快捷操作。点“刷新”或展开会重新采集只读快照；关闭会移除窗口、停止前台服务并清掉本机开关。
- 悬浮球使用前台服务（`FOREGROUND_SERVICE`）并自带独立通知渠道“悬浮球”，通知里有“停止悬浮球”动作，不依赖可选的状态通知。服务在应用进程被系统停止、系统回收或权限被收回时结束；重新打开应用且开关仍开启、权限仍有效时会尝试恢复，不做开机自启。
- “清理”复用通知同一套 `RootQuickActions`：只停止本应用自建 Root 守护并按快照恢复 SELinux；不清模块、不卸载应用、不改分区，已加载内核模块仍需重启才完全退出。会写入脱敏安全日志。
- 权限变化：新增 `SYSTEM_ALERT_WINDOW`（仅由用户显式开启、只用于本应用自己的悬浮球）和 `FOREGROUND_SERVICE`（悬浮球前台服务）。没有新增读取通知、悬浮窗全局手势、录屏、无障碍或读取其他应用内容的能力；不用于遮挡或诱导其他应用点击。
- 本版仍未实现：可列出/撤销其他 App 授权的限时授权面板（KernelSU/APatch/Shizuku 的外部授权不由本应用管理）、开机自动恢复悬浮球/状态通知、前台服务被系统回收后的持久恢复。

## 0.17.0：可选状态通知与模块卸载闭环

- 首页“安全清理”卡片新增“开启/关闭状态通知”。开启后显示一条 ongoing 通知：Root 状态、引擎/通道、SELinux、内存，并提供“刷新”和“清理并退出”两个动作；点击通知主体回到应用。
- 状态来自只读快照：优先 Shizuku shell su / 自建 Root 守护识别临时 Root，再检测直接 su；SELinux 读取 `/sys/fs/selinux/enforce`，读不到时在已确认 Root 的情况下用 `getenforce` 只读核对；内存来自 `/proc/meminfo`。通知最多每 20 秒自动刷新一次，应用回到前台、点通知“刷新”或执行清理后更新。
- “清理并退出”只执行：停止本应用自建 Root 守护、按已保存快照恢复 SELinux，并记录脱敏安全日志；不删除模块、不卸载应用、不改分区，也不会尝试卸载已加载的内核模块（需要重启）。
- 通知权限：新增 `POST_NOTIFICATIONS`（仅用于这个可选通知）。系统未允许通知时不会强行发送，应用会说明原因并打开系统“应用信息”页供你允许；拒绝通知不影响其他功能。Android 13+ 且 targetSdk<=32 时系统可能在首次创建通知时弹权限提示；未出现时按上面的设置指引处理。
- 模块页补齐“卸载”：每个非核心模块新增“卸载”按钮，二次确认后通过现有 Root 通道调用 `ksud module uninstall <id>`（不会绕过 ksud 直接 `rm -rf`）；核心框架模块仍然保护。卸载通常不可撤销、可能需要重启才完全生效，界面会明确提示并显示 ksud 输出尾部。
- 模块启停、安装、卸载都会写入本机脱敏安全日志；模块页新增“查看模块操作日志”按钮（只显示本机记录，不联网）。
- 本版未实现：悬浮球、可列出/撤销其他 App 授权的限时授权面板（KernelSU/APatch/Shizuku 的授权由外部管理器管理，本应用不冒充管理器）、真正的常驻前台服务、通知开机自动恢复。通知是 ongoing 的通知条目而不是前台服务，应用进程被系统停止后不会自行刷新；可在应用内重新开启/刷新。

## 0.16.0：声明式能力包（本地 JSON）

- 工具箱新增“能力包（本地 JSON）”。能力包必须是格式 1 的 JSON，最大 64KB、最多 32 个动作；未知字段、错误类型和越界长度全部拒绝。支持 `minSdk`/`maxSdk` 与当前 SDK 的依赖检查。
- 白名单动作（0.29.0 时）：`prop.set`（仅 `debug.*` 键与严格字符集值）、`scheduler.set`（仅 CPU0..31 的 `scaling_governor`/`scaling_min_freq`/`scaling_max_freq` 和 GPU `max_pwrlevel`/`min_pwrlevel` 节点）、`hosts.add`（仅 IPv4 + 合法主机名）、`mount.bind`（仅 `/data/adb/capability/<包id>/...` → `/system/etc/hosts`）、`authorize.package`（仅 `android.permission.*`）。0.29.0 当时 hosts/挂载/授权只解析不执行；0.34.0 起改为真实执行（仍需 Root、快照、回读、滑动确认）。
- 本地页面显示文件 SHA-256；可填“预期 SHA-256”（可选），若填写则必须与文件哈希一致，否则禁用启用按钮。模板和本地文件均通过系统文件选择器读取，不需要存储权限；不联网、不下载。
- 启用前二次确认，列出将修改的动作。执行时先读取全部旧值，再逐项写入并回读；任何一项失败立即把已写入项恢复，并明确报告回滚结果。Shell 参数固定经单引号转义，不拼接用户自由文本。
- 应用成功后把包 id/名称/版本/哈希、启动 ID、时间和每一项旧值/新值存入应用私有偏好，用于“回滚并禁用”。回滚只恢复当前值仍等于本工具所写值的项；被其他来源改过的项会跳过并报告。重启后启动 ID 改变，只清除记录不再写入（属性/调度值已随内核重置）。
- 同一时间只启用一个能力包；不会开机自动应用，不包含脚本/任意 shell/下载代码。能力包不能替代模块；本地校验与哈希不是信任根。本页没有新增任何 Android 权限。
- 已知边界：本版不支持 YAML、能力包之间依赖、hosts/挂载/授权的真实执行、多包并存或开机持久化；`prop.set` 仅开放 `debug.*`，不会改动 `persist.*` 等持久属性。

## 0.15.0：带超时/重试/回滚的状态机向导

- 一键向导改为 `WizardStateMachine` 驱动：`DETECT → PREPARE → SNAPSHOT → INJECT → VERIFY → AUTHORIZE → 清理 → DONE/FAILED`，状态切换、每次尝试与失败阶段都有界面行和日志。
- 每个步骤在独立守护线程执行，由状态机用 `Future.get(timeout)` 做超时控制；默认策略：检测 20s/2 次、准备 30s/2 次、快照 15s/2 次、校验 15s/2 次、授权确认 15s/2 次；**注入不设外部硬超时且强制不可重试**，由 GhostLock 引擎自带的 300 秒超时与取消标记处理；清理固定 30s。
- 失败/超时自动清理：已进入准备或注入阶段时，调用引擎 `recover` 再 `cleanup`（按快照恢复 SELinux、停止自建守护/清理残留）；未进入注入阶段则不做无谓回滚。清理失败会显示“清理失败”而不是假报成功。
- 失败后仍自动跑本地诊断矩阵并把定位/建议/下一步追加到日志；已注入的失败会写入本机失败记忆，成功写入成功记忆。重试只发生在只读/幂等步骤（检测、准备、快照、校验、授权确认），**不会自动重试内核注入**。
- 授权状态只确认本应用自己的临时 Root 通道可用，不向其他 App 授权。失败后若有 Shizuku/ADB 通道，自动弹出“已降级：Shizuku / ADB 通道”对话框（可去工具箱继续终端/日志/只读模块）；不会静默把 shell 通道当作内核 Root，也不会自动套用相近 profile。没有可用 shell 时自动清理退出。
- 每次流程结束后“一键执行”保持禁用，必须先点“重新检测”再决定下一步，避免已有 Root 或刚失败时无提示地连续注入。重新检测会把本次“已降级”提示恢复为最新探测结果。
- 状态机是纯 Java 编排器，不执行 shell、不申请 Root、不联网；真正的操作仍由原有引擎回调完成，安全边界仍在引擎/签名守卫/用户确认。
- 已知边界：超时取消对不支持中断的底层操作只是 `cancel(true)`；注入本身的超时由引擎保证。`WizardStateMachine` 的 12 项主机测试覆盖正常流、失败、超时重试、注入不重试、清理异常、线程池关闭等。

## 0.14.0：本地诊断矩阵、候选 profile 与本机记忆

- **离线规则诊断**：工具箱 → 本地诊断。内置 576 条独立编写的规则（按来源 category：SELinux 108 / dmesg 71 / logcat 65 / engine 58 / permission 52 / su 47 / exit 46 / mount 45 / patch 45 / module 39；按原因 cause：SELINUX 128 / PERM 121 / MOUNT 64 / DRIVER 62 / SYMBOL 49 / OFFSET 48 / FIXED 47 / PATCH_CONFLICT 36 / VENDOR 21），覆盖 avc denial、内核 errno/返回码、模块加载与校验、ksud/su 失败、挂载失败、补丁已修/冲突、offset/符号/驱动不匹配。规则在加载时逐条校验 Java 正则，格式错误只计数跳过，不会联网补规则。
- **三路匹配**：正则命中是主信号，关键词按顺序加权，64 位词元特征哈希用于同分排序；只要有任何正则命中，就不让纯关键词弱命中参与主因统计。输入最多保留末尾 512 KiB。
- **自动定位与下一步**：输出主因（offset 错误 / 符号缺失 / SELinux 拒绝 / 补丁已修 / 权限不足 / 驱动不匹配 / 挂载失败 / 补丁冲突）、命中的规则和摘录、原因分布、修复建议与“下一步”顺序。同时可载入最近一次向导日志做分析。
- **候选 profile（只读）**：从内置 82 个已校验 profile 中，按主/次内核版本、补丁号、Android 代际、构建号、git 前缀和本机成功记忆打分排序。**不凭空生成 offset**；只有完整 release 精确匹配的候选标为“可执行”，其余都标“不可执行”，也不会被任何执行入口采用。SoC 字符串只展示、不参与打分（内置 profile 不带 SoC 字段）。
- **本机成功/失败记忆**：向导注入完成/失败后记录引擎、profile、成功/失败计数和最近时间；只存哈希后的设备键，不存原始日志、序列号、账号或密钥；最多 240 条，可在诊断页清空。候选排序会参考本机曾成功的 profile。
- **向导失败自检**：一键向导在失败时自动对引擎输出（含退出码、超时/取消、校验结果）跑规则矩阵，把定位、建议和下一步追加到日志，并保存最近一次日志供诊断页复看；成功/失败会更新本机记忆。
- 诊断页不申请任何新权限，不联网，不调用模型/API。粘贴内容只在内存中分析，不写入日志或偏好；本机记忆只保存计数。

边界：规则给的是排查线索，不是可利用性结论；候选 profile 不能替代精确匹配；相近内核的 offset 不能套用。本次未实现新 offset 生成、自动重试高风险注入或绕过 SELinux。

## Liquid Glass 界面

- 深空黑背景叠加缓慢漂移的深蓝/青/紫弥散光晕（独立背景层，约 12fps；空闲 30 秒暂停、触摸/滚动自动恢复；只在可见时运行；不使用每帧全屏实时模糊）。Toolbox 的长列表页改用同款静态预渲染背景，避免列表滚动叠加动画。
- 半透明玻璃卡片：26dp 圆角、顶部高光渐变描边、斜向柔光与轻阴影；整体使用 16/24dp 间距体系。
- 首页：大号“提权tools”标题（轻微蓝光）、单行省略副标题（已按用户要求移除右上角呼吸灯）；本机型号与 Android 大号展示，2×3 参数胶囊网格，Root 状态单独成绿色柔光横幅并可缩放入场；完整设备信息可展开/收起。
- 操作区：临时 Root 方案为主渐变玻璃胶囊（56dp），性能监视/工具箱为两列大号玻璃卡片（图标+副标题），四个辅助功能为 2×2 玻璃胶囊；所有按钮/可点卡片按压缩放 0.965、松手 spring 回弹（Overshoot 0.7）。
- 首页首次入场采用顶部信息与按钮错峰淡入/上移（40ms 间隔）；根状态灯与小圆点呼吸；完整信息/列表不做大面积循环动画。
- Compose 不是当前工程依赖；所有动效为原生 View/ViewPropertyAnimator + 轻量 Handler 背景动画实现，便于 API 24+ 运行并避免引入 Compose 运行时。

### 性能实测

- 冷启动（force-stop 后 `am start -W`）：约 206–271ms。
- 首页空转 CPU（最近 30 秒内有交互）：约 8.8% 单核；空闲 30 秒后暂停光晕/呼吸动画，10 秒采样约 0.0%。
- 连续上下滑动：`dumpsys gfxinfo` Janky frames 0（0.00%），50/90/95/99th 约 5ms，Missed Vsync / Slow UI thread 均为 0。
- 进程 RES 约 160MB；背景光晕使用 3 张共享的 256×256 预渲染位图，不每帧计算全屏径向渐变，也不做实时模糊。
- 复测命令：`adb shell dumpsys gfxinfo com.dsh.perf.root`、`adb shell am start -W -n com.dsh.perf.root/.MainActivity`。

## CPU / GPU 调频（0.9.0）

- 工具箱新增「性能调频 → CPU / GPU 调频」：四档预设（省电 10–45% / 均衡 20–75% / 性能 45–92% / 游戏 60–100%）+ 每个 CPU 簇独立的调度器/最小/最大频率 + GPU 最大频率（高通 KGSL 走 `max_pwrlevel`，其它走 devfreq `max_freq`）。
- 按 cpufreq policy（policy* 优先，不存在时退回 cpu*/cpufreq）逐个簇处理，频率从 `scaling_available_frequencies`（或 cpuinfo_min/max）中取最近档；governor 只从 `scaling_available_governors` 里挑；不支持的节点跳过并回读。
- 首次写入前自动备份 CPU/GPU 原值；可一键恢复。每次写入都做白名单路径/数值校验并立即回读；失败会在界面显示真实回读值。
- 需要 Root。若检测到旧 perfweb 锁频守护，本页通过它的 profile 写入并由其维持，避免与旧后端互抢；没有旧后端时直接写 sysfs。对 KernelSU-Tuner 给出冲突提示（安装/可能正在写频会覆盖本页结果），支持检测其自动/看门狗处于活跃状态。
- 本实现独立编写，参考本机 KernelSU-Tuner 的“四档预设、先备份、设备不支持就跳过”和 perfweb 的“合法化写入/回读重试/锁守护”经验；未复制 KernelSU-Tuner（GPLv3）脚本代码。
- 该功能直接写内核 sysfs，属于高风险操作；当前 Root 只到 shell 通道时也可能不可写，界面会明确显示。不会自动改变频率/设置，也不会在后台常驻调频。

## 当前功能

- **首启门禁**：单页使用协议（0.3.3）、风险提示、必须打开开关并等待 3 秒；逐设备授权后才能检测 Root、联网搜索或运行引擎。协议/文档改动会使旧同意失效，需要重新确认。
- **设备身份**：型号、品牌、代号、构建显示、Android/SDK、安全补丁、完整内核 release、SoC、ABI、SELinux、Bootloader、系统指纹和页大小。
- **工具箱**：首页进入 ToolboxActivity（`exported=false`，先过协议与本机授权）。包含系统属性、电池、温度、显示、相机能力、内存/存储、启动信息、应用管理、系统日志抓取/管理、APK 安装助手、诊断摘要（支持包）；使用标准 Android API 或现有 Root/Shizuku 通道，不依赖小米/MIUI 专属节点，读不到时明确显示不可用。系统日志/部分温度读数和属性读取受已授权 Shizuku/Root 限制；相机不申请 CAMERA（Android 10+ 部分字段可能为空）；APK 安装仅由用户选择 .apk/.apk.1，交给系统 PackageInstaller 并需要允许“安装未知应用”，不静默安装。未加入阻止系统更新、广告开关、SQLite、超级岛、CIT/拨号、5QI/QCI、亮屏时间和应用使用情况等厂商/特殊权限项；可选悬浮球仅在用户显式开启时使用悬浮窗权限。
- **临时 Root 方案索引**：品牌 → 机型/方案，本地 seed + GitHub 当前数据，本地优先显示；支持搜索和打开公开项目。源站 raw.githubusercontent.com 不可达时会依次回退到 gcore.jsdelivr.net 镜像和 GitHub Contents API，方案卡另提供“镜像”来源入口；全部失败则回退缓存/内置快照。方案成功次数为网友自报的匿名计数（只上传公开方案哈希；会重复或误报，不代表验证）。
- **GhostLock 临时 Root 引擎**：内置 82 个内核 profile，按完整 `uname -r` 精确匹配，校验 native、索引和 profile 的 SHA-256；仅支持 arm64-v8a 主 ABI、Android 12（API 31）及以上。未命中的内核明确拒绝，不套用近似 profile。执行结果、退出码、失败建议、每 boot 尝试次数和中断状态有运行账本。借鉴 GhostRoot v45 的事故记录，同一开机已尝试过、或当前已有可用 Root 时再次点运行会先显示高风险确认框（说明重复触发可能 panic/硬重启），不会无提示地重复运行，也不会自动重试。
- **Root 状态识别**：区分直接 su、临时/shell su、管理器已安装但本应用未获 su、无 Root；显示 KernelSU 是否加载、当前 Root 通道和管理器包。只读检测不会替用户点管理器授权。
- **Shizuku 通道**：除性能采样外，也用于已授权时的临时 Root 管理（读取模块/启停模块标记/热启动等内置脚本）；没有权限时不会自动索取。性能监视仍为 1 秒采样、60 秒曲线。root 脚本经版本化结果帧返回“退出码/超时/输出”，失败时不再丢弃真实错误；模块安装走不跨通道重放的执行入口。
- **当前开机的自建 Root 守护（实验性）**：GhostLock root child 可先启动本应用 APK 内的 `RootDaemon`（app_process，uid 0）再 exec ksud；app 通过 app 私有目录 socket + 256-bit token + `SO_PEERCRED` 通讯。没有外部管理器时，这是本应用自己的 Root 通道；**不是完整管理器**：其他 App 不能因此获得 su，也不提供管理器 UI/授权能力。
  - 需要一个可执行的 ksud：优先使用已安装的 KernelSU 及其变体管理器提供的 libksud.so；其次使用当前开机 root 通道可见的 /data/adb 下已有 ksud（如 /data/adb/ksud、/data/adb/ksu/bin/ksud）或已校验的官方 v3.3.2 下载；不会使用 /data/local/tmp 等可被普通 shell 写入的位置（GPL-3.0，固定大小/SHA-256）。应用不随包分发 ksud；下载/执行由用户触发。首次没有 ksud 且没有其他 Root 通道时运行引擎，会先提示“下载并继续/仍然运行/取消”，避免内核层已加载 KSU 后才发现无法启动守护。
  - 同一 boot 内 KernelSU 已经加载时，GhostLock root script 不会再次调用 `KSUD` wrapper；守护若已死亡，只能重启后重新走引擎，或另找引擎 hook。无管理器、KSU 已加载的新开机，仍可能需要 Shizuku/管理器。
  - app UID → daemon 连接已在无 Activity 测试 APK 上通过 filesystem 和 abstract 两路验证（targetSdk 28/30）；真实 GhostLock root child 的 SELinux 域、ksud 加载后的守护权限、无管理器新开机仍未在真机验证；这是实验性通道。SELinux/域不匹配时可能只能到 uid 0 或回退，不能当作“已支持”。
- **模块列表/开关**：读取 `/data/adb/modules`，可确认后写/删 `disable`（`zygisksu`、`zygisk_vector` 保护）；模块列表和进程只读。修改通常重启/重启相关进程后生效。
- **模块更新只读检查（ZAMR / Module-Updater 启发）**：模块页可点击“检查已装模块更新（只读）”，仅下载各模块 `updateJson` 的小 JSON，比较 version/versionCode 并显示来源主机、zipUrl 主机、远端版本与截断的更新说明；**不下载 zipUrl、不安装、不轮询、不修改模块**。网络失败或字段不足显示“无法判断”，不显示“已是最新”。
- **模块兼容性（事件触发）**：读取已装模块元数据，在进入模块页/刷新/操作前后显示兼容性；不做后台轮询。结果可能误报/漏报。
- **模块安全审计（动作触发）**：运行模块前只读扫描白名单模块的脚本和配置，并展示静态/运行期发现；只有用户确认后才继续。另提供“模块 ZIP 预检 / 安装”：先选择本地 ZIP 只读检查结构、脚本和与已装模块的冲突；当前有 Root/Shizuku 通道时，审计后还会二次确认，才调用 ksud module install。审计不保证无害，安装需用户主动确认，应用不会自动重启；ksud 安装通过现有 Root 通道执行，脚本只在一个通道运行一次，退出码/输出经版本化结果帧回传，失败会显示真实 ksud 输出而不是误报成功。
- **启动历史与启动风暴提示（RescueX 启发）**：本地记录成功启动（bootCount/uptime/构建指纹，仅本机），工具箱可查看；最近 20 分钟达到 3 次会提醒“疑似启动风暴”；首页也会显示一次性提醒卡（仅提醒）。它只是提醒，不是诊断；无法发现卡在开机早期阶段的故障，构建指纹变化可能只是 OTA；不会自动禁用模块或重启。
- **应急配置备份（手工快照 v2 / 差异恢复）**：用户点击“备份当前开关”保存 v2 手工快照（id/name/version/enabled、保存时间、boot_id、通道）；模块切换和运行前自动快照写入独立 key，**不会覆盖手工快照**。恢复前列出“将修改/跳过”的差异清单，只对快照中存在、当前仍存在、版本未变、非核心保护的模块写/删 disable 标记；不恢复模块文件，也不替代备份/救砖。旧版只有 id/enabled 的备份仍兼容读取，但恢复前只做存在性/保护检查。
- **有序热启动**：白名单 `zygisksu →（必要时一次 Zygote 热重启）→ zygisk_vector → KernelSU-Tuner → FreePPS`；失败停止后续步骤，每 boot 最多一次 Zygote 重启，有步骤日志和状态锁。不会冷重启，不会执行需要冷重启的模块。热重启会关闭本应用并重启系统界面。
- **MIUI 主题扩展（“签证”模块）**：它是 legacy Xposed 模块 `me.purainity.miuithemeextension`，不是 KernelSU 模块。由 Vector 在 system_server 重启后加载，因此不能排在 Zygisk/Vector 之前；用户需在 Vector 中启用并设置作用域（系统框架、主题壁纸、智能助理、系统桌面）。首次启用按其要求重启；本应用不会自动改 Vector 作用域。已检测到设备安装的版本并在应用内提示。
- **启动历史/账本**：本机记录最近启动和临时 Root 运行状态，用于中止/重复重启提示；`BootReceiver` 只记录启动历史，不做开机自动 Root。
- **性能监视/模型建议**：CPU、GPU、内存、缓存、Swap；本地规则 + 可选 OpenAI 兼容网关诊断。模型只给建议，不自动执行 Root/模块操作。
- **安全**：API Key 使用 Keystore；网络只允许 HTTPS 或本机回环 HTTP；下载 ksud 只访问 GitHub 官方域名（github.com、api.github.com 及官方 release-assets CDN），固定大小/SHA-256 校验，校验失败即删。自建守护校验 token 和 peer UID，清理 data 时退出；未启用开机自启。权限只有 INTERNET、Shizuku API_V23、RECEIVE_BOOT_COMPLETED、APK 安装用的 REQUEST_INSTALL_PACKAGES、可选状态通知用的 POST_NOTIFICATIONS、可选悬浮球用的 SYSTEM_ALERT_WINDOW 与 FOREGROUND_SERVICE；不申请 CAMERA、READ_LOGS、PACKAGE_USAGE_STATS、存储或电话状态权限。

## 硬边界（必须知道）

- 82 个 profile 之外的内核不支持；需要 Android 12+、arm64-v8a。没有新的 profile 或合适的漏洞时，不提供“下一个版本一定支持”。
- 无法保证不砖、不丢数据。模块载荷、内核 root child、SELinux permissive 窗口、厂商加固差异、错误的 profile/时序都可能造成不可恢复的后果；当前没有完整的救砖/回滚能力。
- 没有管理器时 app 本身不会获得 KernelSU 标准 su；自建守护只是应用自己的 root 通道。别把它当作可给任意 app 授权的管理器。
- 同一 boot 已加载 KernelSU 后 wrapper 不会再被调用；当前引擎没有再次拉起已死亡守护的入口。该限制会直接影响“只装本应用”的可持续性。
- 模块 ZIP 预检通过后可由用户确认调用 ksud 安装；不负责自动卸载或自动重启。热启动只覆盖四个白名单模块，任何其他模块不会被自动执行。模块安全审计与 ZIP 预检都只是启发式，不是防砖保证；模块安装脚本可能改变设备，请只安装可信来源。
- Xposed/主题模块（MIUI 主题扩展、HyperCeiler 等）不在 KSU 模块串行链中；需要 Vector 作用域和目标应用重启。当前不自动修改 Vector 作用域。
- 工具箱的系统日志需要可用的 Root 或已授权的 Shizuku shell；没有时明确不可用。日志可能含账号/token 等敏感信息，仅保存本机，分享前自行检查。
- 方案索引的在线数据、自报成功次数和模型建议都可能不准；互联网服务会看到请求 IP。
- 当前没有自动开机 Root。冷重启后临时 Root/KernelSU/自建守护都会消失。

## 构建与测试

环境与依赖：`javac`、`aapt`、`zipalign`、`apksigner`、`/usr/bin/aidl`、`/usr/lib/android-sdk/platforms/android-23/android.jar`；项目自带 `r8.jar`、Shizuku API 13.1.5 与 AndroidX annotation。签名密钥不随源码分发，构建时通过外部 `KEYSTORE`/`KS_PASS` 提供。

```
cd /root/workspace/rootapk
sh build.sh                         # 产物 out/root.apk
sh test/hot/run.sh                  # 67 项
sh test/module/run.sh               # 111 项
sh test/root/run.sh                 # 71 项
sh test/scheme/run.sh               # 162 项
sh test/tools/run-devicetools.sh    # 86 项
sh test/tools/run-toolbox.sh        # 105 项
sh test/tools/run.sh                # 79 项（APK 安装助手）
sh test/diag/run.sh                 # 2302 项（离线诊断矩阵 / 记忆 / 候选排序）
sh test/wizard/run.sh               # 12 项（状态机超时/重试/清理）
sh test/capability/run.sh           # 1686 项（能力包校验 1668 + 本机记录 18）
sh test/compat/run.sh               # 803 项（矩阵与 profile 索引一致性）
sh test/ai/run.sh                    # 18 项（AI token/费用估算）
sh test/session/run.sh               # 15 项（限时清理时间计算）
sh test/resilience/run.sh            # 68 项（通道选择/退避/死亡分类）
sh test/bootguard/run.sh             # 89 项（启动状态机/恢复计划）
sh test/moduleplus/run.sh            # 160 项（模块回滚/日志过滤/能力包导出）
sh test/isolation/run.sh             # 1077 项（内核异常解析/只读隔离自检）
sh test/platform/run.sh              # 17 项（内存/IO 白名单与解析）
sh test/terminal/run.sh              # 23 项（终端高风险模式 + 滑动确认 + 触发布局策略）
```

源代码编译前 AIDL 由 `build.sh` 重新生成。另有 `reports/` 下的研究/集成报告（GhostLock 协议、多 profile、模块安全、热启动、自建守护等）。

## 第三方与许可

- **本应用自身源码**：Apache-2.0；根目录 `LICENSE`，内置副本 `assets/licenses/Project-Apache-2.0.txt`。
- **GhostLock/LSPrivilege**：Apache-2.0；原生引擎与 82 个 profile 原样分发，详见 `assets/ghostroot/NOTICE.md` 和 `LICENSE`。引擎以 `--ghostlock-app-call` 入口调用，profile 通过 stdin 传入。
- **KernelSU ksud**：不随 APK 分发；用户确认后从 GitHub 官方 v3.3.2 release 下载，GPL-3.0（kernel/ 为 GPL-2.0），固定 SHA-256/大小校验；来源、源码和 GPL 文本见 `assets/licenses/KernelSU-NOTICE.md`、`KernelSU-GPL-3.0.txt`。也可使用已装 KernelSU 系管理器提供的 libksud.so。
- **Shizuku API**：13.1.5（MIT；上游 https://github.com/RikkaApps/Shizuku-API）。APK 只打包其 api/provider/aidl/shared jar，不包含 Shizuku 管理器本体；完整文本见 `assets/licenses/Shizuku-MIT.txt`。
- **awesome-temporary-root**：方案数据快照，仅离线兜底；来源与抓取时间见 `assets/schemes/NOTICE.md`。
- 未复制 DirtyFrag（GPL-2.0）、Shark-en（GPL-3.0）或无 LICENSE 的 RootMyVivo 源码；产品功能为本项目独立实现/设计借鉴。自建守护和 wrapper 是项目代码，不是 KernelSU 的一部分。

## 主要文件

- `src/com/dsh/perf/root/MainActivity.java`：首启门禁、授权、主页、方案、模块、性能、引擎与模块/热启动 UI。
- `TabBar.java`、`EngineHubActivity.java`、`SettingsActivity.java`：四 Tab 固定骨架、注册表驱动功能中心、设置页。
- `FeatureMeta.java`、`FeaturePlugin.java`、`FeatureRegistry.java`、`FeatureBuiltins.java`、`FeatureUi.java`、`FeatureStore.java`：功能元数据、注册/搜索、统一卡片与详情抽屉、固定与磁贴指向。
- `MetricBus.java`、`DeviceMetrics.java`、`CpuGpuBench.java`、`TunerQuickActions.java`：单一采样线程、首页 CPU/GPU 锁频台与快捷预设确认。
- `SessionSpoofManager.java`、`SessionHideMask.java`、`SessionSpoofPolicy.java`、`SessionProfile.java`、`SessionSpoofActivity.java`、`AntiDetect.java`：v0.30/0.30.1 会话挂载、属性、真实隐藏、反检测、看门狗与诊断；契约见 `docs/SESSION_SPOOF.md`。
- `QuickCenterActivity.java`、`AutomationPolicy.java`、`AutomationStore.java`、`AutomationService.java`、`AutomationActivity.java`、`ForegroundApp.java`：磁贴状态、快捷面板与本地自动化的判定、前台服务、配置和只读前台探测。
- `DataSheet.java`、`DangerActionActivity.java`、`PinnedTileService.java`：通用双列数据抽屉、外部动作滑动确认页、系统快捷磁贴。架构说明见 `docs/ARCHITECTURE.md`。
- `RootBridge.java`：su 检测、直接 su/shell su 脚本、模块读取/启停、进程；回退顺序为直接 su → 自建 daemon → Shizuku。
- `GhostRoot.java`：82 profile 匹配、校验、GhostLock 调用、引擎结果/日志。
- `RootBootstrap.java`、`RootDaemon.java`、`RootDaemonClient.java`、`SelfRootConfig.java`：自建 Root 守护、wrapper、token/socket 客户端。
- `KsudDownloader.java`：官方 ksud 的受限下载与校验；能访问 api.github.com 而 github.com 不通时，先经 GitHub Release Asset API 取官方资产地址，再回退 release 链接；两路都做固定大小/SHA-256 校验。
- `ModuleStateSnapshot.java`：模块手工快照 v2 的序列化、版本/转义与持久化格式（纯 Java，有主机测试）；`BootStorm.java`：成功启动记录的风暴阈值与构建指纹变化提示（纯 Java，有主机测试）；`ModuleUpdateCheck.java`：只读 updateJson 版本比较（主机测试用 test/libs 的 org.json jar，不进入 APK）。
- `ModuleSafety.java`、`ModuleProbe.java`：模块 ZIP/脚本/运行期审计与采集；`HotStartModules.java`：有序白名单热启动；`ModuleStateSnapshot.java`：手工快照 v2 与差异预览；`ModuleUpdateCheck.java`：只读更新检查。
- `ShizukuBridge.java`、`ShellService.java`、`IShellService.aidl`：Shizuku 权限与 shell/root 脚本通道。
- `ToolboxActivity.java`：工具箱入口与页面；`DeviceTools.java`、`AppInventory.java`、`LogTools.java`、`ApkInstallHelper.java`、`InstallResultReceiver.java`：标准 API 的设备/应用/日志/APK 安装工具；`DiagnosticsSummary.java`：不含密钥的支持包文本；`ModuleInstaller.java`：ksud ZIP 安装与退出码标记。
- `BootHistory.java`、`BootReceiver.java`：本机启动历史；`DeviceInfo.java`：设备身份；`Scheme*`：品牌方案索引。
- `assets/legal/`：设备授权与风险声明（0.3.3）；`assets/ghostroot/`：引擎/profile；`assets/schemes/`：方案快照；`assets/licenses/`：KernelSU 说明。


## 内置终端（0.13.0）

工具箱新增「终端（ADB / Root）」：

- ADB 模式：通过 Shizuku UserService 以 shell uid 2000 执行 `/system/bin/sh -c`；
- Root 模式：优先通过已授权的 Shizuku shell su 执行，失败时回退本应用的常规 Root 通道；
- 支持管道、重定向、`&&`/`;`、命令历史、清屏；每条命令独立执行，30 秒超时；
- 输出仅保留在当前页面内存中，不写日志、不上传；命令可由用户自行复制/选择。


## 临时 Root 优先与便捷优化（0.13.0）

- 首页与工具箱会自动探测 Shizuku shell su，临时 Root 就绪时不再一直显示“尚未检测”；
- 首页新增“终端”快捷入口，直接打开内置终端；
- 终端默认使用 Root 模式，优先走 Shizuku shell su / 自建守护 / su，ADB 模式仍为 uid 2000；
- 终端提供 id、内核、包列表快捷命令，可历史回填、复制输出、清屏；
- 已识别到临时 Root 通道时，常规 Root 操作优先走临时通道，避免卡在应用直接 su 授权上。


## 安全加固（0.13.0）

- 内置终端新增高风险命令二次确认：联网下载/上传、管道执行、安装/卸载应用、修改权限、写系统设置、删除/覆盖数据、改系统权限或重启等；不改变正常命令能力。
- Shizuku UserService 通过进程名绑定当前应用 UID，所有脚本/读取/探测入口都只接受该 UID；UserService 版本升级到 8，旧服务进程会被 Shizuku 丢弃。
- 所有可供外部触发的高权限组件保持不导出：ToolboxActivity、InstallResultReceiver、BootReceiver 均 exported=false；仅入口 MainActivity 与 ShizukuProvider 保留必要导出，且后者由系统权限保护。
- 自建 root daemon 继续使用 256-bit token + SO_PEERCRED appUid 双重认证，socket/token 仅放在应用私有目录。
- 网络请求继续由 UrlPolicy/Net 限制为 HTTPS 或本机回环 HTTP，禁止自动跟随重定向与外传任意文件；社区计数只发送方案哈希，不含设备标识。
- 终端输出仅保存在当前页面内存，不写日志、不自动上传；命令历史不落盘。

- APK 安装结果回传必须带进程内随机 token，且只允许启动系统安装器/权限控制器的确认界面，防止被伪造的 PendingIntent 拉起任意 Activity。
- 已移除浏览方案卡片时的自动计数查询；只有本机方案执行成功时才匿名累加计数，不在浏览阶段向第三方暴露访问行为。


## 0.13.0：极客状态与安全自检

- 首页增加 ROOT / SELinux / 内存 状态胶囊，按完整 Root、临时 Root、Shell Root、未授权动态变色；
- SELinux 用本机实时检测结果，强制/宽容/禁用分别用绿/黄/红标识；
- 本机信息支持长按或按钮复制设备报告、调用系统分享；
- 新增环境自检评分：Bootloader、SELinux、开发者选项、安全补丁时效、Shizuku 授权与 Root 级别；
- 按钮和可点卡片加入轻微触感反馈；
- 仍不做绕过银行/游戏检测的 Root 隐藏或检测规避。

- 日志抓取/查看/分享前自动隐藏 serial、IMEI/MEID、Android ID、MAC、IPv4 等常见标识；仍建议人工复核。


## 0.13.0：统一引擎与一键向导

- 新增 `RootEngine` 统一接口（probe / prepare / inject / verify / recover / cleanup），以及 GhostLock、Shizuku/ADB 适配器和 `EngineRegistry` 注册/推荐层；
- 首页新增“一键向导”，按“检测 → 匹配 → 快照 → 执行 → 校验 → 失败清理”推进；
- 执行前保存 SELinux/启动快照；失败时尝试恢复 SELinux 并清理；
- 当前向导只执行精确匹配的 GhostLock；不匹配时推荐 Shizuku/ADB 降级通道；
- 仍不提供绕过银行/游戏检测的隐藏或反检测。

- 新增脱敏诊断包：设备摘要、Root/SELinux、执行前快照、最近 logcat、dmesg/模块摘要打成 zip；只读 ContentProvider 一次性授权分享。
- 引擎注册表增加“已有临时 Root 通道”，检测到 shell su 时优先推荐“无需重复注入”。


## 0.13.0：自包含 Runtime 第一版

- 一键向导在注入前自动准备 selfroot wrapper；缺少 ksud 时由应用联网下载官方 ksud，按固定大小/SHA-256 校验，不再强制安装 KernelSU 管理器；
- 方案页改为“引擎与方案中心”，显示 GhostLock、ksud 缓存、自建 Root 守护、Shizuku/ KernelSU/APatch 可选兼容状态；
- 主路径是内置 GhostLock/自建 Root 守护，外部管理器为可选兼容；Shizuku 安装与启动仍需其本体或 ADB/root，不在本应用内冒充。

- “引擎与方案中心”增加“准备/补齐依赖（ksud + selfroot）”：应用内下载并校验官方 ksud、生成 selfroot wrapper，不要求先装管理器。
