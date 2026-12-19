package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 临时 Root 方案的品牌目录（纯 JVM，内置固定顺序，不联网、不读设备）。
 * 数据文档来自 fynks/awesome-temporary-root 的 docs/devices/*.md。
 * 界面排序：品牌方案在前，Shizuku 等通用导航由界面放在后面；当前设备品牌可用 {@link #withPinned(String)} 置顶。
 */
public final class SchemeBrand {
    /** 设备文档的 raw.githubusercontent.com 根地址。 */
    public static final String RAW_BASE =
            "https://raw.githubusercontent.com/fynks/awesome-temporary-root/main/docs/devices/";
    /** 展示/打开源码用的仓库地址。 */
    public static final String REPO_URL = "https://github.com/fynks/awesome-temporary-root";
    public static final String DOCS_BLOB_BASE =
            "https://github.com/fynks/awesome-temporary-root/blob/main/docs/devices/";

    public final String id;
    /** 给用户看的显示名（中英混排）。 */
    public final String name;
    /** docs/devices 下的文件名，如 xiaomi.md。 */
    public final String file;
    /** 文档原始 raw 地址。 */
    public final String pageUrl;
    /** GitHub 页面地址，供“查看来源”使用。 */
    public final String repoUrl;
    /** 文档 frontmatter 的 title。 */
    public final String title;
    /** 品牌识别别名（Build.MANUFACTURER / Build.BRAND / 机型名匹配用）。 */
    public final List<String> aliases;

    private SchemeBrand(String id, String name, String file, String title, String... aliases) {
        this.id = id;
        this.name = name;
        this.file = file;
        this.title = title == null ? "" : title;
        this.pageUrl = RAW_BASE + file;
        this.repoUrl = DOCS_BLOB_BASE + file;
        List<String> list = new ArrayList<String>();
        if (aliases != null) {
            for (int i = 0; i < aliases.length; i++) {
                if (aliases[i] != null && aliases[i].length() > 0) list.add(aliases[i]);
            }
        }
        this.aliases = Collections.unmodifiableList(list);
    }

    private static final List<SchemeBrand> BRANDS = build();

    private static List<SchemeBrand> build() {
        List<SchemeBrand> l = new ArrayList<SchemeBrand>();
        // 顺序按用户要求：品牌方案优先，后续才是 Shizuku 等通用导航（由界面负责）。
        l.add(new SchemeBrand("xiaomi", "小米 / Redmi / POCO", "xiaomi.md", "Xiaomi and Redmi",
                "xiaomi", "redmi", "poco", "小米", "红米"));
        l.add(new SchemeBrand("samsung", "三星 Samsung", "samsung.md", "Samsung Galaxy",
                "samsung", "galaxy", "三星"));
        l.add(new SchemeBrand("oppo", "OPPO", "oppo.md", "OPPO",
                "oppo", "欧珀"));
        l.add(new SchemeBrand("vivo", "vivo / iQOO", "vivo.md", "vivo and iQOO",
                "vivo", "iqoo", "爱酷"));
        l.add(new SchemeBrand("oneplus", "一加 OnePlus", "oneplus.md", "OnePlus",
                "oneplus", "one plus", "一加"));
        l.add(new SchemeBrand("realme", "真我 realme", "realme.md", "Realme",
                "realme", "真我"));
        l.add(new SchemeBrand("honor", "荣耀 HONOR", "honor.md", "Honor",
                "honor", "荣耀"));
        l.add(new SchemeBrand("pixel", "Google Pixel", "pixel.md", "Google Pixel",
                "pixel", "google"));
        l.add(new SchemeBrand("asus", "华硕 ASUS", "asus.md", "ASUS",
                "asus", "zenfone", "rog", "华硕"));
        l.add(new SchemeBrand("nothing", "Nothing", "nothing.md", "Nothing",
                "nothing", "cmf"));
        l.add(new SchemeBrand("nokia", "HMD / 诺基亚", "nokia.md", "HMD and Nokia",
                "nokia", "hmd", "诺基亚"));
        l.add(new SchemeBrand("other-brands", "其他品牌", "other-brands.md", "Other Brands",
                "motorola", "moto", "lenovo", "sony", "huawei", "tecno", "infinix",
                "redmagic", "nubia", "sharp", "boox",
                "摩托罗拉", "联想", "索尼", "华为", "红魔", "努比亚", "夏普"));
        l.add(new SchemeBrand("other", "其他设备", "other.md", "Other Android Brands",
                "amazon", "fire", "nvidia", "shield", "meta", "quest", "meizu", "pico",
                "rokid", "tcl", "魅族", "亚马逊", "英伟达"));
        return Collections.unmodifiableList(l);
    }

    /** 固定展示顺序的品牌列表（不可修改）。 */
    public static List<SchemeBrand> all() {
        return BRANDS;
    }

    /** 按 id 查找；找不到返回 null。 */
    public static SchemeBrand byId(String id) {
        if (id == null) return null;
        String want = id.trim();
        if (want.length() == 0) return null;
        for (int i = 0; i < BRANDS.size(); i++) {
            SchemeBrand b = BRANDS.get(i);
            if (b.id.equals(want)) return b;
        }
        return null;
    }

    /**
     * 把当前设备品牌置顶（其余顺序不变）。id 为空/不认识时返回原顺序副本。
     * 只负责排序，不读取设备、不修改内置目录。
     */
    public static List<SchemeBrand> withPinned(String pinnedBrandId) {
        List<SchemeBrand> out = new ArrayList<SchemeBrand>(BRANDS.size());
        SchemeBrand pinned = byId(pinnedBrandId);
        if (pinned != null) out.add(pinned);
        for (int i = 0; i < BRANDS.size(); i++) {
            SchemeBrand b = BRANDS.get(i);
            if (pinned != null && b.id.equals(pinned.id)) continue;
            out.add(b);
        }
        return Collections.unmodifiableList(out);
    }

    /**
     * 根据厂商名/品牌名和机型名猜品牌 id，供调用方决定是否置顶（不是硬编码本机设备）。
     * 先精确匹配厂商，再包含匹配厂商，最后包含匹配机型；找不到返回 null。
     */
    public static String idFor(String manufacturerOrBrand, String model) {
        String maker = norm(manufacturerOrBrand);
        if (maker.length() > 0) {
            for (int i = 0; i < BRANDS.size(); i++) {
                SchemeBrand b = BRANDS.get(i);
                for (int j = 0; j < b.aliases.size(); j++) {
                    if (maker.equals(norm(b.aliases.get(j)))) return b.id;
                }
            }
            for (int i = 0; i < BRANDS.size(); i++) {
                SchemeBrand b = BRANDS.get(i);
                for (int j = 0; j < b.aliases.size(); j++) {
                    String a = norm(b.aliases.get(j));
                    if (a.length() >= 3 && maker.contains(a)) return b.id;
                }
            }
        }
        String mod = norm(model);
        if (mod.length() > 0) {
            for (int i = 0; i < BRANDS.size(); i++) {
                SchemeBrand b = BRANDS.get(i);
                for (int j = 0; j < b.aliases.size(); j++) {
                    String a = norm(b.aliases.get(j));
                    if (a.length() >= 3 && mod.contains(a)) return b.id;
                }
            }
        }
        return null;
    }

    /** 只保留字母、数字（含中文），转小写；用于品牌别名匹配。 */
    static String norm(String s) {
        if (s == null) return "";
        String lower = s.trim().toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if (Character.isLetterOrDigit(ch)) sb.append(ch);
        }
        return sb.toString();
    }
}
