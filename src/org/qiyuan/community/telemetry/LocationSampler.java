package org.qiyuan.community.telemetry;
import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.*;
import android.os.*;
import org.json.JSONObject;
import org.json.JSONArray;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
/** One bounded acquisition across enabled Android sources. Never touches OEM navigation. */
final class LocationSampler {
    private final Context context;private final Handler main;
    private final List<CancellationSignal> cancellations=new ArrayList<>();
    private Runnable deadline,scheduledStart;private int generation,pending;
    private long lastAttempt=-1;private JSONObject lastFix;private JSONArray sourceStates=new JSONArray();
    LocationSampler(Context c,Handler h){
        context=c;main=h;
        android.content.SharedPreferences prefs=context.getSharedPreferences("options",0);
        int boot=android.provider.Settings.Global.getInt(context.getContentResolver(),android.provider.Settings.Global.BOOT_COUNT,-1);
        if(prefs.getInt("location_attempt_boot",-2)==boot){long saved=prefs.getLong("location_attempt_elapsed",-1);if(saved<=SystemClock.elapsedRealtime())lastAttempt=saved;}
    }
    boolean permitted(){return context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED||context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED;}
    void clear(){cancel();lastFix=null;sourceStates=new JSONArray();}
    void cancel(){generation++;if(scheduledStart!=null)main.removeCallbacks(scheduledStart);scheduledStart=null;if(deadline!=null)main.removeCallbacks(deadline);deadline=null;for(CancellationSignal signal:cancellations)signal.cancel();cancellations.clear();pending=0;}
    JSONObject result(String status){
        JSONObject r=new JSONObject();try{
            r.put("status",status).put("sources",new JSONArray(sourceStates.toString()));
            if(lastFix!=null){
                long age=Math.max(0,SystemClock.elapsedRealtime()-lastFix.optLong("elapsed_ms"));
                r.put("age_seconds",age/1000);
                if(age<=PollPolicy.MAX_FIX_AGE_MILLIS)r.put("fix",new JSONObject(lastFix.toString()));
            }
        }catch(Exception ignored){}return r;
    }
    private static void field(JSONObject object,String key,Object value){try{object.put(key,value);}catch(Exception ignored){}}
    private boolean valid(Location location){
        return location!=null&&location.hasAccuracy()&&PollPolicy.validFix(location.getLatitude(),location.getLongitude(),location.getAccuracy(),SystemClock.elapsedRealtime()-location.getElapsedRealtimeNanos()/1000000L);
    }
    private void finish(int ticket,String status,Consumer<JSONObject> callback){if(ticket!=generation)return;cancel();callback.accept(result(status));}
    private void accept(int ticket,Location location,Consumer<JSONObject> callback){
        if(ticket!=generation)return;
        long elapsed=location.getElapsedRealtimeNanos()/1000000L;
        long providerTime=location.getTime();
        long time=PollPolicy.fixTime(providerTime,System.currentTimeMillis(),SystemClock.elapsedRealtime()-elapsed);
        try{lastFix=new JSONObject().put("latitude",location.getLatitude()).put("longitude",location.getLongitude())
            .put("accuracy_m",location.getAccuracy()).put("time",time).put("provider_time",providerTime).put("elapsed_ms",elapsed)
            .put("provider",location.getProvider()).put("mock",location.isFromMockProvider());}catch(Exception ignored){}
        finish(ticket,"Координаты получены",callback);
    }
    void sample(long interval,boolean automatic,BooleanSupplier allowed,Consumer<JSONObject> callback){
        cancel();final int ticket=generation;
        long wait=PollPolicy.locationWait(lastAttempt,SystemClock.elapsedRealtime(),interval);
        if(!automatic&&wait>0){callback.accept(result("Следующий запрос после установленного интервала"));return;}
        // An early automatic cycle waits for the remaining fraction, never skips an entire period.
        // Handler timers cannot wake the car; cancel() also removes a queued start on OFF/sleep.
        scheduledStart=()->startWhenDue(ticket,interval,allowed,callback);
        main.postDelayed(scheduledStart,wait);
    }
    private void startWhenDue(int ticket,long interval,BooleanSupplier allowed,Consumer<JSONObject> callback){
        if(ticket!=generation)return;
        if(!allowed.getAsBoolean()){finish(ticket,"Сбор координат остановлен",callback);return;}
        if(!permitted()){finish(ticket,"Нет разрешения на координаты",callback);return;}
        long now=SystemClock.elapsedRealtime(),wait=PollPolicy.locationWait(lastAttempt,now,interval);
        if(wait>0){main.postDelayed(scheduledStart,wait);return;}
        scheduledStart=null;sourceStates=new JSONArray();
        // interval=0 is one explicitly requested parking fix. It neither waits for nor shifts the regular GPS cadence.
        if(interval>0){
            lastAttempt=now;
            int boot=android.provider.Settings.Global.getInt(context.getContentResolver(),android.provider.Settings.Global.BOOT_COUNT,-1);
            context.getSharedPreferences("options",0).edit().putLong("location_attempt_elapsed",now).putInt("location_attempt_boot",boot).apply();
        }
        try{
            LocationManager manager=context.getSystemService(LocationManager.class);
            if(manager==null||!manager.isLocationEnabled()){finish(ticket,"Геолокация выключена в Android",callback);return;}
            boolean precise=context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED;
            ArrayList<String> providers=new ArrayList<>();ArrayList<JSONObject> states=new ArrayList<>();Location freshest=null;
            for(String provider:manager.getAllProviders()){
                if(!precise&&LocationManager.GPS_PROVIDER.equals(provider))continue;
                JSONObject state=new JSONObject();field(state,"provider",provider);sourceStates.put(state);
                try{
                    boolean enabled=manager.isProviderEnabled(provider);field(state,"enabled",enabled);if(!enabled)continue;
                    Location cached=manager.getLastKnownLocation(provider);
                    if(cached!=null){field(state,"cached_age_seconds",(SystemClock.elapsedRealtime()-cached.getElapsedRealtimeNanos()/1000000L)/1000);field(state,"cached_usable",valid(cached));}
                    else field(state,"cached_usable",false);
                    if(valid(cached)&&(freshest==null||cached.getElapsedRealtimeNanos()>freshest.getElapsedRealtimeNanos()||(cached.getElapsedRealtimeNanos()==freshest.getElapsedRealtimeNanos()&&cached.getAccuracy()<freshest.getAccuracy())))freshest=cached;
                    // Passive data is read from cache only: never add an open-ended listener.
                    if(!LocationManager.PASSIVE_PROVIDER.equals(provider)){providers.add(provider);states.add(state);}
                }catch(RuntimeException e){field(state,"status",e instanceof SecurityException?"permission_denied":"unavailable");}
            }
            if(freshest!=null){accept(ticket,freshest,callback);return;}
            if(Build.VERSION.SDK_INT<30||providers.isEmpty()){finish(ticket,"Нет свежих координат в доступных источниках Android",callback);return;}
            pending=providers.size();
            deadline=()->{
                if(ticket!=generation)return;
                for(JSONObject state:states)if("waiting".equals(state.optString("status")))field(state,"status","timeout");
                finish(ticket,"Android не передал свежие координаты за 30 секунд",callback);
            };
            main.postDelayed(deadline,30000);
            for(int index=0;index<providers.size();index++){
                if(ticket!=generation)break;
                String provider=providers.get(index);JSONObject state=states.get(index);CancellationSignal cancellation=new CancellationSignal();cancellations.add(cancellation);field(state,"status","waiting");
                try{Consumer<Location> received=location->{
                    if(ticket!=generation)return;
                    if(!allowed.getAsBoolean()){finish(ticket,"Сбор координат остановлен",callback);return;}
                    if(valid(location)){field(state,"status","fresh");accept(ticket,location,callback);return;}
                    field(state,"status",location==null?"no_fix":"stale_or_invalid");
                    if(--pending==0)finish(ticket,"Нет свежих координат в доступных источниках Android",callback);
                };
                    if(Build.VERSION.SDK_INT>=31)manager.getCurrentLocation(provider,new LocationRequest.Builder(0).setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).setDurationMillis(30000).setMaxUpdates(1).build(),cancellation,context.getMainExecutor(),received);
                    else manager.getCurrentLocation(provider,cancellation,context.getMainExecutor(),received);
                }catch(RuntimeException e){field(state,"status",e instanceof SecurityException?"permission_denied":"unavailable");if(--pending==0)finish(ticket,"Источники Android не дали свежих координат",callback);}
            }
        }catch(RuntimeException e){finish(ticket,"Не удалось получить координаты из Android",callback);}
    }
}
