package android.service.quicksettings;

import android.app.Service;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.IBinder;

/**
 * 仅供编译：项目的编译 SDK 是 android-23，而 Quick Tile API 从 android-24 才开始。
 * 这个桩只在 build.sh 的 out/stub 里参与 javac，不进入 dex/APK；运行时使用系统真实类。
 */
public abstract class TileService extends Service {
    public static final int REQUEST_LISTENING_STATE_ADD = 1;

    public void onClick() {}

    public void onStartListening() {}

    public void onStopListening() {}

    public void startActivityAndCollapse(Intent intent) {}

    public void startActivityAndCollapse(PendingIntent pendingIntent) {}

    public Tile getQsTile() { return null; }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
