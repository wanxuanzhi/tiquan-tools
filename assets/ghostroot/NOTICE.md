# GhostLock / LSPrivilege（第三方预编译引擎与内核 profile）

本应用在 `assets/ghostroot/`（APK 内资源）和 `libs/ghostlock/arm64-v8a/`
分发下列第三方文件，均为原样使用、未修改字节：

- 项目：**LSPosed/LSPrivilege**（前身是 `YuKongA/ghostlock-app`）
  - 仓库：https://github.com/LSPosed/LSPrivilege
  - 发布：`pre-release`（2026-09-17，GitHub 标签指向 commit
    `ca9ff828009997a5454f426820ade5e201e01433`）
  - 发布页：https://github.com/LSPosed/LSPrivilege/releases/tag/pre-release
  - 许可证：Apache License 2.0，全文见同目录 `LICENSE`
- 原生引擎
  - 来源资产：上述 release 的 `ghostlock`（243,576 字节，ELF64 AArch64 PIE 可执行文件）
  - SHA-256：`c06ac25ab2ca6152a7a0cbf1c54242900941b4051e088f5c8eaad1f2fe62293c`
  - 应用内路径：`lib/arm64-v8a/libghostlock.so`
  - 备注：同一 release 另有一个改名为 `lsprivilege` 的资产（244,088 字节）；
    本应用采用其 `ghostlock` 资产，入口仍为 `--ghostlock-app-call`，环境变量仍为
    `GHOSTLOCK_HOME` / `GHOSTLOCK_KSUD` / `GHOSTLOCK_KSU_LOG`。该资产仍使用旧
    GhostLock 命名；release 的元数据没有单独给出它的源码 commit，上文的 commit 是
    发布标签指向的提交，二进制来源以 release 资产及其 SHA-256 为准。
- 内核 profile（多内核，82 个）
  - 来源：**LSPosed/LSPrivilege**（Apache License 2.0）上游内核 profile。
    本应用打包的 82 个 `.bin` 与上游导出包 `GhostLock-kernel-profiles.zip`
    （SHA-256 `981523aa170d459953602731e9187b5c986fd9399e52da92d800fe2abcf31e03`；
    82 个文件，合计 154,848 字节）逐字节一致（82/82 比对），未修改任何字节。
    该导出包由上游源码快照 commit `9475f1194f`（2026-11-26）的
    `profile-core` / `ProfileExporter` 从 `app/src/main/assets/kernel_profiles/`
    生成；82 个 profile 的 GLK1 线格式与上述 `pre-release`（`ca9ff828`）相同，
    其中 Xiaomi 14 profile 的 SHA-256 与该 release 资产一致。
  - 应用内路径：`assets/ghostroot/profiles/<release>.bin`（文件名即完整
    `uname -r` release）；索引 `assets/ghostroot/profiles/index.tsv` 按
    `release<TAB>asset<TAB>sha256` 记录每个 profile，索引文件自身的 SHA-256
    `bc9ed0cb7d1445da62d2b1402a92193264038df1aff51ca1d345e85a766ce9f6`
    固定于 `GhostRoot.PROFILE_INDEX_SHA256`，运行时同时校验索引与命中 profile。
  - 兼容兜底：`6.1.138-android14-11-g0c3d559bcd85-ab14529422`（Xiaomi 14）
    同时保留在 `assets/ghostroot/profile.bin`（1,903 字节，SHA-256
    `be6160ded060fbdaeee03e3ae89bac618045119fa428ebcc9673d3810cf9e39c`），
    仅在旧打包缺少索引资产时使用；对应上游描述文件
    `app/src/main/assets/kernel_profiles/6.1.138-android14-11-g0c3d559bcd85-ab14529422.conf`。
  - 82 个 profile 的 release 与文件名/头部逐一核对一致，未发现需要跳过或修正的
    条目（详见 `reports/multi-profile.md`）。

本应用只通过 `--ghostlock-app-call` 入口调用该原生引擎，并将当前内核精确匹配到的
GLK1 profile 写入其 stdin；没有修改第三方二进制或 profile，也没有打包 Root 管理器的
`libksud.so` / `libapd.so`。

上游项目还致谢了 `ghostlock-oneplus`、`CVE-2026-43499-popsicle` 等项目；
这些项目的许可证未在本次集成中单独核实。

补充（2026-12-18）：应用现在可以生成 `GHOSTLOCK_KSUD` 指向的 wrapper，由临时 Root 引擎的
root child 先启动本应用自己的 `RootDaemon`，再 exec `ksud`。原生引擎和 82 个 profile 仍未修改；
`ksud` 不随 APK 分发：使用已安装管理器的 ksud，或在用户确认后从 KernelSU 官方 release 下载
（GPL-3.0，固定大小与 SHA-256；见 `assets/licenses/KernelSU-NOTICE.md`）。
