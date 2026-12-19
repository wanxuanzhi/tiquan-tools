# 持久化路线契约（v0.31）

v0.31 只交付**声明式持久化路线**的解析、验签、预览、Dry-Run 与模板导出。
本版**没有真实持久化执行器**，也没有可验证的冷启动载体：

- `PersistActivity` 的“执行持久化”和“一键撤销持久化”是永久置灰的占位。
- 本机 KernelSU 是临时 late-load，重启后不会自动获得 Root。
- 任何路线都只能是 `DOCUMENTED` / `TEMPLATE` / `BLOCKED`，**本版不接受 `VERIFIED`**。
- 路线 JSON 不允许任意 shell 命令、URL 下载或自带脚本；步骤只能引用枚举适配器。
- 本地校验、哈希和签名只证明文件与模板一致，不证明路线能在本机工作。

## 1. 文件与上限

路线是一份 UTF-8 JSON 文件，必须正好是 `PersistRoute` 的严格 schema：

- 原始文件 ≤ 65536 字节；拒绝 UTF-8 BOM、非法 UTF-8、重复键、注释、尾逗号。
- 顶层与所有子对象拒绝未知字段。
- 条件 ≤ 24、步骤 ≤ 32、回滚 ≤ 16、来源 ≤ 8、快照 ≤ 12、监控 ≤ 8。
- 错误最多累积 20 条；任何失败 `route=null`（不会被部分接受）。
- 校验器不依赖 org.json，有自己的严格 JSON 解析器（`PersistRoute.java`）。

## 2. Schema

顶层字段（全部必填，`signature` 可以为 `null`）：

| 字段 | 说明 |
| --- | --- |
| `format` | 固定 `1` |
| `id` | 1–64 位小写字母/数字/`._-`，以字母或数字开头和结尾；也是导出文件名 |
| `version` | 正整数 |
| `title` | `{ "zh": "...", "en": "..." }`，两个键必填且非空，不允许其它键 |
| `summary` | 非空摘要 |
| `scope` | `CURRENT_BOOT` / `WARM_REBOOT` / `COLD_BOOT` |
| `carrier` | `NONE` / `MANAGER` / `KERNEL_MODULE` / `SYSTEM_UID_APP` / `EXTERNAL` |
| `evidenceLevel` | 只允许 `DOCUMENTED` / `TEMPLATE` / `BLOCKED`；`VERIFIED` 会报“本版没有真机验证载体/公钥，不能声明 VERIFIED” |
| `risk` | `LOW` / `MEDIUM` / `HIGH` / `CRITICAL` |
| `requiresRoot` / `requiresReboot` | 布尔值 |
| `kernel` | 六个必填字符串：`release`、`kmi`、`patch`、`soc`、`bl`、`gki` |
| `sources` | `{repo,ref,sha256,license}` 数组；`sha256` 可为空串，否则 64 位十六进制 |
| `preconditions` | `{type,arg,detail}` 数组 |
| `steps` | `{adapter,label,note?}` 数组 |
| `snapshot` | 非空字符串数组 |
| `rollback` | 与 `steps` 相同形状的数组 |
| `monitor` | 非空字符串数组 |
| `signature` | `null` 或 `{alg,keyId,sig}` |

`kernel` 允许值：

- `release`：`ANY` 或 `6.1.*` / `6.1.145` 这类版本（匹配时忽略 `-android…` 后缀）
- `kmi`：`ANY` 或 `android14-6.1`
- `patch`：`ANY` / `UNPATCHED` / `PATCHED`
- `soc`：`ANY` 或 `SM8650` 这类 SM 编码
- `bl`：`ANY` / `green` / `orange` / `yellow` / `red`
- `gki`：`ANY` / `TRUE` / `FALSE`

条件类型与参数（只读、可解释，不满足时禁止盲试）：

| type | arg |
| --- | --- |
| `CHANNEL_AVAILABLE` | `ROOT`（任一 Root 通道：ROOTD / SHIZUKU_SU / DIRECT_SU）、`ROOTD`、`SHIZUKU_SU`、`DIRECT_SU`、`SHIZUKU_SHELL` |
| `BOOT_ID_MATCH` | `ANY` 或 8–64 位十六进制（按前缀比较） |
| `FILE_EXISTS` | 绝对安全路径：以 `/` 开头，禁止 `..`、`//`、反斜杠、控制字符和其它特殊字符 |
| `MODULE_PRESENT` | 1–64 位模块 id（字母数字 `._-`，不以符号开头） |
| `BOOT_GUARD_STATE` | `CLEAN` / `SAFE_MODE` / `ANY` |
| `USER_CONFIRM` | `REQUIRED` |

步骤/回滚适配器只允许：
`CHANNEL_PROBE`、`BOOT_STATE_READ`、`MODULE_LIST_READ`、`MODULE_PROBE_READ`、
`SELINUX_SNAPSHOT_READ`、`CURRENT_BOOT_VERIFY`、`CAPABILITY_APPLY`、`CAPABILITY_ROLLBACK`。
未知适配器一律报错；本版不会执行其中任何一个。

## 3. 哈希与签名

导入时同时计算：

- **文件哈希**：原始文件字节的 SHA-256。
- **canonical 哈希**：去掉顶层 `signature` 字段后，递归按键排序、无空白的 JSON 的 SHA-256。
  原始文件的空格、缩进、换行、`signature` 对象本身都不影响 canonical 哈希。

签名：

- 算法固定 `SHA256withECDSA`（NIST P-256），签名值是 DER 的十六进制字符串。
- 被签名的消息是 **canonical SHA-256 的小写十六进制字符串的 UTF-8 字节**（64 字节，无换行）。
- 公钥 DER 固定在 `src/com/dsh/perf/root/PersistSignature.java` 的 `PUBLIC_KEY_DER_HEX`，
  **绝不读取路线自带公钥**；`keyId` 不是 `PersistSignature.KEY_ID` 时直接拒绝导入。
- `keyId = p256-031af9cefa39c3e5`，即公钥 SPKI DER（91 字节）的 SHA-256 前 16 位前缀。
  公钥 DER 完整指纹：`031af9cefa39c3e5b9ac25185f58358cea9d159a349e2a1c963daf4b3d8e9b73`。

密钥位置（**不在仓库内**）：

- 私钥：`/root/.dsh/keys/persist-route-ec.pem`（EC P-256，权限 600）
- 公钥 DER：`/root/.dsh/keys/persist-route-ec.pub.der`

### 复签方法

把 `signature` 设为 `null` 或删掉，保存为 `route.json`，然后用下面的命令生成 canonical、
计算哈希并用私钥签名（本机没有 `xxd`，用 `od` 转十六进制）：

```sh
python3 - route.json > message.bin <<'PY'
import json, sys
route = json.load(open(sys.argv[1], encoding="utf-8"))
route.pop("signature", None)
canonical = json.dumps(route, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
import hashlib
sys.stdout.write(hashlib.sha256(canonical.encode("utf-8")).hexdigest())
PY

openssl dgst -sha256 -sign /root/.dsh/keys/persist-route-ec.pem -out sig.der message.bin
SIG=$(od -An -v -tx1 sig.der | tr -d ' \n')
python3 - route.json "$SIG" > route.signed.json <<'PY'
import json, sys
route = json.load(open(sys.argv[1], encoding="utf-8"))
route["signature"] = {
    "alg": "SHA256withECDSA",
    "keyId": "p256-031af9cefa39c3e5",
    "sig": sys.argv[2],
}
json.dump(route, sys.stdout, ensure_ascii=False, indent=2)
sys.stdout.write("\n")
PY
```

`route.json` 里的 `signature` 字段在 canonical 计算时总是被移除，所以可以先写 `null`。
`message.bin` 必须正好是 64 个 ASCII 字符、没有换行；签名是 over SHA-256 message 的 ECDSA，
等价于 Java 的 `SHA256withECDSA`。签名后可用下面的测试确认：

```sh
sh test/persist/run.sh
```

## 4. Dry-Run 语义

`PersistDryRun.run(route, facts)` 是纯函数：不读系统文件、不执行 shell、不挂载、不写文件。
`Facts` 由调用方提供：

- `channelStatus` / `channelDetail`（键：`ROOTD`、`SHIZUKU_SU`、`DIRECT_SU`、`SHIZUKU_SHELL`；
  值：`AVAILABLE` / `UNAVAILABLE` / `COMMAND_FAILED` / `UNKNOWN`）
- `bootId`、`kernelRelease`、`kmi`、`patchState`、`soc`、`blState`、`gki`、`bootGuardState`
- `modules` 与 `modulesReadable`、`fileExists`

结果状态：

| 状态 | 含义 |
| --- | --- |
| `PASS` | 该条声明与事实匹配；`USER_CONFIRM` 永远不会是 PASS |
| `FAIL` | 明确不满足或路线自相矛盾；有任何 FAIL 即整体阻断 |
| `WAIT` | 事实未知、无法判断，或需要用户确认；**WAIT 不算通过** |
| `SIM` | 步骤只做语义模拟，本版不执行任何步骤 |

固定规则：

- `COLD_BOOT` 永远阻断，原因固定说明“本机 KernelSU 为临时 late-load，重启后不会自动获得 Root”。
- `evidenceLevel=BLOCKED` 的路线在证据项上直接 FAIL；`TEMPLATE` / `DOCUMENTED` 为 WAIT，
  并明确“仅模板/契约，未真机验证”。
- 作用域自洽检查：`carrier=NONE` 不能声明跨重启；`CURRENT_BOOT` 不能 `requiresReboot=true`；
  跨重启范围必须 `requiresReboot=true`。
- `USER_CONFIRM` 一律 WAIT，Dry-Run 不代替用户确认；`CHANNEL_AVAILABLE(ROOT)` 只认
  ROOTD / SHIZUKU_SU / DIRECT_SU，`SHIZUKU_SHELL`（uid 2000）不算 Root。
- 模块目录不可读时 `MODULE_PRESENT` 为 WAIT，不能当作未安装。
- 步骤全部 `SIM`；结果备注固定声明不会执行 shell、挂载或写文件。

每条结果都带 `label`、`reason` 与 `hint`（下一步建议）。

## 5. Android 侧只读采集（PersistFacts）

`PersistFacts.collect(context, route)` 只读：

- `bootId`：`/proc/sys/kernel/random/boot_id`（只读文件）。
- `kernelRelease`：`System.getProperty("os.version")`。
- `kmi`：优选取内核 release 的 `-androidN-` 标记，否则 Android 版本号 + 内核主次版本，
  得到 `androidN-X.Y`；拿不到则为空（Dry-Run 标 WAIT）。
- `soc`：优先 `ro.soc.model`，再 `ro.board.platform` / `Build.BOARD`（反射系统属性；
  失败时按未知处理）。
- `blState`：反射 `ro.boot.verifiedbootstate`，失败或为空标 `UNKNOWN`。
- `patchState`、`gki`：没有可靠只读来源，固定 `UNKNOWN`，不猜。
- 通道：`ChannelRuntime.load(context)` 的**缓存**探测结果，明确不重新探测、不执行命令。
- Boot Guard：`BootGuard.isSafeModeSuggested(context)` 映射 `SAFE_MODE` / `CLEAN`。
- 模块：列出 `/data/adb/modules` 下目录；`listFiles()` 不可读时 `modulesReadable=false`。
- 文件：只对路线中的 `FILE_EXISTS` 条件做 `File.exists()`；不读取也不修改内容。

采集过程不执行 Root 命令，也不向系统写任何东西。

## 6. 内置模板

`assets/persist/templates/`：

- `dirtyfrag-lkm.json`：`COLD_BOOT` / `KERNEL_MODULE` / `BLOCKED`，来源写
  `DirtyFrag-Android-Root-Jailbreak` 且 `sha256` 留空，ref 标 `UNVERIFIED`；
  只声明候选路线，不声称本仓库已实现。
- `dfreroot-systemuid.json`：`COLD_BOOT` / `SYSTEM_UID_APP` / `BLOCKED`，来源
  `DFReroot` 同样未核对；明确 `packages.xml` 仍在敏感路径清单、本版没有写入器。

两个模板都按第 3 节签名，`test/persist/run.sh` 会检查解析与验签；它们的 Dry-Run 一定阻断。
模板的“模板/契约”身份和 `BLOCKED` 等级都写在 JSON 里，UI 与 Dry-Run 会原样展示。

## 7. 集成清单（由主线维护者完成）

本次实现**没有修改** `build.sh`、`AndroidManifest.xml`、`MainActivity.java`、
`ToolboxActivity.java`、`README.md`、`SECURITY.md`、`RELEASE.txt`。主线整合时：

1. `build.sh` 在 javac 之前或之后加：`sh test/persist/run.sh`（纯 JVM 自测）。
   `assets/` 已由 aapt 整目录打包，两个模板块会自动进入 APK。
2. `AndroidManifest.xml` 增加：

   ```xml
   <activity
       android:name=".PersistActivity"
       android:screenOrientation="portrait"
       android:exported="false" />
   ```

3. `ToolboxActivity.buildTools()` 增加一个 `ToolItem`，动作是
   `startActivity(new Intent(ToolboxActivity.this, PersistActivity.class))`，
   标题/描述需注明“仅契约/模拟，未真机验证”，不要写成已支持持久化。
4. 发布说明与安全文档补充：本版没有持久化执行器；私钥不在仓库；模板是 `BLOCKED`。

## 8. 已知边界

- 本版没有真实持久化载体/执行器，也不会执行 `CAPABILITY_APPLY` / `CAPABILITY_ROLLBACK`。
- 没有真机验证过的冷启动路线；`VERIFIED` 被 schema 明确禁止。
- 没有联网拉取路线、没有模块安装、没有 `packages.xml` 写入。
- 签名只覆盖路线声明；它不证明路线安全，也不授权任何执行。
