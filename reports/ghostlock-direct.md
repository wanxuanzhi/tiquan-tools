# GhostLock 1.2/602 direct 协议、profile 与免管理器调查

2026-12-18。只读调查；未操作手机、未改 app 源码。为验证 profile 转换，仅在 `/tmp` 编译/生成了文件。文中【已证】= APK/源码/本地日志直接证据；【推断】= 依据源码和日志的判断；【未测】= 尚未在真机走通。

## 0. 结论与对象

- 本地 `/tmp/ghostlock-base.apk` 是 `com.ghostlock.app`，versionName `1.2`、versionCode `602`、minSdk 31 / targetSdk 37；其 `lib/arm64-v8a/libghostlock.so` 为 243,576 字节，SHA-256 `c06ac25a…e62293c`。它与 `/tmp/lsprivilege.bin`、`/root/workspace/cve/ghostlock` 完全相同。**如果 `/data/local/tmp/lsp2` 也是这个 hash，它就是旧 602 二进制；`/data/local/tmp/lsprivilege` 如果仍是 `c06a…`，名字虽叫 lsprivilege，实际也是旧二进制。** 先用 `sha256sum`/`strings` 确认，否则协议会用错。
- 旧版代码与 `LSPosed/LSPrivilege` 提交 `9475f1194f`（2026-11-26，rename 前的最后一个 `com.ghostlock.app` 版本）一致；607 预发布（`ca9ff828`）已改名为 LSPrivilege。APK 的构建日志写 `GhostLock 1.2+602 build 2026-11-26 00:27:26`，与提交时间吻合（版本对应关系为【推断】，协议/源码匹配为【已证】）。
- 【已证】2026-12-04 的 local direct 日志 `/sdcard/Download/ghostlock-debug-log/20261204-202627/ghostlock-direct-0.log.txt`：app 直接启动 native（`starting native`），没有走 Shizuku；app 进程 `Seccomp_filters=1`，之后 W2 得到 `child uid = 0` / `child is root!`，W3 通过了 `TIF_SECCOMP+mode` 写入。该次 app 报 `no manager app with libksud.so / libapd.so found`，native 回退到 `/data/local/tmp/ksud`，`late-load exit=0` 但随后 `[!] KernelSU module not loaded`，native 仍返回 `code=0`。所以 direct 提权在参考机已证实；KSU 的 no-manager 链路尚未证实，且当前这套 602+无管理器方案没有把 KSU 载入成功。
- 【已证】旧 602 的 direct 协议不是新版 `--lsprivilege-app-call`：它只认 `--ghostlock-app-call`、`GHOSTLOCK_*` 环境变量、`GLK_STATUS` 状态/ACK。新版 607 才用 `--lsprivilege-app-call`、`LSPRIVILEGE_*`、`PRIV_STATUS`。用错会直接 usage error（旧二进制没有新 flag 字符串，新版源码也只剩新名字）。

## 1. 旧 1.2/602 direct 协议（精确）

旧源码：[AndroidGhostlockRepository.kt](https://github.com/LSPosed/LSPrivilege/blob/9475f1194f/app/src/main/kotlin/com/ghostlock/app/data/AndroidGhostlockRepository.kt)、[main.cpp](https://github.com/LSPosed/LSPrivilege/blob/9475f1194f/src/core/main.cpp)、[profile/entry.cpp](https://github.com/LSPosed/LSPrivilege/blob/9475f1194f/src/core/profile/entry.cpp)、[run_state.cpp](https://github.com/LSPosed/LSPrivilege/blob/9475f1194f/src/core/support/run_state.cpp)、[runtime_config.cpp](https://github.com/LSPosed/LSPrivilege/blob/9475f1194f/src/core/session/runtime_config.cpp)。

### 1.1 启动

1. 从 `getApplicationInfo().nativeLibraryDir` 取 `libghostlock.so`，旧版二进制是普通可执行 ELF（不是 JNI）。旧 APK 使用 `useLegacyPackaging=true`，本机 `extractNativeLibs` 为 true；自己的 APK 必须把 arm64-v8a 的 `.so` 按此方式打进并解压到 nativeLibraryDir。
2. 旧 app 的 argv（【已证】，见仓库 660 行附近）：
   `binary --ghostlock-app-call --enable-status-record [--force-attack] [--dump-kernel-log <dir>]`
   `--force-attack` 是测试项，产品不要用。
3. `ProcessBuilder` 的 `directory` 用 `filesDir`，`redirectErrorStream(true)`；旧 app 把 stdout/stderr 重定向到 `.ghostlock_native.log`，再用 tailer 读文件。我们的 Java 也可以直接读 `getInputStream()`，但必须有线程及时读，避免管道阻塞/状态 ACK 超时。
4. 环境变量（旧名，必须）：
   - `GHOSTLOCK_HOME=<filesDir>`
   - `TMPDIR=<filesDir>`、`HOME=<filesDir>`
   - `GHOSTLOCK_KSU_LOG=<每次运行唯一的 .log 路径>`
   - `GHOSTLOCK_KSUD=<可执行的 ksud 或 wrapper 绝对路径>`（可选；没有时旧 native 的 root script 才去扫描管理器与 `/data/local/tmp/ksud`）
   这些原样写进 native 启动环境；仅 `ProcessBuilder.environment()` 有效，`System.getenv` 改不了。

### 1.2 stdin 与 profile

【已证】三种输入模式，不能混用：

| 模式 | 参数 | stdin | 状态记录 |
|---|---|---|---|
| app-call + status（旧 app 实际使用） | `--ghostlock-app-call --enable-status-record` | 4 字节大端长度 + profile 二进制；随后 stdin 保持打开收 ACK | 有 |
| app-call 不带 status | `--ghostlock-app-call` | **不带长度前缀**，原始 profile 读到 EOF（写完必须关 stdin） | 无 |
| 预置 profile | `--load-prebuilt-profile <bin>` | 不读 stdin | 无（不能与 `--enable-status-record` 并用） |

- 上述 4 字节长度：最大 1 MiB；profile 本身 1903 字节这里是允许的。4 字节长度是 **大端**；profile 头部各整数是 **小端**。
- 文档里的 “GLK1/PRIV1” 是协议代号，线上没有 ASCII 的 `GLK1`/`PRIV1` 魔数；stdin 的 4 字节是长度前缀，profile 自己的 4 字节魔数是 `0x0D000721`（LE 字节 `21 07 00 0D`）、version 字段 `2`。当前 `/tmp/profile.bin` 的解析：magic `0xd000721`、version 2、frontend=1(root_child)、backend=1(CVE-2026-43499)、route=1(tcp_zerocopy)、releaseLen=45、reserved=0；release 字符串 `6.1.138-android14-11-g0c3d559bcd85-ab14529422`；后接 12 个 section（`meta`、`task_struct`、`cred`、`offset`、`kernel`、`execution.*`、`route.tcp_zerocopy`）。`meta` 四项：`kernel_major=6`、`recommend_shizuku=0`、`fallback_route=2`、`safe_mode=0`。
- 旧二进制自带 `--load-prebuilt-profile` 入口，代码上它仍会按当前进程是否带 seccomp 决定是否做 W3（旧 README 的 “adb shell 跳过 W3” 是因为 shell 没有 seccomp）。所以从 app 里用 `--load-prebuilt-profile` 技术上可能仍会做 W3，但旧 app 从未用这个入口走 app 流程，**【未测】**；先用 1.1 的 app-call+status 走已验证路径。

### 1.3 状态行与 ACK（仅 `--enable-status-record`）

【已证】native 在步进时向 stdout 写：

```
\x1eGLK_STATUS <step> <status>\n
```

- 前导是 0x1E（RS），不是普通字符；`<step>` 为 `w1a,w1b,w2a,w2b,w3a,w3b,w3c`；`<status>` 为 `in_progress` 或 `completed`。
- app 必须向进程的 stdin 写回一行，精确内容：`"\u001eGLK_STATUS_ACK\n"`（尾部换行必需）。每收到一个状态事件回一次，**不要关闭 stdin**。
- 每个事件最多等 5 秒；超时则 native 打印“status record ACK timeout”并写 `\x1eGLK_STATUS_DISABLED\n`，本次运行不再要求 ACK，攻击继续。ack 超时不是致命错误，但会失去步进状态。
- 这只是步进状态，不是成功 API。

### 1.4 进程内部做什么、不用我们做什么

【已证】旧 native 的流程是：W1 将 SELinux 设为 permissive → W2 把 victim child 的 cred 改成 root（日志 `child is root!` / `child uid = 0`）→ W3 清掉该 child 的 seccomp → handoff 给 root_child（执行 root script）→ root script 做 policy fixup / 调 KSUD 做 late-load → native 轮询 `/proc/modules` 和 `GHOSTLOCK_KSU_LOG`。app **不需要**自己 `setseccomp`，也不需要 `waitpid` 某个 root child：W3 和 root child 都在 native 内部，Java 只需等 native 进程，并读输出。app 自身仍是普通 UID（本次日志是 10395），不会被改成 root。

### 1.5 如何判断成功与拿到 root/KSU

【已证】旧 native 的返回值/日志语义：

- native 退出码为 0 不等于 KSU 加载成功（源码里 frontend 即使 `KernelSU module load failed` 也返回 Done；2026-12-04 日志就是 `KernelSU module load failed` + `native exited code=0`）。不要只用 `waitFor()==0` 判断。
- stdout 可靠信号：`[+] child is root!`（child UID 为 0）；`[+] KernelSU ready`（KSU 模块已加载，handoff 探测成功）；对应失败会有 `KernelSU module load failed`、`temporary root ready; KernelSU module load pending`、`no app seccomp filter ...` 等。颜色 ANSI 会夹在行内，按子串判断。
- KSU 日志里的 `[+] KernelSU module loaded` / `[+] KernelSU already loaded` 是 handoff 探测使用的标记；日志路径要用本次唯一的文件，避免上次的标记造成误判。native 的 root script 会写这个日志，app 可以读（旧 root script 会 chmod 644）。
- app 要“拿到 uid 0”**不能**从 direct 引擎直接得到：root 只在 native 的 child / root script 里。要么装 root manager，由 manager 给本 app 的 UID 授权 `su`；要么把 `GHOSTLOCK_KSUD` 指向自己的 wrapper，在 handoff 的那一次以 root 执行自定义动作（见 §3）。没有 manager 时，普通 app 的 `su` 不会自动可用。
- 现有日志里，2026-12-04 那次 direct 走到 child root 但迟迟没 KSU；另有 2026-12-11/12-17 的失败/被杀/停在中途。不要把这套 602+无管理器链当作稳定的“一键 root+模块”。

### 1.6 与新版 LSPrivilege 的差异

【已证】607 源码（提交 `ca9ff828`）与 602 的差异：

| 项目 | 旧 1.2/602 | 新 1.2/607 |
|---|---|---|
| package | `com.ghostlock.app` | `org.lsposed.lsprivilege` |
| native | `libghostlock.so` | `liblsprivilege.so` |
| app-call | `--ghostlock-app-call` | `--lsprivilege-app-call` |
| env | `GHOSTLOCK_HOME/KSUD/KSU_LOG` | `LSPRIVILEGE_HOME/KSUD/KSU_LOG` |
| 状态行 | `\x1eGLK_STATUS …` | `\x1ePRIV_STATUS …` |
| ACK | `\x1eGLK_STATUS_ACK\n` | `\x1ePRIV_STATUS_ACK\n` |
| status disabled | `GLK_STATUS_DISABLED` | `PRIV_STATUS_DISABLED` |
| manager 扫描 | 无 SukiSU Nova | 增加 `com.sukisu.nova(.pr)` 和随机名 ksud 检测 |

**profile 线格式、magic/version、section 结构没有变**（602→607 源码的 `NativeProfile.kt`、`profile/binary.cpp` 除包名/namespace 外相同），profile 可以跨这两个版本用；但 CLI/env/状态标记必须随二进制切换。旧 app 的 source 里有 `GHOSTLOCK_KSUD`；较早的 rdevz-ph 镜像没有，不能用那个版本的源码对照。

## 2. profile.bin 的生成、匹配与 92 份 .conf

### 2.1 匹配

- 旧 app 用 `System.getProperty("os.version")` 取得完整 `uname -r`，按 release 精确匹配（日志 `profile: hasProfile=true ... release=6.1.138-...`）。native 还会做 `profile release mismatch` 检查并拒绝。不是按内核主次版本或机型匹配。
- profile 的 `.bin` 里没有机型/codename 字段，只有 release、offset、route 等；同一 `uname -r` 的不同机型是否安全需要上游证据（awesome-temporary-root 明确警告不可跨机型照搬）。本 app 应在运行前另做型号/代号/补丁检查，不要只依赖 native 的 uname 检查。
- 当前 profile 的 `meta.recommend_shizuku=0`；602 的 .conf 也写 `recommend_shizuku = 0`。所以该机件的 direct 是设计路径，不是 Shizuku 路径。
- native 解析后的 profile 还带 route/backend id；旧二进制只支持它认识的组件（frontend/root_child，backend CVE-2026-43499，middleware select_stack/tcp_zerocopy/multicast）。新版本若出现旧二进制不支持的 route，会拒跑。

### 2.2 生成

- 官方 exporter 是纯 JVM：`profile-core` 模块的 `ProfileExporter`。它读取 `index.conf`（不是遍历每个 .conf），递归展开 `include`，合并 `execution-tuning.conf`、路由预设 `execution-tcp-zerocopy.conf`/`execution-select-stack.conf`、credential/kernelsnitch 模板，验证后序列化为 `NativeProfileDocument.toBinary()`（magic 0x0D000721, version 2, sections）。
- 92 个 .conf **不是 92 个可转换 profile**：其中 `index.conf` 有 86 个 entry，4 个是 `*-template`（exporter 跳过），真正导出 82 个；另 6 个是 index/公共 include/执行预设（合计 92）。旧 APK 的 assets 与 602 源码树逐字一致（`diff -rq` 无差异）。
- 已实际验证【已证】：用 602 源码的 13 个 `profile-core` Kotlin 文件 + `com.typesafe:config:1.4.3`（JDK 21）编译，运行 `com.ghostlock.app.data.profile.ProfileExporter`，生成 82 个 `.bin`；其中 `6.1.138-android14-11-g0c3d559bcd85-ab14529422.bin` 的 SHA-256 为 `be6160de…cf9e39c`，与 `/tmp/profile.bin`（app 导出的当前 profile）**完全相等**。生成物在 `/tmp/lsp602/build/kernel-profiles/`（82 个，合计 154,848 字节），未写入 app。
- 构建方式：仓库原命令是 `./gradlew :profile-core:exportKernelProfiles`；本环境 Gradle 9.7.1 下载超时，我改用同版本 Kotlin 编译器手动编译这 13 个文件后运行同一 main。官方 task 的入口与参数见 [profile-core/build.gradle.kts](https://github.com/LSPosed/LSPrivilege/blob/9475f1194f/profile-core/build.gradle.kts)。不需要 Android/UI/Compose/Shizuku。

**最小要移植的代码**（不是全部 app）：`profile-core/src/main/kotlin/com/ghostlock/app/data/` 下的
`HoconSupport.kt`、`ValueModel.kt`、`NativeProfile.kt`、`component/ComponentKind.kt`、`profile/ProfileExporter.kt`、`profile/ProfileMerger.kt`、`profile/ProfileModel.kt`、`profile/ProfileResolver.kt`、`route/MulticastConfig.kt`、`route/RouteConfig.kt`、`route/RouteKind.kt`、`route/SelectConfig.kt`、`route/TcpConfig.kt`
共 13 个 Kotlin 文件，外加 Typesafe Config 1.4.3。**不建议只用 Java 自写 HOCON/合并规则**：include、默认执行参数、路由预设、字段校验都是兼容性的一部分。若 app 只消费预生成的 `.bin`，这 13 个文件不需要装进 app（构建期转换即可）；若要在手机上导入/编辑 `.conf`，再移植它们。

### 2.3 跨版本复用

- 【已证-源码】602 与 607 的旧 `profile-core` 13 文件除包名/注释外逐字相同；native `profile/binary.cpp` 除 namespace 外相同；当前机型 `.conf` 除首行注释外相同。因此 602 生成的当前机型 `.bin`（以及整包）可被 607 二进制解析；反向同格式。两者应用协议名称不同不影响 profile 数据。
- 【推断】更远的版本不保证：如果以后改 section/字段/route/backend，旧二进制会拒或行为不同；新 profile 包里的新 route 也可能不被旧二进制支持。profile 应与 engine 版本配对生成/验收；不要把“某个版本的 .bin”当永久通用格式。跨设备更不行（见 2.1）。

## 3. 无管理器、app 私有 ksud 与 su/模块

### 3.1 app 私有 ksud + GHOSTLOCK_KSUD

【已证-源码】旧 native 的 `runtime_config.cpp` 读取 `GHOSTLOCK_KSUD`，做单引号转义后写进 root script 的 `KSUD='%s'`；script 在 SELinux fixup 后执行 `"$KSUD" late-load $KMI_ARG`。因此把 `ksud.real` + wrapper 放在 app 的 `filesDir`，设置 `GHOSTLOCK_KSUD=<wrapper路径>`，**源码路径可行**。前提是 wrapper 可执行（自己 chmod 700/755；script 也会 chmod 755），并且 root child 能访问 app 数据目录。

本机 direct 日志已间接验证这个环境可用：root script 本身写在 `/data/user/0/com.ghostlock.app/files/.ghostlock_root.sh`，由 root child 打开执行，日志也写到 app 文件；故 root child 可以读写/执行 app 私有目录。旧 app 在无管理器时不会设置 KSUD，native 却回退到了 `/data/local/tmp/ksud`；参考机上能成功，是因为那里早已有 shell 可写的 ksud。**新手机只装我们的 app 时没有这个 /data/local/tmp 文件**，所以 app 私有路径是必要路线。

**但当前参考机的 wrapper 有坑**：`/tmp/ghostlock_root.sh` 的 `KSUD=''` 后扫描到了 `/data/local/tmp/ksud`；当前 427B wrapper 一开头就写 `/data/local/tmp/wrap.log`，`/tmp/ghostlock_ksu.log` 里出现三次 `can't create /data/local/tmp/wrap.log: Permission denied`，导致 `rmmod` 和 `ksud.real` 的带重定向命令很可能根本没执行。**不要把新日志/控制文件写到 `/data/local/tmp`**；wrapper 直接输出到 stdout（由 root script 的 `>>$LOG` 收录到 app 私有 KSU log）或写到 app 文件里已存在/可写的路径。app 私有目录已经被证明可写。测试顺序：先只写 `id`/`getenforce`/`/proc/self/attr/current` 到 stdout，确认 root child 身份和 SELinux，再调 `ksud.real`；不要一开始就 `rmmod`。若 KSU 模块已在当前 boot 加载，root script 会跳过 KSUD 调用。

【未测】app 私有 ksud 在全新手机上实际载入 KSU 尚未跑通；2026-12-04 是 `/data/local/tmp/ksud` 且 `late-load exit=0` 但模块未出现。建议先用“可写的 app 文件日志 + 不创建新 /data/local/tmp 文件 + 正确 KMI 的 ksud” 排除。

### 3.2 管理器 app 是否真的没有

- 旧 602 的 `ManagerScanner` 内置列表**不含 SukiSU Nova**（`com.sukisu.nova`/`.pr`）；607 才加入。旧 app 在日志里报 `no manager app with libksud.so / libapd.so found`，只能证明它没找到自己认识的固定名 manager，**不能证明设备上没有 Nova 管理器**。若设备上实际是 Nova（随机名 ksud），这正好解释“旧 app 找不到 manager，但 su/模块又可用”。
- 检查：`pm list packages | grep -Ei 'kernelsu|apatch|sukisu|nova|resukisu|bakasu|kowx|magisk|supermanager'`；若找到，新版 607 的扫描器能识别，旧 602 不行。当前手机有 KSU 模块和 su，完全可能是这种组合，或前一台管理器被卸载后留下 KSU 状态；应实测 app UID 下 `su -c id`，不要以 shell（uid 2000）的 su 代替。
- 对新产品/新手机，若要求稳定 su 和模块管理，应把安装一个受支持的 Root 管理器作为前置条件。app 可引导下载/安装，仍要用户确认。

### 3.3 无管理器时的 su

【已证-源码，KernelSU main】[allowlist.c](https://github.com/tiann/KernelSU/blob/main/kernel/policy/allowlist.c)：manager UID 恒允许；`allow_shell`（kernelsu.ko 模块参数）只允许 `uid == 2000`；普通 app UID 必须在 allowlist 且有 `allow_su`。`ksud late-load --allow-shell` 就是传 `allow_shell=1`（[late_load.rs](https://github.com/tiann/KernelSU/blob/main/userspace/ksud/src/late_load.rs)）。当前 427B wrapper 有这个参数；所以**shell 的 su 可用是设计内的**，不代表 app UID 可用。

- 当前 `ksud` CLI 没有给普通 app 加白名单的子命令；Feature request（[issue #1695](https://github.com/tiann/KernelSU/issues/1695)）早已关闭但当前 main 的 CLI 仍只有 module/su/profile 等，没看到 grant-uid 命令；`ksud debug set-manager` 需要 `CONFIG_KSU_DEBUG`，不是量产路径。**【推断】** 无管理器/无白名单的新手机上，我们 app 的 UID 调 `su` 会被拒；必须安装 manager 让用户授权，或使用下面说的 root wrapper 自定义通道。
- 2026-12-04 日志的 app 启动身份是 `uid=10395`（untrusted_app），不是 2000。若要在 app 进程内直接用 root，manager 授权是唯一标准路径。

### 3.4 无管理器时的模块

- 【已证-源码】`ksud late-load` 自己执行 module 初始化、late-load.d、系统属性、overlay、post-mount/service 等，不依赖 manager app（[late_load.rs](https://github.com/tiann/KernelSU/blob/main/userspace/ksud/src/late_load.rs)）；KSU manager app 不在加载路径上。所以模块“加载”可以没有 manager；当前参考机有模块也与其存在一致性。但参考机 12-04 的 direct 日志明确 KSU 模块未加载，不能把现有模块当成“无管理器已成功”的证据。
- 【已证-源码】`ksud module install`（[module.rs](https://github.com/tiann/KernelSU/blob/main/userspace/ksud/src/module.rs)）要求 `ensure_uapi_version_matched()`，即 KSU 模块已加载；它不检查 manager app。安装本身是 root 操作。因此若用 wrapper：先让 KSU 加载，再以 root 调 `ksud module install`；之后要让新模块在当前开机生效，仍需要 KSU 的重新加载/软重启机制（另一个子代理在查）。仅靠 app 进程没有 su 权限。
- **关键产品结论**：严格“只装本应用”时，direct 引擎能拿到临时 root child、可以靠 wrapper 执行一次 root 动作并加载 KSU 模块（【推断】，待真机确认）；但（a）没有 manager 时 app 自己不能拿到 su，（b）模块安装/管理没有标准 UI/授权路径。若产品要求本应用能持续执行 root 命令、授权选择模块，必须安装 root manager 或自建常驻 root 服务（安全和工程复杂度高，不是这个引擎自带的能力）。不要向用户承诺“只装本应用一定有 su/模块管理”。

## 4. 许可证、可分发风险与最小 Java 集成

### 4.1 许可证/风险

- 旧 602 与当前 607 仓库都是 **Apache-2.0**（[LICENSE](https://github.com/LSPosed/LSPrivilege/blob/9475f1194f/LICENSE)，与当前相同）；native `libghostlock.so`、`libextract.so`、profiles 都在该仓库。分发时保留 LICENSE、注明来源；旧 APK 本身没有单独的 NOTICE 文件。
- 但 README 的 “Based on” 项目 [ghostlock-oneplus](https://github.com/JoinChang/ghostlock-oneplus)、[CVE-2026-43499-popsicle](https://github.com/x-spy/CVE-2026-43499-popsicle) **仓库里没有 LICENSE 文件**（已检查文件树）。如果其代码被实质移植进 LSPrivilege，Apache-2.0 的授权链需要作者确认；正式分发前应向 LSPrivilege 作者核实，不能只凭仓库根目录 LICENSE。**【推断/法务待确认】**
- KernelSU 仓库根 LICENSE 是 **GPL-3.0**，`kernel/` 是 **GPL-2.0**。旧 GhostLock APK 不含 ksud；`ksud.real` 是另一份（GPL）二进制。建议**不要在 APK 中打包 ksud/libksud**，而是运行时定位用户已安装 manager 的 `libksud.so`，把路径交给 native（旧 app 就是这样）。若自行打包 ksud，需按 GPL-3.0 提供完整对应源码，并处理 kernel GPL-2.0 的加载/分发合规；不能当作 Apache 组件。
- 内核漏洞利用本身可能触发内核 panic、重启、数据丢失（现有日志已有 `native exited code=137` 等中断）；还会触碰应用商店/分发政策及当地法律风险。apk 应明确“仅自有设备/已授权设备、每次确认、不可承诺银行/完整性通过”。

### 4.2 最小 Java 集成（推荐）

**不 fork Kotlin/Compose。** 用预编译旧二进制 + 82 个预生成 bin：

1. 把旧 602 的 `libghostlock.so`（或确认的新版）放入 `lib/arm64-v8a/`；manifest `android:extractNativeLibs="true"`，构建时保留原生库解压（旧 APK 的设置可用 `useLegacyPackaging` 对照）。app 的 minSdk 当前 24，但该引擎源码 minSdk 31、仅 arm64；在运行时限制 31+/arm64，否则禁用。
2. 82 个 `.bin` 放 assets；运行时用完整 `os.version` 匹配同名文件（或解析头部 release）。没有 exact profile 就拒绝运行。适配新内核仍需上游支持或离线生成 profile；不要用同内核版本但不同机型/安全补丁直接套。
3. 找到 manager：扫描已安装 package 的 nativeLibraryDir 中 `libksud.so`/`libapd.so`（以及 607 支持的 Nova 随机名规则）；设 `GHOSTLOCK_KSUD`。旧 APK 声明了 `QUERY_ALL_PACKAGES`；本 app 目前没有，若扫描已装管理器需要加上该权限或 `<queries>`（提升 targetSdk 后尤其必要）。
4. 没有 manager 时，才用 app 私有 wrapper：把 `ksud.real` 与 wrapper 写入 `filesDir`、chmod；wrapper 只做必要的 `ksud.real "$@" --allow-shell`（若确实需要 shell su），避免 `/data/local/tmp` 新文件。**这不能给 app 自身 su**；只适合引擎 handoff 当次执行 root 任务。
5. 启动协议：建议直接用旧 app 验证过的 `--ghostlock-app-call --enable-status-record`：

```java
File bin = new File(getApplicationInfo().nativeLibraryDir, "libghostlock.so");
File home = getFilesDir();
File ksuLog = new File(home, "ghostlock-ksu-" + System.currentTimeMillis() + ".log");
File managerKsud = findInstalledManagerKsud(); // 优先：已装 manager 的 libksud.so / libapd.so
File wrapper = new File(home, "ksud-wrapper"); // 仅在无 manager 时

ProcessBuilder pb = new ProcessBuilder(
        bin.getAbsolutePath(), "--ghostlock-app-call", "--enable-status-record");
pb.directory(home).redirectErrorStream(true);
pb.environment().put("GHOSTLOCK_HOME", home.getAbsolutePath());
pb.environment().put("TMPDIR", home.getAbsolutePath());
pb.environment().put("HOME", home.getAbsolutePath());
pb.environment().put("GHOSTLOCK_KSU_LOG", ksuLog.getAbsolutePath());
File ksud = managerKsud != null ? managerKsud
        : (wrapper.isFile() ? wrapper : null);
if (ksud != null) pb.environment().put("GHOSTLOCK_KSUD", ksud.getAbsolutePath());
Process p = pb.start();

byte[] profile = readAsset("profiles/" + System.getProperty("os.version") + ".bin");
OutputStream in = p.getOutputStream();
in.write(ByteBuffer.allocate(4).putInt(profile.length).array()); // 大端
in.write(profile);
in.flush(); // 不要 close；保持 ACK 通道

// 单独线程读 stdout：遇到 "\u001eGLK_STATUS <step> <status>" 就写
// "\u001eGLK_STATUS_ACK\n" 到 in 并 flush；其余行作日志/UI。
```

旧 app 的替代是重定向输出到唯一文件再 tail；无论哪种，都要保持读取并回 ACK。`--enable-status-record` 不能用 `--load-prebuilt-profile` 替代；若不用 status，则 app-call 的 stdin 不能带 4 字节长度（见 §1.2）。

6. 结果判断：看 `child is root!`/`KernelSU ready` 与 `KernelSU module load failed`，并读 `ksuLog`；不要只看 exit code。`KernelSU ready` 仅表示内核模块加载，不表示本 app 有 su。要验证本 app 的 su，必须在 manager 安装后实际执行 `su -c id` 并看返回值。
7. 若要求 app 自身 root 或模块管理，直接安装/引导用户安装受支持的 manager（KernelSU/APatch/…）；这是最清晰的产品路径。如果坚持不装 manager，就只能在 wrapper 里实现单次 root 动作和 KSU 模块加载，不能提供标准 su/管理能力。

### 4.3 建议的验证清单

- 先确认当前手机是否有未识别的 Nova/其他 manager：`pm list packages` + 检查各管理的 nativeLibraryDir；旧 602 日志的“no manager”不作数。若有，直接使用 manager 的 libksud 路径，先跑通 KSU。
- 无 manager 实验：把 `ksud.real`/wrapper 放 app filesDir；wrapper 只向 stdout 打 `id`、`getenforce`、`/proc/self/attr/current`、`CapEff`，调 ksud.real late-load --allow-shell；看 `GHOSTLOCK_KSU_LOG` 和 `native` stdout。先把 12-04 的失败拆分清楚。
- 目标验证顺序：direct 到 `child is root!` → KSU 日志 `[+] KernelSU module loaded` → manager 显示工作 → 本 app `su -c id` → 模块列表。任何一步缺失都不能宣称“完成”。
- 当前 APP targetSdk 28 / min 24 与引擎 min 31/target 37 不同；先在 31+ arm64 真机冷启测试。不要自动重试、不要同一 boot 反复跑；内核 panic/dump 用冷启恢复。

## 5. 证据来源摘要

- APK：`/tmp/ghostlock-base.apk`，`com.ghostlock.app` 1.2(602)，`libghostlock.so` SHA-256 `c06ac25a…`/243,576 B；`class` 与 602 源码一致。
- 本地日志：`/sdcard/Download/ghostlock-debug-log/20261204-202627/ghostlock-direct-0.log.txt`（direct、无 Shizuku、无已识别 manager、child root、KSU failed、exit 0）；`/sdcard/Download/ghostlock-debug-log/20261211-145055/…`（exit 137）、`20261217-184754/…`、`20261217-190955/…`。
- 旧源码：[commit 9475f1194f](https://github.com/LSPosed/LSPrivilege/tree/9475f1194f)；新源码：[main / ca9ff828](https://github.com/LSPosed/LSPrivilege/tree/ca9ff828009997a5454f426820ade5e201e01433)。
- 关键源码：[profile/entry.cpp](https://github.com/LSPosed/LSPrivilege/blob/9475f1194f/src/core/profile/entry.cpp)、[run_state.cpp](https://github.com/LSPosed/LSPrivilege/blob/9475f1194f/src/core/support/run_state.cpp)、[runtime_config.cpp](https://github.com/LSPosed/LSPrivilege/blob/9475f1194f/src/core/session/runtime_config.cpp)、[attack/ops.cpp](https://github.com/LSPosed/LSPrivilege/blob/9475f1194f/src/core/attack/ops.cpp)、[handoff_probe.cpp](https://github.com/LSPosed/LSPrivilege/blob/9475f1194f/src/core/session/handoff_probe.cpp)。
- profile 转换：`/tmp/lsp602` 源码、`/tmp/lsp602/build/kernel-profiles`（82 个 bin）；当前机型 bin SHA-256 `be6160de…cf9e39c` = `/tmp/profile.bin`。
- KernelSU：[allowlist.c](https://github.com/tiann/KernelSU/blob/main/kernel/policy/allowlist.c)、[late_load.rs](https://github.com/tiann/KernelSU/blob/main/userspace/ksud/src/late_load.rs)、[cli.rs](https://github.com/tiann/KernelSU/blob/main/userspace/ksud/src/cli.rs)、[module.rs](https://github.com/tiann/KernelSU/blob/main/userspace/ksud/src/module.rs)、[issue #1695](https://github.com/tiann/KernelSU/issues/1695)。
- 许可证：[LSPrivilege LICENSE (Apache-2.0)](https://github.com/LSPosed/LSPrivilege/blob/9475f1194f/LICENSE)、[KernelSU LICENSE (GPL-3.0)](https://github.com/tiann/KernelSU/blob/main/LICENSE)。
