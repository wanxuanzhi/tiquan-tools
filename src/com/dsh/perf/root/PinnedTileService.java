package com.dsh.perf.root;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 系统快捷设置里的“提权控制中心”磁贴：显示 Root 概要、CPU 当前频率与最高温度，
 * 点击打开 QuickCenterActivity 毛玻璃小面板。磁贴只负责导航，写入仍由目标页的滑动确认完成。
 * 兼容 android-23 编译 SDK：Tile/TileService 通过 tools/stubs 的编译桩解析，运行时使用系统真实类。
 */
public class PinnedTileService extends TileService {
    private final List<MetricBus.Token> tokens = new ArrayList<MetricBus.Token>();
    private volatile boolean listening = false;
    private volatile String cpu = "";
    private volatile String temp = "";
    private volatile String rootShort = "";
    private static volatile long rootAt = 0L;
    private static volatile String rootCache = "";

    @Override
    public void onStartListening() {
        super.onStartListening();
        listening = true;
        MetricBus.install(this);
        closeTokens();
        tokens.add(MetricBus.subscribe(MetricBus.CPU_FREQ, new MetricBus.Listener() {
            public void onMetric(String key, String value) {
                cpu = value == null ? "" : value;
                updateTile();
            }
        }));
        tokens.add(MetricBus.subscribe(MetricBus.THERMAL_MAX, new MetricBus.Listener() {
            public void onMetric(String key, String value) {
                temp = value == null ? "" : value;
                updateTile();
            }
        }));
        refreshRootAsync();
        updateTile();
    }

    @Override
    public void onStopListening() {
        listening = false;
        closeTokens();
        super.onStopListening();
    }

    private void closeTokens() {
        for (MetricBus.Token t : tokens) if (t != null) t.close();
        tokens.clear();
    }

    @Override
    public void onClick() {
        super.onClick();
        if (!AppIntegrity.isOfficial(this)) return;
        launch(new Intent(this, QuickCenterActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
    }

    private void refreshRootAsync() {
        final long now = System.currentTimeMillis();
        if (now - rootAt < 30000L && rootCache.length() > 0) {
            rootShort = rootCache;
            updateTile();
            return;
        }
        new Thread(new Runnable() {
            public void run() {
                String shortText = "";
                try {
                    RootStatusCenter.Snapshot s = RootStatusCenter.collect(PinnedTileService.this);
                    shortText = s == null || s.rootShort == null ? "" : s.rootShort;
                } catch (Throwable ignored) {}
                if (shortText.length() > 0) {
                    rootCache = shortText;
                    rootAt = System.currentTimeMillis();
                    rootShort = shortText;
                    updateTile();
                }
            }
        }, "tile-root").start();
    }

    private void updateTile() {
        if (!listening) return;
        try {
            Tile tile = getQsTile();
            if (tile == null) return;
            boolean en = I18n.english(this);
            String root = rootShort.length() == 0 ? "R…" : shortRoot(rootShort, en);
            String c = shortFreq(cpu);
            String t = shortTemp(temp);
            StringBuilder label = new StringBuilder(root);
            if (c.length() > 0) label.append(' ').append(c);
            if (t.length() > 0) label.append(' ').append(t);
            tile.setLabel(label.toString());
            tile.setState(rootShort.indexOf("无") >= 0 || rootShort.length() == 0
                    ? Tile.STATE_INACTIVE : Tile.STATE_ACTIVE);
            if (Build.VERSION.SDK_INT >= 29) {
                try {
                    tile.setSubtitle(en ? "Tap for quick controls" : "点击打开快捷控制");
                    tile.setContentDescription(label + (en ? ", open quick controls" : "，打开快捷控制"));
                } catch (Throwable ignored) {}
            }
            tile.updateTile();
        } catch (Throwable ignored) {}
    }

    private static String shortRoot(String value, boolean en) {
        if (value.indexOf("临时") >= 0) return en ? "R tmp" : "R临时";
        if (value.indexOf("无") >= 0) return en ? "R×" : "R×";
        if (value.indexOf("Root") >= 0) return "R✓";
        return "R?";
    }

    private static String shortFreq(String value) {
        if (value == null) return "";
        value = value.trim();
        if (value.length() == 0 || "—".equals(value)) return "";
        if (value.endsWith(" GHz")) {
            String n = value.substring(0, value.length() - 4).trim();
            return trimDecimal(n) + "G";
        }
        if (value.endsWith(" MHz")) {
            String n = value.substring(0, value.length() - 4).trim();
            return trimDecimal(n) + "M";
        }
        return value;
    }

    private static String shortTemp(String value) {
        if (value == null) return "";
        value = value.trim();
        if (value.length() == 0 || "—".equals(value)) return "";
        value = value.replace("°C", "°");
        if (value.endsWith(".0°")) return value.substring(0, value.length() - 3) + "°";
        return value;
    }

    private static String trimDecimal(String value) {
        if (value.endsWith(".0")) return value.substring(0, value.length() - 2);
        if (value.matches("\\d+\\.\\d")) return value.substring(0, value.length() - 1);
        return value;
    }

    private void launch(Intent target) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                PendingIntent pi = PendingIntent.getActivity(this, 0, target,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                TileService.class.getMethod("startActivityAndCollapse", PendingIntent.class)
                        .invoke(this, pi);
                return;
            }
            TileService.class.getMethod("startActivityAndCollapse", Intent.class)
                    .invoke(this, target);
        } catch (Throwable t) {
            try { startActivity(target); } catch (Throwable ignored) {}
        }
    }
}
