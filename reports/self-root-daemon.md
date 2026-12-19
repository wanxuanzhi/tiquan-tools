# 只装本应用时的可持续 Root 通道：wrapper + app_process 守护

2026-12-18。范围：源码/主机静态分析、Android 16 `emulator-5554` 上无 UI 的后台原型测试、原型新文件；**未操作用户手机 127.0.0.1:5555、未安装 APK、未启动 Activity、未重启 zygote、未改模块、未改现有源码**。用户手机在打游戏，测试只用了 emulator。

**状态标记**：【已证】直接源码/本机/模拟器证据；【推断】依据源码和测试的判断；【未测】还没有验证。

## 0. 五行摘要

1. `GHOSTLOCK_KSUD` 可以指向 app 私有可执行 wrapper：root script 以 `"$KSUD" late-load --kmi ...` 调用，wrapper 可先 `setsid` 起自家守护再 `exec` 真 ksud；没有 ksud 时也能只起守护。
2. 推荐守护形态是 `/system/bin/app_process` + 本 app APK dex 的 `RootDaemon` main；当前环境没有 NDK/clang，现有 javac/d8 已能编译，不需要自编译 ELF。
3. 2026-12-18 已在 emulator-5554（Android 16）跑通：uid 0 守护、`ping`、root `exec`、超时、256 KiB 截断、幂等启动和 `stop`；又用最小 test APK 在真实 app 进程（UID 10375、`untrusted_app_27`）里验证了 filesystem 和 abstract 两种 socket，均能连上并执行 root 命令。
4. 关键未决：测试 daemon 是通过现有 su 启动的 `u:r:ksu:s0`；真实 GhostLock root child 的 SELinux 域、ksud 载入后守护域/权限、无 ksud 时可能停在 permissive，这些仍未实测。shell 客户端连接 `shell_data_file` 的 filesystem socket 曾被拒，但真实 app 连接 `app_data_file` 的 filesystem socket 已成功。
5. 无 manager 时 app UID 不在 KernelSU 白名单，`--allow-shell` 只放 shell，`--package-name` 只用于重启管理器，`SET_APP_PROFILE` 要求 manager；KSU 已加载时 root script 完全不调用 KSUD，守护在同一 boot 内死亡后现有引擎无法再拉起它——这是两个硬限制。

## 1. 结论

**能做出方案，但不能承诺“只装本应用就一定稳定、无感地拿到可持续 root”。**

- 方案核心（【已证/部分模拟器已证】）：wrapper 在 GhostLock root child 里启动一个 root 级 `app_process` 守护；守护通过 app 私有文件系统 Unix socket 或 abstract fallback 接收本 app 的请求；请求用 256-bit token + `SO_PEERCRED` UID 校验。app 侧不需要 root 就能连接（shell UID 与真实 test app UID 均已验证）。
- 最大的工程不确定性不是“Java 能否跑”，而是 **SELinux 域和生命周期**：测试里的守护是通过现有 `su` 启动，域为 `u:r:ksu:s0`；真实 GhostLock 的 root child 是漏洞子进程，其域不保证为 `ksu`。没有 ksud 时引擎也可能让系统停在 permissive；加载 ksud 后旧域守护的权限又不确定。
- **两个硬限制**（先说清楚）：(1) 同一 boot 内 kernelsu 已加载后，root script 不调用 KSUD，现引擎没有再次触发 wrapper 的入口；守护若死了，只能重启后重新走 exploit（或改引擎/加 watchdog/另找 hook）。(2) 无 manager 时普通 app UID 不能获得 KernelSU 的标准 `su` 授权；自家的守护只能作为 app 自己的 root 通道，不是完整 Root 管理器。

## 2. Root child 调用链与硬限制（源码证据）

### 2.1 KSUD wrapper 是可行的（【已证】）

从 `libghostlock.so` 中提取的 root script（旧 602 引擎）包含：

```sh
KSUD='<GHOSTLOCK_KSUD>'
...
if grep -q "^${MOD_NAME}[[:space:]]" /proc/modules 2>/dev/null; then
  KSU_ALREADY=1
  echo "[*] $MOD_NAME already loaded; skipping late-load" >>"$LOG"
else
  ...
  "$KSUD" late-load $KMI_ARG >>"$LOG" 2>&1
fi
```

- `GHOSTLOCK_KSUD` 由 native 从环境读取，做 shell 单引号转义后写进 root script 的 `KSUD=...`。因此可传任意可执行路径，包括 app 私有文件。此前 `reports/ghostlock-direct.md` 也已记录 root child 能执行 app 私有文件、写 app filesDir。
- root script 的路径分类只按 `$KSUD` 末尾匹配：`*libapd.so|*/apd` → APatch/kernelpatch，其余 → KernelSU/ksud。**wrapper 不能命名成 `libapd.so` 或以 `/apd` 结尾**，否则会按 APatch 逻辑等待 `kernelpatch`。本原型的 `root-wrapper.sh` 安全。
- root script 在调用 KSUD 前会先跑 W1（SELinux permissive）、W2/W3、policy fixup；这些是 LSPrivilege 引擎既有行为，本原型不修改。

**结论**：Q1 的“用 GHOSTLOCK_KSUD 传 app 私有 wrapper，让 root child 加载 ksud 同时起我们自己的守护”在调用层是可行的。但只有 `kernelsu` 尚未在 `/proc/modules` 时才会被调用。

### 2.2 已加载 KSU 时的硬阻塞（【已证源码】）

同一段 root script 在 `KSU_ALREADY=1` 时明确跳过 `"$KSUD" late-load`。因此：

- 同一 boot 内 kernelsu 已加载后，wrapper 不再被调用；
- 若守护此时死亡，现有 `GhostRoot`/native 调用再多次也无法重新执行 wrapper；
- 把 wrapper 伪装成 `libapd.so` 能让 script 每次都调用，但 script 随后会等待 `kernelpatch` 模块、失败退出，且可能留下 permissive/错误状态；**不推荐当作正式解法**。
- 可能的后续修法：改 native/root script 增加 hook；或在守护外再放一个最小 root watchdog（仍由 wrapper 启动，同属 roots 进程）；或把守护作为 KernelSU 模块的 late-load 脚本启动，由 ksud 生命周期管理。这些都需要改引擎/装模块/重新验证，且用户明确确认。

### 2.3 无 manager 的 su 语义（【已证源码】）

- `kernel/policy/allowlist.c`：普通 app UID 只有在 allowlist 且 `allow_su` 时才允许；`allow_shell=1` 只额外放行 `uid == 2000`；manager UID 恒允许。
- `kernel/manager/throne_tracker.c`：manager 通过官方 manager 包名 `KSU_PACKAGE_NAME` 和签名校验 `is_manager_apk` 被“加冕”；没有 manager 时 `ksu_manager_appid` 保持 `KSU_INVALID_APPID`。`ksu_debug_manager_appid` 需要 `CONFIG_KSU_DEBUG`，不是量产路径。
- `kernel/supercall/dispatch.c`：`KSU_IOCTL_SET_APP_PROFILE` 的 `perm_check` 是 `only_manager`，普通 root 也不可写。`GET_*` 才是 `manager_or_root`。
- `userspace/ksud/src/late_load.rs`：`--package-name` 只在末尾用于 `am force-stop/start` 重启 manager，不改变授权；`ksud` CLI 没有 grant-uid 子命令；`ksud profile` 只管 sepolicy/template。
- **结论**：严格“只装本应用、无 manager”时，app 自身不能通过 KernelSU 的标准 `su` 获得权限；现有 `RootBridge.runRootDirect` 在 app UID 下会失败。app 只能连接自家 root 守护。其他 app 的 su 授权、root 管理器 UI 与授权提示都无法提供。

## 3. 守护候选与设计

### 3.1 形态选择

| 候选 | 结论 |
|---|---|
| `/system/bin/app_process` + app APK dex 的 main 类 | **推荐为首版**。本机无 NDK/clang；现有 javac + d8 已能编译。`app_process` 在 Android 16 上跑通（本次测试）；Android 已有 Vector 等相同模式。 |
| 自编译小 arm64 ELF | 理论上可用；当前只有 aarch64-linux-gnu-gcc 13.3（glibc 工具链），不能直接产出合适的 bionic/NDK 产物。可静态链接 raw syscall 版本，但体积、维护、SELinux/ABI 兼容都不如先走 app_process；不建议首版引入。 |
| 直接拿 manager 的 libksud.so 当守护 | 不可行：ksud 不是通用 root server，没有自家认证/协议；app 也没有 manager 权限。 |

本机工具链【已证】：`javac 17`、`/usr/lib/android-sdk/platforms/android-23/android.jar`、`r8.jar` 的 d8、`aarch64-linux-gnu-gcc 13.3`；**没有 NDK/clang**。

### 3.2 启动方式与前置条件

wrapper 最终执行（已用生成器的输出在 emulator 上实跑）：

```sh
( setsid /system/bin/app_process \
    -Djava.class.path="$APK" -Xnoimage-dex2oat \
    /system/bin --nice-name=dshrootd \
    com.dsh.perf.root.RootDaemon "$SELF/rootdaemon.json" \
    < /dev/null >> "$LOG" 2>&1 & )
```

前置条件：

- wrapper 必须由 root（GhostLock root script）执行；`RootDaemon` 会检查 `uid == 0`，否则拒绝。
- app 私有目录存在、可写；配置文件/ token 能被 root 读取（app 私有 0700 目录即可）。
- `APK` 路径可读、classes.dex 在 primary dex、`RootDaemon` 未被裁剪。测试先用了独立 jar，后又用最小 test APK 验证了从 `base.apk` 的 dex 启动；项目最终 APK 与真实 GhostLock root child 尚未测。
- `BOOTCLASSPATH` / `DEX2OATBOOTCLASSPATH` 需要从 zygote 环境导出（wrapper 已从 `/proc/<zygote>/environ` 读取）；本次 emulator 中直接 adb shell 方法也可用。
- Android 16 的 `/system/bin/app_process` 可读 app 路径；app 私有目录内文件由 root 执行，不需要 app 进程自己能 exec（W^X 约束的是 app 自己，不是 root child）。

### 3.3 通道与认证

- **主通道**：app 私有 filesystem Unix socket（`<filesDir>/selfroot/rootd.sock`），socket 由 root 创建后 `chown(appUid)`、`chmod 0600`。构造方式：先用 `LocalSocket.bind(LocalSocketAddress(path, FILESYSTEM))`，再用 `LocalServerSocket(fd)` 调 `listen()`（AOSP `LocalServerSocket(String)` 只支持 abstract，公开 API 的 `FileDescriptor` 构造器可实现 filesystem 监听）。
- **fallback / 同时监听**：abstract socket。KernelSU 自带 sepolicy 给 `domain -> ksu unix_stream_socket { read write connectto ... }`；实测 daemon 在 ksu 域时，shell 客户端连接 abstract 成功。filesystem socket 在本次 shell 测试里 connect 得到 EACCES（socket 的 owner/mode 是正确的：2000:2000、600），所以 daemon 现在默认**同时监听两种**，客户端先试 filesystem，再试 abstract。
- **服务端校验**：接受连接时 `LocalSocket.getPeerCredentials()` 读取 SO_PEERCRED，要求 `uid == config.appUid`；未知 UID 直接拒绝。`requirePeerUid=true` 时拿不到 peer 身份也拒绝。
- **客户端校验**：连接后也要求服务端 `SO_PEERCRED` uid 为 0，避免连到伪造 socket。
- **token**：32 字节 `SecureRandom` → URL-safe Base64，存 0600 文件。配置里只有 token 路径；wrapper 参数和日志中没有 token。`MessageDigest.isEqual` 常量时间比较。
- **协议**：4 字节大端长度 + UTF-8 JSON 帧。首帧必须是 auth，之后是 `ping` / `exec` / `stop`。`exec` 输出用 Base64 编码后回传。
- **攻击面**：`exec` 是完整 root shell，等价于 root 权限本身；token 是 bearer 凭据。任何能读 token 或控制本 app 的人都能执行 root；`untrusted_app` 若被攻破即等于 root。抽象 fallback 没有文件系统 ACL，靠 UID 校验+token；如需更严格可把 `allowAbstractFallback` 设为 false（但要先证明 app 能连 filesystem socket）。
- **防留后门**：守护每 15 秒检查 token 文件；token 被改写/删除（清 data、卸载、轮换）即退出；`stop` 命令也会退出。卸载时数据目录删除，守护在 15 秒内退出。未做开机自启。

### 3.4 上限

- 每连接一帧最多 512 KiB 请求，脚本最多 64 KiB，`exec` 输出每个流最多 256 KiB（超出会继续排空并标 `truncated`），超时默认 15 秒、最大 60 秒，连接最多 4，同时 exec 最多 2；单连接空闲 120 秒断开。
- `exec` 超时用 `Process.destroy()`（SIGTERM）；根脚本/子进程可能不退出，当前只能返回 `timedOut=true`，没有强制杀进程树。测试中 sleep 5 被 500ms 超时并在约 0.65 秒返回。

### 3.5 SELinux / root 域与 Android 16

- 【已证】emulator-5554（Android 16，kernel 6.1.138）通过 shell su 启动的守护：进程 uid 0、`u:r:ksu:s0`；`app_process` 能加载测试 jar；abstract socket（ksu 域）能从 `u:r:shell:s0`、uid 2000 连接；`exec` 得到 `uid=0`、context `u:r:ksu:s0`、SELinux Enforcing。
- 【已证】filesystem socket 在同一个测试里：shell 客户端 connect 报 `Permission denied`（root stat 显示 socket 为 `srw------- 2000 2000`，标签 `u:object_r:shell_data_file:s0`）。这排除了 Unix DAC；具体是 SELinux `connectto` 还是路径 getattr 限制未从审计日志里单独确认。
- 【未测/风险】真实 GhostLock root child 的 SELinux 域。若它是 app 域（而不是 `ksu`），wrapper 先启动的守护也是 app 域；等 ksud 加载后系统恢复 Enforcing，这个守护可能还能用 app 域权限但不再有完整 root 权限；abstract socket 的 `domain -> ksu` 规则也只在 daemon 目标是 ksu 时成立。**必须用真实 app + 真实 GhostLock 做一次域验证。**
- 【已证-测试 app】真实 app 进程（targetSdk 28，UID 10375，`u:r:untrusted_app_27:s0:c119,c257,c512,c768`）连接 app 私有目录里的 filesystem socket（`app_data_file:s0`）成功；abstract socket 也成功（见 §7A）。shell 测试的 `shell_data_file` filesystem connect 失败只代表 shell 场景。`untrusted_app` 的其他 targetSdk 分支未逐一验证。
- 无 ksud 模式下，root script 在等待 kernelsu 5 秒后退出 1，**可能不恢复 SELinux Enforcing**（脚本只在 `KSU_ALREADY=1` 的分支显式恢复；正常加载路径依赖 KSU 模块 init）。wrapper 未自行 setenforce；这属于需要用户明确同意的安全降级（或必须确保 ksud 加载成功）。
- 【已证-测试 APK】Android 16 上用最小 test APK 的 base.apk dex 作为 app_process classpath 启动 `RootDaemon` 成功；从 app 私有目录执行真实官方 ksud 仍未测。

## 4. 原型文件与 API

新增文件（没有改现有 `MainActivity`/`RootBridge`/`GhostRoot`/`build.sh`/`AndroidManifest.xml`）：

- `src/com/dsh/perf/root/RootBootstrap.java`：生成 token/config/wrapper；官方 ksud 常量与 SHA 校验辅助。
- `src/com/dsh/perf/root/SelfRootConfig.java`：config 读取/校验（内部）。
- `src/com/dsh/perf/root/RootDaemon.java`：app_process root 守护。
- `src/com/dsh/perf/root/RootDaemonClient.java`：app 侧连接/帧/认证/超时。

### 4.1 五行 API

1. `RootBootstrap.Prepared p = RootBootstrap.prepare(context, ksudFileOrNull);` — 生成 token/config/wrapper，不联网、不下载、不触发 exploit。
2. 把 `p.wrapperFile` 作为 `GhostRoot.run(context, p.wrapperFile, ...)` 的 `optionalKsudPath`（或直接设置 `GHOSTLOCK_KSUD`）；它必须先于 engine 启动准备。
3. `RootDaemonClient c = RootDaemonClient.open(p.configFile);`（或 `open(context)`）— 连接/认证；失败抛 IOException。
4. `c.ping(5000)` 取 JSON 状态；`RootDaemonClient.Result r = c.exec(script, timeoutMs)` 取 `code/out/err/timedOut/truncated/durationMs/ok()/combined()`。
5. `c.close()`；要本次 boot 内停止守护用 `c.shutdownDaemon()`。异常时上层应回退 Shizuku/su。

### 4.2 接入点与注意

- `GhostRoot` 已有 `run(Context, File optionalKsudPath, ...)`；传 wrapper 路径即可让 native 设置 `GHOSTLOCK_KSUD`。不要传 manager 的 libksud.so 作为 wrapper 的替代（`RootBootstrap` 里再传 ksud 路径即可）。
- **wrapper 路径必须带**：GhostLock 自己会 `chmod 755 "$KSUD"`；`KSUD` 的值要传。wrapper 文件名不能匹配 `*/apd` 或 `*libapd.so`。本原型的名字 `root-wrapper.sh` 已验证可用。
- **ksud 下载/路径**：默认 `<filesDir>/selfroot/ksud-aarch64-linux-android`；`prepare(context, null)` 时 wrapper 也会指向该默认路径，之后文件出现即可用（wrapper 每次运行会检查 `-x`）。也可以传 manager 的 libksud 路径（Linux 下是 ELF 可执行，不是 JNI），或 app 下载的独立 ksud。官方独立 asset 见 §5。
- **不要删/改 token**：`RootBootstrap.prepare` 在 token 存在时复用；如果清 data，新 token 生成后旧守护会在 15 秒内因 token 改变退出；期间可能暂时连不上，需要等一下/重新触发。config 里不是 token 明文，只有路径。
- **先起 daemon 的条件**：wrapper 由 root 执行、APK 可读、配置/token 在 app 私有目录、`BOOTCLASSPATH` 可读、class 未裁剪。RootDaemon 自己还会验证 uid 0、路径都位于 `privateDir`、token ≥32 字符。
- **应用 UID 测试**：`RootDaemonClient.open` 会核对当前进程 `Process.myUid()` 与 config 的 `appUid`。为了无 APK 的 emulator shell 测试，`SelfRootConfig` 允许 `appUid >= 1000`（真实 app UID 总是 ≥10000）；生产由 `RootBootstrap` 写入真实 app UID。不要把这个测试放宽误当成免 UID 校验。
- **重要**：若当前 boot 的 kernelsu 已加载，GhostLock root script 不会调用 KSUD，wrapper 也不会被调用；此时 `RootBridge` 的 daemon fallback 需要已有守护在跑，否则会在当前 boot 内失败，直到重启/手动执行 wrapper。测试/集成时要预留这个场景。
- **RootDenied/权限**：本 app 内 no-manager 的标准 `su` 仍不可用；守护通道与 `su` 是分开的。`RootBridge.isRootAvailable()` 之类依赖 `su` 的判定不应因为 daemon 可用就改为 true（除非另定义语义）。
- **root 域**：见 §3.5。若真实 root child 域导致 daemon 不具完整 root 能力，优先考虑把 daemon 启动点移到 ksud 之后（例如 KSU 模块的 late-load 脚本或经 ksud/su 的 ksu 域），但这会依赖 KSU 模块，且与“先起 daemon 再 exec ksud”的当前 wrapper 顺序不同，需要另做验证。

## 5. ksud：来源、SHA、可执行性与许可

【已证】本轮从 emulator-5554（只读）取到 `/data/adb/ksud`：

- `ksud 3.3.1 (uapi: 5)` / version 32680；6,402,736 字节；ELF64 AArch64 **PIE**；依赖 `liblog.so libdl.so libm.so libc.so`；`late_load: true`、`lkm: true`。`/data/adb/ksu/bin/ksud` 是指向它的 symlink。
- 该 emulator 当前已有 KSU 模块与 kernel，并 **没有安装 manager 包**；这就是“有临时 root、无管理器”的现场。
- 官方直接发布独立 ksud，因此不必从管理器 APK 提取 `lib/arm64-v8a/libksud.so`。管理器里的 libksud.so 是 ELF 可执行文件（不是 JNI），但“无管理器”目标设备本来就没有它。

【已证】官方 KernelSU release v3.3.2（2026-12-12 发布）：

| 资产 | 大小 | SHA-256 |
|---|---:|---|
| `ksud-aarch64-linux-android` | 6,976,520 | `6f8bea8ebd31517fa78b0f49855d2eec1505d4bc9891fc1e565d760a3d12833c` |
| `KernelSU_v3.3.2_32767-release.apk` | 14,877,611 | `6ec8cf9be90b88328e9298702b43be42c1d12f8843c34dddf8de6bee38115790` |

- 来源：<https://github.com/tiann/KernelSU/releases/tag/v3.3.2>；源码 tag：<https://github.com/tiann/KernelSU/tree/v3.3.2>。
- 主机侧取得独立 ksud 的最小命令（本轮执行过 release 资产 SHA 查询；未在手机上下载）：

```sh
curl -fL --output ksud-aarch64-linux-android \
  https://github.com/tiann/KernelSU/releases/download/v3.3.2/ksud-aarch64-linux-android
printf '%s  %s\n' \
  6f8bea8ebd31517fa78b0f49855d2eec1505d4bc9891fc1e565d760a3d12833c \
  ksud-aarch64-linux-android | sha256sum -c -
```

  当前 emulator 的 ksud 不是从 release 下载的，而是设备上已有（3.3.1）；目标新机只能靠 app 下载/随包携带。管理器 APK 内的 `lib/arm64-v8a/libksud.so` 同样可执行，但需要先有管理器 APK；没有管理器时用官方独立资产更直接。
- **许可**：KernelSU 仓库根 GPL-3.0，`kernel/` 为 GPL-2.0；ksud 资产内嵌 LKM。若把独立 ksud 打包进 APK，需要同时满足对应的源码提供/许可证义务（至少随包给 LICENSE、完整对应源码或书面 source offer）；若 app 在运行时从官方 release 下载，虽不经过我们再分发，也应显示来源/许可证并校验 SHA-256+大小，且下载前要得到用户同意。**本轮不在 APK 中打包 ksud，也没有实现下载器**；`RootBootstrap.KSUD_*` 只有常量与 `isPinnedKsud()` 校验辅助。
- app 侧可落盘到 `RootBootstrap.defaultKsudFile(context)`，但下载/缓存/签名校验/许可证页面由主流程实现。不要从非官方镜像下载或只凭文件名信任。
- `ksud` 可执行不必然意味着 app 自己能 exec：Android 10+ app 域 W^X 会限制 app 私有目录可执行文件；本方案是 **GhostLock root child/wrapper** 执行它，root 域可访问 app 私有路径（此前 report 已证）。

## 6. 模块 / 管理器语义是否可行

- 【可推断】KernelSU 的 `ksud` 在已加载 KSU 后，root 进程可调用 `module install/list/enable/disable/action` 等；这些命令本身不依赖 manager app（`late_load.rs` 的 module 阶段也不依赖 manager）。本 app 的守护可作为 root 执行这些命令。
- 【已证源码】late-load 已加载 KSU 时，ksud 会跳过 ko 加载但继续执行 late-load/post-mount/service/boot-completed 阶段；所以可重复调用 `ksud late-load` 触发模块阶段。但 **Zygisk/Xposed 模块仍需要重启 Zygote** 才能在已运行的 Zygote 中生效；官方“热安装”从 v3.3.2 开始、且模块需主动声明、生效范围有限，不是通用免重启。
- 【未测】在真实 GhostLock root child/守护域下，ksud 的命令能否都成功；需要真实 KSU+ksud 测试。模块脚本是 root 代码，需沿用 `ModuleSafety` 审计；没有 manager 时没有管理器的授权 UI、提权提示、模块仓库、白名单/日志界面。
- **不能承诺**：只装本应用就能让任意 app 获得 su、拥有完整 KernelSU Manager 功能；这是内核/管理器设计决定的，不是本守护能补齐的。

## 7. 模拟器测试（2026-12-18，仅 emulator-5554）

测试对象是原型（独立 jar + 生成的 wrapper），用 `/data/local/tmp/selfroot-test` 临时目录，appUid=2000（shell）。没有安装 APK、没有启动 Activity、没有重启 zygote、没有改模块。

1. `RootBootstrap.renderWrapper(...)` 生成 wrapper；`sh -n` 检查通过；目标 APK 路径用测试 jar。
2. `su -c "sh root-wrapper.sh"`：启动 `dshrootd`（`app_process`），uid 0，进程名 `dshrootd`；日志：
   `started uid=0 transports=filesystem+abstract socket=/data/local/tmp/selfroot-test/rootd.sock ...`
   socket 由 root 创建后为 `srw------- 2000 2000`、`u:object_r:shell_data_file:s0`。
3. 用 shell UID 2000 运行 `SelfRootProbe ping`：先尝试 filesystem connect，得到 EACCES；自动 fallback abstract 成功。返回：
   `{"ok":true,"uid":0,"appUid":2000,"transport":"filesystem+abstract","selinux":"u:r:ksu:s0","enforcing":true,"ksuLoaded":true,...}`
   （服务端 SO_PEERCRED 校验通过、客户端服务端 uid 校验通过。）
4. `exec`：输出 `uid=0(root)... context=u:r:ksu:s0`、`ENF=Enforcing`、`ROOT_OK`，退出码 0。
5. `timeout`：`sleep 5`、超时 500ms → `TIMEOUT=true`，实测约 652ms 返回；`trunc`：300,000 字节输出被截到 262,144 字节并标记 `TRUNC=true`。
6. 再次运行 wrapper：识别到同一 pid 5966，未启动第二个守护；`stop` 后守护退出。SELinux 仍 Enforcing，临时目录已删除，没有残留守护。

**因此**：`app_process` + filesystem/abstract LocalSocket + root exec 的机制在 Android 16 上可行；这一轮客户端是 shell UID，后续真实 app UID 补测见 §7A。测试守护域仍是 `ksu`，不是真实 GhostLock child，不能据此等同于“新手机只装 app 就能用”。

首轮未做、后来补做/仍待做的：

- ~~在真实 app 的 untrusted_app UID 下测试 filesystem 和 abstract~~：已用无 Activity 的 test APK 补做，见 §7A（targetSdk 28 下两路都成功；targetSdk 30 默认两路监听也成功）。
- ~~用测试 APK 做真实 app UID 验证~~：已做（receiver-only，无 Activity）；项目最终 APK 与真实 GhostLock root child 仍未测。
- 在真实 GhostLock root child 上验证 daemon 继承的 SELinux 域、是否需 permissive、ksud 加载后守护能否继续操作；这需要在自有测试机/模拟器上运行漏洞引擎，用户确认后才能做。
- 用官方 ksud 3.3.2 做真实 late-load + `allow_shell` 测试，检查守护域/pid、`/proc/modules`、`ksud debug info`；当前 emulator 只有 3.3.1，且未从 app 调用。

## 7A. 真实 app UID / untrusted_app 验证（补测，成功）

2026-12-18 23:16–23:19，emulator-5554。主代理先指定可用现有 app UID 10362；实际尝试与该替代测试如下。

### 7A.1 直接 `su -Z ... 10362 -c app_process` 不能做客户端（不是 socket/SELinux 拒绝）

- UID 10362 对应 `com.omarea.vtools`（targetSdk 30）；`su -Z 'u:r:untrusted_app_30:s0:c106,c257,c512,c768' 10362 -c id` 能正确切到该 UID/域。但把同一个 `app_process` 作为 Java 客户端启动时，在进程进入我们的 main 前就退出：
  `Error changing dalvik-cache ownership : Permission denied` → `RC=134`（Aborted）。
- 把 `ANDROID_DATA` 指向 app 私有可写目录后仍失败：`Error changing dalvik-cache ownership : Operation not permitted`。
- 因而不是“UID 10362 连不上 socket”，而是 `app_process` 作为非 root app 客户端的测试载体不可用；本轮无法把一个任意 Java 客户端注入 `com.omarea.vtools`。
- 按主代理允许的另一条路，构建了**无 Activity、仅 BroadcastReceiver** 的 debuggable test APK；测试 app 由 zygote 启动，拥有真实 app UID 和真实 `untrusted_app_*` 域。被测 daemon 仍是 root/app_process 启动的自家守护。

### 7A.2 测试 app 与结果

测试 APK 只含一个 exported receiver（`LabReceiver`），用 `am broadcast --receiver-foreground` 触发，没有启动 Activity；receiver 内调用 `RootBootstrap.prepare`、`RootDaemonClient.open/ping/exec`。

| 测试 | 包/UID | 真实 SELinux 域 | 结果 |
|---|---|---|---|
| targetSdk 28（与 rootapk 一致） | `com.dsh.selfrootlab` / 10375 | `u:r:untrusted_app_27:s0:c119,c257,c512,c768` | filesystem-only：ping/exec 成功；abstract（删掉 fs socket 后）：ping/exec 成功 |
| targetSdk 30（与 UID 10362 的域对应） | `com.dsh.selfrootlab30` / 10408 | `u:r:untrusted_app_30:s0:c152,c257,c512,c768` | 默认同时监听 fs+abstract：ping/exec 成功；未及逐个隔离两路（时间到） |

targetSdk 28 的流程与证据：

1. `RootBootstrap.prepare(context, null)` 在 app 进程内生成 `<filesDir>/selfroot/{rootdaemon.json,rootd.token,root-wrapper.sh}`；目录和文件均为 `app_data_file:s0:c119,...`（app 的 MCS 类别）。
2. 用现有 shell su 运行生成的 root wrapper（模拟 GhostLock root child；**不是真实 exploit**），日志：
   `started uid=0 transports=filesystem+abstract ... appUid=10375 requirePeerUid=true`；daemon 进程 uid 0、`u:r:ksu:s0`。
3. daemon 创建的 filesystem socket 为 `srw------- 1 u0_a375 u0_a375 u:object_r:app_data_file:s0`（注意：socket 没有 app 的 MCS 类别，与目录/配置不同），mode 600。
4. app 进程（`selinux=u:r:untrusted_app_27:s0:c119,c257,c512,c768`）执行 receiver ping/exec：
   - default 两路监听：`ping={"ok":true,"uid":0,"appUid":10375,"transport":"filesystem+abstract","selinux":"u:r:ksu:s0","enforcing":true,...}`；`exec` 输出 `uid=0(root)... context=u:r:ksu:s0 ... ENF=Enforcing ... ROOT_OK`。
   - 用 root 删除 `rootd.sock`，只留 abstract listener：再 ping/exec 成功（证明 untrusted_app→abstract 成功）。
   - 改成 `allowAbstractFallback=false` 并重启 daemon：日志 `transports=filesystem`，app 进程 ping 返回 `"transport":"filesystem"`，exec 成功（证明 untrusted_app→filesystem 成功）。
5. 在 dmesg/logcat 中检索测试包/域，未看到相关的 `avc: denied` 或 ERROR；只有 MIUI 的安装清理日志。即成功的两路连接没有产生拒绝证据。

补充结论：

- **Q2 的“app 不 root 能不能连接”已在 daemon 为 ksu 域、app 为真实 `untrusted_app_27` / `_30` 时验证为能**；filesystem 与 abstract 都能连，peer UID（SO_PEERCRED）校验也通过（否则 daemon 会拒绝）。
- 这不等于“真实 GhostLock root child 也一定成功”：这些测试的 daemon 是经现有 `su` 启动，处于 `u:r:ksu:s0`；真实 exploit 的 root child 域可能不是 ksu。那种情况下 app→abstract 的 KSU sepolicy allow 不一定成立，filesystem 的 label/域行为也要重新测（但 filesystem 属于 app_data 标签，已证 app 侧可连，且 daemon 仍为 root UID）。
- 本轮没有验证：真实 GhostLock root child（非 su 启动）、ksud late-load 后 daemon 域/权限、项目最终 APK（`com.dsh.perf.root`）的 classpath 启动、`ksud`/模块调用、targetSdk 34 的 generic `untrusted_app` 域。
- 测试完成后已停止 daemon、卸载两个 test APK，清理 app 私有测试目录和 `/data/local/tmp` 临时目录；emulator-5554 上无测试进程/包残留，SELinux 仍 Enforcing；未触碰 127.0.0.1:5555。

## 8. 分阶段落地清单与需要确认的点

1. **多 profile（已完成/由 `reports/multi-profile.md` 负责）**：82 个 GLK1 profile、当前 Xiaomi 14 release 仍支持；运行时精确匹配、校验、拒绝未知。
2. **wrapper + daemon（本轮原型）**：接入 `RootBootstrap.prepare`；GhostRoot 传 wrapper；app 侧 RootBridge fallback 加 daemon。真实 app UID/untrusted_app 连接已在 test APK 中验证（§7A）；仍待验证真实 GhostLock root child 域、ksud 载入后的 daemon 域/权限、SELinux 状态和“KSU 已加载不调用 wrapper”的边界。需要用户确认是否接受无 ksud 时的 permissive 风险。
3. **官方 ksud（下一步）**：用户同意后下载 v3.3.2 `ksud-aarch64-linux-android`，校 SHA-256+大小，落盘 0755；wrapper 已会转发 `late-load` 参数；验证真实 late-load、`--allow-shell`、模块文件系统与 app 连接。这里还要解决“守护域不是 ksu”的可能问题（可能需要在 ksud 之后启动 daemon，而不仅是先启动）。
4. **模块/自定义守护启动**：daemon 作为 root 调用 `ksud module ...`；若决定用 KSU 模块的 late-load 脚本启动守护以进入 ksu 域，必须事先说明会写入模块目录，并做 `ModuleSafety`/用户确认。模块热启动仍需区分“能跑脚本”和“Zygote 需重启”。
5. **可靠性/安全**：考虑 watchdog 或引擎 hook 解决 KSU 已加载后 daemon 死亡无法拉起；补齐模块安全审计；禁止把 root shell 暴露给非本 app；`exec` 输出/日志脱敏；`exec` 超时强杀进程树。用户需要确认的普通事项：触发漏洞、下载/执行 ksud、安装模块、可能重启 Zygote、SELinux permissive 时段。

## 9. 相关源码/参考

- 现有 `reports/ghostlock-direct.md`：LSPrivilege 602 的 root script 顺序、`GHOSTLOCK_KSUD`、KSU 加载与 permissive 结论。
- [KernelSU v3.3.2 release](https://github.com/tiann/KernelSU/releases/tag/v3.3.2)
- [KernelSU late-load PR #3258](https://github.com/tiann/KernelSU/pull/3258)
- [KernelSU allowlist.c](https://github.com/tiann/KernelSU/blob/main/kernel/policy/allowlist.c)
- [KernelSU supercall dispatch.c](https://github.com/tiann/KernelSU/blob/main/kernel/supercall/dispatch.c)
- [KernelSU throne_tracker.c](https://github.com/tiann/KernelSU/blob/main/kernel/manager/throne_tracker.c)
- [KernelSU sepolicy rules.c](https://github.com/tiann/KernelSU/blob/main/kernel/selinux/rules.c)
- [AOSP LocalServerSocket.java](https://github.com/aosp-mirror/platform_frameworks_base/blob/master/core/java/android/net/LocalServerSocket.java)（String 构造器只支持 abstract；FileDescriptor 构造器用于已 bind 的 fd）
- [AOSP LocalSocket.java](https://github.com/aosp-mirror/platform_frameworks_base/blob/master/core/java/android/net/LocalSocket.java)（`getPeerCredentials()` 公开；SO_PEERCRED）
- [Android 安全手册：Unix domain sockets](https://github.com/harshdhamaniya/android-security-handbook/blob/main/24-IPC/README.md)（私有目录里的 filesystem socket；abstract socket 无 ACL，需要 SO_PEERCRED）
