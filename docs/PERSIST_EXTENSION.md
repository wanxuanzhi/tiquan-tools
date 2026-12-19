# 持久化编排器扩展契约（v0.31 已实现契约/模拟）

本文件是 v0.31 的扩展契约；v0.31 已在 0.33.0 中交付契约/模拟闭环（解析、导入/导出、哈希/签名校验、条件检查、Dry-Run），但仍**不是**已交付的持久化执行能力。实现说明见 `docs/PERSIST_ROUTES.md`。当前设备实测：KernelSU 是临时 late-load，冷启动后没有自动的 Root 入口（u:r:ksu）；`BootReceiver` 只做记录；当前 build 没有 DFReroot/DirtyFrag/packages.xml/system-UID 写入实现。v0.31 只能先交付声明式路线注册表、条件检查、导入导出与哈希校验；任何没有真实冷启动载体的路线必须显示 `TEMPLATE`/`BLOCKED`，不能出现“一键持久化成功”或“开机自动 Root 已实现”的文案。

## 路线元数据（建议字段）

- `format`（1）、`id`、`version`、`title`（zh/en）、`summary`
- `scope`：`CURRENT_BOOT` / `WARM_REBOOT` / `COLD_BOOT`
- `carrier`：`NONE` / `MANAGER` / `KERNEL_MODULE` / `SYSTEM_UID_APP` / `EXTERNAL`
- `evidenceLevel`：`DOCUMENTED` / `TEMPLATE` / `VERIFIED` / `BLOCKED`
- `risk`、`requiresRoot`、`requiresReboot`
- `sources`：repo、ref、sha256、license；没有不可变来源只能 `DOCUMENTED`
- `kernel`：版本/KMI/SoC/GKI/BL 状态/补丁窗口
- `preconditions`、`steps`、`rollback`、`monitor`、`provenance`（sha256；签名单独字段）
- 路线 JSON > 64 KB、步骤 > 32、未知字段、未知适配器一律拒绝。

## 条件与步骤

条件只读、可解释：`CHANNEL_AVAILABLE`、`BOOT_ID_MATCH`、`FILE_EXISTS`、`MODULE_PRESENT`、`BOOT_GUARD_STATE`、`USER_CONFIRM`。不满足时置灰并给出通俗原因，禁止盲试。

步骤只允许枚举适配器，例如 `CHANNEL_PROBE`、`BOOT_STATE_READ`、`MODULE_LIST_READ`、`MODULE_PROBE_READ`、`SELINUX_SNAPSHOT_READ`、`CURRENT_BOOT_VERIFY`、`CAPABILITY_APPLY`/`CAPABILITY_ROLLBACK`。路线 JSON 不得包含任意 shell 命令、URL 下载或自带脚本；需要安装模块时复用 `ModuleInstaller` 白名单和 `ModuleSafety` 预检，保留滑动确认。

执行器要求：每步超时/重试；失败自动回滚并保留基线；状态文件绑定 `boot_id`；启动时把旧 boot 的 RUNNING/OK 视为遗留状态；证据优先（真实回读/挂载/进程证据，不以 exit code 代替）。日志脱敏进入 `session-spoof.txt` 或新的 `persist.txt`。

## 导入/导出

- 规范化 JSON（固定键序/UTF-8/无尾逗号），原始字节 SHA-256；导入后校验伴随 `.sha256`，执行前再算一次。
- 当前没有路线签名公钥体系；`signature:null` 的文件只能 `TEMPLATE`，不能执行。未来若做 detached Ed25519，公钥必须固定在 APK/assets，不信任路线文件自带公钥。
- 不自动联网拉取路线或执行代码。

## 当前阻塞

- `DFReroot`/`packages.xml`/system-UID 与 `DirtyFrag` 路线没有本仓库实现；`/data/system/packages.xml` 仍在 `ModuleSafety` 敏感路径清单。
- 当前没有管理器时 app UID 无法拿到标准 `su`；rootd 无开机自启；没有任何可验证的冷启动 Root 载体。
- 因此 v0.31 的“至少跑通一条持久化路线”在现有设备上不能诚实完成；应先交付路线注册表/模板/条件检查/导入导出，并把所有冷启动路线标为 BLOCKED，取得真实载体后再升级证据等级。


## 0.33.0 实现状态（后续追加）

- 已实现：严格 JSON Schema 解析（`PersistRoute`）、文件/规范体 SHA-256、固定公钥 ECDSA 验签（`PersistSignature`）、只读事实采集（`PersistFacts`）、纯模拟 Dry-Run（`PersistDryRun`）、导入/导出界面（`PersistActivity`）、内置 BLOCKED 模板与 `test/persist` 用例、诊断包 `persist.txt`。
- 未实现：任何持久化执行器、冷启动载体探测/安装、真实挂载或属性注入、一键撤销持久化。界面上的执行与撤销按钮永久置灰。
- 约束：`VERIFIED` 证据等级被解析器拒绝；`COLD_BOOT` 在 Dry-Run 中一律阻断；步骤仅做模拟；`signature` 公钥固定在 APK，`keyId` 不在白名单即拒绝；私钥不入库。
- 后续接入真实载体时，需要在保留现有哈希/签名校验与 Dry-Run 的前提下，新增独立执行器、每步超时/重试、boot_id 绑定、失败回滚与真机证据，并把证据等级重新评审后再解锁执行按钮。
