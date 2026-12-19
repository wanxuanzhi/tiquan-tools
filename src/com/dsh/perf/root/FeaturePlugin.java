package com.dsh.perf.root;

import android.content.Context;
import android.content.Intent;

import java.util.List;

/**
 * 新功能统一注册接口。open() 只负责进入功能/打开面板，不隐式执行写操作；
 * 写操作由功能内部复用 SlideConfirmDialog 与自己的快照/回滚逻辑。
 */
interface FeaturePlugin {
    FeatureMeta meta();

    /** 例如 Root 是否可用、依赖模块是否安装。不可用仍会在列表中出现并标注原因。 */
    boolean available(Context context);

    /** 进入功能面板。允许抛异常，由统一入口转成可读错误。 */
    void open(Context context) throws Exception;

    /** 可选：轻量双列数据，供统一抽屉渲染。 */
    default FeatureData data(Context context) {
        return FeatureData.empty();
    }

    /** 可选：供功能面板使用的实时指标键。 */
    default List<String> metricKeys() {
        return java.util.Collections.emptyList();
    }

    /** 纯开关型功能；默认不是。 */
    default boolean toggleable() {
        return false;
    }

    default boolean isOn(Context context) {
        return false;
    }

    default void setOn(Context context, boolean on) throws Exception {
        throw new UnsupportedOperationException("feature is not toggleable");
    }

    /** 可选：通知栏 Quick Tile 的直达 Intent；没有时磁贴只打开控制台。 */
    default Intent tileIntent(Context context) {
        return null;
    }

    /** 可选：注册表里的启用/停用开关变化后，同步服务或后台任务。 */
    default void onEnabledChanged(Context context, boolean enabled) {}
}
