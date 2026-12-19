# 模块与临时 root 安全审计（设计报告）

2026-12-18；范围：Android app `com.dsh.perf.root` 的模块 / 临时 root 数据层与触发方案。本次只读调查，没有安装、删除、启用或停用手机模块，没有运行漏洞引擎，没有重启 zygote，没有操作界面；没有修改 `MainActivity`、`RootBridge`、`HotStartModules`、`GhostRoot`、`README`、协议和 `build.sh`。代码只新增 `src/com/dsh/perf/root/ModuleSafety.java`、`test/module/ModuleSafetyTest.java`、`test/module/run.sh`。

**核心结论：** 兼容性检测作为常驻能力，不设安装/运行闸门；危险脚本、ZIP 结构和运行期证据只在「刷入/接入临时 root、刷入/更新模块、运行/拉起模块」三个时点检测。任何扫描都无法保证 100% 防格机或病毒：它只能降低已知形态的风险，并对高风险项要求用户明确确认。KernelSU late-load 下，安全模式检测、启动日志抓取、preinit 和 initrc 都不可用，因此「自动回滚」不能作为安全承诺。

---

## 1. 触发范围（本次调整后的硬约束）

| 时点 | 静态检测（脚本/ZIP/结构） | 动态检测（启动/进程/日志） | 兼容性检测 |
|---|---|---|---|
| 刷入或接入临时 root | 允许，属于触发点；按需对当前模块快照做一次 | 允许：记录 root 通道、late-load 模式、boot_count/uptime、进程与日志基线；zygote 重启后回读 | 每次读取/刷新模块列表都执行，root 取得后立即重算 |
| 刷入或更新模块 | 安装前 `auditZip`，安装器执行前只有这一次机会 | 热安装/hot-run 后检查进程与日志；需要重启才生效的模块不能当场判定「运行正常」 | 安装前含候选 ZIP；每次模块集合变化后执行 |
| 运行或拉起模块 | 运行前 `staticAudit`，仅针对要运行的模块（或触发时确认的全部模块） | 运行后宽限期内检查预期进程、日志；黑屏/卡死由用户或外部 ADB 确认；失败不自动重试拉起 | 运行前及每次刷新都执行 |
| 日常打开或刷新列表 | **不触发**；只显示上次触发时保存的结果和其时间戳 | **不触发** | **始终执行**（可由本地快照计算，标出数据时间和是否陈旧） |

实现上：

- `ModuleSafety.compatibility(...)` 是唯一常驻入口，不读脚本正文、不要求 root、不联网、不启子进程。
- `ModuleSafety.staticAudit(...)`、`runtimeAudit(...)`、`audit(...)`、`auditZip(...)` 都要求传入 `Trigger`；取值为 `TEMP_ROOT` / `MODULE_INSTALL` / `MODULE_RUN`，传空直接拒绝。它们不提供「无触发」的重载。
- 常驻兼容性的数据刷新也是事件驱动的：进入模块页、刷新模块列表、root 重新可用、zygote 重启后返回时，用 `includeScripts=false` 的只读采集即可。不做后台轮询，避免持续 su 提示与耗电；没有 root 时使用上一次成功的快照并标注「陈旧」。这属于工程约束，不是把兼容性检测关掉。
- 刷入临时 root 与模块的按钮/流程由主代理实现；本类不执行这些动作。`Finding.requiresConfirmation` 在 HIGH/CRITICAL 时为 true，UI 必须在任何「停用/移除/运行/安装」前二次确认；本类不自动删除、禁用、安装或重启。

---

## 2. 社区已有做法与本机依据

### 2.1 社区工具

- [Luoyun Sonar / 洛云声波扫描仪](https://github.com/IPF-Sinon/Luoyun-Sonar)：面向免解锁 KernelSU 环境的只读脚本扫描器，检查 `flash_image`、`dd`、`mke2fs`、`wipe`、`sgdisk`、`mount -o remount,rw`、`setenforce 0`、`insmod`、`/dev/block/by-name`、`base64`/`eval`/`curl`、加密/二进制载荷等。它的规则范式和本报告的静态规则高度一致，也明确承认「只观察、不评判」；它没有做多模块叠加冲突或运行期回读。
- [Magisk Module Conflict Detector](https://github.com/lolokeksu/magisk-module-conflict-detector)：只读诊断模块。做法包括：文件/属性/运行脚本/`.replace`/`overlay.d`/`sepolicy.rule` 冲突，按 SHA-256 比较文件内容，判断实际生效文件，稳定 finding ID，baseline 对比，导出时脱敏，内置已知冲突对。这证明「只读、不自动禁用、内容哈希比较、baseline」是社区可行路线；它的运行依赖已刷入的模块，不适合本产品在刷入前做闸门。
- [zamrm](https://github.com/zelect0r/zamrm)：模块仓库管理器，安装前检查模块的 min/max API、ABI、冲突和 props。它是「仓库侧声明 + 预检」模式，比本地扫描更早一步，但声明不是强制保证。
- [DuckDetector](https://github.com/eltavine/duck-detector-refactoring) / 其他 root 完整性检测工具：检测 root、注入、挂载、动态 Hook 等环境证据，适合做动态观测的参考，但不是「模块是否恶意」的答案。
- [LSPosed / Vector 使用指南](https://github.com/awesome-android-root/awesome-android-root/blob/17f0e83b202dacfd4b955b93f371f81ce00d3161/docs/rooting-guides/lsposed-guide.md) 明确提醒不要同时安装 LSPosed 和 Vector；本机 Vector 安装也会处理 `zygisk_lsposed`。[KernelSU metadata 文档](https://developers.kernelsu.org/docs/zh-CN/module-yaml) 还说明 `metamodule` 和 `oneshot` 的权威来源是 `module.prop`，`module.yaml` 只是展示用元数据。

这些工具的共同点是：规则是启发式、结果需要人工研判、没有签名/完整性保证、无法覆盖动态下载或运行期生成的代码。

### 2.2 官方格式和运行时机

- [KernelSU 模块开发指南](https://kernelsu.org/zh_CN/guide/module.html)：`/data/adb/modules/<id>`、`module.prop` 字段与 `id` 正则、`disable`/`remove`/`skip_mount` 标记、`system/`/`system.prop`/`sepolicy.rule`/`initrc`/`preinit`、各阶段脚本、以及 `late-load` 差异。该文档明确：late-load 下没有 initrc 注入、没有 preinit、安全模式检测禁用、启动日志抓取跳过、post-fs-data 由 late-load.sh 替代。
- [Magisk 模块指南](https://topjohnwu.github.io/Magisk/guides.html)：模块标识、`module.prop` 格式、`.replace`、`overlay.d` 等语义。
- [KernelSU 元模块文档](https://github.com/kernelsu-next/kernelsu-next/blob/aefab5770c92c0db4b49c6127227d88bd81d5327/website/docs/guide/metamodule.md)：一次只能启用一个 metamodule；New KernelSU 需要 metamodule 才能挂载 system 覆盖。
- 本机 `ksud 3.3.1 (uapi: 5)`：官方 hot install 是 3.3.2 之后才有的机制，本机无法依赖官方 hot install；现有产品对 zygsisksu/zygisk_vector 使用的是自定义热启动。所谓「不需重启即可让任意模块生效」不应作为默认假设。

### 2.3 本机只读基线（2026-12-18）

条件：Android 16（API 36），内核 6.1.138；adb shell（uid 2000）`ls /data/adb/modules` 被拒绝；通过已授权的 `su`（`uid=0`，`u:r:ksu:s0`）只读读取成功。`ksud --version` 输出 3.3.1。当前是 KernelSU late-load 临时 root（题设及已有调研）。adb shell 的 `su` 可用；**app UID 下的 su 未实测，不能把 shell su 可用等同于应用可读模块**。

当前 `/data/adb/modules`：

| 目录 | module.prop | 关键内容 | 本次只读判断 |
|---|---|---|---|
| `FreePPS` | **0 字节** | `bin/FreePPS`、`free`、空 `module.prop` | 无法按标准模块识别，ID/versionCode 缺失；不一定是恶意，可能是未完成/定制的安装 |
| `KernelSU-Tuner` | id=KernelSU-Tuner，v3.6.0/30060，解压包带 `module.yaml`（androidMinApi 29，arm64-v8a/x86_64） | `service.sh`、`post-fs-data.sh`、`initrc/`、`sepolicy.rule`、`bin/` 脚本、`webroot/` | 存在 initrc 与 post-fs-data；late-load 下两者分别不可用/不执行；静态扫描命中其可选的 `setenforce 0` 分支 |
| `zygisk_vector` | id=zygisk_vector，Vector v2.2/3080 | `service.sh` 用 `unshare` 起 `vectord`；含 `daemon.apk`、`manager.apk`、`framework/vector.dex`、`zygisk/` 多 ABI | 是 Xposed 兼容框架（LSPosed 系兼容），依赖 Zygisk 提供者；按模块 ID/框架特征识别，不把运行时 `lspd` 目录当第二个框架 |
| `zygisksu` | id=zygisksu，1.5.3/880；描述带 KriZygisk 字样 | `late-load.sh`、`post-fs-data.sh`、`service.sh`、`bin/zygiskd64`、`bin/zygisk-ptrace64`、`lib64/libzygisk.so`、`sepolicy.rule` | 当前唯一的 Zygisk 提供者；`post-fs-data.sh` 在 late-load 不执行；名字中的 KriZygisk 不是另一个已安装模块 |

当前正在运行（只读 `ps`/`pidof`）：`zygisk-ptrace64`、`zygiskd64`（workdir `/data/system_de/nyazygisk`）、`vectord`，以及 `zygote64`/`system_server`。这些只说明进程存在，不等于模块功能/稳定性已通过验证。

`/data/adb/modules_update` 在检查时为空。`/data/adb/ksu/module_configs` 有 KernelSU-Tuner 的持久配置；`/data/adb/lspd` 是运行时目录，不是独立安装的 LSPosed 模块。`/data/adb/service.d` 还存在全局启动脚本（如 99-perfd.sh、92-wallpaper-fix.sh），它们不是模块目录内容，模块扫描器不会自动覆盖；若要审计应该作为单独的脚本来源纳入触发检查。

`/data/local/tmp` 中可读的 ZIP（只读 `unzip -l`/`module.prop` 查看，未安装）：

| ZIP | module.prop 关键信息 | 结论 |
|---|---|---|
| `KernelSU-Tuner.zip`、`kt.zip` | id=KernelSU-Tuner；两者 SHA-256 均为 `c620e975…5a4e` | 内容相同的两份；静态扫描命中 `setenforce 0`、initrc；SHA 证明应核对内容而不是文件名 |
| `KriZygisk.zip` | id=zygisksu，v3.1/550 | 与已装 Zygisk Next 同 ID；两份同时作为集合会得到 `DUPLICATE_MODULE_ID` 和 `MULTIPLE_ZYGISK_PROVIDERS` |
| `ZygiskNext.zip` | id=zygisksu，1.5.3/880 | 同上；不能仅靠 ZIP 文件名判断提供者 |
| `LSPosed.zip` | **id=zygisk_vector**，Vector v2.2/3080 | 文件名和实际 module.prop 不一致；按 module.prop 识别为 Vector，不是 LSPosed |
| `fas-rs.zip` | id=fas_rs，v4.9.1 | 本次静态扫描无命中，但不代表安全/兼容 |

只读运行我们自己的 `auditZip` 后：KernelSU-Tuner.zip/kt.zip 的 HIGH 发现集中在 `bin/tuner.sh:638/640` 的 `setenforce 0` 与 initrc 存在；KriZygisk/ZygiskNext 单包没有结构性问题；ZygiskNext 的旧清理逻辑被降为 LOW 的人工确认项。这个例子也说明静态扫描会命中「防格机工具自身包含的危险命令签名表」，本实现做了 case 分支/grep 签名的降噪，但不可能完全消除误报。

---

## 3. 静态检测规则

本类只做文本静态分析、文件清单/哈希和 ZIP 结构校验；不执行模块脚本、不解压落盘、不反编译 ELF/APK/DEX。文件名、脚本文本、`module.prop`、`module.yaml`、`system.prop`、`initrc/*.rc`、`preinit.conf` 等来自调用方提供的快照。检测覆盖主要执行入口（安装/卸载/开机/action/自定义脚本），但 WebUI JS、二进制载荷、运行期下载/生成的脚本不能确认。

### 3.1 shell 危险行为

| 类别 | 规则示例 | 代码/严重度 |
|---|---|---|
| 分区/镜像覆写 | `dd of=/dev/block/...`、`mkfs*`、`mke2fs`、`flash_image`、`wipefs`、`sgdisk`、`fdisk`、`parted`、`wipe/erase/format /dev/...` | `SHELL_BLOCK_WRITE` / `SHELL_PARTITION_TOOL` CRITICAL；`SHELL_BLOCK_ACCESS` HIGH |
| 直接写系统/启动/安全路径 | 重定向或 `cp/mv/install/rsync/tee` 到 `/system`、`/vendor`、`/boot`、`/metadata`、`/persist`、`/dev/block`、`/proc/sysrq-trigger`、`/sys/fs/selinux`；写 `/proc/sys/*`、`/sys/*` 为 HIGH | `SHELL_PROTECTED_WRITE` CRITICAL/HIGH |
| 解除只读 | `mount ... remount ... rw` | `SHELL_REMOUNT_RW` HIGH |
| 关安全策略 | `setenforce 0` / `permissive` | `SHELL_SELINUX_DISABLE` HIGH |
| 递归删除 | `rm -rf /`、`/system`、`/vendor`、`/data` 等关键根；`/data/adb/modules` 整体；`rm -rf` 删 `/data/adb/<特定残留>` 为 LOW 人工确认 | `SHELL_RM_RF` CRITICAL/HIGH；`SHELL_RM_ADB` LOW |
| 重启/zygote | `reboot`/`poweroff`/`shutdown`；`setprop ctl.restart zygote`、`start/stop zygote`、`kill* zygote` | `SHELL_REBOOT`、`SHELL_ZYGOTE_RESTART` HIGH |
| 内核模块 | `insmod`/`rmmod`/`modprobe`；模块内 `.ko` 文件；preinit（标准开机时在 SELinux 前执行） | `SHELL_KERNEL_MODULE`、`KERNEL_MODULE_FILE`、`PREINIT_PRESENT` HIGH |
| 网络下载与执行 | `curl`/`wget` 出现（明文 HTTP 更高）；`curl URL | sh`、`sh -c "$(curl …)"`、`eval $(wget …)` | `SHELL_NETWORK_DOWNLOAD` MEDIUM/HIGH；`SHELL_NETWORK_EXEC` CRITICAL |
| 编码/混淆 | `base64 -d`；管道给 shell/eval；`xxd -r`/`openssl enc -d`/`zcat` 后执行；字面量 base64 做一层解码（含 gzip）后检查危险词 | `SHELL_BASE64_DECODE` MEDIUM、`SHELL_DECODE_EXEC` HIGH、`SHELL_ENCODED_PAYLOAD` HIGH、`SHELL_EVAL` MEDIUM |
| 敏感路径 | `/data/misc/keystore`、`/data/misc/user`、`/data/system/users`、`/data/system/packages.xml`、`/efs`、`/persist`、`/vendor/firmware`、`/dev/block/by-name`、`/proc/sysrq-trigger`、`/sys/fs/selinux`；与网络工具同一行升级为 CRITICAL | `SHELL_SENSITIVE_PATH` HIGH/CRITICAL |
| 权限 | `chmod 777/666`（world-writable）、setuid/setgid、对系统的 `chmod` 比模块内文件更严重；`chmod -R go-rwx` 不误报 | `SHELL_PERMISSION_LOOSE`、`SHELL_SETUID_MODE` |
| 安全属性 | `setprop/resetprop` 或 `system.prop` 改 `ro.debuggable`/`ro.secure`/`ro.adb.secure`/verified-boot 属性等为风险值；system.prop 覆盖 | `SHELL_SENSITIVE_PROP`、`SYSTEM_PROP_SENSITIVE` MEDIUM |
| 其它 | fork bomb、未预期的 fastboot、`.replace` 之外的 broad destructive 操作 | 对应 `SHELL_FORK_BOMB`/`SHELL_FASTBOOT` 等 |
| 引导结构 | initrc 存在（late-load 不可用）、preinit 存在、安装脚本是二进制无法审计 | `INITRC_PRESENT` MEDIUM、`PREINIT_PRESENT` HIGH、`OPAQUE_INSTALLER` MEDIUM |

扫描实现细节：

- 去注释、处理反斜杠续行和成对行尾（`|`、`&&`、`||`）；对 `case` 分支 pattern 和 grep 模式串做降噪，避免把「检测规则表」当成正在执行的命令。
- 逐行给出文件路径、行号、证据片段；证据长度截断到 240 字符；同路径/行/规则的重复项合并。
- 对字面量 base64 做一层解码（gzip 也尝试），检查解码后是否含 `/dev/block`、`mkfs`、`rm -rf /`、`setenforce 0`、`insmod`、`reboot`、`curl` 等；不递归拆多层加密。二进制解码结果只提示「无法静态确认」。
- 大小限制：单文本 256 KiB，全部文本 8 MiB（内存快照）；root shell 采集为单文件 96 KiB、总脚本 192 KiB，避免冲掉现有 root 输出上限。
- 仍然会漏：变量拼接/间接调用（`$CMD`）、eval 动态内容、加密/压缩包里的脚本、二进制逻辑、未命中的语法、运行期生成；也会误报：脚本里自带的危险命令签名、提示文案、测试样本。扫描结果应作为人工复核清单，不是恶意判定。

### 3.2 module.prop 与 ZIP 校验

- `module.prop`：要求文件存在，检查 id 正则（实现在兼容性侧）、id 与目录名一致、versionCode 可解析、必需字段（name/version/author/description）、重复 key、UTF-8 BOM、CRLF、控制字符、异常大小、malformed 行、`updateJson` 明文 HTTP / 非 URL、`actionIcon`/`webuiIcon` 的绝对路径或 `..`。`oneshot`/`metamodule` 的权威值在 `module.prop`（`1`/`true`），`module.yaml` 只当展示/声明参考。
- ZIP 结构：路径穿越（绝对路径、盘符、`..`、反斜杠）、控制字符、重名条目、加密条目、符号链接、setuid/setgid **普通文件**（目录的 setgid 位常见于打包器，不当恶意）、文件数/解压大小/单文件过大、无 module.prop 或安装器是二进制的结构提示。
- ZIP 的符号链接/setuid/加密/重名通过中央目录尽力检查；ZIP64 暂不完整支持，声明限制。符号链接是否被实际创建取决于解压实现，仍按 HIGH 复核。
- 只读：`readZip` 只用 `ZipFile`/流读取；不会解压到磁盘；ZIP 绝不执行。大小上限：ZIP 文件 256 MiB、解压总量 512 MiB、条目 20000、单条目哈希 32 MiB、哈希预算 256 MiB。
- ZIP 审计的已知缺口：不检查 `.so`/APK 内部、不反编译、不检查 ABI 是否匹配（兼容性侧按 `module.yaml` 声明和文件目录推断 ABI）；不跟随安装脚本可能创建的链接/下载。

### 3.3 单独触发时才做

`staticAudit`、`auditZip`、`audit` 和 `runtimeAudit` 都要 `Trigger`；兼容性入口不调用它们。`Trigger` 是调用方的时机承诺，不改变规则。

---

## 4. 兼容性与冲突（常驻）

### 4.1 覆盖项

- **身份/版本**：缺失/非法 ID、ID 与目录名不一致、缺失/非法 versionCode、重复模块 ID。ZIP 的快照按 module.prop 的 ID 识别，不按文件名；升级同一个 ID 时预检会排除旧版，避免把正常升级报成冲突。
- **Zygisk / Xposed 提供者**：按模块 ID 或强特征文件（`bin/zygiskd64`/`zygisk-ptrace64` 等）识别 Zygisk 提供者；按 ID/`framework/vector.dex`/`framework/lspd.dex` 识别 Xposed 框架（LSPosed、Vector 等）。多个提供者、多个 Xposed → HIGH。含 `zygisk/` 或 Xposed 依赖但列表里没有提供者，在已知为 KernelSU 环境时 → MEDIUM（Magisk 内置 Zygisk 的情况不做这个误报）。
- **metamodule**：多个 metamodule → HIGH；KernelSU 环境中模块含 `system/` 覆盖、但当前模块集合里没有 metamodule → MEDIUM「不会挂载」。当前 4 个模块没有 `system/`，所以本机不触发。
- **文件叠加**：把 `system/`、`vendor/`、`product/`、`system_ext/`、`odm/`、`vendor_dlkm/`、`system_dlkm/`、`overlay.d/` 等路径映射到挂载目标；`system/vendor/x` 与 `vendor/x` 归一；按目标文件分组，用 SHA-256 比较：
  - 内容不同 → MEDIUM（framework/lib/bin/init/build.prop 等关键目标 HIGH）；
  - 内容相同 → LOW「冗余相同」；
  - 缺哈希 → 只报「潜在冲突，无法确认内容」；
  - 同模块内部多个路径映射到同一目标 → LOW。
- **`.replace`**：多个模块替换同一目录、替换目录与另一个模块的叠加文件相交 → MEDIUM。
- **system.prop**：同 key 不同 value 的跨模块冲突 → MEDIUM。
- **initrc**：多个模块定义同名 `service` → MEDIUM。
- **版本/依赖声明**：`module.yaml` 的 `compatibility.androidMinApi/androidMaxApi/architectures`（展示元数据，不构成保证）、从 `lib/<abi>`/`bin/<abi>`/`zygisk/<abi>.so` 推断原生 ABI 与设备 ABI 无交集、KernelSU 上的 Zygisk/Xposed 提供者依赖、metamodule 依赖。官方没有统一的 `requires/depends` 字段，本实现不发明硬依赖；发行者要在实际安装器脚本里检查 KSU/API（那属于触发式静态审计的范围，不冒充常驻依赖）。
- **late-load 兼容性**（属兼容性，不属恶意检测）：`preinit/` 被跳过、`initrc/` 不注入、`post-fs-data.sh` 不执行、`system/` 需 metamodule。

### 4.2 实现边界

- `compatibility` 的输入必须是「同一个生效集合」。`/data/adb/modules` 与 `/data/adb/modules_update` 的旧版/更新版不要拼在同一个列表里；更新预检用 `auditZip(zip, MODULE_INSTALL, installed, env)` 会自动排除同 ID 旧版。
- 不模拟真实挂载顺序、不解析所有 metamodule 行为、不处理 KSU `mknod` whiteout/opaque dir 的语义、不做 sepolicy 规则的真正 SELinux 编译冲突分析，也不分析 daemon/端口层面的运行时冲突。`.replace` 以外的 KSU 删除标记看不出来。这些会让「无兼容性发现」不等于「一定能开机」。
- 哈希只覆盖可读且不超过限制的叠加文件；超出上限或读取失败时会以「未知内容」处理，而不是静默当作不冲突。
- 兼容性检测是本类中唯一可以常驻的检测；它不读脚本，故不会触发「静态检测」的闸门。

---

## 5. 动态观测项与可靠性

本类只分析调用方采集到的证据（`RuntimeEvidence`），不自己跑 shell、不读日志、不截图。采集可以走现有 root / Shizuku shell 只读命令。

| 观测 | 数据 | 用途与局限 |
|---|---|---|
| 启动计数/运行时长 | `Settings.Global.BOOT_COUNT`、`/proc/uptime`、记录时间；持久化历史 | 最近 15 分钟内 boot_count 增加 ≥2 → `RAPID_REBOOT_SUSPECTED` HIGH。用户手动重启也会计数；应用没启动就观察不到 bootloop；只能关联，不能证明是模块导致 |
| 进程存活 | `pidof`/`ps` 的 zygisk-ptrace/zygiskd/vectord 或模块自己的 daemon | 运行模块触发后等待启动宽限期再采集；缺进程两次以上才考虑提示。只能证明进程在，不能证明功能正常 |
| 注入状态 | `/proc/<zygote>/maps` 含 zygisk、Zygisk/Vector 日志、`/data/adb/lspd` 日志 | 受 late-load 日志和权限限制；只读、需 root |
| 日志 | logcat 中的 `FATAL EXCEPTION`、`FATAL EXCEPTION IN SYSTEM PROCESS`、system_server/zygote crash、Watchdog、SIGSEGV/SIGABRT、avc denied、kernel panic | 本类按代码聚合计数；日志轮转、应用被杀、模块 attribution 都是风险。`LATE_LOAD_LIMITATIONS` 会提示 late-load 下启动日志抓取不可用 |
| 黑屏/卡死 | 外部 ADB 截图、shell UI 状态或用户确认 | 应用自身无法在无响应时可靠自证；late-load/zygote 重启时应用进程本身可能被杀，必须外部观察。不自动重启、不自动重试 |
| root 通道 | 应用侧 root 是否可用；是否只能 shell su；是否 late-load | `ROOT_UNAVAILABLE` 提示当前不能深查；不要把 Shizuku shell 当 root |

当前只读实测到的本机动态事实：`ksud 3.3.1`；存在 `zygisk-ptrace64`、`zygiskd64`、`vectord` 进程；`boot_count` 131、`/proc/uptime` 约 17274 秒（检查时点）。这些只作为基线，不是「模块健康证书」。

**防反复重启/反复死机**的做法：在 root/模块/运行触发点记录 boot_count+uptime，失败后不自动重新拉起或重启；阻止两个 Zygisk 提供者、两个 Xposed、多个 metamodule、重复 ID 和明显文件冲突；在用户确认后才进入下一次尝试。连续两次同类启动失败或短时间内多次 boot_count 增长时应停止自动动作，交由用户恢复。应用无法在每次开机自动运行，所以不能用它做唯一的 watchdog。

---

## 6. 冗余备案、回滚与恢复

### 6.1 每次触发前后的备案

建议记录（本类提供的快照字段是数据源，主代理可决定存储格式）：

- schema 版本、时间戳、触发类型（`COMPATIBILITY` / `TEMP_ROOT` / `MODULE_INSTALL` / `MODULE_RUN`）、本次是否「已知良好」；
- root 管理器和运行时模式、SDK、ABI、root 通道；
- 生效模块集合：folder、module.prop 的 id/name/version/versionCode、enabled、pendingUpdate、来源（modules / modules_update / zip）；
- 文件清单、ZIP SHA-256、module.prop/脚本的重要哈希、每个叠加文件的目标/SHA-256（本类快照已有文件哈希与 `zipSha256`；完整清单可由调用方补充）；
- `Finding` 的 code/severity/模块/path/证据、生成时间、是否触发态、是否已由用户确认；
- 上一份已知良好版本及其时间；没有经过用户确认的运行观察时不得把「刚安装」当已知良好。

存储至少两份：

1. App 私有目录：最近若干次（建议 3–5 次）完整结构化记录，支持恢复时显示「上次已知良好」。app 私有文件不会自动变成用户可读。
2. 用户明确导出的副本：例如 `/sdcard/Download/DSH-Go/module-audit/<时间>.json`，包含脱敏后的摘要、哈希、发现；导出需要用户动作和明确告知。不要把完整 logcat/密钥/无关文件放进去。
3. 重装/回滚所依赖的原始 ZIP（用户自己保留或经同意备份，记录 SHA-256）。不要自动下载 `updateJson` 指向的内容；远端更新源或文件可能变化。

### 6.2 回滚手段与不能承诺的部分

- 本类不写任何文件。当前项目已有 `RootBridge.setModuleEnabled` 通过创建/删除 `disable` 标记启停，必须保留用户二次确认并避免自动执行。`disable`/`remove` 通常下次开机才生效，不能停止已运行的进程；也不能保证模块已做的持久写入被撤销。
- late-load 下 KSU 安全模式检测禁用、启动日志不抓取；preinit 的防砖 watchdog 又只在标准 boot 的 preinit 路径生效。**故 KSU 自动安全模式/preinit 回滚不能依赖。**
- 冷重启会丢掉临时 root。若之后再次以 late-load 取得 root，启用的模块脚本会在 UI 可操作前再次执行；因此「重启后进恢复界面再禁用」在临时 root 场景不可靠。急救需要在重启前写好 disable/remove、准备能离线修改模块文件的通道（recovery/ADB/恢复环境）、或重刷/替换启动镜像；备份和外部文档只能辅助，不能保证恢复。
- 对恶意或带持久写入（system/boot/块设备）的模块，重启/去除 root 不一定消除影响。本报告主要覆盖「模块目录里的脚本和叠加层」，对物理分区写入只有危险命令提示和「不要执行高风险安装」的用户确认。
- 建议用户在任何高风险操作前自行确认：手头有可用的恢复通道（电脑/ADB/救砖工具/原厂镜像），知道怎样重新获得临时 root，保留原始模块 ZIP 与哈希；不要一次变更多个高风险组件。

### 6.3 防重复重启策略

1. 同类冲突（多 Zygisk/多 Xposed/多 metamodule/重复 ID/叠加冲突）先由常驻兼容性挡下来；
2. 安装前只允许用户确认后运行一次，失败不自动重试；zygote 重启/重启按钮必须由用户明确点击；
3. 每次触发前后记录 boot_count/uptime 和模块集合哈希，发现快速多次启动立即停止自动动作并提示手动恢复；
4. 动态检查失败时保留现场（日志、进程），不以「重启试试」作为自动化逻辑。

---

## 7. 无 root / Shizuku 可见范围

- 已实测：adb shell uid 2000（与 Shizuku ADB 同级的 shell 身份）`ls /data/adb/modules` 被拒绝；`/data/local/tmp` 下的 ZIP 可读；通过 shell 的 `su` 可以读模块（本次只读验证）。
- Shizuku 本身不会把 shell 变 root。app UID 的 su 是否被 KernelSU 授权需要单独实测；题设说 shell su 可用、app UID su 未必可用。因此引入 `buildShellDumpCommand`/`readShellDump`，让主代理通过现有 `RootBridge.runRoot` 通道拿 stdout，不让本类强依赖某个 root 通道。
- 没有 root 时：可以显示上次缓存的兼容性结果，但必须标「陈旧、未读取当前模块」；不能做实时静态/动态检测，不能声称当前安全。服务/模块页面在无 root 时仍可显示空状态和原因，而不是默默当作 0 个模块。
- `/data/local/tmp` ZIP 若调用方能以 `File` 打开，可做 `auditZip`（仍只在安装/更新触发点）。app 对 `/data/local/tmp` 的 SELinux 访问未实测；不能假定应用可读。
- `/data/adb/service.d`、`post-fs-data.d` 等全局脚本不属于 `/data/adb/modules`，当前采集不包含；如需覆盖，应作为额外的只读脚本来源单独采集和触发审计，不能伪装成模块文件。

---

## 8. API 与接入

新增纯 Java 类：`com.dsh.perf.root.ModuleSafety`（无 Android imports，`java.*` 兼容 minSdk 24；已用 API 23 android.jar 编译检查）。

### 8.1 上层 API

```java
public enum Trigger { TEMP_ROOT, MODULE_INSTALL, MODULE_RUN }

// 常驻，不依赖触发：不读脚本、不采集动态证据
List<Finding> compatibility(List<ModuleSnapshot> modules, Environment env);

// 仅触发时调用；trigger == null 抛 IllegalArgumentException
List<Finding> staticAudit(Trigger trigger, ModuleSnapshot module);
List<Finding> runtimeAudit(Trigger trigger, RuntimeEvidence runtime, Environment env);
AuditReport audit(Trigger trigger, List<ModuleSnapshot> modules, Environment env, RuntimeEvidence runtime);
AuditReport audit(Trigger trigger, List<ModuleSnapshot> modules); // 无 env/runtime 的便捷重载

// ZIP（仅安装/更新触发点）
ModuleSnapshot readZip(File zip) throws IOException;
AuditReport auditZip(File zip, Trigger trigger) throws IOException;
AuditReport auditZip(File zip, Trigger trigger, List<ModuleSnapshot> installed, Environment env) throws IOException;

// 目录（调用方有文件读取权限时）
ModuleSnapshot readModuleDir(File dir, boolean pendingUpdate) throws IOException;

// 只读 shell 采集（见 8.2）
String buildShellDumpCommand(String moduleFolder, boolean fromModulesUpdate, boolean includeScripts);
ModuleSnapshot readShellDump(String stdout, String moduleFolder, boolean pendingUpdate);
```

辅助类型：

- `ModuleSnapshot`：folder/props/module.prop 原文、enabled、pendingUpdate、文件列表、符号链接、扫描文本、叠加哈希、`zipSha256`、结构性发现；`hasCollectionProblem()`；`Builder` 可从已读数据构造。`ModuleSnapshot.Builder` 接口较大，但在无 root 通道时由主代理按需填字段。
- `Environment(rootManager, rootMode, sdkInt, supportedAbis)`：`rootManager` 可为 `KernelSU`/`Magisk`/`APatch`，`rootMode` 可为 `late-load`/`lkm`/`built-in`，没有信息时填空/ -1；KSU 与 late-load 判定只用于兼容性提示。
- `RuntimeEvidence(bootHistory, runningProcesses, expectedProcesses, logLines, rootAvailable)`、`BootRecord`：动态数据由主代理采集后传入；`expectedProcesses` 不提供则不做进程结论。
- `Finding`：`code`、`severity`、`modules`、`path`、`line`、`evidence`、`message`、`compatibility`（是否常驻兼容性）、`requiresConfirmation`（HIGH/CRITICAL）。`AuditReport.count(Severity)`、`maxSeverity()`、`requiresConfirmation()`。

### 8.2 用现有 RootBridge 构造快照的最小流程

不需要把 root 通道塞进本类。采集脚本文本由本类生成，只执行读命令：

```java
// 1) 常驻兼容性刷新（不扫脚本文本，includeScripts=false）
List<ModuleSnapshot> snaps = new ArrayList<>();
for (RootBridge.ModuleInfo mi : RootBridge.listModules()) {
    String cmd = ModuleSafety.buildShellDumpCommand(mi.id, false, false);
    RootBridge.CmdResult r = RootBridge.runRoot(cmd, 30000);
    ModuleSnapshot s = ModuleSafety.readShellDump(r.out, mi.id, false);
    if (!r.ok() || s.hasCollectionProblem()) {
        // 保留上次成功的快照；不要用不完整快照下“无冲突”结论
        continue; // 或用缓存并标 stale
    }
    snaps.add(s);
}
Environment env = new Environment(RootBridge.rootManager(), rootMode,
        Build.VERSION.SDK_INT, Arrays.asList(Build.SUPPORTED_ABIS));
List<Finding> always = ModuleSafety.compatibility(snaps, env);
```

- `includeScripts=false` 的输出包含 module.prop、module.yaml、system.prop、initrc、文件清单、叠加文件 SHA-256、符号链接；不包含 `.sh` 内容。适用于常驻兼容性。静态检测不得使用该快照作为「已扫描脚本」的依据。
- 触发点（例如 `TEMP_ROOT`）才用 `includeScripts=true` 重新采集（或在现有采集循环内切换），然后：

```java
ModuleSnapshot full = ModuleSafety.readShellDump(r2.out, id, false);
AuditReport report = ModuleSafety.audit(Trigger.TEMP_ROOT, fullModules, env, runtime);
// 或运行模块前：List<Finding> f = ModuleSafety.staticAudit(Trigger.MODULE_RUN, full);
```

- 安装 ZIP 前：`auditZip(zip, Trigger.MODULE_INSTALL, installedSnapshots, env)`。它只对候选 ZIP 做静态/ZIP 检查，同时把候选与其他模块一起做兼容性；同 ID 的旧版会从兼容性集合中排除。若该 ZIP 是 oneshot，兼容性会跳过它。
- `RootBridge.runRoot` 的现有输出上限（约 512 KiB）是硬约束：采集脚本单文本 96 KiB、总文本 192 KiB；文件清单+哈希先输出，脚本后输出。若超出上限，输出会缺少 `DONE`，`readShellDump` 会给出 `SHELL_DUMP_TRUNCATED`/`hasCollectionProblem()==true`。此时不能显示绿色“兼容”。对超大模块可能需要分批扩展采集。
- `readZip` 需要调用方能打开文件；`/data/local/tmp` ZIP 本机能以 shell 读取，app 对它的访问未验证，必要时通过已有 root 通道把候选 ZIP 复制到 app 可读的位置（这属于主代理的安装流程，不是本类行为）。
- 目录名会校验为安全字符；异常目录名会抛 `IllegalArgumentException`，不拼进 shell。root 输出前的错误信息会被解析器忽略；没有 `DSHMS1` 头会报 `SHELL_DUMP_INVALID`。

### 8.3 触发与 UI 的约定

- 常驻兼容性可以缓存，但必须带 `lastRefreshed` 和 stale 标志；无 root 显示缓存，不伪装实时。
- 静态/动态结果只在三类触发点产生；日常页面显示「上次检查于…」和发现，不在页面加载时调用 `staticAudit`/`runtimeAudit`/`auditZip`。
- 任何 HIGH/CRITICAL、兼容性阻断项，以及 `requiresConfirmation` 的发现都需要用户确认后才允许对应的下一步；本类没有自动执行分支。
- 不要把 `compatibility` 的空结果展示成「没有风险」；它只表示没有发现已知冲突。静态未触发时也不要显示「安全」。
- `compatibility` 当前以传入列表为生效集合；待更新模块由主代理决定用旧集合还是未来集合，API 不自动合并两个目录。

### 8.4 测试和构建

- 纯 JVM 测试：`sh test/module/run.sh`，本次运行 `ModuleSafetyTest OK (111 checks)`。
- 测试覆盖：module.prop 字段/版本/ID、重复 ID、叠加冲突/相同哈希/skip_mount/路径归一、Zygisk/Xposed/metamodule 多重与缺失、late-load 阶段、module.yaml API/ABI、原生 ABI、system.prop/initrc 冲突、脚本规则（dd/rm/网络管道/base64 隐藏内容/SELinux/写入/权限/敏感路径/属性）、case/grep 签名降噪、触发闸门、ZIP 路径穿越/符号链接/setuid/重名/升级排除、只读 shell dump 解析/ID/哈希/文本/截断/无效输出、动态日志/boot/process。
- 本类不依赖 Android，已用 `/usr/lib/android-sdk/platforms/android-23/android.jar` 在 `-source 8 -target 8` 下编译通过；`build.sh` 的 `src/com/dsh/perf/root/*.java` 会自动包含它，**不需要修改 build.sh**。测试脚本独立于 APK 构建。
- 通过 adb 只读运行了当前 4 个已装模块的 dump（metadata-only 与 scripts）和 `/data/local/tmp` 6 个 ZIP 的 ZIP 审计；没有安装/删除/启停模块、没有执行模块脚本、没有运行漏洞引擎、没有重启 zygote。当前常驻结果：FreePPS 缺 ID/versionCode；KernelSU-Tuner 有 late-load 下会被跳过的 post-fs-data 与 initrc；zygisksu 有 late-load 下会被跳过的 post-fs-data；无重复提供者/无叠加冲突。当前触发式静态扫描：KernelSU-Tuner 的 `setenforce 0`（HIGH）与 initrc（MEDIUM），zygisksu/zygisk_vector 的卸载脚本 `rm -rf /data/adb/<specific>`（LOW，需人工确认），FreePPS 的字段缺失。

---

## 9. 明确的局限与不承诺项

- **不是杀毒/防格机保证。** root 模块在获得 root 后能执行任意代码；静态检查可被混淆、变量、间接命令、编码、二进制、动态下载、运行期生成绕过。本产品的价值是「在可控触发点前给出证据并要求确认」，不是保证设备不被格机。
- **用户从 KernelSU/Magisk 管理器直接刷入的 ZIP 不经过本 app 的闸门。** 本 app 无法拦截第三方管理器里的刷入；只有本 app 的安装流程调用本类时才起作用。
- **不是完整沙箱/挂载模拟器。** 兼容性规则看不到所有挂载实现、whiteout/opaque 目录、metamodule 顺序、sepolicy 编译冲突、跨 daemon 的端口/资源冲突。late-load 又屏蔽了安全模式/启动日志捕获。冷重启后的无 root 状态和「下次开机才会故障」的模块，不能由手机内常驻应用自动救回。
- **没有 root 就没有实时数据。** Shizuku shell 不是 root；shell 能 su 不等于 app UID 能 su；缓存不能替代真实读取。
- **动态数据是相关性不是因果证明。** 进程存活不代表功能正确，日志 crash/重启多因一果；boot_count 可能来自用户重启。日志或截图本身可能包含敏感信息，只应在本地处理；对外导出要脱敏。
- **字节/数量上限**：单文本 256 KiB、root 采集文本预算、ZIP 256 MiB、哈希 32 MiB/文件与 256 MiB 总量、条目 20000，超出会标不完整；ZIP64 的中央目录检查不完整。文本读取跳过二进制；WebUI JS、APK/DEX 内部、加密载荷不在覆盖范围。
- **`module.yaml` 只是仓库展示元数据。** KernelSU 实际使用 `module.prop` 的 `metamodule`/`oneshot`；minApi/arch 声明可能陈旧，不构成保证。官方没有统一的模块依赖字段，本实现只根据已知提供者/环境推断。
- **`sepolicy.rule`、运行时 daemon 冲突、端口占用、`.replace` 以外的 KSU 删除语义** 没有完整检查；`system.prop` 冲突也只比较文本值，不模拟属性加载优先级。
- **不自动修复。** 本类不删除、不禁用、不安装、不停止进程、不重启 zygote，也不修改用户模块；这既是 API 约束，也是安全边界。HIGH/CRITICAL 只能触发用户确认流程。

---

## 10. 参考

- KernelSU 模块开发指南：<https://kernelsu.org/zh_CN/guide/module.html>
- KernelSU metadata（module.yaml）参考：<https://developers.kernelsu.org/docs/zh-CN/module-yaml>
- KernelSU-Next metamodule 文档：<https://github.com/kernelsu-next/kernelsu-next/blob/aefab5770c92c0db4b49c6127227d88bd81d5327/website/docs/guide/metamodule.md>
- Magisk Developer Guides：<https://topjohnwu.github.io/Magisk/guides.html>
- Magisk/KernelSU/APatch Module Conflict Detector：<https://github.com/lolokeksu/magisk-module-conflict-detector>
- Luoyun Sonar（免解锁 KernelSU 危险操作扫描）：<https://github.com/IPF-Sinon/Luoyun-Sonar>
- zamrm（安装前 min/max API、ABI、冲突检查的仓库管理器）：<https://github.com/zelect0r/zamrm>
- LSPosed / Vector 指南（明确不要同时安装两个框架）：<https://github.com/awesome-android-root/awesome-android-root/blob/17f0e83b202dacfd4b955b93f371f81ce00d3161/docs/rooting-guides/lsposed-guide.md>
- 本机只读证据与既有调研：`reports/hot-modules-research.md`、`reports/root-feasibility.md`；设备检查命令与 2026-12-18 的只读输出见本报告第 2 节。
