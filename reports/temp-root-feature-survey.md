# 锁定 Bootloader 的一键临时 Root 工具功能调研（2026-12）

- 调研日期：2026-12-18（Asia/Shanghai）。只读调研：未操作手机、未执行 exploit、未改 `rootapk` 源码。
- 目标：找出当前好用的“锁定 Bootloader、仅本次开机有效”临时 Root 工具，以及值得移植到 `com.dsh.perf.root` 的产品能力；不评估/不提供具体利用步骤。
- 来源：官方 GitHub README、文档、Release/Release notes、只读源码，以及 `fynks/awesome-temporary-root` 索引。版本号与状态都以 2026-12-18 页面为准。
- 说明：`rootapk` 正在并行开发；本报告观察到的现状包括 82 个 GhostLock profile、`ModuleSafety`、`HotStartModules`、Shizuku 只读/受限通道、`SchemeIndex`。若工作区又更新，以最新源码为准。
- 术语：下文的“临时 Root”均指当前 boot 生效、冷重启即失效；“KSU late-load”是加载 KernelSU 内核模块的手段，不是单独的提权漏洞；“shell su”指 uid 2000 经 `--allow-shell` 等策略可用的 `su`，不等于普通 App 获得 `su`。

## 0. 先给结论

1. 现在的一键工具不再是单一 PoC：主流形态是“精确匹配（机型/固件/完整 `uname -r`/页大小）+ 内置或下载的 payload + 安装管理器 + 验证 Root/模块”。**“一键”只对白名单内、逐版本验证过的设备成立**；越像 Root My Galaxy Next 这种项目，越把“支持/验证/失败”做成状态机，而不是一个必成功按钮。
2. 最值得搬的不是更多漏洞，而是：**可信的就绪状态、一次开机只尝试一次的账本、失败分层与重启后重试、可回读的日志、来源 pin/校验、管理器授权引导**。这些能直接降低误判、反复失败和误操作。
3. 本 app 在有些方面已经领先：精确 `uname -r` 匹配 + 82 个 profile 哈希、方案索引缓存、模块静态/兼容性审计、白名单热启动顺序。**不建议从这些项目搬模块扫描、模块热启动或启动顺序的完整方案**，重复且可能破坏现有安全约束。
4. 许可证必须逐项看：LSPrivilege / Root My Galaxy Next / Root My Device / Root My Galaxy Ultra 是 Apache-2.0；KsuLateLoad、Chillet's Laboratory（app 代码）是 MIT；DirtyFrag / DFRoot / Time-My-Galaxy 是 GPL-2.0；Shark-en 是 GPL-3.0；RootMyVivo、UniRoot、LSPromise 仓库没有许可证；Shark-Moto 是 NOASSERTION。**没有许可证的项目只能读设计，不能拷代码/资源/字符串。**
5. KsuLateLoad 的 README/标题写的是“已具备 CVE-2026-43499 临时 Root”，而 awesome-temporary-root 的工具表把它标成“98260 UAF”。这两处不一致，且该 app 本身不含 exploit。使用它前必须按目标机实际 helper 和 `ksud` 版本确认，不能照抄索引标签。
6. 《Root My Galaxy Next》是这轮最完整的产品化样本：三态 KernelSU 就绪、独立读数验证、一次 boot 的尝试账本、失败后“重启重试/等待后重试/立即重试”、可配置方案源并 pin commit、运行记录带 source+commit、清理留在设备上的文件。下面多数建议来自它；但它是韩国/三星生态，代码虽然 Apache-2.0，payload/管理器仍有各自许可证，不能整体照搬。
7. 没有产品能保证“不砖、不丢数据、一定能拿到 App 的 su”。所有项目都可能在错误 profile、竞态失败、模块冲突或后续写入时 panic/重启；普通 App 的 `su` 必须由 Root 管理器授权，App 不能自己绕过。详见 §5。

## 1. 六个代表项目

选中这六个（5 个任务点名方向 + 一个产品化最完整的样本）：

| 编号 | 项目 | 路线/定位 | 最新公开版本（2026-12-18 页面） | 许可证 |
|---|---|---|---|---|
| A | [LSPosed/LSPrivilege](https://github.com/LSPosed/LSPrivilege) | GhostLock/LSPrivilege，多后端内核临时提权 + 管理器加载 | Pre-release v1.2 (607)，release 页；仓库/提交仍活跃到 12 月 | Apache-2.0 |
| B | [mitschud/DirtyFrag](https://github.com/mitschud/DirtyFrag) | CVE-2026-43284，确定性页缓存写，Samsung 主向 | v1.19（2026-12-11） | GPL-2.0-only |
| C | [kpgc10kai/Shark-en](https://github.com/kpgc10kai/Shark-en) | CVE-2026-98260/99491，多机型 + 管理器热切 | v2.6.1（2026-12-11） | GPL-3.0（自身） |
| D | [zenyxx-xd/RootMyVivo](https://github.com/zenyxx-xd/RootMyVivo) | vivo/iQOO，GhostLock + DirtyFrag 一键 | 1.5.6（2026-11-29） | **无 LICENSE** |
| E | [NanoTurtle1145/KsuLateLoad](https://github.com/NanoTurtle1145/KsuLateLoad) | 仅有临时 Root 后的一键 KSU late-load 助手 | v1.2（2026-11-01） | MIT |
| F | [rushiranpise/Root-My-Galaxy-Next](https://github.com/rushiranpise/Root-My-Galaxy-Next) | 三星，GhostLock/DirtyFrag/98260 一键与完整状态机 | ci-1.0-59（2026-11-12） | Apache-2.0（app）；payload 另有许可见仓库 |

### 1.1 LSPrivilege

- **定位**：模块化的内核临时提权 app；当前后端是 GhostLock（CVE-2026-43499），设计上可接多个漏洞后端。它负责提权并把选中的 Root 管理器（KernelSU/APatch 等）的 daemon 交给 native 加载。项目前身/旧包名是 `com.ghostlock.app`；607 起改名 `org.lsposed.lsprivilege` 并换成新协议；本 app 现用的 602 与 607 的 flag/状态协议不同，见 `reports/ghostlock-direct.md`。
- **支持/匹配**：按完整 `uname -r` 精确匹配，当前内置索引 88 条（本报告对仓库 `main` 的 `index.conf` 计数）；没有匹配就拒绝，不做模糊回退。另有 `docs/kernel_profiles/SUPPORTED_DEVICES*.md` 列机型与内核，部分标注“Shizuku recommended”。新内核可导入：完整 OTA ZIP 链接、本地 `boot.img`（可加 `xbl_config.img`）、v2 HOCON `offsets.conf`，旧 v1 JSON 可在 app 内转换；导入结果是“候选 profile”，校验字段、拒绝已修复的 `remove_waiter()`（提取器退出码 6），生成成功不等于设备已支持。[README_ZH](https://github.com/LSPosed/LSPrivilege/blob/main/README_ZH.md)、[porting guide](https://github.com/LSPosed/LSPrivilege/blob/main/docs/kernel_profiles/README.md)、[支持列表](https://github.com/LSPosed/LSPrivilege/blob/main/docs/kernel_profiles/SUPPORTED_DEVICES.md)。
- **Shizuku/电脑**：direct app 入口不需要 Shizuku/电脑；若 profile 的 `recommend_shizuku=1` 或用户手动开启，则走 Shizuku shell，可跳过 W3 seccomp 绕过；README 要求 Shizuku 先经 ADB 启动并点状态卡授权。没有 Shizuku 也能跑 direct（前提是精确 profile 且 app seccomp 路径可走）。[README_ZH](https://github.com/LSPosed/LSPrivilege/blob/main/README_ZH.md)
- **管理器/模块**：内置扫描 KernelSU、SukiSU Ultra、BakaSU/ReSukiSU、KowSU、APatch 等固定包名；对 SukiSU Nova 用 `lib*.so` 中的 `userspace/ksud/src` 标记识别随机命名的 ksud；也可“Show all apps”手动选择。缺 `libksud.so`/`libapd.so` 时仍可到 uid 0，但不加载模块。**app 不打包 ksud**；`safe mode` 可禁用全部模块；启动顺序是 W1→W2→W3→handoff→管理器 ksud/apd；`force attack test` 忽略已有 Root 重跑（测试用）。[ManagerScanner.kt](https://github.com/LSPosed/LSPrivilege/blob/main/app/src/main/kotlin/org/lsposed/lsprivilege/data/ManagerScanner.kt)、[README_ZH](https://github.com/LSPosed/LSPrivilege/blob/main/README_ZH.md)
- **状态/成功率**：没有公开的整体成功率或排行榜；支持表是逐机型/内核的已验证/待验证列表。运行中会持久化原生步骤状态（W1/W2/W3），进程若中途 panic/被杀，下次打开会提示“上一次运行被中断”；可在失败 W3 时提示改用 Shizuku。执行参数有按 profile 的尝试次数/超时/CPU 选择等，见 [defaults.md](https://github.com/LSPosed/LSPrivilege/blob/main/docs/kernel_profiles/defaults.md) 与 UI strings。**“Run”结束或退出码 0 不等于 KSU/App 的 `su` 可用**，最终仍需以管理器/root 状态为准。
- **安全性/许可证**：Apache-2.0。仓库基于 NebuSec/CyberMeowfia、JoinChang/ghostlock-oneplus、x-spy/CVE-2026-43499-popsicle；其中后两者在本次检查时仍无 LICENSE。要正式分发实质性合并代码，需向作者确认授权链；当前 app 已携带的 602 二进制也要保留署名/NOTICE。KernelSU 的 ksud/kernel 是 GPL，**不应在 APK 里打包 ksud/libksud**，应运行时定位已安装管理器的库。原生内核利用本身可能 panic/重启；profile 字段错误可破坏内核内存。[仓库](https://github.com/LSPosed/LSPrivilege)、[许可证](https://github.com/LSPosed/LSPrivilege/blob/main/LICENSE)
- **值得看**：profile 校验/导入、步骤状态 + 中断提示、Shizuku 推荐开关、safe mode、管理器随机 ksud 识别。

### 1.2 DirtyFrag

- **定位**：CVE-2026-43284 的 app 端临时 Root（Samsung 为主，基于 One UI 风格 UI）；通过页缓存写原语加载自己的内核模块，再由模块启动所选管理器的 SU daemon。上游是 [diabl0w/DFRoot](https://github.com/diabl0w/DFRoot)。
- **支持/匹配**：README 明确“兼容性取决于设备内核与安全补丁”，不支持时反馈“不是漏洞设备（内核太新/厂商回移补丁）”；没有通用的设备白名单，主要按 KMI 选择预编译内核模块（仓库带 8 个 KMI 的 `.ko`，提交信息也说明按 GKI level 选）。Samsung 需要 diabl0w 的 KernelSU 构建；管理器必须带 `libksud.so`。[README](https://github.com/mitschud/DirtyFrag)
- **Shizuku/电脑**：不需要 Shizuku；在设备上直接运行；没有电脑依赖。
- **管理器/模块**：app 内选择 SU 管理器，自 1.10 起不再打包 ksud，改为从所选管理器 APK 的 `libksud.so` 暂存；选择缺少 `libksud.so` 的管理器就拿不到 Root。可以不 Root 切换“KernelSU Modules”开关（由内核模块在 ksud 启动前应用）；有 RO 分区保护和自动软重启；`Autorun` 需要 Expert mode，且失败的运行会自动关闭 Autorun 防止 bootloop；有“从版本页更新”的 pill。[README](https://github.com/mitschud/DirtyFrag)
- **状态/成功率**：没有公开的整体成功率；运行窗口 70 秒，README 专门说明“进度条停在 0% 是日志映射，不是 exploit；不要重复跑”；日志可能显示 `SUCCESS` 或 `ksud exited with error` 但实际没有 Root，需要区分。失败/不兼容会有说明；重启是恢复路径。日志可一键保存到 Download。[README FAQ](https://github.com/mitschud/DirtyFrag)
- **安全性/许可证**：GPL-2.0-only；README 强调 GPL-2.0-only 不能吸收 GPL-3.0 代码。直接把 DirtyFrag/DFRoot 代码并入非 GPL app 有强 copyleft 义务，不能只看功能；可以参考交互与状态设计。Samsung 专用路径、Odin/Download Mode 授权字节写入等属于高风险设备特定能力，不建议照搬到通用 app。[README](https://github.com/mitschud/DirtyFrag)
- **值得看**：失败后的 Autorun 互锁、无需 Root 的模块总开关、图像分区只读保护、把诊断日志一键保存。

### 1.3 Shark-en

- **定位**：OnePlus/OPPO/Realme 等设备的一键临时 Root + 管理器切换工具；支持 CVE-2026-98260 的多个内核链，2.6.1 还加入 vivo X300 Ultra 的 CVE-2026-99491 链。它基于 Yunnijian/Shark 的英文 fork；上游源码在 2026-11 移除，之后只能从发布的 APK 移植功能/配置。
- **支持/匹配**：用完整 `uname -r` 精确列设备/内核；当前稳定 2.6.1 的 README 表格列了大量 OnePlus/OPPO/Realme/vivo/HONOR/POCO 设备，并明确“只把 3/3 干净启动验证的 profile 视为 stable”，还有 3/3 pending、1/3 experimental 等标注。设备匹配失败不运行。支持 7 个管理器：KernelSU、KernelSU Next、BakaSU、SukiSU Ultra、SukiSU Nova、YukiSU、FinaSU；管理器 APK 不随 app 分发，需要先安装。[README](https://github.com/kpgc10kai/Shark-en)、[v2.6.1](https://github.com/kpgc10kai/Shark-en/releases/tag/v2.6.1)
- **Shizuku/电脑**：可用 Stellar/Shizuku；也支持 Android 无线调试在本机配对（可选无障碍助手自动读取 6 位配对码），或用电脑 `tools/wired-adb.sh` 启动 shell server。无线配对成功后不需要电脑；使用有线方式时需要跑脚本。
- **管理器/模块**：普通模式用所选管理器 APK 自带的 ksud + LKM；`Dynamic Switching` 用内置 `libksud_universal.so` + 通用 KSU LKM，首次必须干净启动、之后可在 6.18/6.12 上热切管理器（vivo X300 Pro/Ultra 链不支持），不需要重启/重新利用；切换只改内核里的管理器配置，不卸载模块。extras 包含 VFS（6.18）/SUSFS（6.12）、关闭安全弹窗、Root 后软重启、卸载安全守护；KPM 尚未启用；可下载 Droidspaces 模块到 Download 后由管理器刷入。自定义管理器必须提供可核验来源、commit/tag、APK 签名证书。[README](https://github.com/kpgc10kai/Shark-en)
- **状态/成功率**：以 3/3 这类逐 profile 的验证标签为主，没有整体成功率；`One-click root` 成功后按钮变 `Verify / root again`，exploit 输出 `DONE` 后还有管理器授权/模块加载步骤。实时日志可分享/导出，每次运行保存完整日志到 History；`auto root` 如果上一次自动运行没完成，会禁用自身避免循环；更新历史提到 180 秒 watchdog、恢复 ftrace 等。竞态 UAF 可能 panic。[README](https://github.com/kpgc10kai/Shark-en)
- **安全性/许可证**：自身 GPL-3.0；通用 KSU LKM 基于 SukiSU Ultra（GPL-3.0），SUSFS guard 与 Hybrid Mount 是 GPL-2.0，UI COUI-Kit 是 MPL-2.0，Shizuku API 是 Apache-2.0；代码不能直接并入非 GPL 项目。上游源码移除、fork 通过 APK 追版本，导致新增功能的可审计性/可复现性下降——即便 app 自更新验证 SHA-256 和 APK 签名，签名只证明“同一发布者”，不证明代码可信。
- **值得看**：更新时的 SHA-256 + APK 签名双验证、无线调试免 PC 引导、不完整自动运行的互锁、7 个管理器的版本/UAPI 匹配、自定义管理器的来源要求。

### 1.4 RootMyVivo

- **定位**：vivo/iQOO 锁定 BL 的一键临时 Root。README 仍以 GhostLock（CVE-2026-43499）+ KernelSU 为主；1.3.0 起加入 DirtyFrag（CVE-2026-43284）作为主方法，按内核分支自动选择；1.5.x 继续补管理器与状态机。使用 app 内置 helper/payload，按完整内核名匹配。
- **支持/匹配**：README 的硬件验证表格只列少数：iQOO Neo 11（6.6.89/6.6.127，作者验证）、iQOO Z10 Turbo Pro（6.6.89，用户可用）；其他为“已移植待验证”。应用启动时拉取 RootMyVivo-Payloads 的目录，并在 README 旧版写下“模型与完整内核都匹配才选 payload”；发布说明还要求 DirtyFrag/GhostLock 各自的内核补丁 cutoff，并在设备不支持时显示明确原因。另有“Log buffer size = Off”预检（DirtyFrag 需要内核日志）和“Allow DirtyFrag on all kernels”开发开关。[README](https://github.com/zenyxx-xd/RootMyVivo)、[1.5.6](https://github.com/zenyxx-xd/RootMyVivo/releases/tag/1.5.6)、[payload 仓库](https://github.com/zenyxx-xd/RootMyVivo-Payloads)
- **Shizuku/电脑**：README 写 Shizuku（ADB 模式）或 ADB TCP 作为 shell 载体；但 1.5.0 release notes 明确移除“端口授予、persist 属性、adb_keys、adbd 重启”等持久化 ADB 机制，改回本地状态检测。也就是说，首次仍可能需要 Shizuku/无线调试，但“root 后长期保 ADB”不再是其卖点；具体以 1.5.6 实际行为为准。
- **管理器/模块**：会扫描已安装管理器（含随机名 ksud 的 SukiSU Nova、FinaSU 等），支持显式选择；若所选管理器未安装，会下载官方最新真实 release 并通过系统安装器安装（1.3.x 起）；README 要求 app 使用 `QUERY_ALL_PACKAGES` 才能看到 SukiSU Nova/FinaSU。Root 检测改用 bootstrap marker `/dev/dfm5`，不依赖 adb/模块隐藏/su bind；软重启使用管理器模型，未授权时会弹出“在管理器给 RootMyVivo 授权”；`ksud soft-reboot` 有 kill system_server 回退。模块由管理器生态提供，app 没有模块热安装器。
- **状态/成功率**：无整体成功率；硬件验证表/待验证表可查。实时日志、历史记录（可展开、复制；复制文本带头部机型/内核/补丁）、成功卡片、退出码/e=2/e=3 等明确失败文案；失败后检查 `su -c id` 的实际输出，不把 su 退出码 0 当授权成功；1.5.0 起“Soft reboot after root”默认关、“Autostart after reboot”可选（BootReceiver），并可通过 `/dev/dfm5` 跳过本 boot 已 Root 的自动运行。[1.5.0](https://github.com/zenyxx-xd/RootMyVivo/releases/tag/1.5.0)、[1.5.2/1.5.3](https://github.com/zenyxx-xd/RootMyVivo/releases)
- **安全性/许可证**：**仓库根目录与 README 都没有 LICENSE**（本次通过 GitHub API 和目录核对），payload 仓库同样无 LICENSE；只能参考设计，不能直接搬代码、资源或字符串。竞态可能导致内核 panic；它对内核 cutoff 和“全内核”开发开关的处理值得看，但也说明误用风险。[仓库](https://github.com/zenyxx-xd/RootMyVivo)
- **值得看**：管理器扫描/安装/授权流程、su 输出校验、GhostLock↔DirtyFrag 双方法选择、明确失败原因与自动更新对话框。

### 1.5 KsuLateLoad

- **定位**：不是提权工具，只是当设备**已有** CVE-2026-43499 临时 Root（`/data/local/tmp/rms24/helper` root 守护进程）且已有 `ksud` 时，经 Shizuku 一键执行 `helper --late-load`，把 KernelSU 以 LKM late-load 到当前内核。app 本身不含 exploit。
- **支持/前置**：README 要求已用 43499 流程提权、helper/ksud 存在且 helper 运行、Shizuku 已启动且本 app 获授权；只对当前 boot 有效，重启后需要外部流程重新 Root。没有按机型/内核的自动匹配；是否可用取决于已有 helper/ksud 与内核 KMI。**注意**：awesome-temporary-root 把它标成 98260，但仓库标题/README 是 43499/helper；两处信息不一致，使用前必须核对。[README](https://github.com/NanoTurtle1145/KsuLateLoad)、[awesome 工具表](https://github.com/fynks/awesome-temporary-root)
- **Shizuku/电脑**：需要 Shizuku 已运行；没有说明必须电脑（Shizuku 可由无线调试启动，但使用前需已有 Root helper + ksud）。
- **管理器/模块**：不负责安装管理器，也不管理模块；只加载 KSU、验证 `kernelsu` 模块及 SELinux。功能刻意很窄，作为“loader”可降低权限面：把 exploit 与加载分离，方便用户先取得 root helper 再来 late-load。
- **状态/成功率**：UI 有“检查状态”和“Late-load KernelSU”。成功标志明确：`cat /proc/modules | grep kernelsu` 出现 `kernelsu ... Live`；README 还要求验证 SELinux 状态。检查状态会显示 Shizuku shell 身份 `uid=2000` 与 helper/root `uid=0`。没有成功率统计。[README](https://github.com/NanoTurtle1145/KsuLateLoad)
- **安全性/许可证**：MIT；Shizuku API 是 Apache-2.0。没有 exploit 代码不等于没有风险：依赖的 helper/ksud/内核模块来自外部，KSU 内核模块/管理器的许可是另一套；不能把 helper 或 ksud 直接打包进 MIT app。更正文档强调 release 包首次授权不会自动放行。[CORRECTIONS](https://github.com/NanoTurtle1145/KsuLateLoad/blob/main/CORRECTIONS.md)
- **值得看**：前置条件卡、加载前/后独立验证、将 loader 与提权最小化分离——与本 app 当前“热启动 KSU 模块”阶段对应的正是这类检查，而不是新的 exploit。

### 1.6 Root My Galaxy Next

- **定位**：Samsung Galaxy 的“明确支持机型 + 内核组合”的一键安装器/临时 Root 管理 app；是 Root My Galaxy 的独立 fork；支持 KernelSU、KernelSU-Next、ReSukiSU 三种 flavour，以及 GhostLock/DirtyFrag/98260 等路径。它对我们最关键的不是某个漏洞，而是极完整的安全状态机。
- **支持/匹配**：按“机型列表 + 三段式内核版本”匹配，并区分“精确完整 release 匹配”和“仅内核版本匹配”，高级模式可手动选但会分别警告机型/内核版本；支持多方案源（本 fork 与官方 Root-My-Galaxy-Payloads 可同时启用）、添加源前先解析并展示覆盖范围、可将源 pin 到 tag/commit、按源分别缓存、每次运行记录 source+commit；支持本地 payload 导入（校验 `.so` 名、16MiB、ELF 头，失败不替换上一次 payload）和离线模式（使用上次经校验安装成功的 payload，且每次重验大小/SHA-256/设备/内核/helper 版本）。[README](https://github.com/rushiranpise/Root-My-Galaxy-Next)
- **Shizuku/电脑**：Shizuku 作为 shell 传输（可选自启动、无电脑启动引导），也支持无线 ADB 配对；启动权限/通知等引导很完整。Root on boot 通过独立 `:autoroot_gate` 进程和 `BOOT_COMPLETED` 实现，不做“首次解锁前的 Root”；三个自动 Root 入口互斥，并各自按 boot id 记录“本 boot 是否已尝试”。[README](https://github.com/rushiranpise/Root-My-Galaxy-Next)
- **管理器/模块**：管理器 flavour 跟随 payload 而不是独立开关；管理器版本也从 payload 来源/feed 来，可以列出并下载对应 release；有三个 KernelSU 项目，不能在同一 boot 共存；app 可在 payload 流程中安装 daemon/管理器，但 KSU 授权仍需用户在管理器确认。`Install KernelSU` 开关可让流程停在“root only”且不谎称成功；支持 `Disable KSU modules`、图像分区保护（`blockdev --setro`，默认关）、自动软重启（默认开，会关闭前台 app）、root 后 `su -c id`/模块读取等。[README](https://github.com/rushiranpise/Root-My-Galaxy-Next)
- **状态/成功率**：README 没有整体成功率统计，但把状态做成独立读数：KSU 就绪三态（Loaded / Not loaded / Could not be read），证据来自内核模块列表、app 自身 `su`、helper 控制上报等；一次 `--late-load` 的退出码不算成功；运行失败会给出阶段（transport/payload/download/exploit/load/verify）、最近的原生输出和可读退出码（137→SIGKILL、126、127、255 等）。失败后的“重启并重试 / 等待一分钟再试 / 立即重试”是基于同一 boot 预算被消耗的差异化建议。[README](https://github.com/rushiranpise/Root-My-Galaxy-Next)
- **安全性/许可证**：app 是 Apache-2.0；payload 来源是单独仓库（同为 Apache-2.0 的项目结构），但实际 artifact 可能包含 GPL 的 KernelSU/KernelSU-Next/ReSukiSU 组件，必须看各 payload 与许可证；payload feed 属于远程代码执行路径，pin commit/校验大小和哈希只能降低“内容被换”的风险，不能替代信任判断。另需注意它支持“自动 Root/重启后重试”等能力，权限、后台和通知范围比纯手动 app 更大。
- **值得看**：三态就绪、独立验证、单 boot 尝试账本、失败三选一、run plan、源固定、payload 校验、残留文件清单/恢复管理；这些都是产品层功能，代码许可证相对友好（Apache-2.0），但仍应只借设计、独立实现。

## 2. 功能维度对比

> 说明：本表只表达 2026-12-18 页面上的公开能力，不把“可达 uid 0”写成“App 有 su”；也不把“profile 存在”写成“已验证”。

### 2.1 匹配、兼容性、管理器、模块与失败处理

| 项目 | 自动机型/内核匹配与 profile | 兼容性检测 + 模块安全扫描 | Root 管理器选择/自动下载 | 模块热安装/热启动 + 启动顺序 | 失败后安全回退 / 备份回滚 |
|---|---|---|---|---|---|
| **[LSPrivilege](https://github.com/LSPosed/LSPrivilege)** | 完整 `uname -r` 精确；内置 88 profile；导入 OTA/boot.img/HOCON；缺字段/已修复拒绝 | profile 字段校验、已修复拒绝；`safe mode` 禁全部模块；**无模块脚本扫描** | 自动扫描固定管理器，Nova 随机 ksud 按标记识别；可手动；不下载 APK；缺 ksud 只到 uid0 | 不负责 hot install；W1→W2→W3→handoff→ksud/apd；Shizuku 模式跳过 W3 | 步骤状态持久，下次提示“上次运行中断”；W3 失败提示 Shizuku；可 safe mode；临时 Root 冷重启清除；无数据备份 |
| **[DirtyFrag](https://github.com/mitschud/DirtyFrag)** | 按 KMI 选内核模块；不通用按机型；Samsung 侧重；漏洞检测失败提示“不是漏洞设备” | 漏洞/内核兼容检查、KMI 模块；要求管理器带 `libksud.so`；模块总开关无需 Root；RO 分区保护；**无脚本扫描** | app 内选管理器，需带 `libksud.so`；ksud 从管理器取，不打包；不自动下载管理器 | 无 hot install；内核模块→ksud/管理器；可在不 Root 时禁用/启用模块供下次；自动软重启；KSU-Samsung 需特定管理器 | Autorun 失败后自动禁用互锁，避免 bootloop；任何失败可冷重启清除临时 Root；模块开关作逃生阀；无备份 |
| **[Shark-en](https://github.com/kpgc10kai/Shark-en)** | 完整 `uname -r`；设备/内核表；3/3 验证标签；实验/待验证另标；CVE-98260/99491 | 管理器 UAPI/版本匹配；custom manager 需可核验来源/commit/签名证书；**无模块脚本扫描** | 7 个管理器，先装管理器再选；**不随 app 分发 APK**；普通模式用管理器 ksud/LKM；Dynamic Switching 通用 LKM + 热切管理器 | 无 hot install；normal 模式需重启换管理器；Dynamic 需干净 boot 后热切；extras 可挂 VFS/SUSFS；Droidspaces 管理器刷入 | 自动 Root 上次未完成则禁用；180s watchdog；失败后冷重启；管理器授权弹窗；无备份 |
| **[RootMyVivo](https://github.com/zenyxx-xd/RootMyVivo)** | 模型 + 完整内核匹配；GhostLock/DirtyFrag 自动选择/覆盖；内核 cutoff；预检 log buffer；自定义 payload | 内核分支/补丁 cutoff、明确不支持原因；开发“全内核”开关有风险；**无脚本扫描** | 扫描含随机 ksud/FinaSU；显式选择优先；未安装可下载官方最新并系统安装；`QUERY_ALL_PACKAGES` | 无 hot install；bootstrap 加载/管理器；KSU soft reboot；`/dev/dfm5` 检测；管理器授权后可读模块 | 双方法自动回退/重试入口；失败输出真实 su 错误；软重启/自动重启可选（默认关）；BootReceiver 自动 root；无备份 |
| **[KsuLateLoad](https://github.com/NanoTurtle1145/KsuLateLoad)** | 无自动匹配；要求已存在 43499 helper + ksud | 只检查 helper/ksud/Shizuku；无模块扫描 | 不管理管理器；只 loader | 无模块管理/热启动；Shizuku→helper→ksud late-load→验证 | 前置检查不通过不执行；做完验证模块 Live/SELinux；冷重启清除；无备份 |
| **[Root My Galaxy Next](https://github.com/rushiranpise/Root-My-Galaxy-Next)** | 机型 + 三段内核；区分 “精确 release” 与 “仅版本”；feed 多源、pin commit/tag、本地 payload、离线缓存重验 | 精确匹配/警告；payload header/大小/哈希校验；源解析；启动前读数；图像分区保护；KSU 模块安装检查；**无完整脚本安全扫描** | flavour 跟 payload；管理器版本来自 feed；可下载/安装对应管理器和 KernelSU；三 flavour 不共存；KSU 授权必须用户给 | 无通用 hot install；Install KernelSU 开关；禁用 KSU 模块；自动软重启（默认开）；模块 reload；启动后需软重启才能让模块进入框架 | 失败三选一：重启重试（盘上先 arm）/等待约 1 分钟/立即重试（标注成功率低）；自动 Root 门每 boot 单次尝试（手动可等待重试）；失败阶段/退出码；Recovery Management；Trash 清单；**无数据备份** |

### 2.2 状态、UI、更新源与许可证

| 项目 | 成功率 / 状态回读 | 日志与历史 | UI/引导 | 更新源 | 许可证/安全边界 |
|---|---|---|---|---|---|
| **LSPrivilege** | 无公开成功率；逐 profile 支持表/Shizuku recommended；步骤状态 + 中断记录 | 步骤状态持久；README 记录原生 stdout/ACK 语义；调试日志可导出（含 dmesg/pstore）；每次 KSU 日志唯一命名 | 单页状态卡、Run/参数/导入/调试区；文档扎实；Pre-release | GitHub Releases + 预生成 profile；内置/导入；不自动更新 APK | Apache-2.0；上游衍生项目有缺 LICENSE；内核漏洞可 panic；不要分发 ksud |
| **DirtyFrag** | 无整体成功率；明确失败；日志 `SUCCESS` 仍可能无 Root；重启恢复 | 高级日志、一键保存；运行窗口 70s；不自动重复跑提示 | One UI 风格；FAQ；3 种语言；更新 pill；Odin pill（Samsung） | 自带 Release 更新 pill；CI master 构建与 release 共用签名 | GPL-2.0-only；不可混 GPL-3.0；Samsung 特定 Odin 能力高风险 |
| **Shark-en** | 逐 profile 3/3 验证；成功率取决于精确内核；失败可查看日志 | 实时日志、History、分享/导出；自动运行 watchdog；更新历史 | 中文/英文？README 为英文；接口/Extras/手动；无线调试配对辅助 | 启动检查 GitHub Releases，下载后校验 SHA-256 + APK 签名；预发布/实验版分离 | 自身 GPL-3.0；上游源码移除、fork 可审计性有限；race 可 panic |
| **RootMyVivo** | 已实测机型列表；无整体成功率；su 实际输出校验；双方法失败信息 | 实时日志、历史、复制（带头部信息）、成功/失败卡片、退出码说明 | Material UI、更新对话框、支持设备页、演示模式日志；教程详 | app 内更新（稳定/beta）；管理器与 payload 自动拉取；未见 SHA/签名细节 | **无 LICENSE**；不可拷代码；内核 cutoff 逻辑复杂，误用风险 |
| **KsuLateLoad** | 前置状态：shell uid 与 helper uid；成功需 `kernelsu` Live + SELinux | 简短的 check/late-load 状态；无历史/统计 | 最小两按钮 UI；README 简洁 | 手动 GitHub Release；无自动更新 | MIT；helper/ksud 许可另算；依赖外部 Root 流程 |
| **Root My Galaxy Next** | 无整体成功率；三态 KSU 就绪，多读数；`--late-load` 退出码不算成功；失败阶段/退出码 | 运行详情、阶段、输出尾部；历史保留来源与 commit；启动历史；Trash | 设置分组、Run plan、源 pin、详细说明（文档很长）；引导最全 | 多源 feed，添加前验证，pin commit，缓存，离线重验；app 更新检查 | app Apache-2.0；payload/KSU 另许可；自动 Root、后台、软重启权限面较大 |

### 2.3 对比要点

- **自动匹配**：最严格的检查组合出现在 Root My Device（内核 release + 构建显示 ID + SDK + ABI + 页大小）、Root My Galaxy Next（机型 + 三段内核，并区分完整 release）和 RMGU（型号/固件/完整内核/SDK/ABI/页大小）；其次才是完整 `uname -r`（LSPrivilege、Shark-en、RootMyVivo、GhostLock 当前 app）。本 app 目前对 GhostLock 只到 `uname -r` + SDK/ABI，**这已经不错，但还不是完整身份门禁**。
- **失败后安全回退**：这些项目没有一个做“自动重试并保证安全”。做得更好的是“不马上重试”：冷重启清除临时 Root、明确记住本次失败、限制自动运行，必要时提示用户选择等待/重启/立即重试（Root My Galaxy Next）。DirtyFrag 的 Autorun 互锁、Shark-en 的自动运行自我禁用、RootMyVivo 的显式授权检查都属于这一类。
- **模块热启动**：六个项目都没有实现 KernelSU 官方“hot install”分类或 Zygisk 热启动编排；Shark-en 的“管理器热切”不是模块热启动；Root My Galaxy Next 的“自动软重启”只是让已挂载模块进入框架，需要重启 Android 框架。**本 app 的 zygisksu→Zygote 重启→Vector 白名单链比这些项目更深入**，应保留并继续做回读，而不是引入外部方案覆盖它。
- **模块安全扫描**：这些项目普遍不做脚本级安全扫描（最多有来源/签名/大小哈希或 safe mode）。本 app 已有 `ModuleSafety` 静态/运行期审计、兼容性检查和 `ModuleProbe`，**这是当前优势，不应削掉**。但审计是启发式，不能承诺“100% 防格机”。
- **权限边界**：各项目都最终需要 Root 管理器给 App 授权（Root My Galaxy Next 明确区分“daemon 已安装”与“管理器存在”；KsuLateLoad 只到 shell/root helper）。没有任何 app 能自动让 KernelSU 授权自己；RootMyVivo 的“授权失败”提示、RMGNext 的三态读数是正确处理方式。

### 2.4 本 app 现状与缺口（截至 2026-12-18 22:5x 的工作区）

- **已有**：brand/scheme 索引（awesome-temporary-root 的 `raw main`，带缓存/回退）；82 个 GhostLock profile 的精确 `uname -r` 与双重哈希校验；内置 GhostLock direct 引擎；Shizuku UserService（只读采样/状态探针，现有脚本接口用于 root 通道）；Root 状态（完全/shell-only/临时）；模块安全审计 + 兼容性检查 + 启动历史；白名单热启动链；本地授权与安全文档门禁。
- **缺口（相对本项目最佳实践）**：
  - 运行级持久账本/历史（引擎运行仍主要在内存；没有“上次运行中断”检测、没有一次 boot 一次尝试的记录、没有跨进程运行锁）；
  - 步骤级状态（当前 602 native 未启用 `GLK_STATUS`；`GhostRoot` 明确不启用 status-record）；
  - 失败阶段/退出码的可读解释与失败后的重试选择；
  - 完整身份门禁（构建号、SDK、ABI、页大小、安全补丁）与“候选/已实测”标签；
  - 管理器清单/授权引导仍偏弱（已能列出 APatch 包，但 `GhostRoot` 只解析固定名管理器的 `libksud.so`；APatch/`libapd`、Nova 随机 ksud 是否被旧 602 引擎支持需要实测；没有“打开管理器授权/未授权”动作）；
  - 方案源的 pin/哈希/提交溯源（当前抓取可变 `main` 文档）；
  - 残留文件查看/清理（`/data/local/tmp/dsh_hotstart.*` 等，虽不自动删除，但没有集中列表）；
  - 失败后自动互锁（引擎在同一 boot 可以连续点，只有 `AtomicBoolean` 在本进程内防并发）；
  - 对 profile 标为“需要 Shizuku”的执行通道（当前只读通道足够监控，尚未提供受控执行；必须评估权限扩大）。

## 3. 最值得搬来的 12 个功能（按价值/工作量排序）

> 价值/工作量在“纯 Java、无新依赖、保留现有 native 现状”的前提下估算：S ≤ 0.5 天，M ≈ 1–2 天，L ≈ 3 天以上；真机验证另计。排序优先考虑价值/工作量比，并兼顾与现有功能是否重复；“来源”均指官方仓库。
>
> 许可红线：**LSPrivilege、RMGNext、Root My Device、Root My Galaxy Ultra 的 app 代码为许可较宽松的 Apache-2.0（仍需署名/保留 LICENSE）；KsuLateLoad 是 MIT；DirtyFrag/Shark-en 是 GPL，如果只借鉴思想、自己重写则风险小；RootMyVivo 无许可证，不得拷代码/资源/文案。** 任何项目的 payload、ksud、KernelSU 内核模块须按各自许可证处理，不能因为 app 是 Apache-2.0 就一并复制。

| 优先级 | 功能 | 来源与链接 | 价值/工作量 | 针对本 app 的落点与不可直接搬/风险 |
|---|---|---|---|---|
| 1 | **KSU/临时 Root 三态就绪**：`Loaded / Not loaded / Could not be read`，并区分“App 已获 su / 仅 shell su / 管理器未装或未授权 / 无法读取”；用两个独立证据（模块列表、`su -c id`、必要时助手控制上报） | [RMGNext: KernelSU readiness](https://github.com/rushiranpise/Root-My-Galaxy-Next#kernelsu-readiness)；[RootMyVivo 1.5.x su 输出校验](https://github.com/zenyxx-xd/RootMyVivo/releases)；[KsuLateLoad 检查状态](https://github.com/NanoTurtle1145/KsuLateLoad)；[LSPrivilege 管理器说明](https://github.com/LSPosed/LSPrivilege) | 5 / S | 现有 `probeTempRoot` 只有 Shizuku 探针，读不到时要能显示“无法读取”，不要退化成“未 Root”。不要把 `su` 退出码 0 当授权成功。**App 不能自己给自己授权**；只能提示用户到管理器点同意。RMGNext 的载荷/管理器语义不要照搬。 |
| 2 | **运行账本 + 单运行/单 boot 尝试记录 + 中断检测**：runId、bootId、开始/结束时间、阶段、退出码/信号、传输方式、管理器、profile release、日志路径；开机发现上次停在 RUNNING 就提示；同 boot 的失败计数/限制由用户确认；跨进程用 bootId+pid+starttime 防并发 | [RMGNext: One run at a time（boot id/pid/starttime）](https://github.com/rushiranpise/Root-My-Galaxy-Next#one-run-at-a-time)、[boot gates](https://github.com/rushiranpise/Root-My-Galaxy-Next#root-on-boot)；[LSPrivilege “上次运行中断”提示](https://github.com/LSPosed/LSPrivilege)；[DirtyFrag Autorun 互锁](https://github.com/mitschud/DirtyFrag) | 5 / S | 目前只有内存 `rootEngineRunning` + 局部 `AtomicBoolean`；纯应用层即可先做，不需要改 native。用现有 App 启动历史/`boot_id` 读取能力。日志要限长、轮转，避免敏感数据；不要自动重试竞态。 |
| 3 | **失败后三选一**：重启并重试（若做 BootReceiver，需在重启前持久化，且记录所属 boot）/等待约 1 分钟再试/立即重试（明确标注“最少成功机会”）；同一 boot 的尝试/pipe 预算耗尽时只建议重启 | [RMGNext: After a run ends](https://github.com/rushiranpise/Root-My-Galaxy-Next#after-a-run-ends)、[When a run fails](https://github.com/rushiranpise/Root-My-Galaxy-Next#when-a-run-fails)；[DirtyFrag 自动运行互锁](https://github.com/mitschud/DirtyFrag) | 5 / S–M | 先做 UI 与账本，BootReceiver 作为后续独立功能；默认不自动重跑。不能保证“等一分钟就成功”；这只是上游观察。不要把 KernelSU 软重启当冷重启回滚。 |
| 4 | **失败分层 + 退出码解释**：transport / payload 解析 / 下载与校验 / exploit / 加载 KSU / 验证等阶段；137→signal 9、126/127/255 的可读含义；保留原生日志尾部；失败卡与历史记录阶段 | [RMGNext: When a run fails](https://github.com/rushiranpise/Root-My-Galaxy-Next#when-a-run-fails)；[LSPrivilege 的 W3 失败提示](https://github.com/LSPosed/LSPrivilege)；[RootMyVivo 失败检查](https://github.com/zenyxx-xd/RootMyVivo/releases)；[GhostRoot 现状](</root/workspace/rootapk/src/com/dsh/perf/root/GhostRoot.java>) 只回传 `exitCode` | 4 / S | 在 `GhostRoot.Result` 上增加阶段/可读原因；不要猜退出码含义；无法判断时显示“未知”而不是编造。该功能可作为“上次运行中断”的依据。 |
| 5 | **运行前 Run plan**：显示 profile release/来源、引擎 SHA、管理器路径、是否 direct/Shizuku、预计超时/无输出阈值、是否将禁用模块；并显示 app-side 上限；启动后只由一次“claim”更新界面，防旧查询覆盖运行状态 | [RMGNext: Run plan](https://github.com/rushiranpise/Root-My-Galaxy-Next#run-plan)、[boot settle](https://github.com/rushiranpise/Root-My-Galaxy-Next#boot-settle)；[LSPrivilege 执行默认参数](https://github.com/LSPosed/LSPrivilege/blob/main/docs/kernel_profiles/defaults.md) | 4 / S–M | 当前“超级引擎”已有流程展示，可扩展而不是重做。不要把 profile 建议值当“承诺”；不随意加新常量，先用已有超时/实测值。 |
| 6 | **管理器清单与授权引导**：固定已知包名 + APatch `libapd.so` + SukiSU Nova 随机 ksud 标记；允许手动选择；显示“未找到 ksud，只会到 uid 0，不会加载模块”；按一次跳转管理器授权；不自动安装（或用户明确点击后再装，并校验） | [LSPrivilege ManagerScanner](https://github.com/LSPosed/LSPrivilege/blob/main/app/src/main/kotlin/org/lsposed/lsprivilege/data/ManagerScanner.kt)；[RootMyVivo 1.5.0 管理器选择/扫描](https://github.com/zenyxx-xd/RootMyVivo/releases/tag/1.5.0)；[Shark 管理器说明](https://github.com/kpgc10kai/Shark-en) | 5 / M | 需要在 602 native 与 `GhostRoot.findManagerKsud` 的能力边界内实现；不要假设 APatch/Nova 一定能被旧引擎使用。若后期 targetSdk 提高，避免直接上 `QUERY_ALL_PACKAGES`，优先 `<queries>`/已知列表。不能绕过管理器同意。 |
| 7 | **完整身份门禁 + 证据标签**：在 `uname -r` 基础上加入构建显示 ID、SDK、ABI、页大小、安全补丁；区分“候选 profile / 上游列表 / 实机已验证”；不匹配时明确原因并阻止执行 | [Root My Device 的 5 字段精确匹配](https://github.com/WitAqua-tools/Root-My-Device)；[RMGNext 精确/仅版本匹配](https://github.com/rushiranpise/Root-My-Galaxy-Next)；[LSPrivilege 支持表](https://github.com/LSPosed/LSPrivilege/blob/main/docs/kernel_profiles/SUPPORTED_DEVICES.md) | 5 / M | 本 app `DeviceInfo` 已有所需字段，`SchemeIndex` 的来源表多数没有机器可读的完整设备身份，**不能把表格行自动升格为“本机已验证”**。增加额外门禁会减少可执行范围，宁可少跑。 |
| 8 | **方案源/ artifact 固定与校验**：抓取来源固定到 commit/tag，记录 source+commit；校验文档或 artifact 的大小/SHA-256；保留 last-known-good；可变 `main` 只做提示，不直接成为可信执行依据（当前本 app 只用于展示，但也不能误导） | [RMGNext: Payload sources（pin commit、运行记录带 source+commit）](https://github.com/rushiranpise/Root-My-Galaxy-Next#payload-sources)；[Root My Device 不可变 release feed](https://github.com/WitAqua-tools/Root-My-Device)；[Time-My-Galaxy 签名 per-build bundle](https://github.com/MocLG/Time-My-Galaxy)；[Shark 更新 SHA+签名校验](https://github.com/kpgc10kai/Shark-en) | 4 / M | 当前 `SchemeIndex` 从 awesome 的 raw `main` 拉 Markdown；建议至少 pin 到 commit 并把 commit 写入缓存元数据/UI。校验不能阻止已被攻陷的源，但能阻止“静默换内容”；不要自动下载/执行 APK。 |
| 9 | **残留文件/恢复动作清单**：列出 `/data/local/tmp/dsh_hotstart.*`、应用工作目录、KSU 日志等；单项/批量删除前确认；列出恢复动作（reload modules、重启 Android、软重启、reboot-and-unroot）及其风险；默认不自动清理 | [RMGNext: Trash / What the app leaves](https://github.com/rushiranpise/Root-My-Galaxy-Next#what-the-app-leaves-on-the-device)；[DirtyFrag 恢复路径](https://github.com/mitschud/DirtyFrag)；[RMGU Recovery Management](https://github.com/xorpix/Root-My-Galaxy-Ultra) | 3 / S | 本 app 的 root 脚本会写到 `/data/local/tmp`（需 shell/root 才能删）；不要自动删救援文件；`/data/adb` 不应当作普通垃圾清理。 |
| 10 | **Safe mode（本次启动禁用模块）**：运行前可以让引擎/管理器跳过模块，作为排查模块冲突的“逃生阀”；先验证 602 native 是否支持 profile 的 `safe_mode` 及补丁方式 | [LSPrivilege Safe mode](https://github.com/LSPosed/LSPrivilege)；[DirtyFrag KernelSU Modules 开关（无需 Root）](https://github.com/mitschud/DirtyFrag)；[RMGNext Disable KSU modules](https://github.com/rushiranpise/Root-My-Galaxy-Next) | 4 / M–L | **本 app 当前的 GhostRoot 没有 `patchSafeMode`/状态记录，不能只在 UI 放一个假开关**；要么完整移植/验证旧协议 meta，要么等引擎升级。模块/半持久改动可能跨 boot，不能承诺一键撤销。 |
| 11 | **受控 Shizuku 执行通道**（可选，仅对标记需要 shell 的 profile）：复用现有 Shizuku UserService，由应用侧固定引擎/profile/参数，禁止调用方传任意命令；Shizuku permission 用户确认 | [LSPrivilege](https://github.com/LSPosed/LSPrivilege)；[RootMyVivo](https://github.com/zenyxx-xd/RootMyVivo)；[TimerRoot-Next](https://github.com/laobinggunzhao-lab/TimerRoot-Next)；本 app 现有 [`ShellService.java`](</root/workspace/rootapk/src/com/dsh/perf/root/ShellService.java>) | 4 / M–L | 当前 `ShellService` 已有探针/脚本接口，但把“提权执行”加入会实质扩大权限面；不要在未评估 Shizuku 权限、min/target SDK 与安全文档前做。只做固定白名单，不要做成通用 shell。 |
| 12 | **可选的开机自动恢复 + 严格互锁**：BootReceiver、每次 boot 只尝试一次、上次失败/未完成就禁用；默认关，完全由用户启用；不在解锁前运行 | [DirtyFrag Autorun 互锁](https://github.com/mitschud/DirtyFrag)；[Shark auto root](https://github.com/kpgc10kai/Shark-en)；[RootMyVivo 1.5.0 BootReceiver](https://github.com/zenyxx-xd/RootMyVivo/releases/tag/1.5.0)；[RMGNext Root on boot](https://github.com/rushiranpise/Root-My-Galaxy-Next#root-on-boot) | 3 / M–L | 这项优先级最低：会引入后台、电池、通知和自动失败后的循环风险。若做，只做 opt-in，默认关，且不得覆盖当前“每次由用户确认”的安全模型。不能保证失败后重启必定恢复。 |

### 3.1 已经覆盖、不要重复搬

- **模块清单/脚本审计/兼容性**：本 app 的 `ModuleSafety`、`ModuleProbe` 已比这六个项目更细；不要为“抄功能”引入外部模块扫描逻辑。
- **热启动顺序**：现有白名单 (zygisksu→Zygote→Vector→Tuner→FreePPS) 与证据回读是当前优势；外部项目没有同类能力可抄。尤其不要照搬 Shark 的管理器热切或 RMGU 的离线 payload。
- **native profile 的哈希与精确匹配**：`GhostRoot` 已有 82 profile 的双重哈希、头部 release 校验；不要用“scheme 命中”替代内置 profile 校验。
- **Android 授权/首启门禁**：现有法律文档哈希绑定与逐设备授权是产品安全边界；外部项目没有可直接替代它的实现。

### 3.2 暂缓或明确不做

- **在设备上从 boot.img/OTA 自动推导/导入 profile**（LSPrivilege、TimerRoot-Next 有此能力）：需要 Rust 提取器、内核符号/结构算法、HOCON 合并和大量校验；错误偏移会破坏内核。对本 app 的 Java/AAPT 小工程不划算，先提供上游链接和“导入已人工验证 profile”的流程即可。
- **完全离线自带 payload / 自动更新后端**（RMGU 等）：APK 体积、GPL 合规、payload 来源与更新安全成本高；当前 app 的定位不是替换管理器/漏洞分发器。
- **管理器热切换**（Shark-en）：要求干净 boot、通用 LKM 和多个管理器 UAPI，失败后果重；本 app 没有这个需求。
- **SamSung Odin/DMC 授权字节、解锁前 Root、重置 `/data/adb`**（RMGU）：设备特定且高风险，涉及物理恢复/持久化；不应进入通用功能。
- **自动下载并执行远程 APK/payload**：可保留“用户点击打开/下载”，但不要静默安装或运行；即使有 SHA-256/签名，也只是来源证明，不能替代用户授权。自动安装管理器/升级也要用户手势。
- **把“点一次必成功”或“成功计数”当安全指标**：当前 `CommunityStats` 只是匿名自报计数（当前代码在引擎日志看起来成功或 app su 可用时加 1），不是独立验证；后续若要展示，应明确“用户自报”，不要把计数当可信成功率，亦不要把自报计数作为授权依据。

## 4. 下一步建议实现清单

按“先应用层、后 native 协议、最后自动化和提权通道”的顺序；每步都能单独测试，不需要先碰漏洞或设备。

### 阶段一：不改 native，先补状态与证据（建议优先）

1. **统一命令入口与状态模型**：把 `GhostRoot` 运行结果、`RootBridge`（直接 su/Shizuku shell）、`TempProbe`、管理器包扫描汇总成一个 `RootState`/`ReadyState` 结构；至少区分 `FULL`、`TEMP_SHELL`、`KSU_LOADED_NO_SU`、`NO_ROOT`、`UNKNOWN`、`NEED_MANAGER_GRANT`。未知状态不要显示成“无 Root”；管理器授权状态要指向“由用户打开管理器授权”。
2. **新增纯 JVM 的 `RunJournal`（先不依赖 Android 文件 API）**：字段含 schema 版本、runId、bootId、开始/结束时间、阶段、结果、exitCode/signal、transport、manager、profileRelease、engineSha、sourceCommit、logFile；采用 append-only 或原子写；启动时若发现上次状态为 RUNNING 则显示中断提示；启动新的运行前要求当前无 RUNNING。复用现有 `currentBootId`/启动历史；不要在日志里存 token、IMEI、账号等。
3. **失败解释与日志 UI**：在 `GhostRoot`/UI 增加阶段与可读原因映射；把 `GhostRoot` 当前 3 秒日志窗口扩展为可查看的本次 run 日志尾部、可复制/保存；记录退出码 137/126/127/255 等；明确显示“引擎退出 0 ≠ KSU 成功”。这一步不需要打开 status-record。
4. **运行前检查卡（Run plan）**：显示当前设备指纹、精确 `uname -r` 命中、profile 哈希、引擎哈希、管理器/ksud 路径、`direct`/`Shizuku`、超时、是否会尝试禁模块；给出“支持/候选/不支持”的证据说明。把 app-side 的总超时和无输出阈值显示出来，但先使用现有常量，不新增魔数。
5. **方案源固定**：将 `SchemeIndex` 的抓取目标从可变 `main` 改为固定 commit（或至少缓存并展示 commit/sha 与“不可变快照”标签）；在元数据中记录来源 URL、commit、解析时间、SHA-256。可不改 scheme UI 的字段，但刷新按钮必须能解释“刷新到哪个 commit”。由于 Markdown 解析可能失败，保留 last-known-good 和本地 seed（现有逻辑可复用）。
6. **单 boot/单次运行账本与互锁**：在 `RunJournal` 之外增加“本 boot 已评估/已失败”的标记；对同一 boot 的再次点击给出明确二次确认与“建议冷重启”提示。不要自动重试；不要在没有用户确认时更改运行策略。
7. **管理器清单与授权引导**：基于已知包名增加 `libapd.so` 与 Nova 随机 ksud 的检测（至少先列出“已安装但不兼容/未找到 ksud”）；提供“打开 Root 管理器”按钮；若管理器未授权，显示 `su -c id` 的实测结果，不要只看 exit code。**不自动安装管理器**，除非用户明确点击并确认。注意 `QUERY_ALL_PACKAGES`/targetSdk 29+ 的可见性限制，优先静态包名与 `<queries>`。
8. **测试**：在现有 `test/root` 主机测试中增加 `RunJournal` 状态转换、中断检测、boot id 复用、失败文案映射、profile 指纹匹配/拒绝的纯 JVM 用例；不要用真机 exploit 做无人值守测试。增加 `build.sh` 检查（现有构建/签名验证必须保持通过）。

### 阶段二：需要协议/UI 评估后再做

9. **步骤级状态与超时**：如果决定升级 native 协议，按 `reports/ghostlock-direct.md` 的 602 协议说明，先实现/测试 `--ghostlock-app-call --enable-status-record` 的 4 字节长度前缀 stdin、`GLK_STATUS` 事件和 ACK，再由 UI 展示 W1/W2/W3。**在此之前不要打开 status-record 或改 stdin 协议**；否则旧 602 会拒绝/出错。607 的协议名与 flag 已变化，不能与旧二进制混用。
10. **Safe mode**：只有在确认 602 支持 `meta.safe_mode`（或升级到验证过的引擎版本）后才提供；需要验证关闭/恢复、profile 修改哈希、`force_attack` 等语义。不要把“touch /data/adb/modules/*/disable”在无 Root 时写成可用。
11. **受控 Shizuku 提权执行**：单独立项、威胁建模、AIDL 权限与签名校验；只允许固定引擎/profile/参数，不接受任意脚本；重新评估 `ShellService` 当前能力。不要为了“支持更多机型”直接扩大 Shizuku 权限面。
12. **BootReceiver/自动恢复**：最后做，默认关、每 boot 单次、上次失败互锁、先做手动流程和完整测试；受限的锁屏/解锁前行为不要做。没有电池优化/通知/权限说明就不做。

### 阶段三：分发与合规

13. 任何引入的第三方代码/asset 都要有 LICENSE/NOTICE；不要复制 RootMyVivo（无 LICENSE）、DirtyFrag（GPL-2.0）、Shark-en（GPL-3.0）的代码片段；只借鉴设计后独立实现。不要打包 `ksud`/`libksud`、管理器 APK 或 GPL 内核模块；如未来必须打包，先做许可证和对应源码合规。
14. 若要自动下载管理器/更新，必须：固定仓库与 tag/commit、校验 SHA-256 与 APK 签名/包名、用户确认安装、失败不改现状；不要下载后静默执行。方案索引仍只作为信息展示，不能因为来源在 GitHub 就当作已授权。
15. 对外表述统一：本 app“辅助寻找/匹配/管理”，不承诺成功率，不承诺不砖；所有实际提权操作单独确认；风险提示保留。不要将自报的社区计数显示为“成功率”。

## 5. 不能保证的边界（必须写进产品/文档）

- **无法防所有砖**：核内存破坏、竞态时序、错误 profile/偏移、厂商加固差异、页大小/ABI 不匹配、模块冲突、SELinux permissive 期间的写入，以及后续未 Root 写入的持久化文件，都可能造成重启、bootloop、数据损坏或需要刷机。冷重启通常清除临时 Root 和内核模块，但**不能撤销已写入 /data 的文件、模块目录、属性或其他持久化修改**；项目也明确没有完整备份/回滚。任何“使用前先备份”都不能替代救砖能力。
- **无法绕过 Root 管理器授权**：KernelSU/APatch 等管理器的允许列表由内核/用户态策略执行；`su` 是否可用、是否给本 app 授权，必须由用户在管理器里确认。`--allow-shell` 只能让 uid 2000 的 shell 通道（如 Shizuku）使用 su，不等于本 app 的 uid 可用。没有公开的稳定“自动给 App 加白名单”路径（KernelSU 的 manager 授权/特殊 debug CLI 不属于量产可依赖路径）。因此本 app 的“仅 shell su”“临时 Root 无法读取模块”状态是真实边界，应以清晰提示替代承诺。
- **无法保证成功/成功率**：这些工具都依赖精确的机型/固件/内核匹配和竞态；`3/3` 只说明某个设备 profile 的干净启动验证，不是所有设备概率；Root MyVivo 的待验证列表、LSPrivilege 的“生成 profile 不等于支持”都说明这一点。本 app 现有 `CommunityStats` 只是自报匿名计数，不能证明成功。
- **无法保证模块生效方式**：KernelSU 的 hot install 有严格范围；Zygisk/Vector/Xposed 往往仍需 Zygote/system_server 重启；late-load 缺少 initrc/preinit，且本 app 已有白名单热启动也需实测与回读。不要承诺“任意模块、全部设备、零重启”。
- **新漏洞/新补丁**：这些工具依赖的多个 CVE 已有公开修复（工作区前序报告提到 Android 2026-11 公告，建议实现前自行复核官方公告），新补丁设备可能需要新漏洞/新 profile；不要把当前工具的机型表当未来可用性。
- **供应链**：Shark-en 上游源码已移除，fork 只有部分来源可审计；RootMyVivo 的目录/自动更新管理器有信任成本；payload/ksud 多为远程/GPL 组件。SHA-256 和 APK 签名只能证明“与发布者声明一致”，不能证明发布者没有恶意或代码没有后门。只对自有/获授权设备使用。

## 附录 A：其他值得一看的项目（广度补充）

| 项目 | 路线/状态（页面日期） | 可搬/值得注意 | 许可证 |
|---|---|---|---|
| [Root My Device (WitAqua)](https://github.com/WitAqua-tools/Root-My-Device) / [Payloads](https://github.com/WitAqua-tools/Root-My-Device-Payloads) | Xiaomi/OPPO/Meta Quest 等；v0.0.8（2026-09-26）；GhostLock 系 | 按完整内核 release + 构建显示 ID + SDK + ABI + 页大小精确匹配；高级模式手动选 profile 且分别给机型/内核警告；Debug 模式只读本地目录、明确“无下载检查”，运行/历史标记 `local:`；payload feed 是每次 push 生成的不可变 release，app 只读 `targets-v2.json`，不提交二进制；设计上 profile 需在该设备完成 app 路线后才进入 feed，Debug/local 是给尚未收录 target 的验证路径（payload README 同时标出个别条目“核心已外部设备验证、本仓库构建未完成运行”的状态） | Apache-2.0（app 与 payload 代码；其内核/管理器组件另有许可） |
| [Root My Galaxy Ultra](https://github.com/xorpix/Root-My-Galaxy-Ultra) | Galaxy S26 Ultra；v1.5.1（2026-12-17）；GhostLock+DirtyFrag+99491；5 个后端 | 完全离线内置 payload；五后端；SusFS 共享模块 + 自动 App 保护（含 NoMount）；root on boot、root before first unlock（高风险）；`Disable KSU modules`、`Reset all root state`（破坏性）、图像分区保护、恢复管理、Odin 可达性、每周 CI 重建后端；文档明确“识别 ≠ 硬件验证” | Apache-2.0 |
| [Root My Galaxy Extended](https://github.com/igorcv88/Root-My-Galaxy-Extended) | Galaxy S25 系列；GhostLock + 98260；v0.3.104 | Root My Galaxy 生态扩展；机型覆盖大于主分支 | Apache-2.0 |
| [GhostSam](https://github.com/snothin/GhostSam) | Galaxy S22/S26/Z Fold8；GhostLock 链 + DirtyFrag KMI 链；ADB | 多链分离共享层；按 series/baseline/build 匹配，未知组合 fail-closed；DirtyFrag 按 KMI 模块；GhostLock 链会重启设备后再完成 KSU late-load | Apache-2.0 |
| [TimerRoot 后继 Chillet's Laboratory](https://github.com/MVN123123123123123/chillets-laboratory) | Pixel/Samsung/部分小米等；beta；CVE-2026-98260 等 | HOCON 配置按 `uname -r` + 用户态页大小匹配；Shizuku 作为 shell；开启 root 时保留 uid0 shell；支持 3 个 KSU flavour；自动更新检查但不自动安装；QEMU/设备验证门槛和 profile 文档很细 | app MIT；原生 exploit/Shizuku 另有许可证 |
| [TimerRoot-Next](https://github.com/laobinggunzhao-lab/TimerRoot-Next) | TimerRoot 的 fork；CVE-2026-98260；有完整源码 | 配置驱动、运行时不重建 APK；从 boot.img 在设备端推导 profile；手动选管理器；用实际 `su` 执行验证，而非 `/system/bin/su` 存在性；真实 ADB 客户端可无 Shizuku 运行（SPAKE2+TLS、mDNS） | MIT |
| [UniRoot](https://github.com/kuuky29/UniRoot) | Samsung；v5.0.0；DirtyFrag + 旧 GhostLock profiles + 自动 Root | 旧/新漏洞并存；app 内下载官方 ksud 并在设备上 patch（KDP+DEFEX）；boot 后最多 6 次自动尝试；`su -c id` 实时 Root banner；profile bands/editor；功能强但风险面大 | **无 LICENSE** |
| [Time-My-Galaxy](https://github.com/MocLG/Time-My-Galaxy) | Samsung；CVE-2026-98260 + DirtyFrag fallback；按 PDA 字符串（`ro.build.version.incremental`） | 按构建下载 **签名** bundle，校验签名/文件哈希并留存离线；一次 boot 一次 plant，失败后需真冷重启；只存最近 30 次历史；root checks 不阻塞运行；manager repair；诊断导出；首次 Shizuku、后续可走自身 adb shell | GPL-2.0 |
| [RootMyS24](https://github.com/NanoTurtle1145/root-my-s24) | Selected Galaxy S24/S24 Ultra/Z Flip6/Z Fold6 CN；GhostLock + 98260 | 明确管理器版本必须与驱动匹配；98260 的 per-target 判定以完整内核构建号；Shizuku/ADB 引导；已实测/待验证列表 | GPL-3.0 |
| [DFRoot](https://github.com/diabl0w/DFRoot) | DirtyFrag 上游；Samsung 等 | DirtyFrag 的参考实现；管理器中立；被多个项目复用/同步 | GPL-2.0 |
| [LSPromise](https://github.com/LSPosed/LSPromise) | CVE-2026-49881 + DirtyFrag；Pixel 10 初始 Android 17；无 Shizuku | 无内存破坏/竞态的“100% 成功”声明（对特定漏洞环境）；但不是通用方案，Pixel 6a/`6.1.xxx-android14` 不适用；可作为未来后端参考，不要作为当前 app 的通用保证 | **无 LICENSE** |
| [Shark-Moto](https://github.com/CYB3R0ID694/Shark-Moto) | Shark fork；OnePlus/OPPO/Realme/iQOO/Motorola；CVE-2026-98260 | 把 Shark 的设备链扩展到 Motorola；注意是第三方 fork，方法/来源需自行核对 | NOASSERTION（未确认） |

### 附录 B：本轮没有找到/未采用的“热安装”能力

- 这些 app 都没有实现 KernelSU 3.3.2+ 的 `MODULE_HOT_INSTALL_REQUEST` 分类/安装编排；它们多用 soft reboot、Zygote/framework 重启或重新执行加载来激活模块。工作区既有 `hot-modules-research.md` 已给出官方 hot install、late-load 阶段和 zygisksu/Vector 热启动的技术边界；本报告不重复。
- 本轮没有把每个 fork 的 APK 都反编译/审核；只读官方仓库与 release 声明，未做动态测试。任何实现前仍需按目标设备/版本做真机验证，并以最新上游为准。

### 附录 C：证据入口（便于复核）

- LSPrivilege：[README_ZH](https://github.com/LSPosed/LSPrivilege/blob/main/README_ZH.md)、[supported devices](https://github.com/LSPosed/LSPrivilege/blob/main/docs/kernel_profiles/SUPPORTED_DEVICES.md)、[defaults](https://github.com/LSPosed/LSPrivilege/blob/main/docs/kernel_profiles/defaults.md)、[ManagerScanner](https://github.com/LSPosed/LSPrivilege/blob/main/app/src/main/kotlin/org/lsposed/lsprivilege/data/ManagerScanner.kt)、[Releases](https://github.com/LSPosed/LSPrivilege/releases)。
- DirtyFrag：[README](https://github.com/mitschud/DirtyFrag)、[v1.19](https://github.com/mitschud/DirtyFrag/releases/tag/v1.19)、[DFRoot](https://github.com/diabl0w/DFRoot)。
- Shark-en：[README](https://github.com/kpgc10kai/Shark-en)、[v2.6.1](https://github.com/kpgc10kai/Shark-en/releases/tag/v2.6.1)、[upstream releases](https://github.com/Yunnijian/Shark-Releases)。
- RootMyVivo：[README](https://github.com/zenyxx-xd/RootMyVivo)、[1.5.6](https://github.com/zenyxx-xd/RootMyVivo/releases/tag/1.5.6)、[1.5.0](https://github.com/zenyxx-xd/RootMyVivo/releases/tag/1.5.0)、[payloads](https://github.com/zenyxx-xd/RootMyVivo-Payloads)。
- KsuLateLoad：[README](https://github.com/NanoTurtle1145/KsuLateLoad)、[v1.2](https://github.com/NanoTurtle1145/KsuLateLoad/releases/tag/v1.2)、[CORRECTIONS](https://github.com/NanoTurtle1145/KsuLateLoad/blob/main/CORRECTIONS.md)。
- Root My Galaxy Next：[README](https://github.com/rushiranpise/Root-My-Galaxy-Next)、[Releases](https://github.com/rushiranpise/Root-My-Galaxy-Next/releases)、[Payloads](https://github.com/rushiranpise/Root-My-Galaxy-Payloads)。
- Root My Device：[README](https://github.com/WitAqua-tools/Root-My-Device)、[Payloads](https://github.com/WitAqua-tools/Root-My-Device-Payloads)。
- 其他“hot install/late-load”技术边界见本工作区 `reports/hot-modules-research.md`、`reports/ghostlock-direct.md`（只读参考；本报告不改动它们）。

2026-12 锁定 Bootloader 临时 Root 已变成“精确 profile + 管理器 + 一键 app”的工程，一键只对逐个验证过的内核成立。  
最值得借的是 Root My Galaxy Next 的三态就绪、运行账本、失败三选一，以及 LSPrivilege 的 profile 校验与步骤状态、RootMyVivo 的管理器扫描与授权回读。  
本 app 已有 82 个 GhostLock profile、模块安全审计和白名单热启动，优先补运行历史、完整身份门禁、管理器授权提示与方案源固定。  
DirtyFrag/Shark 等 GPL 代码不能直接搬，RootMyVivo 无许可证；所有项目都无法防所有砖，也无法绕过管理器的 su 授权。  
先做纯应用层门禁/日志/状态机并实测，再考虑 Shizuku 提权执行或开机自动化，不承诺一键必成功或模块全免重启。
