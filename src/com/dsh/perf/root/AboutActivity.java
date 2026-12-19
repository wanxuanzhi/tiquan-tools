package com.dsh.perf.root;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 开源与构建审计：只读展示版本、APK/签名哈希、第三方许可证与可复现构建说明。
 * 不申请权限、不联网（仓库链接由用户主动点击才打开）。
 */
public class AboutActivity extends Activity {
    /**
     * 官方仓库 URL 的唯一代码来源。当前使用占位地址，正式发布时只替换这一处；
     * README / SECURITY / RELEASE 使用同一 URL 并标注“占位仓库地址”。
     */
    static final String REPO_URL = "https://github.com/placeholder/root-tools";
    static final boolean REPO_URL_IS_PLACEHOLDER = REPO_URL.contains("/placeholder/");

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView auditView;
    private Button copyHash;
    private Button copyAll;
    private BuildAudit.Info auditInfo;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applySystemBars(this);
        setContentView(Ui.backgroundWrapStatic(this, Ui.scroll(this, buildPage())));
        loadAudit();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private View buildPage() {
        LinearLayout page = Ui.page(this);
        TextView back = Ui.tv(this, "‹ 返回", 15, Ui.C_ACCENT);
        back.setPadding(0, 0, 0, Ui.dp(this, 6));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        page.addView(back);
        page.addView(Ui.dim(this, "提权tools · 开源与构建审计"));
        page.addView(Ui.title(this, "构建审计与许可证"));
        page.addView(Ui.dim(this,
                "本页只读：计算本机已安装 APK 的 SHA-256、显示签名证书指纹、列出随包或运行时使用的第三方组件。"
                        + "不联网、不读取其他应用、不上传。仓库链接只有在你点击时由浏览器打开。"), Ui.mp(this, 2));

        LinearLayout audit = Ui.card(this);
        audit.addView(Ui.h2(this, "本机构建"));
        auditView = Ui.tv(this, "正在读取包信息与 APK 哈希…", 12.5f, Ui.C_DIM);
        auditView.setTextIsSelectable(true);
        audit.addView(auditView, Ui.mp(this, 4));
        LinearLayout row = Ui.row(this);
        copyHash = Ui.smallCapsule(this, "复制 APK 哈希");
        copyHash.setEnabled(false);
        copyHash.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { copyAuditPart(false); }
        });
        copyAll = Ui.smallCapsule(this, "复制审计文本");
        copyAll.setEnabled(false);
        copyAll.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { copyAuditPart(true); }
        });
        row.addView(copyHash, Ui.wp(this, 1f, 0));
        row.addView(new View(this), new LinearLayout.LayoutParams(Ui.dp(this, 6), 1));
        row.addView(copyAll, Ui.wp(this, 1f, 0));
        audit.addView(row, Ui.mp(this, 8));
        page.addView(audit, Ui.mp(this, 12));

        page.addView(Ui.h2(this, "本应用与第三方许可证"), Ui.mp(this, 16));
        addLicense(page, "提权tools 自身源码", "Apache License 2.0；Copyright 2026 DSH。"
                        + "第三方组件仍按各自许可证分发。", "licenses/Project-Apache-2.0.txt",
                "查看 Apache-2.0");
        addLicense(page, "Shizuku API 13.1.5", "MIT License；来源 RikkaApps/Shizuku-API，"
                + "用于 ADB/Shizuku 通道。", "licenses/Shizuku-MIT.txt", "查看 MIT");
        addLicense(page, "GhostLock / LSPrivilege（预编译引擎 + profile）", "Apache License 2.0；"
                + "引擎原样分发，入口固定为 --ghostlock-app-call。", "licenses/GhostLock-Apache-2.0.txt",
                "查看 Apache-2.0");
        addLicense(page, "KernelSU ksud（不随 APK 分发）", "GPL-3.0；用户确认后从官方 v3.3.2 release 下载，"
                + "应用内固定大小/SHA-256 校验。完整文本见 GPL-3.0 文件。", "licenses/KernelSU-GPL-3.0.txt",
                "查看 GPL-3.0");
        addLicense(page, "GhostLock NOTICE", "上游项目、发布标签、二进制/profile 来源与哈希。",
                "licenses/GhostLock-NOTICE.md", "查看 NOTICE");
        addLicense(page, "KernelSU NOTICE", "版本、来源、资产哈希、GPL 边界与“本应用不包含 ksud”。",
                "licenses/KernelSU-NOTICE.md", "查看 NOTICE");
        LinearLayout small = Ui.card(this);
        small.addView(Ui.h2(this, "其他组件"));
        small.addView(Ui.tv(this,
                "AndroidX Annotation 1.3.0：Apache-2.0，仅编译期注解引用，不打包进 APK。\n"
                        + "Android 平台 API：由系统提供，不随本应用分发。\n"
                        + "本应用自身源码：Apache-2.0，根目录 LICENSE 与内置副本保持一致。",
                12.5f, Ui.C_TEXT));
        small.addView(Ui.tv(this,
                "本页不是法律意见；上游 NOTICE/许可证文件优先。若使用重新分发版本，请核对对应发布页的最新许可证。",
                11.5f, Ui.C_DIM), Ui.mp(this, 6));
        page.addView(small, Ui.mp(this, 8));

        page.addView(Ui.h2(this, "安全策略与仓库"), Ui.mp(this, 16));
        LinearLayout links = Ui.card(this);
        Button sec = Ui.smallCapsule(this, "安全策略（SECURITY.md）");
        sec.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openAsset("security/SECURITY.md", "安全策略");
            }
        });
        links.addView(sec);
        Button repo = Ui.smallCapsule(this, REPO_URL.length() == 0
                ? I18n.t(this, "GitHub 仓库：发布者尚未配置", "GitHub repository: not configured")
                : (REPO_URL_IS_PLACEHOLDER
                ? I18n.t(this, "GitHub 仓库（占位地址，发布前替换）", "GitHub repo (placeholder, replace before release)")
                : I18n.t(this, "打开官方 GitHub 仓库", "Open official GitHub repository")));
        repo.setEnabled(REPO_URL.length() > 0);
        repo.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openUrl(REPO_URL);
            }
        });
        links.addView(repo, Ui.mp(this, 8));
        links.addView(Ui.tv(this,
                REPO_URL_IS_PLACEHOLDER
                        ? I18n.t(this, "仓库地址由 AboutActivity.REPO_URL 统一提供；当前为占位地址 "
                                + REPO_URL + "，正式发布时替换该常量并同步 README/SECURITY/RELEASE 中的同一 URL。"
                                + "安全联系渠道与签名证书指纹见内置 SECURITY.md。",
                        "Repository URL comes from AboutActivity.REPO_URL. Current placeholder: "
                                + REPO_URL + ". Replace that one constant and sync the same URL in README/SECURITY/RELEASE before release. "
                                + "Security contact and signing certificate fingerprint live in the bundled SECURITY.md.")
                        : I18n.t(this, "仓库地址由维护者在 AboutActivity.REPO_URL 中填写。"
                        + "安全联系渠道与签名证书指纹见内置 SECURITY.md。",
                        "Repository URL is maintained in AboutActivity.REPO_URL. "
                                + "Security contact and signing certificate fingerprint live in the bundled SECURITY.md."),
                11.5f, Ui.C_DIM), Ui.mp(this, 6));
        page.addView(links, Ui.mp(this, 8));

        page.addView(Ui.h2(this, "可复现构建"), Ui.mp(this, 16));
        LinearLayout build = Ui.card(this);
        build.addView(Ui.tv(this,
                "1. 从公开源码包在受控环境解压，不包含 keystore/password。\n"
                        + "2. 设置 KEYSTORE、KS_PASS 后执行 sh build.sh；构建脚本先跑本地自检。\n"
                        + "3. 构建日志、未签名 APK 与签名 APK 的 SHA-256 写入发布清单。\n"
                        + "4. 同源码同工具链未签名 APK 可字节级复现；签名 APK 因签名随机性不保证逐字节一致。",
                12.5f, Ui.C_TEXT));
        build.addView(Ui.tv(this,
                "APK 哈希是文件哈希，不是签名证书指纹；两者分开显示，避免把文件完整性误当成发布者身份。",
                11.5f, Ui.C_DIM), Ui.mp(this, 6));
        page.addView(build, Ui.mp(this, 8));

        page.addView(Ui.tv(this,
                "本页不提供“一键隐藏 Root”或规避第三方检测的能力；相关自检只用于识别暴露面。"
                        + "所有真实写入/提权操作必须在对应功能页单独确认。", 11.5f, Ui.C_DIM), Ui.mp(this, 14));
        return page;
    }

    private void addLicense(LinearLayout page, String title, String description,
                            final String asset, String buttonText) {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.tv(this, title, 13.5f, Ui.C_TEXT));
        card.addView(Ui.tv(this, description, 11.5f, Ui.C_DIM), Ui.mp(this, 3));
        Button b = Ui.smallCapsule(this, buttonText);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openAsset(asset, asset.startsWith("licenses/GhostLock") ? "GhostLock 许可证"
                        : (asset.startsWith("licenses/Shizuku") ? "Shizuku API 许可证"
                        : (asset.contains("KernelSU") ? "KernelSU 许可证/说明" : "第三方说明")));
            }
        });
        card.addView(b, Ui.mp(this, 6));
        page.addView(card, Ui.mp(this, 8));
    }

    private void loadAudit() {
        new Thread(new Runnable() {
            public void run() {
                final BuildAudit.Info info = BuildAudit.collect(AboutActivity.this);
                handler.post(new Runnable() {
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        auditInfo = info;
                        showAudit(info);
                    }
                });
            }
        }, "build-audit").start();
    }

    private void showAudit(BuildAudit.Info i) {
        StringBuilder b = new StringBuilder();
        b.append("包名：").append(i.packageName).append("\n");
        b.append("版本：").append(i.versionName).append("（versionCode ").append(i.versionCode).append("）\n");
        b.append("APK 大小：").append(BuildAudit.formatSize(i.apkSize)).append("\n");
        b.append("APK SHA-256：").append(orUnknown(i.apkSha256)).append("\n");
        b.append("签名证书 SHA-256：").append(orUnknown(i.signerSha256)).append("\n");
        b.append("证书主题：").append(i.signerSubject.length() == 0 ? "未知" : i.signerSubject).append("\n");
        b.append("官方签名：").append(i.officialSignature ? "是（与内置指纹一致）" : "否/无法确认").append("\n");
        if (i.error.length() > 0) b.append("读取异常：").append(i.error).append("\n");
        if (i.signerSha256.length() > 0 && !AppIntegrity.OFFICIAL_CERT_SHA256.equals(i.signerSha256)) {
            b.append("\n警告：当前 APK 的签名与内置官方指纹不一致；不要向此构建输入 Root 授权或账号。\n");
        }
        auditView.setText(b.toString());
        auditView.setTextColor(i.officialSignature ? Ui.C_TEXT : Ui.C_DANGER);
        copyHash.setEnabled(i.apkSha256.length() > 0);
        copyAll.setEnabled(true);
    }

    private void copyAuditPart(boolean all) {
        BuildAudit.Info i = auditInfo;
        if (i == null) return;
        String text = all
                ? ("提权tools " + i.versionName + " (versionCode " + i.versionCode + ")\n"
                + "package=" + i.packageName + "\n"
                + "apkSize=" + i.apkSize + "\n"
                + "apkSha256=" + i.apkSha256 + "\n"
                + "signerSha256=" + i.signerSha256 + "\n"
                + "official=" + i.officialSignature + "\n")
                : i.apkSha256;
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null) {
                Ui.toast(this, "剪贴板不可用");
                return;
            }
            cm.setPrimaryClip(ClipData.newPlainText("build-audit", text));
            Ui.toast(this, all ? "审计文本已复制" : "APK SHA-256 已复制");
        } catch (Throwable t) {
            Ui.toast(this, "复制失败");
        }
    }

    private void openAsset(String asset, String title) {
        Intent i = new Intent(this, TextAssetActivity.class);
        i.putExtra(TextAssetActivity.EXTRA_ASSET, asset);
        i.putExtra(TextAssetActivity.EXTRA_TITLE, title);
        startActivity(i);
    }

    private void openUrl(String url) {
        if (url == null || url.length() == 0) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            Ui.toast(this, "没有可打开链接的浏览器");
        }
    }

    private static String orUnknown(String s) {
        return s == null || s.length() == 0 ? "未知" : s;
    }
}
