package com.dsh.perf.root;

import android.app.Activity;

/**
 * 快捷控制面板/悬浮球共用的调频确认流程。读取真实节点、写入前备份、写入后回读，
 * 并始终经过 SlideConfirmDialog；不提供静默写入入口。
 */
final class TunerQuickActions {
    private TunerQuickActions() {}

    static String label(String key, boolean english) {
        if ("powersave".equals(key)) return english ? "Powersave" : "省电";
        if ("performance".equals(key)) return english ? "Performance" : "性能";
        if ("gaming".equals(key)) return english ? "Gaming" : "游戏";
        return english ? "Balanced" : "均衡";
    }

    static String ruleLabel(String rule, boolean english) {
        if (AutomationPolicy.RULE_SCREEN_OFF.equals(rule)) {
            return english ? "Screen off" : "息屏";
        }
        if (AutomationPolicy.RULE_THERMAL.equals(rule)) {
            return english ? "High temperature" : "高温";
        }
        if (AutomationPolicy.RULE_GAME.equals(rule)) {
            return english ? "Game foreground" : "游戏前台";
        }
        if (AutomationPolicy.RULE_CHARGING.equals(rule)) {
            return english ? "Charging" : "充电";
        }
        return english ? "Idle baseline" : "空闲回退";
    }

    static void confirmPreset(final Activity a, final String key, final Runnable onApplied) {
        if (a == null || a.isFinishing()) return;
        final boolean en = I18n.english(a);
        if (!AppIntegrity.isOfficial(a)) {
            Ui.toast(a, I18n.t(a, "非官方签名，已禁用调频", "Unofficial build: tuning disabled"));
            return;
        }
        if (!AccessGate.canUseRootTools(a)) {
            Ui.toast(a, I18n.t(a, "请先完成协议与本机授权", "Complete device authorization first"));
            return;
        }
        final Tuner.Preset p = Tuner.preset(key);
        final GlassLoading loading = GlassLoading.show(a,
                I18n.t(a, "正在读取 CPU/GPU 频率节点…", "Reading CPU/GPU frequency nodes…"));
        new Thread(new Runnable() {
            public void run() {
                final Tuner.Snapshot s;
                try { s = Tuner.scan(); } catch (Throwable t) {
                    showFail(a, loading, I18n.t(a, "读取频率失败", "Frequency read failed"));
                    return;
                }
                a.runOnUiThread(new Runnable() {
                    public void run() {
                        loading.dismiss();
                        if (a.isFinishing()) return;
                        if (s == null || !s.root) {
                            Ui.toast(a, s != null && s.error != null && s.error.length() > 0
                                    ? s.error
                                    : I18n.t(a, "没有可用的 Root，不能写入频率", "No usable root; cannot write clocks"));
                            return;
                        }
                        SlideConfirmDialog.show(a,
                                I18n.t(a, "应用", "Apply") + "「" + label(key, en)
                                        + I18n.t(a, "」预设？", "\" preset?"),
                                I18n.t(a, "将写入 CPU 簇与 GPU 的真实支持频率档位；写入前自动备份，写入后立即回读。"
                                                + "只影响本次开机。本地自动化开启时，之后的自动规则可能覆盖这次手动预设。",
                                        "Writes real supported CPU/GPU clock steps, backs up first, and reads back. "
                                                + "Lasts until reboot. An enabled automation rule may override this manual preset."),
                                I18n.t(a, "向右滑动应用", "Slide to apply"),
                                new Runnable() {
                                    public void run() { applyConfirmed(a, s, p, onApplied); }
                                });
                    }
                });
            }
        }, "quick-tuner-scan").start();
    }

    private static void applyConfirmed(final Activity a, final Tuner.Snapshot s,
                                       final Tuner.Preset p, final Runnable onApplied) {
        final GlassLoading loading = GlassLoading.show(a,
                I18n.t(a, "正在写入并回读…", "Applying and verifying…"));
        new Thread(new Runnable() {
            public void run() {
                Tuner.Result r;
                try { r = Tuner.applyPreset(a, s, p); } catch (Throwable t) {
                    showFail(a, loading, t.getMessage() == null ? "调频失败" : t.getMessage());
                    return;
                }
                final boolean ok = r != null && r.ok;
                final String msg = r == null ? "调频没有返回结果" : r.message;
                a.runOnUiThread(new Runnable() {
                    public void run() {
                        loading.dismiss();
                        if (a.isFinishing()) return;
                        Ui.toast(a, msg == null || msg.length() == 0
                                ? I18n.t(a, ok ? "已应用" : "未应用", ok ? "Applied" : "Not applied")
                                : msg);
                        if (ok && onApplied != null) onApplied.run();
                    }
                });
            }
        }, "quick-tuner-apply").start();
    }

    private static void showFail(final Activity a, final GlassLoading loading, final String msg) {
        a.runOnUiThread(new Runnable() {
            public void run() {
                loading.dismiss();
                if (!a.isFinishing()) Ui.toast(a, msg);
            }
        });
    }
}
