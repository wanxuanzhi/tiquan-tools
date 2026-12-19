# 调频·Root 0.8.1 验收补充

版本：`0.8.1` / versionCode `21`
APK：`out/root.apk`，999,694 B，SHA-256 `55022b8020ef58bbda84cbc8b675fd75b031b6ab648d81db247344a8523b9ba4`

## 本次变更

- 按用户要求，移除首页顶部右上角的 48dp 玻璃圆形呼吸灯（以及对应的 `Ui.statusLight` 帮助方法）；顶部只保留大标题与单行省略副标题。
- Root 状态横幅内的小状态点、绿色柔光与缩放入场保留不变。
- 其余液态玻璃布局、性能优化与安全修复与 0.8.0 一致；完整设计/性能数据见 `reports/ui-liquid-glass-0.8.0.md`。

## 验证

- 0.8.1 已构建、安装并真机截图（[home.png](reports/ui-0.8.1/home.png)）。
- 全量测试通过：静态 QA、hot、module、root、scheme、devicetools、toolbox、APK。
- 设备保持 Awake，DSH 位于前台；无断网、无重启。
