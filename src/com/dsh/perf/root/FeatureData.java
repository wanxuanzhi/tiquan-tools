package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 动态抽屉统一使用的数据快照：双列指标 + 原始数据。 */
final class FeatureData {
    static final class Row {
        final String label;
        final String value;
        final boolean warn;

        Row(String label, String value, boolean warn) {
            this.label = label == null ? "" : label;
            this.value = value == null ? "" : value;
            this.warn = warn;
        }
    }

    final List<Row> rows;
    final String raw;

    FeatureData(List<Row> rows, String raw) {
        List<Row> copy = new ArrayList<Row>();
        if (rows != null) for (Row r : rows) if (r != null) copy.add(r);
        this.rows = Collections.unmodifiableList(copy);
        this.raw = raw == null ? "" : raw;
    }

    static FeatureData empty() {
        return new FeatureData(Collections.<Row>emptyList(), "");
    }
}
