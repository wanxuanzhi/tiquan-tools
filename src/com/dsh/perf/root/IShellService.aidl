package com.dsh.perf.root;

interface IShellService {
    void destroy() = 16777114;
    String readCpuStat() = 1;
    String readGpuBusy() = 2;
    String readGpuModel() = 3;
    String readThermal() = 4;
    String probeRoot() = 5;
    String runRootScript(String script, int timeoutMs) = 6;
    String runShellScript(String script, int timeoutMs) = 7;
}
