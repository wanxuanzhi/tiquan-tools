# 夜间新增/修改代码只读审查 · 第二轮（0.7.12 目标版本）

时间：2026-12-19（Asia/Shanghai）
范围：01:08 之后改动/新增的 `RootScriptFrame`、`ShellService`/`ShizukuBridge` 结果帧（UserService version 5）、`RootBridge.runRootOnce` 与 `runRoot`、`ModuleInstaller`、`KsudDownloader`、`ModuleStateSnapshot`、`DiagnosticsSummary`、`BootHistory`/首页启动风暴横幅、`ModuleUpdateCheck` 与 `MainActivity` 模块更新检查 UI、以及 `test/module/run.sh`/`test/libs` 是否影响 APK。
方式：只读检查源码、现有测试与构建脚本，并检查了 `out/root.apk` 内容；**未修改源码、未构建/运行测试、未操作设备、未联网下载/安装**。

结论：未发现 P0。发现 1 个 P1（`runRootOnce` 通道选择会把“su 被拒绝/未授权”误当成“命令已执行”，在 shell-only 临时 Root 设备上模块安装直接失败），以及若干 P2；其余重点项明确通过。

---

## P0

未发现确定的致命崩溃、数据破坏或协议不兼容。

---

## P1

### P1-1 `runRootOnce` 以“su 退出码非 -1”判断命令已执行；shell-only 临时 Root 下会跳过可用的 Shizuku 通道，模块安装必失败

位置：
- `src/com/dsh/perf/root/RootBridge.java:172-195`（`runRootOnce`，特别是 174 行）
- `src/com/dsh/perf/root/RootBridge.java:125-136`（`runRootDirect` 返回 su 的退出码）
- `src/com/dsh/perf/root/MainActivity.java:2366-2367`（安装门禁只看 `rootUsable`）
- `src/com/dsh/perf/root/MainActivity.java:2755,2762,2769`（`rootUsable = ok || temp || shellOnly`）
- `src/com/dsh/perf/root/MainActivity.java:686-699`（`shellOnly` 正表示“shell su 可用，但本应用未获 su”，且通常说明已装 Root 管理器）
- `src/com/dsh/perf/root/ModuleInstaller.java:49`（安装走 `runRootOnce`）
- `src/com/dsh/perf/root/MainActivity.java:3356-3361`（自建守护 wrapper 的 `test -x` 也走 `runRootOnce`）

类型：确定的功能缺陷（触发条件正是本功能主要目标场景之一）。

复现/理由：
1. `rootShellOnly` 的定义就是“Shizuku shell 身份能 su，但本应用直接 su 未获授权”；此时 `rootUsable=true`，模块页可读，安装按钮可用。
2. 在这类设备上应用进程调用直接 `su` 通常会出现两种结果：被管理器拒绝后以非 0 退出（如 1/255），或者等待管理器授权框/超时。`runRootDirect` 会把非 0 退出码如实返回（`RootBridge.java:125-136`）。
3. `runRootOnce` 第 174 行只要 `direct.code != -1`（即只要 su 进程真的启动过，不论它是否获授权、是否执行到脚本）就立即返回，不再尝试自建守护和 Shizuku（192-193 行）。于是 `ModuleInstaller` 收到的是“通道退出码 1 / 无标记”，直接提示“未收到 ksud 退出码标记，无法确认安装结果”，或 60 秒后提示“安装超时”，而真正可用的 Shizuku shell su 从未被调用、ksud 也从未执行。
4. 同一个 `RootBridge.runRoot` 在 144 行对非 0 会继续回退，所以同一台设备上“模块列表能刷新”而“模块装不上”，现象更容易误判。`prepareSelfRootWrapper` 里对 `ghostRootKsudPath` 的 `test -x` 也受同一问题影响（只是后果是在无 wrapper 的情况下继续）。
5. 该问题只在“直接 su 存在/可执行但未授权”时出现；若设备根本没有直接 su，`code == -1` 仍会正确回退。由于 `shellOnly` 分支只在 `managerInstalled` 时设置（MainActivity.java:690-699），绝大多数 shell-only 设备都会命中。

最小修复：
- 不要把“su 进程启动过”当作“脚本已执行”。给 `runRootDirect`/`CmdResult` 增加“是否成功进入脚本执行/是否被授权层拒绝”的区分（例如 spawn 失败、授权拒绝、脚本退出码三类），`runRootOnce` 只在“未启动/授权被拒”时回退到守护/Shizuku，在任何脚本可能已执行（含输出、超时）时立即返回、保持“不重放”。
- 或者由调用方传入通道偏好：`MainActivity` 已知 `rootOk`/`rootOwnDaemon`/`rootShellOnly`，在 `!rootOk` 时让安装/校验跳过直接 su，先走自建守护或 Shizuku；`ModuleInstaller.install` 增加对应参数，避免所有调用方都盲试直接 su。
- 补一个通道矩阵的主机/接口级用例：直接 su 不存在、直接 su 拒绝、直接 su 成功但脚本非 0、Shizuku 成功。

---

## P2

### P2-1 模块更新检查在只能比较 `version` 字符串时，把“任意不同”都当作“发现新版本”

位置：`src/com/dsh/perf/root/ModuleUpdateCheck.java:61-71`

理由：当两侧 `versionCode` 不能同时解析为数字时，代码用 `!sv.equalsIgnoreCase(rv)` 判断 `hasUpdate`。远端版本比本地旧（如本地 `2.0`、远端 `1.0`）或只是写法不同（`v1.0` 与 `1.0`、`1.0.0` 与 `1.0`）都会显示“发现新版本（比较依据：version）”。这是更新误报；虽然本工具不下载/安装 zipUrl，但会误导用户去手动下载旧包或重复更新。现有 `ModuleUpdateCheckTest.java:20-22` 反而把“v2.0 与 v1.0 不同即更新”固化为期望。

最小修复：字符串兜底只做“版本不同，无法判断新旧”，不要称“发现新版本”；若要做顺序比较，先解析常见数字段（semver/numeric），不能解析就不下结论。补“远端更旧”“仅前缀不同”的测试。

### P2-2 更新检查会按模块 `updateJson` 请求任意主机，缺少请求前的主机提示/确认，且最坏耗时很长

位置：
- `src/com/dsh/perf/root/MainActivity.java:2110-2145`（从 `module.prop` 取 `updateJson`，`UrlPolicy.isAllowedEndpoint` 通过后直接 `Net.request`）
- `src/com/dsh/perf/root/UrlPolicy.java:16-54`（任意 HTTPS 主机、任意端口，以及本机回环 HTTP 均放行）
- `src/com/dsh/perf/root/Net.java:34-73`（connect/read 各 8 秒，不跟随重定向）
- `src/com/dsh/perf/root/MainActivity.java:2061-2075`（卡片只写“读取已装模块的 updateJson”，未提会联系模块作者/第三方主机）

理由：按钮只需用户点一次，应用就会按模块元数据依次向最多 16 个任意 HTTPS 主机发请求，请求前界面只展示模块名，不展示目标主机，也不给取消/进度；这些请求会暴露本机 IP 与该模块存在。对“只读检查”而言，用户对出站目标的知情不足。每个请求 connect+read 最长约 16 秒，16 个模块加 `ModuleProbe.load` 可能拖到 4 分钟以上，期间界面只显示“正在检查更新…”，没有超时总预算或取消入口（线程在后台，不阻塞 UI，但操作不可中止）。

最小修复：先只解析 `module.prop`、列出各模块的 `updateJson` 主机并在弹窗中让用户确认一次；或至少把“将访问的主机清单”写进卡片/结果，并在非 GitHub 主机上要求确认。给整轮检查加总时限（如 30 秒）与取消标志，逐模块显示进度；回环 HTTP 白名单在更新检查场景可进一步收紧。

### P2-3 旧版 UserService 的失败路径仍被报成“没有可用的 Root 通道”，且无法区分的裸输出会被当作成功

位置：
- `src/com/dsh/perf/root/ShizukuBridge.java:160-167`（旧服务回退：`raw != null` 一律 `CmdResult(0, raw, false)`）
- `src/com/dsh/perf/root/RootBridge.java:192-194, 183`
- `src/com/dsh/perf/root/ModuleInstaller.java:61-67`

理由：
1. 旧版 `ShellService.runRootScript` 只在退出码 0 时返回裸输出、失败返回 `null`（旧契约）。新代码对 `null` 的处理是回到 `runRootOnce` 的 `direct` 结果；在 shell-only 场景下 `direct` 是 `(-1, "没有可用的 su")`，安装界面因此显示“没有可用的 Root 通道（直接 su / 自建守护 / Shizuku shell su 均不可用）”，而实际是旧 Shizuku 服务执行失败，错误仍被丢弃。这是上一轮 P1-1 在旧服务兼容路径上的残留。
2. 任何非 `null` 但无法解析的裸输出都被当作 `code 0` 成功；如果将来新服务返回一个以 `__DSH_ROOT_V2__` 开头但头部损坏/截断的结果，同样会误判成功。虽然当前 Binder 不会截断字符串，但这使协议的“未知结果”安全边界依赖“解析失败必是旧服务”。

最小修复：旧服务回退仅在“确实来自未升级服务”时启用（例如绑定记录/服务版本可知时），或至少对以 `RootScriptFrame.HEAD` 开头却解析失败的输出返回失败/未知而不是成功；旧服务返回 `null` 时单独返回“旧版 Shizuku UserService 未返回结果，可能已失败，请重试/重启 Shizuku 服务”，不要复用直接 su 的“没有可用 su”文案。

### P2-4 `ksudSourceReady()` 仍不验证 `ghostRootKsudPath` 可用性（上一轮 P2-5 修复不完整）

位置：
- `src/com/dsh/perf/root/MainActivity.java:3243-3256`（只判断字符串非空）
- `src/com/dsh/perf/root/MainActivity.java:3423`（`proceedRootEngine` 因此在直接 su 路径上跳过下载提示）
- 对照 `src/com/dsh/perf/root/MainActivity.java:3354-3361`（真正使用前才 `test -x`）

理由：探测到的 `ghostRootKsudPath` 失效（文件被删/管理器升级/权限变化）时，`ksudSourceReady()` 仍返回“当前开机已有的 ksud”，于是 `proceedRootEngine()` 跳过“下载并继续”对话框；随后 `startRootEngine` 线程里 `prepareSelfRootWrapper()` 的 `test -x` 失败并返回 `null`，引擎照常运行，但用户以为自建守护会启用，模块能力实际不可用。修复只加了“用时再校验”，没有修正“先用陈旧判断决定是否提示”的路径。

最小修复：在 `proceedRootEngine`/按钮点击进入后台前对 `ghostRootKsudPath` 做一次 `test -x`（或复用 `prepareSelfRootWrapper` 的校验结果），失效则清空字段并走下载提示；避免在 UI 线程新增阻塞式 root 调用，可先进入后台再显示提示。

### P2-5 `BootHistory.record` 在 `boot_id` 读取失败时会写出错误记录并多算 bootCount

位置：`src/com/dsh/perf/root/BootHistory.java:64-68, 80`

理由：`bootId` 为空时 `newBoot=false`，但代码仍执行 `.putString(KEY_LAST_BOOT, bootId)`，把之前有效的 boot_id 覆盖为空；同时如果 `old.length()==0` 会记一条记录。之后同一开机周期一旦 `boot_id` 又能读（或偶发读取失败一次）：
- 之前有有效 `lastBoot`：读失败这次不会新增记录，但把 `lastBoot` 清空；下次恢复读取时 `newBoot=true`，`derived++` 并再记一条同一开机的记录；
- 首次读失败（已记一条）后再读到有效 boot_id：同样 `newBoot=true`，同一开机出现两条记录。
结果是 `bootCount` 偏大、启动历史重复，可能把首页“启动风暴”阈值提前触发（误报）。目前 `BootHistory.java` 没有对空 `bootId` 跳过写入或保留旧 `lastBoot` 的逻辑。

最小修复：`bootId` 为空时不要写 `KEY_LAST_BOOT`、不要当作新 boot，也不要在没有 boot_id 时新增记录（或至少把空 boot_id 记录标为未知并避免事后补记重复）；补一条空 boot_id 的纯逻辑测试。另可考虑首页横幅只统计“不同 bootId”的记录，而不是仅按条数。

### P2-6 `KsudDownloader` 替换旧 ksud 仍不是原子操作，失败/进程被杀时目标文件可能缺失

位置：`src/com/dsh/perf/root/KsudDownloader.java:75-85`

理由：新文件校验通过后仍先 `target.renameTo(backup)`，再 `tmp.renameTo(target)`。在两次 rename 之间进程被杀死，或 `tmp.renameTo(target)` 失败且 `backup.renameTo(target)` 也失败时，`target` 不存在；旧 ksud 只留在 `.old-*` 文件里，当前代码没有启动恢复逻辑，也没有检查恢复 rename 的返回值。相比上一轮“先删再 rename”缩小了窗口，但“仍可能没有可用 ksud”的问题没有完全消除。

最小修复：同一目录内先尝试 `tmp.renameTo(target)`（多数文件系统可直接覆盖），失败再走备份回滚；若必须备份，记录 `.old-*` 并在下次 `downloadTo`/启动时恢复；回滚失败要给出明确错误并保留备份文件路径，不要静默丢弃。

### P2-7 `RootScriptFrame` 的截断/损坏结果在上层被统一显示为“安装超时”

位置：`src/com/dsh/perf/root/RootScriptFrame.java:54-58`，`src/com/dsh/perf/root/ModuleInstaller.java:55-57`

理由：`LEN` 大于实际正文时返回 `Decoded(-1, true, body)`，即用 `timedOut=true` 表示“帧不确定”；`ModuleInstaller` 看到 `r.timedOut` 便提示“ksud 安装超时；可能在执行模块安装脚本…”。实际可能是 Binder/输出截断或协议损坏，并不一定是超时，文案会误导用户对“正在执行”的判断（虽然“不要重复安装”的保守结论是对的）。

最小修复：`Decoded` 增加独立的 `unknown`/`truncated` 状态（或错误码），调用方对“超时”和“结果无法解码”分别给出文案；都不允许当作成功。

### P2-8 `runRoot` 仍会在非 0 退出后跨通道重放，带副作用的调用方未迁移

位置：`src/com/dsh/perf/root/RootBridge.java:142-166`（144 行），`src/com/dsh/perf/root/HotStartModules.java:214-220`（`activate` 通过 `runRoot` 启动 `HOT_SCRIPT`）

理由：上一轮 P1-1 建议“不要跨通道重放”只在 `ModuleInstaller` 通过 `runRootOnce` 落地；`HotStartModules.activate` 这类会写文件并启动后台脚本的调用仍走 `runRoot`。若直接 su 实际已执行脚本但返回非 0（或启动后的收尾失败），仍可能在守护/Shizuku 通道再执行一次。当前 shell-only 场景下这种回退又正是让 activate 能工作的原因，因此不能简单改成 `runRootOnce`；需要和 P1-1 的通道选择一起处理。

最小修复：统一一个“按已知可用通道执行一次”的入口，调用方传入是否允许重放/可用通道；写操作默认只执行一次，读操作才允许回退。

---

## 明确通过项

1. **RootScriptFrame 编解码**：`RootScriptFrame.java:26-31` 头部含 `RC/TIMEOUT/LEN`，`parse` 对缺失头部、字段、非法数字、`LEN` 越界都拒绝；空成功/失败/超时/正文含换行/截断用例由 `test/module/RootScriptFrameTest.java` 覆盖。通过（截断语义见 P2-7）。
2. **ShellService / ShizukuBridge 新结果帧**：`ShellService.java:55-69` 对新帧同时回传退出码、超时、完整输出；60 秒上限（61 行）与 `ModuleInstaller` 传入的 60000ms 一致。`ShizukuBridge.java:161-162` 正确解析新帧；`UserServiceArgs.version(5)`（193 行）会在旧服务版本不一致时触发 Shizuku 重建服务，新服务端/客户端字段与 AIDL 一致。**旧服务成功路径兼容通过**（残留失败路径见 P2-3）。
3. **ModuleInstaller 超时与标记缺失语义**：`ModuleInstaller.java:55-68` 先判 `timedOut`，再判 `MODULE_INSTALL_NO_KSUD`，最后才解析 `MODULE_INSTALL_RC=`；拿不到标记时返回“无法确认结果，不要立即重复安装”，不会误报成功；成功文案（75 行）也不再声称“模块已安装”。通过（通道选择见 P1-1，旧服务见 P2-3）。
4. **ModuleStateSnapshot 版本比较**：`ModuleStateSnapshot.java:153-160` 使用 `normVersion`（去空白+小写）比较；快照有版本而当前为空或不同均跳过；`ModuleStateSnapshotTest.java:52-67` 覆盖“当前为空跳过”和空白/大小写归一。通过。
5. **DiagnosticsSummary 去除 su 探测**：`DiagnosticsSummary.java:58` 明确“未主动触发”，模块段（96 行）不再调用 `ModuleProbe`，全文件不引用 `RootBridge`/`AppInventory`；仅进行 `ShizukuBridge` 状态读取和本机 `RootDaemonClient` socket 检查（不启动 su、不触发管理器授权框）。通过。
6. **BootHistory 派生计数修复 / 启动风暴横幅**：`BootHistory.java:65-67` 首次 `derived=1`、仅在 `newBoot && old.length()>0` 时递增，修复了上一轮首次多算 1；`BootStorm.java:44-58` 窗口与阈值逻辑及“仅提醒、非诊断”“墙上时钟可能漏报/误报”文案一致；`MainActivity.java:762-776` 横幅仅在 `hasDeviceAuth()` 且 `suspected` 时渲染，不触网/不调用 su。通过（空 boot_id 见 P2-5）。
7. **KsudDownloader 域名/HTTPS/校验**：`KsudDownloader.java:203-220` 只允许五个精确 GitHub 域、强制 `https`、端口仅 443/-1；重定向逐跳校验（148-165）；大小上限、SHA-256、`Content-Length` 无关的流式校验、失败删 `.part` 均正确（140-200）。通过（替换窗口见 P2-6）。
8. **模块更新检查 UI 线程与行为**：`MainActivity.java:2077-2191` 在独立线程执行模块读取/网络请求，最终回 `runOnUiThread`；只读取 `updateJson` 小 JSON，不下载 `zipUrl`、不安装、不修改模块、无后台轮询；`moduleUpdateBusy` 在回调中复位；`changelog` 仅作文本显示。通过（误报见 P2-1，隐私/耗时见 P2-2）。
9. **test/libs JSON jar 不会进入 APK**：`build.sh:12` 的 `javac` 只编译 `src/com/dsh/perf/root/*.java` 与 AIDL 生成类，classpath 只有 Android jar 和 `libs/shizuku-*.jar`；`build.sh:14-17` 的 D8 输入只含 `out/classes` 与 shizuku jar；`build.sh:19` 的 aapt 只打包 `res` 与 `assets`。`test/module/run.sh:10-21` 仅把 `test/libs/json-20240303.jar` 用于测试编译/运行 classpath。实际检查 `out/root.apk`（01:25 构建）文件列表无任何 `json-*.jar` 或 `test/` 条目，`classes.dex` 之外无额外 jar。通过。
10. **旧审查中已修项回归确认**：`/data/local/tmp/ksud` 已从探测与安装候选移除（`MainActivity.java:3111-3125`、`ModuleInstaller.java:38-47`）；`DiagnosticsSummary` 不再主动 su；下载域名/HTTPS 已收紧；模块恢复忙标志/中途撤销授权/失败计数（`MainActivity.java:1970-2010`）与旧备份回退文案（`1940-1950`、`2025-2027`）已处理；`ModuleInstaller` 安装成功提示已改为需核对。以上不重复展开。

---

## 验证缺口

- 本次按要求只读，未执行 `test/module/run.sh`、`build.sh` 或真机/模拟器验证；上述结论来自静态路径分析。
- 没有覆盖 `runRootOnce` 通道选择（直接 su 拒绝/不存在/成功）的自动化用例，P1-1 很容易回归。
- `ModuleUpdateCheckTest` 目前只验证“字符串版本不同=更新”，没有覆盖远端更旧/仅前缀不同；建议随 P2-1 修复一起补。
- `BootHistory` 的空 `boot_id`、`ShizukuBridge` 旧服务失败路径没有单元测试。
