package com.dsh.perf.root;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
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
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 声明式能力包页：本地 JSON 校验、预览、环境检查、滑动二次确认启用、逐项回滚。
 * 不执行任意脚本、不联网；五种白名单动作由 CapabilityExecutor 真实执行。
 */
public class CapabilityActivity extends Activity {
    private static final int REQ_PICK = 41;
    private static final String TEMPLATE_DIR = "capability/templates/";
    private static final String[] TEMPLATE_FILES = {
            "debug-marker.json", "cpu-governor.json", "hosts-audit.json",
            "fail-rollback-demo.json", "perm-missing-demo.json",
            "yaml-debug-demo.yaml"
    };
    private static final String[] TEMPLATE_LABELS = {
            "模板：调试标记（属性）", "模板：CPU0 调速器（调度）", "模板：hosts（挂载示例）",
            "演示：失败回滚（仅测试）", "演示：权限条目缺失（仅测试）",
            "演示：YAML（仅测试）"
    };

    private TextView activeView;
    private TextView previewView;
    private TextView availabilityView;
    private TextView resultView;
    private TextView aiView;
    private TextView hashView;
    private TextView conflictView;
    private long conflictSeq = 0L;
    private EditText expectedHash;
    private Button enableButton;
    private Button rollbackButton;
    private Button exportButton;
    private Button aiAuditButton;
    private Button fileButton;
    private final List<Button> templateButtons = new ArrayList<Button>();
    private CapabilityPack pack;
    private String packJson;
    private AppliedPack active;
    private boolean busy = false;
    private boolean aiBusy = false;
    private volatile String environmentProblem;
    private volatile boolean environmentChecking = false;
    private long environmentSeq = 0L;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        if (!AppIntegrity.isOfficial(this)) {
            Ui.toast(this, "非官方签名，已禁用能力包");
            finish();
            return;
        }
        RootBridge.init(getApplicationContext());
        ShizukuBridge.init(getApplicationContext());
        active = CapabilityStore.load(this);
        setContentView(Ui.backgroundWrap(this, Ui.scroll(this, buildPage())));
        activeView.setText(activeDescription());
        updateButtons();
    }

    @Override protected void onResume() {
        super.onResume();
        if (enableButton != null && !busy) {
            if (pack != null && pack.isExecutable()) startEnvironmentCheck(pack);
            else updateButtons();
        }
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
        page.addView(Ui.title(this, "声明式能力包"));
        page.addView(Ui.dim(this,
                "纯本地 JSON 清单：只允许白名单动作，先校验、检查执行环境，再滑动二次确认。"
                        + "不执行任意脚本、不联网、不下载。本版真实执行 prop.set（debug.* 与只读属性白名单）、"
                        + "scheduler.set、hosts.add、mount.bind 与 authorize.package。"), Ui.mp(this, 2));

        LinearLayout activeCard = Ui.card(this);
        activeCard.addView(Ui.h2(this, "当前状态"));
        activeView = Ui.tv(this, "读取中…", 12.5f, Ui.C_DIM);
        activeView.setTextIsSelectable(true);
        activeCard.addView(activeView, Ui.mp(this, 4));
        rollbackButton = Ui.smallCapsule(this, "回滚并禁用当前能力包");
        rollbackButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmRollback(); }
        });
        activeCard.addView(rollbackButton, Ui.mp(this, 8));
        page.addView(activeCard, Ui.mp(this, 12));

        LinearLayout selectCard = Ui.card(this);
        selectCard.addView(Ui.h2(this, "选择能力包"));
        selectCard.addView(Ui.dim(this,
                "选择本地 .json / .yaml 文件（最大 64KB），或载入内置模板。脚本不在支持范围；YAML 只接受与 JSON 相同的严格 schema。"), Ui.mp(this, 2));
        fileButton = Ui.button(this, "选择本地 JSON / YAML 文件", false);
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
            public void afterTextChanged(Editable s) { updateHashStatus(); }
        });
        selectCard.addView(expectedHash, Ui.mp(this, 8));
        hashView = Ui.tv(this, "未填写预期 SHA-256：只显示文件哈希，不阻止启用。", 12, Ui.C_DIM);
        selectCard.addView(hashView, Ui.mp(this, 3));
        page.addView(selectCard, Ui.mp(this, 12));

        LinearLayout previewCard = Ui.card(this);
        previewCard.addView(Ui.h2(this, "校验与预览"));
        previewView = Ui.tv(this, "还没有选择能力包。校验通过后才能启用；校验器不会执行任何动作。",
                12.5f, Ui.C_DIM);
        previewView.setTextIsSelectable(true);
        previewCard.addView(previewView, Ui.mp(this, 4));
        availabilityView = Ui.tv(this,
                "选择能力包后会只读检查执行环境（Root、resetprop、pm、mount 等）；"
                        + "缺少必要条件时启用按钮会置灰并说明原因。", 11.5f, Ui.C_DIM);
        availabilityView.setTextIsSelectable(true);
        previewCard.addView(availabilityView, Ui.mp(this, 4));
        enableButton = Ui.button(this, "请选择能力包", true);
        enableButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmApply(); }
        });
        previewCard.addView(enableButton, Ui.mp(this, 10));
        exportButton = Ui.button(this, "导出为模块 ZIP（仅白名单动作）", false);
        exportButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { exportPack(); }
        });
        previewCard.addView(exportButton, Ui.mp(this, 8));
        previewCard.addView(Ui.tv(this,
                "导出只转换可控的 prop.set / scheduler.set，生成不含脚本执行器的外部模块骨架；"
                        + "含 hosts.add / mount.bind / authorize.package 等动作的包会被整体拒绝导出，"
                        + "不会为它们生成任意脚本。"
                        + "导出后的外部模块不再受本应用白名单执行器约束，安装/启用需由外部管理器另行确认。",
                11.5f, Ui.C_DIM), Ui.mp(this, 4));
        page.addView(previewCard, Ui.mp(this, 12));

        LinearLayout conflictCard = Ui.card(this);
        conflictCard.addView(Ui.h2(this, "与已安装模块的冲突检查"));
        conflictView = Ui.tv(this,
                "校验通过后会在后台只读读取已安装模块，比较属性键、/system/etc/hosts 与已采集到的调度节点写入；"
                        + "不执行模块脚本、不修改模块。无法读取模块快照时会明确提示未完成。",
                12f, Ui.C_DIM);
        conflictView.setTextIsSelectable(true);
        conflictCard.addView(conflictView, Ui.mp(this, 4));
        page.addView(conflictCard, Ui.mp(this, 12));

        LinearLayout resultCard = Ui.card(this);
        resultCard.addView(Ui.h2(this, "执行结果"));
        resultView = Ui.tv(this, "尚无执行。", 12.5f, Ui.C_DIM);
        resultView.setTextIsSelectable(true);
        resultCard.addView(resultView, Ui.mp(this, 4));
        page.addView(resultCard, Ui.mp(this, 12));

        LinearLayout aiCard = Ui.card(this);
        aiCard.addView(Ui.h2(this, "AI 能力包审计建议（可选，默认关闭）"));
        aiCard.addView(Ui.dim(this,
                "只发送当前能力包的结构化摘要（id/名称/版本/动作清单/哈希），不发送设备数据。"
                        + "AI 建议不替代本地校验、二次确认和白名单执行器，也不会自动启用/导出。"
                        + "默认关闭，每次发送前需预览确认。"), Ui.mp(this, 2));
        aiAuditButton = Ui.button(this, "AI 审计当前能力包（先预览）", false);
        aiAuditButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { startAiAuditPreview(); }
        });
        aiCard.addView(aiAuditButton, Ui.mp(this, 8));
        aiView = Ui.tv(this, "", 12.5f, Ui.C_TEXT);
        aiView.setTextIsSelectable(true);
        aiView.setVisibility(View.GONE);
        aiCard.addView(aiView, Ui.mp(this, 6));
        page.addView(aiCard, Ui.mp(this, 12));

        page.addView(Ui.dim(this,
                "边界与系统影响：prop.set 允许 debug.*（setprop）与 9 个只读属性白名单（resetprop -n，重启恢复）；"
                        + "scheduler.set 仅允许 CPU0..31 的调速器/频率节点与 GPU 指定节点（重启重置）。"
                        + "hosts.add 会把原 /system/etc/hosts 与注入项合并生成 /data/adb/capability/<id>/hosts（root 0644），"
                        + "再用 mount --bind 覆盖 /system/etc/hosts；mount.bind 把包目录内已存在文件绑定到 /system/etc/hosts；"
                        + "两者重启后挂载自动消失，应用前要求目标未被其他来源挂载。"
                        + "authorize.package 通过 pm grant 授予权限，授予结果跨重启保留，回滚只在应用前未授予时撤销。"
                        + "全部动作需要 Root；应用前快照，写入后回读校验，任何失败自动回滚已写入项；不会开机自动应用。"
                        + "来源不明的包不要启用；本地校验与哈希不是信任根。"), Ui.mp(this, 14));
        return page;
    }

    private void pickFile() {
        if (busy) return;
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_PICK);
        } catch (Throwable e) {
            resultView.setText("无法打开系统文件选择器：" + e.getClass().getSimpleName());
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
        new Thread(new Runnable() {
            public void run() {
                String json = null;
                String error = "";
                InputStream in = null;
                try {
                    in = getAssets().open(TEMPLATE_DIR + file);
                    json = readLimited(in);
                } catch (Throwable e) {
                    error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                } finally {
                    if (in != null) try { in.close(); } catch (Throwable ignored) {}
                }
                final String fjson = json;
                final String ferror = error;
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        if (fjson == null) {
                            showParseFailure("内置模板读取失败：" + ferror);
                        } else {
                            parseAndShow(fjson, "内置模板 " + file);
                        }
                        updateButtons();
                    }
                });
            }
        }).start();
    }

    private void loadJsonFromUri(final Uri uri) {
        busy = true;
        updateButtons();
        previewView.setTextColor(Ui.C_DIM);
        previewView.setText("正在读取本地文件…");
        new Thread(new Runnable() {
            public void run() {
                String json = null;
                String error = "";
                InputStream in = null;
                try {
                    in = getContentResolver().openInputStream(uri);
                    if (in == null) throw new java.io.IOException("无法打开文件");
                    json = readLimited(in);
                } catch (TooLargeException e) {
                    error = "文件超过 " + CapabilityPack.MAX_FILE_BYTES + " 字节上限";
                } catch (Throwable e) {
                    error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                } finally {
                    if (in != null) try { in.close(); } catch (Throwable ignored) {}
                }
                final String fjson = json;
                final String ferror = error;
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        if (fjson == null) {
                            showParseFailure("文件读取失败：" + ferror);
                        } else {
                            parseAndShow(fjson, "本地文件 " + uri.getLastPathSegment());
                        }
                        updateButtons();
                    }
                });
            }
        }).start();
    }

    private void parseAndShow(String json, String source) {
        CapabilityPack.Result result;
        try {
            result = CapabilityPack.parse(json, Build.VERSION.SDK_INT);
        } catch (Throwable e) {
            showParseFailure("解析异常：" + e.getClass().getSimpleName());
            return;
        }
        if (result == null || !result.isValid() || result.pack == null) {
            pack = null;
            packJson = null;
            StringBuilder sb = new StringBuilder();
            sb.append("校验失败（").append(source).append("）：");
            if (result != null) {
                for (String e : result.errors) sb.append("\n· ").append(e);
            }
            previewView.setTextColor(Ui.C_DANGER);
            previewView.setText(sb.toString());
            resetEnvironmentState();
            updateButtons();
            return;
        }
        pack = result.pack;
        packJson = json;
        StringBuilder sb = new StringBuilder();
        sb.append("校验通过（").append(source).append("）\n");
        sb.append("名称：").append(pack.name).append('\n');
        sb.append("ID：").append(pack.id).append("\n");
        sb.append("版本：").append(pack.version).append('\n');
        sb.append("SDK：").append(pack.minSdk).append("..")
                .append(pack.maxSdk >= 1000 ? "不限" : String.valueOf(pack.maxSdk)).append('\n');
        sb.append("文件 SHA-256：").append(pack.sha256).append('\n');
        sb.append("动作：").append(pack.actions.size())
                .append(" 项，均为白名单可执行动作\n");
        for (CapabilityPack.Action a : pack.actions) {
            sb.append(a.executable() ? "✓ " : "○ ").append(a.display()).append('\n');
        }
        for (String w : result.warnings) sb.append("\n注意：").append(w);
        previewView.setTextColor(pack.isExecutable() ? Ui.C_TEXT : Ui.C_WARN);
        previewView.setText(sb.toString());
        updateHashStatus();
        startEnvironmentCheck(pack);
        updateButtons();
        startConflictCheck(pack);
    }

    private void resetEnvironmentState() {
        environmentSeq++;
        environmentChecking = false;
        environmentProblem = null;
        if (availabilityView != null) {
            availabilityView.setTextColor(Ui.C_DIM);
            availabilityView.setText("选择能力包后会只读检查执行环境（Root、resetprop、pm、mount 等）；"
                    + "缺少必要条件时启用按钮会置灰并说明原因。");
        }
    }

    /** 只读检查 Root / resetprop / pm / mount 等执行条件；不可用时把启用按钮置灰。 */
    private void startEnvironmentCheck(final CapabilityPack verified) {
        if (availabilityView == null || verified == null) return;
        final long seq = ++environmentSeq;
        environmentChecking = true;
        environmentProblem = null;
        availabilityView.setTextColor(Ui.C_DIM);
        availabilityView.setText("正在只读检查执行环境（Root、resetprop、pm、mount 等），不会修改系统…");
        updateButtons();
        new Thread(new Runnable() {
            public void run() {
                String problem;
                try {
                    problem = CapabilityExecutor.availabilityProblem(verified);
                } catch (Throwable e) {
                    problem = "环境检查异常：" + e.getClass().getSimpleName();
                }
                final String fp = problem;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (isFinishing() || isDestroyed() || seq != environmentSeq) return;
                        environmentChecking = false;
                        environmentProblem = fp;
                        if (availabilityView != null) {
                            availabilityView.setTextColor(fp == null ? Ui.C_OK : Ui.C_WARN);
                            availabilityView.setText(fp == null
                                    ? "✓ 执行环境可用：Root 通道与所需工具均已就绪。"
                                    : "无法启用：" + fp);
                        }
                        updateButtons();
                    }
                });
            }
        }, "capability-env-check").start();
    }

    private void startConflictCheck(final CapabilityPack verified) {
        final long seq = ++conflictSeq;
        if (conflictView == null || verified == null) return;
        conflictView.setTextColor(Ui.C_DIM);
        conflictView.setText("正在只读检查已安装模块冲突（不执行任何模块脚本）…");
        new Thread(new Runnable() {
            public void run() {
                String text;
                boolean warn = false;
                try {
                    ModuleProbe.Dump dump = ModuleProbe.load(Collections.<String>emptySet());
                    if (dump == null || dump.modules == null || dump.modules.isEmpty()) {
                        warn = true;
                        String why = dump == null ? "没有返回结果"
                                : (dump.error == null ? "" : dump.error);
                        text = "未读取到已安装模块快照，未完成冲突检查"
                                + (why.length() > 0 ? "：" + why : "")
                                + "。没有 Root 通道时无法检查，不会假报“无冲突”。";
                    } else {
                        List<ModuleSafety.Finding> found =
                                CapabilityConflictCheck.check(verified, dump.modules);
                        StringBuilder sb = new StringBuilder();
                        if (found.isEmpty()) {
                            sb.append("已检查 ").append(dump.modules.size())
                                    .append(" 个已安装模块：未发现本次动作目标与它们的直接冲突。");
                        } else {
                            sb.append("发现 ").append(found.size()).append(" 项可能的冲突：");
                            for (ModuleSafety.Finding f : found) {
                                sb.append("\n· [").append(f.severity).append("] ").append(f.message);
                            }
                        }
                        sb.append("\n仅比较可确定的模块元数据/已采集文本，不代表完整依赖或运行期行为；"
                                + "启用前仍请人工确认。");
                        text = sb.toString();
                    }
                } catch (Throwable e) {
                    warn = true;
                    text = "冲突检查异常：" + e.getClass().getSimpleName() + "；未完成检查。";
                }
                final String ftext = text;
                final boolean fwarn = warn;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (isFinishing() || isDestroyed() || seq != conflictSeq) return;
                        conflictView.setTextColor(fwarn ? Ui.C_WARN : Ui.C_TEXT);
                        conflictView.setText(ftext);
                    }
                });
            }
        }, "capability-conflict-check").start();
    }

    private void showParseFailure(String message) {
        pack = null;
        packJson = null;
        conflictSeq++;
        if (conflictView != null) {
            conflictView.setTextColor(Ui.C_DIM);
            conflictView.setText("未选择有效能力包，未做模块冲突检查。");
        }
        previewView.setTextColor(Ui.C_DANGER);
        previewView.setText(message);
        resetEnvironmentState();
        updateHashStatus();
        updateButtons();
    }

    private boolean hashMismatch() {
        if (pack == null || expectedHash == null) return false;
        String expected = expectedHash.getText() == null ? "" : expectedHash.getText().toString().trim();
        if (expected.length() == 0) return false;
        if (expected.length() != 64) return true;
        return !expected.equalsIgnoreCase(pack.sha256);
    }

    private void updateHashStatus() {
        if (hashView == null) return;
        if (pack == null) {
            hashView.setTextColor(Ui.C_DIM);
            hashView.setText("尚未选择能力包。");
            return;
        }
        String expected = expectedHash == null || expectedHash.getText() == null
                ? "" : expectedHash.getText().toString().trim();
        if (expected.length() == 0) {
            hashView.setTextColor(Ui.C_DIM);
            hashView.setText("未填写预期 SHA-256：只显示文件哈希，不阻止启用。模板建议留空。");
        } else if (hashMismatch()) {
            hashView.setTextColor(Ui.C_DANGER);
            hashView.setText("✗ 与文件 SHA-256 不符（应为 " + pack.sha256 + "）；已禁用启用。");
        } else {
            hashView.setTextColor(Ui.C_OK);
            hashView.setText("✓ 与预期 SHA-256 一致。");
        }
        updateButtons();
    }

    private void updateButtons() {
        boolean envReady = !environmentChecking && environmentProblem == null;
        boolean canEnable = !busy && pack != null && pack.isExecutable()
                && active == null && !hashMismatch() && envReady;
        String label;
        if (hashMismatch()) {
            label = "SHA-256 不符";
        } else if (active != null && pack != null && pack.isExecutable()) {
            label = "先回滚当前能力包";
        } else if (pack == null) {
            label = "请选择能力包";
        } else if (!pack.isExecutable()) {
            label = "包含未知动作";
        } else if (environmentChecking) {
            label = "正在检查执行环境…";
        } else if (environmentProblem != null) {
            label = "环境不可用（见上方原因）";
        } else {
            label = "启用（滑动确认）";
        }
        enableButton.setText(label);
        Ui.setEnabled(enableButton, canEnable);
        Ui.setEnabled(exportButton, !busy && pack != null && pack.isExecutable()
                && packJson != null);
        if (exportButton != null) {
            exportButton.setText(pack != null && !pack.isExecutable()
                    ? "含不支持动作，不能导出" : "导出为模块 ZIP（仅白名单动作）");
        }
        Ui.setEnabled(aiAuditButton, !busy && !aiBusy && pack != null && packJson != null);
        Ui.setEnabled(rollbackButton, !busy && active != null);
        Ui.setEnabled(fileButton, !busy);
        for (Button b : templateButtons) Ui.setEnabled(b, !busy);
    }

    private String activeDescription() {
        if (active == null) return "当前没有已启用的能力包。";
        String bootNow = CapabilityExecutor.bootId();
        boolean bootChanged = active.bootId.length() > 0 && bootNow.length() > 0
                && !active.bootId.equals(bootNow);
        StringBuilder sb = new StringBuilder();
        sb.append("已启用：").append(active.packName).append("（v").append(active.packVersion).append("）\n");
        sb.append("ID：").append(active.packId).append('\n');
        sb.append("应用时间：").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(new Date(active.appliedAt))).append('\n');
        sb.append("回滚记录：").append(active.changes.size()).append(" 项\n");
        if (active.snapshot != null) {
            sb.append("执行前快照：").append(active.snapshot.dir).append('\n');
        }
        boolean hasAuth = false;
        boolean hasHosts = false;
        boolean hasRo = false;
        for (AppliedPack.Change c : active.changes) {
            if ("authorize.package".equals(c.type)) hasAuth = true;
            if ("hosts.add".equals(c.type) || "mount.bind".equals(c.type)) hasHosts = true;
            if ("prop.set".equals(c.type) && SessionSpoofPolicy.isAllowedProp(c.target)) hasRo = true;
        }
        if (bootChanged) {
            sb.append("状态：设备已重启。属性/调度已重置，hosts/bind 挂载已自动消失；");
            sb.append(hasAuth
                    ? "但应用权限授予跨重启保留，回滚仍会撤销本包授予且原先未授予的项。"
                    : "没有需要跨重启处理的授权项，回滚会直接清理记录。");
        } else {
            sb.append("状态：本次开机有效；重启后属性/调度/hosts 挂载会失效，")
              .append(hasAuth ? "但应用权限授予跨重启保留。" : "授权项不受影响。");
            if (hasRo) sb.append("只读属性用 resetprop 修改，重启后恢复。");
            if (hasHosts) sb.append("hosts/bind 挂载应用前要求目标未被其他来源挂载。");
        }
        return sb.toString();
    }

    private void confirmApply() {
        if (busy || pack == null || active != null || !pack.isExecutable() || hashMismatch()) return;
        if (environmentChecking || environmentProblem != null) return;
        final CapabilityPack fp = pack;
        StringBuilder actions = new StringBuilder();
        int n = 0;
        for (CapabilityPack.Action a : fp.actions) {
            if (n++ >= 10) { actions.append("…共 ").append(fp.actions.size()).append(" 项"); break; }
            actions.append("\n· ").append(a.display());
        }
        SlideConfirmDialog.show(this, "确认启用能力包？",
                "名称：" + fp.name + "\nID：" + fp.id + " v" + fp.version
                        + "\n\n将执行 " + fp.actions.size() + " 项动作（" + typeCounts((CapabilityPack) fp)
                        + "）：" + actions
                        + "\n\n系统级影响：\n" + systemEffects(fp)
                        + "\n\n应用前会强制快照每一项旧值/基线，写入后逐项回读；任何一项失败会立即自动回滚已写入项。"
                        + "不会开机自动应用。"
                        + "\n\n需要可用的 Root 通道；回滚同样需要 Root。",
                "向右滑动确认并启用",
                new Runnable() { public void run() { applyPack(fp); } });
    }

    private static String typeCounts(CapabilityPack pack) {
        int debug = 0, ro = 0, sched = 0, hosts = 0, mount = 0, auth = 0;
        for (CapabilityPack.Action a : pack.actions) {
            if ("prop.set".equals(a.type) && SessionSpoofPolicy.isAllowedProp(a.target)) ro++;
            else if ("prop.set".equals(a.type)) debug++;
            else if ("scheduler.set".equals(a.type)) sched++;
            else if ("hosts.add".equals(a.type)) hosts++;
            else if ("mount.bind".equals(a.type)) mount++;
            else if ("authorize.package".equals(a.type)) auth++;
        }
        StringBuilder b = new StringBuilder();
        appendCount(b, "debug 属性", debug);
        appendCount(b, "ro 只读属性", ro);
        appendCount(b, "调度节点", sched);
        appendCount(b, "hosts 合并挂载", hosts);
        appendCount(b, "bind 挂载", mount);
        appendCount(b, "应用授权", auth);
        return b.length() == 0 ? "无" : b.toString();
    }

    private static void appendCount(StringBuilder b, String name, int count) {
        if (count <= 0) return;
        if (b.length() > 0) b.append("、");
        b.append(name).append(" ").append(count).append(" 项");
    }

    private static String systemEffects(CapabilityPack pack) {
        int hosts = 0, mount = 0, auth = 0, ro = 0, debug = 0, sched = 0;
        for (CapabilityPack.Action a : pack.actions) {
            if ("prop.set".equals(a.type) && SessionSpoofPolicy.isAllowedProp(a.target)) ro++;
            else if ("prop.set".equals(a.type)) debug++;
            else if ("scheduler.set".equals(a.type)) sched++;
            else if ("hosts.add".equals(a.type)) hosts++;
            else if ("mount.bind".equals(a.type)) mount++;
            else if ("authorize.package".equals(a.type)) auth++;
        }
        StringBuilder b = new StringBuilder();
        if (hosts > 0) b.append("· hosts 合并挂载：生成 /data/adb/capability/")
                .append(pack.id).append("/hosts（root 拥有、0644），合并原 /system/etc/hosts 与 ")
                .append(hosts).append(" 条注入项，再 mount --bind 到 /system/etc/hosts；重启后挂载自动消失，")
                .append("应用前要求该目标未被其他来源挂载。\n");
        if (mount > 0) b.append("· bind 挂载：把包目录内已存在的源文件 bind mount 到 /system/etc/hosts；")
                .append("重启后挂载自动消失，应用前要求目标未被其他来源挂载；源文件不存在会失败。\n");
        if (auth > 0) b.append("· 应用授权：读取 dumpsys package 现状后用 pm grant 授予 ")
                .append(auth).append(" 项权限并回读；权限授予跨重启保留，回滚只在应用前未授予时撤销。\n");
        if (ro > 0) b.append("· 只读属性：用 resetprop -n 修改 ").append(ro)
                .append(" 个白名单 ro.* 属性并回读；重启后恢复，失败会用旧值恢复。\n");
        if (debug > 0) b.append("· debug 属性：用 setprop 修改 ").append(debug)
                .append(" 个 debug.* 属性，重启后重置。\n");
        if (sched > 0) b.append("· 调度节点：写入 ").append(sched)
                .append(" 个 CPU/GPU 白名单节点，重启后重置。\n");
        return b.length() == 0 ? "无" : b.toString();
    }

    /** 只导出白名单可执行动作；不安装、不启用、不联网。 */
    private void exportPack() {
        if (busy || pack == null || packJson == null || !pack.isExecutable()) return;
        final CapabilityPack fp = pack;
        final String json = packJson;
        File base = getExternalFilesDir(null);
        if (base == null) base = getFilesDir();
        final File dir = new File(base, "capability-export");
        busy = true;
        updateButtons();
        resultView.setTextColor(Ui.C_DIM);
        resultView.setText("正在导出模块 ZIP（不会安装或启用）…");
        new Thread(new Runnable() {
            public void run() {
                CapabilityExporter.Result r = null;
                String error = "";
                try {
                    r = CapabilityExporter.export(fp, json, dir);
                } catch (Throwable t) {
                    error = t.getClass().getSimpleName() + ": "
                            + (t.getMessage() == null ? "" : t.getMessage());
                }
                final CapabilityExporter.Result fr = r;
                final String fe = error;
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        updateButtons();
                        if (fr != null && fr.ok && fr.file != null) {
                            final String path = fr.file.getAbsolutePath();
                            String msg = fr.message + "\n\n文件：\n" + path
                                    + "\n\n" + CapabilityExporter.EXTERNAL_NOTICE;
                            resultView.setTextColor(Ui.C_OK);
                            resultView.setText(msg);
                            new GlassSheet.Builder(CapabilityActivity.this)
                                    .setTitle("已导出模块 ZIP")
                                    .setMessage(msg)
                                    .setPositiveButton("复制路径", new DialogInterface.OnClickListener() {
                                        public void onClick(DialogInterface d, int w) {
                                            try {
                                                android.content.ClipboardManager cm =
                                                        (android.content.ClipboardManager)
                                                                getSystemService(CLIPBOARD_SERVICE);
                                                if (cm != null) {
                                                    cm.setPrimaryClip(android.content.ClipData
                                                            .newPlainText("capability-export", path));
                                                    Ui.toast(CapabilityActivity.this, "路径已复制");
                                                }
                                            } catch (Throwable ignored) {
                                                Ui.toast(CapabilityActivity.this, "复制失败");
                                            }
                                        }
                                    })
                                    .setNegativeButton("关闭", null)
                                    .show();
                        } else {
                            StringBuilder sb = new StringBuilder();
                            sb.append(fr == null ? ("导出失败" + (fe.length() > 0 ? "：" + fe : ""))
                                    : fr.message);
                            if (fr != null && fr.reasons != null) {
                                for (String reason : fr.reasons) sb.append("\n· ").append(reason);
                            }
                            sb.append("\n没有生成可安装模块；不会改动当前能力包或系统状态。");
                            resultView.setTextColor(Ui.C_DANGER);
                            resultView.setText(sb.toString());
                        }
                    }
                });
            }
        }, "capability-export").start();
    }

    private void showAiSettingsDialog(String title, String message) {
        new GlassSheet.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton("取消", null)
                .setPositiveButton("AI 设置", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        startActivity(new Intent(CapabilityActivity.this, AiSettingsActivity.class));
                    }
                }).show();
    }

    private static String buildAiAuditPayload(CapabilityPack pack) {
        StringBuilder sb = new StringBuilder();
        sb.append("【能力包结构化摘要（来自本地已校验 JSON，不是可执行脚本）】\n");
        sb.append("format：").append(pack.format).append('\n');
        sb.append("ID：").append(pack.id).append('\n');
        sb.append("名称：").append(pack.name).append('\n');
        sb.append("版本：").append(pack.version).append('\n');
        sb.append("SDK：").append(pack.minSdk).append("..")
                .append(pack.maxSdk >= 1000 ? "不限" : String.valueOf(pack.maxSdk)).append('\n');
        if (pack.description != null && pack.description.length() > 0) {
            sb.append("描述：").append(pack.description).append('\n');
        }
        sb.append("文件 SHA-256：").append(pack.sha256).append('\n');
        sb.append("动作数：").append(pack.actions.size())
                .append("（本版可执行 ").append(pack.executableCount()).append("）\n");
        for (int i = 0; i < pack.actions.size(); i++) {
            CapabilityPack.Action a = pack.actions.get(i);
            sb.append(i + 1).append(". ").append(a.type)
                    .append(" | ").append(a.display());
            if (a.extra != null && a.extra.length() > 0) {
                sb.append(" | extra=").append(a.extra);
            }
            sb.append('\n');
        }
        sb.append("\n执行边界：本应用执行 prop.set（debug.* 或 9 个只读属性白名单）、scheduler.set"
                + "（指定 CPU/GPU 节点）、hosts.add（合并后 mount --bind /system/etc/hosts）、"
                + "mount.bind（包目录内文件 bind 到 /system/etc/hosts）与 authorize.package（pm grant）；"
                + "全部需 Root，支持自动回滚；属性/调度/挂载重启后失效，应用授权跨重启保留；"
                + "导出模块仅支持 prop.set / scheduler.set。"
                + "请只审计这个摘要，不要假定未给出的设备状态，也不要建议规避检测。");
        return PrivacyRedact.redact(sb.toString());
    }

    private void startAiAuditPreview() {
        if (aiBusy || busy) return;
        if (pack == null || packJson == null) {
            Ui.toast(this, "先选择并校验一个能力包");
            return;
        }
        if (!AiSettings.isEnabled(this)) {
            showAiSettingsDialog("AI 增强未开启",
                    "AI 增强默认关闭，本地校验与执行完全不依赖它。\n\n"
                            + "开启后仍需每次预览确认；本功能只发送能力包结构化摘要，"
                            + "不会发送日志、设备标识或自动执行动作。");
            return;
        }
        String base = AiSettings.base(this);
        String models = AiSettings.models(this);
        String key = AiSettings.apiKey(this);
        String urlErr = UrlPolicy.checkBase(base);
        if (urlErr != null) {
            showAiSettingsDialog("AI 接口地址无效", urlErr + "\n\n请到 AI 设置里修改 Base URL。");
            return;
        }
        if (models.trim().length() == 0) {
            showAiSettingsDialog("未配置模型", "请到 AI 设置里填写模型名（多个用英文逗号分隔）。");
            return;
        }
        if (!AiEnhancer.isLoopbackBase(base) && (key == null || key.trim().length() == 0)) {
            showAiSettingsDialog("未配置 API Key",
                    "当前接口不是本机回环地址，但还没有 API Key。\n\n"
                            + "未配置时不会发送任何数据；请到 AI 设置填写 Key 或改成本机接口。");
            return;
        }
        final String payload = buildAiAuditPayload(pack);
        final int maxTokens = AiSettings.maxTokens(this);
        final int inputTokens = AiBudget.estimateTokens(AiEnhancer.CAPABILITY_AUDIT_PROMPT)
                + AiBudget.estimateTokens(payload);
        double cost = AiBudget.estimateMaxCost(inputTokens, maxTokens,
                AiSettings.priceIn(this), AiSettings.priceOut(this));
        boolean priced = AiSettings.priceIn(this) > 0.0 || AiSettings.priceOut(this) > 0.0;
        StringBuilder msg = new StringBuilder();
        msg.append("接口：").append(base).append('\n');
        msg.append("模型（按顺序回退）：").append(models).append('\n');
        msg.append("输入约 ").append(inputTokens).append(" tokens；输出上限 ")
                .append(maxTokens).append(" tokens\n");
        if (priced) {
            msg.append("费用上限估算：").append(AiBudget.formatCost(cost))
                    .append("（按你填写的单价/百万 token；仅为本地估算）\n");
        } else {
            msg.append("未填写单价：不估算费用。\n");
        }
        msg.append("系统提示：只要求审计能力包摘要、不提供利用代码或绕过检测的建议，不含你的设备数据。\n");
        msg.append("\n以下是将要发送的全部用户数据：\n\n").append(payload);
        final String fbase = base, fmodels = models, fkey = key;
        final int finput = inputTokens;
        new GlassSheet.Builder(this)
                .setTitle("发送给 AI 前确认（能力包审计）")
                .setMessage(msg.toString())
                .setNegativeButton("取消", null)
                .setPositiveButton("发送本次", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        doAiAudit(fbase, fmodels, fkey, payload, maxTokens, finput);
                    }
                }).show();
    }

    private void doAiAudit(final String base, final String models, final String key,
                           final String payload, final int maxTokens, final int inputTokens) {
        if (aiBusy) return;
        aiBusy = true;
        updateButtons();
        aiView.setVisibility(View.VISIBLE);
        aiView.setText("AI 审计中…（结果只在内存中显示，不会改动能力包）");
        new Thread(new Runnable() {
            public void run() {
                AiEnhancer.Result res = AiEnhancer.analyzeWithPrompt(
                        AiEnhancer.CAPABILITY_AUDIT_PROMPT, base, models, key, payload, maxTokens);
                String modelLabel = res.model.length() > 0 ? res.model : firstModel(models);
                try {
                    AiSettings.recordCall(CapabilityActivity.this, modelLabel,
                            res.ok ? res.inputTokens : inputTokens, maxTokens, res.ok, res.error);
                    SecurityLog.add(CapabilityActivity.this, "ai",
                            "capability-audit " + (res.ok ? "ok" : "failed") + " model=" + modelLabel);
                } catch (Throwable ignored) {}
                final AiEnhancer.Result fres = res;
                final String fmodel = modelLabel;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        aiBusy = false;
                        updateButtons();
                        if (fres.ok) {
                            aiView.setTextColor(Ui.C_TEXT);
                            aiView.setText("【AI 能力包审计 · " + fmodel + " · 仅供参考】\n\n" + fres.text);
                        } else {
                            aiView.setTextColor(Ui.C_DANGER);
                            aiView.setText("AI 审计未完成：" + fres.error
                                    + "\n\n本地校验与执行器未受影响。");
                        }
                    }
                });
            }
        }, "capability-ai").start();
    }

    private static String firstModel(String models) {
        if (models == null) return "";
        String[] parts = models.split(",");
        for (String p : parts) if (p.trim().length() > 0) return p.trim();
        return "";
    }

    private void applyPack(final CapabilityPack fp) {
        if (busy || active != null) return;
        busy = true;
        updateButtons();
        resultView.setTextColor(Ui.C_DIM);
        resultView.setText("正在读取旧值并应用 " + fp.actions.size() + " 项动作…");
        new Thread(new Runnable() {
            public void run() {
                final CapabilityExecutor.Outcome outcome =
                        CapabilityExecutor.apply(getApplicationContext(), fp);
                if (outcome.ok) {
                    try {
                        AppliedPack ap = new AppliedPack(fp.id, fp.name, fp.version, fp.sha256,
                                CapabilityExecutor.bootId(), System.currentTimeMillis(), outcome.changes,
                                outcome.snapshot);
                        CapabilityStore.save(getApplicationContext(), ap);
                        active = ap;
                        SecurityLog.add(getApplicationContext(), "capability",
                                "apply " + fp.id + " types=" + typeNames(fp) + " result=ok");
                    } catch (Throwable e) {
                        outcomeMessageFinal("应用成功但写本机记录失败：" + e.getClass().getSimpleName(), Ui.C_DANGER);
                        finalizeBusy();
                        return;
                    }
                } else {
                    try {
                        SecurityLog.add(getApplicationContext(), "capability",
                                "apply-failed " + fp.id + " types=" + typeNames(fp) + " result=failed");
                    } catch (Throwable ignored) {}
                }
                final CapabilityExecutor.Outcome fo = outcome;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        busy = false;
                        resultView.setTextColor(fo.ok ? Ui.C_OK : Ui.C_DANGER);
                        resultView.setText(fo.message);
                        activeView.setText(activeDescription());
                        if (fo.ok && pack != null) startEnvironmentCheck(pack);
                        updateButtons();
                    }
                });
            }
        }).start();
    }

    private static String typeNames(CapabilityPack pack) {
        StringBuilder b = new StringBuilder();
        for (CapabilityPack.Action a : pack.actions) {
            if (b.length() > 0) b.append(',');
            b.append(a.type);
        }
        return b.toString();
    }

    private void outcomeMessageFinal(String msg, final int color) {
        final String fmsg = msg;
        runOnUiThread(new Runnable() {
            public void run() {
                if (!isFinishing() && !isDestroyed()) {
                    resultView.setTextColor(color);
                    resultView.setText(fmsg);
                }
            }
        });
    }

    private void finalizeBusy() {
        runOnUiThread(new Runnable() {
            public void run() {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                updateButtons();
            }
        });
    }

    private void confirmRollback() {
        if (busy || active == null) return;
        SlideConfirmDialog.show(this, "回滚并禁用？",
                "将逐项回滚能力包 " + active.packName + "（" + typeCountsFromChanges(active) + "）：\n"
                        + "· 属性/调度：仍等于本应用写入的值时恢复旧值，被其他来源改过则跳过；只读属性用 resetprop -n 恢复旧值；\n"
                        + "· hosts/bind：先按固定顺序卸载挂载，再按执行前快照还原 hosts 字节/权限/所有者/上下文"
                        + "以及 bind 源文件的原始 SELinux 标签与模式；生成的 hosts 文件会清理，绑定源文件本身不删除；\n"
                        + "· 单步失败或标签恢复失败会继续清理后续阶段并标出 WARN/FAIL；未完全还原时保留记录，不假称成功；\n"
                        + "· 应用授权：只在应用前未授予且当前已授予时 pm revoke，应用前已是授予状态时不撤销；\n"
                        + "· 设备重启后：属性/调度/挂载已失效可跳过，但应用授权跨重启保留，仍需实际撤销。\n"
                        + "回滚失败会保留原记录，便于修理后重试；不会联网，也不会重启。",
                "向右滑动确认回滚",
                new Runnable() { public void run() { rollback(); } });
    }

    private static String typeCountsFromChanges(AppliedPack applied) {
        int changes = applied.changes.size();
        int hosts = 0, mount = 0, auth = 0, ro = 0;
        for (AppliedPack.Change c : applied.changes) {
            if ("hosts.add".equals(c.type)) hosts++;
            else if ("mount.bind".equals(c.type)) mount++;
            else if ("authorize.package".equals(c.type)) auth++;
            else if ("prop.set".equals(c.type) && SessionSpoofPolicy.isAllowedProp(c.target)) ro++;
        }
        StringBuilder b = new StringBuilder();
        b.append("共 ").append(changes).append(" 项");
        StringBuilder d = new StringBuilder();
        appendCount(d, "hosts", hosts);
        appendCount(d, "bind", mount);
        appendCount(d, "授权", auth);
        appendCount(d, "ro 属性", ro);
        if (d.length() > 0) b.append("：").append(d);
        return b.toString();
    }

    private void rollback() {
        if (busy || active == null) return;
        busy = true;
        updateButtons();
        resultView.setTextColor(Ui.C_DIM);
        resultView.setText("正在恢复旧值并回读…");
        new Thread(new Runnable() {
            public void run() {
                final AppliedPack current = active;
                final CapabilityExecutor.Outcome outcome =
                        CapabilityExecutor.rollback(getApplicationContext(), current);
                String types = typeNamesFromChanges(current);
                if (outcome.ok) {
                    CapabilityStore.clear(getApplicationContext());
                    active = null;
                    try {
                        SecurityLog.add(getApplicationContext(), "capability",
                                "rollback " + current.packId + " types=" + types
                                        + " result=" + (outcome.bootChanged ? "boot-changed" : "ok"));
                    } catch (Throwable ignored) {}
                } else {
                    try {
                        SecurityLog.add(getApplicationContext(), "capability",
                                "rollback " + current.packId + " types=" + types + " result=failed");
                    } catch (Throwable ignored) {}
                }
                final CapabilityExecutor.Outcome fo = outcome;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        busy = false;
                        resultView.setTextColor(fo.ok ? Ui.C_OK : Ui.C_DANGER);
                        resultView.setText(fo.message);
                        activeView.setText(activeDescription());
                        updateButtons();
                    }
                });
            }
        }).start();
    }

    private static String typeNamesFromChanges(AppliedPack applied) {
        StringBuilder b = new StringBuilder();
        if (applied == null) return b.toString();
        for (AppliedPack.Change c : applied.changes) {
            if (b.length() > 0) b.append(',');
            b.append(c.type);
        }
        return b.toString();
    }

    private static String readLimited(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) {
            if (out.size() + n > CapabilityPack.MAX_FILE_BYTES) throw new TooLargeException();
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), "UTF-8");
    }

    private static final class TooLargeException extends Exception {}
}
