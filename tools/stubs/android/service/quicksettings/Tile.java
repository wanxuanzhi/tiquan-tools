package android.service.quicksettings;

/**
 * 仅供编译：android-23 编译 SDK 没有 API 24 的 Tile 类。运行时不加载此桩，
 * 由系统提供真实 android.service.quicksettings.Tile。
 */
public class Tile {
    public static final int STATE_UNAVAILABLE = 0;
    public static final int STATE_INACTIVE = 1;
    public static final int STATE_ACTIVE = 2;

    public void setLabel(CharSequence label) {}

    public CharSequence getLabel() { return null; }

    public void setState(int state) {}

    public void setSubtitle(CharSequence subtitle) {}

    public void setContentDescription(CharSequence description) {}

    public void updateTile() {}
}
