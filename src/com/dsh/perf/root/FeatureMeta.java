package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 功能模块的声明式元数据。新功能只需要注册一个 FeaturePlugin 并声明这些字段，
 * 首页/引擎中心只读取元数据，不再为每个功能单独堆布局。
 */
final class FeatureMeta {
    /** 风险分级从低到高；写系统能力必须声明完整的安全字段。 */
    enum Risk {
        READ_ONLY(0, "只读", "Read only"),
        TEMP_ROOT(1, "临时提权", "Temporary root"),
        SYSTEM_WRITE(2, "系统修改", "System change"),
        EXPERIMENTAL(3, "实验性", "Experimental");

        final int level;
        final String zh;
        final String en;

        Risk(int level, String zh, String en) {
            this.level = level;
            this.zh = zh;
            this.en = en;
        }

        String label(boolean english) {
            return english ? en : zh;
        }
    }

    final String id;
    final String titleZh;
    final String titleEn;
    final String summaryZh;
    final String summaryEn;
    final String glyph;
    final String categoryZh;
    final String categoryEn;
    final Risk risk;
    final boolean requiresRoot;
    final boolean pinnable;
    final boolean experimental;
    final boolean authorizationRequired;
    final boolean snapshotRequired;
    final boolean verifyRequired;
    final boolean rollbackRequired;
    final List<String> permissions;
    final List<String> dependencies;
    final int order;

    private FeatureMeta(Builder b) {
        id = b.id;
        titleZh = b.titleZh;
        titleEn = b.titleEn;
        summaryZh = b.summaryZh;
        summaryEn = b.summaryEn;
        glyph = b.glyph;
        categoryZh = b.categoryZh;
        categoryEn = b.categoryEn;
        risk = b.risk;
        requiresRoot = b.requiresRoot;
        pinnable = b.pinnable;
        experimental = b.experimental || b.risk == Risk.EXPERIMENTAL;
        authorizationRequired = b.authorizationRequired;
        boolean write = b.risk == Risk.SYSTEM_WRITE || b.risk == Risk.EXPERIMENTAL;
        snapshotRequired = b.snapshotRequired || write;
        verifyRequired = b.verifyRequired || write;
        rollbackRequired = b.rollbackRequired || write;
        permissions = Collections.unmodifiableList(new ArrayList<String>(b.permissions));
        dependencies = Collections.unmodifiableList(new ArrayList<String>(b.dependencies));
        order = b.order;
    }

    String title(boolean english) {
        if (english && titleEn != null && titleEn.length() > 0) return titleEn;
        return titleZh;
    }

    String summary(boolean english) {
        if (english && summaryEn != null && summaryEn.length() > 0) return summaryEn;
        return summaryZh;
    }

    String category(boolean english) {
        if (english && categoryEn != null && categoryEn.length() > 0) return categoryEn;
        return categoryZh;
    }

    boolean writesSystem() {
        return risk == Risk.SYSTEM_WRITE || risk == Risk.EXPERIMENTAL;
    }

    static Builder builder(String id, String titleZh, String titleEn) {
        return new Builder(id, titleZh, titleEn);
    }

    static final class Builder {
        private final String id, titleZh, titleEn;
        private String summaryZh = "", summaryEn = "", glyph = "◇";
        private String categoryZh = "其他", categoryEn = "Other";
        private Risk risk = Risk.READ_ONLY;
        private boolean requiresRoot, pinnable, experimental, authorizationRequired;
        private boolean snapshotRequired, verifyRequired, rollbackRequired;
        private List<String> permissions = new ArrayList<String>();
        private List<String> dependencies = new ArrayList<String>();
        private int order = 1000;

        private Builder(String id, String titleZh, String titleEn) {
            this.id = id == null ? "" : id.trim();
            this.titleZh = titleZh == null ? "" : titleZh.trim();
            this.titleEn = titleEn == null ? "" : titleEn.trim();
        }

        Builder summary(String zh, String en) {
            this.summaryZh = zh == null ? "" : zh;
            this.summaryEn = en == null ? "" : en;
            return this;
        }

        Builder glyph(String glyph) { this.glyph = glyph == null ? "◇" : glyph; return this; }

        Builder category(String zh, String en) {
            this.categoryZh = zh == null ? "其他" : zh;
            this.categoryEn = en == null ? "Other" : en;
            return this;
        }

        Builder risk(Risk risk) { this.risk = risk == null ? Risk.READ_ONLY : risk; return this; }

        Builder requiresRoot(boolean on) { this.requiresRoot = on; return this; }

        Builder pinnable(boolean on) { this.pinnable = on; return this; }

        Builder experimental(boolean on) { this.experimental = on; return this; }

        Builder authorizationRequired(boolean on) { this.authorizationRequired = on; return this; }

        Builder permissions(String... values) {
            if (values != null) for (String v : values) if (v != null && v.trim().length() > 0) permissions.add(v.trim());
            return this;
        }

        Builder dependencies(String... values) {
            if (values != null) for (String v : values) if (v != null && v.trim().length() > 0) dependencies.add(v.trim());
            return this;
        }

        Builder safety(boolean snapshot, boolean verify, boolean rollback) {
            this.snapshotRequired = snapshot;
            this.verifyRequired = verify;
            this.rollbackRequired = rollback;
            return this;
        }

        Builder order(int order) { this.order = order; return this; }

        FeatureMeta build() { return new FeatureMeta(this); }
    }
}
