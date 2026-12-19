package android.os;

/** 主机单测用的最小 Build 桩；测试中可修改 SDK_INT / SUPPORTED_ABIS。 */
public class Build {
    public static final class VERSION {
        public static int SDK_INT = 0;
    }

    public static String[] SUPPORTED_ABIS = new String[0];
}
