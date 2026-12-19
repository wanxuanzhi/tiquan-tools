# 权限引导与受限分支（0.35.1）

## 悬浮窗

- 未授权：安全与清理页的悬浮球入口显示“权限受限：需要悬浮窗权限”，说明这是可选权限，并提供“去设置”。
- 从系统设置返回仍无权限：`FloatingBallService.consumePendingDenied` 消费待启用标记，主界面显示“权限受限：未授予悬浮窗权限”，提示可再次进入系统设置；不再静默停在未开启状态。
- 已授权返回：`syncState` 自动开启前台悬浮球，主界面刷新开关与状态行（“On · temperature shown in overlay”）。
- 真机测试（英文）：确认“权限受限”弹窗；打开系统“显示在其他应用在上层”页面；在 MIUI 系统页上脚本点击开关未改变 AppOps，记录为**系统限制**；改用 AppOps 临时 `allow` 做功能验证，返回后自动开启、状态行刷新。长按和上滑均打开 Quick control center；“Cleanup & exit”只进入带滑动确认的 DangerAction 页，未执行清理。测试后恢复 `SYSTEM_ALERT_WINDOW=ignore`、悬浮球关闭。
- 未声称“用户手动点系统设置开关”已由脚本成功通过。

## 自动化/状态通知

- 状态通知或自动化开关检测到通知权限不足时，显示“权限受限”弹窗并引导去系统通知设置。
- 真机测试：初始 `POST_NOTIFICATIONS=granted`；受控执行 `pm revoke`（随后恢复 `pm grant`）后打开 AutomationActivity，按 Enable automation 弹出 `Notification permission limited` 引导。自动化真实调度写入未执行。
- 能力包自身不批量修改真实第三方应用；AppOps 拒绝 `pm grant` 和权限条目缺失在 JVM 假执行器中覆盖，真实第三方授权成功路径标为“需真实目标包单测”。

## 高风险/未真机触发

bootloop/early boot、重启后挂载残留、真实 AppOps 破坏性分支、第三方真实授权成功路径仍不做真机触发；持久化保持 Dry-Run；SELinux 保持只检查不 apply；`mount.bind` 源标签恢复失败只由 JVM 与设备 WARN 注入覆盖。
