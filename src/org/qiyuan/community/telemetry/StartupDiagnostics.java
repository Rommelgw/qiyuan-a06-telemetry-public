package org.qiyuan.community.telemetry;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.*;
import org.json.*;
import java.io.InputStream;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

/** Collect bounded crash evidence and process-exit metadata for this app only. */
final class StartupDiagnostics {
    static final String[] PACKAGES={"org.qiyuan.community.telemetry"};
    private static final int MAX_CRASH_REPORTS=4;
    private final Context context;private final Handler main;
    private Thread worker;private long generation;private Runnable timeout;private boolean closed;
    private volatile CrashReportStore.Pending pendingCrashReports;
    StartupDiagnostics(Context c,Handler h){context=c;main=h;}
    void acknowledgeCrashReports(JSONObject sentReport){
        JSONArray included=sentReport==null?null:sentReport.optJSONArray("crash_reports");
        CrashReportStore.acknowledge(pendingCrashReports,included);pendingCrashReports=null;
    }
    static String stamp(long t){return Instant.ofEpochMilli(t).toString();}
    private static JSONObject base(long since,long now){JSONObject d=new JSONObject();try{
        d.put("schema_version",2).put("report_id",UUID.randomUUID().toString()).put("window_start",stamp(since)).put("checked_at",stamp(now))
         .put("sources",new JSONArray()).put("events",new JSONArray()).put("crash_reports",new JSONArray()).put("truncated",false).put("telemetry_read_status","pending");
    }catch(JSONException ignored){}return d;}
    private static JSONObject source(String pkg,String status,boolean limited)throws JSONException{return new JSONObject().put("package_name",pkg).put("status",status).put("limited",limited);}
    private static JSONObject unavailable(long since,String status){JSONObject d=base(since,System.currentTimeMillis());try{
        d.getJSONArray("sources").put(source(PACKAGES[0],status,false));
    }catch(JSONException ignored){}return d;}
    void collect(long requestedSince,Consumer<JSONObject> callback){
        final long since=Math.min(System.currentTimeMillis(),Math.max(requestedSince,System.currentTimeMillis()-600000));
        cancel();if(closed)return;final long ticket=generation;pendingCrashReports=null;
        // A blocked platform Binder call must not create an unbounded queue of workers.
        if(worker!=null&&worker.isAlive()){callback.accept(unavailable(since,"timeout"));return;}
        timeout=()->{if(!closed&&ticket==generation){generation++;callback.accept(unavailable(since,"timeout"));}};
        main.postDelayed(timeout,5000);
        worker=new Thread(()->{
            JSONObject report;
            try{report=read(since);}catch(Exception e){pendingCrashReports=null;report=unavailable(since,"error");}
            final JSONObject result=report;
            main.post(()->{if(!closed&&ticket==generation){main.removeCallbacks(timeout);generation++;callback.accept(result);}});
        },"a06-startup-diagnostics");
        worker.setDaemon(true);worker.start();
    }
    private JSONObject read(long since)throws JSONException{
        long now=System.currentTimeMillis();JSONObject d=base(since,now);JSONArray sources=d.getJSONArray("sources"),events=d.getJSONArray("events"),crashes=d.getJSONArray("crash_reports");
        CrashReportStore.Pending local=CrashReportStore.readPending(context);pendingCrashReports=local;
        for(int i=0;i<local.reports.length()&&crashes.length()<MAX_CRASH_REPORTS;i++)crashes.put(local.reports.optJSONObject(i));
        for(String pkg:PACKAGES){
            if(Thread.currentThread().isInterrupted())break;
            if(Build.VERSION.SDK_INT<30){sources.put(source(pkg,"unsupported",false));return d;}
            try{
                context.getPackageManager().getPackageInfo(pkg,0);
                ActivityManager am=context.getSystemService(ActivityManager.class);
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
                    if(crashes.length()<MAX_CRASH_REPORTS){
                        InputStream trace=row.getTraceInputStream();
                        if(trace!=null){
                            JSONArray frames=CrashTracePolicy.traceFrames(trace);
                            if(frames.length()>0)crashes.put(new JSONObject().put("process_name",process).put("time",stamp(time)).put("source","exit_trace").put("exception_type","").put("frames",frames));
                        }
                    }
                }
                sources.put(source(pkg,"checked",limited));
                for(int i=0;i<packageEvents.length();i++)events.put(packageEvents.get(i));
            }catch(PackageManager.NameNotFoundException e){sources.put(source(pkg,"not_installed",false));}
             catch(SecurityException e){sources.put(source(pkg,"permission_denied",false));}
             catch(RuntimeException e){sources.put(source(pkg,"error",false));}
             catch(java.io.IOException e){sources.put(source(pkg,"error",false));}
        }
        return d;
    }
    void cancel(){generation++;if(timeout!=null)main.removeCallbacks(timeout);if(worker!=null&&worker.isAlive())worker.interrupt();}
    void close(){closed=true;cancel();}
}
