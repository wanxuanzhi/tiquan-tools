package android.content;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;

import java.io.File;

/** 主机单测用的最小 Context 桩，仅覆盖 GhostRoot 引用到的成员。 */
public class Context {
    public AssetManager getAssets() {
        return null;
    }

    public ApplicationInfo getApplicationInfo() {
        return null;
    }

    public File getFilesDir() {
        return null;
    }

    public PackageManager getPackageManager() {
        return null;
    }
}
