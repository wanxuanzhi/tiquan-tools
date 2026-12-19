# 本地日志诊断规则说明

本目录的 `rules.tsv` 由 `tools/gen_diag_rules.py` 生成，当前共 576 条规则。生成脚本可重复运行：

```sh
python3 tools/gen_diag_rules.py
```

## 来源与独立性

- 规则为本项目独立编写，依据公开的 Android、Linux 内核、SELinux/AVC、KernelSU/APatch/Magisk 等日志语义整理。
- 不复制任何第三方规则库、检测脚本或专有规则文件。
- 规则是按“场景、对象、权限、errno、返回码”组合整理的离线匹配矩阵，不包含从别处直接搬运的规则条目。

## 数据与网络

- 仅用于本机离线日志匹配，不联网，不上传日志或匹配结果。
- `rules.tsv` 不包含 keystore、账号、API Key、token、设备序列号或其他隐私数据。
- 诊断器读取日志后是否展示、保存或外发，由应用自身流程和用户决定；本规则库不负责外发。

## 使用边界

- 规则只给出日志线索和下一步排查顺序，不构成硬件、内核或设备安全保证，也不能替代对具体设备和版本的验证。
- 同一行日志可能命中多条规则，应按优先级并结合设备型号、内核版本、SELinux 上下文、返回码和实际复现结果综合判断。
- 建议先只读核对、先备份或创建快照、先精确匹配设备 profile 与内核 offset，再考虑任何修改。
- 规则与建议不包含禁用 SELinux、绕过验证、自动重试高风险注入或扩大全局权限的内容。

## 文件格式

`rules.tsv` 为 8 列 TSV，无表头、无空行：

`id	category	cause	priority	regex	keywords	advice	next`

- `id`：从 D001 起连续编号。
- `category`：dmesg、logcat、selinux、exit、mount、permission、engine、patch、su、module。
- `cause`：OFFSET、SYMBOL、SELINUX、FIXED、PERM、DRIVER、MOUNT、PATCH_CONFLICT、VENDOR。其中 VENDOR 表示厂商内核节点/OEM 驱动节点拒绝（无 avc 的 EACCES/EPERM、vendor_init / vendor 路径拒绝、OEM 节点主动拒绝等）。
- `priority`：1–5，越严重或越明确越高。
- `regex`：Java 正则，使用 `Pattern.CASE_INSENSITIVE` 匹配，单条不超过 400 字符。
- `keywords`：2–5 个特征关键词，以 `|` 分隔。
- `advice`：一句中文修复建议。
- `next`：中文下一步尝试顺序，以 `|` 分隔。

## 校验

- 生成脚本内置校验：规则数不少于 500，每行 8 列，ID 唯一连续，category/cause 合法，priority 为 1–5，keywords 为 2–5 个，字段内无 tab/换行，正则长度受限且无重复。
- 发布前另用 Python 独立检查 TSV 的行数、列数、ID、类别、cause、字段与重复正则。
- 使用 Java 21 的 `Pattern.compile(..., Pattern.CASE_INSENSITIVE)` 对全部 576 条正则逐条编译验证，结果为 576 条全部通过、0 条失败。
- `test/diag/run.sh` 覆盖规则数阈值、9 类 cause 各自命中样本、VENDOR 厂商节点样本、优先级/同级稳定排序、规则解析边界、脱敏与建议只读检查。
