package com.dsh.perf.root;

import android.content.Context;
import android.content.SharedPreferences;

/** 本机授权门禁的共享只读检查；不申请权限、不触发 Root。 */
final class AccessGate {
    private AccessGate() {}

    static boolean hasDeviceAuth(Context context) {
        if (context == null) return false;
        try {
            Context c = context.getApplicationContext() == null
                    ? context : context.getApplicationContext();
            SharedPreferences sp = c.getSharedPreferences("rootkit", Context.MODE_PRIVATE);
            String docs = LegalDocs.hashDocs(c);
            if (!sp.getBoolean("accepted", false)) return false;
            if (docs.length() == 0
                    || !LegalDocs.TERMS_VERSION.equals(sp.getString("terms_version", ""))
                    || !docs.equals(sp.getString("docs_hash", ""))) return false;
            if (!sp.getBoolean("network_consent", false)) return false;
            DeviceInfo dev = DeviceInfo.collect(c);
            return dev != null && docs.equals(sp.getString("device_auth_terms", ""))
                    && dev.deviceKey().equals(sp.getString("device_auth_key", ""));
        } catch (Throwable e) {
            return false;
        }
    }

    static boolean canUseRootTools(Context context) {
        return context != null && AppIntegrity.isOfficial(context) && hasDeviceAuth(context);
    }

    static boolean notificationsAllowed(Context context) {
        return RootStatusNotifier.notificationsAllowed(context);
    }
}
