package org.qiyuan.community.telemetry;
import android.content.*;
/** Protected system broadcasts only. Never opens an Activity. */
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context,Intent intent){
        String action=intent.getAction();
        if(!Intent.ACTION_BOOT_COMPLETED.equals(action)&&!Intent.ACTION_MY_PACKAGE_REPLACED.equals(action))return;
        if(!context.getSharedPreferences("options",0).getBoolean("auto_enabled",PollPolicy.DEFAULT_AUTOSTART))return;
        try{context.startForegroundService(new Intent(context,TelemetryService.class).setAction(TelemetryService.RESTORE));}
        catch(RuntimeException e){context.getSharedPreferences("options",0).edit().putString("startup_error","Android заблокировал автозапуск; открой приложение и проверь разрешение автозапуска в настройках машины").apply();}
    }
}
