package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 一条临时 Root 方案（来自公开设备清单表格的一行，或上游内核 profile 表的一行）。
 * 纯 JVM 数据对象，不依赖 Android，不发起任何网络/下载/执行。
 */
public final class Scheme {
    /** 设备实测/报告表（Supported builds）。 */
    public static final String KIND_BUILD = "build";
    /** 上游内核 profile 表（Upstream kernel profiles），只是候选，不代表实测成功。 */
    public static final String KIND_PROFILE = "profile";

    /** 状态分组，方便 UI 分组展示；分组不改变原始 status 文本。 */
    public static final String GROUP_HARDWARE = "hardware";
    public static final String GROUP_EXPERIMENTAL = "experimental";
    public static final String GROUP_PROFILE = "profile";
    public static final String GROUP_UNSUPPORTED = "unsupported";
    public static final String GROUP_UNKNOWN = "unknown";

    /** 表格里的一个 Markdown 链接；顺序与原文一致，同一 URL 只保留一次。 */
    public static final class Link {
        public final String label;
        public final String url;

        public Link(String label, String url) {
            this.label = label == null ? "" : label;
            this.url = url == null ? "" : url;
        }

        @Override
        public String toString() {
            return label.length() == 0 ? url : label + " <" + url + ">";
        }
    }

    /** 稳定 id：brand#表单内序号（含 profile 表），可用作列表 key。 */
    public final String id;
    /** 品牌 id，如 xiaomi、pixel。 */
    public final String brand;
    /** 品牌显示名（由内置品牌表提供）。 */
    public final String brandName;
    /** Markdown 章节标题，如 Supported builds / Upstream kernel profiles。 */
    public final String section;
    /** KIND_BUILD 或 KIND_PROFILE。 */
    public final String kind;
    /** 机型名（Device / 设备列，已去掉状态角标与 Source 链接）。 */
    public final String device;
    /** 型号/代号（Model / Codename 列；没有该列时为空）。 */
    public final String model;
    /** 原始状态文本，如 Tested / User Reported / Upstream profile。 */
    public final String status;
    /** GROUP_* 之一，由 status 归类得到。 */
    public final String statusGroup;
    /** Build/内核/loader 列的可读文本（多列用换行拼接，链接转为标签文本）。 */
    public final String buildKernel;
    /** 从 Loader/Loaders 行提取的 loader 文本；没有时为空（profile 表取章节说明里的项目名）。 */
    public final String loader;
    /** loader 的首个仓库/下载链接；没有时为空。 */
    public final String loaderUrl;
    /** 来源页地址（awesome-temporary-root 设备文档）。 */
    public final String sourceUrl;
    /** 该表格行的原始 Markdown（保留链接与 HTML）。 */
    public final String rawText;
    /** 该行内出现的全部链接（Source、Loader、报告等），按出现顺序去重。 */
    public final List<Link> links;

    Scheme(String id, String brand, String brandName, String section, String kind,
           String device, String model, String status, String statusGroup,
           String buildKernel, String loader, String loaderUrl, String sourceUrl,
           String rawText, List<Link> links) {
        this.id = nz(id);
        this.brand = nz(brand);
        this.brandName = nz(brandName);
        this.section = nz(section);
        this.kind = nz(kind);
        this.device = nz(device);
        this.model = nz(model);
        this.status = nz(status);
        this.statusGroup = nz(statusGroup);
        this.buildKernel = nz(buildKernel);
        this.loader = nz(loader);
        this.loaderUrl = nz(loaderUrl);
        this.sourceUrl = nz(sourceUrl);
        this.rawText = nz(rawText);
        if (links == null || links.isEmpty()) {
            this.links = Collections.emptyList();
        } else {
            this.links = Collections.unmodifiableList(new ArrayList<Link>(links));
        }
    }

    public boolean isProfile() {
        return KIND_PROFILE.equals(kind);
    }

    /** 搜索/展示用的单行摘要；不替代 rawText。 */
    public String title() {
        if (model.length() == 0) return device;
        return device.length() == 0 ? model : device + " · " + model;
    }

    /**
     * 把状态原文归组：
     * 实测/验证/社区报告 -> hardware；Experimental -> experimental；
     * Upstream profile / Unverified candidate -> profile；Not supported -> unsupported。
     */
    public static String groupOfStatus(String status) {
        String s = status == null ? "" : status.trim().toLowerCase(Locale.ROOT);
        if (s.length() == 0) return GROUP_UNKNOWN;
        if (s.contains("not supported") || s.contains("不支持")) return GROUP_UNSUPPORTED;
        if (s.contains("experimental") || s.contains("实验")) return GROUP_EXPERIMENTAL;
        if (s.contains("upstream") || s.contains("unverified") || s.contains("candidate")
                || s.contains("profile") || s.contains("上游") || s.contains("候选")) {
            return GROUP_PROFILE;
        }
        if (s.contains("tested") || s.contains("verified") || s.contains("reported")
                || s.contains("实测") || s.contains("验证") || s.contains("报告")) {
            return GROUP_HARDWARE;
        }
        return GROUP_UNKNOWN;
    }

    /** 搜索/日志友好摘要。 */
    @Override
    public String toString() {
        return "Scheme{" + brand + " " + device
                + (model.length() == 0 ? "" : " / " + model)
                + " [" + status + "] loader=" + loader + "}";
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
