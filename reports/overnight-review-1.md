# 夜间新增代码只读审查（0.7.7）

时间：2026-12-19（Asia/Shanghai）
范围：`ModuleInstaller`、`ModuleStateSnapshot`、`KsudDownloader`、`DiagnosticsSummary`、**BootStorm**、`BootHistory`/`BootRecord` 扩展、`MainActivity` 的模块备份/恢复与引擎重复运行防护、`probeSuperEngine` 的 root ksud 探测、`ToolboxActivity` 的相关入口。
方式：只读检查源码与现有测试，**未修改源码、未构建/运行测试、未操作设备**。因此以下结论来自代码路径分析；复现条件按代码可达路径给出。

结论：未发现 P0 级确定缺陷。P1 两项（模块安装失败路径、`/data/local/tmp/ksud` 信任边界），P2 若干（版本门禁、诊断摘要的 su 探测与文案、引擎防护 fail-open、恢复并发、ksud 路径陈旧、下载域名约束等）。

---

## P0

未发现会导致必然崩溃、无确认重置数据或必然变砖的问题。

---

## P1

### P1-1 `ModuleInstaller` 的失败路径会丢失 ksud 退出码/输出，且 `RootBridge.runRoot` 可能重放安装脚本

位置：
- `src/com/dsh/perf/root/ModuleInstaller.java:50-69`
- `src/com/dsh/perf/root/RootBridge.java:142-166`
- `src/com/dsh/perf/root/ShellService.java:56-61`

类型：确定缺陷（在 Shizuku shell-root 通道上；直接 su 通道的失败重放依赖同时存在第二条通道）。

复现/理由：
1. `ModuleInstaller.install()` 通过 `RootBridge.runRoot(script, 120000)` 执行带 `MODULE_INSTALL_RC=` 标记的脚本。脚本在 ksud 非零退出时仍会 echo 标记并 `exit $?`。
2. 当设备只有 Shizuku shell-root（本应用最常见的临时 Root 场景）时：`ShellService.runRootScript()` 只在 `r.ok()`（即退出码为 0）时返回输出，非零退出或超时一律返回 `null`（`ShellService.java:56-61`）。随后 `RootBridge.runRoot()` 返回最初 `runRootDirect()` 的结果（通常是 `-1, "没有可用的 su"`），而不是把标记交回调用方（`RootBridge.java:142-166`）。
3. 结果是：ksud 返回非零时，`parseExitMarker()` 拿不到标记，`effectiveCode` 落到 `r.code == -1`，界面显示“安装失败（ksud 退出码 -1）：没有可用的 su”，而不是真实的 ksud 错误；`MODULE_INSTALL_NO_KSUD` 分支也永远不会在这条路径上出现。ksud 输出（如“ZIP 无效/安装脚本失败”）同时被丢弃。
4. `ShellService` 还把超时强制截到 60 秒（`Math.min(timeoutMs, 60000)`），与 `ModuleInstaller` 传入的 120 秒不一致。模块安装脚本运行超过 60 秒时会被当作“没有可用的 su”；若 ksud 子进程在父进程被销毁后继续运行，还可能出现“界面报失败、模块实际已装上”，诱导用户重复安装。
5. 另一条通道问题：`RootBridge.runRoot()` 在直接 su 返回**非零**时不会把该结果视为最终结果，而会继续尝试自建守护和 Shizuku（`RootBridge.java:142-166`）。如果直接 su 已执行过 `ksud module install` 但 ksud 失败，且守护/Shizuku 也可用，同一安装脚本会在另一通道再执行一次。对模块安装这种非幂等操作，可能重复跑 `install.sh` 或留下半安装状态。

最小修复建议：
- 让 Shizuku 通道回传“退出码 + 输出”而不是用 `ok()` 丢结果；至少修改 `IShellService.runRootScript` 的契约，使非零退出也返回输出/标记，超时明确标记为超时。
- `ModuleInstaller` 只执行一次脚本：不要让 `runRoot()` 在非零退出时跨通道重放；可增加不重放的执行入口，或由调用方按通道分别执行并在拿到真实退出码后停止。
- 统一超时（Shizuku 内部上限不要低于外层，或外层按 60 秒处理并提示）；缺少 `MODULE_INSTALL_RC=` 标记时返回“无法确定结果”，不要直接采用通道默认退出码。
- 把 `MODULE_INSTALL_NO_KSUD` 分支改为基于可控的标记/结果对象，而不是依赖被丢弃的 stdout。

### P1-2 root ksud 探测把 `/data/local/tmp/ksud` 当作可信可执行文件，绕过固定 SHA/大小校验

位置：
- `src/com/dsh/perf/root/MainActivity.java:2918-2927`（`findRootKsudPath`）
- `src/com/dsh/perf/root/MainActivity.java:2881, 2905`（写入 `ghostRootKsudPath`）
- `src/com/dsh/perf/root/MainActivity.java:3060-3062, 3161-3165`（`ksudSourceReady` / `prepareSelfRootWrapper` 直接使用该路径）
- `src/com/dsh/perf/root/ModuleInstaller.java:48`（安装候选同样包含该路径）

类型：确定的设计缺陷；利用前提是能写 `/data/local/tmp`（通常需要 shell/ADB，普通第三方应用默认不可写，故不是“任意应用可触发”）。

复现/理由：
- 探测脚本把 `/data/adb/ksud`、`/data/adb/ksu/bin/ksud`、`/data/local/tmp/ksud` 一视同仁，只检查 `-x`，返回第一个存在项（`MainActivity.java:2920-2927`）。随后 `prepareSelfRootWrapper()` 把该文件交给 `RootBootstrap.prepare()`，最终由 GhostLock root child 以 root 身份执行；`ModuleInstaller` 也会优先选择它作为安装用 ksud。
- `/data/local/tmp` 是 shell 可写目录，不是 root 管理的固定安装位置；这里的文件没有大小/SHA-256/属主检查。任何能写该目录的本地进程都可投放同名程序，使应用在用户毫不知情时以 root 执行它。当前下载校验（`KsudDownloader`）的信任模型因此被旁路。
- 代码注释写的是“/data/adb 的 ksud”，实际多探了 `/data/local/tmp/ksud`；README 也只承诺“管理器 libksud.so / 已校验官方下载 / 当前开机已有的 ksud（如 /data/adb/ksud）”。
- 同一函数还接受输出中任意以 `/data/` 开头且不含空格的路径，未限定为三个已知路径。

最小修复建议：
- 从 `findRootKsudPath()` 和 `ModuleInstaller` 候选中移除 `/data/local/tmp/ksud`，或仅在所有可信来源都没有时要求用户在弹窗中明确确认这个具体路径。
- 对非固定路径的现有 ksud，至少以 root 校验属主/权限（root:root、非 group/world writable、位于 `/data/adb` 下）或对内容计算 SHA-256 与固定值比较；`KsudDownloader` 校验通过的官方文件继续作为唯一免确认路径。
- 输出解析只接受白名单路径，而不是任意 `/data/` 行。

---

## P2

### P2-1 模块恢复的“版本已变化则跳过”在版本字符串为空时失效

位置：`src/com/dsh/perf/root/ModuleStateSnapshot.java:153-158`

类型：确定逻辑缺陷（触发需要模块的 `version` 为空）。

复现/理由：
- 条件写成 `e.version.length() > 0 && cur.version.length() > 0 && !equals(...)`。只要快照或当前任一侧的版本为空，就不做版本检查。因此“备份有版本 1.0、当前模块版本字段被清空/读取为空”时仍会写入开关；这与对话框承诺的“版本已变化的模块会跳过”不一致。旧版快照（无版本）继续放行是文档允许的，但“快照有版本、当前为空”应当保守跳过。
- 另外 `normVersion()` 已实现但未用于比较；仅大小写/空白差异会直接跳过，虽保守但会造成“版本未变却跳过”的误报。

最小修复建议：`e.version` 非空而 `cur.version` 为空时也跳过，并显示“当前版本未知”；比较时使用已有的 `normVersion()`（或明确说明大小写敏感）。为这两条路径补一个纯 JVM 用例。

### P2-2 诊断摘要仍会主动触发 su，且无 Root 时把“未读取到模块”显示成“为空”

位置：
- `src/com/dsh/perf/root/DiagnosticsSummary.java:60, 104-110`
- `src/com/dsh/perf/root/ModuleProbe.java:35-48`
- `src/com/dsh/perf/root/RootBridge.java:142, 168-173`

类型：风险（是否弹授权框取决于管理器/ROM 行为）+ 确定的误导文案。

复现/理由：
- 摘要确实移除了 `AppInventory.list()`，不会触发“读取已安装应用信息”弹窗；但仍调用 `RootBridge.isRootAvailable()`（内部执行直接 `su id`，超时 20 秒），随后无条件调用 `ModuleProbe.load()`，后者对每个已列出的模块再走 `RootBridge.runRoot()`（又包含直接 su）。在已安装 KernelSU/Magisk 但本应用未被授权、或授权被拒绝的设备上，可能弹出 Root 管理器授权框，或让摘要收集被多个 su 超时拖到很久；这与“只读、本机、可快速复制”的定位冲突。
- 当没有 Root 时，`ModuleProbe.load()` 得到空模块列表并返回“没有读到已安装模块”，摘要继续输出“模块列表：为空”。用户会以为设备上没有模块，而不是“当前无 Root 通道，未读取”。`DiagnosticsSummary` 的 `Root / 通道` 段虽显示直接 su=false，但模块段的文案仍会造成误读。

最小修复建议：
- 摘要中不要主动发起 su 探测；复用最近一次探测出的 Root/Shizuku 状态（作为参数传入），完全不可读时明确输出“未读取（未主动触发授权）”。
- 无 Root 通道时跳过 `ModuleProbe.load()`，输出“当前没有可用的 Root/Shizuku 通道，模块状态未读取；如已授权可通过模块页查看”。
- 可另外记录“上次检测时间”避免摘要越权触发。

### P2-3 同 boot 重复运行防护在 boot_id 读取失败时 fail-open

位置：
- `src/com/dsh/perf/root/MainActivity.java:1631-1645`（`engineLedgerBegin`）
- `src/com/dsh/perf/root/MainActivity.java:3214-3219`（`currentBootEngineAttempts`）
- `src/com/dsh/perf/root/MainActivity.java:3183-3186`（防护判断）

类型：确定的 fail-open 代码路径，触发条件少见（`/proc/sys/kernel/random/boot_id` 读空）。

复现/理由：
- `currentBootEngineAttempts()` 在 `boot.length() == 0` 时直接返回 0；`engineLedgerBegin()` 在 boot 为空时也把 attempts 归零。只要 boot_id 读取持续失败，每次运行都显示为“本次开机第 1 次”，`attempts > 0` 的高风险确认框永远不会出现；此时只有 `alreadyRoot` 还能触发提示。
- 这使新增的“同 boot 重复运行需确认”保护依赖一个未被兜底的文件读取结果。现有失败语义没有提示，且账本中的尝试次数被静默重置。

最小修复建议：boot_id 为空时不要重置 attempts；把 `engine_boot=""` 视为“未知当前 boot”，在 `engine_attempts > 0` 时仍弹出高风险确认，并在账本中标记 boot=未知。可把最后一次成功读取的 boot_id 作为兜底，只有确认 boot 变化才清零。

### P2-4 模块恢复在后台写 disable 标记时没有忙标志，且中途不复查授权

位置：
- `src/com/dsh/perf/root/MainActivity.java:1938-1968`（恢复线程）
- 对照 `src/com/dsh/perf/root/MainActivity.java:2635-2660`（普通切换会设置 `modulesLoading` 并阻止重复操作）

类型：并发风险，不是必然 bug。

复现/理由：
- 恢复线程在 `AlertDialog` 点击“恢复 N 个”后直接启动，没有设置 `modulesLoading` 或单独的 `restoreBusy` 标志，也没有像普通切换那样渲染“正在写入…”。恢复期间页面上的模块切换按钮仍可操作，或用户可以再次打开恢复对话框再点一次；多个线程可能按各自的旧快照交错写 `disable`，最终状态取决于调度顺序。
- 循环内没有再次检查 `hasDeviceAuth()`/`authEpoch`；如果用户在恢复过程中撤销本机授权（或切换设备/epoch），写入仍会继续，直到最后 UI 回调才发现 epoch 不一致并静默丢弃结果。写入本身已完成。
- 恢复结果只数成功次数，不区分哪些模块失败，也没有重读校验；在并发场景下 toast 的“已恢复 X 个”可能与实际列表不符（之后 `loadModulesAsync()` 只是刷新显示）。

最小修复建议：恢复开始前设置与其他模块写操作共用的 busy 标志并禁用按钮/render 加载态；循环前或每组写入前检查 `alive() && hasDeviceAuth() && epoch == authEpoch`；结束后再重读模块列表校验，失败项在 toast/结果中列出。

### P2-5 `ghostRootKsudPath` 可能陈旧，`ksudSourceReady()` 不验证文件仍可用

位置：
- `src/com/dsh/perf/root/MainActivity.java:3050-3062`、`3149-3166`、`2918-2927`

类型：风险（需要探测后文件被移除/不可执行）。

复现/理由：
- `ghostRootKsudPath` 来自一次 root 探测，保存在内存。`ksudSourceReady()` 只判断字符串非空就返回“已有 ksud”，没有再次检查文件存在/可执行（管理器路径则用 `new File(mgr).isFile()` 检查过）。`prepareSelfRootWrapper()` 随后也直接信任该路径。
- 若文件在探测后被删除、被管理器升级替换路径或权限变化，`proceedRootEngine()` 会因此跳过“下载并继续”的提示，真正运行时 `prepareSelfRootWrapper()` 可能返回 null，引擎在没有自建守护/模块能力的情况下静默运行，用户不会得到“ksud 不可用”的明确反馈。
- 该路径也不参与 SHA 校验（见 P1-2）。

最小修复建议：在 `ksudSourceReady()` 和 `prepareSelfRootWrapper()` 使用前，以 root 执行一次 `test -x <path>`（或对可读来源重新计算固定 SHA）并确认属于允许的固定路径；失效时清空字段并回退到下载提示。

### P2-6 下载域名白名单比“只访问 GitHub 官方地址”的表述更宽，且未强制 HTTPS

位置：`src/com/dsh/perf/root/KsudDownloader.java:139-156, 194-207`

类型：风险/约束不一致，未发现可利用到非 GitHub 域的实际路径。

复现/理由：
- `isAllowedHost()` 除了 `github.com`、`api.github.com`、几个固定资产域外，还允许任意 `*.githubusercontent.com` 子域；同时没有检查 `URL.getProtocol()` 必须为 `https`，也没检查端口。`https://github.com` 到 `http://github.com` 的重定向会被接受（虽然 GitHub 实际不会这样发）。这与 README/注释中“只访问 GitHub 官方域名/HTTPS”的严格承诺不完全一致。
- `downloadAndVerify()` 在同一 URL 上记录 SHA 和大小，并有重定向上限 5 次，SHA 校验失败会删除临时文件，这部分实现是正确的。

最小修复建议：将白名单收敛为实际需要的精确域名（`github.com`、`api.github.com`、`release-assets.githubusercontent.com`，如确需 `objects.githubusercontent.com` 再显式列出）；在 `isAllowedHost()` 或请求前要求 `https` 且端口为默认 443。这样可继续跟随官方 API 资产重定向，不引入第三方镜像。

### P2-7 下载替换先删旧 ksud 再 rename，失败时旧文件已丢失

位置：`src/com/dsh/perf/root/KsudDownloader.java:71-84`

类型：低概率风险。

复现/理由：
- 新文件已通过临时文件校验后，先 `target.delete()`，再 `tmp.renameTo(target)`。若删除成功而 rename 失败（同目录下较少见，但如文件系统错误、目标被占用、SELinux 拒绝等），会留下“没有可用 ksud”的状态；而旧版本原本是可用的。之后进程被杀死也会在 rename 前留下同样结果。
- `tmp.renameTo(target)` 在同一文件系统上通常可以原子覆盖已有文件；显式先删没有必要。

最小修复建议：保留 `.part` 文件并直接尝试 rename 覆盖；若担心 Java `renameTo` 的平台差异，可先 rename 到同目录另一个名字再原子替换，失败时回滚并保留旧文件；确保任何异常路径都不删除已校验的旧 ksud。

### P2-8 启动历史的两处小问题：派生 bootCount 首次多算 1；风暴分析完全依赖墙上时钟

位置：
- `src/com/dsh/perf/root/BootHistory.java:63-67`
- `src/com/dsh/perf/root/BootStorm.java:44-49`

类型：确定的边界问题（首次 off-by-one）；时间窗口问题是风险。

复现/理由：
- 当 `Settings.Global` 的 `boot_count` 不可用（`-1`）时，首次记录：`derived` 初值 0 -> 被设为 1 -> 因 `newBoot` 再 ++ 得到 2，第一条记录显示 bootCount=2，后续依次比真实值大 1。若 `boot_count` 可用则不影响。
- 风暴窗口用 `System.currentTimeMillis()` 的 wall time 判断最近 20 分钟。开机后 NTP/用户改时间导致时钟跳变时，记录可能落到窗口外（被静默忽略），或刚记录的时间在未来 60 秒外被忽略；不会崩溃，但会漏报或误报。`recordsText()` 也只按 wall time 显示，不处理未来时间。
- 构建指纹变化判断比较的是窗口内所有相邻非空指纹，文案“相邻成功启动的构建指纹不同”基本吻合；如果只关心相邻记录，当前逻辑在有指纹缺失时会有边界差异，属于提示精度问题。

最小修复建议：派生计数首次置为 1 再在 `newBoot` 时递增（或初始化基准确认）；对 bootCount 缺失的情况注明“估算”。风暴窗口可记录单调时钟 `elapsedRealtime` 和墙上时间的组合，至少在时钟跳变时提示“时间基准变化，结果可能不准”。

### P2-9 旧格式回退与界面状态可能不一致

位置：
- `src/com/dsh/perf/root/MainActivity.java:1896-1901`（v2 解析失败即回退 legacy）
- `src/com/dsh/perf/root/MainActivity.java:1980-1986`（卡片依据时间戳而非可解析内容显示“v2”）

类型：风险/文案与行为不一致。

复现/理由：
- 卡片只要 `MODULE_BACKUP_V2_AT > 0` 就显示“上次手工模块开关快照…（v2）”，不检查 `module_state_backup_v2` 内容是否能被 `parse()` 解析。若 v2 文本损坏而旧 key 仍有内容，点击恢复时 `parse()` 返回 null，代码**静默回退到 legacy**；对话框虽然会标“旧格式备份”，但卡片此前一直告诉用户这是 v2 手工快照，且旧 key 可能是旧版自动快照，恢复对象与用户预期不符。
- 旧 key 从未迁移到 v2，也没有在 v2 成功写入后清除；这使上述回退长期存在。

最小修复建议：卡片显示前先验证 v2 文本可解析；v2 解析失败时报错并让用户明确选择是否恢复旧格式备份，不要自动回退。手工备份并成功解析后，可保留旧 key 但加“已弃用”标记，或在恢复界面列出两份备份的来源/时间供选择。

### P2-10 模块安装成功只以 ksud 退出码 0 判定，没有回读模块列表

位置：`src/com/dsh/perf/root/ModuleInstaller.java:59-71`、`src/com/dsh/perf/root/MainActivity.java:2179-2202`

类型：风险（不是确定 bug）。

理由：`ksud module install` 退出 0 后被直接显示为“模块已安装”，随后才异步 `loadModulesAsync()` 刷新列表；没有检查模块目录是否真的出现、版本是否匹配、是否被 `remove` 标记。若 ksud 版本差异导致“返回 0 但未安装/部分安装”，用户会先看到成功提示再在列表中看不到模块。安装脚本本身也可能需要重启才生效，不能仅以目录缺失断定失败，但至少应在结果中说明“退出码 0，未核验安装结果”，或在刷新后补充列举新出现的模块。

最小修复建议：安装成功后等待/轮询一次模块列表，显示“新发现模块 id/未发现新模块”；把“安装脚本已执行”和“模块已出现在列表”分开表述。

---

## 仅作风险提示，不是确定 bug 的补充

- `ModuleInstaller` 在 Activity 销毁后仍会跑完安装线程并调用 `deletePendingModuleZip()`；安装本身不停，只是 UI 回调会被 `!alive()` 丢弃。若用户恰好退出页面，可能不知道安装是否完成，可接受但建议保留通知或日志。
- `DiagnosticsSummary` 在 `DeviceInfo.collect()` 中读取系统属性/指纹，可能包含可识别设备的信息；摘要已声明仅本地生成并提醒分享前检查，属于隐私提示而非缺陷。
- `BootReceiver` 同时监听 `LOCKED_BOOT_COMPLETED` 但没有 `directBootAware`，该广播在解锁前通常不会送达，实际记录主要靠 `BOOT_COMPLETED`/打开 Activity；不影响普通启动记录，但“尽早记录”的预期可能落空。
- `findRootKsudPath()` 只检查 `r.code == 0`；若 root 通道走 Shizuku，脚本成功时会返回 0，但如果脚本被 signal 杀死或探针超时，正确返回空串。现有逻辑没有发现崩溃点。

## 验证缺口

现有纯 JVM 测试只覆盖了 `ModuleStateSnapshot` 与 `BootStorm`（`test/module/ModuleStateSnapshotTest.java`、`test/module/BootStormTest.java`）。本次审查未发现针对以下新增逻辑的自动化用例：
- `ModuleInstaller.parseExitMarker/buildInstallScript` 与失败通道行为；
- `KsudDownloader.resolveApiAssetUrl/downloadAndVerify` 的域名/重定向/SHA 边界；
- `MainActivity` 的同 boot 防护、`findRootKsudPath`、`ksudSourceReady`；
- `DiagnosticsSummary` 无 Root/无权限时的输出与是否会发起 su。

建议至少为第一个（纯字符串解析）和同 boot 防护补纯 JVM 测试；Shizuku 通道的退出码保留需要主机或接口级测试，否则 P1-1 很容易回归。
