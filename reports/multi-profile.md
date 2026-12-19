# 多内核 GLK1 profile 改造报告

2026-12-18。范围：`GhostRoot.java`、`assets/ghostroot/*`、主机测试；未改
`MainActivity` / `HotStartModules` / `RootBridge` / `ModuleSafety` / native /
`external` / `AndroidManifest`，未操作手机、未运行 exploit、未安装 APK。

## 1. 结论

- 82 个 GLK1 profile 已原样打包到 `assets/ghostroot/profiles/<release>.bin`，
  索引 `assets/ghostroot/profiles/index.tsv` 记录 `release`、asset 文件名、SHA-256。
- 运行时按当前完整 `os.version` 在 82 项中**精确匹配**；索引自身 SHA-256、命中
  profile 的 SHA-256、GLK1 头部及头部 release 全部校验，不符合/损坏/未知内核拒绝。
- 旧 `profile.bin` 与 `PROFILE_RELEASE/PROFILE_SHA256` 常量保留；仅当索引资产
  缺失（旧打包）时作为 Xiaomi 14 单一 profile 的兼容兜底。
- 当前 Xiaomi 14 release `6.1.138-android14-11-g0c3d559bcd85-ab14529422`
  仍在支持范围内；SDK 31+/arm64-v8a 主 ABI 门槛不变。
- `sh test/root/run.sh`：`passed=71 failed=0`；`sh build.sh` 通过；APK 内 82 个
  profile、索引、旧 profile 与工作区 `assets/ghostroot/` 逐字节一致。

## 2. 改动文件

| 文件 | 说明 |
| --- | --- |
| `src/com/dsh/perf/root/GhostRoot.java` | 多 profile 索引加载/校验、精确匹配、新 API、run 使用命中 profile |
| `assets/ghostroot/profiles/*.bin` | 82 个上游 profile，原样复制 |
| `assets/ghostroot/profiles/index.tsv` | 82 行索引，含 release / asset / sha256 |
| `assets/ghostroot/NOTICE.md` | 更新为 82 profile 来源、归档哈希、索引/兜底说明 |
| `assets/ghostroot/LICENSE` | 原样保留 Apache-2.0（未修改） |
| `assets/ghostroot/profile.bin` | 原样保留旧 Xiaomi 14 profile 作兼容兜底 |
| `test/root/run.sh` | 纯 JVM 主机测试入口 |
| `test/root/com/dsh/perf/root/GhostRootProfilesTest.java` | 82 profile/哈希/匹配/拒绝/兜底测试 |
| `test/root/stubs/android/**` | 主机测试用最小 Context/AssetManager/Build/PackageManager 桩 |
| `reports/multi-profile.md` | 本报告 |

`build.sh` 未改：现有 `aapt -A assets` 已自动打包新增 profiles，签名/输出契约不变。

## 3. 资产与来源（署名/许可证）

- 82 个 `.bin` 与上游导出包 `GhostLock-kernel-profiles.zip` 逐字节一致（82/82，
  合计 154,848 字节）。该 zip 的 SHA-256：
  `981523aa170d459953602731e9187b5c986fd9399e52da92d800fe2abcf31e03`。
- 该导出包由 LSPosed/LSPrivilege 源码快照 commit `9475f1194f`（2026-11-26）的
  `profile-core` / `ProfileExporter` 从上游
  `app/src/main/assets/kernel_profiles/` 生成；与既有 NOTICE 中记录的
  `pre-release`（`ca9ff828`）profile 线格式相同，Xiaomi 14 profile 的 SHA-256
  `be6160ded060fbdaeee03e3ae89bac618045119fa428ebcc9673d3810cf9e39c`
  与 release 资产一致。
- 上游许可证 Apache License 2.0 全文保留在 `assets/ghostroot/LICENSE`；
  来源写入 `assets/ghostroot/NOTICE.md`，未改动第三方二进制或任何 profile 字节。
- 全部 82 个文件的文件名与 GLK1 头部 release 逐一比对，**0 个不一致**，无跳过或
  修正项。

### 索引格式与固定哈希

`assets/ghostroot/profiles/index.tsv`：

```
# 注释
<release>\t<asset 文件名>\t<sha256>
```

index 文件本身 SHA-256：
`bc9ed0cb7d1445da62d2b1402a92193264038df1aff51ca1d345e85a766ce9f6`，
固定在 `GhostRoot.PROFILE_INDEX_SHA256`。修改索引后必须同步该常量和导入列表；
测试会检查这一点。索引内 asset 名强制为单层 `.bin` 文件名，拒绝 `/`、`\`、`..`。

## 4. GhostRoot 行为与 API

- 保留常量：`PROFILE_RELEASE`（旧 Xiaomi 14 release）、`PROFILE_ASSET`、
  `PROFILE_SHA256`；`MainActivity` 当前引用 `PROFILE_RELEASE` 仍可编译。
- 新增常量：`PROFILE_INDEX_ASSET`、`PROFILE_DIR`、`PROFILE_INDEX_SHA256`。
- 新增条目类型：`GhostRoot.KernelProfile`（`release`、`assetName`、`assetPath`、
  `sha256`）。
- 新增 API：
  - `static KernelProfile profileForCurrent(Context)`：按当前 `os.version`
    精确匹配并校验，返回条目或 `null`；不检查 SDK/ABI。
  - `static String currentProfileRelease(Context)`：命中 release 或 `null`。
  - `static List<KernelProfile> parseProfileIndex(String)`
  - `static KernelProfile findProfile(List<KernelProfile>, String)`
  - `static String verifyProfile(KernelProfile, byte[])`
  - `static String supportReason(int, String[], String, List<KernelProfile>, byte[])`
    纯 JVM 可测版本。
- 原有 API 保持：`supports(Context)`、`supportReason(Context)`、
  `supportReason(int,String[],String,byte[])`（标记 `@Deprecated`，只认旧单 profile）、
  `currentKernelRelease()`、`releaseFromProfile(byte[])`、
  `findManagerKsud(Context)`、`run(...)` 各重载及 `Result/Listener/Cancel`。
- `supports/supportReason`：先检查 API 31+ 与 arm64-v8a 主 ABI；再读取并校验索引
  （索引缺失才走旧 profile.bin 兜底）；按 `System.getProperty("os.version")`
  （为空时读 `/proc/sys/kernel/osrelease`）精确命中；读取命中 asset 并校验索引
  SHA-256 与 GLK1 头部。任何失败返回中文原因。
- `run`：先调用 `supportReason`；实际执行时重新解析命中条目，把对应 profile 字节
  写入 native stdin，日志打印 `profile=<release>，asset=<文件名>`。旧版写死
  `PROFILE_RELEASE` / `profile.bin` 的路径已移除（兜底路径除外）。
- 防篡改：索引哈希固定于代码；单个 profile 哈希固定于索引；profile 头部 release
  必须等于索引 release；asset 路径拒绝穿越。

主代理接入建议：

```java
String rel = GhostRoot.currentProfileRelease(this);
if (rel != null) {
    String lower = rel.toLowerCase(Locale.US);
    // 用 lower 匹配方案中的 kernel/build 文本
}
```

在 MainActivity 切换到该方法前，方案列表仍只按旧 `PROFILE_RELEASE` 高亮 Xiaomi 14；
支持状态查询已自动覆盖全部 82 个 profile。

注意：`profileForCurrent` / `currentProfileRelease` 每次都会读取并校验索引和命中
profile（防篡改，不做进程内缓存），不要在 `schemeCanRunBuiltIn` 这种逐行调用的位置
反复读取；主代理应在一次 render/刷新里取一次结果后复用（`supports` /
`supportReason` 同理）。

## 5. 验证

- 主机测试：`sh test/root/run.sh` → `passed=71 failed=0`。
  覆盖：82 条索引字段、82 个文件名/头部/哈希、合计字节数 154,848、索引固定哈希、
  通过 Context 解析全部 82 个 release、未知内核拒绝、前缀/后缀不模糊匹配、
  翻转字节/错误哈希/头部 release 不符/坏魔数/截断拒绝、索引格式拒绝、索引被篡改
  或命中 asset 缺失拒绝、旧索引缺失兜底（Xiaomi 14 支持、其他内核拒绝、损坏拒绝）、
  SDK/ABI 门槛、Xiaomi 14 在当前 os.version 下支持。
- 构建：`sh build.sh` 通过（`javac` → d8 181 class → aapt → align/sign）。
  当次 APK `out/root.apk` 729,196 字节，SHA-256
  `5a4b6812f107056cb25c47078b0a62d44f2df73fd853e0bf49b65643e2aa1ef9`
  （后续其他人改动可能改变此值）。
- APK 检查：`unzip`/`aapt` 均列出 82 个 `assets/ghostroot/profiles/*.bin`；
  索引 SHA-256 与源文件一致；解包后 `diff -rq assets/ghostroot` 全等；
  `assets/ghostroot/profile.bin` 仍在。

未做：真机运行、exploit 执行、APK 安装、UI/Activity 操作、原生引擎测试。

## 6. 风险与限制

1. native 仍是 arm64-v8a ELF64 预编译引擎，仍要求 API 31+、`extractNativeLibs=true`
   和 `nativeLibraryDir/libghostlock.so`；其他 ABI/旧 Android 仍不支持。
2. 82 个 profile 只覆盖索引列出的确切 `uname -r`；未知内核现在明确拒绝。profile
   不包含机型/codename/补丁字段，同一 release 跨机型是否安全仍依赖上游证据；
   本实现不额外做机型匹配（保持与上游“精确 uname”一致）。
3. profile 与 native 版本绑定：本次沿用 602 引擎与 607 同格式 profile；未来上游
   改变 GLK1 section/route/backend 时需重新配对，不能永久通用。
4. 兼容兜底会接受索引缺失的旧打包，但只用固定 SHA-256 的 Xiaomi 14 profile；
   索引存在但损坏时严格拒绝，不静默回退。
5. 旧 `PROFILE_RELEASE` 仍供 MainActivity 编译；若主代理不替换，方案列表的
   “本机内核命中”只显示 Xiaomi 14。应使用 `currentProfileRelease(Context)`。
6. 所有 profile 仍按 Apache-2.0 分发；后续若引入其他来源 profile，须单独核实
   许可证，不能只照搬本索引。
