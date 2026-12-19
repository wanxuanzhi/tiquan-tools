# 全应用英文资源（0.35.1）

## 目标

英文模式下，本应用自己的旧工具页、设置页、主题页、对话框、Toast、Snackbar、按钮、列表项和结果/错误消息使用英文资源，不再因为旧页面未翻译而回落到中文。

## 实现

- 资源文件：`assets/i18n/en.json`。键是源码中的中文界面片段，值是英文。0.35.1 静态检查时：源码含中文的字符串字面量 5131 个，全部有英文条目；英文值中没有汉字。
- 统一控件：`LocalizedViews.java` 提供 `LTextView`、`LButton`、`LCheckBox`、`LEditText`；`Ui` 的所有文本、按钮、复选框、编辑框都使用这些控件。`LTextView` 在 `setText` 时经过 `En.t`。
- 对话框：`GlassSheet.Builder` 在 `setTitle`/`setMessage`/`setItems`/按钮文本入口调用 `En.t`；`Ui.toast` 与 `GlassSnackbar` 同样处理。
- 旧页面直接设置文本（如状态刷新、结果消息）仍会经过上述控件；静态 QA 禁止新增绕过入口的 `new TextView`/`new Button`/`new CheckBox`/`new EditText`/`new AlertDialog.Builder`。
- 动态消息：`PhraseCatalog` 先查整句，再用最长片段替换。这样 `"前缀 " + 变量 + " 后缀"` 的结果消息也能把固定中文片段翻成英文，同时保留路径、包名、哈希和数值。资源片段拼接后分号紧邻英文单词时补一个空格，避免 `tools;It` 一类粘连。
- 语言设置：`ThemeSettings.language` / `LanguagePolicy` / `I18n` 保持原有归一化与异常回退；英文启用英文目录，中文原样显示。

## 边界

- 用户输入、终端/系统命令输出、日志、应用列表、访问到的第三方载荷不是本应用的界面文案，不保证翻译，也不会因为本地化而丢失或改变。
- 只是把“固定界面片段”翻成英文；没有外部翻译服务、没有联网。资源缺失时保持原文，不让界面崩溃。
- 英文资源不能替代应用原有显式 `I18n.t` 覆盖：显式双语文本仍直接使用其英文参数。

## 真机复核（0.35.1）

设备：Xiaomi 23127PN0CC / Android 16 / 432dpi / 1080×2403。测试前备份 `ui_theme_v1.xml`，测试后恢复中文/100%/普通/非 OLED。

- 英文、100%、普通文字：设置页 30 个文本节点，0 个含汉字。
- 英文、135%、高对比、纯黑 OLED：设置页上下两屏、主题页、工具箱均为 0 个中文节点；截图见 `reports/0.35.1-visual/final-settings-en-stress.png`、`theme-en-stress.png`、`final-toolbox-en-stress.png`。
- 135% 下曾发现工具箱卡片的 single-line 省略导致 “Requires Phoenix run…” 与 “Read-only · device-dependent” 截断；已改为标题/指标/状态自适应换行，复测截图不再截断。
- 主题页 OLED 与高对比开关、设置页字号 A− 按钮通过真机点击验证会更新偏好；悬浮窗权限弹窗和自动化权限弹窗为英文且无汉字。
- 真机截图/XML/备份原文件在 `reports/0.35.1-visual/`。
