package com.dsh.perf.root;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 本地模块 ZIP → 受限声明式能力包 的转换页（只读、离线）。
 *
 * <p>只把所选 ZIP 复制到应用私有缓存后分析，不执行模块脚本、不联网、不依赖 Root；
 * 可把生成的 JSON 导出到 getExternalFilesDir("capability-convert")/&lt;id&gt;.json，
 * 但绝不自动启用、安装或执行。需要在 AndroidManifest 注册 .ModuleConvertActivity。</p>
 */
public class ModuleConvertActivity extends Activity {
    private static final int REQ_PICK = 42;
    private static final long MAX_ZIP_BYTES = 64L * 1024L * 1024L;
    private static final String OUT_DIR = "capability-convert";
    private static final int MAX_DISPLAY_ITEMS = 80;

    private TextView statusView;
    private TextView previewView;
    private TextView redView;
    private TextView warningView;
    private TextView hashView;
    private Button pickButton;
    private Button exportButton;
    private ModuleCapabilityConverter.Result result;
    private boolean busy = false;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        if (!AppIntegrity.isOfficial(this)) {
            Ui.toast(this, "非官方签名，已禁用模块转换");
            finish();
            return;
        }
        setContentView(Ui.backgroundWrap(this, Ui.scroll(this, buildPage())));
        updateButtons();
    }

    private LinearLayout buildPage() {
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        page.addView(back);
        page.addView(Ui.title(this, "模块转能力包"));
        page.addView(Ui.dim(this,
                "只读分析本地模块 ZIP，把白名单内的声明式改动转成受限能力包 JSON。"
                        + "不执行模块脚本、不联网、不依赖 Root；转换结果需再由能力包校验器校验。"), Ui.mp(this, 2));

        LinearLayout selectCard = Ui.card(this);
        selectCard.addView(Ui.h2(this, "选择模块 ZIP"));
        selectCard.addView(Ui.dim(this,
                "只分析 module.prop、system.prop、system/etc/hosts 与 *.sh 文本；"
                        + "脚本本身永远不会被复制进新包。ZIP 上限 64MB。"), Ui.mp(this, 2));
        pickButton = Ui.button(this, "选择本地模块 ZIP（只读分析）", true);
        pickButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickZip(); }
        });
        selectCard.addView(pickButton, Ui.mp(this, 8));
        statusView = Ui.tv(this, "尚未选择模块 ZIP。", 12.5f, Ui.C_DIM);
        selectCard.addView(statusView, Ui.mp(this, 6));
        page.addView(selectCard, Ui.mp(this, 12));

        LinearLayout previewCard = Ui.card(this);
        previewCard.addView(Ui.h2(this, "转换结果"));
        previewView = Ui.tv(this, "转换后会在这里显示动作摘要和能力包 JSON（仅预览，不启用）。", 12.5f, Ui.C_DIM);
        previewCard.addView(previewView, Ui.mp(this, 4));
        exportButton = Ui.button(this, "导出为能力包 JSON（不启用）", false);
        exportButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { exportJson(); }
        });
        previewCard.addView(exportButton, Ui.mp(this, 8));
        hashView = Ui.tv(this, "尚无来源 ZIP。", 12f, Ui.C_DIM);
        previewCard.addView(hashView, Ui.mp(this, 4));
        page.addView(previewCard, Ui.mp(this, 12));

        LinearLayout redCard = Ui.card(this);
        redCard.addView(Ui.h2(this, "可疑 / 未转换（红名单）"));
        redCard.addView(Ui.dim(this,
                "无法识别或不在白名单内的属性、命令和脚本行为都不会进入能力包；"
                        + "请逐条人工审查，不要因为能导出就信任原模块。"), Ui.mp(this, 2));
        redView = Ui.tv(this, "（尚未分析）", 12f, Ui.C_DIM);
        redCard.addView(redView, Ui.mp(this, 4));
        page.addView(redCard, Ui.mp(this, 12));

        LinearLayout warningCard = Ui.card(this);
        warningCard.addView(Ui.h2(this, "警告与忽略项"));
        warningView = Ui.tv(this, "（尚未分析）", 12f, Ui.C_DIM);
        warningCard.addView(warningView, Ui.mp(this, 4));
        page.addView(warningCard, Ui.mp(this, 12));

        page.addView(Ui.dim(this,
                "边界：转换器只识别 system.prop 的 debug.* / 受限 ro.*、hosts 条目，"
                        + "以及脚本中单行的 setprop、resetprop -n、pm grant。"
                        + "其它一切内容（curl/wget/mount/remount/rm/exec/管道/重定向/su/循环等）"
                        + "都不会进入能力包。转换不代表原模块安全，也不等于完整还原原模块行为。"), Ui.mp(this, 14));
        return page;
    }

    private void pickZip() {
        if (busy) return;
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_PICK);
        } catch (Throwable e) {
            statusView.setTextColor(Ui.C_DANGER);
            statusView.setText("无法打开系统文件选择器：" + e.getClass().getSimpleName());
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        String name = uri.getLastPathSegment();
        if (name == null || name.trim().length() == 0) name = "module.zip";
        startRead(uri, name.trim());
    }

    private void startRead(final Uri uri, final String displayName) {
        if (busy) return;
        busy = true;
        result = null;
        updateButtons();
        statusView.setTextColor(Ui.C_DIM);
        statusView.setText("正在只读复制所选 ZIP 到应用缓存并分析（不执行脚本、不联网）…");
        previewView.setTextColor(Ui.C_DIM);
        previewView.setText("分析中…");
        redView.setTextColor(Ui.C_DIM);
        redView.setText("分析中…");
        warningView.setText("分析中…");
        hashView.setText("分析中…");
        new Thread(new Runnable() {
            public void run() {
                File tmp = null;
                ModuleCapabilityConverter.Result converted = null;
                String error = "";
                try {
                    tmp = copyUriToCache(uri, displayName);
                    converted = ModuleCapabilityConverter.convert(tmp, displayName);
                } catch (Throwable t) {
                    error = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                } finally {
                    if (tmp != null) {
                        try { tmp.delete(); } catch (Throwable ignored) {}
                    }
                }
                final ModuleCapabilityConverter.Result fresult = converted;
                final String ferror = error;
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        if (fresult == null) {
                            result = null;
                            statusView.setTextColor(Ui.C_DANGER);
                            statusView.setText("分析失败：" + ferror);
                            previewView.setTextColor(Ui.C_DANGER);
                            previewView.setText("没有生成任何能力包。");
                            redView.setText("（未分析）");
                            warningView.setText("（未分析）");
                            hashView.setText("来源 ZIP：" + displayName);
                        } else {
                            showResult(fresult);
                        }
                        updateButtons();
                    }
                });
            }
        }, "module-convert").start();
    }

    private void showResult(ModuleCapabilityConverter.Result r) {
        result = r;
        StringBuilder preview = new StringBuilder();
        if (r.json == null) {
            statusView.setTextColor(Ui.C_DANGER);
            statusView.setText("无法生成能力包（存在阻塞错误），未导出任何内容。");
            previewView.setTextColor(Ui.C_DANGER);
            preview.append("阻塞错误：\n");
            for (String e : r.errors) preview.append("· ").append(e).append('\n');
            preview.append("\n来源 ZIP：").append(r.sourceZipName);
        } else {
            statusView.setTextColor(r.canGenerateExecutablePack ? Ui.C_OK : Ui.C_WARN);
            statusView.setText(r.canGenerateExecutablePack
                    ? "转换完成：已生成受限声明式能力包（未启用、未安装、未执行）。"
                    : "已生成预览，但动作列表为空：不能作为可执行能力包导出。");
            previewView.setTextColor(r.canGenerateExecutablePack ? Ui.C_TEXT : Ui.C_WARN);
            preview.append(r.canGenerateExecutablePack
                    ? "已生成受限声明式能力包（仅预览，未启用）\n"
                    : "已生成预览，但动作列表为空，不能生成可执行能力包\n");
            preview.append("ID：").append(r.id);
            if (!r.id.equals(r.originalId)) preview.append("（原 id：").append(r.originalId).append("）");
            preview.append('\n');
            preview.append("名称：").append(r.name).append('\n');
            preview.append("版本：").append(r.version).append('\n');
            preview.append("可执行动作：").append(r.actions.size()).append(" 项");
            if (r.droppedActionCount > 0) {
                preview.append("（另有 ").append(r.droppedActionCount).append(" 项因超过 32 上限被截断）");
            }
            preview.append("\n\n动作摘要：\n");
            if (r.actions.isEmpty()) preview.append("（无）\n");
            for (int i = 0; i < r.actions.size(); i++) {
                preview.append("· ").append(r.actions.get(i)).append('\n');
            }
            if (!r.errors.isEmpty()) {
                preview.append("\n错误：\n");
                for (String e : r.errors) preview.append("· ").append(e).append('\n');
            }
            preview.append("\n能力包 JSON：\n").append(r.json).append('\n');
        }
        previewView.setText(preview.toString());

        redView.setTextColor(r.red.isEmpty() ? Ui.C_DIM : Ui.C_DANGER);
        redView.setText(joinList(r.red, "（未发现可疑/未转换项）"));
        warningView.setTextColor(r.warnings.isEmpty() && r.ignored.isEmpty() ? Ui.C_DIM : Ui.C_WARN);
        StringBuilder w = new StringBuilder();
        w.append("警告：\n").append(joinList(r.warnings, "（无）"));
        w.append("\n\n忽略项：\n").append(joinList(r.ignored, "（无）"));
        warningView.setText(w.toString());

        hashView.setText("来源 ZIP：" + r.sourceZipName
                + "\n来源 SHA-256：" + (r.sourceZipSha256.length() == 0 ? "（未计算）" : r.sourceZipSha256)
                + "\n导出位置：getExternalFilesDir(\"" + OUT_DIR + "\")/" + r.id + ".json");
    }

    private static String joinList(List<String> items, String empty) {
        if (items == null || items.isEmpty()) return empty;
        StringBuilder sb = new StringBuilder();
        int shown = Math.min(items.size(), MAX_DISPLAY_ITEMS);
        for (int i = 0; i < shown; i++) {
            if (i > 0) sb.append('\n');
            sb.append("· ").append(items.get(i));
        }
        if (items.size() > shown) {
            sb.append("\n……另有 ").append(items.size() - shown).append(" 条未显示");
        }
        return sb.toString();
    }

    private void exportJson() {
        if (busy || result == null || result.json == null) {
            Ui.toast(this, "先分析一个模块 ZIP");
            return;
        }
        if (!result.canGenerateExecutablePack) {
            Ui.toast(this, "动作列表为空，不能导出可执行能力包");
            return;
        }
        final String json = result.json;
        final String id = result.id;
        File base = getExternalFilesDir(OUT_DIR);
        if (base == null) base = new File(getFilesDir(), OUT_DIR);
        final File dir = base;
        busy = true;
        updateButtons();
        statusView.setTextColor(Ui.C_DIM);
        statusView.setText("正在导出能力包 JSON（不会启用、安装或执行）…");
        new Thread(new Runnable() {
            public void run() {
                File outFile = null;
                String error = "";
                try {
                    if (!dir.exists() && !dir.mkdirs()) throw new Exception("无法创建导出目录");
                    File out = new File(dir, id + ".json");
                    OutputStream os = new FileOutputStream(out);
                    try {
                        os.write(json.getBytes(StandardCharsets.UTF_8));
                    } finally {
                        try { os.close(); } catch (Throwable ignored) {}
                    }
                    outFile = out;
                } catch (Throwable t) {
                    error = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                }
                final File fout = outFile;
                final String ferror = error;
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        updateButtons();
                        if (fout != null) {
                            statusView.setTextColor(Ui.C_OK);
                            statusView.setText("已导出：" + fout.getAbsolutePath()
                                    + "\n未启用、未安装、未执行任何内容；需要用能力包页重新校验后再决定。");
                            Ui.toast(ModuleConvertActivity.this, "已导出能力包 JSON");
                        } else {
                            statusView.setTextColor(Ui.C_DANGER);
                            statusView.setText("导出失败：" + ferror);
                        }
                    }
                });
            }
        }, "module-convert-export").start();
    }

    private void updateButtons() {
        if (pickButton != null) Ui.setEnabled(pickButton, !busy);
        if (exportButton != null) {
            boolean exportable = !busy && result != null && result.json != null
                    && result.canGenerateExecutablePack;
            Ui.setEnabled(exportButton, exportable);
            if (result != null && result.json != null && !result.canGenerateExecutablePack) {
                exportButton.setText("动作列表为空，不能导出");
            } else {
                exportButton.setText("导出为能力包 JSON（不启用）");
            }
        }
    }

    /** 只把用户所选 URI 复制到应用私有缓存；限长 64MB，不解析路径、不执行内容。 */
    private File copyUriToCache(Uri uri, String displayName) throws Exception {
        String safe = safeFileName(displayName);
        File dir = new File(getCacheDir(), "convert-input");
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("无法创建应用缓存目录");
        File[] old = dir.listFiles();
        if (old != null) {
            for (int i = 0; i < old.length; i++) {
                if (old[i].isFile()) {
                    try { old[i].delete(); } catch (Throwable ignored) {}
                }
            }
        }
        File out = new File(dir, "input-" + System.nanoTime() + "-" + safe);
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("无法打开所选文件");
        OutputStream os = null;
        boolean ok = false;
        try {
            os = new FileOutputStream(out);
            byte[] buf = new byte[16384];
            int n;
            long total = 0L;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_ZIP_BYTES) throw new Exception("ZIP 超过 64MB 上限，未分析");
                os.write(buf, 0, n);
            }
            ok = true;
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
            if (os != null) try { os.close(); } catch (Throwable ignored) {}
            if (!ok) {
                try { out.delete(); } catch (Throwable ignored) {}
            }
        }
        return out;
    }

    private static String safeFileName(String name) {
        if (name == null) return "module.zip";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length() && sb.length() < 80; i++) {
            char c = name.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-';
            sb.append(ok ? c : '_');
        }
        String s = sb.toString();
        while (s.startsWith(".")) s = s.substring(1);
        return s.length() == 0 ? "module.zip" : s;
    }
}
