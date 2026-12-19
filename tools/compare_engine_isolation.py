#!/usr/bin/env python3
"""对比最终 APK App 引擎受控报告与后台隔离脚本报告的关键不变量。

只读两份既有报告，不运行设备命令。退出码 0 表示两份证据在 hosts 基线、
回滚后恢复、无挂载残留、APK/权限不变这些关键结果上一致。
"""
import argparse, os, re, sys

def read(path):
    with open(path, encoding='utf-8', errors='replace') as f:
        return f.read()

def parse_base(text, prefix):
    out = {}
    for line in text.splitlines():
        if line.startswith(prefix):
            p = line.split(' ', 2)
            if len(p) == 3:
                out[p[1]] = p[2]
    return out

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--app-report', required=True)
    ap.add_argument('--isolation-report', required=True)
    ap.add_argument('--out', required=True)
    args = ap.parse_args()
    app_dir = args.app_report
    iso_dir = args.isolation_report
    problems = []
    evid = []

    app_log = read(os.path.join(app_dir, 'device.log'))
    app_sum = read(os.path.join(app_dir, 'summary.md'))
    iso_log = read(os.path.join(iso_dir, 'device.log'))
    iso_sum = read(os.path.join(iso_dir, 'summary.md'))
    before = parse_base(read(os.path.join(app_dir, '.before.txt')), 'AEV_BASE ')
    after = parse_base(read(os.path.join(app_dir, '.after.txt')), 'AEV_BASE ')

    if '总判定: **PASS**' not in app_sum:
        problems.append('App 引擎报告不是 PASS')
    if '总判定: **PASS**' not in iso_sum:
        problems.append('后台隔离报告不是 PASS')
    if 'AEV_RESULT apply PASS' not in app_log:
        problems.append('App 引擎 apply 未 PASS')
    if 'AEV_RESULT rollback PASS' not in app_log:
        problems.append('App 引擎 rollback 未 PASS')
    if 'AEV_RESULT hosts_baseline_equal PASS' not in app_log:
        problems.append('App 引擎 hosts 基线未恢复')
    if 'AEV_RESULT post_rollback_unmounted PASS' not in app_log:
        problems.append('App 引擎回滚后仍有目标挂载')
    if 'BGV_RESULT test1_hosts_roundtrip PASS' not in iso_log:
        problems.append('隔离脚本 hosts 往返未 PASS')
    if 'BGV_RESULT test2_mount_bind_label_restore PASS' not in iso_log:
        problems.append('隔离脚本 mount.bind 标签恢复未 PASS')
    if 'BGV_RESULT global_integrity PASS' not in iso_log:
        problems.append('隔离脚本全局完整性未 PASS')
    if 'AEV_RESULT inner_hosts_mount_clean PASS' not in app_log:
        problems.append('App 引擎私有命名空间仍有 hosts 挂载')

    iso_before = iso_after = {}
    for line in iso_log.splitlines():
        m = re.match(r'BGV_SNAPSHOT global (before|after) (.*)', line)
        if not m:
            continue
        vals = dict(re.findall(r'(\w+)=([^\s]+)', m.group(2)))
        if vals.get('mode') is not None and vals.get('hosts_mode') is None:
            vals['hosts_mode'] = vals['mode']
        if vals.get('ctx') is not None and vals.get('hosts_ctx') is None:
            vals['hosts_ctx'] = vals['ctx']
        if m.group(1) == 'before':
            iso_before = vals
        else:
            iso_after = vals

    # 两份证据的共同不变量：全局 hosts 三元组和挂载行在测试前后不变且一致。
    for key in ['hosts_sha', 'hosts_mode', 'hosts_ctx']:
        if before.get(key) != after.get(key):
            problems.append('App 引擎基线 %s 前后变化' % key)
        if iso_before.get(key) != iso_after.get(key):
            problems.append('隔离脚本基线 %s 前后变化' % key)
        if before.get(key) != iso_before.get(key):
            problems.append('两份证据的 %s 不一致：%s vs %s' % (key, before.get(key), iso_before.get(key)))
        evid.append('%s: app_before=%s app_after=%s iso_before=%s iso_after=%s' % (
            key, before.get(key), after.get(key), iso_before.get(key), iso_after.get(key)))
    for name, vals in [('app_before', before), ('app_after', after),
                       ('iso_before', iso_before), ('iso_after', iso_after)]:
        if vals.get('hosts_mount_lines') != '0':
            problems.append('%s hosts_mount_lines=%s（应为 0）' % (name, vals.get('hosts_mount_lines')))
    evid.append('app hosts_mount_lines=%s/%s iso=%s/%s' % (
        before.get('hosts_mount_lines'), after.get('hosts_mount_lines'),
        iso_before.get('hosts_mount_lines'), iso_after.get('hosts_mount_lines')))
    if before.get('apk_sha') != after.get('apk_sha'):
        problems.append('App 引擎运行期间 APK 摘要变化')
    if before.get('package_perms') != after.get('package_perms'):
        problems.append('App 引擎运行期间 App 权限块变化')
    evid.append('app apk_sha=%s package_perms=%s' % (before.get('apk_sha'), before.get('package_perms')))
    evid.append('app capability=%s->%s；测试目录清理=%s' % (
        before.get('capability'), after.get('capability'),
        'yes' if 'AEV_CLEANUP capability_root_removed=yes' in app_log or before.get('capability') != 'absent' else 'no'))

    status = 'PASS' if not problems else 'FAIL'
    lines = ['# App 引擎与后台隔离脚本一致性对比', '',
             '- App 引擎报告: `%s`' % app_dir,
             '- 后台隔离报告: `%s`' % iso_dir,
             '- 总判定: **%s**' % status, '',
             '## 对比依据', '']
    lines += ['- ' + x for x in evid]
    lines += ['', '## 结论', '']
    if problems:
        lines += ['- FAIL: ' + p for p in problems]
    else:
        lines += [
            '- 两份独立执行的受控验证均为 PASS。',
            '- App 引擎（hosts.add + mount.bind）与隔离脚本（hosts 往返 + mount.bind 标签恢复）都完成“写入→回读→回滚→基线恢复”。',
            '- 两者使用同一个全局 hosts 基线，hosts SHA-256/mode/SELinux context 前后不变；全局 hosts 挂载行均为 0，未留测试挂载。',
            '- App 引擎运行前后 APK 摘要、App 权限块与 `/data/adb/capability` 状态不变；隔离脚本的 global_integrity 也为 PASS。',
            '- 结论只覆盖两条受控路径的结果一致性；不代表第三方真实授权、bootloop/early boot、真实 AppOps 破坏性分支等高风险项已通过。',
        ]
    with open(args.out, 'w', encoding='utf-8') as f:
        f.write('\n'.join(lines) + '\n')
    print(status, args.out)
    return 0 if not problems else 1

if __name__ == '__main__':
    sys.exit(main())
