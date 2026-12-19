# 调频·Root 0.8.0 液态玻璃 UI 改版与性能验收

版本：`0.8.0` / versionCode `20`
APK：`out/root.apk`，999,694 B，SHA-256 `9f927a12393fa61de6913f98e7165d8dff1500a75f4cfaca88687a73d036eb12`
验收目标：2026-12-19 07:30（Asia/Shanghai）

## 截图

- 改版前（0.7.1 首页）：[before-0.7.1-home.png](reports/ui-0.8.0/before-0.7.1-home.png)
- 改版后未检测 Root：[home-idle.png](reports/ui-0.8.0/home-idle.png)
- 改版后 Root 状态横幅（绿色）：[home-root.png](reports/ui-0.8.0/home-root.png)
- 工具箱（全局玻璃样式与动态背景）：[toolbox.png](reports/ui-0.8.0/toolbox.png)

## 逐项落实

| 要求 | 实现 |
|---|---|
| 深空黑背景 + 蓝/青/紫弥散光晕 | 新增 `LiquidBackgroundView`；`#06070A` 底色，三团慢速漂移光晕 |
| 玻璃卡片 24–28dp 圆角、顶部高光、内阴影/折射感 | 新增 `GlassDrawable`：26dp 圆角、半透明垂直渐变、顶部亮边、斜向柔光、截断阴影与轻 elevation |
| 主文字/次要/冷色强调/柔和状态色 | `Ui` 色板：`#F2F5FA`、`#8E95A5`、`#5B8CFF/#38BDF8`、`#34D399/#F5A524` |
| 顶部标题放大 + 轻微发光 | 首页标题 27sp 加粗；`Ui.glowTitle` 蓝色 text shadow（软件层仅应用于标题这一处） |
| 副标题单行省略、低对比 | `setSingleLine` + `End` 省略，`#AA8E95A5`，含版本号 |
| 右上角玻璃呼吸灯，绿=已授权/灰=未授权 | `Ui.statusLight`：48dp 玻璃圆 + `PulseDot`；绿色对应 `hasDeviceAuth()`，灰色对应未授权；仅可见时呼吸 |
| 本机型号 + Android 大号首行 | `Xiaomi 23127PN0CC` 21sp 粗体；`Android 16` 作为冷色玻璃胶囊 |
| 参数 2×3 网格玻璃格子 | 代号/内核/SoC/构建显示/SELinux/安全补丁；单行省略，长值完整内容可展开 |
| Root 单独状态横幅、绿色柔光、缩放入场 | 独立 `GlassDrawable` 绿色样式卡片，`ROOT` 小标签 + 呼吸点 + 状态文本；激活时 `Ui.scaleIn` 弹性缩放入场 |
| Root 横幅独立于本机信息 | 位于本机卡内但视觉独立；未检测/无 Root 时为中性玻璃，激活时为绿色柔光 |
| 完整设备信息可折叠 | `展开完整信息 / 收起完整信息`，展示 `DeviceInfo.summary()` 全量指纹 |
| 临时 Root 方案 56dp 渐变玻璃主胶囊 | 全宽、56dp、蓝→青渐变、顶部高光、弹簧按压 |
| 性能监视/工具箱两列大号玻璃卡片 | 2 列 114dp 高玻璃卡；图标徽章 + 标题 + 副标题 + 箭头；点击跳转 |
| 4 个辅助按钮四宫格小玻璃胶囊 | 模块与进程/超级引擎/检测 Root/协议与授权，2×2，46dp，按压缩放 |
| 12dp 间距、大玻璃容器 | 操作区置于 26dp 玻璃容器内；主按钮/大卡/小胶囊间距 12dp |
| 按压缩放 + ViewPropertyAnimator 弹簧 | 所有按钮/可点卡片 `Ui.attachPressSpring`：按下 0.965，松手 `OvershootInterpolator(0.7f)` 回弹 |
| 顶部信息与按钮错峰入场 | 首页首次渲染 `Ui.staggerIn`：alpha 0→1、Y 20dp→0、40ms 间隔；后续状态刷新不重播 |
| 背景流动光晕动画 | `LiquidBackgroundView` 用 sin/cos 慢速漂移；约 12fps，预渲染成 3 张 256×256 透明位图复用，不实时模糊；30 秒空闲暂停 |
| 低端机性能可控 | 光晕位图静态缓存；仅窗口可见时运行；30 秒无交互暂停并触摸恢复；呼吸灯 12.5fps 且仅小圆点；无大面积循环动画；无每帧全屏实时 blur |

## 性能实测（emulator-5554 / 127.0.0.1:5555，Android 16）

测量命令：`adb shell dumpsys gfxinfo com.dsh.perf.root`、`top`、`am start -W`。

| 指标 | 结果 |
|---|---|
| 冷启动（force-stop 后 `am start -W` COLD） | 206–271 ms |
| 首页 CPU（最近 30 秒内有交互） | 8.8% 单核（优化前同版 UI 瞬时约 44.4%） |
| 空闲 30 秒后的 CPU | 10 秒采样约 0.0%（光晕/呼吸暂停，触摸自动恢复） |
| 连续上下滑动 CPU | 3.7% 单核 |
| 滑动 Janky frames | 0（0.00%） |
| 帧耗时 50/90/95/99th | 5 / 5 / 5 / 5 ms |
| Missed Vsync / Slow UI thread / Slow bitmap uploads | 0 / 0 / 0 |
| 进程 RES | 约 153–165 MB |
| 可见窗口动画 | 光晕约 12fps；呼吸点约 12.5fps；进入后台/不可见即停止；30 秒无交互暂停，触摸恢复 |

优化前瞬时约 44.4% 的 CPU 主要来自每帧计算 3 个大面积 RadialGradient + 无限 60fps 圆点动画。改为共享预渲染位图、降低慢速光晕刷新率、使用 Handler 控制呼吸帧率、仅可见时运行，并在 30 秒无交互后暂停动画；有交互时约 8.8%，空闲约 0.0%，滑动帧耗时稳定在 5ms。

## 测试结果

- 静态 QA：`PASS=36 FAIL=0 WARN=1`
- hot：`ALL PASS (67 checks)`
- module：5 个测试全部 OK（ModuleSafety / ModuleStateSnapshot / BootStorm / RootScriptFrame / ModuleUpdateCheck）
- root：`passed=71 failed=0`
- scheme：`passed=162 failed=0`
- devicetools：`DeviceToolsHostTest OK (86 checks)`
- toolbox：`ToolboxTest OK (105 checks)`
- APK / 全项目：`APK:0`
- 真机 UI 冒烟（最终安装包）：展开完整信息、进入性能监视、返回首页、进入工具箱、返回首页、检测 Root 均通过；检测后 Root 横幅显示绿色「已检测到临时 Root（当前开机）…」。
- 安装后未记录到 `FATAL EXCEPTION` 或 `ANR in com.dsh.perf.root`。
- 设备保持 `mWakefulness=Awake`，充电中，屏幕/自动锁屏设置未改动；没有断网、重启或关机。

## 已知边界

- 纯 View/API 24+ 环境没有 Compose `graphicsLayer` / 原生 backdrop blur；本版使用**预渲染弥散光晕 + 半透明渐变 + 顶部高光/柔光**近似玻璃质感，避免逐帧大面积模糊。后续如引入 RenderEffect（API 31+）或 Compose，可再升级为真正的卡片后景模糊。
- 旧版部分表单内的小提示仍沿用 10dp 圆角（非主卡片）；主要页面卡片已统一为 24–26dp 玻璃样式。

## 评审复核后的修正

- Root 横幅缩放只在首次激活时播放，不再每次重建/返回首页重复；与错峰入场不冲突。
- 按压监听增加禁用/取消复位；小胶囊最小高度提升到 48dp，展开信息点击区增大。
- 标题发光在 API 28+ 改为硬件阴影，旧 API 保留软件层。
- 背景光晕 12fps，30 秒无交互暂停并在触摸时恢复；不再每小时相位跳变；背景位图共享缓存。
- 2×3 本机参数行距改为 12dp；主按钮限单行省略；工具箱副标题缩短避免截断；大卡片增加内容描述。
- `GlassDrawable` 的 outline 半径与绘制半径一致截断。
- Toolbox 应用列表/日志列表页使用**静态预渲染背景**，停止光晕动画，避免长列表滚动与整屏背景合成叠加；首页与工具箱首页仍保留流动光晕。

## 最终产物

- APK：`out/root.apk`
- 报告：`reports/ui-liquid-glass-0.8.0.md`（本文件）
- 截图：`reports/ui-0.8.0/`
- 截图：改版后首页（未检测 Root）`home-idle.png`、Root 激活 `home-root.png`、工具箱 `toolbox.png`
