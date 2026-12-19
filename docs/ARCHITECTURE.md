# 功能扩展架构（0.30.1）

## 不变量

1. 主屏固定为四个 Tab：控制台、引擎、工具箱、设置。Tab 是根 Activity，子页面不显示底栏。
2. 控制台只有有限槽位：状态胶囊、CPU/GPU 锁频台、唯一主 CTA、2×2 核心卡片。固定功能进入一条横向滚动条，不增加页面高度。
3. 新功能默认进入「引擎」Tab 的分组和搜索索引，不修改 `MainActivity.buildHome()`。
4. 所有新功能必须走 `FeaturePlugin` / `FeatureRegistry` 注册，界面由 `FeatureUi` 统一渲染。
5. 系统写功能必须声明权限、风险，并满足快照/校验/回滚字段校验；危险交互继续使用 `SlideConfirmDialog`。
6. 实时硬件指标统一通过 `MetricBus` 订阅，不新增各页自己的主线程轮询。
7. v0.30+ 的会话级写入必须走 `SessionSpoofManager` / `SessionHideMask` / `SessionSpoofPolicy`：默认禁用、滑动确认、快照/回读/回滚、helper-only 作用域和脱敏诊断；不得把 helper 私有 namespace 写成对其他应用可见。契约见 `docs/SESSION_SPOOF.md`。
8. v0.31 持久化编排器只通过 `docs/PERSIST_EXTENSION.md` 的声明式路线/条件/白名单适配器接入；没有冷启动载体时路线必须 `TEMPLATE`/`BLOCKED`，不得直接执行任意 shell 或谎报持久化。

## 新增一个功能

在 `FeatureBuiltins.registerAll()`（或未来的运行时注册器）中注册一个 `FeaturePlugin`：

```java
FeatureRegistry.INSTANCE.register(new FeaturePlugin() {
    private final FeatureMeta meta = FeatureMeta.builder("my_feature", "我的功能", "My feature")
            .summary("做什么、影响什么", "What it does and changes")
            .glyph("◆")
            .category("设备", "Device")
            .risk(FeatureMeta.Risk.READ_ONLY)       // READ_ONLY / TEMP_ROOT / SYSTEM_WRITE / EXPERIMENTAL
            .requiresRoot(false)
            .pinnable(true)
            .authorizationRequired(true)
            .permissions("无新增权限")               // SYSTEM_WRITE/EXPERIMENTAL 必填
            .dependencies("...")
            .safety(true, true, true)               // 系统写默认强制 true
            .order(200)
            .build();

    public FeatureMeta meta() { return meta; }
    public boolean available(Context c) { return true; }
    public void open(Context c) { /* 只导航或打开面板，不隐式写系统 */ }
    public FeatureData data(Context c) { /* 可选：双列行 + raw 文本 */ }
});
```

`FeatureUi` 会自动提供 2 列卡片、风险/权限/依赖/安全说明、原始数据折叠、固定、Quick Tile、启停和滑动确认停用。想要 Quick Tile 直达，覆盖 `tileIntent(Context)`；否则磁贴打开控制台。

## 固定与收纳

- `FeatureStore` 保存 `enabled_<id>`、首页固定 id 列表和单一磁贴指向。
- 首页固定条只渲染已启用、可用且已注册的功能；未固定/已停用功能保留在引擎分组与搜索里。
- 磁贴服务 `PinnedTileService` 只调用 `tileIntent`，不执行写入。

## 运行与安全

- `FeaturePlugin.open()` 只负责进入功能；实际写入由功能复用既有执行器、快照、回读与回滚。
- `FeatureRegistry` 拒绝重复 id、非法 id、无权限声明的系统写功能；`FeatureMeta` 对 SYSTEM_WRITE/EXPERIMENTAL 强制快照/校验/回滚声明。
- 注册表是进程内编译期注册，不加载外部 DEX/JAR。这不等于沙箱；新增功能仍要自己做输入/路径白名单和回读校验。
- 现有 `EngineRegistry` 仍是 Root 引擎白名单；本功能注册表不把外部引擎或脚本变成可执行代码。

## 指标总线

`MetricBus.install(context)` 后，用 `MetricBus.subscribe(key, listener)` 订阅；Token 同时强引用回调，页面必须用 `Token.close()` 释放，避免匿名监听器被 GC 后指标停止更新。回调在主线程；只有一个后台采样线程，取不到的数据写“—”，不猜测。GPU 节点在部分机型只对 Root 可读：只有已授权且仍有 GPU 订阅时，采样线程才用固定只读命令低频回退；后台自动化只订阅温度/电池/屏幕时不会触发 GPU 的 Root 读取。新传感器应优先提供无特权读取路径，不要在主线程加轮询。

已发布键：`cpu.freq`、`cpu.freq.detail`、`gpu.freq`、`battery.pct`、`battery.status`、`battery.power`、`battery.charging`、`thermal.max`、`thermal.max.c`、`memory.avail`、`daemon.heartbeat`、`screen.interactive`。

## 快捷控制与本地自动化

- `PinnedTileService` 是状态磁贴：监听期间订阅 CPU/温度并按 `RootStatusCenter` 快照显示 Root 概要；点击只启动 `QuickCenterActivity`。磁贴标题不自动添加，用户需在系统快捷设置里放入。
- `QuickCenterActivity` 是磁贴、悬浮球和功能注册表共用的控制面板；预设按钮复用 `TunerQuickActions`，清理进入 `DangerActionActivity` 的滑动确认。
- `AutomationPolicy` 是纯 Java 判定（便于测试）；`AutomationStore` 持久化规则，`AutomationService` 是 opt-in 前台服务，`AutomationActivity` 是配置页。优先级：息屏 > 高温 > 游戏 > 充电；高温 3°C 回差。
- 自动化首次写入前用 `Tuner.ensureAutomationBaseline` 保存独立快照，`Tuner.applyPresetForAutomation` 不占用/覆盖手动调频备份；规则解除/页面关闭用 `Tuner.restoreAutomationBaseline` 恢复，成功后清除。
- 游戏前台探测 `ForegroundApp` 只在游戏规则、亮屏、授权和 Root/Shizuku 可用时低频运行；命令固定只读，dumpsys 输出只做包名白名单比较。
- 自动化服务不监听开机广播；重启后需打开应用。新增功能必须沿用独立快照、不新增静默清理路径。

## 回归基线

`sh test/feature/run.sh` 覆盖注册表/元数据/搜索（21 项）；`sh test/automation/run.sh` 覆盖规则优先级/回差/dumpsys 包名解析（22 项）；`build.sh` 继续跑既有 diag、wizard、capability、compat、ai、session、resilience、bootguard、moduleplus、module、scheme、isolation、platform、terminal 等群组。静态 QA 在 `test/static/qa_static.py`。
