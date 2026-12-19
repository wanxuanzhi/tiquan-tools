package com.dsh.perf.root;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * 内存回收参数与块设备 IO 调度的有限调校页。
 * 只写固定白名单节点，首次修改前保存旧值；每次写入回读确认，失败尝试回滚。
 */
public class PlatformTuneActivity extends Activity {
    private static final int[][] MEM_PRESETS = {
            {100, 100}, {60, 50}, {150, 150}
    };
    private static final String[] MEM_LABELS = {"均衡（100/100）", "少换出（60/50）", "积极回收（150/150）"};
    private static final int[] READ_AHEAD = {128, 256, 512, 1024};

    private TextView statusView;
    private TextView memView;
    private TextView ioView;
    private Button refresh;
    private Button ioButton;
    private Button restore;
    private final java.util.List<Button> presetButtons = new java.util.ArrayList<Button>();
    private PlatformTuner.Snapshot snapshot;
    private boolean busy = false;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        if (!AppIntegrity.isOfficial(this)) {
            Ui.toast(this, "非官方签名，已禁用调校页");
            finish();
            return;
        }
        if (!AccessGate.hasDeviceAuth(this)) {
            Ui.toast(this, "请先在主界面完成协议与本机授权");
            finish();
            return;
        }
        RootBridge.init(getApplicationContext());
        setContentView(Ui.backgroundWrapStatic(this, Ui.scroll(this, buildPage())));
        load();
    }

    private View buildPage() {
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        page.addView(back);
        page.addView(Ui.dim(this, "提权tools · 系统修改（临时）"));
        page.addView(Ui.title(this, "内存回收与 IO 调度"));
        page.addView(Ui.dim(this,
                "只写固定白名单节点：swappiness、vfs_cache_pressure，以及指定块设备的 scheduler/read_ahead_kb。"
                        + "即时生效，只影响本次开机；重启后由内核重置。ZRAM 只读展示，不修改压缩算法/容量/swap。"),
                Ui.mp(this, 2));

        LinearLayout warn = Ui.card(this);
        warn.addView(Ui.tv(this,
                "需要可用的 Root 通道（会走现有 RootBridge，可能触发 su/Shizuku 授权提示）。"
                        + "首次修改前会保存旧值；每次写入后回读确认，不一致会尝试恢复旧值；"
                        + "“恢复快照”按已保存旧值写回，若回读不一致会保留备份并明确失败。"
                        + "修改 IO 调度器可能影响存储性能/兼容性；不保证提升，也不替代厂商调校。",
                12.5f, Ui.C_TEXT));
        page.addView(warn, Ui.mp(this, 12));

        LinearLayout mem = Ui.card(this);
        mem.addView(Ui.h2(this, "内存回收参数"));
        memView = Ui.tv(this, "正在读取（可能需要 Root 授权）…", 12.5f, Ui.C_DIM);
        memView.setTextIsSelectable(true);
        mem.addView(memView, Ui.mp(this, 4));
        LinearLayout mrow = Ui.row(this);
        for (int i = 0; i < MEM_PRESETS.length; i++) {
            final int idx = i;
            Button b = Ui.smallCapsule(this, MEM_LABELS[i]);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { confirmMemory(MEM_PRESETS[idx], MEM_LABELS[idx]); }
            });
            presetButtons.add(b);
            if (i > 0) mrow.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 5), 1));
            mrow.addView(b, Ui.wp(this, 1f, 0));
        }
        mem.addView(mrow, Ui.mp(this, 8));
        page.addView(mem, Ui.mp(this, 12));

        LinearLayout io = Ui.card(this);
        io.addView(Ui.h2(this, "块设备 IO 调度"));
        ioView = Ui.tv(this, "正在读取…", 12.5f, Ui.C_DIM);
        ioView.setTextIsSelectable(true);
        io.addView(ioView, Ui.mp(this, 4));
        ioButton = Ui.button(this, "调整某个设备的调度器/预读…", false);
        ioButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { chooseDevice(); }
        });
        io.addView(ioButton, Ui.btnLp(this, 8));
        io.addView(Ui.tv(this,
                "只列出 /sys/block 下实际暴露 queue/scheduler 的块设备，并排除 loop/ram/zram。"
                        + "选项来自设备当前支持列表；调度器与预读逐个写入并回读。",
                11.5f, Ui.C_DIM), Ui.mp(this, 4));
        page.addView(io, Ui.mp(this, 12));

        LinearLayout controls = Ui.card(this);
        controls.addView(Ui.h2(this, "刷新与恢复"));
        statusView = Ui.tv(this, "尚未读取。", 12, Ui.C_DIM);
        statusView.setTextIsSelectable(true);
        controls.addView(statusView, Ui.mp(this, 2));
        LinearLayout ctl = Ui.row(this);
        refresh = Ui.button(this, "重新读取", false);
        refresh.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { load(); }
        });
        restore = Ui.button(this, "恢复本页快照", true);
        restore.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmRestore(); }
        });
        ctl.addView(refresh, Ui.wp(this, 1f, 0));
        ctl.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 8), 1));
        ctl.addView(restore, Ui.wp(this, 1f, 0));
        controls.addView(ctl, Ui.mp(this, 8));
        page.addView(controls, Ui.mp(this, 12));

        page.addView(Ui.tv(this,
                "风险：内存回收阈值过高可能导致更频繁换出/卡顿；过低可能让缓存回收不及时。"
                        + "IO 调度器只影响内核调度策略，不会改变分区内容。所有结果都在本次开机有效；"
                        + "本页不写属性、不挂载分区、不修改 SELinux。", 11.5f, Ui.C_DIM), Ui.mp(this, 12));
        return page;
    }

    private void load() {
        if (busy) return;
        busy = true;
        render();
        new Thread(new Runnable() {
            public void run() {
                final PlatformTuner.Snapshot s = PlatformTuner.scan(PlatformTuneActivity.this);
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        snapshot = s;
                        render();
                    }
                });
            }
        }, "platform-tune-scan").start();
    }

    private void render() {
        if (statusView == null) return;
        boolean root = snapshot != null && snapshot.root;
        if (snapshot == null) {
            memView.setText("尚未读取。");
            ioView.setText("尚未读取。");
            statusView.setText("点“重新读取”开始；读取会走现有 Root/Shizuku 通道。");
        } else if (!root) {
            memView.setText("不可用：" + snapshot.error);
            ioView.setText("不可用：" + snapshot.error);
            statusView.setText(PlatformTuner.hasBackup(this)
                    ? "已保存快照：\n" + PlatformTuner.backupSummary(this)
                    : "没有可恢复的快照。");
        } else {
            StringBuilder mb = new StringBuilder();
            mb.append("swappiness：").append(snapshot.swappiness < 0 ? "不可读" : snapshot.swappiness)
                    .append("  vfs_cache_pressure：")
                    .append(snapshot.vfsCachePressure < 0 ? "不可读" : snapshot.vfsCachePressure)
                    .append("\n").append(snapshot.meminfo).append("\nZRAM：\n")
                    .append(snapshot.zram.length() == 0 ? "不可读/未使用" : snapshot.zram);
            memView.setText(mb.toString());
            StringBuilder ib = new StringBuilder();
            if (snapshot.io == null || snapshot.io.isEmpty()) {
                ib.append("没有发现可直接读取 queue/scheduler 的块设备（或权限不足）。");
            } else {
                for (PlatformTuner.IoDevice d : snapshot.io) {
                    ib.append("· ").append(d.device)
                            .append("：").append(d.scheduler.length() == 0 ? "未知" : d.scheduler)
                            .append(" · 预读 ").append(d.readAheadKb < 0 ? "未知" : d.readAheadKb + " KiB")
                            .append("\n  可选：").append(join(d.available)).append('\n');
                }
            }
            ioView.setText(ib.toString());
            statusView.setText((PlatformTuner.hasBackup(this)
                    ? "已保存快照（可恢复）：\n" + PlatformTuner.backupSummary(this)
                    : "尚未保存快照；首次修改时会自动保存旧值。")
                    + (snapshot.error.length() > 0 ? "\n提示：" + snapshot.error : ""));
        }
        Ui.setEnabled(refresh, !busy);
        Ui.setEnabled(ioButton, !busy && root && snapshot.io != null && !snapshot.io.isEmpty());
        Ui.setEnabled(restore, !busy && root && PlatformTuner.hasBackup(this));
        for (Button b : presetButtons) Ui.setEnabled(b, !busy && root && snapshot.hasMemoryValues());
        refresh.setText(busy ? "正在读取…" : "重新读取");
    }

    private void confirmMemory(final int[] values, final String label) {
        if (busy || snapshot == null || !snapshot.root) return;
        SlideConfirmDialog.show(this, "应用内存回收模板？",
                label + "\n\n当前：" + snapshot.swappiness + " / " + snapshot.vfsCachePressure
                        + "\n目标：swappiness=" + values[0]
                        + "，vfs_cache_pressure=" + values[1]
                        + "\n\n写入后立即生效，只影响本次开机。首次修改会保存旧值；"
                        + "写入后会回读，失败尝试恢复。",
                "向右滑动应用模板",
                new Runnable() {
                    public void run() { applyMemory(values[0], values[1], label); }
                });
    }

    private void applyMemory(final int swappiness, final int vfs, final String label) {
        if (busy) return;
        busy = true;
        render();
        new Thread(new Runnable() {
            public void run() {
                final PlatformTuner.Result r = PlatformTuner.applyMemory(
                        PlatformTuneActivity.this, swappiness, vfs, label);
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        new GlassSheet.Builder(PlatformTuneActivity.this)
                                .setTitle(r.ok ? "已应用" : "未应用")
                                .setMessage(r.message).setPositiveButton("关闭", null).show();
                        load();
                    }
                });
            }
        }, "platform-tune-mem").start();
    }

    private void chooseDevice() {
        if (busy || snapshot == null || snapshot.io == null || snapshot.io.isEmpty()) return;
        final List<PlatformTuner.IoDevice> devices = snapshot.io;
        String[] labels = new String[devices.size()];
        for (int i = 0; i < devices.size(); i++) {
            PlatformTuner.IoDevice d = devices.get(i);
            labels[i] = d.device + "（当前 " + d.scheduler + "，预读 " + d.readAheadKb + " KiB）";
        }
        new GlassSheet.Builder(this)
                .setTitle("选择块设备")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        chooseIoAction(devices.get(which));
                    }
                }).show();
    }

    private void chooseIoAction(final PlatformTuner.IoDevice dev) {
        final String[] scheds = dev.available;
        String[] items = new String[scheds.length + READ_AHEAD.length];
        for (int i = 0; i < scheds.length; i++) items[i] = "调度器：" + scheds[i];
        for (int i = 0; i < READ_AHEAD.length; i++) {
            items[scheds.length + i] = "预读：" + READ_AHEAD[i] + " KiB";
        }
        new GlassSheet.Builder(this)
                .setTitle(dev.device)
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        if (which < scheds.length) confirmIo(dev, scheds[which], dev.readAheadKb, true);
                        else confirmIo(dev, dev.scheduler,
                                READ_AHEAD[which - scheds.length], false);
                    }
                }).show();
    }

    private void confirmIo(final PlatformTuner.IoDevice dev, final String scheduler,
                           final int readAhead, final boolean changeScheduler) {
        if (busy) return;
        if (changeScheduler && dev.readAheadKb < 0) {
            Ui.toast(this, "该设备预读值不可读，为避免意外写入，暂不允许在此修改调度器");
            return;
        }
        if (!changeScheduler && dev.scheduler.length() == 0) {
            Ui.toast(this, "该设备当前调度器不可读，为避免意外写入，暂不允许修改预读");
            return;
        }
        final String newSched = changeScheduler ? scheduler : dev.scheduler;
        final int newRa = changeScheduler ? dev.readAheadKb : readAhead;
        SlideConfirmDialog.show(this, "修改 " + dev.device + "？",
                "当前：调度器=" + dev.scheduler + "，预读=" + dev.readAheadKb + " KiB\n"
                        + "目标：调度器=" + newSched + "，预读=" + newRa + " KiB\n\n"
                        + "只写该设备的 queue/scheduler 与 read_ahead_kb；会回读确认，失败尝试恢复。"
                        + "只影响本次开机。",
                "向右滑动应用 IO 修改",
                new Runnable() {
                    public void run() { applyIo(dev.device, newSched, newRa); }
                });
    }

    private void applyIo(final String device, final String scheduler, final int readAhead) {
        if (busy) return;
        busy = true;
        render();
        new Thread(new Runnable() {
            public void run() {
                final PlatformTuner.Result r = PlatformTuner.applyIo(
                        PlatformTuneActivity.this, device, scheduler, readAhead);
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        new GlassSheet.Builder(PlatformTuneActivity.this)
                                .setTitle(r.ok ? "已应用" : "未应用")
                                .setMessage(r.message).setPositiveButton("关闭", null).show();
                        load();
                    }
                });
            }
        }, "platform-tune-io").start();
    }

    private void confirmRestore() {
        if (busy || !PlatformTuner.hasBackup(this)) return;
        SlideConfirmDialog.show(this, "恢复内存/IO 快照？",
                "将写回本页保存的旧值：\n" + PlatformTuner.backupSummary(this)
                        + "\n\n只写本页记录的节点；每项回读，失败保留备份。",
                "向右滑动恢复快照",
                new Runnable() { public void run() { restoreNow(); } });
    }

    private void restoreNow() {
        if (busy) return;
        busy = true;
        render();
        new Thread(new Runnable() {
            public void run() {
                final PlatformTuner.Result r = PlatformTuner.restoreAll(PlatformTuneActivity.this);
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        new GlassSheet.Builder(PlatformTuneActivity.this)
                                .setTitle(r.ok ? "已恢复" : "恢复未完成")
                                .setMessage(r.message).setPositiveButton("关闭", null).show();
                        load();
                    }
                });
            }
        }, "platform-tune-restore").start();
    }

    private static String join(String[] arr) {
        if (arr == null || arr.length == 0) return "（无）";
        StringBuilder b = new StringBuilder();
        for (String s : arr) {
            if (b.length() > 0) b.append("/");
            b.append(s);
        }
        return b.toString();
    }
}
