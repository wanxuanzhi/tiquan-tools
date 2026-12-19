# 能力包 YAML 子集与模块反向转换（Agent-24）

本文件说明两块新增能力的边界与主线接入方式，不改变既有能力包 JSON 格式。

- `src/com/dsh/perf/root/CapabilityYaml.java`：纯 Java 安全 YAML 子集 → JSON 字符串。
- `src/com/dsh/perf/root/ModuleCapabilityConverter.java`：模块 ZIP/快照 → 受限声明式能力包 JSON。
- `src/com/dsh/perf/root/ModuleConvertActivity.java`：可选本地转换页（只读、离线、不启用）。
- `test/convert/`：上述两项的纯 JVM 单测与运行脚本。

## 1. CapabilityYaml

API（同包可见）：

```java
CapabilityYaml.Result r = CapabilityYaml.toJson(yaml);
// r.json: 成功时非 null；失败时 null
// r.errors: 中文错误列表，最多 20 条，带行号
// r.isValid() == (r.json != null && r.errors.isEmpty())
```

顶层必须是映射，输出为单行 JSON 对象。键顺序按 YAML 中出现顺序写入
（`LinkedHashMap` + 手写 JSON 序列化，不依赖 `org.json` 的键顺序）。
本类不调用 `org.json`，不执行任何脚本、命令、表达式或反射/对象构造。

### 支持的 YAML

- 块映射、块序列、任意一致的嵌套；支持键同列的“零缩进序列”
  （`actions:\n- type: ...`）与紧凑序列项 `- key: value`、`- - nested`。
- 缩进只能用空格；每层映射/序列内缩进必须一致；顶层必须从第 0 列开始。
- 标量：
  - 未加引号字符串（支持空格、中文、`#` 紧贴时保留、`#` 前有空格则为注释）；
  - 单引号字符串（`''` 表示 `'`）；双引号字符串（`\" \\ \/ \b \f \n \r \t \0 \uXXXX`）；
  - 整数（`[+-]?[0-9]+`，用 `BigInteger` 保留任意长度，写入 JSON 为规范数字）；
  - 仅精确小写 `true` / `false` / `null` 识别为布尔/null；
  - 其它（`yes`、`on`、`1.5`、`1e3`、`~`、`007` 以外的大多数字面量）一律按字符串，不做危险转换；
    注意 `007` 这类纯数字会规范化为整数 `7`。
- 注释（整行或行尾 ` #`）、空行；单个文档的 `---` / `...` 标记（`---` 后只能跟注释）。
- 单行流式写法 `{k: v, ...}` 与 `[a, b, ...]`，可嵌套，支持引号字符串和空集合。
- 键/值均可用引号；嵌套深度上限 48 层。

### 明确拒绝（`json == null`，错误为中文）

- 多文档：第二个 `---`、`...` 之后还有内容、`%YAML` / `%TAG` 等指令。
- 锚点/别名：未加引号的 `&` 或 `*`（任意位置均拒绝；如确需字符请使用引号）。
- 标签/自定义类型：以 `!` 开头的值（含 `!!str`、`!Foo`）。
- 块标量：以 `|` 或 `>` 开头的值（`|-`、`>2` 等同样拒绝）。
- 多行普通标量 / 多行引号字符串 / 跨行流式集合。
- 制表符（任何位置）；非法控制字符（`<0x20`、DEL、C1、U+2028/U+2029，换行除外）。
- 未闭合的单/双引号、未知转义、代理项 `\uD800` 一类转义。
- 缩进不一致、缺少 `:` 分隔符、映射中出现序列项、顶层不是映射、空输入/纯注释。
- 重复 key（同一映射内，含流式映射；不同层级同名合法）。
- 流式集合未闭合或末尾有多余内容；以 `@`、`` ` ``、`%`、`? `、`,`、`]`、`}`、`:` 等保留字符开头的裸值。
- 输入 UTF-8 超过 65536 字节。

出错时 `json` 一定为 null；错误条数上限 20。

## 2. ModuleCapabilityConverter

API：

```java
ModuleCapabilityConverter.Result convert(File zip);              // 只读 ZIP
ModuleCapabilityConverter.Result convert(File zip, String name); // 指定展示用来源名
ModuleCapabilityConverter.Result fromSnapshot(ModuleSafety.ModuleSnapshot snapshot);
```

`Result` 字段：

| 字段 | 含义 |
| --- | --- |
| `json` | 生成的能力包 JSON；阻塞错误时为 null |
| `canGenerateExecutablePack` | 有动作、无阻塞错误时为 true；空动作时为 false（但 `json` 仍含 `actions: []` 供预览） |
| `id` / `originalId` | 清洗后的能力包 id / 原始模块 id |
| `name` / `version` / `description` | 清洗后的模块元数据 |
| `actions` | 动作摘要列表（JSON 中也同样有序） |
| `red` | 可疑/未转换红名单：未支持属性、非法值、未识别脚本行、超 32 截断等 |
| `ignored` | 非危险忽略项：非法 hosts、重复动作、非支持文件等 |
| `warnings` | 清洗/回退/空动作/结构提示等 |
| `errors` | 阻塞错误（最多 20 条）；非空时 `json == null` |
| `sourceZipName` / `sourceZipSha256` | 来源 ZIP 文件名与 SHA-256 |
| `droppedActionCount` | 因超过 32 个而去重的动作数 |

### 只读输入

- 通过 `ModuleSafety.readZip(File)` 读取离线快照（该方法与 `ModuleSnapshot` / `Builder` 为
  public，可直接使用）。只使用其中的 `module.prop`、`system.prop`、`system/etc/hosts` 与
  `*.sh` / `*.bash` / `*.ash` 文本。
- 当前 `ModuleSafety.readZip` 的文本白名单不包含 `system/etc/hosts`，因此 `convert(File)`
  会在快照中缺少该文件文本时，按**精确 ZIP 条目路径** `system/etc/hosts` 只读读取一次
  （上限 1 MiB、严格 UTF-8、拒绝 NUL）。不使用 `..`、不解压、不执行。
- 其它文件一律不读取内容、不复制、不执行；在 `ignored` 中逐项列出（最多 200 条）并汇总警告。
- 不联网、不依赖 Root、不调用任何 shell/进程。

### 转换规则

- `module.prop`：
  - `id` 必须是 `^[a-z][a-z0-9._-]{2,63}$`；否则转小写、非法字符替换为 `-`、去掉首尾分隔符，
    加稳定前缀 `mod-`，最多 64 字符；仍不合法则回退 `mod-module`；原 id 保留在
    `Result.originalId` 并写警告。清洗可能导致不同模块 id 冲突。
  - `name`：控制字符/换行替换为空格、压缩空白、最长 80；空则回退为能力包 id。
  - `version`：必须 `^[0-9]+(\.[0-9]+){0,3}$`，否则回退 `"1"` 并警告。
  - `description`：同样清洗，最长 300；为空则 JSON 省略该字段。
- `system.prop`：逐行 `key=value`（忽略空行/`#` 注释，不剥离行内注释）。
  - `debug.*`：键 `^debug\.[A-Za-z0-9_][A-Za-z0-9_.-]{0,79}$`，值
    `^[A-Za-z0-9_.,:@/+\-=]{0,96}$`（与 `CapabilityPack` 完全一致，复制规则）。
  - ro.*：仅 `SessionSpoofPolicy.isAllowedProp(key)` 且 `validValue(key, value)` 的 9 个属性
    （`ro.boot.verifiedbootstate`、`ro.boot.flash.locked`、`ro.boot.vbmeta.device_state`、
    `ro.debuggable`、`ro.secure`、`ro.adb.secure`、`ro.build.type`、`ro.build.tags`、
    `ro.build.version.security_patch`）。
  - 合法项转 `{"type":"prop.set","key":...,"value":...}`；其余（含 `persist.*`、非法字符、
    超长值、非法 ro 值）进入 `red`，不写值内容。
- `system/etc/hosts`：忽略注释/空行，IPv4 必须是合法点分十进制且无前导零；host 需为含点的
  合法域名（转小写后校验，`localhost`、单标签、IPv6、通配符均不收）。每个合法 host 生成一个
  `{"type":"hosts.add","ip":...,"host":...}`；非法行/片段进 `ignored`。
- 脚本（`*.sh`、`*.bash`、`*.ash`）：只按行识别以下三种形式，**脚本内容永不写入 `json`**：
  - `setprop <key> <value>`（恰好 2 参数；支持单/双引号包裹的简单 token，不做转义/变量展开）；
  - `resetprop -n <key> <value>`（只支持 `-n` 与恰好 2 参数）；
  - `pm grant <package> <android.permission.*>`（包名与权限名按 `CapabilityPack` 正则校验）。
  - 允许键/值通过白名单后分别转 `prop.set` / `authorize.package`；未支持属性、非法参数、
    任何 shell 元字符（`; | & > < $ \` $ ( ) * ? [ ] { }`、反斜杠、未闭合引号、反斜杠续行）
    以及其它一切命令（curl/wget/mount/remount/rm/exec/su/循环/`if`/赋值/管道/重定向等）
    全部进入 `red`。整行 `#` 注释与 shebang 跳过；行内 ` #` 注释剥离（引号内保留）。
  - 脚本文件存在但文本未读取（超限/二进制/不可读）时，也进入 `red` 提醒人工审查。
- 去重与截断：
  - 与 `CapabilityPack` 相同指纹：`prop.set` 按 key、`hosts.add` 按 ip+host、
    `authorize.package` 按 package+permission。重复时保留首次出现，后续进 `ignored`。
  - 顺序：`system.prop` → `hosts` → 按路径排序的脚本。去重后最多保留 32 个动作，超出部分
    丢弃，`droppedActionCount` 计数，同时写入 `red` 与 `warnings`。
  - 去重后为 0 个动作：仍输出 `actions: []` 的 JSON 供预览，`canGenerateExecutablePack=false`，
    `warnings` 明确提示“不能生成可执行能力包”。
- 输出 JSON 顶层字段顺序：`format`、`id`、`name`、`version`、`description`（可省略）、
  `minSdk`、`maxSdk`、`actions`；固定 `format=1`、`minSdk=24`、`maxSdk=1000`。

## 3. ModuleConvertActivity（可选 UI）

- 通过 `ACTION_OPEN_DOCUMENT` 选本地 ZIP；复制到应用私有缓存（上限 64 MiB，不解析用户路径），
  后台线程调用转换器，分析后立即删除临时文件。
- 展示：生成 JSON、动作摘要、红名单、警告/忽略项、来源 ZIP 名与 SHA-256；不展示为可执行状态。
- 导出：仅当 `canGenerateExecutablePack` 为 true 时写
  `getExternalFilesDir("capability-convert")/<id>.json`（为空则回退 `getFilesDir()`），UTF-8。
  不自动启用、不安装、不执行、不联网。
- 启动时用 `AppIntegrity.isOfficial(this)` 校验官方签名，非官方直接 `finish()`。
- 需主线在 `AndroidManifest.xml` 注册（本代理未改 Manifest）：

```xml
<activity
    android:name=".ModuleConvertActivity"
    android:screenOrientation="portrait"
    android:windowSoftInputMode="adjustResize"
    android:exported="false" />
```

入口可由主线在工具箱/能力包页添加：
`startActivity(new Intent(this, ModuleConvertActivity.class));`。
未注册前不要启动该 Activity（会 `ActivityNotFoundException`）。

## 4. 主线集成步骤

1. **CapabilityPack 接入 YAML**：在现有 JSON 校验入口做格式分流：
   - 若去掉 BOM/空白后以 `{` 或 `[` 开头，走原 JSON 逻辑（保持当前行为）；
   - 否则调用 `CapabilityYaml.toJson(input)`；失败则把 `errors`（最多 20 条）写入
     `CapabilityPack.Result.errors` 并返回失败；成功则把 `r.json` 送入现有 JSON 解析/校验。
   - 不需要在 YAML 解析阶段重复业务字段校验。
   - 注意：YAML 输入上限 64KB 由 `CapabilityYaml` 检查；转出的 JSON 若超过 `CapabilityPack`
     现有的 64KB JSON 上限，会被 JSON 校验再次拒绝。这是安全行为，但可能误伤“紧凑 YAML +
     转义膨胀”的临界输入，主线可决定是否统一/放宽为“输入已校验”的提示。
   - `test/capability/CapabilityPackTest.testYamlRejected()` 目前断言 YAML 被拒绝；接入 YAML
     后需由主线更新该用例，否则旧测试会失败（本代理未改该文件）。
2. **Manifest**：按上文加入 `.ModuleConvertActivity`。
3. **入口**：在主线选择的页面（Toolbox/Capability/Main）加跳转按钮；能力包页可同步放宽文件
   选择提示为 `.json/.yaml/.yml`（本代理未改 CapabilityActivity）。
4. **build.sh**：`src/com/dsh/perf/root/*.java` 通配编译已自动包含新增 3 个类，**无需改编译
   命令**；测试需新增一行（由主线加，本代理未改 build.sh）：
   `sh test/convert/run.sh`。
   该测试会一并编译 `CapabilityYaml`、`CapabilityPack`、`SessionSpoofPolicy`、`ModuleSafety`
   及其现有依赖；若主线后续拆分类名/签名，请同步调整 `test/convert/run.sh` 的编译清单。

## 5. 测试

```sh
sh test/convert/run.sh
# 期望输出：
# CapabilityYamlTest 通过项数：371
# ModuleCapabilityConverterTest 通过项数：107
```

覆盖：合法能力包 YAML、映射/序列嵌套、引号/转义、注释/空行、流式集合、重复 key、tab、
锚点/别名、标签、多文档、块标量、未闭合引号、坏缩进、空输入、控制字符、超 64KB、
嵌套深度；转换器的 system.prop（debug/ro/未支持）、hosts 合法/非法、脚本可识别行与
curl/mount/rm/su/管道/变量赋值、module id/version/name/description 清洗、超 32 动作、
空动作、缺 id、临时 ZIP 只读转换（含 hosts 回退读取、二进制文件忽略、脚本内容不进入 JSON）、
YAML→CapabilityPack 集成、转换产物→CapabilityPack 校验。

定向 javac（android-23 + libs，`-sourcepath src`，仅编译 3 个新类及其传递依赖）通过；
未运行完整 `build.sh`，未使用真机或模拟器，未执行任何模块脚本。

## 6. 未实现 / 风险

- YAML 仅为安全子集：不支持多行标量、锚点/别名（为安全直接拒绝）、标签、复杂键、多行流式、
  注释内的多行流式；未加引号的 `&`/`*` 会被拒绝（可用引号包住）。
- 字符串不做大小写/yes-no 等隐式布尔转换；未加引号的 `version: 1` 是整数，能力包要求
  `version` 为字符串，因此需写 `version: "1"`。
- hosts `localhost`、IPv6、通配符不转换；脚本只识别极简单行，真实模块的大量脚本内容必然
  进入红名单，转换结果不等于模块完整行为。
- id 清洗可能使两个不同模块映射到同一能力包 id；导出时同名文件会覆盖。
- 转换器 API 本身不校验 APK 官方签名（由 Activity 入口校验）；任何调用方都应先做
  `AppIntegrity.isOfficial` 或等价信任判断，且能力包仍需二次校验/用户确认。
- ModuleConvertActivity 未注册前不可达；UI 缓存复制上限 64 MiB，小于
  `ModuleSafety.MAX_ZIP_BYTES`（256 MiB）。
