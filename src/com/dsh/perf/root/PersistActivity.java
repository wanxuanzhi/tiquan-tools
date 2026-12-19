package com.dsh.perf.root;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * v0.31 声明式持久化编排器页：只做模板导入、严格校验、签名验证、结构预览、
 * 纯逻辑 Dry-Run 与模板导出。没有任何真实持久化执行入口；界面上的“执行持久化”
 * 与“一键撤销持久化”永久置灰。
 */
public class PersistActivity extends Activity {
    private static final int REQ_PICK = 4201;
    private static final String TEMPLATE_DIR = "persist/templates/";
    private static final String[] TEMPLATE_FILES = {
            "dirtyfrag-lkm.json", "dfreroot-systemuid.json"
    };
    private static final String[] TEMPLATE_LABELS = {
            "内置模板：DirtyFrag LKM（未验证）",
            "内置模板：DFReroot system-UID（未验证）"
    };
    private static final String[] CHANNEL_ORDER = {
            "ROOTD", "SHIZUKU_SU", "DIRECT_SU", "SHIZUKU_SHELL"
    };

    private TextView previewView;
    private TextView hashView;
    private TextView exportView;
    private TextView dryRunView;
    private TextView reportView;
    private EditText expectedHash;
    private Button fileButton;
    private Button dryRunButton;
    private Button reportButton;
    private Button exportButton;
    private Button applyButton;
    private Button rollbackButton;
    private final List<Button> templateButtons = new ArrayList<Button>();

    private PersistRoute.Result current;
    private PersistReport.Report lastReport;
    private byte[] currentRaw;
    private String currentSource = "";
    private boolean busy = false;
    private boolean hashRejected = false;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        if (!AppIntegrity.isOfficial(this)) {
            Ui.toast(this, "非官方签名，已禁用持久化编排器");
            finish();
            return;
        }
        setContentView(Ui.backgroundWrap(this, Ui.scroll(this, buildPage())));
        updateHashStatus();
        updateButtons();
    }

    @Override protected void onResume() {
        super.onResume();
        if (!busy) updateButtons();
    }

    private View buildPage() {
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        page.addView(back);
        page.addView(Ui.dim(this, "0.31 持久化编排器 · 仅契约/模拟，未真机验证"));
        page.addView(Ui.title(this, "声明式持久化路线"));
        page.addView(Ui.dim(this,
                "本页只解析、验签、预览与 Dry-Run 演练：不执行 shell、不挂载、不写系统文件、不联网，"
                        + "也不会自动安装或启用任何东西。"), Ui.mp(this, 2));

        LinearLayout boundary = Ui.card(this);
        boundary.addView(Ui.h2(this, "本版边界"));
        boundary.addView(Ui.dim(this,
                "· 本机 KernelSU 为临时 late-load，重启后不会自动获得 Root。\n"
                        + "· 没有真实持久化载体/执行器；冷启动路线一律阻断。\n"
                        + "· 所有路线都只是模板/契约，未真机验证；本版不接受 VERIFIED。\n"
                        + "· “执行持久化”和“一键撤销持久化”只是置灰占位。"), Ui.mp(this, 4));
        page.addView(boundary, Ui.mp(this, 12));

        LinearLayout selectCard = Ui.card(this);
        selectCard.addView(Ui.h2(this, "载入路线"));
        selectCard.addView(Ui.dim(this,
                "选择本地 .json（原始 UTF-8 最大 64KB）或内置模板。只接受 format=1 的严格 schema；"
                        + "未知字段、超限、未知适配器、非法条件参数一律拒绝。"), Ui.mp(this, 2));
        fileButton = Ui.button(this, "导入本地 JSON 文件（≤64KB）", false);
        fileButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickFile(); }
        });
        selectCard.addView(fileButton, Ui.mp(this, 8));
        for (int i = 0; i < TEMPLATE_FILES.length; i++) {
            final String file = TEMPLATE_FILES[i];
            Button b = Ui.smallCapsule(this, TEMPLATE_LABELS[i]);
            b.setAllCaps(false);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (!busy) loadTemplate(file);
                }
            });
            templateButtons.add(b);
            selectCard.addView(b, Ui.mp(this, 6));
        }
        expectedHash = Ui.edit(this, "预期 SHA-256（可选）", false);
        expectedHash.setTextSize(13f);
        expectedHash.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) {
                updateHashStatus();
                updateButtons();
            }
        });
        selectCard.addView(expectedHash, Ui.mp(this, 8));
        hashView = Ui.tv(this, "尚未导入有效路线。", 12, Ui.C_DIM);
        hashView.setTextIsSelectable(true);
        selectCard.addView(hashView, Ui.mp(this, 3));
        page.addView(selectCard, Ui.mp(this, 12));

        LinearLayout previewCard = Ui.card(this);
        previewCard.addView(Ui.h2(this, "结构、哈希与签名"));
        previewView = Ui.tv(this, "还没有选择路线。", 12.5f, Ui.C_DIM);
        previewView.setTextIsSelectable(true);
        previewCard.addView(previewView, Ui.mp(this, 4));
        exportButton = Ui.button(this, "导出模板（不安装）", false);
        exportButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { exportTemplate(); }
        });
        previewCard.addView(exportButton, Ui.mp(this, 10));
        exportView = Ui.tv(this, "", 12, Ui.C_DIM);
        exportView.setTextIsSelectable(true);
        previewCard.addView(exportView, Ui.mp(this, 4));
        previewCard.addView(Ui.dim(this,
                "导出只把当前已校验的原始 JSON 写到 "
                        + "getExternalFilesDir(null)/persist-templates/<id>.json；不会安装、启用或执行。"),
                Ui.mp(this, 4));
        page.addView(previewCard, Ui.mp(this, 12));

        LinearLayout dryCard = Ui.card(this);
        dryCard.addView(Ui.h2(this, "Dry-Run 演练与步骤级推演报告（只读事实，不执行）"));
        dryCard.addView(Ui.dim(this,
                "后台只读采集 boot_id、内核版本、KMI、SoC、Bootloader 状态、缓存的通道探测结果、"
                        + "Boot Guard 与 /data/adb/modules；不会重新探测通道或执行 Root 命令。"
                        + "USER_CONFIRM 只标 WAIT，不算通过。"), Ui.mp(this, 2));
        dryRunButton = Ui.button(this, "Dry-Run 演练", true);
        dryRunButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { runDryRun(); }
        });
        dryCard.addView(dryRunButton, Ui.mp(this, 8));
        dryRunView = Ui.tv(this, "尚未演练。", 12.5f, Ui.C_DIM);
        dryRunView.setTextIsSelectable(true);
        dryCard.addView(dryRunView, Ui.mp(this, 6));
        dryCard.addView(Ui.dim(this,
                "演练后可导出步骤级推演报告（前置条件、步骤、快照、预计恢复点、风险等级与脱敏设备事实），"
                        + "供社区验证。报告只写到 getExternalFilesDir(\"persist-reports\")/"
                        + "<id>-<timestamp>.md 与 .json；不会自动发送、不联网，"
                        + "也不包含 boot_id 原值、通道探测 detail 或已安装模块列表。"), Ui.mp(this, 6));
        reportButton = Ui.button(this, "导出推演报告（社区验证用）", false);
        reportButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { exportReport(); }
        });
        dryCard.addView(reportButton, Ui.mp(this, 8));
        reportView = Ui.tv(this, "尚未生成推演报告：先运行 Dry-Run 演练。", 12f, Ui.C_DIM);
        reportView.setTextIsSelectable(true);
        dryCard.addView(reportView, Ui.mp(this, 4));
        page.addView(dryCard, Ui.mp(this, 12));

        LinearLayout execCard = Ui.card(this);
        execCard.addView(Ui.h2(this, "持久化执行（占位）"));
        execCard.addView(Ui.dim(this,
                "占位：当前无真实载体/执行器，未启用。\n"
                        + "本机 KernelSU 为临时 late-load，重启后不会自动获得 Root；冷启动路线一律阻断。"
                        + "只有在本机存在真实持久化载体，且导入通过验签的实测路线后，才会开放"
                        + "“执行持久化”与“一键撤销持久化”；当前两者都不满足，因此继续置灰。"
                        + "没有真实载体前，任何执行/撤销入口都可能造成 bootloop 或变砖。"), Ui.mp(this, 4));
        applyButton = Ui.button(this, "执行持久化（占位：未启用）", false);
        Ui.setEnabled(applyButton, false);
        execCard.addView(applyButton, Ui.mp(this, 8));
        rollbackButton = Ui.button(this, "一键撤销持久化（占位：未启用）", false);
        Ui.setEnabled(rollbackButton, false);
        execCard.addView(rollbackButton, Ui.mp(this, 6));
        page.addView(execCard, Ui.mp(this, 12));

        page.addView(Ui.dim(this,
                "本地校验、哈希与签名只证明文件与模板一致，不证明路线能在本机工作，也不构成安全承诺。"
                        + "不要导入来源不明的路线；本页不联网拉取路线，也不执行路线里的任何脚本。"),
                Ui.mp(this, 14));
        return page;
    }

    // ------------------------------------------------------------------
    // 文件 / 模板载入
    // ------------------------------------------------------------------

    private void pickFile() {
        if (busy) return;
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_PICK);
        } catch (Throwable e) {
            previewView.setTextColor(Ui.C_DANGER);
            previewView.setText("无法打开系统文件选择器：" + e.getClass().getSimpleName());
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        loadJsonFromUri(uri);
    }

    private void loadTemplate(final String file) {
        busy = true;
        updateButtons();
        previewView.setTextColor(Ui.C_DIM);
        previewView.setText("正在读取内置模板…");
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                byte[] bytes = null;
                String error = "";
                InputStream in = null;
                try {
                    in = app.getAssets().open(TEMPLATE_DIR + file);
                    bytes = readLimited(in);
                } catch (TooLargeException e) {
                    error = "模板超过 " + PersistRoute.MAX_FILE_BYTES + " 字节上限";
                } catch (Throwable e) {
                    error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                } finally {
                    if (in != null) try { in.close(); } catch (Throwable ignored) {}
                }
                final byte[] fbytes = bytes;
                final String ferror = error;
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        if (fbytes == null) {
                            showFailure("内置模板读取失败：" + ferror, null);
                        } else {
                            parseAndShow(fbytes, "内置模板 " + file);
                        }
                        updateButtons();
                    }
                });
            }
        }, "persist-template").start();
    }

    private void loadJsonFromUri(final Uri uri) {
        busy = true;
        updateButtons();
        previewView.setTextColor(Ui.C_DIM);
        previewView.setText("正在读取本地文件…");
        new Thread(new Runnable() {
            public void run() {
                byte[] bytes = null;
                String error = "";
                InputStream in = null;
                try {
                    in = getContentResolver().openInputStream(uri);
                    if (in == null) throw new IOException("无法打开文件");
                    bytes = readLimited(in);
                } catch (TooLargeException e) {
                    error = "文件超过 " + PersistRoute.MAX_FILE_BYTES + " 字节上限";
                } catch (Throwable e) {
                    error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                } finally {
                    if (in != null) try { in.close(); } catch (Throwable ignored) {}
                }
                final byte[] fbytes = bytes;
                final String ferror = error;
                final String label = uri.getLastPathSegment();
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        if (fbytes == null) {
                            showFailure("文件读取失败：" + ferror, null);
                        } else {
                            parseAndShow(fbytes, "本地文件 " + label);
                        }
                        updateButtons();
                    }
                });
            }
        }, "persist-import").start();
    }

    private static byte[] readLimited(InputStream in) throws IOException, TooLargeException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            if (out.size() + n > PersistRoute.MAX_FILE_BYTES) throw new TooLargeException();
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static final class TooLargeException extends Exception {
        TooLargeException() {
            super("too large");
        }
    }

    // ------------------------------------------------------------------
    // 校验、预览、哈希
    // ------------------------------------------------------------------

    private void parseAndShow(byte[] raw, String source) {
        PersistRoute.Result r;
        try {
            r = PersistRoute.parse(raw);
        } catch (Throwable e) {
            showFailure("解析异常：" + e.getClass().getSimpleName(), null);
            return;
        }
        currentSource = source;
        lastReport = null;
        if (r == null || r.route == null || !r.isValid()) {
            current = null;
            currentRaw = null;
            hashRejected = false;
            showFailure("校验失败（" + source + "）", r);
            dryRunView.setTextColor(Ui.C_DIM);
            dryRunView.setText("尚未演练。");
            updateHashStatus();
            updateButtons();
            return;
        }
        if (expectedMismatch(r.rawSha256)) {
            current = null;
            currentRaw = null;
            hashRejected = true;
            lastReport = null;
            StringBuilder sb = new StringBuilder();
            sb.append("已拒绝导入（").append(source).append("）：预期 SHA-256 与文件不一致。\n");
            sb.append("文件 SHA-256：").append(r.rawSha256).append('\n');
            if (r.canonicalSha256 != null) {
                sb.append("Canonical SHA-256：").append(r.canonicalSha256).append('\n');
            }
            sb.append("签名状态：").append(sigLabel(r.signatureStatus)).append('\n');
            sb.append("请核对预期哈希；未通过哈希校验的路线不会进入预览、演练或导出。");
            previewView.setTextColor(Ui.C_DANGER);
            previewView.setText(sb.toString());
            exportView.setText("");
            dryRunView.setTextColor(Ui.C_DIM);
            dryRunView.setText("尚未演练。");
            updateHashStatus();
            updateButtons();
            return;
        }
        current = r;
        currentRaw = raw;
        hashRejected = false;
        lastReport = null;
        exportView.setText("");
        if (reportView != null) {
            reportView.setTextColor(Ui.C_DIM);
            reportView.setText("尚未生成推演报告：先运行 Dry-Run 演练。");
        }
        dryRunView.setTextColor(Ui.C_DIM);
        dryRunView.setText("尚未演练。");
        previewView.setTextColor(r.route.evidenceLevel == PersistRoute.EvidenceLevel.BLOCKED
                ? Ui.C_WARN : Ui.C_TEXT);
        previewView.setText(renderPreview(r, source));
        updateHashStatus();
        updateButtons();
    }

    private void showFailure(String title, PersistRoute.Result r) {
        StringBuilder sb = new StringBuilder();
        sb.append(title);
        if (r != null) {
            for (String e : r.errors) sb.append("\n· ").append(e);
            if (r.rawSha256.length() > 0) sb.append("\n文件 SHA-256：").append(r.rawSha256);
            if (r.canonicalSha256 != null) {
                sb.append("\nCanonical SHA-256：").append(r.canonicalSha256);
            }
            sb.append("\n签名状态：").append(sigLabel(r.signatureStatus));
        } else {
            sb.append("。");
        }
        previewView.setTextColor(Ui.C_DANGER);
        previewView.setText(sb.toString());
        exportView.setText("");
        dryRunView.setTextColor(Ui.C_DIM);
        dryRunView.setText("尚未演练。");
        updateHashStatus();
        updateButtons();
    }

    private String renderPreview(PersistRoute.Result r, String source) {
        PersistRoute.Route route = r.route;
        StringBuilder sb = new StringBuilder();
        sb.append("校验通过（").append(source).append("）\n");
        sb.append("标题：").append(route.titleZh).append(" / ").append(route.titleEn).append('\n');
        sb.append("ID：").append(route.id).append(" · 版本：").append(route.version).append('\n');
        sb.append("作用域：").append(route.scope).append(" · 载体：").append(route.carrier).append('\n');
        sb.append("证据等级：").append(route.evidenceLevel).append(" · 风险：").append(route.risk)
                .append('\n');
        sb.append("需要 Root：").append(route.requiresRoot ? "是" : "否")
                .append(" · 需要重启：").append(route.requiresReboot ? "是" : "否").append('\n');
        sb.append("签名状态：").append(sigLabel(r.signatureStatus)).append('\n');
        sb.append("文件 SHA-256：").append(r.rawSha256).append('\n');
        sb.append("Canonical SHA-256：")
                .append(r.canonicalSha256 == null ? "（不可用）" : r.canonicalSha256).append('\n');
        sb.append("摘要：").append(route.summary).append('\n');

        sb.append("来源（").append(route.sources.size()).append("）：");
        if (route.sources.isEmpty()) sb.append("无");
        for (PersistRoute.Source s : route.sources) {
            sb.append("\n· ").append(s.repo).append(" @ ").append(s.ref)
                    .append("（").append(s.license).append("）")
                    .append(s.sha256 == null || s.sha256.length() == 0
                            ? " · sha256 未提供" : " · sha256 " + s.sha256);
        }
        sb.append('\n');

        PersistRoute.Kernel k = route.kernel;
        sb.append("内核要求：release=").append(k.release).append(" · kmi=").append(k.kmi)
                .append(" · patch=").append(k.patch).append(" · soc=").append(k.soc)
                .append(" · bl=").append(k.bl).append(" · gki=").append(k.gki).append('\n');

        sb.append("前置条件（").append(route.preconditions.size()).append("）：");
        if (route.preconditions.isEmpty()) sb.append("无");
        for (PersistRoute.Precondition p : route.preconditions) {
            sb.append("\n· ").append(p.type).append("(").append(p.arg).append(") — ")
                    .append(p.detail);
        }
        sb.append('\n');

        sb.append("步骤（").append(route.steps.size()).append("）：");
        if (route.steps.isEmpty()) sb.append("无");
        for (PersistRoute.Step step : route.steps) {
            sb.append("\n· ").append(step.adapter).append("：").append(step.label);
            if (step.note != null && step.note.length() > 0) {
                sb.append("（").append(step.note).append("）");
            }
        }
        sb.append('\n');

        sb.append("快照（").append(route.snapshot.size()).append("）：");
        if (route.snapshot.isEmpty()) sb.append("无");
        for (String s : route.snapshot) sb.append("\n· ").append(s);
        sb.append('\n');

        sb.append("回滚（").append(route.rollback.size()).append("）：");
        if (route.rollback.isEmpty()) sb.append("无");
        for (PersistRoute.Step step : route.rollback) {
            sb.append("\n· ").append(step.adapter).append("：").append(step.label);
            if (step.note != null && step.note.length() > 0) {
                sb.append("（").append(step.note).append("）");
            }
        }
        sb.append('\n');

        sb.append("监控（").append(route.monitor.size()).append("）：");
        if (route.monitor.isEmpty()) sb.append("无");
        for (String s : route.monitor) sb.append("\n· ").append(s);

        for (String w : r.warnings) sb.append("\n注意：").append(w);
        return sb.toString();
    }

    private String sigLabel(String status) {
        if (PersistRoute.SIG_PASS.equals(status)) return "通过";
        if (PersistRoute.SIG_NONE.equals(status)) return "无签名（仅模板/契约）";
        if (PersistRoute.SIG_FAIL.equals(status)) return "失败（签名无效或 keyId 不受信任）";
        return "未校验";
    }

    private String expectedText() {
        if (expectedHash == null || expectedHash.getText() == null) return "";
        return expectedHash.getText().toString().trim();
    }

    private static boolean isHex64(String s) {
        if (s == null || s.length() != 64) return false;
        for (int i = 0; i < s.length(); i++) {
            if (Character.digit(s.charAt(i), 16) < 0) return false;
        }
        return true;
    }

    /** 与某个文件哈希比较；未填预期值不算不匹配。 */
    private boolean expectedMismatch(String sha256) {
        String exp = expectedText();
        if (exp.length() == 0) return false;
        return !(isHex64(exp) && exp.equalsIgnoreCase(sha256));
    }

    private boolean hashMismatch() {
        if (current == null || current.route == null) return false;
        return expectedMismatch(current.rawSha256);
    }

    private void updateHashStatus() {
        if (hashView == null) return;
        if (current == null) {
            if (hashRejected) {
                hashView.setTextColor(Ui.C_DANGER);
                hashView.setText("✗ 已拒绝导入：预期 SHA-256 与文件不一致。");
            } else {
                hashView.setTextColor(Ui.C_DIM);
                hashView.setText("尚未导入有效路线。");
            }
            return;
        }
        String exp = expectedText();
        if (exp.length() == 0) {
            hashView.setTextColor(Ui.C_DIM);
            hashView.setText("未填写预期 SHA-256：只显示文件哈希，不阻止导入（仍会校验结构和签名）。");
        } else if (!isHex64(exp)) {
            hashView.setTextColor(Ui.C_DANGER);
            hashView.setText("✗ 预期 SHA-256 必须是 64 位十六进制；已拒绝演练/导出。");
        } else if (!exp.equalsIgnoreCase(current.rawSha256)) {
            hashView.setTextColor(Ui.C_DANGER);
            hashView.setText("✗ 与文件 SHA-256 不符（文件为 " + current.rawSha256
                    + "）；已拒绝演练/导出。");
        } else {
            hashView.setTextColor(Ui.C_OK);
            hashView.setText("✓ 与预期 SHA-256 一致。");
        }
    }

    private void updateButtons() {
        boolean valid = !busy && current != null && current.route != null && !hashMismatch();
        if (dryRunButton != null) {
            Ui.setEnabled(dryRunButton, valid);
            dryRunButton.setText(busy ? "处理中…" : "Dry-Run 演练");
        }
        if (reportButton != null) {
            Ui.setEnabled(reportButton, valid && lastReport != null);
            reportButton.setText(busy ? "处理中…" : "导出推演报告（社区验证用）");
        }
        if (exportButton != null) {
            Ui.setEnabled(exportButton, valid && currentRaw != null);
        }
        if (fileButton != null) Ui.setEnabled(fileButton, !busy);
        for (Button b : templateButtons) Ui.setEnabled(b, !busy);
        // 占位按钮永远不可点击。
        if (applyButton != null) Ui.setEnabled(applyButton, false);
        if (rollbackButton != null) Ui.setEnabled(rollbackButton, false);
    }

    // ------------------------------------------------------------------
    // Dry-Run
    // ------------------------------------------------------------------

    private void runDryRun() {
        if (busy || current == null || current.route == null || hashMismatch()) return;
        final PersistRoute.Route route = current.route;
        final PersistRoute.Result pr = current;
        final Context app = getApplicationContext();
        busy = true;
        lastReport = null;
        updateButtons();
        if (reportView != null) {
            reportView.setTextColor(Ui.C_DIM);
            reportView.setText("正在生成步骤级推演报告…");
        }
        dryRunView.setTextColor(Ui.C_DIM);
        dryRunView.setText("正在后台采集只读事实并演练（不会执行任何命令）…");
        new Thread(new Runnable() {
            public void run() {
                PersistDryRun.Facts facts;
                String collectError = "";
                try {
                    facts = PersistFacts.collect(app, route);
                } catch (Throwable t) {
                    facts = new PersistDryRun.Facts();
                    collectError = t.getClass().getSimpleName();
                }
                final PersistDryRun.Result result = PersistDryRun.run(route, facts);
                final String factsText = factsText(facts, collectError);
                PersistReport.Report report = null;
                try {
                    report = PersistReport.build(pr, result, facts, System.currentTimeMillis());
                } catch (Throwable t) {
                    report = null;
                }
                final PersistReport.Report freport = report;
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        dryRunView.setText(factsText + "\n" + renderDryRun(result));
                        dryRunView.setTextColor(result.blocked ? Ui.C_DANGER
                                : (result.waiting ? Ui.C_WARN : Ui.C_OK));
                        lastReport = freport;
                        if (reportView != null) {
                            if (freport == null) {
                                reportView.setTextColor(Ui.C_DANGER);
                                reportView.setText("推演报告生成失败；请重新演练。");
                            } else {
                                reportView.setTextColor(Ui.C_DIM);
                                reportView.setText("推演报告已生成：条件 " + freport.preconditions.size()
                                        + " 项 · 步骤 " + freport.steps.size() + " 项 · 快照 "
                                        + freport.snapshot.size() + " 项 · 恢复点 "
                                        + freport.rollback.size() + " 项 · 风险 "
                                        + freport.riskLevel + "。可导出供社区验证。");
                            }
                        }
                        recordDiagnostic(app, route, result,
                                current == null ? "" : current.rawSha256);
                        updateButtons();
                    }
                });
            }
        }, "persist-dryrun").start();
    }

    private static final String DIAG_PREFS = "persist_diag";
    private static final String DIAG_LAST = "last_dry_run";

    /** 只保存路线元数据与 Dry-Run 结论，不保存 boot_id 等设备标识；写入前再脱敏一次。 */
    private static void recordDiagnostic(Context app, PersistRoute.Route route,
                                         PersistDryRun.Result r, String rawSha256) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("v0.31 持久化编排器（仅契约/模拟，无执行器）\n");
            sb.append("时间：").append(new java.text.SimpleDateFormat(
                    "yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                    .format(new java.util.Date())).append("\n");
            sb.append("路线：").append(route.id).append(" v").append(route.version)
                    .append("；scope=").append(route.scope)
                    .append("；carrier=").append(route.carrier)
                    .append("；evidence=").append(route.evidenceLevel)
                    .append("；risk=").append(route.risk).append("\n");
            sb.append("文件 SHA-256：").append(rawSha256 == null ? "" : rawSha256).append("\n");
            sb.append("结论：").append(r.summary).append("\n");
            int n = 0;
            for (PersistDryRun.Item it : r.items) {
                if (n++ >= 24) { sb.append("… 其余项省略\n"); break; }
                sb.append("· [").append(it.status).append("] ")
                        .append(it.group).append(" ").append(it.label)
                        .append("：").append(it.reason).append("\n");
            }
            String text = PrivacyRedact.redact(sb.toString());
            SharedPreferences sp = app.getSharedPreferences(DIAG_PREFS, Context.MODE_PRIVATE);
            sp.edit().putString(DIAG_LAST, text).apply();
        } catch (Throwable ignored) {}
    }

    /** 供诊断包读取；只返回最近一次 Dry-Run 的脱敏摘要，不触发任何探测/执行。 */
    static String diagnosticText(Context context) {
        try {
            if (context == null) return "尚无持久化路线 Dry-Run 记录。\n";
            SharedPreferences sp = context.getSharedPreferences(DIAG_PREFS, Context.MODE_PRIVATE);
            String text = sp.getString(DIAG_LAST, "");
            return text == null || text.length() == 0 ? "尚无持久化路线 Dry-Run 记录。\n" : text;
        } catch (Throwable e) {
            return "持久化路线诊断读取失败：" + e.getClass().getSimpleName() + "\n";
        }
    }

    private String factsText(PersistDryRun.Facts f, String collectError) {
        StringBuilder sb = new StringBuilder();
        sb.append("采集事实（只读）：\n");
        if (collectError != null && collectError.length() > 0) {
            sb.append("· 采集异常：").append(collectError).append("（其余事实按未知处理）\n");
        }
        sb.append("· boot_id：").append(knownOr(f.bootId, "未采集到")).append('\n');
        sb.append("· 内核版本：").append(knownOr(f.kernelRelease, "未采集到")).append('\n');
        sb.append("· KMI：").append(knownOr(f.kmi, "未推导出")).append('\n');
        sb.append("· 补丁状态：").append(knownOr(f.patchState, "未知")).append('\n');
        sb.append("· SoC：").append(knownOr(f.soc, "未知")).append('\n');
        sb.append("· Bootloader：").append(knownOr(f.blState, "UNKNOWN")).append('\n');
        sb.append("· GKI：").append(knownOr(f.gki, "未知")).append('\n');
        sb.append("· Boot Guard：").append(knownOr(f.bootGuardState, "未知")).append('\n');
        sb.append("· 通道（缓存，不重探）：");
        boolean first = true;
        for (String ch : CHANNEL_ORDER) {
            String st = f.channelStatus.get(ch);
            if (!first) sb.append(" · ");
            first = false;
            sb.append(ch).append('=').append(st == null ? "UNKNOWN" : st);
        }
        sb.append('\n');
        sb.append("· /data/adb/modules：");
        if (!f.modulesReadable) {
            sb.append("不可读（按未知处理，不当作未安装）\n");
        } else {
            sb.append("可读，共 ").append(f.modules.size()).append(" 个目录");
            int n = 0;
            for (String m : f.modules) {
                if (n == 0) sb.append("：");
                if (n >= 12) { sb.append(" …"); break; }
                if (n > 0) sb.append("、");
                sb.append(m);
                n++;
            }
            sb.append('\n');
        }
        sb.append("· FILE_EXISTS：");
        if (f.fileExists.isEmpty()) {
            sb.append("无已确认存在的目标文件\n");
        } else {
            boolean firstFile = true;
            int n = 0;
            for (String p : f.fileExists) {
                if (n++ >= 8) { sb.append(" …"); break; }
                sb.append(firstFile ? "" : "；").append(p);
                firstFile = false;
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static String knownOr(String s, String fallback) {
        if (s == null) return fallback;
        String t = s.trim();
        if (t.length() == 0 || "UNKNOWN".equalsIgnoreCase(t) || "未知".equals(t)) return fallback;
        return t;
    }

    private String renderDryRun(PersistDryRun.Result r) {
        StringBuilder sb = new StringBuilder();
        sb.append("结论：").append(r.summary).append('\n');
        for (String n : r.notes) sb.append("· ").append(n).append('\n');
        sb.append("逐项结果：\n");
        for (PersistDryRun.Item it : r.items) {
            sb.append(glyph(it.status)).append(' ')
                    .append(it.group).append(" · ").append(it.label).append("：")
                    .append(it.reason);
            if (it.hint != null && it.hint.length() > 0 && !"无。".equals(it.hint)) {
                sb.append(" → 下一步：").append(it.hint);
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static String glyph(PersistDryRun.Status s) {
        if (s == PersistDryRun.Status.PASS) return "✓";
        if (s == PersistDryRun.Status.FAIL) return "✗";
        if (s == PersistDryRun.Status.WAIT) return "…";
        return "▷";
    }

    // ------------------------------------------------------------------
    // 导出
    // ------------------------------------------------------------------

    private void exportTemplate() {
        if (busy || current == null || current.route == null || currentRaw == null
                || hashMismatch()) return;
        final PersistRoute.Route route = current.route;
        final byte[] raw = currentRaw;
        File base = getExternalFilesDir(null);
        if (base == null) base = getFilesDir();
        final File dir = new File(base, "persist-templates");
        final File out = new File(dir, route.id + ".json");
        busy = true;
        updateButtons();
        exportView.setTextColor(Ui.C_DIM);
        exportView.setText("正在导出模板 JSON（不会安装或启用）…");
        new Thread(new Runnable() {
            public void run() {
                boolean ok = false;
                String error = "";
                FileOutputStream fos = null;
                try {
                    if (!dir.isDirectory() && !dir.mkdirs()) {
                        throw new IOException("无法创建目录 " + dir.getAbsolutePath());
                    }
                    fos = new FileOutputStream(out);
                    fos.write(raw);
                    fos.flush();
                    ok = true;
                } catch (Throwable t) {
                    error = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                } finally {
                    if (fos != null) try { fos.close(); } catch (Throwable ignored) {}
                }
                final boolean fok = ok;
                final String ferror = error;
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        updateButtons();
                        if (fok) {
                            final String path = out.getAbsolutePath();
                            String msg = "只写出 JSON 模板；不会安装、启用或执行，也不会改动系统。\n\n文件：\n"
                                    + path
                                    + "\n\n如需复签，参见 docs/PERSIST_ROUTES.md；"
                                    + "签名公钥固定在 APK 内，不读取路线自带公钥。";
                            exportView.setTextColor(Ui.C_OK);
                            exportView.setText("已导出模板（不安装）：\n" + path);
                            new GlassSheet.Builder(PersistActivity.this)
                                    .setTitle("已导出模板 JSON")
                                    .setMessage(msg)
                                    .setPositiveButton("复制路径", new DialogInterface.OnClickListener() {
                                        public void onClick(DialogInterface d, int w) {
                                            try {
                                                ClipboardManager cm = (ClipboardManager)
                                                        getSystemService(CLIPBOARD_SERVICE);
                                                if (cm != null) {
                                                    cm.setPrimaryClip(ClipData.newPlainText(
                                                            "persist-template", path));
                                                    Ui.toast(PersistActivity.this, "路径已复制");
                                                }
                                            } catch (Throwable ignored) {
                                                Ui.toast(PersistActivity.this, "复制失败");
                                            }
                                        }
                                    })
                                    .setNegativeButton("关闭", null)
                                    .show();
                        } else {
                            exportView.setTextColor(Ui.C_DANGER);
                            exportView.setText("导出失败：" + ferror
                                    + "\n没有生成文件；不会安装、启用或改动系统。");
                        }
                    }
                });
            }
        }, "persist-export").start();
    }

    // ------------------------------------------------------------------
    // 步骤级推演报告导出（手动、本地、不联网）
    // ------------------------------------------------------------------

    private void exportReport() {
        if (busy || current == null || current.route == null || hashMismatch()) return;
        final PersistReport.Report report = lastReport;
        if (report == null) return;
        final String mdText;
        final String jsonText;
        try {
            mdText = PersistReport.toMarkdown(report);
            jsonText = PersistReport.toJson(report);
        } catch (Throwable t) {
            reportView.setTextColor(Ui.C_DANGER);
            reportView.setText("生成报告文本失败：" + t.getClass().getSimpleName());
            return;
        }
        final String timestamp = PersistReport.timestampForFile(System.currentTimeMillis());
        final String mdName = PersistReport.fileName(report.route.id, timestamp, "md");
        final String jsonName = PersistReport.fileName(report.route.id, timestamp, "json");
        if (mdName == null || jsonName == null) {
            reportView.setTextColor(Ui.C_DANGER);
            reportView.setText("拒绝导出：路线 id 或时间戳未通过文件名白名单校验。");
            return;
        }
        File base = getExternalFilesDir("persist-reports");
        if (base == null) base = new File(getFilesDir(), "persist-reports");
        final File dir = base;
        final File mdFile = new File(dir, mdName);
        final File jsonFile = new File(dir, jsonName);
        busy = true;
        updateButtons();
        reportView.setTextColor(Ui.C_DIM);
        reportView.setText("正在写出推演报告（本地文件，不发送、不联网）…");
        new Thread(new Runnable() {
            public void run() {
                boolean ok = false;
                String error = "";
                FileOutputStream fos = null;
                try {
                    if (!dir.isDirectory() && !dir.mkdirs()) {
                        throw new IOException("无法创建目录 " + dir.getAbsolutePath());
                    }
                    fos = new FileOutputStream(mdFile);
                    fos.write(mdText.getBytes(StandardCharsets.UTF_8));
                    fos.flush();
                    fos.close();
                    fos = new FileOutputStream(jsonFile);
                    fos.write(jsonText.getBytes(StandardCharsets.UTF_8));
                    fos.flush();
                    fos.close();
                    fos = null;
                    ok = true;
                } catch (Throwable t) {
                    error = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                } finally {
                    if (fos != null) try { fos.close(); } catch (Throwable ignored) {}
                }
                final boolean fok = ok;
                final String ferror = error;
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        updateButtons();
                        if (fok) {
                            final String mdPath = mdFile.getAbsolutePath();
                            final String jsonPath = jsonFile.getAbsolutePath();
                            final String both = mdPath + "\n" + jsonPath;
                            String msg = "步骤级推演报告已写出（仅推演，不执行，未真机验证）。\n\n"
                                    + "Markdown：\n" + mdPath + "\n\nJSON：\n" + jsonPath
                                    + "\n\n报告已脱敏：不含 boot_id 原值、通道探测 detail、"
                                    + "已安装模块列表或其它设备标识。\n"
                                    + "只写到应用外部文件目录，不会自动发送、不联网、不执行路线。";
                            reportView.setTextColor(Ui.C_OK);
                            reportView.setText("已导出推演报告（社区验证用）：\n" + mdPath
                                    + "\n" + jsonPath);
                            new GlassSheet.Builder(PersistActivity.this)
                                    .setTitle("已导出推演报告")
                                    .setMessage(msg)
                                    .setPositiveButton("复制路径", new DialogInterface.OnClickListener() {
                                        public void onClick(DialogInterface d, int w) {
                                            try {
                                                ClipboardManager cm = (ClipboardManager)
                                                        getSystemService(CLIPBOARD_SERVICE);
                                                if (cm != null) {
                                                    cm.setPrimaryClip(ClipData.newPlainText(
                                                            "persist-report", both));
                                                    Ui.toast(PersistActivity.this, "路径已复制");
                                                }
                                            } catch (Throwable ignored) {
                                                Ui.toast(PersistActivity.this, "复制失败");
                                            }
                                        }
                                    })
                                    .setNegativeButton("关闭", null)
                                    .show();
                        } else {
                            reportView.setTextColor(Ui.C_DANGER);
                            reportView.setText("导出推演报告失败：" + ferror);
                        }
                    }
                });
            }
        }, "persist-report-export").start();
    }
}
