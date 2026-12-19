package com.dsh.perf.root;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/** 只读展示 assets 下的许可证/安全说明，不做任何写入与网络请求。 */
public class TextAssetActivity extends Activity {
    static final String EXTRA_ASSET = "asset";
    static final String EXTRA_TITLE = "title";
    private static final int MAX_BYTES = 256 * 1024;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        final String asset = getIntent() == null ? "" : getIntent().getStringExtra(EXTRA_ASSET);
        String title = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_TITLE);
        if (title == null || title.trim().length() == 0) title = "文档";
        if (!allowed(asset)) {
            Ui.toast(this, "文档路径无效");
            finish();
            return;
        }
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        page.addView(back);
        page.addView(Ui.dim(this, "提权tools"));
        page.addView(Ui.title(this, title));
        String text;
        try {
            text = readAsset(asset);
        } catch (Throwable t) {
            text = "无法读取内置文档：" + t.getClass().getSimpleName();
        }
        TextView body = Ui.tv(this, text, 12.5f, Ui.C_TEXT);
        body.setTextIsSelectable(true);
        body.setLineSpacing(0, 1.18f);
        page.addView(body, Ui.mp(this, 10));
        Button copy = Ui.smallCapsule(this, "复制全文");
        copy.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                copyText(asset);
            }
        });
        page.addView(copy, Ui.mp(this, 8));
        setContentView(Ui.backgroundWrapStatic(this, Ui.scroll(this, page)));
    }

    private boolean allowed(String asset) {
        return asset != null && (asset.startsWith("licenses/") || asset.startsWith("security/"))
                && !asset.contains("..") && asset.length() < 128;
    }

    private String readAsset(String asset) throws Exception {
        InputStream in = getAssets().open(asset);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0 && out.size() < MAX_BYTES) {
                out.write(buf, 0, Math.min(n, MAX_BYTES - out.size()));
            }
            return new String(out.toByteArray(), "UTF-8");
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private void copyText(String asset) {
        try {
            InputStream in = getAssets().open(asset);
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && out.size() < MAX_BYTES) {
                    out.write(buf, 0, Math.min(n, MAX_BYTES - out.size()));
                }
                android.content.ClipboardManager cm = (android.content.ClipboardManager)
                        getSystemService(CLIPBOARD_SERVICE);
                if (cm == null) {
                    Ui.toast(this, "剪贴板不可用");
                    return;
                }
                cm.setPrimaryClip(android.content.ClipData.newPlainText(asset, out.toString("UTF-8")));
                Ui.toast(this, "已复制");
            } finally {
                try { in.close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            Ui.toast(this, "复制失败");
        }
    }
}
