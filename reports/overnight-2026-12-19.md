# 夜间持续任务记录（2026-12-19 00:14 – 07:30）

目标：用户睡觉期间保持设备运行、屏幕常亮且不自动锁屏；每小时检查 goal、检索临时 Root/模块管理软件的新组件并择优独立实现，持续测试/打包。01:34 用户把验收时间改为 07:30，并把目标改为 Liquid Glass 深色 UI 改版 + 性能优化；完成后仍保持设备状态等待用户验收。

## 01:55 UI 0.8.0（为 07:30 验收准备）

- 0.8.0 / versionCode 20 已构建、安装、截图；首页采用液态玻璃深色主题（标题发光、单行副标题、右上角呼吸灯、2×3 参数胶囊、绿色 Root 状态横幅、56dp 主胶囊、两列大卡片、2×2 小胶囊、12dp 间距）。
- 按压 spring 缩放（0.965，Overshoot 0.7）、顶部与按钮 40ms 错峰入场、背景预渲染弥散光晕约 12fps、空闲 30 秒暂停触摸恢复；Toolbox 长列表页使用静态预渲染背景；未使用逐帧全屏模糊。
- 性能：冷启动 206–271ms；首页有交互 CPU 8.8% 单核、空闲 30 秒后约 0.0%；连续滑动 0% Janky、99th 5ms、Missed Vsync 0；RES 约 153–165MB。
- 全量测试：static QA PASS=36；hot 67；module 5 项；root 71；scheme 162；devicetools 86；toolbox 105；APK 0。真机 UI 冒烟：展开信息、性能监视、工具箱、检测 Root 均通过。
- 产物：`/sdcard/Download/DSH-Go/调频Root-0.8.0.apk`、`-源码.zip`、`-首页.png`、`-首页Root.png`、`-工具箱.png`、README、SHA256、UI 验收报告。SHA-256 `9f927a12393fa61de6913f98e7165d8dff1500a75f4cfaca88687a73d036eb12`。
- 详见 `reports/ui-liquid-glass-0.8.0.md`。

## 08:02 0.9.0 CPU/GPU 调频（前身协同版）

- 工具箱新增 CPU / GPU 调频：四档预设、每 CPU 簇调度器/最小/最大频率、GPU 最大频率；设备实际 OPP 选择、回读重试、首次修改前备份和恢复。
- 发现手机旧调频后端（perfweb lockd，模式 max）与 KST 已安装；实现为：检测到旧 perfweb 锁频守护时通过其 profile 写入并由其维持，KernelSU-Tuner 自动/看门狗活跃时提示冲突；旧后端不在时走独立 sysfs 后端。
- 真机验证：Root 可写，4 个 CPU policy、Adreno750v2；通过旧后端应用「省电」成功（CPU0 672–1248MHz、CPU2 729–1708MHz、CPU5 729–1612MHz、CPU7 787–1593MHz，GPU 231MHz），恢复成功；随后已把旧 perfweb 原 profile/mode 恢复为 max，保留原状态。
- KernelSU-Tuner 的 AUTOPILOT/APPWATCH/WATCHDOG 均关闭，但模块仍在；页面提示冲突。CPU 当前可见 95°C 温控限频，因此无法保证高于温控上限的目标；页面显示实际回读。
- 0.9.0 / versionCode 22，APK SHA-256 `29fb2fd29f38a3206de830fcb0e3c589dd24ff7727d5b1721abc75c04da99f9d`；全量测试通过。产物归档 DSH-Go。
- 详情 `reports/tuner-0.9.0.md`。

## 00:14 设置

- 已创建 goal（id goal-520cab6f-e799-4b82-92ec-4c5cd709cf01，active，max rounds 100）。
- 已创建每小时 schedule：00:14 创建，01:00/02:00/03:00/04:00/05:00/06:00 触发，提示检查 goal、检索新组件、更新报告。
- 设备：127.0.0.1:5555（与 emulator-5554 同一实例，serial 76d164b4，boot_id dc413cee-...）。
- 00:14 屏幕状态：Awake，充电中 100%，AC powered；已设置：
  - screen_off_timeout = 2147483647
  - stay_on_while_plugged_in = 15
  - lock_screen_lock_after_timeout = 2147483647
  - `svc power stayon true`
  - 前台无锁屏；顶部为 DSH app 或本应用。每轮开始时复核屏幕常亮。

## 00:14–00:20 测试与发现

- 用户已在 00:14 授权夜间运行；用户睡后恢复 UI 测试（qa-emulator-070）。
- 0.7.0 在设备上由一轮 QA 升级安装（0.5.0→0.7.0，数据保留），门禁/授权结果已存在但 UI 过程来源未知，阶段报告记录了限制。
- 接口测试（后台）结果：GitHub API search、CountAPI、gcore jsDelivr、本机 WorkBuddy 7863（可达但无 key 时 401）、mock 7864 可达；raw.githubusercontent.com 的 TLS 被重置。
- 已修复（0.7.1）：方案索引按 official raw → gcore jsDelivr → GitHub Contents API → 本地缓存/seed 回退；方案卡增加“镜像”入口；重建/测试/静态 QA 通过并打包 0.7.1（未安装）。
- Shizuku UserService 进程 `com.dsh.perf.root:shell` UID 2000 存在；KSU shell su 可用；KSU ksud 存在 `/data/adb/ksud`，支持 `module install`。

## 夜间功能轮次 1（进行中）

从 RescueX/ZAMR/Veyra/HOneClick 等工具借鉴设计（不复制代码）：

1. **模块 ZIP 安装**（ZAMR 风格）：在模块 ZIP 预检后，用户可二次确认并调用 ksud module install；处理 Shizuku 通道退出码（echo marker），安装超时/异常明确提示；用户确认前不执行。新增 `ModuleInstaller.java`，MainActivity 预检对话框集成。
2. **诊断摘要/支持包**（Veyra 风格）：汇总设备、Shizuku、Root、引擎账本、启动历史、模块、应用/日志计数，不含 API Key/token；新增 `DiagnosticsSummary.java`，Toolbox 增加入口。
- 上述两项已编译通过，尚未构建 APK/安装；需等待 UI 0.7.1 测试结束后构建 0.7.2 并实测。

## 风险/待办

- UI 0.7.1 完整测试正在运行（用户已睡，屏幕常亮）。
- ksud 完整下载 7MB 及 SHA 校验仍待验证；本次 UI 测试正在重试。
- 模块安装实际效果需用无害测试模块验证（安装→列表→卸载→清理），不要在用户设备留下测试模块。
- 07:00 前最终打包、安装验证、报告。

## 00:20–00:39 0.7.1 UI QA（子代理中断，保留证据）

- QA 子代理继续用 0.7.1 测试（安装成功，versionCode 8）。它在 00:22 前已完成：
  - 0.7.1 首页：Root 检测成功——KernelSU late-load / GhostLock，仅 shell 通道可用；Shizuku shell su 可用。
  - 方案页：raw 失败后镜像/API 回退生效，小米品牌 72 个机型/方案，数据更新于 12-19 00:22；卡片显示“来源 / 镜像 / Loader”。
  - 联网模型诊断：将 Base URL 改为 `http://127.0.0.1:7864/v1`、模型 `qa-mock`、假 key 后，得到 QA-MOCK 回包（接口链路通过）。
  - ksud 下载：两次失败（unexpected end of stream / Read timed out），未完成 7MB 文件及 SHA 校验。
- 00:38 子代理以 TRANSPORT 失败，无收口报告；它没来得及测试工具箱、应用管理、日志抓取、APK 安装助手等。旧阶段报告仍是 0.7.0 内容，不能把未测项记为通过。
- 失败后由 lead 只读核对：主机可访问 GitHub（200），手机默认网络正常、airplane_mode_on=0、ping 通，ADB 两个入口都在，boot_id 仍为 dc413cee...，设备未重启；前台被切回 DSH app。用户提醒“不能断网、不能关机重启”，已写入 goal。
- 测试遗留（待清理）：app prefs 的 engine_base 被 QA 改成 7864、engine_models=qa-mock、假 API key；需要在后续恢复为原 `http://127.0.0.1:7863/v1` 并清除测试 key。0.7.1 已安装；0.7.2 尚未安装。

## 下一轮计划

1. 构建/测试 0.7.2（模块 ZIP 安装 + 诊断摘要）；
2. 提高 ksud 下载可靠性（超时/重试/恢复）并识别已有 `/data/adb/ksud`；
3. 按调研 P1 修复模块备份覆盖风险：手工快照与自动事务分离、恢复前差异预览；
4. 精简 UI 测试时长，避免 DSH 长时间后台导致传输失败。

## 00:41–00:43 0.7.2 构建与安装

- 版本 0.7.2 / versionCode 9；新增 ModuleInstaller + ZIP 审计后安装确认；Toolbox 诊断摘要；README 更新。
- 主机测试：静态 QA PASS（36/0/1）；hot 67、module 111、root 71、scheme 162、DeviceTools 86、Toolbox 105、APK 79 全部通过。
- 构建：`out/root.apk` 958,734 字节，SHA-256 `9fda5968ea42c2b624e3b0db4d30d15368ba5abe646e91c38cd79e564163bdc8`。
- 已通过 adb 后台安装 0.7.2（未卸载/清数据）；短启动 MainActivity 未见 FATAL/AndroidRuntime，随后切回 DSH 前台。屏幕仍 Awake；boot_id 未变；网络未动。
- 0.7.2 新 UI 功能（诊断摘要、ZIP 安装二次确认）尚未实机点测；ksud 下载可靠性、P1 快照仍是待办。
- lead 仍在观察：DSH 保持前台优先；后续 UI 操作尽量短，避免影响网络/传输。

## 00:43–00:48 0.7.3：事务快照 + ksud API 回退

- P1 实现（RescueX 启发）：
  - 新增 `ModuleStateSnapshot`（schema v2，id/name/version/enabled、boot_id、通道、时间），纯 Java，有主机测试。
  - 手工“备份当前开关”只写 v2；模块切换/运行前快照写到独立 auto key，不再覆盖手工快照。
  - 恢复前 `preview` 生成“将修改/跳过/无需变更”清单；只写快照内、当前仍存在、版本未变、非核心模块；旧版 id/enabled 备份兼容读取。
  - `test/module/ModuleStateSnapshotTest` 通过（roundtrip、diff、转义、版本不符/缺失/保护跳过）。
- Ksud 下载：主机测试发现 github.com 直连可能 connect timeout，但 api.github.com 可访问且官方 release-assets 可下载（Content-Length 6976520）。`KsudDownloader` 现先向 GitHub Release Asset API 取同名官方资产地址，再回退 release URL；只访问官方域名，连接 30s/读 120s，固定大小/SHA-256 校验；已用主机 stub 实测 `resolveApiAssetUrl` 返回正确资产 URL（869780190）。
- 设备测试：用无害临时模块 `qa_night_test`（仅 module.prop）通过 `/data/adb/ksud module install` 安装，退出码 0，ksud 列表可见；`ksud module uninstall` 只标记删除需重启（未重启！），因此随后用 root 精确 `rm -rf` 测试模块目录与 modules_update，确认原 4 个模块未变、测试模块目录已消失。未重启设备。
- 0.7.3 构建成功：versionCode 10，`out/root.apk` 966,926 字节，SHA-256 `de032b15edb8be51572e532ebc9e842b11b2f334f9389dbc0b0ca2b68caeefdd`。
- 0.7.3 全量主机测试通过（QA 36/0/1；hot 67；module 111 + snapshot tests；root 71；scheme 162；DeviceTools 86；Toolbox 105；APK 79），已后台安装；短启动 MainActivity 无 FATAL，切回 DSH 前台，屏幕 Awake。
- 待办：0.7.3 新 UI 点测；完整 API 下载与 App 内下载回读；恢复 prefs 测试值；P2/P3 及下一小时调研。

- 00:49 主机完整下载验证：走 GitHub Release Asset API（官方 302 → release-assets）完整取得 6,976,520 字节，SHA-256 = `6f8bea8ebd31517fa78b0f49855d2eec1505d4bc9891fc1e565d760a3d12833c`，与固定值一致；耗时约 5 分钟。说明 0.7.3 的官方 API 回退路径可行，但 README/App 内的 30s 超时问题已改为读 120s。仍需 App 内实测下载回读（避免长时间占前台）。

## 00:50 0.7.3 实机短测

- 0.7.3 安装在设备上后，用短 UI 会话验证：首页正常、点击“检测 Root”得到 KernelSU late-load / GhostLock（仅 shell 通道可用）。
- 模块与进程页：模块 ZIP 预检 / 安装卡片存在；应急配置备份显示“上次手工模块开关快照：12-19 00:50（v2，含版本元数据）”；恢复预览对话框为“没有可恢复的模块变更；将修改 0 个，跳过 2 个（zygisk_vector、zygisksu 核心），无需变更 2 个”。说明手工 v2、差异预览、核心跳过均工作。
- 全流程约 1 分钟，测试后立即切回 DSH 前台；屏幕 Awake，网络/ADB 未动。0.7.2 的 Toolbox 诊断摘要、ZIP 安装二次确认 UI 尚未点测；待下轮。

- 00:52 把 KsudDownloader 的主体拆成 `downloadTo(File dir, File target, cb)` 以便主机直测；同一份代码（官方 API 取资产 → 跟随 release-assets → 固定大小/SHA）在纯 JVM 下载完成：6,976,520 字节，SHA-256 `6f8bea8e...12833c`，与固定值一致。0.7.3 APK 是在此次纯重构前构建的（功能相同），最终打包时需再构建一次以保持源码/APK 一致。

## 00:53–00:59 0.7.4：诊断摘要修复

- 发现：诊断摘要中的 `AppInventory.list()` 在 Android 16/HyperOS 会触发“是否允许获取已安装的应用信息”弹窗，导致摘要阻塞；这不是崩溃。移除该调用，改为说明“应用清单未主动读取，避免触发系统询问；可到工具箱 → 应用管理按需查看”。
- 0.7.4 构建：versionCode 11，966,926 字节，SHA-256 `c99873367a8d46cefb5a7c0ebe18429532e643d80b34c93e343851e4efd8e19f`；全量测试通过（QA 36/0/1；hot 67；module 111+snapshot；root 71；scheme 162；devtools 86；toolbox 105；APK 79）。
- 已安装 0.7.4；短 UI 测试：工具箱 → 诊断摘要（含设备、Shizuku、Root、模块等）正常返回，无系统弹窗，随后切回 DSH。屏幕 Awake、网络未动。
- 仍未清理：engine_base=7864 / engine_models=qa-mock / 假 API key；需要在不弹系统权限的前提下，用应用内设置页恢复 7863 默认并清除假 key。mock 7864 可能仍在主机监听。

## 00:59–01:00 第 3 轮：同 boot 重复运行防护（GhostRoot v45 启发）

- 整点检索来源：GhostRoot v45（同 boot 二次开火导致 RCU stall / panic_on_rcu_stall / PS_HOLD 硬复位事故）、RootMyVivo/InfinityLock/HOneClick、Module-Updater-Rust 等。
- 采纳：在 `runRootEngine` 入口加高风险确认。当前 boot 已尝试运行过、或当前已有可用 Root（direct/临时/Shizuku hot）时，先显示说明框：
  - “同一开机周期重复触发内核漏洞链，存在内核崩溃、RCU stall 或硬重启风险”；
  - 显示现有运行账本；默认负按钮取消；用户点“仍要运行”才进入原来的 ksud 准备/执行流程；
  - 不设置全局每 boot 硬上限，保留用户明确确认的重试路径；不自动重试。
- 版本 0.7.5 / versionCode 12，SHA-256 `178c3be6295c40135e4f4e986d6097fab98dd957d4f48dfb4c0b4ede19d4f114`；全量主机测试通过，已安装。屏幕 Awake、网络正常、boot_id 未变。

## 01:00–01:02 第 4 轮：清理测试状态 + 已有 ksud 发现

- 清理：force-stop 后通过 root 精确重写 app 的 `rootkit.xml`（保留 inode 属主/上下文 u0_a369:u0_a369 660 / app_data_file）：engine_base 恢复为 `http://127.0.0.1:7863/v1`，engine_models 恢复为 `cn:deepseek-v4.1-flash,cn:deepseek-v4-pro`，删除 QA 写入的 `engine_key_enc` / `engine_key_iv`（假 key 密文）。未清设备授权/同意记录。
- 0.7.6 / versionCode 13：`probeSuperEngine` 在 root 通道可用时探 `/data/adb/ksud`、`/data/adb/ksu/bin/ksud`、`/data/local/tmp/ksud`；`ksudSourceReady`/`prepareSelfRootWrapper` 优先复用已有 ksud（仍优先管理器 libksud.so、官方已校验下载）。0.7.6 SHA-256 `28c3d5d5872bf2765a4e6d7bfad6ef5c49d648478c34168ad9f19b987fe759e4`，全量主机测试通过，已安装。
- 短 UI 验证：首页检测 Root 成功；超级引擎页显示“自建 Root 守护：ksud 已就绪（当前开机已有的 ksud（/data/adb/ksud））”，不再提示下载。屏幕 Awake、网络正常、DSH 已切回前台。
- 未做：同 boot 重复提示的 UI 实点（逻辑已编译；现设备已有 Root/热模块，按钮部分隐藏）；P2/P3 下轮继续。

## 01:00–01:04 第 5 轮：启动历史 / 启动风暴提示（RescueX）

- 第 2 次整点检索（00:59/01:00）来源：PicoBox、Module-Updater-Rust、RescueX、VivoRoot/InfinityLock 等。采纳 RescueX 的“启动风暴提示 + 手工快照”设计，但明确不做自动禁用/自动重启（普通 App 看不到早期 boot 故障）。
- `ModuleSafety.BootRecord` 增加可选 buildFingerprint；`BootHistory.record` 记录 `Build.FINGERPRINT`（仅本机）；旧记录兼容。
- 新增 `BootStorm`（20 分钟窗口、3 次阈值、构建指纹变化提醒；纯 Java 测试 `BootStormTest` 通过：阈值/旧记录/构建变化/免责声明）。
- Toolbox 增加“启动历史与风暴提示”入口：显示最近记录与提示、不自动停用模块；已实机短测：显示“最近 20 分钟记录到 0 次成功启动，未达到提醒阈值”，并列出 23:57:09 旧记录；无崩溃，切回 DSH；屏幕 Awake。
- 0.7.7 / versionCode 14，`out/root.apk` 971,022 字节，SHA-256 `7fc6c927c449108e36f33314d31d433285095fed87bbe1c4c9cb34fe35d49fd1`；全量主机测试（含 BootStorm）通过，已安装。

## 01:08–01:13 夜间审查与 P1/P2 修复

- 只读审查报告：`reports/overnight-review-1.md`。无 P0；2 个 P1（ModuleInstaller 失败通道/跨通道重放、/data/local/tmp ksud 信任边界），8 个 P2。
- 已修：
  1. **root 脚本结果帧**：新增 `RootScriptFrame`（退出码/超时/长度+正文），ShellService 失败也回传；Shizuku UserService version 4→5；app 解析帧；失败信息/输出不再丢失。
  2. **安装只执行一次**：`RootBridge.runRootOnce` 在任一通道实际执行后立即返回（含非零/超时），ModuleInstaller 使用它；超时统一读 60s；缺少 `MODULE_INSTALL_RC=` 时报告“结果无法确认”，不再直接当成功。
  3. **ksud 信任边界**：探测与安装候选移除 `/data/local/tmp/ksud`，只接受 `/data/adb/ksud`、`/data/adb/ksu/bin/ksud`（及管理器 libksud/已校验官方文件）；root 路径使用前重新 test -x。
  4. P2：版本为空的当前模块保守跳过；诊断摘要不再主动 su/读模块（避免授权框与“模块为空”误导）；boot_id 读取失败不再清零尝试次数；恢复加忙标志/中途授权检查；下载只允许精确官方域名+HTTPS、先备份旧 ksud 再替换；派生 bootCount 首次不再多 1；BootStorm 加入墙上时钟提示。
- 新测试 `RootScriptFrameTest`；ModuleStateSnapshotTest 增加“当前版本未知/规范化”用例；全部主机测试通过。0.7.9 / versionCode 16，SHA-256 `73ae4230a7bc46006b783a5d64830db3829f56eaddf72b5164bdafbbc03f412d`，已安装；0.7.8 已先验证 Shizuku v5 root 检测/模块页可用。
- 尚未修/已知：P2-9 legacy 回退与卡片状态、P2-10 安装后列表核验、旧服务兼容只在 version5 重启后生效；ModuleInstaller 无自动化用例；最终需重新构建安装并做一次实际 ZIP 失败/成功路径测试（本夜未点）。

## 01:14–01:17 实机模块安装失败路径验证

- 用故意 `abort` 的测试模块 `qa_bad_module.zip` 走完整 App 流程（模块页 → 选择 ZIP → ModuleSafety 审计 → 二次确认 → ModuleInstaller → ksud）。App 显示“安装失败（ksud 退出码 1）：Error: Failed to install module script”，并展示 ksud 输出尾部；不再出现“没有可用的 su/退出码 -1”，确认 P1-1 的结果帧/不重放修复有效。
- 测试后清理 `/data/adb/modules/qa_bad_module`、`modules_update/qa_bad_module`（未重启），原 4 个模块仍在；删除 `/sdcard/Download/qa_bad_module.zip`；切回 DSH 前台，屏幕 Awake、网络正常。
- 版本 0.7.10（versionCode 17，含 legacy 回退文案、root ksud 复查、审查修复）已安装；SHA-256 `15f6c5a755644aa5e709d307a263f64d12482e33fe5e30d6eae3bc22468c756e`。全量主机测试通过。

## 01:18 复核

- 0.7.10 诊断摘要短测：从首页进工具箱 → 诊断摘要，数秒内返回（含设备、引擎账本、启动历史、应用清单未主动读取说明）；未出现 su/应用列表授权弹窗；无崩溃/ANR；切回 DSH 前台，屏幕 Awake。P2-2 修复有效。
- 已执行/验证：P1-1 失败路径实机通过；P1-2 移除 /data/local/tmp 信任；P2-1/2/3/4/5/6/7/8/9 已按审查报告处理（P2-10 仅改成功文案为“已执行，仍需核对列表/重启”，未加列表轮询）。

## 01:20 Toolbox 卡片复核

- 短 UI 会话依次打开并核对：系统属性（1838 项）、电池信息（100%、已充满）、温度传感器（74 个有效 zone）、屏幕信息（1080×2403 等）、相机能力（2 个，CAMERA 未授予，公开字段）、内存与存储（14.81 GiB 等）均正常返回；无崩溃。启动/关机信息因滚动方向未命中，记“本轮未测”，不算失败。已切回 DSH，屏幕 Awake。

## 01:21–01:22 Toolbox 日志抓取

- 从工具箱进入“抓取系统日志”，后台通过 root/Shizuku 抓取并保存成功：设备私有目录 `files/toolbox-logs/log-20261219-012110-427.txt`，273,974 字节；已切回 DSH 前台，屏幕 Awake，无 FATAL/ANR。UI 文本匹配脚本未识别到成功文案，但文件生成/大小可证；记为“抓取成功，UI 文案待核对”。

## 01:24–01:26 首页启动风暴提醒实机验证

- 0.7.11：首页加入疑似启动风暴横幅（仅提醒 + 打开工具箱入口）。
- 测试时临时把 `audit_boot_history` 注入 3 条 20 分钟内记录（构建指纹不同）并 force-stop/重启 Activity；首页显示“警惕启动风暴（仅提醒）”“最近 20 分钟记录到 3 次成功启动…”“相邻构建指纹不同：可能系统/OTA 更新”“真正卡在开机早期故障无法发现”等完整文案。
- 随后恢复备份的 rootkit.xml（原始 boot 历史/测试前状态）、删除测试注入文件、force-stop 后切回 DSH。屏幕 Awake；网络未动。

## 01:25–01:29 0.7.12：模块更新只读检查（ZAMR / Module-Updater 组件）

- 模块页新增“模块更新检查（只读）”：读取已装模块 `updateJson`，只请求小 JSON，比较 version/versionCode，显示来源主机、zipUrl 主机、远端版本、截断更新说明；不下载 zipUrl、不安装/修改模块、不轮询。
- 主机测试：新增 `ModuleUpdateCheckTest`（新版本、相同、version 字符串回退、缺字段、坏 JSON、来源主机）；测试使用 `test/libs/json-20240303.jar`（仅测试，不入 APK）。所有主机测试/静态 QA 通过。
- 实机验证（0.7.12）：用本地 HTTP 7870 的 update.json + 临时模块 `qa_update_test`（version 1.0/1 → 2.0/2）测试，App 输出“发现新版本（比较依据：versionCode）”，并显示来源主机 127.0.0.1；同时真实模块显示 KernelSU-Tuner 有 v3.6.2 更新、Vector 未发现更新、Zygisk Next 等。测试后删除临时模块/HTTP 服务，原 4 个模块不变；未重启。切回 DSH，屏幕 Awake、网络正常。
- 0.7.12 / versionCode 19，`out/root.apk` 983,310 字节，SHA-256 `488f302189ef6bb239105aa5529beefe329c38fdad34881ec05175d895ff436c`；已安装。
