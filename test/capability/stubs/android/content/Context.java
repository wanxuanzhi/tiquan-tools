package android.content;

import java.io.File;

/** 纯 JVM 测试桩：CapabilityExecutor 的 Context 重载不使用它；报告存储用可重定向的临时目录。 */
public class Context {
    private static File filesDir;

    public static void setFilesDir(File dir) {
        filesDir = dir;
    }

    public File getFilesDir() {
        if (filesDir == null) {
            filesDir = new File(System.getProperty("java.io.tmpdir"), "dsh-capability-test-files");
        }
        return filesDir;
    }
}
