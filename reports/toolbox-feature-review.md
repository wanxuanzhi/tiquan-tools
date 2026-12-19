# 工具箱功能评估：把“Xiaomi 14 工具箱”做成通用 Android 能力

- 日期：2026-12-18（Asia/Shanghai）。
- 范围：只读分析；未修改源码、资源、清单、版本或构建产物，未操作设备。
- 基线：调频·Root 0.6.0，minSdk 24 / targetSdk 28。当前 `build.sh` 用 android-23 的 `android.jar` 编译，因此 API 24 以上的接口要么反射 + `SDK_INT` 门禁，要么先单独升级编译基线，不能直接调用。
- 并行提示：写报告时工作区已经出现 0.7.0 首页入口、`ToolboxActivity`、`REQUEST_INSTALL_PACKAGES` 和协议 0.3.3 的改动。本报告不验收这些并行改动，结论按功能清单、标准 API 和多机型边界给出；收口时以合并后的代码核对，尤其留意权限白名单与日志/安装范围。
- 评估维度：多机型适配、无需厂商专属、无破坏性副作用、权限最小、可实现性。

## 0. 结论

1. 按截图 27 组功能拆分联名项后共 29 项：**加入 14、可选 5、跳过 10**。加入项优先用标准 Android API 或通用 Linux 只读节点；特权读取只走已有 Shizuku/Root 通道，不依赖任何 Xiaomi/MIUI/HyperOS 私有属性、目录、包名或拨号指令。
2. 本版收口顺序：先做所有**不需要任何新权限的只读项**——系统属性、系统/硬件信息、电池、屏幕、相机能力、应用/预装列表、本应用日志、温度、内存/存储、启动/关机原因、CPU/GPU；最后做 **APK 安装助手**（唯一需要新增权限的项）和**系统日志**（需要 Shizuku 或 Root 的部分）。Root 专区复用现有入口，不在工具箱里重复高风险操作。
3. 权限立场：不新增危险运行时权限；**不需要 CAMERA**；**不申报 READ_LOGS**；**不申请 PACKAGE_USAGE_STATS / QUERY_ALL_PACKAGES / 存储 / 悬浮窗 / 电话状态**。只有 APK 安装助手需要 `REQUEST_INSTALL_PACKAGES`；如果只做解析和“交给系统安装器”，应重新评估是否还需要它。
4. 明确不做：阻止系统更新、广告开关、系统 SQLite、终端、悬浮显秒/超级岛、CIT、拨号指令、5QI/QCI、亮屏时间、应用使用情况（特殊权限）。
5. 多机型红线：没有 Root/Shizuku 或没有权限时显示“不可用（原因）”，不崩溃、不自动提权、不反复请求；任何一项读取失败只影响该卡片，不拖垮整个工具箱。

## 1. 判定口径

- **多机型适配**：只用公开 Android API、`Build`、`/proc`、`/sys` 中通用只读节点；GPU/电池等厂商差异节点仅作 best-effort，读不到就标注来源和不可用。绝不写 MIUI 专属属性或路径。
- **无厂商专属**：不使用 `ro.miui.*`、`/data/miui`、`com.miui.*`、小米工程模式/秘密代码、`com.android.updater` 等厂商具体实现。
- **无破坏性副作用**：工具箱默认只读；不 `setprop`、不改系统设置、不停用/卸载系统应用、不静默安装、不写 pstore/内核节点。安装只走用户选文件 + 系统确认。
- **权限最小**：能用公开读取就不申请权限；系统权限拿不到就不做，不诱导用户 `adb pm grant`，不引导绕过权限。
- **可实现性**：优先 API 23 已达到的接口；新接口 `SDK_INT` 门禁 + 反射，反射失败要有兜底。Shizuku 通道目前是固定 AIDL 方法，不开放任意 shell；需要新特权读取时只加固定只读方法。

## 2. 逐项评估

### 2.1 加入（14 项）

| 功能 | 标准 API / 数据源 | 权限 | 兜底与风险 |
|---|---|---|---|
| 日志抓取/日志管理器 | 本应用：新增进程内环形缓冲区（不依赖 logcat）；系统日志：仅已有 Shizuku/Root 通道执行固定 `logcat -d -t N`，Shizuku 需新增固定只读 AIDL 方法；导出用 `ACTION_CREATE_DOCUMENT` 或自建只读 ContentProvider | 无；**不申报 READ_LOGS**；沿用既有 Shizuku/Root 授权 | 无特权只显示本应用日志，系统日志明确“不可用（需 Shizuku/Root）”；`DropBoxManager` 也受 READ_LOGS 限制，不用。日志可能含账号/token，只本地保存、手动导出、限制 256KB×5、清空需确认；不接受用户输入的命令。 |
| 相机硬件 | `CameraManager.getCameraIdList()` / `getCameraCharacteristics()`（API 21+）：朝向、闪光灯、像素阵列/物理尺寸、焦距、光圈、硬件级别；`getKeysNeedingPermission()`（API 29，反射）可选 | 无；**不申报 CAMERA**，不 `openCamera` | Android 10+ 部分相机元数据需 CAMERA，未授权时字段为 null，显示“系统未提供（受相机权限限制）”；附加摄像头可能被厂商裁剪，按系统实际返回。逐相机 catch `CameraAccessException` / `SecurityException` / `IllegalArgumentException`；没有相机就空列表。 |
| 硬件信息 | 复用现有 `DeviceInfo`；补充 `Build`、`PackageManager.getSystemAvailableFeatures()`、`ActivityManager.getDeviceConfigurationInfo()`（GLES）、`Runtime.availableProcessors()`、`/proc/cpuinfo`；SoC 用 `Build.SOC_MODEL`（API 31 反射）回退 `Build.HARDWARE` | 无 | 不读序列号/IMEI/MAC（`Build.getSerial()` 需要 READ_PHONE_STATE 且被限制）。`/proc/cpuinfo` 可能受限或过简；屏幕面板、UFS、DRAM 厂商等要靠厂商节点，本版不做。缺字段显示“未知”。 |
| 电池健康/电池信息 | 粘性广播 `ACTION_BATTERY_CHANGED` 的 level/health/status/plugged/voltage/temperature/technology；`BatteryManager.getIntProperty`：CAPACITY、CHARGE_COUNTER、CURRENT_NOW、CURRENT_AVERAGE、ENERGY_COUNTER，状态属性（API 26 反射）；循环数只读 `EXTRA_CYCLE_COUNT`（API 34，若系统提供） | 无；不申请 BATTERY_STATS（signature\|privileged\|development） | 系统没给的字段显示“未提供/该机型未公开”。健康百分比、满充/设计容量、循环数只能从通用 `power_supply` 节点 best-effort 读取并明确标注“非标准、可能不准”；读不到不猜。电流有符号、单位因厂商而异，不据此计算“健康度”。 |
| 屏幕信息 | `DisplayManager`/`Display.getRealSize`、`getMode`/`getSupportedModes`（API 23）、`getRefreshRate`、`DisplayMetrics`；HDR（API 24 反射）、刘海（API 28 反射）；亮度/息屏时间读取 `Settings.System`（若允许） | 无；不申请 WRITE_SETTINGS | 只针对默认屏幕；折叠屏/多屏不假设单一分辨率。HDR/刘海/亮度读不到就省略；分辨率标注“真实分辨率”。不同显示模式去重、限制条数。**不展示历史亮屏时间**。 |
| 启动/关机原因 | `getprop sys.boot.reason`（Android 9+ 规范启动原因）、`ro.boot.bootreason`；`Settings.Global` 的 `boot_count`（API 24，编译基线可用字面量）；`SystemClock.elapsedRealtime()` + 墙钟换算开机时间；复用 `BootHistory` | 无 | 二手字段缺失或系统限制读取时显示“系统未公开”，保留原始值；可解析 `reason,subreason,detail`。**不用**隐藏的 `PowerManager.getLastShutdownReason()`（需 DEVICE_POWER），也不用 DropBox。更深的关机原因（thermal/watchdog）需 Root/pstore，且机型差异大，不做本版依赖。 |
| APK 安装助手 | `ACTION_OPEN_DOCUMENT` 选文件 → 复制到应用缓存 → `PackageManager.getPackageArchiveInfo` 解析版本/权限/ABI/签名摘要 → `PackageInstaller` 会话（API 21）由系统确认安装；`canRequestPackageInstalls()`（API 26 反射）为 false 时跳 `ACTION_MANAGE_UNKNOWN_APP_SOURCES` | `REQUEST_INSTALL_PACKAGES`（仅此流程需要）；**不申请存储权限** | 禁止静默/root 安装；不做 split APK。显示风险信息，限制文件大小并清缓存；`PendingIntent` 按 Android 12+ 的可变性要求处理。安装确认由系统完成；用户取消/开关未开时给明确提示，不崩溃。只解析不安装时可考虑去掉该权限。 |
| 系统信息 | `Build.VERSION.*`、`Build.FINGERPRINT`、内核（`os.version` 或 `/proc/version`）、SELinux 状态、Locale/TimeZone、运行时长、boot_count、GLES 版本；复用 `DeviceInfo` | 无 | 与首页“本机”卡片去重，只保留一个来源；缺失显示“未知”。不读 `ANDROID_ID`、序列号、IP、MAC，不联网。 |
| 系统属性查看器 | `/system/bin/getprop`（固定可执行文件、无用户输入）解析键值；反射 `android.os.SystemProperties.get` 作为备用；`Build` 常用字段已知 | 无 | 新版 Android 有属性读取限制，getprop 返回少属正常；只读，绝不 `setprop`/`resetprop`。支持搜索；对序列号、IMEI、MAC、radio 等敏感键默认遮值或隐藏；限制输出行数/字节、超时；不用 root 自动执行 su。 |
| 预装软件/全部应用管理 | `PackageManager.getInstalledApplications/getInstalledPackages(0)`、`FLAG_SYSTEM`/`FLAG_UPDATED_SYSTEM_APP`、`enabled`、版本、targetSdk、UID；打开系统应用信息页用 `Settings.ACTION_APPLICATION_DETAILS_SETTINGS` | targetSdk 28 下无权限；**不要 QUERY_ALL_PACKAGES** | 只读列表 + 搜索/排序 + 打开应用详情；**本版不做停用/卸载**（停用其他应用需 `CHANGE_COMPONENT_ENABLED_STATE` 签名权限或 Shizuku/Root，属于破坏性操作）。应用列表属敏感信息，仅本地展示、不上传。异步加载并跳过已卸载包；若未来 targetSdk ≥ 30，需重新评估 `<queries>`/QUERY_ALL_PACKAGES。 |
| CPU/GPU 状态 | CPU：`/proc/stat`、cpufreq sysfs、`/proc/cpuinfo`；复用 `Monitor` 和 `ShizukuBridge.read*`/`RootBridge` 只读通道。GPU 无公开利用率 API，只尝试通用驱动 sysfs 节点 | 无；特权读取走既有本机授权 + Shizuku/Root | GPU 利用率在不少机型不可读，明确显示“该机型不提供”，不强行显示 0%。不后台常驻；不在主线程采样；曲线仅在页面可见时刷新。优先直接复用“性能监视”页，避免两套采样循环。 |
| 温度传感器 | 通用 `/sys/class/thermal/thermal_zone*/type,temp`（复用 `ThermalReader`）；电池温度来自电池广播；可选 `SensorManager` 的环境温度传感器（若存在） | 无；Shizuku/Root 可选，复用现有固定只读方法；不申请 BODY_SENSORS/DEVICE_POWER | 不同机型单位/命名不同，按毫度/十分之一度/度谨慎换算；只有明确匹配才标 CPU/GPU/SoC，否则标“最热区/未知区”。读不到显示“本机未开放”；列全量 zone，限制数量。`HardwarePropertiesManager` 需 DEVICE_POWER，不用。 |
| 内存信息 | `/proc/meminfo`、`ActivityManager.getMemoryInfo()`、`Runtime`；存储用 `StatFs(dataDir)`、`getExternalFilesDirs(null)` 统计外置卷；不调用需要 PACKAGE_USAGE_STATS 的 StorageStatsManager 查询他人数据 | 无；不申请 READ_EXTERNAL_STORAGE | 显示总量/可用/缓存/Swap 的定义与数值；不同系统对 available 口径不同，标注“系统报告”。外置卷目录可能为 null，跳过并说明；不要展示“精确到某 App 占用”之类无权限数据。 |
| Root 专区 | 现有 `RootBridge`、`ShizukuBridge`、模块/引擎/热启动入口的导航整合 | 沿用现有 Root/Shizuku 授权；不新增权限 | 工具箱本身保持只读；高风险动作仍只能在原入口经确认执行，不在工具箱重复或自动触发。只显示 Root/Shizuku 状态和跳转。 |

### 2.2 可选（5 项，不进本版收口也可以）

| 功能 | 标准 API / 数据源 | 权限 | 兜底与风险 |
|---|---|---|---|
| 快捷功能 | 标准 `Settings.ACTION_*` 设置页快捷入口；`ACTION_DIAL` 只打开拨号盘 | 无 | 每个入口 catch `ActivityNotFoundException`，有的厂商没有对应页面。只用公开设置页，不用 MIUI 设置 Intent。 |
| 系统广播 | 只在页面存活时动态注册固定白名单监听（电量、亮灭屏、飞行模式、电源连接等）；不发送广播、不做常驻接收器 | 无（不涉及网络状态则无需 ACCESS_NETWORK_STATE） | 不做 manifest 常驻、不做历史持久化；`onPause/onDestroy` 注销。复杂度/收益比一般，优先级低。 |
| 网页工具 | `ACTION_VIEW` 打开外部浏览器的 HTTPS 链接 | 无新增（INTERNET 已有，但工具箱不直接联网） | 不做 WebView/JS 桥；链接清单人工维护；不把设备信息拼进 URL。第三方网站钓鱼风险由用户判断。 |
| 贴膜神器 | 应用内全屏对齐网格/十字线和圆点；`FLAG_KEEP_SCREEN_ON` | 无 | 纯应用内页面，不用 `SYSTEM_ALERT_WINDOW` 悬浮窗、不用常驻服务。低风险，但非核心。 |
| 手机测试 | 传感器（加速度/陀螺/光线/距离）、触摸网格、屏幕纯色、扬声器放音；振动测试如做才加 `VIBRATE`；不录麦克风、不开相机 | 无；振动可选 `VIBRATE`（普通权限） | 传感器不存在时显示“本机无此传感器”；不求 `CIT`，不申请 `RECORD_AUDIO`/`CAMERA`/`BODY_SENSORS`。 |

### 2.3 跳过（10 项；只允许只读说明或外部链接）

| 功能 | 跳过原因 | 最多能做到的只读/链接 |
|---|---|---|
| 亮屏时间 | 没有公开的历史亮屏统计 API；需要 `PACKAGE_USAGE_STATS` 特殊访问，且事件统计因厂商而异 | 可显示“本次开机时长、息屏超时、亮度”；明确说明不等于亮屏时间 |
| CIT | 厂商工程测试模式/秘密代码，无公开 API；能否执行由拨号器和厂商决定 | 只读说明或复制代码；不自动拨号、不明文承诺可执行 |
| 阻止系统更新 | 无公开 API；需 Root/Shizuku 停用厂商更新包；包名/机制因厂商而异，可能破坏安全更新甚至开机流程 | 只给系统更新/设备信息设置链接或说明，不提供关闭按钮 |
| 系统广告设置 | 广告开关是厂商设置项，无统一 API；关闭需要厂商组件或写系统设置 | 最多链接系统隐私/Google 广告设置；不声称“一键关闭系统广告” |
| 应用使用情况 | 需要用户手动授予 `PACKAGE_USAGE_STATS` 特殊访问；隐私敏感，非运行时权限 | 最多提供系统“使用情况访问”设置入口链接；不申报权限、不读取事件 |
| 系统 SQLite 查看 | 他人数据库在 `/data` 下，必须 Root/Shizuku；WAL/锁/加密/厂商 schema 差异大；读也可能造成锁或不一致，写会损坏 | 不做；只在应用信息页提供“打开应用详情” |
| 悬浮显秒/超级岛 | 悬浮窗需 `SYSTEM_ALERT_WINDOW` 特殊权限 + 前台服务/通知；超级岛是厂商特性，无公开跨厂商 API | 可做应用内秒表/计时器，但不悬浮、不做超级岛 |
| 拨号指令 | 秘密代码由系统拨号器处理，第三方无法保证执行；自动拨号还需 `CALL_PHONE` | 只读说明/复制代码/打开拨号盘，不自动拨号 |
| 5QI/QCI | 5G QoS 标识不在公开 Android API 中；通常需特权电话/隐藏接口或工程模式，普通应用无读取途径 | 不申请 READ_PHONE_STATE；不提供猜测值 |
| 终端 | 任意 shell 需要 Root/Shizuku，破坏性高、注入面大；与最小权限冲突 | 不提供；已有固定脚本/模块操作保持不变，可外链其他终端应用 |

> 合计：加入 14 + 可选 5 + 跳过 10 = 29（截图 27 组里把“屏幕信息/亮屏时间”“快捷功能/CIT”拆开计数）。

## 3. 优先建议本版加入的功能与 UI

### 3.1 收口优先级

- **P0（完成即达成本版目标）**：系统属性查看器、系统信息/硬件信息、电池信息、屏幕信息、相机能力、预装软件/全部应用管理、日志抓取、温度传感器、内存/存储、启动/关机原因、APK 安装助手。以上覆盖需求点名的 10 个聚焦方向。
- **P0 配套**：CPU/GPU 状态复用“性能监视”页；Root 专区复用现有首页入口；不另做重复实现。
- **P1（后续）**：快捷功能、系统广播、网页工具、贴膜神器、手机测试。
- **本版不做**：第 2.3 节的 10 项。

### 3.2 UI 呈现建议

1. 入口：首页“工具箱”按钮进入独立 `ToolboxActivity`，`exported=false`；先完成协议与本机授权才可进入。顶部固定一行“只读 · 本机 · 不上传”的状态说明。
2. 分组卡片：按“系统与启动”“电池 / 屏幕 / 相机”“温度 / 内存存储 / CPU-GPU”“应用与 APK”“日志”“Root 专区”分组。每张卡片含标题、一句说明、可用性标签（无需权限 / 需要 Shizuku 或 Root / 本机不提供 / 不可用）。
3. 详情页：
   - 系统属性、应用列表、温度 zone 这类可能很长的内容，用**可搜索、可复制的列表页**，不要一次塞进 6 万字对话框；
   - 数值类信息用等宽字体，保留单位、来源（标准 API / Shizuku / Root / 非标准节点）和采集时间；
   - 每项独立加载、独立错误；任何 `SecurityException` / `IOException` / 不支持都转成该卡片的一句原因，不整页报错。
4. 不可用状态：按钮置灰或隐藏，文案写清是“未授权”“该机型未提供”还是“需要 Shizuku/Root”，并只在已有入口引导授权；不自动弹 Shizuku 授权、不自动跑 `su`。
5. 应用管理：默认只读列表 + “打开应用信息”；不在工具箱出现“一键停用/卸载预装”等破坏性按钮。若未来加，必须明确需要 Shizuku/Root、二次确认并做备份/白名单。
6. 日志：分“本应用日志”和“系统日志（需 Shizuku/Root）”两个页签；抓取/导出/清空都手动触发；导出走 SAF，不申请存储权限；页面提示日志可能含敏感信息。
7. APK 安装助手：选文件 → 显示包名/版本/请求权限/ABI/签名摘要/与已装版本比较 → “交给系统安装” → 检查“安装未知应用”开关 → 系统安装确认 → 回读结果。不自动下载 APK，不做静默安装。
8. 在工具箱底部放一张“未纳入功能”说明卡，列出阻止更新、广告开关、SQLite、终端、悬浮窗、CIT/拨号、5QI/QCI、亮屏时间、使用情况及原因，避免被误认为漏做。
9. Root 专区保持在主流程原位置（临时 Root 方案、模块、引擎、Shizuku），工具箱只做只读状态与跳转；不要把 Root 管理操作复制进来。

## 4. 权限清单变化建议

| 权限 | 建议 | 说明 |
|---|---|---|
| `INTERNET` | 保留 | 已有；工具箱自身不需要联网，不因工具箱新增网络请求。 |
| `RECEIVE_BOOT_COMPLETED` | 保留 | 已有 BootHistory 用；注意当前 `test/static/qa_static.py` 的期望权限集合还没包含它。 |
| `moe.shizuku.manager.permission.API_V23` | 保留 | 已有 Shizuku 通道；实际授权仍由用户点击。 |
| `REQUEST_INSTALL_PACKAGES` | 仅 APK 安装助手需要时加入 | PackageInstaller/`ACTION_INSTALL_PACKAGE` 在 target >25 时需要；不是运行时权限，需检查 `canRequestPackageInstalls()` 并跳 `ACTION_MANAGE_UNKNOWN_APP_SOURCES`。若只做解析/交系统安装器，重新评估后可不保留。不要申请 `INSTALL_PACKAGES`。 |
| `CAMERA` | **不要加** | 只读相机特性不需要打开相机；Android 10+ 部分元数据没有 CAMERA 会为 null，标注“系统未提供”即可。将来做预览/测试再单独按需申请。 |
| `READ_LOGS` | **不要加** | 属 signature/privileged/development；普通应用拿不到。只有开发用户用 `adb pm grant` 才可能给；不把它当产品路径。系统日志走 Shizuku/Root 固定命令；本应用日志用环形缓冲区。 |
| `PACKAGE_USAGE_STATS` | **不要加** | 特殊访问权限；亮屏时间、应用使用情况已决定跳过。 |
| `QUERY_ALL_PACKAGES` | **不要加** | 当前 targetSdk 28 不受 Android 11 包可见性过滤；将来 targetSdk ≥30 再评估 `<queries>`/QUERY_ALL_PACKAGES，并把应用列表当敏感数据处理。 |
| `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` | **不要加** | 用 SAF、`getExternalFilesDirs` 和 PackageInstaller 缓存；不直接访问公共存储。 |
| `SYSTEM_ALERT_WINDOW` | **不要加** | 悬浮窗/超级岛已跳过。 |
| `READ_PHONE_STATE` | **不要加** | 不读序列号/IMEI/MAC，不做 5QI/QCI。 |
| `ACCESS_NETWORK_STATE` / `ACCESS_WIFI_STATE` | 不需要 | 只有以后做网络状态类系统广播/网页工具时才考虑。 |
| `VIBRATE` | 可选 | 只有做手机测试的振动项才加，属普通权限；不加则去掉该项。 |
| `REQUEST_DELETE_PACKAGES` | 不需要 | 本版不做卸载其他应用。 |
| `BATTERY_STATS`、`DEVICE_POWER`、`CHANGE_COMPONENT_ENABLED_STATE`、`BODY_SENSORS`、`ACTIVITY_RECOGNITION`、`RECORD_AUDIO` | 不申请 | 分别涉及特权电池/关机原因、停用应用、传感器、录音；本版能力不依赖它们。 |

补充：
- 目前没有 `READ_LOGS` 时的产品行为：默认只展示本应用日志；系统日志入口灰显并说明需要 Shizuku/Root；如果已授权 Shizuku，需在现有 `IShellService` 中新增**固定只读**的日志方法（不带任意命令参数）；Root 可复用已固定的 `logcat -d -t N` 调用。失败时显示不可用，不重试循环。
- 收口检查：现 `test/static/qa_static.py` 期望权限集只有 `{INTERNET, API_V23}`，而工作区清单已出现 `RECEIVE_BOOT_COMPLETED`、`REQUEST_INSTALL_PACKAGES`；权限、README、协议和授权说明必须同步，否则静态检查会失败。若 APK 助手最终只做解析，删掉 `REQUEST_INSTALL_PACKAGES` 以保持最小权限。

## 5. 多机型与降级硬约束

1. **禁止厂商专属依赖**：不写 `ro.miui.*`/`ro.mi.os.*`、`/data/miui`、`/vendor/xiaomi`、`com.miui.*`/`com.xiaomi.*`；不按 MIUI 工程模式或 MIUI 更新包名做功能。工具箱只走标准 API；`/sys` 只做通用、只读、可选数据源（GPU 驱动节点、power_supply、thermal_zone）。
2. **异常全覆盖（按卡片隔离）**：
   - `SecurityException`（权限/AppOps/SELinux）、`IOException`/`FileNotFoundException`（节点、进程、SAF）、`UnsupportedOperationException`、`NumberFormatException`；
   - `CameraAccessException`、`PackageManager.NameNotFoundException`、`ActivityNotFoundException`、`RemoteException`；
   - 反射的 `ClassNotFoundException`/`NoSuchFieldException`/`NoSuchMethodException`/`InvocationTargetException`；
   - 每张卡片最外层兜底 `Throwable`（记录简短原因，不吞堆栈细节），但不要吞 `OutOfMemoryError`。不能因为一个属性/一个相机/一个 zone 失败让整个 Activity 崩。
3. **无 Root/无 Shizuku 的显示**：状态检查只读本机/已授权通道；没有则明确显示“不可用（需要 Shizuku 或 Root）”，不要弹授权、不要执行 `su`、不要显示“加载中”卡死。需要特权的数据（系统日志、部分 sysfs）与免特权数据分开列。
4. **API 版本**：当前编译基线是 android-23，使用 `Display.getCutout`（28）、`BatteryManager` status 属性（26）、`canRequestPackageInstalls`（26）、`EXTRA_CYCLE_COUNT`（34）、`Build.SOC_MODEL`（31）、`Settings.Global.BOOT_COUNT`（24）等时用 `SDK_INT` + 反射/字面量；不要顺手提高 targetSdk，避免包可见性、存储权限、安装流程等整套回归。
5. **只读与命令边界**：工具箱代码不得写系统属性、系统设置、系统分区、模块目录；命令固定可执行文件、固定参数、有超时和输出上限（建议 10s、256KB–512KB）；不拼接用户输入到 shell；不在主线程做 IO/进程/包枚举；页面销毁取消加载。安装、日志导出等写入仅限应用缓存/用户选择的目标。
6. **隐私**：属性、应用列表、日志只本地展示，不上传、不写分析统计；截图/分享由用户触发。日志、安装包元数据、应用列表在界面上给出隐私提示。
7. **通用兜底矩阵**（缺少任何条件都不得崩溃）：无权限 / 无 Root / 无 Shizuku / 无相机权限或相机被占用 / 无 thermal 节点 / 电池字段缺失 / 无相机或相机被占用 / 属性受限 / 工具页在后台被重建 / Android 12+ PendingIntent 限制 / 用户撤销“安装未知应用”。
8. **真机验收矩阵建议**：API 24/28/30/33/34/36，AOSP 与至少小米、OPPO、vivo、三星各一台；每种设备分别测无 Root、Shizuku、Root 三态；拒绝/撤销权限、无外置存储、折叠屏/平板、无相机/无环境温度传感器。不要只拿 Xiaomi 14 验证。

## 6. 收口清单

- [ ] 权限：按第 4 节定稿；若保留 APK 安装助手，`REQUEST_INSTALL_PACKAGES` 的开关引导与拒绝路径完整；否则删除。
- [ ] `ToolboxActivity` 保持 `exported=false`，入口仅在协议 + 本机授权后出现；无新后台服务/常驻接收器。
- [ ] 所有读取项都有“标准 API / Shizuku / Root / 不可用”的来源文案；无 MIUI 专属字符串/属性/目录/包名。
- [ ] 长列表使用异步加载、搜索、上限与错误兜底；阻塞操作可取消。
- [ ] 未加入项（阻止更新、广告、SQLite、终端、悬浮窗、CIT/拨号、5QI/QCI、亮屏时间、应用使用情况）在 UI 有说明，不出现半成品按钮。
- [ ] 日志与 APK 安装均无静默路径；导出/安装由用户主动触发，权限/确认流程可见。
- [ ] 同步 README、协议、`test/static/qa_static.py` 的权限白名单；版本号与 `versionCode` 由发布流程统一处理，不在本报告范围。
- [ ] 回归：编译（当前 android-23 classpath）、静态 QA、现有 Root/模块/热启动/方案测试；本轮未运行任何设备测试。

## 7. 参考

- Android 包可见性过滤（targetSdk ≥30 才过滤）：<https://developer.android.com/training/package-visibility>
- CameraManager（相机 ID/特性）：<https://developer.android.com/reference/android/hardware/camera2/CameraManager>
- Android 10 隐私变更：相机元数据在 Android 10+ 需 CAMERA 部分字段：<https://developer.android.com/about/versions/10/privacy/changes>
- `CameraCharacteristics.getKeysNeedingPermission()`（API 29）：<https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics#getKeysNeedingPermission()>
- StorageStatsManager 与 PACKAGE_USAGE_STATS 说明：<https://developer.android.com/reference/android/app/usage/StorageStatsManager>
- AOSP 规范启动原因（`sys.boot.reason` / `ro.boot.bootreason`）：<https://source.android.com/docs/core/architecture/bootloader/boot-reason>
- PackageInstaller（需安装权限、用户确认流程）：<https://developer.android.com/reference/android/content/pm/PackageInstaller>
- `BATTERY_STATS` 保护级别：<https://developer.android.com/reference/android/Manifest.permission#BATTERY_STATS>
- 隐藏的 `PowerManager.getLastShutdownReason()` 需要 DEVICE_POWER（AOSP）：<https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/os/PowerManager.java>
- 现有可复用实现：`src/com/dsh/perf/root/DeviceInfo.java`、`BatteryReader.java`、`ThermalReader.java`、`Monitor.java`、`BootHistory.java`、`ShizukuBridge.java`、`RootBridge.java`、`Ui.java`。
