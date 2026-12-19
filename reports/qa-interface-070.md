# 0.7.0/0.7.1 接口连通性测试记录（后台测试，未抢前台）

时间：2026-12-18 23:56–2026-12-19 00:08（Asia/Shanghai）。用户当时正在设备上打游戏，本记录只包含后台/只读测试；没有启动 Activity、没有输入、没有再次安装 APK。

## 环境

- 设备：adb `emulator-5554` 与 `127.0.0.1:5555` 指向同一 Android 实例（serial 均为 `76d164b4`，boot_id 均为 `dc413cee-...`，top 同一游戏 ActivityRecord）。本机没有另一个独立 Android 虚拟机可用。
- API 36（Android 16），arm64；Shizuku 13.6.0 `shizuku_server` 运行；KSU shell su 可用。
- 被测安装版本：0.7.0（versionCode 7）。测试前为 0.5.0，数据保留；门禁/设备授权记录时间 23:57:13/23:57:18，来源无法确认（QA 代理声称未点击，主/网络代理未做 UI；不排除用户或其他操作）。本记录不把门禁 UI 流程记为已由 QA 验证。
- 代码工作区已制作 0.7.1（修复方案索引源站失败），但**未安装**，未影响游戏。

## 外部接口

| 接口 | 结果 | 证据 |
|---|---|---|
| `raw.githubusercontent.com/fynks/awesome-temporary-root/...` | **FAIL** | 模拟器上两次 TLS ClientHello 后 `Connection reset by peer`，HTTP 000；主机同一时也 `SocketException: Connection reset`。不是 404/证书错误。 |
| gcore.jsdelivr.net 镜像（同文档） | **PASS** | 模拟器 curl 200，34,423 字节；主机 app `Net` 客户端 200。 |
| GitHub Contents API（`.../contents/docs/devices/xiaomi.md`） | **PASS** | 模拟器 curl 200，48,418 字节 JSON；base64 解码 34,423 字节，与 gcore 内容 SHA-256 相等（主机核对）。 |
| api.github.com/search/repositories | **PASS** | 模拟器 200，JSON 返回；未认证搜索限流 remaining=9/10。 |
| countapi.mileshilliard.com/api/v1/get/`dshperfroot-v1-qa-*` | **PASS** | 只读 GET 404 `{"error":"Key not found"}`；TLS 证书通过（应用把 404 当 0，不写计数）。 |
| KernelSU v3.3.2 ksud 下载 | **部分通过** | HEAD/重定向 302→release-assets.githubusercontent.com→200，Content-Length=6976520，符合常量；多次 Range/HEAD 在 TLS 后超时，未完成 7MB 完整下载及 SHA-256 复验。 |
| 127.0.0.1:7863（WorkBuddy，本机共享回环） | **可达但需鉴权** | 端口 LISTEN；`GET /v1/models` 200/401 `invalid_api_key`，响应 11.9ms；无 API Key 时不是“网络不通”。 |
| 127.0.0.1:7864（QA OpenAI 兼容 mock） | **PASS** | 共享回环可达；主机 app `Net` 客户端 POST `/v1/chat/completions` 200；手机 curl 也读到 mock。模拟器端口 7864 已被 mock 占用，`adb reverse` 不需要也会冲突。 |

主机端用项目自身 `Net.java`（Java 标准 HTTP 客户端）追加测试：GitHub search 200、CountAPI 404、WorkBuddy 401、gcore 200、mock 200；raw 同样 reset。

## Shizuku / Root / 自建守护

- App 的 Shizuku UserService 进程存在：`com.dsh.perf.root:shell`，UID 2000（shell）；Shizuku server 运行，KSU shell su 返回 uid 0。说明 Shizuku 授权/绑定通道已经至少建立到 UserService 层。
- 因禁止前台，没有点击“检测 Root”、模块页或日志抓取按钮；`probeRoot`/模块读取/AIDL 各方法的 App 内端到端调用未做。需要在可操作 UI 时补测。
- 自建 Root 守护（app_process socket）在 0.6.0 轮次已用无 Activity 的测试 APK 验证 app UID 的 filesystem/abstract 连接、ping/exec、token/peer UID；本轮未重复验证实际 0.7.x APK 内的 daemon classpath，也未验证真实 GhostLock root child 的 SELinux 域。
- 自建守护需要可执行 ksud；本轮 ksud 官方下载只验证到重定向/长度，未验证完整 SHA 下载。

## 已修问题

`raw.githubusercontent.com` 在当前网络不可达会导致“刷新品牌方案”失败。0.7.1 在 `SchemeIndex` 增加顺序回退：

1. `raw.githubusercontent.com`（官方 raw，保留）
2. `gcore.jsdelivr.net` GitHub CDN 镜像
3. 官方 GitHub Contents API（base64 解码，受未认证频率限制）
4. 本地缓存/内置方案快照

方案卡另增加“镜像”来源按钮。修改后编译通过、`test/scheme/run.sh` 162 项通过；静态 QA 36 项 PASS / 1 WARN。完整 UI 刷新回读待前台可用时补测（0.7.1 尚未安装）。

## 未完成/待补

- 在 UI 可用时：门禁 0.3.3 冷启动验证、本机授权流程、Root 检测、Shizuku AIDL 方法、模块读取、日志抓取/列表、应用管理搜索/详情、APK 安装助手（含 `.apk.1` 和未知来源设置）、工具箱各卡片、模型诊断 mock、方案刷新实际回读。
- 完整下载官方 ksud 并校验 SHA-256（6976520 字节 / `6f8bea8e...12833c`）及 App 内下载流程。
- 多 API 级别/多厂商真机矩阵未做；当前只有 API 36 同一实例。
- 0.7.1 的 scheme fallback 运行期回读。
