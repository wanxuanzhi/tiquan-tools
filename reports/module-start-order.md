# 模块启动顺序与 HotStartModules 安全热启动调研

2026-12-18；只读调研，未操作/重启手机，未改源码。依据本地快照、已保存 ZIP、现有 `HotStartModules` 源码与上游文档；**本地最新模块快照为 2026-12-12**，设备当前状态可能已变，最终仍应运行时只读检测。

## 5 行摘要

1. 快照内已装四个 KSU 模块：zygisksu（module.prop 写 Zygisk Next 1.5.3，但 `late-load.sh`、`zygisk-ptrace64`、`zygiskd64 --workdir /data/system_de/nyazygisk` 与状态串表明实际更接近 KriZygisk/NyaZygisk）、zygisk_vector（Vector v2.2）、KernelSU-Tuner（v3.6.0）、FreePPS（v1.7.0）；**没有名为“签证模块”的已装模块**。
2. 当前开机正确依赖顺序：KernelSU late-load/su 已在线 → **zygisksu**（`late-load.sh`）→【屏障：热重启 Zygote，等新 Zygote 含 zygisk】→ **zygisk_vector**（在 init mount namespace 起 vectord）→【屏障：Vector 注入 system_server】→ HyperCeiler/主题认证等 Xposed 模块 → **KernelSU-Tuner** → **FreePPS**。
3. “签证模块”来自需求里的“小米主题签证/认证模块”，若它确实要求冷重启，**当前 boot 不能“先执行”它**（会丢临时 root），只能排在列表最前并标“需冷重启/BLOCKED”；若它是主题商店 Xposed 插件，则应在 Vector 之后启用 scope 并 force-stop `com.android.thememanager`。
4. KernelSU 不给模块排序（源码按 `read_dir` 顺序执行、`module.prop` 无依赖字段）；不要重跑 `ksud late-load` 或批量 `service.sh`。必须由 App 的固定依赖图和分离的 root 脚本逐步执行、逐步回读。
5. 当前开机入口：zygisksu=`late-load.sh`；zygisk_vector=init namespace 启动 vectord（**不要**直接跑它的 `service.sh` 当启动器）；KernelSU-Tuner=`service.sh` 或 `bin/tuner.sh apply`（initrc 不可用，**不要**重跑 `post-fs-data.sh`）；FreePPS=`service.sh`（等 boot_completed+解锁，用 `pidof FreePPS` 防双开；`action.sh` 只是切换，不是启动）。

## 1. 现场清单与身份核对

- [snapshot/快照.md](</root/workspace/snapshot/快照.md>)（2026-12-12）列出的四个模块；[临时root状态.txt](</root/workspace/backup/full-2026-12-06/04-临时root/临时root状态.txt>) 给出 Vector `v2.2 (3080-88f8e1fa)`、zygisksu 名称/版本 `Zygisk Next 1.5.3 (880-22a1bf5)`，但进程是 `zygisk-ptrace64`/`zygiskd64`。`ps` 里 zygiskd64 的 `--workdir /data/system_de/nyazygisk` 及 module.prop description 中的 “KriZygisk · Monitor · Zygote” 与 [KriZygisk](https://github.com/krilikd-factory/KriZygisk) 的安装/状态风格一致；官方 [Zygisk Next 1.5.3](https://github.com/Dr-TSNG/ZygiskNext) ZIP（本地 [ZygiskNext.zip](</root/workspace/rootkit/ZygiskNext.zip>)）**没有** `late-load.sh`，而 [KriZygisk.zip](</root/workspace/rootkit/KriZygisk.zip>) 有 `late-load.sh`+`hotinstall.sh`。结论：**已装 zygisksu 很可能是 KriZygisk 系实现，只是 module.prop 仍保留 ZN 1.5.3 元数据**；Hook 逻辑和后续更新必须以实际文件/进程为准，不能写死“Zygisk Next”。
- [KernelSU-Tuner 本地模块](</root/workspace/ktuner/mod/README.md>) 为 v3.6.0（上游最新已是 v3.6.2）；[FreePPS 本地模块](</root/workspace/FreePPS_zip/mod/service.sh>) 为 v1.7.0。
- 需求文档 [调频-新版需求-原话存档.md](</root/workspace/调频-新版需求-原话存档.md>) 提到“超级快充模块、通过小米主题签证/认证的模块”，但本地没有该主题模块的目录/ZIP/进程。**“签证模块”不是已装模块，无法凭名字确定 type/入口/依赖**（见 §4）。
- “签证”也可能只是口述时把 “Zygisk 模块”说成了“签证模块”。按上下文，本次把 “需重启系统”的签证模块默认当作待分类项；若是笔误，顺序中的 zygisksu 就是第一启动项。
- 已装 zygisksu 运行时进程同时有 `zygisk-ptrace64` 与 `zygiskd64` 才算完整；现有 `HotStartModules.inspect()` 检查了这两个，但**没有检查当前 Zygote 是否已真正注入**，也**没有检查 vectord 的 mount namespace / system_server bridge**，这是“看起来在跑但实际不可用”的主要盲点。

## 2. 依赖图与启动顺序（当前开机，可执行）

```text
前置：KernelSU late-load 已加载、su 可用、模块 enabled、无 update/remove 待处理
  │
  ├─ 冷启动组（当前 boot 不执行，只在下次冷重启生效）
  │    · “签证/主题认证”若需冷重启：排最前显示但 BLOCKED
  │    · preinit / initrc / system overlay 类
  │
  ├─ Phase 30  zygisksu
  │     入口：setsid nohup sh /data/adb/modules/zygisksu/late-load.sh
  │     完成：zygisk-ptrace64 与 zygiskd64 都在
  │
  ├─ Phase 35  【屏障】热重启 Zygote
  │     动作：setprop ctl.restart zygote（或 kill -9 zygote64）；等待新 PID
  │     完成：新 zygote 的 /proc/<pid>/maps 含 zygisk；system_server 也重启
  │     副作用：App 被杀、无线调试端口可能变，必须分离脚本运行
  │
  ├─ Phase 50  zygisk_vector
  │     入口：init namespace 启 vectord（详见 §3；不是直接执行模块 service.sh）
  │     完成：vectord 在 init ns；日志出现注入 system_server / bridge 行
  │
  ├─ Phase 60  【屏障】system_server 注入完成
  │     Vector daemon 会自行重启 system_server；等待新 system_server 与日志
  │
  ├─ Phase 70  Xposed 应用模块
  │     HyperCeiler 等：Vector 启用 + 设置 scope + force-stop 目标 App
  │     “签证/主题认证”若是 theme manager 的 Xposed 插件，在此层，不在最前
  │
  └─ Phase 80  独立用户态模块（彼此无硬依赖）
        KernelSU-Tuner（service.sh / tuner.sh apply）
        FreePPS（等 boot_completed + 解锁后 service.sh，pidof 防双开）
```

为什么是这个顺序（事实依据）：

- zygisksu 是 Zygote 注入提供者，必须先于任何 Zygisk 模块生效；KernelSU 文档正常启动流程把 Zygisk 的 ptrace 监控放在 post-fs-data、hook Zygote 放在 service。本机临时 root 已验证以 `late-load.sh` + Zygote 重启达到同等顺序（[本机热重启方案](</root/workspace/临时root-LSPosed-热重启方案.md>)）。
- Vector 是 Zygisk Xposed 框架，README 明确要求先有 Zygisk 再重启；本机方案在 Zygote 被注入后启动 vectord，vectord 再重启/注入 system_server，之后 HyperCeiler 才能在日志中出现加载（同上）。
- KernelSU-Tuner 与 FreePPS 都不依赖 Zygote，只依赖 root/配置/系统就绪；FreePPS 的 `service.sh` 还会等待 `sys.boot_completed=1` 和 `/sdcard` 解锁，所以放到系统稳定之后最稳。**两者之间没有代码依赖**；“Tuner 先、FreePPS 后”是固定展示顺序/部署习惯（两者都会接触充电/功耗节点），需实机验证，不应写成硬依赖。
- 这里的“重启系统”应明确为 **Zygote/system_server 热重启**，不是冷重启；本机方案 2026-12-13 已验证不冷重启时 uptime 连续、su 保留。若用户的“签证模块”确实要冷重启，则顺序必须切换为独立的外层流程，见 §4。

**KernelSU 本身不提供顺序**：[module.rs](https://github.com/tiann/KernelSU/blob/main/userspace/ksud/src/module.rs) 的 `foreach_module` 用 `std::fs::read_dir` 遍历，`exec_stage_script` 按该顺序执行，无依赖/优先级字段；`init_event.rs` 只保证阶段顺序（post-fs-data → post-mount → service → boot-completed），不保证同阶段模块相互顺序。文档也说明 late_start service 是非阻塞、并行。故“模块按启动顺序排列”必须由应用维护依赖图；模块 ID/文件名都不代表依赖。

## 3. 各模块当前开机入口与幂等/回读

### zygisksu（当前实际实现疑为 KriZygisk）

- 入口（当前 boot，本机已验证）：`setsid nohup sh /data/adb/modules/zygisksu/late-load.sh >/data/local/tmp/... 2>&1 &`，随后屏障重启 Zygote；完成条件 `pidof zygisk-ptrace64` 且 `pidof zygiskd64`，新 Zygote 的 maps 含 zygisk。
- 前置：模块启用、`late-load.sh` 存在；确认没有第二个 Zygisk 提供者（LSPosed 的 `zygisk_lsposed`、KriZygisk、ZygiskNext、NyaZygisk 互斥，安装脚本会互相 disable/替换）。
- 幂等：若 ptrace+daemon 两个进程都在、且**当前** Zygote maps 已含 zygisk，跳过 late-load 与 Zygote 重启；若只有进程但注入缺失，只做一次 Zygote 重启；若只有进程之一，先补齐再判断。不要让“启动 zygsik”总是无条件 `ctl.restart zygote`。
- 注意：纯 Zygisk Next 1.5.3 ZIP **没有** `late-load.sh` 且进程名不同；若安装包被替换成该版本，当前入口会失效，需要新适配。普通开机的 `post-fs-data.sh`/`service.sh` 不是当前 boot 入口（阶段已过），`action.sh` 只是 diagnostics/报告，不是启动器。KriZygisk 的 `customize.sh` 在 `KSU_LATE_LOAD=1` 的全新安装时才请求 hot install；有旧目录的升级会保留旧 monitor/daemon，等 userspace 重启才切换新版本，故升级后必须再走一次 Zygote 屏障或明确拒绝“已生效”。

### 【屏障】Zygote 重启

- 入口：只能放在分离的 root 脚本中执行（`setprop ctl.restart zygote`，或本机方案允许 `kill -9 zygote64` 由 init 拉起）。App 进程在重启期间会被杀；不能用 `runRoot` 的返回值代表成功。
- 回读：记录旧 zygote64 PID；等待出现新的 PID（排除旧 PID）；检查 `/proc/<new>/maps` 含 zygisk；等待新 system_server（PID 变化）；`sys.boot_completed` 在重启后可能短暂残留，不能单独当依据，应结合新 system_server/UI 或 Vector 日志；确认 `su -c id` 仍是 `u:r:ksu:s0`（本机经验）。不要以固定 `sleep 20` + `am start` 当作成功。
- 幂等/失败：每 boot 每个 plan 只允许一次重启；若等待超时，停止后续依赖步骤并报告“需人工恢复/冷重启”，不要自动反复重启 Zygote。软重启（`ksud soft-reboot`）在有 Zygisk Next 的社区报告里可能卡死，本机采用定向 Zygote 重启，优先沿用本机已验证路径。

### zygisk_vector

- 入口（当前 boot，本机已验证）：**不要**直接跑 `/data/adb/modules/zygisk_vector/service.sh`（它用 `unshare -m` 建立自己的 namespace，正常开机时是 service 阶段用的，当前临时 root 下无法保证注入到 system_server）；应在 Zygote 重启后，用新 Zygote 的环境变量，在 **init mount namespace** 启动 vectord：

```sh
ZPID=$(pidof zygote64 | awk '{print $1}')
BOOTCP=$(cat /proc/$ZPID/environ | tr '\0' '\n' | grep '^BOOTCLASSPATH=' | head -1)
DEX2OAT=$(cat /proc/$ZPID/environ | tr '\0' '\n' | grep '^DEX2OATBOOTCLASSPATH=' | head -1)
rm -f /data/adb/lspd/monitor /data/adb/lspd/lock
setsid nsenter -t 1 -m -- /system/bin/sh -c "
  cd /data/adb/modules/zygisk_vector
  export $BOOTCP
  export $DEX2OAT
  exec /system/bin/app_process -Djava.class.path=/data/adb/modules/zygisk_vector/daemon.apk \
       -Xnoimage-dex2oat /system/bin --nice-name=vectord org.matrix.vector.daemon.VectorDaemon
" </dev/null >/dev/null 2>&1 &
```

- 完成回读：`pidof vectord`；`/proc/<vectord>/ns/mnt` 与 `/proc/1/ns/mnt` inode 相同；`/data/adb/lspd/log/verbose_*.log` 出现 bridge / `Injected Vector framework into system_server`，并出现新 system_server；`/data/adb/lspd/log/modules_*.log` 出现目标模块（如 HyperCeiler）加载。只看到 PID 不算成功。
- 幂等：vectord 已存在且 namespace 正确、verbose 日志对本轮 system_server 已有注入记录 → 跳过；若 PID 存在但 ns 不匹配（可能是之前 late-load 的 service 阶段错误启动的残留）、或日志属于旧 system_server，只结束该 vectord（按 PID/cmdline 验证）后重启；**不要**让 App 自己直接杀 system_server，交给 daemon 的注入流程。
- 不要同时装 LSPosed `zygisk_lsposed` 与 Vector：Vector 安装会 disable LSPosed；两者只能选一。
- `action.sh` 只是打开管理器/报告入口，不是启动器（Vector 上游）。

### HyperCeiler / 主题认证（若为 Xposed）

- HyperCeiler 是 APK（`com.sevtinge.hyperceiler`），不是 KSU 模块，没有 `late-load.sh`；在 Vector 注入完成后，确认已 enable、scope 包含目标包，再 `am force-stop` 目标 App；system_server scope 由 Vector 注入/重启完成。不要把它排到 Vector 之前。
- “主题签证/认证模块”目前不在快照内；社区同类主题破解多为针对 `com.android.thememanager` 的 Xposed/LSPosed 插件（非 KSU 模块）。若它是此类，应排 Phase 70：Vector 启用、scope、force-stop 主题商店；若它自身是 system overlay/Magisk 启动脚本，则属于 §4 冷启动组。

### KernelSU-Tuner

- 入口：`/data/adb/modules/KernelSU-Tuner/service.sh` 是当前 boot 的官方兜底入口：读取 `/data/adb/ksu_tuner/config.conf`，若本 boot 的 `.applied.<boot_id>` 不存在则执行预设，然后按配置启动 autopilot/guard/appwatch/display/wipeshield/watchdog；也可用 `bin/tuner.sh apply <profile|powersave|balanced|performance|gaming>` 强制应用当前预设。`bin/init-apply.sh` 是 initrc 用的，late-load 模式下 initrc 不注入，**不应依赖**；`action.sh` 是用户功能切换（自动/守护/应用追踪/预设切换），不是启动器；`post-fs-data.sh`/`boot-completed.sh` 也不应由 HotStart 调起（`post-fs-data.sh` 会累加 bootfail，三次触发安全保护并写 `disable`；还会重置 `.applied.*`，属于危险副作用）。
- 回读：`config.conf` 中 `LAST_APPLY` 更新、`.applied.<bootid>` 标记、`tuner.log` 出现成功记录；`pidof`/PID 文件（`autopilot.pid`、`guard.pid`、`appwatch.pid`、`watchdog.pid`、`shield.pid`）存活检查；`bin/tuner.sh status` 查看状态。`tuner.sh` 的 `apply` 有 `.lock`，但最多等待 12 秒后仍继续，不是严格互斥，App 需自己加互斥锁。
- 幂等：`service.sh` 以 boot_id 标记避免重复应用，守护自身用 PID 文件防重复；重复调用前检查 PID/标记。若用户刚在 WebUI 改了配置而 `.applied` 已存在，`service.sh` 不会重新 apply，应显式调用 `tuner.sh apply`。Tuner 不依赖 Zygote，可排在系统稳定后；与 FreePPS 无硬依赖。

### FreePPS

- 入口：`/data/adb/modules/FreePPS/service.sh`。它会等待 `sys.boot_completed=1` 和 `/sdcard/Android` 已解锁后，`nohup` 启动 `bin/FreePPS` daemon；当前 boot 热启动应在系统解锁后调用，并防双开。**没有 PID 文件/锁**，启动前必须 `pidof FreePPS` 检查，不能重复执行。`action.sh` 仅切换 `/data/adb/modules/FreePPS/free`（PPS 锁定/暂停），不是启动器，也不应作为“启动成功”的入口。
- 回读：`pidof FreePPS`；日志（debug 模式下的 `FreePPS.log`/logcat tag `FreePPS:V`）；`free` 开关值；最终真正解锁 PPS 还需插充电器验证协议（进程存活≠PPS 已解锁）。`customize.sh` 可能询问安装配套 App，服务本身不依赖该 App。
- 前置：模块启用、小米系充电栈；无 Zygote 依赖。先 root，再等 boot_completed/解锁；建议排在 Zygote/Vector 屏障之后，避免框架多次重启期间做出无意义状态。

### 其他已见 ZIP / 非模块脚本

- LSPosed.zip：与 Vector 互斥；当前已装 Vector，不应启动 LSPosed。ZygiskNext.zip 与 KriZygisk.zip 同 ID `zygisksu`，实际胜出者看安装顺序和文件；**不可仅凭 module.prop 名称判断**。
- `/data/adb/service.d/90-charge-unlock.sh` 等是通用脚本，不是模块，不在模块依赖图中；需在 root 就绪后单独检查/处理（本机 root-restore 曾手动执行）。不要把它们混进 KSU 模块顺序。

## 4. “签证模块”怎么办

1. 当前快照没有它；需求原文是“通过小米主题签证/认证的模块”，未提供 ZIP/module.prop/日志。**必须先用该模块的实际文件判定类型**，不能凭标题猜。
2. 若它需要**冷重启**（system overlay、system.prop 覆盖需重挂、initrc/preinit、Magisk 安装器要求 reboot）：
   - 它不能进入当前 boot 的 HotStart 可执行计划；冷重启会清除 late-load 内核模块与临时 root。
   - 检修面板可按用户要求把它排在**最前**，但状态必须是“需冷重启（BLOCKED）”，不能在热启动计划里先执行它。若真要在下次开机用它，外层必须是“冷重启 → 重新获取临时 root（GhostLock/LSPrivilege 等）→ `ksud late-load` → 再运行本 HotStart 链”，这属于另一套流程，当前 HotStartModules 不应自动触发。
   - 若用户坚持“签证模块先、其他模块后”，应理解为“列表/说明顺序”，而不是同一次开机内的执行顺序；否则与“临时 root 保留”矛盾，需要产品层确认。
3. 若它是主题商店的 Xposed Hook（社区常见形态）：排在 Vector 之后，启用模块 scope，force-stop `com.android.thememanager`（及必要目标），无需冷重启；它的“重启系统”可能只是重启主题商店/SystemUI/作用域，需要按它的 README 验证。
4. 若它只是 UI 配置/属性脚本，可参考 Tuner/FreePPS 归入用户态阶段；但仍需它自己的入口与回读，不能套用别人的 `service.sh`。

## 5. 对 HotStartModules 的 API / 脚本建议

现状（截至本次读取 [HotStartModules.java](/root/workspace/rootapk/src/com/dsh/perf/root/HotStartModules.java)）：只有 zygisksu+Vector 的硬编码 `activate()`；逻辑是“只要两者未同时运行，就先启动 late-load（仅在 ptrace 不存在时）、然后无条件重启 Zygote、启动 vectord、sleep 3 回调”，没有逐步骤状态、没有 Zygote maps/ns/bridge 回读、没有 Tuner/FreePPS，也没有“已注入但只缺 Vector”的幂等分支。建议改为：

### 5.1 数据模型

```json
{
  "version": 1,
  "boot_id": "…",
  "steps": [
    {"id":"zygisksu","phase":30,"kind":"module","entry":"late-load.sh",
     "depends":["root_ready"],"barrier":"zygote_restart","timeout_ms":30000},
    {"id":"zygisk_vector","phase":50,"kind":"module","entry":"vector_daemon_initns",
     "depends":["zygisksu","zygote_injected"],"barrier":"system_server_injected","timeout_ms":90000},
    {"id":"HyperCeiler","phase":70,"kind":"xposed_apk","entry":"enable_scope_force_stop",
     "depends":["system_server_injected"],"optional":true},
    {"id":"KernelSU-Tuner","phase":80,"kind":"userspace","entry":"service.sh|tuner.sh apply",
     "depends":["root_ready","system_stable"],"optional":true},
    {"id":"FreePPS","phase":80,"kind":"userspace","entry":"service.sh",
     "depends":["boot_completed","user_unlocked","system_stable"],"optional":true}
  ],
  "cold_boot_only": ["签证/主题认证（待定）","preinit/initrc/overlay 模块"]
}
```

- `depends` 只表达真实依赖；Tuner/FreePPS 不互相依赖，phase 只做稳定展示顺序（建议 Tuner 在前）。冷启动组排序最前但 `executable=false`。
- 建议 Java API（保持 `HotStartModules` 现有 package 内部使用即可）：`static Plan plan()`、`static State inspect()`（增加 `bootId`、`zygotePid`、`zygoteInjected`、`systemServerPid`、`vectorNamespaceOk`、`vectorInjected`、Tuner/FreePPS 状态）、`static Run start(Plan plan, List<String> confirmedStepIds)`、`static RunState state()`、`static StepResult await(String stepId, long timeoutMs)`、`static String logTail(String stepId)`。当前 `activate()` 可保留为 `start(fullPlan, ...)` 的兼容包装，但内部必须改为步骤化。

### 5.2 分离的 root 执行器与步骤幂等

- App 只负责生成计划、用户确认、轮询状态；真正执行放在分离的 root 脚本（`setsid`，写 `/data/local/tmp/dsh_hotstart/`），因为 Zygote/system_server 重启会杀 App，App 内同步 `runRoot` 无法跨屏障回读。
- 状态文件建议 `/data/local/tmp/dsh_hotstart/state.jsonl`（append-only 或原子 rename；每步：`boot_id/module_id/versionCode/step/status/evidence/pid/timestamp`）＋每步独立日志；锁用 `mkdir`（原子）+ PID/boot_id，单实例，启动前清陈旧锁需验证进程已死。
- 每步固定为 `PENDING → RUNNING → OK/SKIPPED/FAILED/BLOCKED`，执行前先 `inspect`，若完成证据已成立则 `SKIPPED`；失败立即停后续依赖步骤。`boot_id` 变化或模块 versionCode 变化则使旧状态失效；Zygote 重启但 boot_id 不变，已完成步骤仍有效，避免再次重启。
- 每步成功以**证据**为准，不以退出码为准：
  - zygsik：两个进程存在 + 当前 Zygote maps 含 zygisk；
  - Zygote：新 zygote PID + maps；随后新 system_server；
  - Vector：vectord 存在 + init ns inode 相同 + verbose log 的注入记录 + modules log；
  - Tuner：标记/PID 文件/`LAST_APPLY`/日志；
  - FreePPS：`pidof FreePPS` + 日志；真实 PPS 需充电测试，App 应标“进程已启动，协议待验证”。
- 独立模块可提供“仅单独修复”按钮；但整条链的屏障和依赖必须按图执行。**不要**允许用户把界面顺序当作执行顺序；如果用户勾选“签证模块先”，应显示“需冷重启，当前无法执行”，而不是把它放到 zygsik 前面运行。

### 5.3 脚本适配器

- 适配器名称固定（`zygisksu_start`、`zygote_restart_wait`、`vector_start_initns`、`tuner_apply`、`freepps_service` 等），从白名单模块 ID 映射，绝不能从 `module.prop`/用户输入动态取脚本路径执行。
- `zygisksu_start`：只在“两个进程不全/当前 Zygote 未注入”时调用；`zygote_restart_wait` 仅执行一次并等待新 PID/maps；`vector_start_initns` 用新 Zygote 环境变量与 `nsenter -t 1 -m`，成功后等待日志，不要固定 `sleep 3`。
- Tuner 的 `service.sh` 与 `tuner.sh apply` 分开处理；不调用 `post-fs-data.sh`/`boot-completed.sh`/`action.sh`；FreePPS 只调用 `service.sh`，先 `pidof`；`action.sh` 只在用户想切换 PPS 状态时单独调用。
- 完成判定后再启动 App 界面：不要用固定 `(sleep 20; am start ...)`；由执行器等待新 system_server 和 Vector 注入完成（必要时等新 system_server 上的 `sys.boot_completed` 稳定）后，再触发 UI；App 重开只需读状态。
- 失败/回滚：Zygote 重启失败不自动重试、不自动冷重启；Tuner 可用 `tuner.sh revert` 回滚（用户确认），Zygisk/Xposed 的停用/卸载需 `disable`/`remove` 标记并在下次 boot/热重启后生效；当前 boot 不能承诺立即撤销已注入 Hook。

## 6. 社区最佳实践（与本机证据）

- 本机已验证的 [临时root-LSPosed-热重启方案.md](</root/workspace/临时root-LSPosed-热重启方案.md>) 是当前设备最权威的顺序：启动 Zygisk late-load 守护 → 热重启 Zygote → 在 init namespace 启动 vectord → 等 system_server 注入 → 验证模块加载；[rootkit/fix_lspd.sh](</root/workspace/rootkit/fix_lspd.sh>) 和社区 [mi_nobl_root](https://github.com/mrdong916/mi_nobl_root) 的脚本也同样遵循“重新注入 Zygisk → Zygote/框架重启 → 起 lspd/框架 daemon → 等 bridge”的顺序。
- 共同实践：loop 等待新 PID、boot_completed、bridge 日志，带超时；`setsid`/`nohup` 分离 daemon；`nsenter -t 1 -m` 进入 init namespace；清理旧 `lspd/monitor`、`lspd/lock`；核对 Zygote maps 与 `modules_*.log`；不把“进程存在”当成功；不直接跑 Vector 自带 service.sh。
- 没有官方“模块依赖/启动顺序”机制；KernelSU 的阶段顺序不能替代模块内依赖。应用要自己维护 manifest，并以运行时检查为依据。

## 7. 不建议承诺/需要产品决定

- “签证模块”若需冷重启，**不能在当前开机先运行它后再热重启其他模块**；请产品确认其真实类型，或提供 ZIP/module.prop。若它必须冷重启，需额外设计“重启→重新获取临时 root→late-load→HotStart”的外层流程，当前 HotStart 不自动做。
- 不保证任何 Zygisk/Xposed 模块无需 Zygote/system_server 重启；不保证 Zygote 热重启在所有设备/版本安全（社区存在软重启/Zygote 重启卡死报告）；不保证重启后临时 root 仍在；不保证所有模块免冷重启。
- 不自动执行未知模块的 `service.sh`/`action.sh`；不自动从模块内抓取脚本；不自动重复 Zygote 重启；不承诺回滚即时生效。当前 [HotStartModules.java](/root/workspace/rootapk/src/com/dsh/perf/root/HotStartModules.java) 的固定顺序/固定等待应替换为上述状态机后再开放更多模块。

## 来源

- [KernelSU 模块指南（中文）](https://kernelsu.org/zh_CN/guide/module.html)、[PR #3258 late-load](https://github.com/tiann/KernelSU/pull/3258)、[PR #3901 hot install](https://github.com/tiann/KernelSU/pull/3901)、[ksud 源码](https://github.com/tiann/KernelSU/tree/main/userspace/ksud/src)（init_event.rs、module.rs、late_load.rs、hot_install.rs）
- [本机热重启方案](</root/workspace/临时root-LSPosed-热重启方案.md>)、[本机快照](</root/workspace/snapshot/快照.md>)、[临时root状态.txt](</root/workspace/backup/full-2026-12-06/04-临时root/临时root状态.txt>)、[ps_full.txt](</root/workspace/snapshot/ps_full.txt>)
- [KriZygisk](https://github.com/krilikd-factory/KriZygisk)、[NyaZygisk](https://github.com/HSSkyBoy/NyaZygisk)、[Zygisk Next](https://github.com/Dr-TSNG/ZygiskNext)、[Vector](https://github.com/JingMatrix/Vector)、[HyperCeiler](https://github.com/rechronorain/hyperceiler)
- [KernelSU-Tuner](https://github.com/ylh440104/KernelSU-Tuner)、[FreePPS](https://github.com/Seyud/FreePPS)、[FreePPS service.sh](https://github.com/Seyud/FreePPS/blob/main/module/service.sh)、[mi_nobl_root fix_lspd.sh](https://github.com/mrdong916/mi_nobl_root/blob/main/fix_lspd.sh)
- 本机 `rootkit` 保存的 [ZygiskNext.zip](</root/workspace/rootkit/ZygiskNext.zip>)、[KriZygisk.zip](</root/workspace/rootkit/KriZygisk.zip>)、[KernelSU-Tuner.zip](</root/workspace/rootkit/KernelSU-Tuner.zip>) 与 [FreePPS 模块](</root/workspace/FreePPS_zip/mod/service.sh>)、[KernelSU-Tuner 模块](</root/workspace/ktuner/mod/service.sh>)；[需求原话](</root/workspace/调频-新版需求-原话存档.md>) 中“小米主题签证/认证模块”线索。
