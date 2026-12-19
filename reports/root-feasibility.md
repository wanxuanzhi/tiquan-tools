# 调频·Root 临时 Root 可行性调研

2026-12-18，只读调研；未操作手机、未改源码。关键事实附来源；【事实】为直接证据，【推断】为判断，其余为建议。

## 结论

1. 仅“本应用 + 已开 USB 调试”没有任何可用的 shell/root 通道；USB 调试只服务主机侧 adb。无电脑、无无线调试时，本应用不能自行启动 Shizuku；最多下载并请求用户安装 Shizuku。
2. 若“app”是 LSPrivilege 本身：精确 profile 且 `recommend_shizuku = 0` 时，direct 路径可无 Shizuku、无电脑（也不需要 USB 调试）完成 root；内置能力是 arm64 native exploit、该机 profile、app 域 W3 seccomp 绕过、root child + ksud handoff。但**仍须另装 Root 管理器**提供 `libksud.so`，否则只到 uid 0，没有 su/可加载模块。当前小米 14 profile 满足 `recommend_shizuku = 0`。
3. 本机已有 GhostLock→临时 root→late-load 成功记录，但当时环境不空白（有 Shizuku、管理器）；该成功是否走的 direct 路径没有证据。上游只把小米 14 列为 upstream profile，未做硬件门禁；需停用 Shizuku 冷启复测，才能记为已实测。

## 1. 仅 USB 调试与 Shizuku

【事实】Shizuku 官方只有三条启动路径：root、电脑 adb、Android 11+ 无线调试。无线启动“每次重启后都要再执行启动步骤”，配对只需一次；电脑启动命令为 `adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh`，必须由主机执行。USB 调试不会把 adbd 开放给本机 app，也没有本机 ADB 服务可供 app 连接。

app 可以下载并请求安装 Shizuku（PackageInstaller 需要用户确认），但无法启动其服务。新版 Android 对 app 可写目录执行文件有 W^X 限制，所以“下载一个 exploit ELF 后直接 exec”不可靠；LSPrivilege 正是用 APK 只读 native 库，或经 shell/Shizuku 放到 `/data/local/tmp`。来源：[Shizuku 手册](https://shizuku.rikka.app/guide/setup/)、[CVE-2026-98260 说明](https://github.com/YuKongA/CVE-2026-98260)。

## 2. 两条路线

- **纯手机（无 PC）**：仅当完整 `uname -r` 命中已收录 profile、且 `recommend_shizuku = 0`。最小链：安装 Root 管理器 APK（KernelSU/APatch 等，提供 `libksud.so`/`libapd.so`）→ 安装带 exploit 引擎的 app（LSPrivilege 或自研合入）→ direct 提权 → root child 调 `ksud late-load --kmi android14-6.1` → 管理器弹窗授权 su → 选模块。装管理器 APK 仍需用户确认。
- **首启需电脑**：无 app 域 profile、或 profile 标 `recommend_shizuku = 1` 的机型。电脑启动 Shizuku → app 申请 Shizuku 权限 → 经 shell 跑 CVE-2026-43499/98260 → late-load。冷启后 Shizuku 与 root 都没了，要重来；无线调试可免电脑但要用户手动配对。仅 USB 调试不够。

## 3. 生态与小米 14

- [awesome-temporary-root](https://github.com/fynks/awesome-temporary-root)：索引与设备证据表，不是 exploit。
- [DirtyFrag](https://github.com/mitschud/DirtyFrag)：CVE-2026-43284（ESP-in-UDP 页缓存写）的 app exploiter，声明“Shizuku not needed”；需 KMI 匹配模块和管理器；Samsung 主向，未找到小米 14 支持。
- GhostLock：CVE-2026-43499（futex/rt_mutex UAF）app/移植。“GhostLock App” 仓库现指向 [LSPosed/LSPrivilege](https://github.com/LSPosed/LSPrivilege)；其支持表含小米 14。竞态型，可能内核 panic。
- CVE-2026-98260：POSIX CPU timer UAF，精确 `uname -r`；多数移植经 Shizuku/shell 执行。[YuKongA 移植](https://github.com/YuKongA/CVE-2026-98260)只支持 `6.1.138-android14-11-g7b9e94e37cfa-mi`（Xiaomi Pad 7 Pro），不是本机 `…-g0c3d559bcd85-ab14529422`；未找到 houji 的已验证适配。
- [KsuLateLoad](https://github.com/NanoTurtle1145/KsuLateLoad)：只是 loader，前置已有 43499 root + Shizuku，本身不含 exploit。[RootNow](https://github.com/tw0m8/oppo-jailbreak) 仅实测 OPPO Find X8s 且依赖 Shizuku；[Root My Galaxy](https://github.com/BuSung-dev/Root-My-Galaxy) 仅三星；ReSukiSU/BakaSU 是 KernelSU 派生管理器，[JoinChang 的 Ace 6T 分支](https://github.com/JoinChang/ReSukiSU) 集成了 GhostLock，不是通用漏洞。
- 【事实】Android 2026-11 公告修复了 43284、43499（PoC 已公开）。【推断】带 2026-11 及以后补丁的新机很可能已修这两条，须等新漏洞/适配，不能靠现有 app 域方法。

## 4. LSPrivilege 合入的最小方案

【事实】LSPrivilege 的 direct 路径里，Android 层负责解析 profile、找管理器，再用 `ProcessBuilder` 启动 native；native 是可执行 ELF，不是 JNI。direct 入口为 `--lsprivilege-app-call --enable-status-record`，stdin 传“4 字节长度 + PRIV1 v2 profile”，stdout 分步状态需 ACK；环境变量 `LSPRIVILEGE_KSUD` 指向已安装管理器的 `libksud.so`/`libapd.so`。没有管理器时 W1/W2 仍给 uid 0，但不加载任何模块。

**最小可行（推荐）**：不移植 Kotlin/Compose UI，内置预编译 arm64 `liblsprivilege.so` + 各机型预生成的 profile `.bin`，在我们的 Java 代码里照抄 direct 协议启动 native，自己做精确 `uname -r` 匹配、管理器扫描、状态/日志。只有要编辑或导入 profile 时才需要移植其 `profile-core`/HOCON 解析。`--load-prebuilt-profile` 是 adb shell 入口，会跳过 W3，不能替代 app 域入口。源 app minSdk 31、仅 arm64，native 靠 `useLegacyPackaging` 解压到 `nativeLibraryDir`。

**全量 fork Kotlin+Compose**：profile 导入、OTA、Shizuku、调试最全，但与现有 Java/AAPT 构建、minSdk 24/target 28 冲突，成本最高。**外部助手安装**：只引导安装 LSPrivilege+管理器并由用户运行，工程最少，但非单 app，依赖用户完成，只适合过渡。

**许可证**：LSPrivilege 仓库为 Apache-2.0，保留 LICENSE/署名可复用；但它致谢的 `ghostlock-oneplus`、`CVE-2026-43499-popsicle` 仓库未带 LICENSE，正式合入/分发前应向作者确认。KernelSU 仓库 GPL-3.0（`kernel/` 为 GPL-2.0）；`libksud.so` 应在运行时定位已安装管理器，**不要打包**。若自行打包，需按 GPL-3.0 提供对应源码并处理内核模块的 GPL-2.0 许可。

## 5. 自动下载、风险与边界

【事实】Android 不允许无提示安装 APK；可写目录执行下载的 ELF 也受 W^X 限制；自动化的极限是“下载 + 校验”，安装/运行仍要用户手势。需要 INTERNET、下载缓存、PackageInstaller/“安装未知应用”用户授权、可执行 native（内置或经 Shizuku）以及管理器的 su 授权。校验：固定仓库/tag/资产、SHA-256、APK 签名与包名、profile/native 版本一致，再核对完整 `uname -r`、机型、补丁；不自动执行未审核 profile。

必须保留：每次执行漏洞单独确认；校验 SHA-256 与 APK 签名/包名；显示来源；禁止写 boot/init_boot/vendor、解 BL、fastboot；不自动重试、不持久化；仅当前开机有效，失败/异常用冷启回滚；模块只进 `/data/adb/modules`。风险包括内核 panic、变砖/丢数据、SELinux 放宽、供应链投毒、仓库被接管；不能承诺“自动下载执行安全”。

## 6. late-load 与热启动模块

【事实】`ksud late-load` 在系统启动后加载内核模块，会立即执行 `late-load.sh`、`system.prop`、overlayfs、`post-mount.sh`、`service.sh`、`boot-completed.sh`；但 `initrc` 注入和 `preinit` 不可用。因此脚本/SELinux/属性/overlay 类可以当前开生效；Zygisk/LSPosed 等需注入 zygote 的模块要 KernelSU 软重启或重启 zygote（内核不重载，临时 root 保留）。冷重启后 root、模块活动状态全消失；`/data/adb` 文件虽在，也不会自动加载。不能保证“任意模块无需重启”。来源：[KernelSU 模块指南](https://kernelsu.org/zh_CN/guide/module.html)。

## 7. 分阶段建议与不能保证的点

从仅 USB 调试的新机出发，本应用现在能自动完成的只有指纹、精确 profile 匹配、来源/风险展示、状态检测、下载校验和引导；装管理器/Shizuku 都需用户操作。随后用预编译引擎接 direct，只激活已收录且有证据的 profile；无管理器时明确“只到 uid 0”。自动下载只做 APK/profile 数据校验，不做静默执行。

缺 profile 的新机、2026-11 后补丁、严格只有本应用、无管理器的场景，必须等上游漏洞/适配或用户安装管理器。不能向用户保证：任何新机一键 root；所有模块免重启生效；重启后保留 root；自动下载执行无风险；仅 USB 调试即可启动 Shizuku。

## 本机证据与来源

- 本地：`/root/workspace/临时root-LSPosed-热重启方案.md`（2026-12-13 记录 GhostLock 后 late-load 与 LSPosed 重启成功，是主要成功证据）；`/root/workspace/adb-solution/recover_root.log` 只到 uid 0/handoff，同次 `/root/workspace/adb-solution-ghostlock_ksu.log` 的 ksud 有 `wrap.log: Permission denied`，不足以单独证明这次 late-load 成功；`/tmp/ghostlock_root.sh`（扫描管理器 `libksud.so` 并执行 late-load）。本机不是空白机，不能据此声称新机可复现。
- [Shizuku 手册](https://shizuku.rikka.app/guide/setup/)
- [LSPrivilege](https://github.com/LSPosed/LSPrivilege)、[支持设备表](https://github.com/LSPosed/LSPrivilege/blob/main/docs/kernel_profiles/SUPPORTED_DEVICES_ZH.md)、[小米 14 profile](https://github.com/LSPosed/LSPrivilege/blob/main/app/src/main/assets/kernel_profiles/6.1.138-android14-11-g0c3d559bcd85-ab14529422.conf)、[direct 代码](https://github.com/LSPosed/LSPrivilege/blob/main/app/src/main/kotlin/org/lsposed/lsprivilege/data/AndroidLSPrivilegeRepository.kt)
- [awesome-temporary-root](https://github.com/fynks/awesome-temporary-root)、[Xiaomi 支持页](https://github.com/fynks/awesome-temporary-root/blob/main/docs/devices/xiaomi.md)
- [DirtyFrag](https://github.com/mitschud/DirtyFrag)、[ghostlock-oneplus](https://github.com/JoinChang/ghostlock-oneplus)、[YuKongA/CVE-2026-98260](https://github.com/YuKongA/CVE-2026-98260)
- [KernelSU 模块指南](https://kernelsu.org/zh_CN/guide/module.html)、[KernelSU 许可证](https://github.com/tiann/KernelSU/blob/main/LICENSE)
- [Android 2026-11 公告](https://source.android.com/docs/security/bulletin/2026/2026-11-01)、[GovCERT 通告](https://www.govcert.gov.hk/en/alerts_detail.php?id=2159)
