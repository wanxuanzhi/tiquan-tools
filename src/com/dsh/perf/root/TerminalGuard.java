package com.dsh.perf.root;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 终端高风险命令提示：不替代用户判断，但拦住“下载即执行、静默安装、改写系统”等明显危险动作。 */
final class TerminalGuard {
    private static final Pattern DOWNLOAD = Pattern.compile(
            "(?:^|[;&|()\\s])(?:curl|wget|nc|ncat|socat|ssh|scp|sftp|ftp|tftp|telnet)\\b");
    private static final Pattern PIPE_EXEC = Pattern.compile(
            "\\|\\s*(?:sh|bash|zsh|dash|python[0-9.]*|perl|ruby|node)\\b");
    private static final Pattern PACKAGE_CHANGE = Pattern.compile(
            "(?:^|[;&|()\\s])(?:pm|cmd\\s+package)\\s+(?:install|uninstall|delete|grant|revoke)\\b");
    private static final Pattern SYSTEM_SETTING = Pattern.compile(
            "(?:^|[;&|()\\s])settings\\s+(?:put|delete)\\b");
    private static final Pattern DESTRUCTIVE = Pattern.compile(
            "(?:^|[;&|()\\s])(?:dd|mkfs(?:\\.[a-z0-9]+)?|fdisk|parted|wipe|reboot|poweroff|shutdown|setenforce|rmmod|insmod|modprobe)\\b"
                    + "|(?:^|[;&|()\\s])rm\\s+-[a-zA-Z]*r[a-zA-Z]*f\\b"
                    + "|(?:^|[;&|()\\s])chmod\\s+(?:[0-7]?[46][0-7]{3}|[0-7]?777|[0-7]?666|\\+[sS])\\b");
    private static final Pattern EXEC_FROM_DATA = Pattern.compile(
            "(?:^|[;&|()\\s])(?:app_process|dalvikvm|eval)\\b|base64\\s+(?:-d|--decode)[^\\n]*\\|");
    private static final Pattern KILL_PROCESS = Pattern.compile(
            "(?:^|[;&|()\\s])(?:killall|pkill)\\b|(?:^|[;&|()\\s])kill\\s+(?:-\\S+\\s+)*(?:zygote|system_server|com\\.android\\.systemui)\\b");

    private TerminalGuard() {}

    /** 返回风险说明；空字符串表示没有命中明显高风险模式。 */
    static String risksFor(String command) {
        if (command == null) return "";
        String c = command.toLowerCase(Locale.ROOT);
        List<String> risks = new ArrayList<String>();
        if (DOWNLOAD.matcher(c).find()) {
            risks.add("联网下载/上传命令（curl、wget、nc、ssh、scp 等）");
        }
        if (PIPE_EXEC.matcher(c).find()) {
            risks.add("把内容通过管道直接交给 shell/解释器执行");
        }
        if (PACKAGE_CHANGE.matcher(c).find()) {
            risks.add("安装、卸载或修改应用权限（pm/cmd package）");
        }
        if (SYSTEM_SETTING.matcher(c).find()) {
            risks.add("修改系统设置（settings put/delete）");
        }
        if (DESTRUCTIVE.matcher(c).find()) {
            risks.add("删除/覆盖数据、改系统权限或重启（dd/rm -rf/mkfs/reboot/chmod 等）");
        }
        if (EXEC_FROM_DATA.matcher(c).find()) {
            risks.add("从内存或编码数据执行程序（app_process/dalvikvm/eval/base64）");
        }
        if (KILL_PROCESS.matcher(c).find()) {
            risks.add("结束系统/界面相关进程（killall/pkill/kill）；可能造成黑屏或系统服务重启");
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < risks.size(); i++) {
            if (i > 0) sb.append("\n");
            sb.append("· ").append(risks.get(i));
        }
        return sb.toString();
    }
}
