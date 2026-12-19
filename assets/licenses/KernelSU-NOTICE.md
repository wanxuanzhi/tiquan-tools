# KernelSU ksud（运行时下载的第三方组件）

本应用不把 KernelSU 或其 `ksud` 可执行文件随 APK 分发。只有在你明确确认后，应用才会从
GitHub 官方 release 下载独立的 `ksud-aarch64-linux-android`，用于在没有外部 Root 管理器的
当前开机上加载 KernelSU late-load（配合本应用的临时 Root 引擎和自建 Root 守护）。

- 版本：v3.3.2（2026-12-12 release）
- 来源：<https://github.com/tiann/KernelSU/releases/tag/v3.3.2>
- 源码：<https://github.com/tiann/KernelSU/tree/v3.3.2>
- 资产：`ksud-aarch64-linux-android`，6,976,520 字节
- SHA-256：`6f8bea8ebd31517fa78b0f49855d2eec1505d4bc9891fc1e565d760a3d12833c`
- 许可证：GPL-3.0（完整文本见同目录 `KernelSU-GPL-3.0.txt`）；KernelSU 的 `kernel/` 为 GPL-2.0
- 说明：下载后会同时校验文件大小与 SHA-256。应用不修改它；它只会在你运行临时 Root 引擎时由自建 wrapper 调用。若你不确认下载，也可以使用已安装的 KernelSU 及其变体管理器提供的 libksud.so。

本应用自己的 `RootDaemon`、`RootBootstrap`、`RootDaemonClient` 与 wrapper 生成逻辑不是 KernelSU 的一部分。
