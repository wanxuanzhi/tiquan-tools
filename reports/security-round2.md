# 二轮安全审查
时点 2026-12-18 21:03–21:07(+08)，git 93a13b4；仅 Manifest 已改、res/xml 未跟踪；SecretStore/UrlPolicy 21:01 仍为 STUB，其余源码 20:47–20:53 版。

严重
1 密钥明文：SecretStore.java:8-10 空实现且全项目未调用；MainActivity.java:1003/1012/1095 API key 存 SharedPreferences 明文；撤回 :1188 仅 clear()。
2 撤回后在途任务无 authEpoch：MainActivity.java:1125(联网诊断)、906(checkRoot；:929 回调再触发 su/模块读取)、936、712(搜索) 撤回后仍继续 su/联网并落地结果。

中等
3 UrlPolicy.java:7 空且未接入；Net.java:34 不校验 scheme/host、不禁重定向；openUrl :785 仍允许 http。res/xml:5-10 已 base 禁明文仅放回环；Manifest:12 已挂 NSC；README:35 仍称允许明文。
4 告知不实：Engine.java:68-72 实际发送完整 Build.FINGERPRINT、代号/产品、SDK、SoC、SELinux、Bootloader、模块 id 与 Catalog；UI :1076 仅称型号/内核/Root 摘要（05:13 仅称状态摘要）。GitHub :511/:518 称会发内核，实际 :633/:725 只发查询词（IP 已在 05:12 告知）。
5 同意：02:83/04:39/07:41 要求多项勾选，UI :239 每份仅一个总勾；逐份同意未留存，仅 :366 汇总一条（02:93 不符）。01:16 引用的《同意门禁与二次确认流程》缺失；05:35 称撤回保留最小记录，:1188 全清；07:7 称须独立开启，但首次门禁已全签、离线 :1042 自动运行；03:50 仅自证；首次同意即采完整指纹并在授权页 :504 展示（04:13 允许，措辞易误导）。

轻微
6 RootBridge.java:147 正则允许 "."/".."（id 来自目录名，风险低）；:92-101 每次操作独起 su，可能重复弹授权；:57-64 输出无上限，:84 超时仅等 600ms。
7 Net.java:54-59 无响应上限；未见 Log、key 不入 URL。Ui.java:172 密码框未限截图/剪贴板；Catalog 仅链接不执行，条目/CVE 未核验。

通过：未同意时 onCreate/render 不 collect/getprop/su/联网；consentValid 验 accepted+版本+7 文件哈希；逐设备绑定 deviceKey+哈希，su/搜索/模块入口均校验；GitHub 仅 api.github.com HTTPS、无 token、不自动下载执行；引擎禁生成利用代码；RootBridge 无用户拼接、保护模块 :40、启停需确认；allowBackup=false；test 空，ModuleAdvisor/ExternalTools 未出现。
优先：P0 密钥加密与撤回 epoch；P1 UrlPolicy/https/禁重定向；P1 告知与逐份记录；P2 RootBridge 输出与 su 复用。
