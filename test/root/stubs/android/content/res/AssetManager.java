package android.content.res;

import java.io.IOException;
import java.io.InputStream;

/** 主机单测用的最小 AssetManager 桩；测试中覆盖 open() 读取真实文件。 */
public class AssetManager {
    public InputStream open(String fileName) throws IOException {
        throw new IOException("stub AssetManager: override open()");
    }
}
