package org.qiyuan.community.telemetry;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.*;
import org.json.*;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

/** Read bounded exit metadata only. Never read traces, descriptions, logcat or private files. */
final class StartupDiagnostics {
    static final String[] PACKAGES={"org.qiyuan.community.telemetry"};
    private final Context context;private final Handler main;
    private Thread worker;private long generation;private Runnable timeout;private boolean closed;
    StartupDiagnostics(Context c,Handler h){context=c;main=h;}
    static String stamp(long t){return Instant.ofEpochMilli(t).toString();}
    private static JSONObject base(long since,long now){JSONObject d=new JSONObject();try{
        d.put("schema_version",1).put("report_id",UUID.randomUUID().toString()).put("window_start",stamp(since)).put("checked_at",stamp(now))
         .put("sources",new JSONArray()).put("events",new JSONArray()).put("truncated",false).put("telemetry_read_status","pending");
    }catch(JSONException ignored){}return d;}
    private static JSONObject source(String pkg,String status,boolean limited)throws JSONException{return new JSONObject().put("package_name",pkg).put("status",status).put("limited",limited);}
    private static JSONObject unavailable(long since,String status){JSONObject d=base(since,System.currentTimeMillis());try{
        d.getJSONArray("sources").put(source(PACKAGES[0],status,false));
    }catch(JSONException ignored){}return d;}
    void collect(long requestedSince,Consumer<JSONObject> callback){
        final long since=Math.min(System.currentTimeMillis(),Math.max(requestedSince,System.currentTimeMillis()-600000));
        cancel();if(closed)return;final long ticket=generation;
        // A blocked platform Binder call must not create an unbounded queue of workers.
        if(worker!=null&&worker.isAlive()){callback.accept(unavailable(since,"timeout"));return;}
        timeout=()->{if(!closed&&ticket==generation){generation++;callback.accept(unavailable(since,"timeout"));}};
        main.postDelayed(timeout,5000);
        worker=new Thread(()->{
            JSONObject report;
            try{report=read(since);}catch(Exception e){report=unavailable(since,"error");}
            final JSONObject result=report;
            main.post(()->{if(!closed&&ticket==generation){main.removeCallbacks(timeout);generation++;callback.accept(result);}});
        },"a06-startup-diagnostics");
        worker.setDaemon(true);worker.start();
    }
    private JSONObject read(long since)throws JSONException{
        long now=System.currentTimeMillis();JSONObject d=base(since,now);JSONArray sources=d.getJSONArray("sources"),events=d.getJSONArray("events");
        for(String pkg:PACKAGES){
            if(Thread.currentThread().isInterrupted())break;
            if(Build.VERSION.SDK_INT<30)return unavailable(since,"unsupported");
            try{
                context.getPackageManager().getPackageInfo(pkg,0);
                ActivityManager am=context.getSystemService(ActivityManager.class);
                // One older record tells us whether the boundary actually cuts into this startup.
                int limit=DiagnosticPolicy.EXIT_LIMIT;
                List<ApplicationExitInfo> rows=am.getHistoricalProcessExitReasons(pkg,0,limit+1);
                boolean limited=rows.size()>limit&&DiagnosticPolicy.inWindow(rows.get(limit).getTimestamp(),since,now);
                JSONArray packageEvents=new JSONArray();
                if(limited)d.put("truncated",true);
                for(int i=0;i<Math.min(limit,rows.size());i++){
                    ApplicationExitInfo row=rows.get(i);
                    String kind=DiagnosticPolicy.kind(row.getReason());long time=row.getTimestamp();
                    if(kind==null||!DiagnosticPolicy.inWindow(time,since,now))continue;
                    String process=row.getProcessName();
                    if(!DiagnosticPolicy.processMatches(pkg,process)){limited=true;d.put("truncated",true);continue;}
                    if(events.length()+packageEvents.length()>=50){d.put("truncated",true);break;}
                    packageEvents.put(new JSONObject().put("package_name",pkg).put("process_name",process).put("time",stamp(time)).put("kind",kind));
                }
                sources.put(source(pkg,"checked",limited));
                for(int i=0;i<packageEvents.length();i++)events.put(packageEvents.get(i));
            }catch(PackageManager.NameNotFoundException|SecurityException ignored){/* No accessible source. */}
             catch(RuntimeException e){sources.put(source(pkg,"error",false));}
        }
        return sources.length()==0?unavailable(since,"error"):d;
    }
    void cancel(){generation++;if(timeout!=null)main.removeCallbacks(timeout);if(worker!=null&&worker.isAlive())worker.interrupt();}
    void close(){closed=true;cancel();}
}
