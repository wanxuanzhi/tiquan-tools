# 调频·Root（com.dsh.perf.root）0.1.0 草案

独立的新应用，不替代也不修改原来的调频（com.dsh.perf）。目标是把"识别设备 → 逐份协议同意 → 逐设备授权 → 查找临时 Root 方案 → 读取模块/进程 → 本地/联网引擎分析"做成一个入口。

## 已实现（0.1.0）

- **首次门禁**：全屏高风险提示 → 7 份协议逐份阅读（必须滚动到底部 + 单独勾选）→ 最终四项确认 + 输入「我已知晓并承担风险」→ 才进入主页。
- **同意不可绕过**：`render()` 在进入任何主功能前校验已接受标志、协议版本和 7 份文档的整体 SHA-256；文档改动后同意自动失效，旧设备/在线授权也会被清除并需要重来。
- **逐设备授权**：完成首次同意后，主页/方案/模块/引擎页的联网与 Root 功能还要对"本机"单独授权（设备指纹哈希绑定，勾选设备归属、授权范围、风险理解）。未授权前不进行 su 检测与联网搜索。
- **设备识别**：只读读取型号、代号、产品、Android 版本、安全补丁、内核（`os.version`/getprop）、SoC、ABI、SELinux、Bootloader 状态、系统指纹。
- **方案页**：内置公开项目导航（Shizuku、KernelSU、Magisk、APatch、Shark-Moto、RootNow、Root My Galaxy Ultra、KsuLateLoad、awesome-temporary-root 等）；每项需用户点击打开浏览器。提供 GitHub 公开仓库搜索（`api.github.com/search/repositories`），查询发送前已告知数据内容；不自动下载、不自动执行。带快捷关键词（只填入搜索框）。
- **模块与进程**：授权后通过 `su` 检测 Root；读取 `/data/adb/modules`（名称、id、版本、启用/停用）；可手工启用/停用（先确认，只写/删 `disable` 文件；通常要重启后生效；`zygisksu`、`zygisk_vector` 两个核心框架模块受保护不可操作）。列出相关守护进程（只读）。
- **引擎**：本地规则（离线）给出路线判断；联网部分为 OpenAI 兼容 `/chat/completions`，默认示例为本机 WorkBuddy 网关（`http://127.0.0.1:7863/v1`），模型可填多个、失败自动回退；API Key 只存本机 SharedPreferences（明文，见风险）；联网前必须单独勾选同意并保存记录。
- **协议与授权管理**：可查看首轮同意、逐设备授权、在线同意的记录；撤回全部同意会清除本地记录并返回首次门禁（已发生的系统/模块改动不会自动撤销）。

## 明确没做（0.1.0 的边界）

- 不内置、也不自动下载/执行任何漏洞利用、KernelSU late-load 或刷机程序；实际提权需要用户去公开项目按机型/内核适配。仅"找方案 + 导航 + 检索"。
- 没有 ADB/Shizuku 的完整桥接与自动提权；没有在应用内启动任意进程的功能（进程列表目前只读）。
- 没有自动化的 MAPE-K/自组织内核；引擎页目前是"本地规则 + 模型建议"，模型不会自动执行任何操作。
- 协议仍是草案 v0.1：`[运营主体名称]`、`[联系邮箱]`、`[适用法律地区]` 等占位符需要在发布前填写，并让律师按发行地区审核。

## 构建

环境（手机内 Ubuntu proot，已具备）：`javac`、`aapt`、`zipalign`、`apksigner`、`/usr/lib/android-sdk/platforms/android-23/android.jar`；项目自带 `r8.jar`、`dsh.keystore`。

```
cd /root/workspace/rootapk
sh build.sh
# 产物：out/root.apk（用 app 包名 com.dsh.perf.root 签名）
```

## 目录

- `AndroidManifest.xml`：minSdk 23 / targetSdk 28；只申请 `INTERNET`；`usesCleartextTraffic=true` 以支持本机 http 模型网关。
- `src/com/dsh/perf/root/`
  - `MainActivity.java`：门禁、主页、方案、模块、引擎、同意管理全部界面与流程。
  - `LegalDocs.java`：7 份协议读取与哈希。
  - `DeviceInfo.java`：设备指纹。
  - `RootBridge.java`：su 检测、模块列表/启停、进程列表。
  - `Net.java`：HttpURLConnection 封装。
  - `Engine.java`：离线规则与 OpenAI 兼容联网诊断。
  - `Catalog.java`：公开项目导航。
  - `Ui.java`：深色主题控件工具。
- `assets/legal/`：7 份协议（ASCII 文件名；原文见 `/root/workspace/临时Root工具-协议草案/`）。
- `res/mipmap-*`：图标。

## 已知风险（开发中）

- API Key 使用 SharedPreferences 明文；后续应改为 Android Keystore/加密存储。
- 允许明文 HTTP 以兼容本机 WorkBuddy 网关；如只使用 HTTPS 服务，建议改回 `usesCleartextTraffic=false` 并做域名白名单。
- 模块启停只写 `disable` 文件，不判断模块是否与其他模块冲突；重启后才能生效，临时 Root 重启即失效。
- 在线模型/搜索结果可能不准确；任何高风险操作仍需用户自行判断。

## 测试

- `sh build.sh` 通过（67 个 class，APK 约 197 KB）。
- 已安装到设备做首次门禁（欢迎页/文档阅读页）验证；未代替用户点击同意。
