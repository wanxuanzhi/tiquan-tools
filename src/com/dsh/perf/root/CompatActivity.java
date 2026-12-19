package com.dsh.perf.root;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * 离线兼容矩阵页：本机 profile 精确匹配 + 内核族 + 本地方案文档里的设备/SoC 线索。
 * 只读；不执行任何 Root/模块动作，不联网。
 */
public class CompatActivity extends Activity {
    private TextView localView;
    private TextView familiesView;
    private TextView devicesView;
    private TextView shortView;
    private TextView noteView;
    private Button allDevicesButton;
    private Button copyJsonButton;
    private CompatMatrix matrix;
    private DeviceInfo deviceInfo;
    private String matrixJson = "";

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        if (!AppIntegrity.isOfficial(this)) {
            Ui.toast(this, "非官方签名，已禁用兼容矩阵");
            finish();
            return;
        }
        deviceInfo = DeviceInfo.collect(this);
        setContentView(Ui.backgroundWrap(this, Ui.scroll(this, buildPage())));
        loadMatrix();
    }

    private View buildPage() {
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        page.addView(back);
        page.addView(Ui.dim(this, "提权tools · 0.35.2"));
        page.addView(Ui.title(this, "离线兼容矩阵"));
        page.addView(Ui.dim(this,
                "数据来自 APK 内的 profile 索引与本地方案文档快照；只做分类和线索展示，不联网。"
                        + "只有完整 uname release 精确匹配的内置 profile 才能执行。"), Ui.mp(this, 2));

        localView = card(page, "本机分类", "读取中…");
        familiesView = card(page, "内置内核族（82 个 profile）", "读取中…");
        devicesView = card(page, "设备线索（完整 release）", "读取中…");
        shortView = card(page, "短版本 / SoC 线索（非精确）", "读取中…");

        LinearLayout actions = Ui.card(this);
        allDevicesButton = Ui.button(this, "查看全部设备线索", false);
        allDevicesButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showAllDevices(); }
        });
        Ui.setEnabled(allDevicesButton, false);
        actions.addView(allDevicesButton, Ui.mp(this, 2));
        copyJsonButton = Ui.button(this, "复制矩阵 JSON（只含本地线索）", false);
        copyJsonButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { copyMatrix(); }
        });
        Ui.setEnabled(copyJsonButton, false);
        actions.addView(copyJsonButton, Ui.mp(this, 8));
        page.addView(actions, Ui.mp(this, 12));

        LinearLayout note = Ui.card(this);
        note.addView(Ui.h2(this, "边界"));
        noteView = Ui.tv(this, "正在加载…", 12, Ui.C_DIM);
        noteView.setTextIsSelectable(true);
        note.addView(noteView, Ui.mp(this, 4));
        page.addView(note, Ui.mp(this, 12));
        return page;
    }

    private TextView card(LinearLayout page, String title, String initial) {
        LinearLayout c = Ui.card(this);
        c.addView(Ui.h2(this, title));
        TextView v = Ui.tv(this, initial, 12.5f, Ui.C_DIM);
        v.setTextIsSelectable(true);
        c.addView(v, Ui.mp(this, 4));
        page.addView(c, Ui.mp(this, 12));
        return v;
    }

    private void loadMatrix() {
        new Thread(new Runnable() {
            public void run() {
                String json = "";
                String error = "";
                InputStream in = null;
                try {
                    in = getAssets().open("compat/matrix.json");
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) > 0 && out.size() < 512 * 1024) out.write(buf, 0, n);
                    json = new String(out.toByteArray(), "UTF-8");
                } catch (Throwable e) {
                    error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                } finally {
                    if (in != null) try { in.close(); } catch (Throwable ignored) {}
                }
                final String fjson = json;
                final String ferror = error;
                final CompatMatrix fm = CompatMatrix.parse(fjson);
                String profile = "";
                String support = "";
                try { profile = GhostRoot.currentProfileRelease(CompatActivity.this); } catch (Throwable ignored) {}
                try { support = GhostRoot.supportReason(CompatActivity.this); } catch (Throwable ignored) {}
                final String fprofile = profile == null ? "" : profile;
                final String fsupport = support == null ? "" : support;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        matrix = fm;
                        matrixJson = fjson;
                        if (fm == null) {
                            localView.setText("本机 profile 匹配：" + (fprofile.length() > 0 ? fprofile : "无法读取")
                                    + "\n矩阵加载失败：" + ferror
                                    + "\n请重新安装官方 APK；此页不会联网补数据。");
                            familiesView.setText("无数据");
                            devicesView.setText("无数据");
                            shortView.setText("无数据");
                            noteView.setText("矩阵文件缺失或解析失败；没有执行任何操作。");
                            return;
                        }
                        renderLocal(fprofile, fsupport);
                        renderFamilies(fm);
                        renderDevices(fm, fprofile);
                        renderShortHints(fm);
                        Ui.setEnabled(allDevicesButton, true);
                        Ui.setEnabled(copyJsonButton, true);
                        StringBuilder nb = new StringBuilder();
                        nb.append(fm.note).append('\n');
                        nb.append("来源：");
                        for (int i = 0; i < fm.sources.size(); i++) {
                            if (i > 0) nb.append("；");
                            nb.append(fm.sources.get(i));
                        }
                        nb.append("\n内置 profile：").append(fm.profileCount)
                                .append(" 个；有完整 release 设备线索：")
                                .append(fm.profileCount - fm.profilesWithoutDeviceHints)
                                .append(" 个；尚无设备线索：").append(fm.profilesWithoutDeviceHints).append(" 个\n");
                        nb.append("矩阵 SHA-256：").append(LegalDocs.sha256(fjson)).append('\n');
                        nb.append("短版本线索不是 profile 支持证明；设备名/证据来自本地方案文档，未经本应用逐机验证。"
                                + "不同机型即使 release 相同，也不保证同一链可用；永远以精确 release + 本机验证为准。");
                        noteView.setText(nb.toString());
                    }
                });
            }
        }).start();
    }

    private void renderLocal(String profile, String support) {
        StringBuilder sb = new StringBuilder();
        sb.append("品牌/型号：").append(deviceInfo.brand).append(' ').append(deviceInfo.model).append('\n');
        sb.append("代号/产品：").append(deviceInfo.device).append(" / ").append(deviceInfo.product).append('\n');
        sb.append("SoC：").append(deviceInfo.soc).append(" · ABIs：").append(deviceInfo.abis).append('\n');
        sb.append("Android：").append(deviceInfo.androidVersion)
                .append(" · SDK ").append(deviceInfo.sdk)
                .append(" · 安全补丁 ").append(deviceInfo.securityPatch).append('\n');
        sb.append("内核：").append(deviceInfo.kernel).append('\n');
        sb.append("SELinux：").append(deviceInfo.selinux).append('\n');
        if (profile.length() > 0) {
            sb.append("内置 profile：精确匹配\n").append(profile).append('\n');
            sb.append("GhostLock 条件：").append(support.length() == 0 ? "满足" : support);
        } else {
            sb.append("内置 profile：无精确匹配\n");
            sb.append("GhostLock 条件：").append(support.length() == 0 ? "当前内核不在内置 profile 中" : support);
        }
        localView.setTextColor(profile.length() > 0 ? Ui.C_TEXT : Ui.C_WARN);
        localView.setText(sb.toString());
    }

    private void renderFamilies(CompatMatrix m) {
        StringBuilder sb = new StringBuilder();
        for (CompatMatrix.Family f : m.families) {
            sb.append(f.kernel).append(" · ").append(f.android)
                    .append(" · ").append(f.count).append(" 个 profile")
                    .append(" · patch ").append(f.patchMin)
                    .append(f.patchMin == f.patchMax ? "" : "-" + f.patchMax)
                    .append(" · 设备线索 ").append(f.deviceHintCount).append('\n');
        }
        sb.append("\n分类依据：内置 uname release 的主/次版本、android 代际、补丁号范围。"
                + "族只是索引；同族不同补丁不保证 KMI/offset 兼容。");
        familiesView.setTextColor(Ui.C_TEXT);
        familiesView.setText(sb.toString().trim());
    }

    private void renderDevices(CompatMatrix m, String profile) {
        java.util.List<CompatMatrix.Device> list = new java.util.ArrayList<CompatMatrix.Device>();
        if (profile != null && profile.length() > 0) {
            list.addAll(m.devicesForRelease(profile));
        }
        for (CompatMatrix.Device d : m.devices) {
            if (!list.contains(d)) list.add(d);
        }
        if (list.isEmpty()) {
            devicesView.setText("本地方案文档中没有与内置 profile 精确 release 对应的设备线索。");
            return;
        }
        StringBuilder sb = new StringBuilder();
        int n = Math.min(8, list.size());
        for (int i = 0; i < n; i++) appendDevice(sb, list.get(i), true);
        if (list.size() > n) sb.append("…还有 ").append(list.size() - n).append(" 个，点“查看全部设备线索”。\n");
        sb.append("\n共 ").append(list.size()).append(" 个设备线索；证据文字来自本地方案快照，不是本应用实测。");
        devicesView.setTextColor(Ui.C_TEXT);
        devicesView.setText(sb.toString().trim());
    }

    private void renderShortHints(CompatMatrix m) {
        if (m.shortHints.isEmpty()) {
            shortView.setText("没有短版本/SoC 线索。");
            return;
        }
        StringBuilder sb = new StringBuilder();
        int n = Math.min(8, m.shortHints.size());
        for (int i = 0; i < n; i++) appendDevice(sb, m.shortHints.get(i), false);
        if (m.shortHints.size() > n) sb.append("…还有 ").append(m.shortHints.size() - n).append(" 个。\n");
        sb.append("\n这些只有 kernel 短版本（如 6.1.138），没有匹配到某个内置 release；只能用来找 SoC/代号的线索，绝不能当作可执行 profile。");
        shortView.setTextColor(Ui.C_TEXT);
        shortView.setText(sb.toString().trim());
    }

    private static void appendDevice(StringBuilder sb, CompatMatrix.Device d, boolean exact) {
        sb.append("· ").append(d.name);
        if (d.codenameModel.length() > 0) sb.append("（").append(d.codenameModel).append("）");
        sb.append('\n');
        sb.append("  SoC：").append(d.soc.isEmpty() ? "未知" : android.text.TextUtils.join("/", d.soc));
        if (!d.spl.isEmpty()) sb.append(" · SPL：").append(android.text.TextUtils.join("/", d.spl));
        sb.append(" · 证据：").append(evidenceLabel(d.evidence)).append('\n');
        if (exact) {
            sb.append("  内置 release（").append(d.kernels.size()).append("）：");
            for (int i = 0; i < d.kernels.size() && i < 2; i++) {
                if (i > 0) sb.append("；");
                sb.append(d.kernels.get(i));
            }
            if (d.kernels.size() > 2) sb.append("；等");
            sb.append('\n');
        } else {
            sb.append("  短内核：").append(android.text.TextUtils.join(" / ", d.shortKernels)).append('\n');
        }
    }

    private static String evidenceLabel(String e) {
        if ("user-reported".equals(e)) return "来源标注 User Reported";
        if ("tested".equals(e)) return "来源标注 Tested（非本应用验证）";
        if ("experimental".equals(e)) return "来源标注 Experimental";
        return "来源文档列出";
    }

    private void showAllDevices() {
        if (matrix == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append("完整 release 线索（").append(matrix.devices.size()).append("）：\n\n");
        for (CompatMatrix.Device d : matrix.devices) appendDevice(sb, d, true);
        if (!matrix.shortHints.isEmpty()) {
            sb.append("\n短版本 / SoC 线索（").append(matrix.shortHints.size()).append("）：\n\n");
            for (CompatMatrix.Device d : matrix.shortHints) appendDevice(sb, d, false);
        }
        String text = sb.toString();
        if (text.length() > 50000) text = text.substring(0, 50000) + "\n…内容过长，已截断；请复制 JSON 获取全部。";
        new GlassSheet.Builder(this).setTitle("设备线索")
                .setMessage(text).setPositiveButton("关闭", null).show();
    }

    private void copyMatrix() {
        if (matrixJson.length() == 0) return;
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("兼容矩阵 JSON", matrixJson));
                Ui.toast(this, "已复制矩阵 JSON（只含本地兼容线索）");
            }
        } catch (Throwable e) {
            Ui.toast(this, "复制失败");
        }
    }
}
