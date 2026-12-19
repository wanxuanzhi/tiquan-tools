package android.content.pm;

/** 主机单测用的最小 PackageManager 桩。 */
public class PackageManager {
    public static class NameNotFoundException extends Exception {
        public NameNotFoundException() {
            super("stub");
        }
    }

    public ApplicationInfo getApplicationInfo(String packageName, int flags)
            throws NameNotFoundException {
        throw new NameNotFoundException();
    }
}
