# 调频·Root 静态 QA 审计报告

- 生成时间（本机时区）：2026-12-19T19:24:32+08:00
- 项目目录：`/root/workspace/rootapk`
- 脚本：`test/static/qa_static.py`
- 运行方式：`python3 test/static/qa_static.py`（从项目根目录或任意目录均可）
- 汇总：**FAIL** — PASS 39 / FAIL 1 / WARN 0；脚本退出码 1

- git HEAD: `93a13b4`
- git 工作树：有未提交改动（ M .gitignore； M AndroidManifest.xml； M README.md； D assets/legal/01-terms.md； D assets/legal/02-root-risk.md； D assets/legal/03-owner-auth.md； D assets/legal/04-permissions.md； D assets/legal/05-privacy.md； D assets/legal/06-third-party.md； D assets/legal/07-automation.md； M build.sh； D dsh.keystore； M res/mipmap-hdpi/ic_launcher.png； M res/mipmap-mdpi/ic_launcher.png； M res/mipmap-xhdpi/ic_launcher.png）
- 授权守卫匹配基线：按 `hasDeviceAuth`、`authEpoch` 及同类 `*Auth*` 标识静态匹配；当前快照未发现 `authEpoch` 时以 `hasDeviceAuth` 为准（源码若有并发修改，请以本报告 SHA-256 快照为准并重跑）。

> **基线说明**：本报告是脚本运行瞬间对工作树与 `out/root.apk` 的只读快照。`out/root.apk` 仅代表运行当时已存在的构建产物（可能早于当前源码），不代表最终构建。源码若在审计后继续改动，请重新运行脚本。

## 结果汇总

| 编号 | 结果 | 检查项 | 说明 |
| --- | --- | --- | --- |
| `MANIFEST_PACKAGE_SDK` | **PASS** | 包名 com.dsh.perf.root 与 minSdk 24 / targetSdk 28 | package=com.dsh.perf.root，minSdk=24，targetSdk=28 |
| `MANIFEST_PERMISSIONS` | **PASS** | 申请 INTERNET、Shizuku API_V23、启动历史、安装 APK、可选通知与悬浮球权限 | 声明的权限：['android.permission.INTERNET', 'android.permission.RECEIVE_BOOT_COMPLETED', 'android.permission.REQUEST_INSTALL_PACKAGES', 'android.permission.POST_NOTIFICATIONS', 'android.permission.SYSTEM_A… |
| `MANIFEST_BACKUP` | **PASS** | allowBackup=false | application android:allowBackup=false |
| `MANIFEST_EXPORTED` | **PASS** | MainActivity、ShizukuProvider 与系统绑定磁贴 Service exported=true 且仅 MainActivity 带 LAUNCHER | exported=true: ['com.dsh.perf.root.MainActivity', 'com.dsh.perf.root.PinnedTileService', 'rikka.shizuku.ShizukuProvider']；带 MAIN/LAUNCHER: ['com.dsh.perf.root.MainActivity']；MainActivity exported=tru… |
| `SHIZUKU_PROVIDER_META` | **PASS** | ShizukuProvider 受系统权限保护且 V3_SUPPORT meta-data=true | Provider 配置完整：authorities=com.dsh.perf.root.shizuku，exported=true，enabled=true，multiprocess=false，permission=INTERACT_ACROSS_USERS_FULL；meta-data V3_SUPPORT=true。API_V23 以 uses-permission 声明，由 MANIFE… |
| `LEGAL_FILES_DECL` | **PASS** | LegalDocs.FILES 恰好 2 份协议（01-device-auth / 02-risk）且 TITLES 对齐 | 解析到 2 个文件条目：['01-device-auth.md', '02-risk.md']；TITLES 2 个：['设备授权声明（简版）', '风险自担声明（简版）'] |
| `LEGAL_ASSETS` | **PASS** | 2 份协议文件与 FILES 一一对应且为非空 UTF-8 | 2 个文件，合计 2113 字符；均非空且 UTF-8 有效 |
| `LEGAL_PLACEHOLDERS` | **PASS** | 协议中占位符检查（应为 WARN） | 发现 0 处方括号占位符；未发现 |
| `DOCS_COUNT` | **PASS** | docs/ 文件数量 | 当前 7 个文件 |
| `GATE_CONSENT_VALID` | **PASS** | consentValid() 门禁存在并绑定 accepted/版本/文档哈希 | consentValid() 检查已接受标志、协议版本与 2 份协议整体哈希 |
| `GATE_WELCOME` | **PASS** | buildWelcome() 页面加载路径不调用设备/网络/提权代码 | 页面加载路径未命中；1 处位于用户点击回调内，交由点击门禁/3 秒倒计时/采集点检查验证 |
| `GATE_ONCREATE` | **PASS** | onCreate() 的设备读取受 consentValid 保护 | 命中 2 处，均位于 consentValid 守卫内；首次启动不读取设备/不联网 |
| `GATE_RENDER` | **PASS** | render() 在设备读取前重置未同意页面 | 检测到 page>=P_HOME && !consentValid() → P_WELCOME；设备读取位于守卫之后（L447） |
| `GATE_SAVE_CONSENT_CLICK` | **PASS** | saveConsent 与设备读取仅发生在用户点击之后 | 所有 saveConsent 调用均在点击回调内，未在点击/保存之前读取设备 |
| `GATE_WELCOME_SINGLE` | **PASS** | 单页「使用协议」与风险开关/完整说明入口（P_DETAILS），旧 7 文档流程已移除 | P_WELCOME 单页使用协议，风险开关默认关闭，完整说明经 P_DETAILS 打开并遍历 LegalDocs.FILES；P_DOC/P_FINAL/buildDoc/buildFinal 均已移除 |
| `GATE_COUNTDOWN_3S` | **PASS** | 「同意并进入」需 3 秒倒计时 + 接受风险开关，点击后先 saveConsent 再读取设备 | secondsLeft 初值 3、1 秒步进、完成后 ready=true；按钮初始禁用，点击内先校验 ready 与开关，再 saveConsent()，之后才 DeviceInfo.collect |
| `GATE_COLLECT_SITES` | **PASS** | 所有 DeviceInfo.collect 仅在 consentValid 守卫或带门禁的用户点击路径中 | 扫描到 3 处 DeviceInfo.collect，均位于 consentValid 守卫内或通过 3 秒倒计时/开关守卫的点击路径 |
| `AUTH_DEFINITION` | **PASS** | 授权守卫定义存在（hasDeviceAuth / 同类 helper） | hasDeviceAuth() 存在；当前匹配 hasDeviceAuth/authEpoch 等标识 |
| `AUTH_CHECKROOT` | **PASS** | checkRoot() 授权守卫 | 方法内先校验授权守卫，再调用 RootBridge / su 调用 |
| `AUTH_STARTSEARCH` | **PASS** | startSearch() 授权守卫 | 方法内先校验授权守卫，再调用 Net.request 网络请求 |
| `AUTH_ONLINE` | **PASS** | doOnlineDiagnose() 授权守卫 | 方法内先校验授权守卫，再调用 Engine.onlineDiagnose 联网诊断 |
| `AUTH_MODULE_READ` | **PASS** | 模块读取路径 loadModulesAsync() 授权守卫 | 方法内先校验授权守卫，再调用 RootBridge 模块/进程读取 |
| `AUTH_BASELINE_NOTE` | **PASS** | 授权匹配基线（helper/epoch） | 源码中出现 authEpoch，核验时按 hasDeviceAuth/authEpoch 等标识匹配 |
| `SHIZUKU_BUILD` | **PASS** | build.sh 走 AIDL 并打包 Shizuku API 13.1.5（api/provider/aidl/shared） | AIDL 编译 IShellService.aidl，四件套 jar 13.1.5 均在 libs/ 且被 build.sh 打包 |
| `SHIZUKU_PERMISSION_FLOW` | **PASS** | Shizuku 权限申请仅在点击且本机授权后发起，绑定需已授权 | requestShizukuPermission() 先检查 hasDeviceAuth，且调用点位于点击回调；bindShizuku() 先检查本机授权与 Shizuku 权限 |
| `SHIZUKU_BIND_GUARD` | **PASS** | Shizuku 绑定前检查 binder 与权限，读取仅在已绑定 UserService 上进行 | bind() 要求 binderAlive 且 hasPermission；读取方法在 service 绑定时才调用 |
| `SHIZUKU_REVOKE_UNBIND` | **PASS** | 撤回全部同意时释放 Shizuku UserService 绑定 | 撤回点击回调内调用 ShizukuBridge.unbind() |
| `KEY_LOGS` | **PASS** | 源码中无 Log.*key / System.out 打印 API Key | 未发现日志/标准输出包含 apiKey/eKey/engine_key/Authorization/Bearer |
| `KEY_PLAINTEXT_WRITE` | **PASS** | engine_key 不以明文写入 SharedPreferences（SecretStore 内部加密持久化除外） | 未发现明文 engine_key 写入 |
| `KEY_LOAD_PREFS` | **PASS** | loadEnginePrefs 读取 API Key 经 SecretStore | loadEnginePrefs() 通过 SecretStore 读取 API Key |
| `KEY_SECRETSTORE` | **PASS** | SecretStore 实现关键模式 | 已实现；检测到 Android Keystore/KeyStore 与加解密模式；主线已引用 SecretStore |
| `NET_OPENURL` | **PASS** | openUrl 仅允许 https | 校验仅允许 https://；未见放行 http:// 的分支 |
| `NET_URLPOLICY` | **PASS** | UrlPolicy 实现关键模式与接入 | UrlPolicy 已实现（含 https 限制/拒绝路径），且被其他源码调用 |
| `APK_BASELINE` | **PASS** | out/root.apk 存在并校验 | package=com.dsh.perf.root versionCode=59 versionName=0.35.1 minSdk=24 targetSdk=28 launchable=com.dsh.perf.root.MainActivity perms=['android.permission.INTERNET', 'android.permission.RECEIVE_BOOT_COM… |
| `APK_MANIFEST_MATCH` | **PASS** | 基线 APK 与当前 Manifest 关键字段一致 | package/minSdk/targetSdk/权限一致（TLS 配置等不在 badging 对比范围） |
| `APK_SIGNATURE` | **PASS** | apksigner verify 验签 | 验签通过 |
| `APK_STALENESS` | **PASS** | 基线 APK 与当前源码的新旧关系 | out/root.apk 不早于当前清单/Java 源码（仍仅为当前快照，不代表最终发布产物） |
| `DOCS_RELEASE_CONSISTENCY` | **FAIL** | README/RELEASE/Manifest 版本、APK 哈希、占位 URL 与 LICENSE 一致 | version=0.35.1 versionCode=59；README 标题版本与 Manifest 不一致（期望 0.35.1）；RELEASE.txt 未包含版本 0.35.1；RELEASE.txt 的 versionCode 与 Manifest 不一致（期望 59）；RELEASE.txt 的 APK SHA-256 与 out/root.apk 不一致（实际 47e08436100… |
| `BACKGROUND_HARNESS_BOUNDARY` | **PASS** | 后台隔离回滚脚本、静态自检、SELinux 边界文档齐全且无前台 UI/真实授权 | 齐全 |
| `I18N_ENGINE_PERMISSION_VERIFY` | **PASS** | 英文资源全覆盖、控件接线、权限受限分支、APK 内探针与私有命名空间复核脚本 | 齐全 |

## 源码快照 SHA-256

| 文件 | SHA-256 |
| --- | --- |
| `AndroidManifest.xml` | `fecd30455fa244ac2d4b8a6696e0957157b932de4e298aed60f83d870dd6ec1d` |
| `src/com/dsh/perf/root/AboutActivity.java` | `7350c0f361e46c0475f18055324530af22a97175270e614cd80d08303f5b0891` |
| `src/com/dsh/perf/root/AccessGate.java` | `ec9eaf28df580946fac5c7a9f89cbef6264d34853f9f770960870be020b341a5` |
| `src/com/dsh/perf/root/AiBudget.java` | `91869e270b45d1e9d0a911c76b19566979a9550078a01274972c792bc505391b` |
| `src/com/dsh/perf/root/AiEnhancer.java` | `8ab422738e645ce5dd51ace6f981501b7429e1b09e3b3e82f897b0922f826261` |
| `src/com/dsh/perf/root/AiKeyStore.java` | `8e3dca92a91a6a38e5c53d87b50fc583e5385d09890bd2e0b3929a875ee0dd18` |
| `src/com/dsh/perf/root/AiSettings.java` | `caafe9cf7e815eae95b510d1230d84a324751d5b8c463057625e34129316e9f3` |
| `src/com/dsh/perf/root/AiSettingsActivity.java` | `d9e1cb61e01c392feaf35126b9e8de50b08f99fa123c49a81764e0692fd1b0f7` |
| `src/com/dsh/perf/root/AntiDetect.java` | `35b13bc9571a5a69118addb8f05be374f537a6230d9ea41eea1d8aa8e254fc5e` |
| `src/com/dsh/perf/root/ApkInstallHelper.java` | `319d7dadd725c8e55037fc09b7b22e85fa4fc714712a98e6be0adf4ce6e7b995` |
| `src/com/dsh/perf/root/AppIntegrity.java` | `d9e661f22119412c069829eafb73683104b2582525dd3e5c3411e42e82419903` |
| `src/com/dsh/perf/root/AppInventory.java` | `b7467545e85290e921c0a64105c2434dc91b6ee670085db6a1c3be36eb8a1c8d` |
| `src/com/dsh/perf/root/AppliedPack.java` | `2ba45e4af87fed0227753e4af8e8bc2b1508fe3de2b9804e0d4fc5cb7f714bf3` |
| `src/com/dsh/perf/root/AutoTriggers.java` | `5a03616a89ef243850897dd37cd4c1d9d726a6d2eb0ef570bf58b25c36efa7c3` |
| `src/com/dsh/perf/root/AutomationActivity.java` | `1cf1519d12d54c988bd840dbda11553e6ea86704f707acdeda3bfae72a515e97` |
| `src/com/dsh/perf/root/AutomationFailure.java` | `006d8efbb293a182e54046bc96282024b9907f20431da17a8d51d9356c7eb912` |
| `src/com/dsh/perf/root/AutomationPolicy.java` | `23e9395737625f9d2c92477cb1b98b0eb1fa5616e2ddd938514a69678f217600` |
| `src/com/dsh/perf/root/AutomationService.java` | `8df91de801b7406e0ca89a38b4f7c224cdef43a2076b65e90a5cd34c8dde40cb` |
| `src/com/dsh/perf/root/AutomationStore.java` | `638679a8ce8e270155b5e7acece41878781be3e15c5bc58e8084ce9d53b18385` |
| `src/com/dsh/perf/root/BatteryDetailHelper.java` | `564c83f25a788c6e6d1474a356c6271914592deb8418eed6d5eb60bfc796eafa` |
| `src/com/dsh/perf/root/BatteryReader.java` | `9a40b3f2778a4c8972fee2ffafbc100f3f652a48e0d17ba968ef2fda931b51cb` |
| `src/com/dsh/perf/root/BootGuard.java` | `f5ace952fe1e0c5f959bb5a8630a576108347ad913a19eef07e39f78299515ba` |
| `src/com/dsh/perf/root/BootGuardActivity.java` | `f24757d7f096aebb0e548c740384d76cffc5f486d00ee388a7d97b877880cbde` |
| `src/com/dsh/perf/root/BootGuardCore.java` | `2acc3390166eed7020ec0ba2b26bd550b2627458bbd589a2a8e353aa7cc6d952` |
| `src/com/dsh/perf/root/BootHistory.java` | `e92524b8d2146b50ede4005dc6db989bf5e19fa176e5207ffa552a23ddc45766` |
| `src/com/dsh/perf/root/BootReceiver.java` | `927c4d8b9eac46b5c66af66564bc46341331ba77155b756023c7f74d16d80b08` |
| `src/com/dsh/perf/root/BootStorm.java` | `f9a1c85a33a444773fe7e1e59e0c91f351dac2e0b42306beb99755c22cd13eaa` |
| `src/com/dsh/perf/root/BuildAudit.java` | `e6fefbfc585cfb5af4c0ca91edf6cca58e3432dbc6fa1e2f841171ab89b66def` |
| `src/com/dsh/perf/root/CapabilityActivity.java` | `bbd670468178d963982e21df1941ee3cbbf36c10ec63afb55c30c5a3a0911bc1` |
| `src/com/dsh/perf/root/CapabilityConflictCheck.java` | `6a9899599d65e9a0a31e3f966d76f210d39bb8b184bf2ae7496f27a8b02361aa` |
| `src/com/dsh/perf/root/CapabilityExecutor.java` | `e95e3e68272792cd6f3c0c19335096488b26c4578ae375839e8cf2345ce33f87` |
| `src/com/dsh/perf/root/CapabilityExporter.java` | `29f342eab6719abdb4060a0543bd05b23b9e9de87ac40ab190cb6bfbfbbfad63` |
| `src/com/dsh/perf/root/CapabilityPack.java` | `578ff57e7011978971338e36143f429e3f18cd699fba7e7fc6c2fb83d5ba0fd4` |
| `src/com/dsh/perf/root/CapabilityReport.java` | `9a7f7da712710bd09c75f2ef7ad787e6feaca3d4ed49f3bba4ffaf889f5b14b6` |
| `src/com/dsh/perf/root/CapabilityReportStore.java` | `954eeb4e68cade61ac78ac7da7b291b82f5e264a6e13397ebbe23a28aea13927` |
| `src/com/dsh/perf/root/CapabilityStore.java` | `9458568f35dae6f81cfb0466df877f87925bbb3f27f8b040dc7737c77f3fdb9f` |
| `src/com/dsh/perf/root/CapabilityVerifyMain.java` | `6d1473c4d26ee6630dd8a179a93baa1d2949ef28fd8619a7a77bb8db38ce0e45` |
| `src/com/dsh/perf/root/CapabilityYaml.java` | `91506d1b626069e061e96fbd7f52bb1bb6cca629d45948367aea26ab18d7c0d1` |
| `src/com/dsh/perf/root/Catalog.java` | `33c38270e9f62e71e69a01b335be7cef8565de163a31db9bfff672498d9f265d` |
| `src/com/dsh/perf/root/ChannelRuntime.java` | `d352e6340d7b70d9481d8435866b8878b317be56154387b091657fbb56538789` |
| `src/com/dsh/perf/root/ChannelSupervisor.java` | `ba3d4510cf7a4256c67279a7763251aa01091151552506639104087ff9015708` |
| `src/com/dsh/perf/root/CommunityStats.java` | `595b322f53f143d2297926c2b0e89b1910ce1bf59c2230af021bd635d2c4eefe` |
| `src/com/dsh/perf/root/CompatActivity.java` | `cb07100c8337ef6469cd33826406775cbf32da2de5cf9ec901ec649d255e0d56` |
| `src/com/dsh/perf/root/CompatMatrix.java` | `a8fd37925941f828758f8d327d90954bfbaff141f8be019407e85792e5ee0c09` |
| `src/com/dsh/perf/root/CpuGpuBench.java` | `6b0c0473c0e99a832c2143370d4cc57dfb642f338efe68b24bdaa378356ed1da` |
| `src/com/dsh/perf/root/DaemonHealth.java` | `7b936b292b0ac744f28cbf1fb3f375c7efc5b2a4b13211adf2d94a5869b0c75a` |
| `src/com/dsh/perf/root/DaemonSupervisor.java` | `c6faebb94735628c144a30f61a3d381e9cc4513188bf8dda392bd12f8b6cb1ed` |
| `src/com/dsh/perf/root/DangerActionActivity.java` | `e3d017294d6bc689795c07cb9db57fc6a10d1b6724f8fb1c4cd8781da84a453f` |
| `src/com/dsh/perf/root/DataSheet.java` | `535c9eff44e47b75d7f76884efa8ce1bc58ebaf0d8d542a09b0dc00f52dbac0a` |
| `src/com/dsh/perf/root/DeviceInfo.java` | `d4e824e488068aaf9e2629e3e480d1b7bcd2a3b1528ecc4ff632139d8fbd268d` |
| `src/com/dsh/perf/root/DeviceMetrics.java` | `d4741d73e5ad82cd82f16f30e8fd1349fb1dc87351a32063c5b4554889b0edbe` |
| `src/com/dsh/perf/root/DeviceTools.java` | `2aba87bdc167f386155f675c8d7f25f64bc2b396706dd70a74e467f4c8f6628c` |
| `src/com/dsh/perf/root/DiagAssets.java` | `2f9f4c489f9454116a381d0cfa008f6839f4f74a3538a616f370d5bed8d4cba3` |
| `src/com/dsh/perf/root/DiagEngine.java` | `fdc9241f1f1a4b53efe02e5d0ecbea8aaa85941e7f68bc66c3e2d5fb47d6c1d7` |
| `src/com/dsh/perf/root/DiagnosticActivity.java` | `64de8af9bacf0f38f36e69277e3a54e4a7ae1782f0ccbb05ffac38a837290e10` |
| `src/com/dsh/perf/root/DiagnosticClipboard.java` | `3fef3ee82d24221a121753f653d8b60d277c54d55ea38863486bfb65b882dfa6` |
| `src/com/dsh/perf/root/DiagnosticPack.java` | `9a71c7e727e799f8746aab6ac250945a5ec11c29acec464378f1d49a14edbddf` |
| `src/com/dsh/perf/root/DiagnosticProvider.java` | `49a616c53b7bd708c5ea831daf00c2d16ac6a88884dbff6b2c03daa37acdc164` |
| `src/com/dsh/perf/root/DiagnosticsSummary.java` | `b39dc9a92f9ae228307dbe93d00f45bcaa8fc6e4d5552f3df042482354259a66` |
| `src/com/dsh/perf/root/En.java` | `7d71ecc5d487a32720dbf874e6b7eab6f2e38a57eb9cc6aa854f3906e3a929b6` |
| `src/com/dsh/perf/root/Engine.java` | `69385e33b6aa6d0f38fb59dac3d88a583ff0652df4495f5db868df4e0a9246dd` |
| `src/com/dsh/perf/root/EngineGuard.java` | `e23dc18b736d1ecef153a6233670ab4b131a709899869b6e8c929eea7e54eccb` |
| `src/com/dsh/perf/root/EngineHubActivity.java` | `14f59f70a408361ca5b75e1be050fd0645a5ab98efe6e1d2c0695dfbb9108556` |
| `src/com/dsh/perf/root/EngineRegistry.java` | `b066f22e721ce98550e72e0978f160ea132ca54ee39e17ab9d6dbe650cc3f2d6` |
| `src/com/dsh/perf/root/EngineWizardActivity.java` | `8cf3537d9e8d93812b4e63784d0c73fd0d49d3457b5b73e46d65b06bbcddfc0e` |
| `src/com/dsh/perf/root/FeatureBuiltins.java` | `c6b73f82cc2b212b47ade647661e68fcfcd4f6c7577304efa627fd690818daae` |
| `src/com/dsh/perf/root/FeatureData.java` | `3190f36c02ecb30089dadc1ea5d5325923b2d5e7a8e231d5c691a82c914efd89` |
| `src/com/dsh/perf/root/FeatureMeta.java` | `6efae28326b8afc5d900ed94e7b772df44106279096a950184e816949b959bfa` |
| `src/com/dsh/perf/root/FeaturePlugin.java` | `da2ae62b760444f8950d3333de222b64c20d20fed4e860cfaa2d8cfc0773b3e8` |
| `src/com/dsh/perf/root/FeatureRegistry.java` | `af53f22e15f7e9d4c8d39e9c10f8f669456b6734e365f5de451c6133a60a9437` |
| `src/com/dsh/perf/root/FeatureStore.java` | `942779d446ce62dd00f7102abb0649d8df2c75ffae3b6119c3acab9182a45276` |
| `src/com/dsh/perf/root/FeatureTileIntents.java` | `373d8d5ad262da484cc1373bf1df22f053b8b2de60871172457423c0759c9ab3` |
| `src/com/dsh/perf/root/FeatureUi.java` | `4b92afd96e80a8266c4c883dcff832fd8937f0145fe5518a3ba45e4991668a03` |
| `src/com/dsh/perf/root/FloatingBallService.java` | `00a28415ac68578202fe99dc9c98236472098c2254d6039af105b9b97ce91376` |
| `src/com/dsh/perf/root/ForegroundApp.java` | `ebcae6dd7be5532c44406f1016226233ec17010ffcbeec6784b1d66486c5076c` |
| `src/com/dsh/perf/root/ForegroundAppParser.java` | `06253eeb522520ffc03ce3d67ce77094bda93a6e7b9a2c575a2f88316cbc948c` |
| `src/com/dsh/perf/root/GhostLockEngine.java` | `298a3c65ae15547d869e41009e606a15e52c9e086201c32e7e22c8910b4f77b6` |
| `src/com/dsh/perf/root/GhostRoot.java` | `19b1b7c88a6b67fff18023dca2fb8e7b00798bb7d7a1d57635a01af52095edf0` |
| `src/com/dsh/perf/root/GlassDrawable.java` | `98d5f092fc0dc6ed09d2cd70def6d8924370b0ff0560f577ec86c496074efe4f` |
| `src/com/dsh/perf/root/GlassLoading.java` | `b5fffe4501e25ac34dbc8e4ccd5a430e112a35fa92439b559ab5f3389fa472dd` |
| `src/com/dsh/perf/root/GlassSheet.java` | `32835f22f6e35a65e896c26229e024c7a65e6fb27d1406d0c63f97cc1f3653af` |
| `src/com/dsh/perf/root/GlassSnackbar.java` | `3e07a5249137566cab267868d97745f856bf3bea09bb632fda2c4e1bb7c04155` |
| `src/com/dsh/perf/root/GpuClockPolicy.java` | `a62a38d4a7f6352b09189a6db734bbe14d4390f82774de81056e4f6388accc92` |
| `src/com/dsh/perf/root/GpuClockSampler.java` | `dcd0035392214e35eca19ea6ef51377f9fa1d0c904b9dbadcbc963fef90dea75` |
| `src/com/dsh/perf/root/HotStartModules.java` | `308b135ec69a6bda5c6994699a8af938f77200099764f7e9fd9270ff0d953f21` |
| `src/com/dsh/perf/root/I18n.java` | `1e8402a9f7197e07b09e6083588930ca929eff29639182aa5dcc721d3053e694` |
| `src/com/dsh/perf/root/InjectionControl.java` | `b7d13b98e8639a8c2d709ace211c26860165d15b29545c4c0cadb4670bdfc771` |
| `src/com/dsh/perf/root/InstallResultReceiver.java` | `4cfad65d95678ec497e40161b011075643526a2b8ac75f660511fa384b81e1c8` |
| `src/com/dsh/perf/root/IsolationActivity.java` | `e7b686a1b0369a53ec793af85b5b73f2d9d7d0d2e7fed8683388a181f02d004c` |
| `src/com/dsh/perf/root/IsolationAudit.java` | `1895ef6cd3a029b30380e472cbabe05817ec6b5ee39a1efb1bb302c48914abbd` |
| `src/com/dsh/perf/root/KernelPulse.java` | `5f5ac2e46c87651162a39d8c3decb30a6ca4d06fabf581320d5b9a99408d1051` |
| `src/com/dsh/perf/root/KernelRelease.java` | `6990f701bb32fa99a0499be0580a41305a0924a0063d24e29b4af8f2efa04b43` |
| `src/com/dsh/perf/root/KsudDownloader.java` | `31a6003fa0c1525f64d9d1dd3081047af398c5b05e20bd884dde88c6bb938613` |
| `src/com/dsh/perf/root/LanguagePolicy.java` | `908b115e4e98522145e49e82bc4a44c390841c7a613817f95a72b1a8fc586fe4` |
| `src/com/dsh/perf/root/LegalDocs.java` | `919417a835533957d9959283e00f9a2b2120a3d10a97dc679931f85c78075424` |
| `src/com/dsh/perf/root/LiquidBackgroundView.java` | `af30deea431f42543c21c015a406ab99a57cdccc4c96bf50c076315671f6a711` |
| `src/com/dsh/perf/root/LocalMemory.java` | `0340698cf7ccd48d7a831a76911ad69c7b7b8fd9062b595b43f715af6bc2fcf3` |
| `src/com/dsh/perf/root/LocalizedViews.java` | `ff5fd0060e55ed04fe6c306d02786587fbbf407c27308aac3cba29efe5e40ead` |
| `src/com/dsh/perf/root/LogTools.java` | `7f686c58b357b5f41eb069df2a4d9015539079cfe913454b460cbf251b08b73d` |
| `src/com/dsh/perf/root/MainActivity.java` | `af1cf6906eec1e4f24ce0473626f0885b937988c82c989d7001bd3107017f968` |
| `src/com/dsh/perf/root/MemoryStore.java` | `fca2ccc0190793c94d3e9ff32fef9729df9daa37d273c677793005db11a2e238` |
| `src/com/dsh/perf/root/MetricBus.java` | `c149097566f758509d8d7e175dec39aefdd5ef82e22c767cfa8e7663b9e06648` |
| `src/com/dsh/perf/root/ModuleCapabilityConverter.java` | `94ab7c8a7ac92193915b719807d747e2ee0f5add7996fd898d64e448ee38a3ea` |
| `src/com/dsh/perf/root/ModuleConvertActivity.java` | `f6b7fcfe2e8e07415ef9995801509113fcf5c1485153d475a5e29f61869ace28` |
| `src/com/dsh/perf/root/ModuleInstaller.java` | `bf3efca32bd2145a02d721d601d4abd985e1d728f5bf480150ecf24e8830ab05` |
| `src/com/dsh/perf/root/ModuleLogAggregator.java` | `c0d479054fedd676f17336b093b313d7e71801537a3692f23b551f54fd40ac28` |
| `src/com/dsh/perf/root/ModuleProbe.java` | `9686ab93cddbc6d93c25468f8e7c730a42ed867a1942108d778c4ea60b4c63fb` |
| `src/com/dsh/perf/root/ModuleRollback.java` | `fa949c3ae62c2297a7542caf6ae9daba121a14b11aadc62fb240e1c4093d5011` |
| `src/com/dsh/perf/root/ModuleSafety.java` | `faee9c34e465c269213927cab76c69d9c6592a7fb6a3eb3bb9862d30d46269b5` |
| `src/com/dsh/perf/root/ModuleStateSnapshot.java` | `21c561e977014204af6c6d33c2a5d500eb4d62794211669e6dfcf85a14861b2e` |
| `src/com/dsh/perf/root/ModuleUpdateCheck.java` | `3376a59a5996ee0dc47dd8464a2a732db55a620b75684fd7dc09291113166923` |
| `src/com/dsh/perf/root/Monitor.java` | `b58a642d51e863c362ea300faf713b500c4f27d4647a7b203640be1bdc229036` |
| `src/com/dsh/perf/root/Net.java` | `9dce8ee089bf98f42cab3453c4ba06dd25afaf40409b185094df98cdc1b5dc55` |
| `src/com/dsh/perf/root/PersistActivity.java` | `7771a0780959d335dc700b57e864d780508595183082b27fe6c1cc5565500b11` |
| `src/com/dsh/perf/root/PersistDryRun.java` | `192d39532776223bb3b5bb2e40cf481c50c44ef771232ae3a9752d6055b26b85` |
| `src/com/dsh/perf/root/PersistFacts.java` | `725dd5a5acd6f150f9051122c605b1778b88b6273b7fcd0f4ed310bf78fd4234` |
| `src/com/dsh/perf/root/PersistReport.java` | `0795d1900afb519a8a744ece45aba4d456356afaa8a6561c4692bbc9d6191b77` |
| `src/com/dsh/perf/root/PersistRoute.java` | `8a7a5eceb3ab24f4cee1373084db87507beaeeeb92db23d411320aecc7e2cffa` |
| `src/com/dsh/perf/root/PersistSignature.java` | `3edcbaa6546b880b461bb07ae39a07048a740e09cc4d7181f740fb30fda4ca5f` |
| `src/com/dsh/perf/root/PhoenixActivity.java` | `b750bad37eb996e8d7e0a627ca383c7aa6301632ec94479ac239e6f5d86f7730` |
| `src/com/dsh/perf/root/PhoenixService.java` | `0ff51547ba9b4945cf260eae0d3f9c3c9ae96bdeb310bb8d7bbd5d1979dadd39` |
| `src/com/dsh/perf/root/PhraseCatalog.java` | `761f7806a1e913644748206bd2c3f5ebfaa0d58e936b1fd1a82967ef663ecb8f` |
| `src/com/dsh/perf/root/PinnedTileService.java` | `3fc052aa146f652b8d35f5f4412c1ae25da2b9ab556adadd9e500d93d4b47416` |
| `src/com/dsh/perf/root/PlatformPolicy.java` | `2cbe71bfe1b6c20fc53759b27035fe2975e0c27cd9b4189e52387538464dafb8` |
| `src/com/dsh/perf/root/PlatformTuneActivity.java` | `d4b06a850a101cc2ff3f7700fb19fbb342321090007a32fb2b15f2fb7afb0491` |
| `src/com/dsh/perf/root/PlatformTuner.java` | `4661651e1cb13bc69ed6b796340a3675d2cc4ea2db2daad48ae62f39bd7d5326` |
| `src/com/dsh/perf/root/PrivacyRedact.java` | `29f3176e7f936eba24516901cd08ea34a97e6d271ecdc252d9d96c51ff607c7d` |
| `src/com/dsh/perf/root/ProfileMatcher.java` | `8c9aa7ec603759d997abe614850faf240f8512db5b062dfc9c3179f74a220f56` |
| `src/com/dsh/perf/root/QuickCenterActivity.java` | `d6611bccc039088436cceae719203ef13b044432dd015f45802601ad819b2ce9` |
| `src/com/dsh/perf/root/RecoveryCoordinator.java` | `257fb4b6037af3cd4f89fa1d010def5655b48dc580f0ae026c80225de66af5e5` |
| `src/com/dsh/perf/root/RecoveryPlan.java` | `e6a67b7b06fffb8daaa9bcebaed2e60968a4d6b01a7e470e2468cef64f41f842` |
| `src/com/dsh/perf/root/RecoveryPolicy.java` | `aa6d3a4a4e8075a6a1ef21cf05c045628df6ce4a263891410c71f0bb76b76dda` |
| `src/com/dsh/perf/root/RingGaugeView.java` | `47cbb754b1ca0c54c63f673360b8dda9d725b1f15b0dfc5fc29d569984b8f273` |
| `src/com/dsh/perf/root/RiskTag.java` | `358157d6b6a8931519d82a0b113f99595f1d5317ead0788a761b000449ec0d08` |
| `src/com/dsh/perf/root/RootBootstrap.java` | `fd6a6a3e131250b05c64b8b1383c04410f6117c1b23b29980f596713caa2eac2` |
| `src/com/dsh/perf/root/RootBridge.java` | `2bf2b9fa0759b0a4206a5f350deac6fa38423360e227057d4005f9db9bdac6b3` |
| `src/com/dsh/perf/root/RootDaemon.java` | `0ebda42b169d0a64aa677a8c7aa37573948cb91cb24c33ee9b9b4fc6aa1d480a` |
| `src/com/dsh/perf/root/RootDaemonClient.java` | `5b8ced36a997899d334bd3e517bbd318d97a52067428e406ee7ed9624f385a90` |
| `src/com/dsh/perf/root/RootEngine.java` | `866c337607c13bf53c27638420a6368a6f366499fdf65d115017511cede3c175` |
| `src/com/dsh/perf/root/RootQuickActions.java` | `0bd6ba1c015006c7b46ac20798db3dc58f3459eb9a073d8a9c863687a00c49a2` |
| `src/com/dsh/perf/root/RootScriptFrame.java` | `86c1bb181c628e9d54088c372f9d51c0f3fd912cdc3d2eb52f600e4fbd05be54` |
| `src/com/dsh/perf/root/RootStatusCenter.java` | `f84668982cfdfecaf4acb1fe4dfd390d06e15b15713dcfcf3d0c05d022b5af70` |
| `src/com/dsh/perf/root/RootStatusNotifier.java` | `4297458067f8a3ac0412b767b6319c657b0a611a0f6c80d581900d5bb77d72e4` |
| `src/com/dsh/perf/root/Scheme.java` | `85110a8d7b6433fb0b93297ef1d37e40224d912442fb2b2ff17ac9bf0af415a7` |
| `src/com/dsh/perf/root/SchemeBrand.java` | `a0a83c0f4c09c3f7f3536eaf1fbd100f1e3550f9853848d6beebb6ba33f7bf1b` |
| `src/com/dsh/perf/root/SchemeIndex.java` | `038d56af9d490ae3b8574213915bfb39a28cfbe6653b37be4c268481688d396d` |
| `src/com/dsh/perf/root/SchemeParser.java` | `2e005172b08917890853af2e230bf03fc69f31fe8a094538a0614c94756c147c` |
| `src/com/dsh/perf/root/ScriptLibrary.java` | `8a5650bb181ffc706e5454fb0eeb4dff9bcce7320274abc89f3527e3c0e4ac64` |
| `src/com/dsh/perf/root/SecretStore.java` | `50a63a48449b19ad943fc40e5762a993b33791d2a4ea8bf3be4c7b73309efe04` |
| `src/com/dsh/perf/root/SecurityLog.java` | `ecbef8677fe29ad23336403faa7fb12e84abd7deeabe19a2f11afd8e08e59cd2` |
| `src/com/dsh/perf/root/SelfHealPlan.java` | `b7c3c832ea2422dd06bd1d25f1293507f95a09c25874624f0824c6f711d74497` |
| `src/com/dsh/perf/root/SelfHealRunner.java` | `ca8c1a509d83d20929cc7dac5b0f18149d5b017e59f07cf85ad79c86666b0fef` |
| `src/com/dsh/perf/root/SelfHealRunnerLogic.java` | `1cb52492e02c7f9a2365e0f8163775b7b2ce8ef3748ebb4798aadf7313cde6f2` |
| `src/com/dsh/perf/root/SelfRootConfig.java` | `81efb75eddb61577207990b83ce8a3dc06346b7eee2a1033753c2ddc28d1fafc` |
| `src/com/dsh/perf/root/SelfRootSupport.java` | `84cdf915c403ca6be1a2a6c02b50862adf5876aa0a0d06be6217073f77684426` |
| `src/com/dsh/perf/root/SessionActivity.java` | `8f8c5012dbc66b539e9f0eba5827fe29b5f27fc9c965425e7ae766bd37e12d1a` |
| `src/com/dsh/perf/root/SessionHideMask.java` | `0c60fe04255900a3f661ef06b6c2a27203468ca18acbba6c8a198dc59b9cb39b` |
| `src/com/dsh/perf/root/SessionProfile.java` | `3e71af03e5cd6a05adec68dea4422840f67f7574634a82a2883bf4fbb04d8c90` |
| `src/com/dsh/perf/root/SessionSpoofActivity.java` | `c9d2e5a60d4e3ebe8117f553f3f0e45de17dc9b7b88d91bea6f862a88b65a1c2` |
| `src/com/dsh/perf/root/SessionSpoofManager.java` | `817f5bb78252f8ff8b9b8fda30afb8e36ddf34dd8cfc96a5588279500146d03f` |
| `src/com/dsh/perf/root/SessionSpoofPolicy.java` | `f080671e8f55263ec8db55463d95f8a829919a59a368e9c6c7b46d5a1f212abb` |
| `src/com/dsh/perf/root/SessionTimer.java` | `0003edeb0108d7b228ba300ae52361ed04f03a1d95d75a711e21a3ea5e7cec6d` |
| `src/com/dsh/perf/root/SessionWindow.java` | `6f6f7c5217b44fee9a74bc2d75987412352fba82502c25126327e7ee507c63b4` |
| `src/com/dsh/perf/root/SettingsActivity.java` | `cce83cf1a601cd0f2d1e66adeae5f08c1fecd8aa500f0d9eb51c2408922abfd2` |
| `src/com/dsh/perf/root/SheetGlassDrawable.java` | `8652bbb0dcb35abd4da87432a2b51b0ee154f3db7970d348d611fbd3f813546f` |
| `src/com/dsh/perf/root/SheetScrollView.java` | `1424e085546483e480761f65a7a41294e05b06fab0b9d58de2e387135ab1008d` |
| `src/com/dsh/perf/root/ShellService.java` | `81af297441aad238735f6719a956f32bea431eb5092bae7a7a4a52161d6d4f64` |
| `src/com/dsh/perf/root/ShizukuBridge.java` | `dbbcb36044bbcefe35cd84d2fb67a15a2d11d1b5a52b8685580a851b5d610e6f` |
| `src/com/dsh/perf/root/ShizukuEngine.java` | `6d43577e37a2096f4bbbcb6d62ebdbe7317f5d23fffc1be89195277f6e7ddebc` |
| `src/com/dsh/perf/root/SlideConfirmDialog.java` | `9700ac07bf529e346f6d2ecccd8924199a4290e90ae5d0627124cc9049ea6b58` |
| `src/com/dsh/perf/root/SlideConfirmView.java` | `c243048abaceb7626e00af1e73d6a4a3adc0eeb21755875d1f72d589114cc56b` |
| `src/com/dsh/perf/root/SlidePolicy.java` | `b4834c7d66d165b0dde756f74ff0d914eb8367a12b82ef92013fae4b32ca738a` |
| `src/com/dsh/perf/root/SparkView.java` | `b81c56d09673e65b7e03ed1455f95f4a57af51f897783cfe5418a7365475b340` |
| `src/com/dsh/perf/root/StatusActionReceiver.java` | `89f2bdbedca705a82190647b0748916a3e905dfc63924ef33bbaff4b7e62b0ac` |
| `src/com/dsh/perf/root/TabBar.java` | `ff3c944c9bac862b8d1c79e3d5bc96aa6b3547611a53d867565d1090c10c5c30` |
| `src/com/dsh/perf/root/TempRootEngine.java` | `10c73485260e7937fba29a32fd3950267b38b4da2441ec16dc5c8ef5280e8549` |
| `src/com/dsh/perf/root/TerminalGuard.java` | `9ad83b41ea9092d273777b6cc2ae621a8c250f1a1683a14aab552243808d86a9` |
| `src/com/dsh/perf/root/TextAssetActivity.java` | `1b46d449eab6d4323f0e52e06fd64b7f17f7ab65f08be97e243c6d79e65227a3` |
| `src/com/dsh/perf/root/ThemeActivity.java` | `6e645d84472264c8f17d9495bfff6e1179d6d857518e410cacb23ee924812f1a` |
| `src/com/dsh/perf/root/ThemeSettings.java` | `cdccc41717393d3bfffee28a71bd33701103157665232d3f213211203a8e6b7c` |
| `src/com/dsh/perf/root/ThermalReader.java` | `7b6c4c53fb481459a31e2ca9daf675c7e3fa0910a93e57ffbd25cd8cdada26e1` |
| `src/com/dsh/perf/root/ToolboxActivity.java` | `a93dccf6201fcb7a9bca1d7ea24d09b1aad46df1bc6f0db4c5a020d356d5dd39` |
| `src/com/dsh/perf/root/TriggerActivity.java` | `8c956016014e975b599a8c983bdebd9f42eb521a6f4d7a13d6eb774d83e2513a` |
| `src/com/dsh/perf/root/TriggerPolicy.java` | `cb810c8c311560421e502619b7a654117dd13e99efd832ee99e9b76abffc217e` |
| `src/com/dsh/perf/root/Tuner.java` | `84c386590d642ce24328001edd324e052118ff563777c0721e6ac6ec1f2b0e6b` |
| `src/com/dsh/perf/root/TunerQuickActions.java` | `155733e5fd1731bba1436ca1e277e07e47fd5d0f41fb824da4cc2332ef0bdebb` |
| `src/com/dsh/perf/root/Ui.java` | `9308b1e085cbe324f3332777cba6f5c968d61da7aa636a052e59ef5aa055bb43` |
| `src/com/dsh/perf/root/UrlPolicy.java` | `f41a36a737fdd9259c20c9286a0784378ccdf2760f6912319ba54cea98efd742` |
| `src/com/dsh/perf/root/WizardStateMachine.java` | `ccb169ff998e11515928d9a05f59705d0076b37ab2875ca0404ac8f97c3a7a36` |
| `assets/legal/01-device-auth.md` | `2dda27798c6b6a6bcb10b9542f074a42ce67d0ee33828f3718735adcc03b1209` |
| `assets/legal/02-risk.md` | `2109e89dd5c00e0fa4dd118dcec60a6cc1c15495f126a6b891c6d39149a969a2` |

## 证据明细

### 1) Manifest

#### [PASS] `MANIFEST_PACKAGE_SDK` — 包名 com.dsh.perf.root 与 minSdk 24 / targetSdk 28

- 说明：package=com.dsh.perf.root，minSdk=24，targetSdk=28
- 证据：
    - `AndroidManifest.xml: package=com.dsh.perf.root, minSdk=24, targetSdk=28`

#### [PASS] `MANIFEST_PERMISSIONS` — 申请 INTERNET、Shizuku API_V23、启动历史、安装 APK、可选通知与悬浮球权限

- 说明：声明的权限：['android.permission.INTERNET', 'android.permission.RECEIVE_BOOT_COMPLETED', 'android.permission.REQUEST_INSTALL_PACKAGES', 'android.permission.POST_NOTIFICATIONS', 'android.permission.SYSTEM_ALERT_WINDOW', 'android.permission.FOREGROUND_SERVICE', 'moe.shizuku.manager.permission.API_V23']
- 证据：
    - `AndroidManifest.xml:7 uses-permission android.permission.INTERNET`
    - `AndroidManifest.xml:8 uses-permission android.permission.RECEIVE_BOOT_COMPLETED`
    - `AndroidManifest.xml:9 uses-permission android.permission.REQUEST_INSTALL_PACKAGES`
    - `AndroidManifest.xml:10 uses-permission android.permission.POST_NOTIFICATIONS`
    - `AndroidManifest.xml:11 uses-permission android.permission.SYSTEM_ALERT_WINDOW`
    - `AndroidManifest.xml:12 uses-permission android.permission.FOREGROUND_SERVICE`
    - `AndroidManifest.xml:13 uses-permission moe.shizuku.manager.permission.API_V23`

#### [PASS] `MANIFEST_BACKUP` — allowBackup=false

- 说明：application android:allowBackup=false
- 证据：
    - `AndroidManifest.xml: application android:allowBackup=false`

#### [PASS] `MANIFEST_EXPORTED` — MainActivity、ShizukuProvider 与系统绑定磁贴 Service exported=true 且仅 MainActivity 带 LAUNCHER

- 说明：exported=true: ['com.dsh.perf.root.MainActivity', 'com.dsh.perf.root.PinnedTileService', 'rikka.shizuku.ShizukuProvider']；带 MAIN/LAUNCHER: ['com.dsh.perf.root.MainActivity']；MainActivity exported=true: True，带 LAUNCHER: True
- 证据：
    - `AndroidManifest.xml:32 android:name\s*=\s*\"\.MainActivity\"`
    - `AndroidManifest.xml:28 android:exported\s*=\s*\"true\"`
    - `AndroidManifest.xml:38 android.intent.category.LAUNCHER`

#### [PASS] `SHIZUKU_PROVIDER_META` — ShizukuProvider 受系统权限保护且 V3_SUPPORT meta-data=true

- 说明：Provider 配置完整：authorities=com.dsh.perf.root.shizuku，exported=true，enabled=true，multiprocess=false，permission=INTERACT_ACROSS_USERS_FULL；meta-data V3_SUPPORT=true。API_V23 以 uses-permission 声明，由 MANIFEST_PERMISSIONS 单独校验。
- 证据：
    - `AndroidManifest.xml:25 rikka\.shizuku\.ShizukuProvider`
    - `AndroidManifest.xml:30 android:permission\s*=\s*\"android\.permission\.INTERACT_ACROSS_USERS_FULL\"`
    - `AndroidManifest.xml:22 moe\.shizuku\.client\.V3_SUPPORT`
    - `AndroidManifest.xml:26 android:authorities\s*=\s*\"com\.dsh\.perf\.root\.shizuku\"`

### 2) 协议与 assets/legal

#### [PASS] `LEGAL_FILES_DECL` — LegalDocs.FILES 恰好 2 份协议（01-device-auth / 02-risk）且 TITLES 对齐

- 说明：解析到 2 个文件条目：['01-device-auth.md', '02-risk.md']；TITLES 2 个：['设备授权声明（简版）', '风险自担声明（简版）']
- 证据：
    - `src/com/dsh/perf/root/LegalDocs.java:14`

#### [PASS] `LEGAL_ASSETS` — 2 份协议文件与 FILES 一一对应且为非空 UTF-8

- 说明：2 个文件，合计 2113 字符；均非空且 UTF-8 有效
- 证据：
    - `assets/legal: ['01-device-auth.md', '02-risk.md']`

#### [PASS] `LEGAL_PLACEHOLDERS` — 协议中占位符检查（应为 WARN）

- 说明：发现 0 处方括号占位符；未发现
- 证据：
    - `assets/legal/*.md`

#### [PASS] `DOCS_COUNT` — docs/ 文件数量

- 说明：当前 7 个文件
- 证据：
    - `docs/ARCHITECTURE.md`
    - `docs/BACKGROUND_VERIFY.md`
    - `docs/CAPABILITY_YAML.md`
    - `docs/PERSIST_EXTENSION.md`
    - `docs/PERSIST_ROUTES.md`
    - `docs/SELINUX_BOUNDARY.md`
    - `docs/SESSION_SPOOF.md`

### 3) 首次门禁静态不变量

#### [PASS] `GATE_CONSENT_VALID` — consentValid() 门禁存在并绑定 accepted/版本/文档哈希

- 说明：consentValid() 检查已接受标志、协议版本与 2 份协议整体哈希
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:331 consentValid()：accepted、TERMS_VERSION、docs_hash 三项=True`

#### [PASS] `GATE_WELCOME` — buildWelcome() 页面加载路径不调用设备/网络/提权代码

- 说明：页面加载路径未命中；1 处位于用户点击回调内，交由点击门禁/3 秒倒计时/采集点检查验证
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:600 [DeviceInfo.collect]（用户点击回调内）dev = DeviceInfo.collect(MainActivity.this);`

#### [PASS] `GATE_ONCREATE` — onCreate() 的设备读取受 consentValid 保护

- 说明：命中 2 处，均位于 consentValid 守卫内；首次启动不读取设备/不联网
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:266 [RootBridge]（已由 consentValid 守卫） RootBridge.init(getApplicationContext());`
    - `src/com/dsh/perf/root/MainActivity.java:267 [DeviceInfo.collect]（已由 consentValid 守卫） dev = DeviceInfo.collect(this);`

#### [PASS] `GATE_RENDER` — render() 在设备读取前重置未同意页面

- 说明：检测到 page>=P_HOME && !consentValid() → P_WELCOME；设备读取位于守卫之后（L447）
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:446 consentValid/P_WELCOME 守卫`
    - `src/com/dsh/perf/root/MainActivity.java:447 DeviceInfo.collect（守卫之后）`

#### [PASS] `GATE_SAVE_CONSENT_CLICK` — saveConsent 与设备读取仅发生在用户点击之后

- 说明：所有 saveConsent 调用均在点击回调内，未在点击/保存之前读取设备
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:598 saveConsent() 位于点击回调内`
    - `src/com/dsh/perf/root/MainActivity.java:600 点击后 DeviceInfo.collect`
    - `src/com/dsh/perf/root/MainActivity.java:639 saveConsent 内 rec.put("device_model", Build.MODEL)（仅由点击调用）`

#### [PASS] `GATE_WELCOME_SINGLE` — 单页「使用协议」与风险开关/完整说明入口（P_DETAILS），旧 7 文档流程已移除

- 说明：P_WELCOME 单页使用协议，风险开关默认关闭，完整说明经 P_DETAILS 打开并遍历 LegalDocs.FILES；P_DOC/P_FINAL/buildDoc/buildFinal 均已移除
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:60 \bP_WELCOME\s*=`
    - `src/com/dsh/perf/root/MainActivity.java:59 \bP_DETAILS\s*=`
    - `src/com/dsh/perf/root/MainActivity.java:450 case\s+P_DETAILS\s*:`
    - `src/com/dsh/perf/root/MainActivity.java:487 "使用协议"`
    - `src/com/dsh/perf/root/MainActivity.java:539 "接受风险"`
    - `src/com/dsh/perf/root/MainActivity.java:517 "查看完整说明`

#### [PASS] `GATE_COUNTDOWN_3S` — 「同意并进入」需 3 秒倒计时 + 接受风险开关，点击后先 saveConsent 再读取设备

- 说明：secondsLeft 初值 3、1 秒步进、完成后 ready=true；按钮初始禁用，点击内先校验 ready 与开关，再 saveConsent()，之后才 DeviceInfo.collect
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:567 3 秒初值`
    - `src/com/dsh/perf/root/MainActivity.java:580 1 秒步进`
    - `src/com/dsh/perf/root/MainActivity.java:582 倒计时完成`
    - `src/com/dsh/perf/root/MainActivity.java:555 按钮初始文案 3S`
    - `src/com/dsh/perf/root/MainActivity.java:583 倒计时结束按钮文案`
    - `src/com/dsh/perf/root/MainActivity.java:597 点击入口守卫 !ready[0] || !sw.isChecked()`
    - `src/com/dsh/perf/root/MainActivity.java:600 saveConsent 之后 DeviceInfo.collect`

#### [PASS] `GATE_COLLECT_SITES` — 所有 DeviceInfo.collect 仅在 consentValid 守卫或带门禁的用户点击路径中

- 说明：扫描到 3 处 DeviceInfo.collect，均位于 consentValid 守卫内或通过 3 秒倒计时/开关守卫的点击路径
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:267 DeviceInfo.collect — onCreate() 的 consentValid 守卫之后`
    - `src/com/dsh/perf/root/MainActivity.java:447 DeviceInfo.collect — render() 的 consentValid/P_WELCOME 守卫之后`
    - `src/com/dsh/perf/root/MainActivity.java:600 DeviceInfo.collect — 用户点击回调内 saveConsent() 之后（带 ready/开关守卫）`

### 4) 逐设备授权守卫

#### [PASS] `AUTH_DEFINITION` — 授权守卫定义存在（hasDeviceAuth / 同类 helper）

- 说明：hasDeviceAuth() 存在；当前匹配 hasDeviceAuth/authEpoch 等标识
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:338 hasDeviceAuth() 定义`
    - `  绑定 deviceKey/device_auth_key（逐设备指纹）`

#### [PASS] `AUTH_CHECKROOT` — checkRoot() 授权守卫

- 说明：方法内先校验授权守卫，再调用 RootBridge / su 调用
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:4166 守卫命中 if (!hasDeviceAuth()) { goAuth(authBack); return; }`
    - `src/com/dsh/perf/root/MainActivity.java:4190 风险操作 RootBridge / su 调用`

#### [PASS] `AUTH_STARTSEARCH` — startSearch() 授权守卫

- 说明：方法内先校验授权守卫，再调用 Net.request 网络请求
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:2729 守卫命中 if (!hasDeviceAuth()) {`
    - `src/com/dsh/perf/root/MainActivity.java:2745 风险操作 Net.request 网络请求`

#### [PASS] `AUTH_ONLINE` — doOnlineDiagnose() 授权守卫

- 说明：方法内先校验授权守卫，再调用 Engine.onlineDiagnose 联网诊断
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:5353 守卫命中 if (!hasDeviceAuth() || !onlineConsent) {`
    - `src/com/dsh/perf/root/MainActivity.java:5370 风险操作 Engine.onlineDiagnose 联网诊断`

#### [PASS] `AUTH_MODULE_READ` — 模块读取路径 loadModulesAsync() 授权守卫

- 说明：方法内先校验授权守卫，再调用 RootBridge 模块/进程读取
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:4266 守卫命中 if (!hasDeviceAuth()) return;`
    - `src/com/dsh/perf/root/MainActivity.java:4277 风险操作 RootBridge 模块/进程读取`

#### [PASS] `AUTH_BASELINE_NOTE` — 授权匹配基线（helper/epoch）

- 说明：源码中出现 authEpoch，核验时按 hasDeviceAuth/authEpoch 等标识匹配
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:80 authEpoch`
    - `src/com/dsh/perf/root/MainActivity.java:625 authEpoch`
    - `src/com/dsh/perf/root/MainActivity.java:2044 authEpoch`
    - `src/com/dsh/perf/root/MainActivity.java:2087 authEpoch`
    - `src/com/dsh/perf/root/MainActivity.java:2098 authEpoch`
    - `src/com/dsh/perf/root/MainActivity.java:2130 authEpoch`
    - `src/com/dsh/perf/root/MainActivity.java:2162 authEpoch`
    - `src/com/dsh/perf/root/MainActivity.java:2733 authEpoch`
    - `src/com/dsh/perf/root/MainActivity.java:2774 authEpoch`
    - `src/com/dsh/perf/root/MainActivity.java:2947 authEpoch`

### 4b) Shizuku（ADB）接入

#### [PASS] `SHIZUKU_BUILD` — build.sh 走 AIDL 并打包 Shizuku API 13.1.5（api/provider/aidl/shared）

- 说明：AIDL 编译 IShellService.aidl，四件套 jar 13.1.5 均在 libs/ 且被 build.sh 打包
- 证据：
    - `build.sh: 打包 libs/shizuku-api-13.1.5.jar`
    - `build.sh: 打包 libs/shizuku-provider-13.1.5.jar`
    - `build.sh: 打包 libs/shizuku-aidl-13.1.5.jar`
    - `build.sh: 打包 libs/shizuku-shared-13.1.5.jar`
    - `src/com/dsh/perf/root/IShellService.aidl: AIDL 生成 IShellService`

#### [PASS] `SHIZUKU_PERMISSION_FLOW` — Shizuku 权限申请仅在点击且本机授权后发起，绑定需已授权

- 说明：requestShizukuPermission() 先检查 hasDeviceAuth，且调用点位于点击回调；bindShizuku() 先检查本机授权与 Shizuku 权限
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:5406 requestShizukuPermission() 授权守卫`
    - `src/com/dsh/perf/root/MainActivity.java:5423 ShizukuBridge.requestPermission`
    - `src/com/dsh/perf/root/MainActivity.java:5478 requestShizukuPermission 位于点击回调内`
    - `src/com/dsh/perf/root/MainActivity.java:5391 bindShizuku() 授权/权限守卫`

#### [PASS] `SHIZUKU_BIND_GUARD` — Shizuku 绑定前检查 binder 与权限，读取仅在已绑定 UserService 上进行

- 说明：bind() 要求 binderAlive 且 hasPermission；读取方法在 service 绑定时才调用
- 证据：
    - `src/com/dsh/perf/root/ShizukuBridge.java:57 hasPermission() = binderAlive + checkSelfPermission`
    - `src/com/dsh/perf/root/ShizukuBridge.java:225 bind() 入口检查`

#### [PASS] `SHIZUKU_REVOKE_UNBIND` — 撤回全部同意时释放 Shizuku UserService 绑定

- 说明：撤回点击回调内调用 ShizukuBridge.unbind()
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:5741 撤回路径 sp.edit().clear()`

### 5) 密钥 / 网络

#### [PASS] `KEY_LOGS` — 源码中无 Log.*key / System.out 打印 API Key

- 说明：未发现日志/标准输出包含 apiKey/eKey/engine_key/Authorization/Bearer
- 证据：
    - `src/**/*.java：扫描 188 个 Java 文件`

#### [PASS] `KEY_PLAINTEXT_WRITE` — engine_key 不以明文写入 SharedPreferences（SecretStore 内部加密持久化除外）

- 说明：未发现明文 engine_key 写入
- 证据：
    - `src/**/*.java：扫描 188 个 Java 文件`

#### [PASS] `KEY_LOAD_PREFS` — loadEnginePrefs 读取 API Key 经 SecretStore

- 说明：loadEnginePrefs() 通过 SecretStore 读取 API Key
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:4444 eKey = SecretStore.loadKey(this);`
    - `src/com/dsh/perf/root/MainActivity.java:4441 loadEnginePrefs()`

#### [PASS] `KEY_SECRETSTORE` — SecretStore 实现关键模式

- 说明：已实现；检测到 Android Keystore/KeyStore 与加解密模式；主线已引用 SecretStore
- 证据：
    - `src/com/dsh/perf/root/SecretStore.java:12 Keystore/Cipher 关键模式`

#### [PASS] `NET_OPENURL` — openUrl 仅允许 https

- 说明：校验仅允许 https://；未见放行 http:// 的分支
- 证据：
    - `src/com/dsh/perf/root/MainActivity.java:2801 openUrl()`

#### [PASS] `NET_URLPOLICY` — UrlPolicy 实现关键模式与接入

- 说明：UrlPolicy 已实现（含 https 限制/拒绝路径），且被其他源码调用
- 证据：
    - `src/com/dsh/perf/root/UrlPolicy.java:7 UrlPolicy 关键模式`

### 6) out/root.apk 只读校验（基线）

#### [PASS] `APK_BASELINE` — out/root.apk 存在并校验

- 说明：package=com.dsh.perf.root versionCode=59 versionName=0.35.1 minSdk=24 targetSdk=28 launchable=com.dsh.perf.root.MainActivity perms=['android.permission.INTERNET', 'android.permission.RECEIVE_BOOT_COMPLETED', 'android.permission.REQUEST_INSTALL_PACKAGES', 'android.permission.POST_NOTIFICATIONS', 'android.permission.SYSTEM_ALERT_WINDOW', 'android.permission.FOREGROUND_SERVICE', 'moe.shizuku.manager.permission.API_V23']；SHA-256=47e08436100da96308e415c01d846c466020fdb0ddc0452968d97d74856bd29f
- 证据：
    - `out/root.apk  sha256=47e08436100da96308e415c01d846c466020fdb0ddc0452968d97d74856bd29f`
    - `aapt dump badging: package: name='com.dsh.perf.root' versionCode='59' versionName='0.35.1' platformBuildVersionName='6.0.1' platformBuildVersionCode='23' sdkVersion:'24' targetSdkVersion:'28'`

#### [PASS] `APK_MANIFEST_MATCH` — 基线 APK 与当前 Manifest 关键字段一致

- 说明：package/minSdk/targetSdk/权限一致（TLS 配置等不在 badging 对比范围）
- 证据：
    - `out/root.apk`

#### [PASS] `APK_SIGNATURE` — apksigner verify 验签

- 说明：验签通过
- 证据：
    - `out/root.apk  sha256=47e08436100da96308e415c01d846c466020fdb0ddc0452968d97d74856bd29f`
    - `apksigner: Verifies`
    - `apksigner: Verified using v1 scheme (JAR signing): false`
    - `apksigner: Verified using v2 scheme (APK Signature Scheme v2): true`
    - `apksigner: Verified using v3 scheme (APK Signature Scheme v3): true`
    - `apksigner: Verified using v4 scheme (APK Signature Scheme v4): false`
    - `apksigner: Verified for SourceStamp: false`
    - `apksigner: Number of signers: 1`

#### [PASS] `APK_STALENESS` — 基线 APK 与当前源码的新旧关系

- 说明：out/root.apk 不早于当前清单/Java 源码（仍仅为当前快照，不代表最终发布产物）
- 证据：
    - `out/root.apk`

### 6b) 文档与发布一致性

#### [FAIL] `DOCS_RELEASE_CONSISTENCY` — README/RELEASE/Manifest 版本、APK 哈希、占位 URL 与 LICENSE 一致

- 说明：version=0.35.1 versionCode=59；README 标题版本与 Manifest 不一致（期望 0.35.1）；RELEASE.txt 未包含版本 0.35.1；RELEASE.txt 的 versionCode 与 Manifest 不一致（期望 59）；RELEASE.txt 的 APK SHA-256 与 out/root.apk 不一致（实际 47e08436100da96308e415c01d846c466020fdb0ddc0452968d97d74856bd29f）；RELEASE.txt 的 APK 大小与 out/root.apk 不一致（实际 2336752）
- 证据：
    - `README.md: # 提权tools（com.dsh.perf.root）0.35.0`
    - `APK sha256=47e08436100da96308e415c01d846c466020fdb0ddc0452968d97d74856bd29f size=2336752`
    - `README.md 占位 URL 标注=有`
    - `SECURITY.md 占位 URL 标注=有`
    - `src/com/dsh/perf/root/AboutActivity.java 占位 URL 常量/标注=有`
    - `LICENSE Apache-2.0=是`

### 6c) 后台回滚验证与边界文档

#### [PASS] `BACKGROUND_HARNESS_BOUNDARY` — 后台隔离回滚脚本、静态自检、SELinux 边界文档齐全且无前台 UI/真实授权

- 说明：齐全
- 证据：
    - `tools/background_verify.sh (20208 bytes)`
    - `tools/device/background_capability_verify.sh (24532 bytes)`
    - `test/background/run.sh (7031 bytes)`
    - `docs/BACKGROUND_VERIFY.md (6149 bytes)`
    - `docs/SELINUX_BOUNDARY.md (2543 bytes)`

### 6d) 全应用英文、权限受限与 App 引擎受控复核

#### [PASS] `I18N_ENGINE_PERMISSION_VERIFY` — 英文资源全覆盖、控件接线、权限受限分支、APK 内探针与私有命名空间复核脚本

- 说明：齐全
- 证据：
    - `assets/i18n/en.json: 5144 keys, 517093 bytes`
    - `源码中文串 5131 个；英文资源缺 0 个`
    - `src/com/dsh/perf/root/LocalizedViews.java`
    - `src/com/dsh/perf/root/Ui.java`
    - `src/com/dsh/perf/root/GlassSheet.java`
    - `src/com/dsh/perf/root/PhraseCatalog.java`
    - `src/com/dsh/perf/root/En.java`
    - `src/com/dsh/perf/root/CapabilityVerifyMain.java (15117 bytes)`
    - `tools/device/app_engine_capability_verify.sh (7406 bytes)`
    - `tools/app_engine_verify.sh (10205 bytes)`
    - `out/root.apk 已打包 en.json（SHA-256 一致）`

## 解释与边界

- 首次门禁：脚本将 `buildWelcome()` 页面加载路径中的禁用标识判 FAIL；位于 `setOnClickListener` 回调内的 `DeviceInfo.collect` 单独校验，仅允许出现在「接受风险」开关已勾选、3 秒倒计时结束并先调用 `saveConsent()` 的点击路径中。`onCreate()` 中位于 `if (consentValid())` 正分支内的禁用调用视为已守卫并列出命中行；`render()` 要求先执行 `page >= P_HOME && !consentValid() → P_WELCOME` 再读取设备。
- 单页协议：校验 `LegalDocs.FILES`/`TITLES` 为 `01-device-auth.md`、`02-risk.md` 两份；旧 `P_DOC/P_FINAL/buildDoc/buildFinal` 流程已删除；`P_WELCOME` 单页含风险开关与 3 秒倒计时，完整说明经 `P_DETAILS` 打开。
- Shizuku：校验 Provider 受 `INTERACT_ACROSS_USERS_FULL` 保护、`moe.shizuku.client.V3_SUPPORT=true` meta-data、`API_V23`（以 uses-permission 声明，不是 meta-data）、AIDL/13.1.5 依赖，以及权限申请仅在点击且本机授权后发起；静态检查不证明运行时权限/绑定状态。撤回路径未释放 UserService 绑定时记为 WARN，不阻塞退出码。
- 授权守卫：只做方法内静态先后检查（先出现守卫标识、后出现风险调用），不是完整的数据流/并发证明；页面层 UI 门禁会在说明中注明，但不替代方法自身的直接守卫。
- 协议占位符按 WARN 处理，不导致非零退出码；`docs/` 当前为空也按 WARN 记录（任务未给最低数量）。
- 密钥检查只覆盖：日志/标准输出中的 API Key 变量、`engine_key` 的明文 `putString`、`loadEnginePrefs` 是否走 SecretStore、SecretStore/UrlPolicy 的关键模式与是否接入；不构成完整安全审计。
- `out/root.apk` 校验只读执行 `aapt dump badging` 与 `apksigner verify --verbose`，不运行 `build.sh`，不写 `out/`。
