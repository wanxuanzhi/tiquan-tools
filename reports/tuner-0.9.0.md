# 调频·Root 0.9.0 CPU / GPU 调频

版本：0.9.0 / versionCode 22
APK：`out/root.apk`，1,044,750 B，SHA-256 `29fb2fd29f38a3206de830fcb0e3c589dd24ff7727d5b1721abc75c04da99f9d`。

## 入口与能力

- 工具箱新增「性能调频 → CPU / GPU 调频」。
- 四档预设：省电 / 均衡 / 性能 / 游戏；CPU 采用 KST 的 10–45 / 20–75 / 45–92 / 60–100 百分比区间，按每簇实际 OPP 取最近档。
- 每个 CPU 簇可单独选：调度器、最小频率、最大频率；GPU 可单独选最大频率（可选调度器）。所有选项都来自设备实际暴露的 available 列表。
- CPU 发现：优先 `/sys/devices/system/cpu/cpufreq/policy*`，没有则回退 `/sys/devices/system/cpu/cpu*/cpufreq`。
- GPU：高通优先 `max_pwrlevel`（不写 `max_gpuclk`）；非 KGSL 用 devfreq `max_freq`。没有匹配节点就只显示/跳过，不猜测厂商私有节点。
- 写入顺序按当前 min/max 调整；写后 30ms×6 次回读确认；失败返回真实回读值，不伪报成功。
- 首次写入前保存备份；恢复只写回备份值，成功后可再次使用；写入使用 Root，无 Root 显示只读/不可用。
- 检测到旧 perfweb 锁频守护时，通过其 `/cgi-bin/set` 更新 profile，由 lockd 维持，不与其互抢；检测到 KernelSU-Tuner（安装/自动活跃）时在界面提示冲突。没有旧后端时走独立 sysfs 写入。
- 不常驻抢写、不自动改 KST/旧后端配置、不杀其它服务。

## 兼容性设计

- CPU 频率表先去重、过滤数字、排序；百分比按区间最近档，不按列表下标硬取。
- governor 必须存在于设备 `scaling_available_governors`；找不到就不改。
- GPU 使用 KGSL pwrlevel 或 devfreq，不碰 thermal_pwrlevel、force_clk_on、online 等非目标节点；不 `chmod` sysfs。
- 写入前校验路径/数值白名单；错误逐项汇总，不盲目回滚。
- 旧 perfweb、KST、Scene 等并存时明确提示；实际值由界面回读显示。当前机器 CPU 温度可见 95°C（thermal 限频状态），因此高于温控上限的目标会被内核回读为实际较低频率——这是设备限制，不是 UI 假成功。
- 本机测试时 `KernelSU-Tuner` 模块已安装但 AUTOPILOT/APPWATCH/WATCHDOG 均关闭；`perfweb/lockd` 的旧模式为 max，且 CPU 热限频；因此本版本自动走旧 perfweb profile 协同。

## 真机验证

测试设备：Xiaomi 23127PN0CC，Android 16，Adreno750v2，4 个 CPU policy（0/2/5/7），Root 可用。

- 扫描：Root 可写，4 个 CPU 簇，GPU Adreno750v2；自动识别 KernelSU-Tuner 与旧 perfweb 协同。
- 应用「省电」：CPU 0 672000–1248000，CPU 2 729600–1708800，CPU 5 729600–1612800，CPU 7 787200–1593600；GPU 231000000；CPU governor 变为 powersave；写入无 ERR（[应用后截图](reports/tuner-0.9.0/after-powersave.png)）。
- 恢复：成功写回首次修改前备份并清除备份；测试后另将旧 perfweb 原始 profile/mode 文件恢复，保留用户原 max 模式状态。
- 之前的直接 sysfs 测试受旧 perfweb lockd 与 95°C 温控影响，出现过 `ERR|...|target|actual`；改为旧后端协同后通过，证明冲突处理是必要的。
- 静态 QA、hot、module、root、scheme、devicetools、toolbox、APK 全量通过（见 `reports/overnight-2026-12-19.md` 和本轮测试命令）。
- [调频页面截图](reports/tuner-0.9.0/tuner.png)

## 已知边界

- 若 KernelSU-Tuner 的自动/看门狗开启，或游戏守护/其他模块改 profile，本页设置会被覆盖；界面会显示回读的实际值，需先停用其它写入者。
- 不提供 per-app 自动切换、温控伪装、锁频守护；本版只做用户触发的调频。
- 真正高频是否维持取决于 SoC 温控/系统功耗 HAL；本应用不会绕过温控，也不会在后台抢写。
- 未做 GPU 最小频率/调度器全量选择（按 KST 的高通安全路径，GPU 以频率上限为主）。
