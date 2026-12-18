package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.List;

/** 公开项目导航（仅链接，不内置、不自动下载、不自动执行）。 */
final class Catalog {
    static final class Entry {
        final String title, desc, url;

        Entry(String title, String desc, String url) {
            this.title = title;
            this.desc = desc;
            this.url = url;
        }
    }

    private Catalog() {}

    static List<Entry> all() {
        List<Entry> l = new ArrayList<Entry>();
        l.add(new Entry("Shizuku", "免 Root，ADB 授权后可做 shell 级操作；需自行安装并激活。",
                "https://github.com/RikkaApps/Shizuku"));
        l.add(new Entry("KernelSU", "内核态 Root 管理器；通常需要解锁 Bootloader 或按机型 late-load。",
                "https://github.com/tiann/KernelSU"));
        l.add(new Entry("Magisk", "经典 Root 管理器；通常需要解锁 Bootloader / 修补 boot。",
                "https://github.com/topjohnwu/Magisk"));
        l.add(new Entry("APatch", "内核补丁式 Root 管理器；同样通常需要解锁 Bootloader。",
                "https://github.com/bmax121/APatch"));
        l.add(new Entry("awesome-temporary-root", "锁定 Bootloader 的临时 Root 项目/机型清单（GhostLock、DirtyFrag 等）。",
                "https://github.com/fynks/awesome-temporary-root"));
        l.add(new Entry("Shark-Moto", "CVE-2026-98260 多品牌一键临时 Root；按 uname -r 精确列机型，含多个管理器。",
                "https://github.com/CYB3R0ID694/Shark-Moto"));
        l.add(new Entry("RootNow / oppo-jailbreak", "OPPO/ColorOS 锁定 Bootloader 临时 Root（RootNow），已验证 Find X8s。",
                "https://github.com/tw0m8/oppo-jailbreak"));
        l.add(new Entry("Root My Galaxy Ultra", "三星 Galaxy S26 Ultra 临时 Root；支持多种管理器与可选自动恢复。",
                "https://github.com/xorpix/Root-My-Galaxy-Ultra"));
        l.add(new Entry("KsuLateLoad", "已有临时 Root 时，通过 Shizuku 一键 late-load KernelSU（仅当前开机有效）。",
                "https://github.com/NanoTurtle1145/KsuLateLoad"));
        l.add(new Entry("GhostLock 示例（ZTE A2322）", "按机型和内核版本适配的临时 Root PoC；只能作同类方案参考。",
                "https://github.com/Github-Oriented-Programmer/GhostLock-CVE-2026-43499-ZTE_A2322_4.19"));
        l.add(new Entry("CVE-2026-98260 示例（小米 17 Pro Max）", "按内核串/构建号白名单的一键临时 Root 示例。",
                "https://github.com/starriv/cve-2026-98260-xiaomi-17-pro-max"));
        l.add(new Entry("魅族 20 Pro 临时 Root 指南", "DirtyFrag（CVE-2026-43284）与 GhostLock（CVE-2026-43499）两条路线对比。",
                "https://github.com/h5hg6vy8nt-hue/meizu20pro-temp-root"));
        l.add(new Entry("mtkclient", "MediaTek 平台底层工具；多在电脑/研究环境使用，刷机有风险。",
                "https://github.com/bkerler/mtkclient"));
        l.add(new Entry("DirtyFrag 临时 Root 指南", "利用内核内存管理漏洞的临时 Root 方案说明。",
                "https://csdn9.blog.csdn.net/article/details/169744518"));
        return l;
    }

    static String promptCatalog() {
        StringBuilder sb = new StringBuilder();
        for (Entry e : all()) {
            if (sb.length() > 0) sb.append("；");
            sb.append(e.title).append("(").append(e.url).append(")");
        }
        return sb.toString();
    }
}
