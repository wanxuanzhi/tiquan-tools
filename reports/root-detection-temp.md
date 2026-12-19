# 临时 Root 检测调查报告

- 时间：2026-12-18 22:30–22:45（Asia/Shanghai）
- 设备：Xiaomi 14（houji / 23127PN0CC），Android 16，内核 `6.1.138-android14-11-g0c3d559bcd85-ab14529422`
- 对象：`com.dsh.perf.root`（versionCode 5 / 0.5.0，UID 10369）
- 方式：`adb -s 127.0.0.1:5555` 只读检查；必要的 `su -c` 只读查看。未点 UI、未运行漏洞引擎、未重启 zygote/设备、未修改源码，未写/删手机文件（本报告除外）。本机没有 Root 管理器包，调查中没有触发管理器授权框。

## 结论

1. 当前是 **KernelSU 3.3.1 的临时 Root**：由 GhostLock/LSPrivilege 外部流程在本次开机后 late-load 内核模块加载；只有 shell（uid 2000）被放行，普通 app UID 10369 未授权，而且 app 根本看不到 `su`。没有 KernelSU/APatch/Magisk 等管理器包。
2. **app 显示“未检测到 Root”的直接原因**：`RootBridge.isRootAvailable()` 以 app UID 执行 `su -c id`。KernelSU 对未授权 UID 把 `su` 路径隐藏为 ENOENT，app 连进程都启动不了（不是管理器弹窗拒绝）；因此 `isRootAvailable()` 返回 false。`HotStartModules.inspect()` 和 `probeSuperEngine()` 也都走同一个 `RootBridge.runRoot()`，同样失败。
3. **Shizuku 已安装、正在以 shell(2000) 运行，且 `com.dsh.perf.root` 已被授权**（Shizuku 配置 flags=2 且运行时权限 granted）。Shizuku 通道是当前无需管理器授权即可核验 shell 级 Root 的现成路径。
4. 纯 app 无 Shizuku/无 su 授权时，**无法可靠识别这个临时 Root**：app 域读不到 `/proc/modules`（SELinux 拒绝），看不到 `/system/bin/su`（KernelSU 按 UID 隐藏），读不到 `/data/adb`。app 能读到的只有包列表、`/proc/uptime`、`/proc/stat`、`boot_id` 和自身私有文件；目前 app 私有目录里没有任何引擎运行标记。
5. 可落地的区分方案：**Shizuku shell 只读探测（不调用 su 也能看 /proc/modules、临时工具日志/进程、su 可见性）+ 管理器/临时工具包识别 + app 自己按 boot_id 持久化的“本次开机上次检测结果”**；只有这三类证据合并，才能可靠区分“完全 Root / 仅本次开机临时 Root / 无 Root”。本次 Root 应标记为“临时 Root（本次开机）”，不是“无 Root”。

---

## 1. 当前 Root 形态

### 1.1 时间线：root 是开机后才出现的

```
$ adb -s 127.0.0.1:5555 shell 'grep btime /proc/stat; cat /proc/uptime; date "+%F %T"'
btime 1797587480                 # => 2026-12-18 17:51:20
17069.83 74864.82                # uptime
2026-12-18 22:36:13
$ grep -E '^[0-9]+ \(ghostleaf_01234\)' /proc/816/stat | awk '{print $22}'
9853                             # 开机后 98.53s => 约 17:52:59
$ stat -c '%n %y' /system/bin/su /data/local/tmp/.ghostlock_ksu.log
/system/bin/su 2026-12-18 17:53:11.958999965 +0800
/data/local/tmp/.ghostlock_ksu.log 2026-12-18 17:53:13.410999965 +0800
```

- 当前开机约 17:51:20；临时 root 进程在开机后约 98 秒出现，su 与 GhostLock KSU 日志在 17:53 才更新。
- `/data/local/tmp/.ghostlock_ksu.log` 显示 root script 以 uid 0 执行，并调用 `/data/local/tmp/ksud` 做 `late-load --kmi android14-6.1`。
- `/data/adb/service.d` 中没有 `late-load`/`ksud`/`kernelsu`/`insmod` 相关脚本，`/data/adb/post-fs-data.d` 不存在；`lsprivilege` 进程存在，但未发现 `keeproot.sh` 进程在跑。结论：**没有发现开机自动加载 KernelSU 的机制**，重启后当前临时 root 不会自动保留（未真的重启验证，按只读证据判断）。

### 1.2 su 与授权

```
$ adb ... shell 'id'
uid=2000(shell) ...
$ adb ... shell 'su -c id'
uid=0(root) gid=0(root) groups=0(root) context=u:r:ksu:s0
$ adb ... shell 'su --version'
3.3.1:KernelSU
$ adb ... shell 'su -c "/data/adb/ksud -V"'
ksud 3.3.1 (uapi: 5)
$ adb ... shell 'cat /proc/modules | head -1'
kernelsu 225280 1 - Live 0x0000000000000000 (O)
```

- KernelSU 模块已加载，shell（2000）被 `--allow-shell` 放行；`su` 是 KernelSU 的虚拟 su，实际重定向到 `/data/adb/ksud`（dmesg 有 `newfstatat su->ksud!`、`faccessat su->ksud!`、`sys_execve su found`）。`/system/bin` 的 readdir 不出现 su，但按路径访问会被内核钩子接管。
- app UID 10369 下：

```
$ /data/adb/ksu/bin/busybox setuidgid 10369 sh -c 'command -v su; /system/bin/su -c id'
sh: /system/bin/su: inaccessible or not found
$ /data/adb/ksu/bin/busybox setuidgid 10369 ls -l /system/bin/su
ls: /system/bin/su: No such file or directory
```

- `/data/adb/ksu` 下没有 `.allowlist`（`find /data/adb -maxdepth 3 -name '*allowlist*'` 为空）；当前只依靠 late-load 的 `--allow-shell` 放行 shell。app UID 不在授权范围，且 su 路径隐藏，所以 app 不仅“授权被拒”，而是“看不到 su 可执行文件”。
- 这与既有报告结论一致：allow_shell 只允许 uid 2000，普通 app UID 需要管理器授权或 allowlist 条目。
- 其他公开信号：`/system/xbin/su`、`/vendor/bin/su`、`/data/local/tmp/su`、`/data/adb/ksu/bin/su` 均不存在（只有 `/system/bin/su` 这个虚拟路径）；`getprop` 中没有任何 `kernelsu`/`ksu`/`apatch`/`magisk`/`shizuku` 的 Root 专属属性；`/sys/module/kernelsu/parameters` 在 shell 下也不可见。因此本机不能靠属性或 sysfs 识别 Root，必须看 su 路径/`/proc/modules`/进程/日志。

### 1.3 管理器包与相关包

`pm list packages` 共 503 个包，第三方 138 个。候选名全部查过：

```
$ pm list packages | grep -iE 'kernelsu|ksu|apatch|sukisu|magisk|shizuku|sui|ghost|nova|fina|root|weishu|rikka|bmax|resukisu|rifsxd|stella'
package:com.ghostlock.app
package:com.larus.nova          # 只是 Nova AI，不是 SukiSU Nova
package:com.dsh.perf.root
package:moe.shizuku.privileged.api
```

逐包确认：

```
absent me.weishu.kernelsu
absent me.weishu.kernelsu.pr
absent com.sukisu.ultra
absent com.sukisu.nova
absent com.resukisu.resukisu
absent org.bakasu.bakasu
absent com.kowx712.supermanager
absent me.bmax.apatch
absent com.topjohnwu.magisk
```

- 另外第三方列表里还有 `com.ghostlock.app`（1.2，602，临时 root 工具）、`dev.ririxi.bunnylock`（2.2.2，另一个临时 root 工具）、`org.matrix.vector.manager`（2.2，Zygisk Vector 管理器，不是 KernelSU/APatch/Magisk 管理器），以及 `moe.shizuku.privileged.api`（13.6.0.r1086）。
- `find /data/app -name libksud.so -o -name libapd.so` 返回空：没有任何已安装包的 nativeLibraryDir 提供 KernelSU/APatch 管理器库（SukiSU Nova 的随机名 ksud 也未见）。
- 结论：**没有标准 Root 管理器；存在 GhostLock 和 BunnyLock 两个临时 Root 工具**。不排除有随机包名的管理器，但本机没有管理器进程/授权弹窗来源，且 app UID 没有任何授权证据。

### 1.4 /data/adb 与临时 root 痕迹（root 视角）

```
$ su -c 'ls -la /data/adb'
drwx------  krizygisk
drwxrwxrwx  ksu
drwx------  ksu_tuner
-rwxr-xr-x  ksud
drwx------  lspd
drwxr-xr-x  modules
drwxr-xr-x  modules_update
drwx------  perfweb
drwxr-xr-x  service.d
...
$ su -c 'ls -la /data/adb/ksu'
bin/ lib/ log/ module_configs/        # 无 .allowlist
$ su -c 'ls -la /data/adb/modules'
FreePPS  KernelSU-Tuner  zygisk_vector  zygisksu
```

- `/data/adb` 是持久目录（12-05/12-11/12-13 创建），所以它存在**不等于当前开机 Root 生效**；不能作为“完全 Root”的单独证据。
- `/data/adb/ksud`、`/data/adb/ksu/bin/*` 的修改时间为 17:53（本次开机后），与 late-load 时间吻合。
- `/data/local/tmp` 的临时 root 痕迹（shell 可读，app 不可读）：

```
$ ls -la /data/local/tmp | grep -E 'ghostlock|ksud|lsp2|keeproot|bunnylock'
-rw-r--r-- root  .ghostlock_ksu.log        (805 B, 17:53)
-rw-r--r-- root  .ghostlock_iomem
-rwxr-xr-x shell .ghostlock_root.sh         (17:52)
-rwxr-xr-x shell ksud                       (427 B wrapper)
-rwxr-xr-x shell ksud.real                  (6,402,736 B, KernelSU 3.3.1)
-rwxr-xr-x shell keeproot.sh                (存在，未发现进程在跑)
-rw------- root  .ghostlock_policy.*        (600，root 可读)
```

`/data/local/tmp/ksud`（当前 427 B wrapper）内容关键行：

```sh
B=/data/local/tmp/ksud.real
"$B" late-load --kmi android14-6.1 --allow-shell >> "$L" 2>&1
```

`.ghostlock_ksu.log` 关键内容：

```
[*] root script start uid=0 euid=0
[*] ksud=/data/local/tmp/ksud mod=kernelsu
[*] late-load --kmi android14-6.1
/data/local/tmp/ksud[12]: can't create /data/local/tmp/wrap.log: Permission denied
...
```

日志中的 wrap.log 权限报错是 wrapper 自身写日志失败；KSU 模块最终已在本机加载（`/proc/modules` 与 su 3.3.1 均可证）。

进程：

```
shell  816    1   lsprivilege --load-prebuilt-profile /data/local/tmp/profile.bin
root   7645   1   zygisk-ptrace64 monitor
root   7656   7645 zygiskd64 --workdir /data/system_de/nyazygisk
shell  27074  1   shizuku_server
```

- `lsprivilege --load-prebuilt-profile /data/local/tmp/profile.bin`（进程名 `ghostleaf_01234`，uid 2000，无 seccomp）是当前 GhostLock/LSPrivilege 提权进程；它本身就是临时 root 的强痕迹。
- zygiskd/zygisk-ptrace 表明模块在当前开机生效；临时 root 消失后这些进程也不会在重启后自动出现（没有 boot 加载器）。

### 1.5 Shizuku 状态与授权

```
$ dumpsys package moe.shizuku.privileged.api | grep -E 'versionName|versionCode'
versionCode=1086
versionName=13.6.0.r1086.2650830c
$ ps -A -o USER,PID,PPID,NAME,ARGS | grep shizuku
u0_a364  6264   9247 moe.shizuku.privileged.api
shell    27074  1    shizuku_server
$ su -c 'grep -E "Name|Uid" /proc/27074/status'
Name: shizuku_server
Uid: 2000 2000 2000 2000
```

授权记录 `/data/user_de/0/com.android.shell/shizuku.json`（2026-12-18 21:39:19，731 B）中与目标 app 相关的一条：

```json
{"uid":10369,"flags":2,"packages":["com.dsh.perf.root"]}
```

- Shizuku 源码里 `ConfigManager.FLAG_ALLOWED = 1 << 1 = 2`，`flags=2` 即 **允许**；`ShizukuConfigManager` 会读取这个 JSON 并持久化。
- 同时 `dumpsys package com.dsh.perf.root` 显示运行时权限 `moe.shizuku.manager.permission.API_V23: granted=true`。
- 结论：**com.dsh.perf.root 当前已获得 Shizuku 授权**。Shizuku 服务以 uid 2000（ADB 模式）运行，与 adb shell 同 UID；本机 adb shell 的 `su` 可用，因此 Shizuku UserService 可用于核验 shell 级 Root（前提是 UserService 绑定成功；本次调查没有通过 Shizuku API 真正发起调用）。
- 注意：Shizuku 本身不是 root；无 root 设备也能启动它。只有“Shizuku 授权 + 以 shell 执行看到的 Root 证据”才有意义。

---

## 2. app 实际能读到什么

### 2.1 验证方法说明

无法直接向 `com.dsh.perf.root` 进程注入命令，因此用了三条只读旁证：

1. 当前 DSH 宿主机本身运行在 **untrusted_app_27** 域的真实 Android app 进程里（`/proc/self/attr/current` = `u:r:untrusted_app_27:s0:c97,c257,c512,c768`），其 `/proc`、`/system` 视图能代表普通 app 的 SELinux 限制；
2. 用 root 的 busybox `setuidgid 10369` 模拟目标 UID 的 DAC 行为；
3. 用 root 读 `/proc/<app pid>/root/...`，检查 app 的挂载命名空间里有哪些文件（注意：这是 root 视角，不代表 app 读得到）。

目标 app 当前进程：`u0_a369 14078 9247 com.dsh.perf.root`，SELinux 域 `u:r:untrusted_app_27:s0:c113,c257,c512,c768`。

### 2.2 逐项结果

| 信号 | app 域结果 | 证据/备注 |
|---|---|---|
| `/system/bin/su`（stat/exec） | **ENOENT**，看不到 | KernelSU 对非授权 UID 隐藏；app 视角 `File.exists()` 为 false，exec 失败。实测：uid 10369 `ls` → No such file；`su -c id` 里执行 → `inaccessible or not found`。挂载命名空间内部（root 视角）确实有虚拟 su，但 app UID 取不到。 |
| `/proc/modules` | **Permission denied** | DSH app 的 untrusted_app_27 进程 `head /proc/modules` → `Permission denied`。SELinux 标签为 `u:object_r:proc_modules:s0`。uid 10369 在 ksu 域下虽然能读，但那不能代表 app 域。 |
| `/proc/uptime` | 可读 | app 域 `cat /proc/uptime` 成功。 |
| `/proc/stat`（btime 等） | 可读 | app 域 `grep btime /proc/stat` 成功。 |
| `/proc/sys/kernel/random/boot_id` | 可读 | app 域 `cat` 成功；可作为“本次开机”标记。 |
| `/proc/sys/kernel/osrelease` | Permission denied | 需要改用 `System.getProperty("os.version")` 或 `uname` 数据（GhostRoot 已用 os.version）。 |
| `/data/adb` | **不可读** | uid 10369 访问 → Permission denied；DAC 700 root。 |
| `/data/local/tmp` 已知路径 | app 不可依赖；shell 可读 | 作为 app 域旁证的 DSH app 的 proot 视图不含 `/data/local/tmp`；该目录标签为 `shell_data_file`，启动脚本/日志是 shell 所有。未对目标 app 直接做 SELinux 读取测试，因此只把“app 不可依赖它”作为结论。 |
| 已安装包列表/包信息 | 可见 | targetSdk 28，未启用 Android 11+ 包可见性过滤；本机 `dumpsys package` 也列出该 app。 |
| Shizuku 绑定/权限 | 已授权 | `API_V23: granted=true`；配置文件 flags=2。 |
| 自身私有文件/SharedPreferences | 可读，但无引擎记录 | app 的 `files/` 只有 `scheme-index/`，没有 `files/ghostroot/`；`shared_prefs/rootkit.xml` 只有首次同意/本机授权等字段；app 无外部存储权限，不能读 `/sdcard/Download` 下 GhostLock 日志。 |

### 2.3 为什么 app 当前一定显示“未检测到 Root”

- `RootBridge.isRootAvailable()` 只执行 app UID 的 `su -c id`；当前 app UID 下 su 路径不存在，`ProcessBuilder` 启动失败，函数返回 false。
- `RootBridge.rootManager()` 同理返回空；`HotStartModules.inspect()` 的 `runRoot()` 失败，`st.root=false`；`probeSuperEngine()` 把 `rootOk` 设为 `fst.root`，所以超级引擎页显示“未检测到（需要临时 Root）”。
- 这不是“没 root”，而是“root 只给了 shell，且对 app 隐藏了 su”。Root 证据在 `/proc/modules`、GhostLock 日志与进程里，但 app 域看不到。

---

## 3. 可区分“完全 Root / 临时 Root / 无 Root”的信号（按可靠性）

先定义（建议写进产品文案）：
- **完全 Root**：重启后仍有 root；通常有 Root 管理器包，管理器在开机早期加载内核模块/守护进程，并管理 su 授权。
- **临时 Root**：本次开机后由漏洞/外部工具加载，重启后消失；通常没有 Root 管理器，只有 shell 或某次 root child 被放行。
- **当前本机**：临时 Root（KernelSU 3.3.1 late-load，仅 shell 放行），不是完全 Root。

### 3.1 第 1 可靠层：Shizuku shell（uid 2000）只读证据

前提：Shizuku 已安装、运行、且本 app 已授权（本机满足）。因为 shell 2000 可以读 `/proc/modules`、`/system/bin/su`、`/data/local/tmp` 日志，这一层不需要 su 管理器弹窗：

| 观察 | 无 Root | 临时 Root（本机） | 完全 Root（典型） |
|---|---|---|---|
| `cat /proc/modules` | 无 `kernelsu`（Magisk 则看 `/sbin`/配置） | **有 kernelsu** | 有 kernelsu |
| shell 执行 `/system/bin/su --version` | ENOENT/失败 | `3.3.1:KernelSU` | 通常有 su（版本由其管理器决定） |
| `ps` | 无 lsprivilege/zygiskd | **有 lsprivilege、zygiskd 等** | zygiskd 等可有；不应有临时工具进程作为前提 |
| `/data/local/tmp/.ghostlock_ksu.log`、`ksud`、`.ghostlock_root.sh` | 无 | **存在，时间在开机之后** | 一般没有；有也不代表当前 root 来源 |
| Root 管理器包 | 无 | **无** | 通常有 |
| 临时 Root 工具包（com.ghostlock.app / bunnylock 等） | 可能装了但没生效 | **有且当前生效** | 可能没有 |
| su 对 app | 无 | app UID 不可用（su 被隐藏） | app 可能在管理器授权后可用，也可能未授权 |

判定逻辑建议：
1. **无 Root**：Shizuku shell 读到的 `/proc/modules` 无内核 Root 特征、su 不可用、无当前 root 进程/日志，且无管理器；仅“工具已安装”不算 Root。
2. **临时 Root（本次开机）**：shell 能看到 root 生效证据，同时**没有管理器包**，且有临时工具/进程/开机后创建的内核加载痕迹；若工具包和日志存在但当前模块不活跃，应给“工具已安装，未确认生效”，不能直接说已 Root。
3. **完全 Root**：shell 能看到 root 生效证据，且**有 Root 管理器包**，没有临时工具的现行痕迹；更稳妥是再结合“上次开机结束时的标记”/重启后仍检测到 root。
4. **Root 存在但来源/持久性未知**：root 生效但管理器包与临时痕迹混合/缺失，标为“已检测到 Root（来源未明）”，不要硬说“完全”或“临时”。

安全注意：
- 这一层**不要默认执行 su**。`/proc/modules`、su 路径 stat、临时工具日志、`ps` 都可由 shell 直接读，不触发管理器。只有需要确认 shell 级 su 时才执行 `su -c id`；本机执行会成功（allow_shell），但在“完全 Root 且 shell 未预先授权”的机型上可能弹管理器授权框。应只在用户点“检测 Root”时做，并在自动/后台检测中跳过 su 调用。
- Shizuku 必须在运行且 app 已有权限（本机是）；否则该层整体不可用。
- 某些 ROM 连 shell 也不允许读 `/proc/modules`（需要 su 才能读），此时退回到包识别 + 自身标记，并明确降低确定性。

本机通过 Shizuku shell 可读的关键证据（adb shell 与 Shizuku 同为 uid 2000；Su 权限由 `--allow-shell` 决定）：
```sh
cat /proc/modules | grep -m1 '^kernelsu '   # 有输出
/system/bin/su --version                    # 3.3.1:KernelSU
ls -l /data/local/tmp/.ghostlock_ksu.log     # 17:53，本次开机
ps -A | grep lsprivilege                     # shell 816
```

### 3.2 第 2 层：包管理器启发式（app 自身也能做）

- 完全 Root 管理器（应扫描）：`me.weishu.kernelsu(.pr)`、`com.sukisu.ultra(.pr)`、`com.sukisu.nova(.pr)`、`com.resukisu.resukisu`、`org.bakasu.bakasu`、`com.kowx712.supermanager`、`me.bmax.apatch`、`com.topjohnwu.magisk` 等。
- 临时 Root 工具（只作提示）：`com.ghostlock.app`、`org.lsposed.lsprivilege`、`dev.ririxi.bunnylock`、`com.x100s.temproot` 等。
- 本机：只发现 GhostLock/BunnyLock，没有标准管理器；`com.larus.nova` 是 Nova AI，`org.matrix.vector.manager` 是 Vector 模块管理器，二者都不是 Root 管理器。
- 局限：装包 ≠ 生效。管理器装了但当前重启后 KSU 未加载，不能报“完全 Root”；GhostLock 装了但当前没跑，也不能报“临时 Root”。它只能作为“可能/线索”和 UI 解释，不能单独作为 Root 判定。

### 3.3 第 3 层：app 自己的持久标记（跨重启最有用）

本机目前**没有**任何 app 自己的引擎运行记录：`files/ghostroot/` 不存在，`rootkit.xml` 只有同意/本机授权字段。因此现在无法用历史记录区分；需要新增。

设计：
- 每次成功得到 root 证据时，把 `boot_id`、时间戳、`uptime`、内核 release、结论（FULL/TEMP/UNKNOWN）、证据摘要保存到 app 私有 SharedPreferences/文件。
- 同一 `boot_id` 内下次启动可直接显示“上次已检测到临时 Root（本次开机）”。
- 若 `boot_id` 变化且本次没有 root 证据：清除/显示“上次开机的临时 Root 已失效（重启后未检测到 Root）”，这是临时 Root 的兜底解释。
- 如果 app 自己运行 GhostLock 引擎成功，或通过 Shizuku 成功检测到 KSU，也应写这个标记。注意：引擎返回 `engineReportedSuccess()` 本身不等于 app 获得 su，仍要按证据分类。
- `boot_id`、`/proc/stat` btime、`/proc/uptime` 在 app 域可读（本机实测）；其他 ROM 如果不给读，可退回 `SystemClock.elapsedRealtime()` + 当前时间，或只在内存中保留。

### 3.4 第 4 层：app 自己的 su 探测（当前唯一实现，但只能表达“本应用 su 可用”）

- `su -c id` 成功 → 说明本 app 已获 su；这通常意味着完全 Root 管理器已经授权本 app（但也可能是临时 Root 特意把本 app UID 加白，不能单凭它断言“完全”）。
- `su -c id` 失败 → **不能推断“无 Root”**：本机就是反例（shell 有、app 无、连 su 都看不到）。而且某些完全 Root 设备上此调用会弹管理器授权框。
- 建议保留 `RootBridge.isRootAvailable()`，把它的语义明确成“本 app 的 su 授权”，不要拿它当总的 Root 结论。

### 3.5 为什么不能只靠 boot 时间/文件时间

- 时间只能做辅助：完全 Root 的 `/data/adb/ksud` 也可能被管理器更新而晚于 btime；临时 Root 也可能保留旧文件；用户/其他工具可改时间。它能提高置信度，但不能单独证明“临时”。

---

## 4. 最小可落地改动建议（本次未改源码）

> 注：主代理正在并行改 `MainActivity`/`RootBridge`，并已新增 `ShellService.probeRoot()`。以下只给方案，避免冲突。

### 4.1 已有 `ShellService.probeRoot()` 的问题与新做法

当前工作区的 `ShellService.probeRoot()` 是：
- 经 `RootBridge.runRoot()`（即 su -c）在 shell 服务里执行脚本；
- `PROBE_KSU_LATE=${KSU_LATE_LOAD:-0}` 环境变量没有任何地方设置，运行时恒为 0；
- 没有检查 Root 管理器包/临时工具包/临时工具日志，只能看到“本机有 KSU 模块”；
- 直接 su 在完全 Root 但 shell 未授权的机型上可能弹授权框。

建议拆成两级：
1. **`probeRootNoSu()`：以 shell 身份直接执行固定只读命令，不走 su**，返回：
   - `PROBE_SHELL_UID=$(id -u)`（确认 2000）
   - `/proc/modules` 中是否有 `kernelsu`
   - `/system/bin/su --version` 的输出（只读；若 ENOENT 说明 su 对 shell 不可见）
   - `ps -A` 中 `lsprivilege|zygiskd|magiskd|apd` 等
   - `/data/local/tmp/.ghostlock_ksu.log` 是否存在 + mtime
   - `/data/adb` 是否可见（shell 一般不可见）
   - `/proc/uptime` 与 btime（用于“本次开机内”判断）
   这些不触发 su 授权，足以在本机确认“临时 Root 现在生效”。
2. **`probeShellSu()`：仅在用户点“检测 Root”或确认框时执行 `su -c id`**，并标明可能触发 Root 管理器授权；自动/后台检测不调用。结果与 `probeRootNoSu()` 合并，避免误报“无 Root”。
3. 去掉无意义的 `KSU_LATE_LOAD` 占位 env；改用真实证据（时间、临时工具日志/进程、管理器包）。
4. `/data/adb/ksu` 目录存在只是持久数据，不能当作“本次生效”；优先 `/proc/modules` 与 su 版本。`/proc/modules` 在 shell 侧也可能被 ROM 拒绝，需有降级。

### 4.2 检测结果模型与字段

建议新增一个轻量结果（可放 `RootBridge` 或新类）：
```java
enum RootKind {
    NONE,             // 无证据
    TEMP_BOOT,        // 本次开机临时 Root（当前机器）
    FULL_PERSISTENT,  // 有生效证据 + 管理器，且无临时痕迹（或上次重启后仍有效）
    ROOT_UNKNOWN,     // 有生效证据，但来源/持久性不明
    MANAGER_ONLY,     // 管理器已装，当前未生效
    TEMP_TOOL_ONLY    // 临时工具已装，当前未确认生效
}
class RootProbeResult {
    RootKind kind;
    boolean appSu;            // RootBridge.isRootAvailable 的结果
    boolean shellSu;          // probeShellSu 的结果（可能未执行）
    boolean ksuActive;        // /proc/modules 有 kernelsu
    String managerPackage;    // 已装管理器包名（空=无）
    String tempToolPackage;   // 已装临时工具包名（空=无）
    boolean lateLoadEvidence; // 临时工具/日志/进程、su 时间晚于 boot
    String bootId;            // 本次开机标记
    String evidence;          // 只读证据摘要，UI/日志用；不要含账号或安装 ID
    int confidence;           // 0-100 或 HIGH/MEDIUM/LOW
}
```
建议在 `MainActivity` 增加字段：`rootKind`、`rootEvidence`、`rootProbeBootId`、`lastRootBootId`、`lastRootKind`、`lastRootEpoch`。现有 `rootOk` 只表示 app su，`rootManager` 语义要改（见下）。

### 4.3 判断流程（伪代码）

```java
RootProbeResult probe = ...; // 并行：包扫描 + Shizuku shell（不 su） + 可选 app su
boolean managerInstalled = fullManagerPackage != null;
boolean tempToolInstalled = tempToolPackage != null;

if (probe.ksuActive || probe.shellSu || probe.appSu) {
    if (managerInstalled && !probe.lateLoadEvidence) {
        kind = FULL_PERSISTENT;      // 有管理器、无临时痕迹
    } else if (!managerInstalled && (tempToolInstalled || probe.lateLoadEvidence)) {
        kind = TEMP_BOOT;            // 当前机器
    } else {
        kind = ROOT_UNKNOWN;         // 混合证据，不硬判
    }
} else if (sameBootMarkerSaysRoot) {
    kind = lastKind;                 // 同 boot_id 的持久标记
} else if (managerInstalled) {
    kind = MANAGER_ONLY;
} else if (tempToolInstalled) {
    kind = TEMP_TOOL_ONLY;
} else {
    kind = NONE;
}
```

- `sameBootMarkerSaysRoot` 只在 `bootId` 相同且上次结论非 NONE 时成立；换 boot_id 后清空/降级。
- 对“完全 Root”的确认还应在下一次启动/重启后仍然能检测到（本次未做重启验证）。如果产品要严格，把 `FULL_PERSISTENT` 定义成“管理器 + 上次启动已有成功记录 + 本次仍生效”，否则 UI 标“Root（来源未明）”。

### 4.4 `MainActivity` 需要改的点

- `checkRoot()`：当前 `rootOk = RootBridge.isRootAvailable()`，失败即整页显示无 Root。改为同时读取包管理器、Shizuku shell 结果、boot 标记；不要让 app su 失败覆盖 Shizuku 侧证据。
- `probeSuperEngine()`：当前 `rootOk = fst.root`（`HotStartModules.inspect()` 的 app su 结果），UI 文案“未检测到（需要临时 Root）”。应使用上面的 `rootKind`；`fst.root=true` 时才算模块可读，不能仅靠 app su。
- UI 文案建议（替换现有“未检测到 Root（没有 su 或授权被拒绝）”“未检测到（需要临时 Root）”）：
  - `NONE`：“未检测到 Root（本应用 su 不可用，Shizuku shell 也未见 Root 证据）”
  - `TEMP_BOOT`：“已检测到临时 Root（本次开机；仅 shell/Shizuku 可用，本应用未获 su；重启后失效）”
  - `FULL_PERSISTENT`：“已检测到 Root（完全 Root，管理器：KernelSU x.y）”
  - `ROOT_UNKNOWN`：“已检测到 Root（来源/持久性未确认）”
  - `MANAGER_ONLY`：“已安装 Root 管理器，但当前未检测到生效的 Root”
  - `TEMP_TOOL_ONLY`：“已安装临时 Root 工具（未确认当前是否生效）”
  - 若 Shizuku 已安装/运行但未授权：“Shizuku 未授权，授权后可只读核验临时 Root（不会申请 su）”。
  - 若 Shizuku 已授权且 shell 证据命中，注明“未向 Root 管理器申请 su 授权”。
- `RootBridge.rootManager()`：现在通过 su 查 `/data/adb/ksu|magisk|ap` 判“管理器”，但当前临时 Root 也能看到 `/data/adb/ksu`，会误称 KernelSU 管理器。建议改名/改语义为“内核模块/数据目录”，真正的管理器由 `PackageManager` 的包列表判断；UI 不要把它显示成“完全 Root 管理器”。
- `GhostRoot.MANAGER_PACKAGES` 已覆盖多数管理器，建议补 `com.topjohnwu.magisk`，临时工具放单独列表，两者不要混用。
- 权限：app targetSdk 28 目前能查所有包；若以后 targetSdk >= 30，需要为这些包加 `<queries><package .../></queries>`（或 QUERY_ALL_PACKAGES），否则包扫描会失效。
- Shizuku 状态：可以用现有 `ShizukuBridge` 的 `isInstalled/binderAlive/hasPermission`；当前 app 已授权，可直接探测，不要先调用 `requestPermission()`。如果无权限，只能显示提示，不要自动弹授权。
- 如果 shell 探测要走 `ShizukuBridge.bind()` 的 UserService，需要把 `probeRootNoSu` 加入 AIDL（`IShellService.aidl` + `ShellService.java`）并在 UserService 进程内执行；当前 `IShellService`/gen 已包含 `probeRoot()`，实现时注意和新方法合并。

### 4.5 兜底与边界（必须明确告诉用户）

- **仅本 app + 无 Shizuku 授权 + 无 su 授权**：无法可靠区分“完全 Root / 临时 Root / 无 Root”。能做的只有包名提示和自身历史标记；UI 必须写“未能确认”，不要写“无 Root”。
- **本机现在不落入这个边界**：Shizuku 已授权、服务在跑，可以用 shell 只读探测；但这是一项“已授权 Shizuku”的能力，不是普通权限 app 自身能力。
- 要拿到可靠的“完全 Root”证据，二选一：用户授予 Shizuku 的只读探测（本机已满足），或用户/管理器授予本 app su（会弹管理器授权，本次不应自动触发）。临时 Root 的判定还需要 boot_id/自身标记或 shell 看到的管理器/临时工具组合证据。
- 不能把“Shizuku 已装/运行”“/data/adb/ksu 目录存在”“装了 GhostLock APK”单独当作“有 Root”。
- 本次没有做真实重启验证（会改变设备状态且违反只读要求），所以“重启后失效”是根据 late-load 日志、无管理器、无开机加载脚本得到的强推断；建议后续用“重启前后 boot_id + 同一次检测”补一次验证。

---

## 5. 风险与误报

- **完全 Root 但无管理器**（少见）：可能被误判为临时 Root。需标“来源未明”，或看上一次重启后的记录。
- **临时 Root + 已装管理器（SukiSU late-load 等）**：只看包名会误判为完全 Root；必须结合当前是否 late-load、临时工具日志/进程、boot 标记。
- **管理器已安装但当前重启后未生效**：只按包名会误报；应要求“当前有生效证据”。
- **临时工具已安装但当前未运行**：只按包名会误报；标“工具已安装，未确认生效”。
- **Shizuku 未运行/权限被撤销**：shell 证据层失效，只剩包名+自身标记；此时 UI 应降低确定性。
- **shell 也不能读 `/proc/modules`**（部分 ROM/SELinux 策略）：需要 su 或仅包名；不要让探测假阴性直接写成“无 Root”。
- **在完全 Root 且 shell 未授权的设备上自动执行 su**：可能弹 Root 管理器授权，违反“不弹授权”的体验目标；自动检测禁止 su，su 只在用户明确点“检测”时做。
- **时间/boot 标记**：设备的 btime、文件 mtime 可能被改/被 OTA/管理器更新；只作辅助。
- **包可见性**：当前 targetSdk 28 不受 Android 11 过滤；以后升级 targetSdk 要补 queries，否则扫描结果变空，误报无管理器。
- **误用 `/data/adb` 目录**：它是持久的，重启后无 Root 仍可能存在；不能当生效证据。
- **`KSU_LATE_LOAD` 环境变量**：当前代码里的 `PROBE_KSU_LATE=${KSU_LATE_LOAD:-0}` 没有任何注入点，恒为 0，不能作为区分依据；应删除或改成真实文件/进程/时间证据。

---

## 6. 关键证据摘录（已脱敏）

### 6.1 当前 root 与 su

```
$ adb -s 127.0.0.1:5555 shell 'id; uname -r; getprop ro.build.version.release'
uid=2000(shell) gid=2000(shell) groups=...
6.1.138-android14-11-g0c3d559bcd85-ab14529422
16

$ adb ... shell 'su -c id'
uid=0(root) gid=0(root) groups=0(root) context=u:r:ksu:s0

$ adb ... shell 'su --version'
3.3.1:KernelSU

$ adb ... shell 'cat /proc/modules | head -1'
kernelsu 225280 1 - Live 0x0000000000000000 (O)

$ adb ... shell 'su -c "ls -l /system/bin/su"; stat -c "%n %s %y" /system/bin/su'
-rwxr-xr-x 1 root u33139_a9480 6402736 ... /system/bin/su
/system/bin/su 6402736 2026-12-18 17:53:11.958999965 +0800
# 所有者显示为 u33139_a9480，且 /system/bin readdir 中没有 su；dmesg 显示 su 被重定向到 ksud
$ su -c 'dmesg | grep -i "su->ksud" | head -3'
KernelSU: newfstatat su->ksud!
KernelSU: faccessat su->ksud!
...
```

### 6.2 管理器缺失

```
$ pm list packages | wc -l
503
$ pm list packages -3 | wc -l
138
$ pm list packages | grep -iE 'kernelsu|ksu|apatch|sukisu|magisk|shizuku|sui|ghost|nova|fina|root|weishu|rikka|bmax|resukisu|rifsxd|stella'
package:com.ghostlock.app
package:com.larus.nova
package:com.dsh.perf.root
package:moe.shizuku.privileged.api
$ for p in me.weishu.kernelsu com.sukisu.ultra com.sukisu.nova com.resukisu.resukisu org.bakasu.bakasu com.kowx712.supermanager me.bmax.apatch com.topjohnwu.magisk; do pm path $p; done
# 全部为空（未安装）
$ su -c 'find /data/app -name libksud.so -o -name libapd.so'
# 空
```

### 6.3 临时 root 痕迹

```
$ ls -la /data/local/tmp | grep -E 'ghostlock|ksud|lsprivil|lsprivilege|keeproot|bunnylock'
-rw-r--r-- root  ... .ghostlock_ksu.log
-rw-r--r-- root  ... .ghostlock_iomem
-rwxr-xr-x shell ... .ghostlock_root.sh
-rwxr-xr-x shell ... ksud
-rwxr-xr-x shell ... ksud.real
-rwxr-xr-x shell ... keeproot.sh

$ cat /data/local/tmp/ksud
#!/system/bin/sh
B=/data/local/tmp/ksud.real
L=/data/local/tmp/wrap.log
echo "=== wrap uid=$(id -u) args=$* ===" > "$L"
...
"$B" late-load --kmi android14-6.1 --allow-shell >> "$L" 2>&1
...
$ cat /data/local/tmp/.ghostlock_ksu.log
[*] root script start uid=0 euid=0
[*] ksud=/data/local/tmp/ksud mod=kernelsu
[*] late-load --kmi android14-6.1
...
$ ps -A -o USER,PID,PPID,NAME,ARGS | grep -E 'lsprivilege|zygisk|shizuku_server'
shell 816 1 lsprivilege --load-prebuilt-profile /data/local/tmp/profile.bin
root 7645 1 zygisk-ptrace64 monitor
root 7656 7645 zygiskd64 --workdir /data/system_de/nyazygisk
shell 27074 1 shizuku_server
```

### 6.4 app 域可读性（真实 untrusted_app_27 旁证）

```
$ cat /proc/self/attr/current
u:r:untrusted_app_27:s0:c97,c257,c512,c768

$ head -1 /proc/modules
Permission denied

$ ls -l /system/bin/su
ls: cannot access '/system/bin/su': No such file or directory
$ ls -lZ /system/bin/ls
lrwxrwxrwx ... u:object_r:system_file:s0 ... /system/bin/ls -> toybox

$ cat /proc/uptime
17069.83 74864.82
$ grep btime /proc/stat
btime 1797587480
$ cat /proc/sys/kernel/random/boot_id
dc413cee-e431-4f41-be86-c2055ef50245
$ cat /proc/sys/kernel/osrelease
Permission denied

# uid 10369 模拟：
$ /data/adb/ksu/bin/busybox setuidgid 10369 ls -l /system/bin/su
ls: /system/bin/su: No such file or directory
$ /data/adb/ksu/bin/busybox setuidgid 10369 ls /data/adb
ls: /data/adb: Permission denied
```

### 6.5 Shizuku 授权

```
$ ps -A -o USER,PID,PPID,NAME,ARGS | grep -E 'moe.shizuku|shizuku_server'
u0_a364 6264 9247 moe.shizuku.privileged.api
shell 27074 1 shizuku_server

$ dumpsys package com.dsh.perf.root | grep -E 'API_V23|versionName'
moe.shizuku.manager.permission.API_V23
moe.shizuku.manager.permission.API_V23: granted=true

$ su -c 'cat /data/user_de/0/com.android.shell/shizuku.json'    # 下面只摘目标条目
{"uid":10369,"flags":2,"packages":["com.dsh.perf.root"]}
# flags=2 = FLAG_ALLOWED (1<<1)
```

### 6.6 app 自身状态

```
$ dumpsys package com.dsh.perf.root | grep -E 'versionName|versionCode|targetSdk'
versionName=0.5.0
versionCode=5
targetSdk=28

$ su -c 'find /data/user/0/com.dsh.perf.root -maxdepth 4'
... files/scheme-index/...
# 无 files/ghostroot；无引擎日志
$ su -c 'cat /data/user/0/com.dsh.perf.root/shared_prefs/rootkit.xml'
# 只有首次同意/本机授权相关 key，无 Root/引擎记录（不在此贴敏感值）
```

---

## 7. 参考与来源

- Shizuku 服务器配置格式与授权标志：`ShizukuConfigManager.java`、`ShizukuConfig.java`（[RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku/blob/master/server/src/main/java/rikka/shizuku/server/ShizukuConfigManager.java)）、`ConfigManager.FLAG_ALLOWED = 1 << 1`（[RikkaApps/Shizuku-API](https://github.com/RikkaApps/Shizuku-API/blob/master/server-shared/src/main/java/rikka/shizuku/server/ConfigManager.java)）。
- KernelSU shell 放行默认参数与 allowlist：`allowlist.c`、`late_load.rs`（[tiann/KernelSU](https://github.com/tiann/KernelSU/blob/main/kernel/policy/allowlist.c)、[late_load.rs](https://github.com/tiann/KernelSU/blob/main/userspace/ksud/src/late_load.rs)）。
- GhostLock / LSPrivilege 临时 root 工具：[LSPosed/LSPrivilege](https://github.com/LSPosed/LSPrivilege)。

## 8. 本次未做/限制

- 未点任何 UI/系统设置页；未运行 GhostLock/LSPrivilege 或任何漏洞引擎；未重启 zygote/设备；未安装/卸载/清除 app；未写/删手机文件（本报告除外）。
- 未向管理器申请 su（本机也没有管理器包）；仅用已有的 shell（uid 2000）会话执行只读 `su -c` 命令。
- 未直接在 `com.dsh.perf.root` 进程内执行检测代码；app 域结论来自同域真实 app（untrusted_app_27）与 uid 10369 的只读模拟，目标 app 的挂载空间/UID 已另行核对。
- 调查期间主代理在并行构建/重装 app（versionCode 5，UID 保持 10369）；测试时 app 进程可能被重启，但包/UID 未变。
- 未做重启验证，因此“重启失效”是从 late-load 时间、无管理器、无开机加载脚本得出的判断，不是实测。
