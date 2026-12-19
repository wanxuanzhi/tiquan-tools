package com.dsh.perf.root;

import android.Manifest;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.display.DisplayManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Size;
import android.util.SizeF;
import android.view.Display;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileFilter;
import java.io.FileInputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * 工具箱的只读设备信息逻辑。所有信息来自标准 Android API、标准 sysfs/procfs 或
 * 本应用已有的 RootBridge 回退；不使用厂商私有 API，不假设系统品牌。
 *
 * 约定：
 * - 两个无参方法和六个带 Context 的方法都不会抛出未处理异常；失败时返回带原因的
 *   中文“不可用”说明行，成功时返回可直接展示/复制的中文文本行。
 * - 不申请权限，不初始化 Shizuku；RootBridge 未授权时由它自己失败即可。
 */
public final class DeviceTools {
    private static final int MAX_PROC_OUTPUT = 1024 * 1024;
    private static final String[] BUILD_PROP_FILES = {
            "/system/build.prop",
            "/vendor/build.prop",
            "/product/build.prop",
            "/system_ext/build.prop",
            "/odm/etc/build.prop"
    };
    /** 只读遍历热区；退出码/超时由 RootBridge 返回。 */
    private static final String ROOT_THERMAL_CMD =
            "for z in /sys/class/thermal/thermal_zone*; do "
                    + "[ -d \"$z\" ] || continue; "
                    + "t=$(cat \"$z/type\" 2>/dev/null); "
                    + "v=$(cat \"$z/temp\" 2>/dev/null); "
                    + "[ -n \"$v\" ] && printf '%s\\t%s\\t%s\\n' \"${z##*/}\" \"${t:-${z##*/}}\" \"$v\"; "
                    + "done";

    private DeviceTools() {}

    // ------------------------------------------------------------------
    // 公开读取入口
    // ------------------------------------------------------------------

    /** 全量系统属性，按 key 排序；getprop 失败时回退到标准 build.prop 路径。 */
    public static List<String> systemProperties() {
        try {
            PropertyDump dump = loadProperties();
            List<String> out = new ArrayList<String>();
            if (dump.props.isEmpty()) {
                out.add("系统属性：不可用（" + dump.error + "）");
                return out;
            }
            out.add("系统属性（来源：" + dump.source + "，共 " + dump.props.size()
                    + " 项，按 key 排序）");
            if (dump.error.length() > 0) {
                out.add("说明：getprop 调用未完全成功，已回退到不依赖私有 API 的读取方式（"
                        + dump.error + "）");
            }
            out.addAll(formatPropertyLines(dump.props));
            return out;
        } catch (Throwable t) {
            return unavailable("系统属性", t);
        }
    }

    /** 电池：粘性广播 + BatteryManager 标准属性。 */
    public static List<String> battery(Context c) {
        try {
            List<String> out = new ArrayList<String>();
            if (c == null) {
                out.add("电池：不可用（Context 为空）");
                return out;
            }
            Intent intent = null;
            String intentError = "";
            try {
                intent = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (intent == null) intentError = "未收到粘性广播";
            } catch (Throwable t) {
                intentError = "粘性广播读取失败：" + errorText(t);
            }
            BatteryManager bm = null;
            String bmError = "";
            try {
                bm = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
                if (bm == null) bmError = "BatteryManager 为空";
            } catch (Throwable t) {
                bmError = "BatteryManager 获取失败：" + errorText(t);
            }
            if (intent == null && bm == null) {
                out.add("电池：不可用（" + intentError + "；" + bmError + "）");
                return out;
            }
            String source;
            if (intent != null && bm != null) {
                source = "ACTION_BATTERY_CHANGED 粘性广播 + BatteryManager";
            } else if (intent != null) {
                source = "ACTION_BATTERY_CHANGED 粘性广播（BatteryManager：" + bmError + "）";
            } else {
                source = "BatteryManager（" + intentError + "）";
            }
            out.add("电池（来源：" + source + "）");
            boolean anyValue = false;

            Integer capacity = batteryProperty(bm, BatteryManager.BATTERY_PROPERTY_CAPACITY);
            boolean capacityValid = capacity != null && capacity.intValue() >= 0
                    && capacity.intValue() <= 100;

            // level / scale
            if (intent != null) {
                int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, Integer.MIN_VALUE);
                int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, Integer.MIN_VALUE);
                if (level >= 0 && scale > 0) {
                    int pct = Math.round(level * 100f / scale);
                    if (pct < 0) pct = 0;
                    if (pct > 100) pct = 100;
                    out.add("电量：" + pct + "%（level=" + level + "，scale=" + scale + "）");
                    anyValue = true;
                } else if (capacityValid) {
                    out.add("电量：" + capacity.intValue()
                            + "%（广播未提供 level/scale，使用 BatteryManager capacity 属性）");
                    anyValue = true;
                } else {
                    out.add("电量：不可用（广播未提供有效的 level/scale）");
                }
            } else if (capacityValid) {
                out.add("电量：" + capacity.intValue()
                        + "%（BatteryManager capacity 属性；" + intentError + "）");
                anyValue = true;
            } else {
                out.add("电量：不可用（" + intentError + "）");
            }

            // capacity property
            if (capacityValid) {
                out.add("容量读数（BatteryManager capacity 属性）：" + capacity.intValue() + "%");
                anyValue = true;
            } else if (capacity != null) {
                out.add("容量读数（BatteryManager capacity 属性）：不可用（返回异常值 "
                        + capacity.intValue() + "）");
            } else {
                out.add("容量读数（BatteryManager capacity 属性）：不可用（设备未提供）");
            }

            // status
            if (intent != null) {
                int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, Integer.MIN_VALUE);
                if (status == Integer.MIN_VALUE) {
                    out.add("充电状态：不可用（广播未提供）");
                } else {
                    out.add("充电状态：" + batteryStatusText(status) + "（status=" + status + "）");
                    anyValue = true;
                }
            } else {
                out.add("充电状态：不可用（" + intentError + "）");
            }

            // health
            if (intent != null) {
                int health = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, Integer.MIN_VALUE);
                if (health == Integer.MIN_VALUE) {
                    out.add("电池健康：不可用（广播未提供）");
                } else {
                    out.add("电池健康：" + batteryHealthText(health) + "（health=" + health + "）");
                    anyValue = true;
                }
            } else {
                out.add("电池健康：不可用（" + intentError + "）");
            }

            // voltage
            if (intent != null) {
                int voltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, Integer.MIN_VALUE);
                if (voltage > 0) {
                    out.add("电压：" + String.format(Locale.US, "%.3f V", voltage / 1000.0)
                            + "（广播原始值 " + voltage + " mV）");
                    anyValue = true;
                } else {
                    out.add("电压：不可用（广播未提供）");
                }
            } else {
                out.add("电压：不可用（" + intentError + "）");
            }

            // temperature
            if (intent != null) {
                int temp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                if (temp != Integer.MIN_VALUE) {
                    out.add("温度：" + String.format(Locale.US, "%.1f°C", temp / 10.0)
                            + "（广播原始值 " + temp + "，单位 0.1°C）");
                    anyValue = true;
                } else {
                    out.add("温度：不可用（广播未提供）");
                }
            } else {
                out.add("温度：不可用（" + intentError + "）");
            }

            // technology
            if (intent != null) {
                String tech = null;
                try {
                    tech = intent.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY);
                } catch (Throwable ignored) {}
                if (tech != null && tech.trim().length() > 0) {
                    out.add("电池技术：" + oneLine(tech));
                    anyValue = true;
                } else {
                    out.add("电池技术：不可用（广播未提供）");
                }
            } else {
                out.add("电池技术：不可用（" + intentError + "）");
            }

            // plugged
            if (intent != null) {
                int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, Integer.MIN_VALUE);
                if (plugged == Integer.MIN_VALUE) {
                    out.add("外接电源：不可用（广播未提供）");
                } else {
                    out.add("外接电源：" + pluggedText(plugged) + "（plugged=" + plugged + "）");
                    anyValue = true;
                }
            } else {
                out.add("外接电源：不可用（" + intentError + "）");
            }

            // present
            if (intent != null) {
                try {
                    if (intent.hasExtra(BatteryManager.EXTRA_PRESENT)) {
                        boolean present = intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, false);
                        out.add("电池在位：" + (present ? "是" : "否") + "（present="
                                + (present ? 1 : 0) + "）");
                        anyValue = true;
                    } else {
                        out.add("电池在位：不可用（广播未提供）");
                    }
                } catch (Throwable t) {
                    out.add("电池在位：不可用（" + errorText(t) + "）");
                }
            } else {
                out.add("电池在位：不可用（" + intentError + "）");
            }

            // charge counter
            Integer charge = batteryProperty(bm, BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
            if (charge != null && charge.intValue() >= 0) {
                out.add("充电计数器：" + String.format(Locale.US, "%.1f mAh", charge.intValue() / 1000.0)
                        + "（BatteryManager charge counter 属性，原始 " + charge.intValue() + " µAh）");
                anyValue = true;
            } else if (charge != null) {
                out.add("充电计数器：不可用（BatteryManager 返回异常值 " + charge.intValue() + "）");
            } else {
                out.add("充电计数器：不可用（BatteryManager 未提供）");
            }

            // current now
            Integer current = batteryProperty(bm, BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
            if (current != null) {
                out.add("瞬时电流：" + String.format(Locale.US, "%.1f mA", current.intValue() / 1000.0)
                        + "（BatteryManager current now 属性，原始 " + current.intValue()
                        + " µA；正值=充电，负值=放电）");
                anyValue = true;
            } else {
                out.add("瞬时电流：不可用（BatteryManager 未提供）");
            }

            appendCycleCount(out, intent, bm);

            if (!anyValue) {
                out.add("结论：未读取到可用的电池数据（请查看以上各字段原因）");
            }
            return out;
        } catch (Throwable t) {
            return unavailable("电池", t);
        }
    }

    /** 屏幕：DisplayMetrics、当前刷新率、支持模式与 HDR 能力。 */
    public static List<String> display(Context c) {
        try {
            List<String> out = new ArrayList<String>();
            if (c == null) {
                out.add("显示：不可用（Context 为空）");
                return out;
            }
            DisplayManager dm = null;
            String dmError = "";
            try {
                dm = (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE);
                if (dm == null) dmError = "DisplayManager 为空";
            } catch (Throwable t) {
                dmError = "DisplayManager 获取失败：" + errorText(t);
            }
            Display d = null;
            if (dm != null) {
                try {
                    d = dm.getDisplay(Display.DEFAULT_DISPLAY);
                    if (d == null) dmError = "默认显示为空";
                } catch (Throwable t) {
                    dmError = "默认显示获取失败：" + errorText(t);
                }
            }
            DisplayMetrics real = null;
            if (d != null) {
                try {
                    DisplayMetrics m = new DisplayMetrics();
                    d.getRealMetrics(m);
                    real = m;
                } catch (Throwable t) {
                    dmError = "getRealMetrics 失败：" + errorText(t);
                }
            }
            DisplayMetrics current = null;
            if (d != null) {
                try {
                    DisplayMetrics m = new DisplayMetrics();
                    d.getMetrics(m);
                    current = m;
                } catch (Throwable t) {
                    if (dmError.length() == 0) dmError = "getMetrics 失败：" + errorText(t);
                }
            }
            DisplayMetrics app = null;
            try {
                app = c.getResources().getDisplayMetrics();
            } catch (Throwable t) {
                if (dmError.length() == 0) dmError = "应用 DisplayMetrics 获取失败：" + errorText(t);
            }
            DisplayMetrics primary = real != null ? real : (app != null ? app : current);

            out.add("显示信息");
            if (real != null) {
                out.add("物理/全屏分辨率：" + real.widthPixels + "×" + real.heightPixels
                        + "（Display.getRealMetrics）");
            }
            if (current != null) {
                out.add("应用可用区域：" + current.widthPixels + "×" + current.heightPixels
                        + "（Display.getMetrics）");
            } else if (app != null) {
                out.add("应用可用区域：" + app.widthPixels + "×" + app.heightPixels
                        + "（Resources.getDisplayMetrics）");
            }
            if (primary != null) {
                out.add("密度：" + densityLine(primary));
            } else {
                out.add("分辨率/密度：不可用（" + (dmError.length() > 0 ? dmError : "未取得显示信息") + "）");
            }
            if (d == null) {
                out.add("刷新率/显示模式/HDR：不可用（"
                        + (dmError.length() > 0 ? dmError : "未取得默认显示") + "）");
                return out;
            }

            float rate = -1f;
            try {
                rate = d.getRefreshRate();
                if (rate > 0f) {
                    out.add("当前刷新率：" + formatFixed(rate, 2) + " Hz");
                } else {
                    out.add("当前刷新率：不可用（返回 " + rate + "）");
                }
            } catch (Throwable t) {
                out.add("当前刷新率：不可用（" + errorText(t) + "）");
            }

            Display.Mode currentMode = null;
            try {
                currentMode = d.getMode();
            } catch (Throwable ignored) {}
            if (currentMode != null) {
                try {
                    out.add("当前显示模式：" + currentMode.getPhysicalWidth() + "×"
                            + currentMode.getPhysicalHeight() + " @ "
                            + formatFixed(currentMode.getRefreshRate(), 2) + " Hz（modeId="
                            + currentMode.getModeId() + "）");
                } catch (Throwable t) {
                    out.add("当前显示模式：不可用（" + errorText(t) + "）");
                }
            }

            try {
                Display.Mode[] modes = d.getSupportedModes();
                if (modes == null || modes.length == 0) {
                    out.add("支持的显示模式：不可用（Display.getSupportedModes 返回空）");
                } else {
                    List<Display.Mode> valid = new ArrayList<Display.Mode>();
                    for (int i = 0; i < modes.length; i++) {
                        if (modes[i] != null) valid.add(modes[i]);
                    }
                    Collections.sort(valid, new Comparator<Display.Mode>() {
                        public int compare(Display.Mode a, Display.Mode b) {
                            try {
                                int aw = a.getPhysicalWidth();
                                int bw = b.getPhysicalWidth();
                                if (aw != bw) return aw < bw ? -1 : 1;
                                int ah = a.getPhysicalHeight();
                                int bh = b.getPhysicalHeight();
                                if (ah != bh) return ah < bh ? -1 : 1;
                                float ar = a.getRefreshRate();
                                float br = b.getRefreshRate();
                                if (ar != br) return ar < br ? -1 : 1;
                                int ai = a.getModeId();
                                int bi = b.getModeId();
                                return ai < bi ? -1 : (ai > bi ? 1 : 0);
                            } catch (Throwable t) {
                                return 0;
                            }
                        }
                    });
                    out.add("支持的显示模式（Display.getSupportedModes，共 " + valid.size() + " 个）：");
                    int currentId = -1;
                    if (currentMode != null) {
                        try {
                            currentId = currentMode.getModeId();
                        } catch (Throwable ignored) {}
                    }
                    int shown = 0;
                    final int limit = 60;
                    for (Display.Mode mode : valid) {
                        if (shown >= limit) {
                            out.add("…其余 " + (valid.size() - shown) + " 个模式省略");
                            break;
                        }
                        try {
                            out.add("  " + mode.getPhysicalWidth() + "×" + mode.getPhysicalHeight()
                                    + " @ " + formatFixed(mode.getRefreshRate(), 2) + " Hz"
                                    + (mode.getModeId() == currentId ? "（当前）" : ""));
                            shown++;
                        } catch (Throwable ignored) {}
                    }
                }
            } catch (Throwable t) {
                out.add("支持的显示模式：不可用（" + errorText(t) + "）");
            }

            out.add(hdrLine(d));
            return out;
        } catch (Throwable t) {
            return unavailable("显示", t);
        }
    }

    /** 相机：CameraManager + CameraCharacteristics 的公开元数据。 */
    public static List<String> camera(Context c) {
        try {
            List<String> out = new ArrayList<String>();
            if (c == null) {
                out.add("相机：不可用（Context 为空）");
                return out;
            }
            boolean granted = false;
            try {
                granted = c.checkSelfPermission(Manifest.permission.CAMERA)
                        == PackageManager.PERMISSION_GRANTED;
            } catch (Throwable ignored) {}
            CameraManager manager = null;
            String managerError = "";
            try {
                manager = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
                if (manager == null) managerError = "CameraManager 为空";
            } catch (Throwable t) {
                managerError = "CameraManager 获取失败：" + errorText(t);
            }
            if (manager == null) {
                out.add("相机：不可用（" + managerError + "）");
                return out;
            }
            String[] ids;
            try {
                ids = manager.getCameraIdList();
            } catch (SecurityException e) {
                out.add("相机：不可用（权限不足：SecurityException，"
                        + (oneLine(e.getMessage()).length() > 0 ? oneLine(e.getMessage()) : "无详细信息")
                        + "；需要 CAMERA 权限）");
                return out;
            } catch (CameraAccessException e) {
                out.add("相机：不可用（CameraAccessException："
                        + (oneLine(e.getMessage()).length() > 0 ? oneLine(e.getMessage()) : "无详细信息") + "）");
                return out;
            } catch (Throwable t) {
                out.add("相机：不可用（" + errorText(t) + "）");
                return out;
            }
            if (ids == null || ids.length == 0) {
                out.add("相机：未发现相机（CameraManager.getCameraIdList 返回空）");
                out.add(cameraPermissionNote(granted));
                return out;
            }
            out.add("相机（来源：CameraManager.getCameraIdList + getCameraCharacteristics，共 "
                    + ids.length + " 个）");
            out.add(cameraPermissionNote(granted));
            for (int i = 0; i < ids.length; i++) {
                String id = ids[i] == null ? "" : ids[i];
                try {
                    CameraCharacteristics ch = manager.getCameraCharacteristics(id);
                    out.add(describeCamera(id, ch));
                } catch (SecurityException e) {
                    out.add("相机 #" + id + "：不可用（SecurityException："
                            + (oneLine(e.getMessage()).length() > 0 ? oneLine(e.getMessage()) : "无详细信息") + "）");
                } catch (CameraAccessException e) {
                    out.add("相机 #" + id + "：不可用（CameraAccessException："
                            + (oneLine(e.getMessage()).length() > 0 ? oneLine(e.getMessage()) : "无详细信息") + "）");
                } catch (Throwable t) {
                    out.add("相机 #" + id + "：不可用（" + errorText(t) + "）");
                }
            }
            return out;
        } catch (Throwable t) {
            return unavailable("相机", t);
        }
    }

    /** 温度：优先直接读 sysfs，失败后可选 RootBridge 回退。 */
    public static List<String> thermal(Context c) {
        try {
            List<String> out = new ArrayList<String>();
            List<ThermalZone> zones = parseThermalDump(readThermalDirect());
            if (!zones.isEmpty()) {
                out.add("温度传感器（来源：直接读取 /sys/class/thermal/thermal_zone*，有效 "
                        + zones.size() + " 个）");
                out.addAll(formatThermalZones(zones));
                return out;
            }
            String directNote = "直接读取无有效热区";
            String rootNote = "未尝试 Root 回退" + (c == null ? "（Context 为空）" : "");
            if (c != null) {
                try {
                    RootBridge.CmdResult r = RootBridge.runRoot(ROOT_THERMAL_CMD, 8000);
                    if (r == null) {
                        rootNote = "Root 通道无返回";
                    } else if (r.timedOut) {
                        rootNote = "Root 通道超时";
                    } else {
                        List<ThermalZone> rz = parseThermalDump(r.out);
                        if (r.ok() && !rz.isEmpty()) {
                            out.add("温度传感器（来源：RootBridge 的 Root 通道，有效 "
                                    + rz.size() + " 个）");
                            out.addAll(formatThermalZones(rz));
                            return out;
                        }
                        if (r.ok()) {
                            rootNote = "Root 通道未读到有效热区";
                        } else {
                            String detail = oneLine(r.out).trim();
                            rootNote = "Root 通道失败（退出码 " + r.code
                                    + (detail.length() > 0 ? "：" + clip(detail, 120) : "") + "）";
                        }
                    }
                } catch (Throwable t) {
                    rootNote = "Root 通道异常（" + errorText(t) + "）";
                }
            }
            out.add("温度传感器：不可用（" + directNote + "；" + rootNote + "）");
            return out;
        } catch (Throwable t) {
            return unavailable("温度传感器", t);
        }
    }

    /** 内存：优先 /proc/meminfo，失败回退 ActivityManager.MemoryInfo。 */
    public static List<String> memory(Context c) {
        try {
            List<String> out = new ArrayList<String>();
            TextResult mem = readText("/proc/meminfo", 256 * 1024);
            Map<String, Long> kb = null;
            String parseError = "";
            if (mem.ok()) {
                kb = parseMeminfoKb(mem.text);
                if (kb.isEmpty()) parseError = "/proc/meminfo 中未解析到有效内存项";
            } else {
                parseError = "/proc/meminfo 读取失败：" + mem.error;
            }
            long totalKb = kb == null ? -1L : mapLong(kb, "MemTotal", -1L);
            if (totalKb > 0) {
                long availKb = mapLong(kb, "MemAvailable", -1L);
                boolean approx = false;
                if (availKb < 0) {
                    long free = mapLong(kb, "MemFree", -1L);
                    if (free >= 0) {
                        long buffers = mapLong(kb, "Buffers", 0L);
                        long cached = mapLong(kb, "Cached", 0L);
                        availKb = free + Math.max(0L, buffers) + Math.max(0L, cached);
                        approx = true;
                    }
                }
                out.add("内存（来源：/proc/meminfo）");
                out.add("总内存：" + formatBytes(totalKb * 1024L) + "（MemTotal="
                        + totalKb + " kB）");
                if (availKb >= 0) {
                    out.add("可用内存：" + formatBytes(availKb * 1024L) + "（"
                            + (approx ? "近似：MemFree+Buffers+Cached" : "MemAvailable") + "="
                            + availKb + " kB）");
                    out.add("已用内存：" + formatBytes(Math.max(0L, totalKb - availKb) * 1024L)
                            + "（总量-可用）");
                } else {
                    out.add("可用内存：不可用（/proc/meminfo 缺少 MemAvailable/MemFree）");
                }
                StringBuilder details = new StringBuilder("关键明细：");
                appendKb(details, kb, "MemFree");
                appendKb(details, kb, "Buffers");
                appendKb(details, kb, "Cached");
                appendKb(details, kb, "SwapTotal");
                appendKb(details, kb, "SwapFree");
                if (details.length() > "关键明细：".length()) out.add(details.toString());
                return out;
            }

            String amError = "Context 为空";
            if (c != null) {
                try {
                    ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
                    if (am != null) {
                        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                        am.getMemoryInfo(mi);
                        if (mi.totalMem > 0) {
                            out.add("内存（来源：ActivityManager.MemoryInfo）");
                            out.add("总内存：" + formatBytes(mi.totalMem) + "（totalMem="
                                    + mi.totalMem + " 字节）");
                            out.add("可用内存：" + formatBytes(mi.availMem) + "（availMem="
                                    + mi.availMem + " 字节）");
                            out.add("已用内存：" + formatBytes(Math.max(0L, mi.totalMem - mi.availMem))
                                    + "（总量-可用）");
                            out.add("低内存标记：" + (mi.lowMemory ? "是" : "否") + "；阈值 "
                                    + formatBytes(mi.threshold) + "（lowMemory/threshold）");
                            return out;
                        }
                        amError = "MemoryInfo.totalMem 无效（" + mi.totalMem + "）";
                    } else {
                        amError = "ActivityManager 为空";
                    }
                } catch (Throwable t) {
                    amError = "ActivityManager 读取失败：" + errorText(t);
                }
            }
            out.add("内存：不可用（/proc/meminfo："
                    + (parseError.length() > 0 ? parseError : "缺少有效的 MemTotal")
                    + "；" + amError + "）");
            return out;
        } catch (Throwable t) {
            return unavailable("内存", t);
        }
    }

    /** 存储：StatFs 读取内部数据分区与共享存储。 */
    public static List<String> storage(Context c) {
        try {
            List<String> lines = new ArrayList<String>();
            List<String> errors = new ArrayList<String>();
            File dataDir = null;
            try {
                dataDir = Environment.getDataDirectory();
            } catch (Throwable t) {
                errors.add("/data 路径：" + errorText(t));
            }
            if (dataDir == null && c != null) {
                try {
                    dataDir = c.getFilesDir();
                } catch (Throwable t) {
                    errors.add("应用数据目录：" + errorText(t));
                }
            }
            if (dataDir != null) {
                try {
                    lines.add(statFsLine("内部数据分区", dataDir));
                } catch (Throwable t) {
                    errors.add("内部数据分区：" + errorText(t));
                }
            } else {
                errors.add("内部数据分区：路径不可用");
            }
            File extDir = null;
            String state = "";
            try {
                extDir = Environment.getExternalStorageDirectory();
                state = Environment.getExternalStorageState();
            } catch (Throwable t) {
                errors.add("共享存储路径：" + errorText(t));
            }
            if (extDir != null) {
                try {
                    String line = statFsLine("共享存储", extDir);
                    if (state.length() > 0 && !Environment.MEDIA_MOUNTED.equals(state)) {
                        line += "（挂载状态：" + state + "）";
                    }
                    lines.add(line);
                } catch (Throwable t) {
                    errors.add("共享存储：" + errorText(t));
                }
            }
            List<String> out = new ArrayList<String>();
            if (lines.isEmpty()) {
                out.add("存储：不可用（" + join(errors, "；") + "）");
                return out;
            }
            out.add("存储（来源：android.os.StatFs）");
            out.addAll(lines);
            if (!errors.isEmpty()) out.add("部分不可用：" + join(errors, "；"));
            return out;
        } catch (Throwable t) {
            return unavailable("存储", t);
        }
    }

    /** 启动信息：启动原因、uptime、Build 信息与开机次数。 */
    public static List<String> bootInfo(Context c) {
        try {
            List<String> out = new ArrayList<String>();
            out.add("启动信息");
            PropertyDump dump = loadProperties();
            String bootReason = dump.props.get("ro.boot.bootreason");
            String sysReason = dump.props.get("sys.boot.reason");
            out.add("ro.boot.bootreason：" + bootReasonLine(bootReason, dump));
            out.add("sys.boot.reason：" + bootReasonLine(sysReason, dump));
            if (dump.props.isEmpty()) {
                out.add("属性来源：不可用（" + dump.error + "）");
            } else {
                out.add("属性来源：" + dump.source
                        + (dump.error.length() > 0 ? "（getprop 未成功：" + dump.error + "）" : ""));
            }
            long elapsed = SystemClock.elapsedRealtime();
            long awake = SystemClock.uptimeMillis();
            long now = System.currentTimeMillis();
            out.add("已开机时长（含休眠）：" + formatDuration(elapsed)
                    + "（SystemClock.elapsedRealtime=" + elapsed + " ms）");
            out.add("系统运行时（不含休眠）：" + formatDuration(awake)
                    + "（SystemClock.uptimeMillis=" + awake + " ms）");
            out.add("预计开机时间：" + formatDateTime(now - elapsed)
                    + "（当前时间-已开机时长，受用户调整系统时间影响）");
            if (c != null) {
                try {
                    int count = Settings.Global.getInt(c.getContentResolver(), "boot_count", -1);
                    if (count >= 0) {
                        out.add("开机次数：" + count + "（来源：Settings.Global「boot_count」）");
                    } else {
                        out.add("开机次数：不可用（系统未提供）");
                    }
                } catch (Throwable t) {
                    out.add("开机次数：不可用（" + errorText(t) + "）");
                }
            } else {
                out.add("开机次数：不可用（Context 为空）");
            }

            out.add("Build 信息：");
            addBuildLine(out, "厂商/品牌", nz(Build.MANUFACTURER) + " / " + nz(Build.BRAND));
            addBuildLine(out, "型号", nz(Build.MODEL));
            addBuildLine(out, "设备/产品", nz(Build.DEVICE) + " / " + nz(Build.PRODUCT));
            addBuildLine(out, "硬件/主板", nz(Build.HARDWARE) + " / " + nz(Build.BOARD));
            addBuildLine(out, "Android 版本", nz(Build.VERSION.RELEASE) + "（API "
                    + Build.VERSION.SDK_INT + "）");
            addBuildLine(out, "安全补丁", nz(Build.VERSION.SECURITY_PATCH));
            addBuildLine(out, "基础系统", nz(Build.VERSION.BASE_OS));
            addBuildLine(out, "构建指纹", nz(Build.FINGERPRINT));
            addBuildLine(out, "显示版本/构建 ID", nz(Build.DISPLAY) + " / " + nz(Build.ID));
            addBuildLine(out, "增量版本", nz(Build.VERSION.INCREMENTAL));
            addBuildLine(out, "构建类型/标签", nz(Build.TYPE) + " / " + nz(Build.TAGS));
            addBuildLine(out, "构建时间", formatDateTime(Build.TIME) + "（原始 " + Build.TIME + " ms）");
            addBuildLine(out, "ABI", join(Build.SUPPORTED_ABIS, ", "));
            addBuildLine(out, "64 位 ABI", join(Build.SUPPORTED_64_BIT_ABIS, ", "));
            addBuildLine(out, "Bootloader", nz(Build.BOOTLOADER));

            TextResult kernel = readText("/proc/version", 4096);
            if (kernel.ok()) {
                String k = firstLine(kernel.text).trim();
                out.add("内核：" + (k.length() > 0 ? k : "不可用（/proc/version 为空）"));
            } else {
                out.add("内核：不可用（" + kernel.error + "）");
            }
            return out;
        } catch (Throwable t) {
            return unavailable("启动信息", t);
        }
    }

    // ------------------------------------------------------------------
    // 可主机测试的解析/格式化辅助
    // ------------------------------------------------------------------

    /** 解析 `[key]: [value]` 格式的 getprop 全量输出，按 key 排序。 */
    static SortedMap<String, String> parseGetprop(String raw) {
        SortedMap<String, String> out = new TreeMap<String, String>();
        if (raw == null) return out;
        String[] lines = raw.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line == null) continue;
            line = line.trim();
            if (line.length() < 5 || line.charAt(0) != '[') continue;
            if (line.charAt(line.length() - 1) != ']') continue;
            int sep = line.indexOf("]: [");
            if (sep <= 1) continue;
            String key = line.substring(1, sep).trim();
            if (key.length() == 0) continue;
            out.put(key, line.substring(sep + 4, line.length() - 1));
        }
        return out;
    }

    /** 解析 build.prop 的 key=value 行（回退路径用）。 */
    static SortedMap<String, String> parsePropertyFile(String raw) {
        SortedMap<String, String> out = new TreeMap<String, String>();
        if (raw == null) return out;
        String[] lines = raw.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line == null) continue;
            line = line.trim();
            if (line.length() == 0 || line.charAt(0) == '#') continue;
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String key = line.substring(0, eq).trim();
            if (key.length() == 0) continue;
            out.put(key, line.substring(eq + 1).trim());
        }
        return out;
    }

    /** 属性 map 转排好序的 key=value 行。 */
    static List<String> formatPropertyLines(Map<String, String> props) {
        List<String> out = new ArrayList<String>();
        if (props == null || props.isEmpty()) return out;
        SortedMap<String, String> sorted = new TreeMap<String, String>(props);
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            if (entry.getKey() == null) continue;
            out.add(entry.getKey() + "="
                    + (entry.getValue() == null ? "" : entry.getValue()));
        }
        return out;
    }

    /** 解析 /proc/meminfo，返回 kB 值（只接受带 kB/MB/GB 单位的项）。 */
    static Map<String, Long> parseMeminfoKb(String raw) {
        Map<String, Long> out = new LinkedHashMap<String, Long>();
        if (raw == null) return out;
        String[] lines = raw.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line == null) continue;
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            String key = line.substring(0, colon).trim();
            String rest = line.substring(colon + 1).trim();
            if (key.length() == 0 || rest.length() == 0) continue;
            String[] parts = rest.split("\\s+");
            if (parts.length < 2) continue;
            long value;
            try {
                value = Long.parseLong(parts[0]);
            } catch (Throwable t) {
                continue;
            }
            String unit = parts[1].toLowerCase(Locale.US);
            long kb;
            if ("kb".equals(unit)) {
                kb = value;
            } else if ("mb".equals(unit)) {
                kb = value * 1024L;
            } else if ("gb".equals(unit)) {
                kb = value * 1024L * 1024L;
            } else {
                continue;
            }
            out.put(key, Long.valueOf(kb));
        }
        return out;
    }

    /** 字节数转可读单位。负数返回“不可用”。 */
    static String formatBytes(long bytes) {
        if (bytes < 0) return "不可用";
        if (bytes < 1024L) return bytes + " B";
        double value = bytes;
        String[] units = {"B", "KiB", "MiB", "GiB", "TiB", "PiB"};
        int unit = 0;
        while (value >= 1024.0 && unit < units.length - 1) {
            value /= 1024.0;
            unit++;
        }
        return String.format(Locale.US, "%.2f %s", value, units[unit]);
    }

    /** 毫秒时长转“X天Y小时Z分W秒”。负数返回“不可用”。 */
    static String formatDuration(long millis) {
        if (millis < 0) return "不可用";
        long totalSec = millis / 1000L;
        long days = totalSec / 86400L;
        long rem = totalSec % 86400L;
        long hours = rem / 3600L;
        rem %= 3600L;
        long minutes = rem / 60L;
        long seconds = rem % 60L;
        StringBuilder sb = new StringBuilder();
        if (days > 0) sb.append(days).append("天");
        if (days > 0 || hours > 0) sb.append(hours).append("小时");
        if (days > 0 || hours > 0 || minutes > 0) sb.append(minutes).append("分");
        sb.append(seconds).append("秒");
        return sb.toString();
    }

    /** 常见 boot reason 值的中文推测；未知值返回“未知”。 */
    static String describeBootReason(String raw) {
        if (raw == null || raw.trim().length() == 0) return "未提供";
        String s = raw.trim().toLowerCase(Locale.US);
        if ("unknown".equals(s)) return "未知";
        if (s.contains("watchdog")) return "看门狗/无响应复位";
        if (s.contains("kernel_panic") || s.contains("panic")) return "内核崩溃";
        if (s.contains("hardware_reset") || s.contains("hw_reset")
                || s.contains("hard_reset")) return "硬件复位";
        if (s.contains("thermal") || s.contains("overheat")) return "温度触发";
        if (s.contains("userrequested") || s.contains("user_requested")
                || s.contains("user_request")) return "用户主动重启";
        if (s.contains("ota")) return "系统更新";
        if (s.contains("recovery")) return "Recovery 模式";
        if (s.contains("fastboot") || s.contains("bootloader")) return "Bootloader/刷机模式";
        if (s.contains("battery") || s.contains("undervoltage")) return "低电量/电压";
        if (s.contains("shutdown")) return "关机流程";
        if ("cold".equals(s)) return "冷启动";
        if ("hard".equals(s)) return "硬重启";
        if ("soft".equals(s) || "warm".equals(s)) return "热重启";
        if (s.contains("reboot")) return "常规重启";
        return "未知";
    }

    static String batteryStatusText(int status) {
        switch (status) {
            case BatteryManager.BATTERY_STATUS_CHARGING:
                return "充电中";
            case BatteryManager.BATTERY_STATUS_DISCHARGING:
                return "放电中";
            case BatteryManager.BATTERY_STATUS_NOT_CHARGING:
                return "未充电";
            case BatteryManager.BATTERY_STATUS_FULL:
                return "已充满";
            case BatteryManager.BATTERY_STATUS_UNKNOWN:
                return "未知";
            default:
                return "未知（status=" + status + "）";
        }
    }

    static String batteryHealthText(int health) {
        switch (health) {
            case BatteryManager.BATTERY_HEALTH_GOOD:
                return "良好";
            case BatteryManager.BATTERY_HEALTH_OVERHEAT:
                return "过热";
            case BatteryManager.BATTERY_HEALTH_DEAD:
                return "损坏";
            case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE:
                return "过压";
            case BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE:
                return "故障";
            case BatteryManager.BATTERY_HEALTH_COLD:
                return "过冷";
            case BatteryManager.BATTERY_HEALTH_UNKNOWN:
                return "未知";
            default:
                return "未知（health=" + health + "）";
        }
    }

    static String pluggedText(int plugged) {
        if (plugged == 0) return "未连接电源";
        StringBuilder sb = new StringBuilder();
        if ((plugged & BatteryManager.BATTERY_PLUGGED_AC) != 0) sb.append("AC 充电器");
        if ((plugged & BatteryManager.BATTERY_PLUGGED_USB) != 0) appendPart(sb, "USB");
        if ((plugged & BatteryManager.BATTERY_PLUGGED_WIRELESS) != 0) appendPart(sb, "无线充电");
        if ((plugged & 8) != 0) appendPart(sb, "底座"); // BATTERY_PLUGGED_DOCK，新系统公开常量值 8
        int known = BatteryManager.BATTERY_PLUGGED_AC | BatteryManager.BATTERY_PLUGGED_USB
                | BatteryManager.BATTERY_PLUGGED_WIRELESS | 8;
        if ((plugged & ~known) != 0 || sb.length() == 0) {
            appendPart(sb, "未知(0x" + Integer.toHexString(plugged) + ")");
        }
        return sb.toString();
    }

    static String cameraFacingText(int facing) {
        switch (facing) {
            case CameraCharacteristics.LENS_FACING_FRONT:
                return "前置";
            case CameraCharacteristics.LENS_FACING_BACK:
                return "后置";
            case CameraCharacteristics.LENS_FACING_EXTERNAL:
                return "外置";
            default:
                return "未知（facing=" + facing + "）";
        }
    }

    static String hdrTypeName(int type) {
        switch (type) {
            case 1:
                return "Dolby Vision";
            case 2:
                return "HDR10";
            case 3:
                return "HLG";
            case 4:
                return "HDR10+";
            default:
                return "未知类型 " + type;
        }
    }

    /** 浮点数组格式化为 `[a, b] unit`；空数组返回“未提供”。 */
    static String formatFloatArray(float[] values, String unit) {
        if (values == null || values.length == 0) return "未提供";
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(formatNumber(values[i], 2));
        }
        sb.append("]");
        if (unit != null) sb.append(unit);
        return sb.toString();
    }

    /** 固定小数位并去掉末尾 0（小数点固定为英文点）。 */
    static String formatNumber(float value, int decimals) {
        if (Float.isNaN(value) || Float.isInfinite(value)) return "未知";
        String s = String.format(Locale.US, "%." + decimals + "f", value);
        int dot = s.indexOf('.');
        if (dot >= 0) {
            int end = s.length();
            while (end > dot + 1 && s.charAt(end - 1) == '0') end--;
            if (end == dot + 1) end = dot;
            s = s.substring(0, end);
        }
        return s;
    }

    static float parseThermalCelsius(String raw) {
        if (raw == null) return -1f;
        double v;
        try {
            v = Double.parseDouble(raw.trim());
        } catch (Throwable t) {
            return -1f;
        }
        if (Double.isNaN(v) || Double.isInfinite(v) || v <= 0.0) return -1f;
        double c;
        if (v >= 1000.0) {
            c = v / 1000.0;      // 毫摄氏度：33500 -> 33.5
        } else if (v > 150.0) {
            c = v / 10.0;        // 十分之一度：330 -> 33.0
        } else {
            c = v;               // 已是摄氏度：32 -> 32.0
        }
        if (c < 1.0 || c > 125.0) return -1f;
        return (float) c;
    }

    /** 解析 `zone\ttype\ttemp` 行，按热区编号排序，过滤无效温度。 */
    static List<ThermalZone> parseThermalDump(String raw) {
        List<ThermalZone> out = new ArrayList<ThermalZone>();
        if (raw == null) return out;
        String[] lines = raw.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line == null) continue;
            line = line.trim();
            if (line.length() == 0) continue;
            String[] parts = line.split("\t");
            String zone;
            String type;
            String value;
            if (parts.length >= 3) {
                zone = parts[0].trim();
                type = parts[1].trim();
                value = parts[2].trim();
            } else if (parts.length == 2) {
                zone = parts[0].trim();
                type = parts[0].trim();
                value = parts[1].trim();
            } else {
                continue;
            }
            if (zone.length() == 0 || value.length() == 0) continue;
            float celsius = parseThermalCelsius(value);
            if (celsius < 0f) continue;
            if (type.length() == 0) type = zone;
            out.add(new ThermalZone(zone, oneLine(type), value, celsius));
        }
        Collections.sort(out, new Comparator<ThermalZone>() {
            public int compare(ThermalZone a, ThermalZone b) {
                int ai = thermalZoneIndex(a.zone);
                int bi = thermalZoneIndex(b.zone);
                if (ai != bi) return ai < bi ? -1 : 1;
                return a.zone.compareTo(b.zone);
            }
        });
        return out;
    }

    static List<String> formatThermalZones(List<ThermalZone> zones) {
        List<String> out = new ArrayList<String>();
        if (zones == null) return out;
        for (int i = 0; i < zones.size(); i++) {
            ThermalZone z = zones.get(i);
            if (z == null) continue;
            out.add(z.zone + "  " + z.type + "："
                    + String.format(Locale.US, "%.1f°C", z.celsius)
                    + "（原始 " + z.rawValue + "）");
        }
        return out;
    }

    /** 取 thermal_zoneN 的数字编号用于排序；无数字的排最后。 */
    static int thermalZoneIndex(String name) {
        if (name == null) return Integer.MAX_VALUE;
        int n = 0;
        boolean any = false;
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch >= '0' && ch <= '9') {
                if (n < 1000000) n = n * 10 + (ch - '0');
                any = true;
            }
        }
        return any ? n : Integer.MAX_VALUE;
    }

    static final class ThermalZone {
        final String zone;
        final String type;
        final String rawValue;
        final float celsius;

        ThermalZone(String zone, String type, String rawValue, float celsius) {
            this.zone = zone;
            this.type = type;
            this.rawValue = rawValue;
            this.celsius = celsius;
        }
    }

    // ------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------

    private static final class PropertyDump {
        final SortedMap<String, String> props = new TreeMap<String, String>();
        String source = "";
        String error = "";
    }

    private static final class TextResult {
        final String text;
        final String error;

        TextResult(String text, String error) {
            this.text = text;
            this.error = error;
        }

        boolean ok() {
            return text != null;
        }
    }

    private static final class ExecResult {
        final int code;
        final String out;
        final boolean timedOut;
        final boolean truncated;
        final String error;

        ExecResult(int code, String out, boolean timedOut, boolean truncated, String error) {
            this.code = code;
            this.out = out == null ? "" : out;
            this.timedOut = timedOut;
            this.truncated = truncated;
            this.error = error == null ? "" : error;
        }
    }

    private static PropertyDump loadProperties() {
        PropertyDump dump = new PropertyDump();
        StringBuilder errors = new StringBuilder();
        String[] commands = {"/system/bin/getprop", "getprop"};
        for (int i = 0; i < commands.length; i++) {
            ExecResult r = exec(new String[]{commands[i]}, 5000L);
            if (r != null && !r.timedOut && r.code == 0) {
                SortedMap<String, String> parsed = parseGetprop(r.out);
                if (!parsed.isEmpty()) {
                    dump.props.putAll(parsed);
                    dump.source = "getprop（" + commands[i]
                            + (r.truncated ? "，输出超过 1 MiB 已截断" : "") + "）";
                    dump.error = errors.toString();
                    return dump;
                }
                errors.append(commands[i]).append("：无有效输出；");
            } else {
                errors.append(commands[i]).append("：").append(execError(r)).append("；");
            }
        }

        List<String> files = new ArrayList<String>();
        for (int i = 0; i < BUILD_PROP_FILES.length; i++) {
            String path = BUILD_PROP_FILES[i];
            try {
                File f = new File(path);
                if (!f.isFile() || !f.canRead()) continue;
            } catch (Throwable ignored) {
                continue;
            }
            TextResult tr = readText(path, MAX_PROC_OUTPUT);
            if (!tr.ok()) continue;
            SortedMap<String, String> parsed = parsePropertyFile(tr.text);
            if (!parsed.isEmpty()) {
                dump.props.putAll(parsed);
                files.add(path);
            }
        }
        if (!dump.props.isEmpty()) {
            dump.source = "build.prop 回退（" + join(files, "、")
                    + (files.size() > 1 ? "，后者覆盖前者" : "") + "）";
            dump.error = errors.toString();
            return dump;
        }
        dump.error = errors.toString() + "标准 build.prop 路径均不可读";
        return dump;
    }

    private static ExecResult exec(String[] cmd, long timeoutMs) {
        Process p = null;
        InputStream is = null;
        final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        final boolean[] truncated = new boolean[1];
        Thread reader = null;
        boolean timedOut = false;
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            p = pb.start();
            try {
                p.getOutputStream().close();
            } catch (Throwable ignored) {}
            is = p.getInputStream();
            final InputStream fis = is;
            reader = new Thread(new Runnable() {
                public void run() {
                    try {
                        byte[] b = new byte[4096];
                        int n;
                        while ((n = fis.read(b)) > 0) {
                            synchronized (buf) {
                                int room = MAX_PROC_OUTPUT - buf.size();
                                if (room > 0) {
                                    int put = Math.min(n, room);
                                    buf.write(b, 0, put);
                                    if (put < n) truncated[0] = true;
                                } else {
                                    truncated[0] = true;
                                }
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            });
            reader.setDaemon(true);
            reader.start();
            long deadline = System.currentTimeMillis() + Math.max(100L, timeoutMs);
            while (true) {
                try {
                    p.exitValue();
                    break;
                } catch (IllegalThreadStateException e) {
                    if (System.currentTimeMillis() >= deadline) {
                        timedOut = true;
                        try {
                            p.destroy();
                        } catch (Throwable ignored) {}
                        break;
                    }
                    try {
                        Thread.sleep(30L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        timedOut = true;
                        try {
                            p.destroy();
                        } catch (Throwable ignored) {}
                        break;
                    }
                }
            }
            try {
                reader.join(1500L);
            } catch (InterruptedException ignored) {}
            int code = -1;
            try {
                code = p.exitValue();
            } catch (Throwable ignored) {}
            String out;
            synchronized (buf) {
                out = new String(buf.toByteArray(), StandardCharsets.UTF_8);
            }
            return new ExecResult(code, out, timedOut, truncated[0], "");
        } catch (Throwable t) {
            return new ExecResult(-1, "", timedOut, truncated[0], errorText(t));
        } finally {
            if (is != null) try {
                is.close();
            } catch (Throwable ignored) {}
            if (p != null) try {
                p.destroy();
            } catch (Throwable ignored) {}
            if (reader != null) try {
                reader.join(200L);
            } catch (Throwable ignored) {}
        }
    }

    private static String execError(ExecResult r) {
        if (r == null) return "无结果";
        if (r.timedOut) return "超时";
        if (r.error.length() > 0) return r.error;
        String o = oneLine(r.out).trim();
        if (r.code != 0) {
            return "退出码 " + r.code + (o.length() > 0 ? "：" + clip(o, 120) : "");
        }
        return "无输出" + (o.length() > 0 ? "：" + clip(o, 120) : "");
    }

    private static TextResult readText(String path, int maxBytes) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(path);
            int limit = maxBytes > 0 ? maxBytes : 4096;
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) {
                int room = limit - buf.size();
                if (room <= 0) break;
                buf.write(b, 0, Math.min(n, room));
            }
            return new TextResult(new String(buf.toByteArray(), StandardCharsets.UTF_8), "");
        } catch (Throwable t) {
            return new TextResult(null, errorText(t));
        } finally {
            if (in != null) try {
                in.close();
            } catch (Throwable ignored) {}
        }
    }

    private static String readFirstLine(String path) {
        TextResult tr = readText(path, 4096);
        if (!tr.ok()) return "";
        return oneLine(firstLine(tr.text)).trim();
    }

    private static String firstLine(String text) {
        if (text == null) return "";
        int nl = text.indexOf('\n');
        if (nl >= 0) text = text.substring(0, nl);
        int cr = text.indexOf('\r');
        if (cr >= 0) text = text.substring(0, cr);
        return text.trim();
    }

    private static Integer batteryProperty(BatteryManager bm, int property) {
        if (bm == null) return null;
        try {
            int v = bm.getIntProperty(property);
            if (v == Integer.MIN_VALUE) return null;
            return Integer.valueOf(v);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void appendCycleCount(List<String> out, Intent intent, BatteryManager bm) {
        boolean shown = false;
        if (Build.VERSION.SDK_INT >= 34) {
            String key = "cycle_count";
            try {
                Field f = BatteryManager.class.getField("EXTRA_CYCLE_COUNT");
                Object v = f.get(null);
                if (v instanceof String) key = (String) v;
            } catch (Throwable ignored) {}
            if (intent != null) {
                try {
                    int cc = intent.getIntExtra(key, Integer.MIN_VALUE);
                    if (cc >= 0) {
                        out.add("电池循环次数：" + cc
                                + "（来源：ACTION_BATTERY_CHANGED 的 " + key + "，API 34+）");
                        shown = true;
                    }
                } catch (Throwable ignored) {}
            }
            try {
                Field pf = BatteryManager.class.getField("BATTERY_PROPERTY_CYCLE_COUNT");
                Object pv = pf.get(null);
                if (pv instanceof Integer) {
                    Integer prop = batteryProperty(bm, ((Integer) pv).intValue());
                    if (prop != null && prop.intValue() >= 0) {
                        out.add("电池循环次数：" + prop.intValue()
                                + "（来源：BatteryManager 循环计数属性，API 34+）");
                        shown = true;
                    }
                }
            } catch (Throwable ignored) {}
        }
        List<String> sysfs = readCycleCounts();
        for (int i = 0; i < sysfs.size(); i++) {
            out.add(sysfs.get(i));
            shown = true;
        }
        if (!shown) {
            String why;
            if (Build.VERSION.SDK_INT >= 34) {
                why = "Android 14+ 但系统未提供循环计数，/sys/class/power_supply/*/cycle_count 也不可读";
            } else {
                why = "需要 Android 14+/API 34，或 /sys/class/power_supply/*/cycle_count 可读";
            }
            out.add("电池循环次数：不可用（" + why + "）");
        }
    }

    private static List<String> readCycleCounts() {
        List<String> out = new ArrayList<String>();
        try {
            File dir = new File("/sys/class/power_supply");
            File[] nodes = dir.listFiles();
            if (nodes == null) return out;
            Arrays.sort(nodes, new Comparator<File>() {
                public int compare(File a, File b) {
                    String an = a == null || a.getName() == null ? "" : a.getName();
                    String bn = b == null || b.getName() == null ? "" : b.getName();
                    return an.compareTo(bn);
                }
            });
            for (int i = 0; i < nodes.length; i++) {
                File node = nodes[i];
                if (node == null) continue;
                File f = new File(node, "cycle_count");
                try {
                    if (!f.isFile() || !f.canRead()) continue;
                } catch (Throwable ignored) {
                    continue;
                }
                String raw = readFirstLine(f.getAbsolutePath());
                if (raw.length() == 0) continue;
                long n;
                try {
                    n = Long.parseLong(raw.trim());
                } catch (Throwable t) {
                    continue;
                }
                if (n < 0) continue;
                out.add("电池循环次数：" + n + "（来源：/sys/class/power_supply/"
                        + node.getName() + "/cycle_count）");
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static String densityLine(DisplayMetrics m) {
        return "density=" + formatFixed(m.density, 2)
                + "，densityDpi=" + m.densityDpi + " dpi，scaledDensity="
                + formatFixed(m.scaledDensity, 2) + "，xdpi=" + formatFixed(m.xdpi, 1)
                + "，ydpi=" + formatFixed(m.ydpi, 1) + "（DisplayMetrics）";
    }

    private static String hdrLine(Display d) {
        if (Build.VERSION.SDK_INT < 24) {
            return "HDR：不可用（需要 Android 7.0/API 24 及以上）";
        }
        try {
            Method method = Display.class.getMethod("getHdrCapabilities");
            Object caps = method.invoke(d);
            if (caps == null) return "HDR：系统未报告（Display.getHdrCapabilities 返回 null）";
            int[] types = null;
            try {
                Object result = caps.getClass().getMethod("getSupportedHdrTypes").invoke(caps);
                if (result instanceof int[]) types = (int[]) result;
            } catch (Throwable ignored) {}
            StringBuilder sb = new StringBuilder("HDR 支持：");
            if (types == null || types.length == 0) {
                sb.append("无（系统未报告 HDR 类型）");
            } else {
                for (int i = 0; i < types.length; i++) {
                    if (i > 0) sb.append("、");
                    sb.append(hdrTypeName(types[i]));
                }
            }
            float max = invokeFloat(caps, "getDesiredMaxLuminance");
            if (max > 0f && !Float.isNaN(max) && !Float.isInfinite(max)) {
                sb.append("；最大亮度 ").append(formatFixed(max, 0)).append(" nits");
            }
            return sb.toString();
        } catch (Throwable t) {
            return "HDR：不可用（" + errorText(t) + "）";
        }
    }

    private static float invokeFloat(Object target, String methodName) {
        try {
            Object r = target.getClass().getMethod(methodName).invoke(target);
            if (r instanceof Number) return ((Number) r).floatValue();
        } catch (Throwable ignored) {}
        return -1f;
    }

    private static String cameraPermissionNote(boolean granted) {
        if (granted) return "CAMERA 权限：已授予";
        return "CAMERA 权限：未授予（若 AndroidManifest 未声明该权限则无法申请；部分机型仍可读取公开元数据，部分会拒绝）";
    }

    private static <T> T cameraValue(CameraCharacteristics ch, CameraCharacteristics.Key<T> key) {
        try {
            return ch.get(key);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String describeCamera(String id, CameraCharacteristics ch) {
        StringBuilder sb = new StringBuilder();
        sb.append("相机 #").append(id).append("：");
        Integer facing = cameraValue(ch, CameraCharacteristics.LENS_FACING);
        sb.append(facing == null ? "朝向未知" : cameraFacingText(facing.intValue()));
        Size pixel = cameraValue(ch, CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
        sb.append("｜像素阵列 ").append(formatSizeMp(pixel));
        Rect active = cameraValue(ch, CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        if (active != null) {
            sb.append("｜有效阵列 ").append(active.width()).append("×")
                    .append(active.height());
        }
        SizeF physical = cameraValue(ch, CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
        sb.append("｜物理尺寸 ");
        if (physical != null) {
            sb.append(formatNumber(physical.getWidth(), 2)).append("×")
                    .append(formatNumber(physical.getHeight(), 2)).append(" mm");
        } else {
            sb.append("未提供");
        }
        float[] focal = cameraValue(ch, CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        sb.append("｜焦距 ").append(formatFloatArray(focal, " mm"));
        float[] aperture = cameraValue(ch, CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES);
        if (aperture != null && aperture.length > 0) {
            sb.append("｜光圈 [");
            for (int i = 0; i < aperture.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append("f/").append(formatNumber(aperture[i], 2));
            }
            sb.append("]");
        }
        Boolean flash = cameraValue(ch, CameraCharacteristics.FLASH_INFO_AVAILABLE);
        sb.append("｜闪光灯：").append(flash == null ? "未知" : (flash.booleanValue() ? "有" : "无"));
        Integer orientation = cameraValue(ch, CameraCharacteristics.SENSOR_ORIENTATION);
        if (orientation != null) {
            sb.append("｜传感器方向 ").append(orientation.intValue()).append("°");
        }
        Integer level = cameraValue(ch, CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL);
        if (level != null) {
            sb.append("｜硬件级别 ").append(cameraLevelText(level.intValue()));
        }
        return sb.toString();
    }

    private static String formatSizeMp(Size size) {
        if (size == null || size.getWidth() <= 0 || size.getHeight() <= 0) return "未提供";
        double mp = ((double) size.getWidth() * size.getHeight()) / 1000000.0;
        return size.getWidth() + "×" + size.getHeight() + "（约 "
                + String.format(Locale.US, "%.1f", mp) + " MP）";
    }

    private static String cameraLevelText(int level) {
        switch (level) {
            case 0:
                return "LIMITED（受限）";
            case 1:
                return "FULL（完整）";
            case 2:
                return "LEGACY（旧版兼容）";
            case 3:
                return "LEVEL_3（扩展）";
            case 4:
                return "EXTERNAL（外置）";
            default:
                return "未知（level=" + level + "）";
        }
    }

    private static String readThermalDirect() {
        StringBuilder sb = new StringBuilder();
        try {
            File[] files = new File("/sys/class/thermal").listFiles(new FileFilter() {
                public boolean accept(File pathname) {
                    return pathname != null && pathname.getName().startsWith("thermal_zone");
                }
            });
            if (files == null || files.length == 0) return "";
            Arrays.sort(files, new Comparator<File>() {
                public int compare(File a, File b) {
                    int ai = thermalZoneIndex(a == null ? null : a.getName());
                    int bi = thermalZoneIndex(b == null ? null : b.getName());
                    if (ai != bi) return ai < bi ? -1 : 1;
                    String an = a == null || a.getName() == null ? "" : a.getName();
                    String bn = b == null || b.getName() == null ? "" : b.getName();
                    return an.compareTo(bn);
                }
            });
            for (int i = 0; i < files.length; i++) {
                File z = files[i];
                if (z == null || !z.isDirectory()) continue;
                String name = z.getName();
                String type = readFirstLine(new File(z, "type").getAbsolutePath());
                String temp = readFirstLine(new File(z, "temp").getAbsolutePath());
                if (temp.length() == 0) continue;
                if (type.length() == 0) type = name;
                sb.append(name).append('\t').append(oneLine(type)).append('\t')
                        .append(oneLine(temp)).append('\n');
            }
        } catch (Throwable ignored) {}
        return sb.toString();
    }

    private static String bootReasonLine(String raw, PropertyDump dump) {
        if (raw == null || raw.trim().length() == 0) {
            if (dump.props.isEmpty()) {
                return "不可用（" + (dump.error.length() > 0 ? dump.error : "属性读取失败") + "）";
            }
            return "不可用（属性未设置）";
        }
        String v = oneLine(raw).trim();
        return v + "（推测：" + describeBootReason(v) + "）";
    }

    private static void addBuildLine(List<String> out, String label, String value) {
        if (value == null) value = "";
        out.add(label + "：" + (value.length() == 0 ? "未知" : value));
    }

    private static String statFsLine(String label, File dir) {
        StatFs fs = new StatFs(dir.getAbsolutePath());
        long total = fs.getTotalBytes();
        long avail = fs.getAvailableBytes();
        long used = total > avail ? total - avail : 0L;
        return label + "（" + dir.getAbsolutePath() + "）：总计 " + formatBytes(total)
                + "，可用 " + formatBytes(avail) + "，已用 " + formatBytes(used) + "（StatFs）";
    }

    private static void appendKb(StringBuilder sb, Map<String, Long> map, String key) {
        Long value = map.get(key);
        if (value == null) return;
        if (sb.charAt(sb.length() - 1) != '：') sb.append("，");
        sb.append(key).append('=').append(value.longValue()).append(" kB");
    }

    private static long mapLong(Map<String, Long> map, String key, long fallback) {
        if (map == null) return fallback;
        Long value = map.get(key);
        return value == null ? fallback : value.longValue();
    }

    private static String formatFixed(float value, int decimals) {
        if (Float.isNaN(value) || Float.isInfinite(value)) return "未知";
        return String.format(Locale.US, "%." + decimals + "f", value);
    }

    private static void appendPart(StringBuilder sb, String part) {
        if (sb.length() > 0) sb.append("、");
        sb.append(part);
    }

    private static String formatDateTime(long millis) {
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
            return format.format(new Date(millis));
        } catch (Throwable t) {
            return "不可用";
        }
    }

    private static String join(String[] values, String separator) {
        if (values == null || values.length == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) sb.append(separator);
            if (values[i] != null) sb.append(values[i]);
        }
        return sb.toString();
    }

    private static String join(List<String> values, String separator) {
        if (values == null || values.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) sb.append(separator);
            if (values.get(i) != null) sb.append(values.get(i));
        }
        return sb.toString();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String oneLine(String s) {
        if (s == null) return "";
        return s.replace('\r', ' ').replace('\n', ' ').trim();
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        if (s.length() <= max) return s;
        return s.substring(0, max) + "…";
    }

    private static String errorText(Throwable t) {
        if (t == null) return "未知错误";
        String name;
        try {
            name = t.getClass().getSimpleName();
        } catch (Throwable ignored) {
            name = "Throwable";
        }
        if (name == null || name.length() == 0) {
            try {
                name = t.getClass().getName();
            } catch (Throwable ignored) {
                name = "Throwable";
            }
        }
        String msg = "";
        try {
            msg = oneLine(t.getMessage());
        } catch (Throwable ignored) {}
        if (msg.length() > 200) msg = clip(msg, 200);
        return msg.length() == 0 ? name : name + "：" + msg;
    }

    private static List<String> unavailable(String topic, Throwable t) {
        List<String> out = new ArrayList<String>();
        out.add(topic + "：不可用（读取失败：" + errorText(t) + "）");
        return out;
    }
}
