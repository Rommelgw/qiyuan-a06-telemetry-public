package org.qiyuan.community.telemetry;
import android.content.Context;
import android.content.pm.PackageManager;
/** Report the installed package version, not a separately maintained literal. */
final class AppVersion {
    static String read(Context context) {
        try { String version=context.getPackageManager().getPackageInfo(context.getPackageName(),0).versionName;
            return version==null?"unknown":version;
        } catch (PackageManager.NameNotFoundException e) { return "unknown"; }
    }
}
