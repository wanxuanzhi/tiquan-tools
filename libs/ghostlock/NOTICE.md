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
- 内核 profile
  - 来源资产：上述 release 的 `LSPrivilege-kernel-profiles.zip` 中
    `6.1.138-android14-11-g0c3d559bcd85-ab14529422.bin`（1,903 字节）
  - 对应上游描述文件：
    `app/src/main/assets/kernel_profiles/6.1.138-android14-11-g0c3d559bcd85-ab14529422.conf`
  - SHA-256：`be6160ded060fbdaeee03e3ae89bac618045119fa428ebcc9673d3810cf9e39c`
  - 应用内路径：`assets/ghostroot/profile.bin`

本应用只通过 `--ghostlock-app-call` 入口调用该原生引擎，并将上述 GLK1 profile
写入其 stdin；没有修改第三方二进制或 profile，也没有打包 Root 管理器的
`libksud.so` / `libapd.so`。

上游项目还致谢了 `ghostlock-oneplus`、`CVE-2026-43499-popsicle` 等项目；
这些项目的许可证未在本次集成中单独核实。
