package com.dsh.perf.root;

import android.content.Context;
import android.content.Intent;

/** 把可固定的注册功能映射成 Quick Tile 可通过系统入口启动的 Activity Intent。 */
final class FeatureTileIntents {
    private FeatureTileIntents() {}

    static Intent forFeature(Context c, String id) {
        if (c == null || id == null) return null;
        Intent i = null;
        if ("quick_center".equals(id)) i = new Intent(c, QuickCenterActivity.class);
        else if ("automation".equals(id)) i = new Intent(c, AutomationActivity.class);
        else if ("engine".equals(id)) i = new Intent(c, EngineWizardActivity.class);
        else if ("modules".equals(id)) {
            i = new Intent(c, MainActivity.class).putExtra("page", "modules");
        } else if ("cpu_tuner".equals(id)) {
            i = new Intent(c, ToolboxActivity.class).putExtra("screen", "tuner");
        } else if ("platform_tune".equals(id)) i = new Intent(c, PlatformTuneActivity.class);
        else if ("capability".equals(id)) i = new Intent(c, CapabilityActivity.class);
        else if ("scripts".equals(id)) {
            i = new Intent(c, ToolboxActivity.class).putExtra("screen", "scripts");
        } else if ("phoenix".equals(id)) i = new Intent(c, PhoenixActivity.class);
        else if ("bootguard".equals(id)) i = new Intent(c, BootGuardActivity.class);
        else if ("isolation".equals(id)) i = new Intent(c, IsolationActivity.class);
        else if ("local_diag".equals(id)) i = new Intent(c, DiagnosticActivity.class);
        else if ("theme".equals(id)) i = new Intent(c, ThemeActivity.class);
        else if ("ai".equals(id)) i = new Intent(c, AiSettingsActivity.class);
        else if ("about".equals(id)) i = new Intent(c, AboutActivity.class);
        if (i != null) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return i;
    }
}
