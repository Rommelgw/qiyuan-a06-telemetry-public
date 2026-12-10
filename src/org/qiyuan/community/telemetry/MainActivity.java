package org.qiyuan.community.telemetry;
import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.webkit.*;
import java.io.*;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private WebView web;private final Handler main=new Handler(Looper.getMainLooper());
    private TelemetryService service;private UpdateManager updates;private boolean bound,visible;private String snapshot,state;
    private int pendingInterval=5;private boolean pendingAuto;
    private final TelemetryService.Observer observer=new TelemetryService.Observer(){
        public void changed(String data,String status){snapshot=data;state=status;renderState();}
        public void progress(int n,int total){js("window.setProgress("+n+","+total+")");}
    };
    private final ServiceConnection connection=new ServiceConnection(){
        public void onServiceConnected(ComponentName n,IBinder b){if(!visible)return;service=((TelemetryService.LocalBinder)b).service();service.observe(observer);
            if(getSharedPreferences("options",0).getBoolean("auto_enabled",PollPolicy.DEFAULT_AUTOSTART))startAuto();
            requestInitialLocation();
        }
        public void onServiceDisconnected(ComponentName n){service=null;showError("Служба остановлена. Открой приложение снова.");}
    };
    private LiveRange range;
    private boolean resumed,overview;
    private void updateRange(){
        if(resumed&&overview){
            if(range==null)try{
                range=new LiveRange(getApplicationContext(),data->js("window.applyRange&&window.applyRange("+data+")"));
            }catch(LinkageError|RuntimeException ignored){}
        }else if(range!=null){
            range.close();range=null;js("window.applyRange&&window.applyRange(null)");
        }
    }
    @Override protected void onResume(){super.onResume();resumed=true;updateRange();}
    @Override protected void onPause(){resumed=false;updateRange();super.onPause();}
    public final class Actions {
        @JavascriptInterface public void rangeVisible(boolean active){
            main.post(()->{overview=active;updateRange();});
        }
        @JavascriptInterface public void upload(String address,boolean enabled){main.post(()->{if(visible&&service!=null)try{service.configureUpload(address,enabled);}catch(Exception e){showError("Нужен HTTPS-адрес с путём /v1/ingest без параметров");}});}
        @JavascriptInterface public void identity(){main.post(()->{if(visible&&service!=null)service.exportIdentity(value->{if(!visible)return;if(value==null){showError("Ключ недоступен или операция ещё выполняется");return;}android.content.ClipboardManager clipboard=getSystemService(android.content.ClipboardManager.class);clipboard.setPrimaryClip(android.content.ClipData.newPlainText("A06 public key",value));js("window.showIdentity("+JSONObject.quote(value)+")");});});}

        @JavascriptInterface public void checkUpdate(){main.post(()->{if(visible&&updates!=null)updates.check();});}
        @JavascriptInterface public void downloadUpdate(){main.post(()->{if(visible&&updates!=null)updates.download();});}
        @JavascriptInterface public void installUpdate(){main.post(()->{if(visible&&updates!=null)updates.install();});}
        @JavascriptInterface public void backgroundLocation(){main.post(()->openBackgroundLocation());}
        @JavascriptInterface public void refresh(){main.post(()->{if(visible&&service!=null)service.manual();});}
        @JavascriptInterface public void cancel(){main.post(()->{if(service!=null)service.cancel();});}
        @JavascriptInterface public void automatic(boolean enabled){main.post(()->{
            if(!visible||service==null)return;
            if(!enabled){service.stopPolling("Автоопрос выключен");return;}
            if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){pendingAuto=true;requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},101);}
            else startAuto();
        });}
        @JavascriptInterface public void configure(int minutes,boolean coordinates){main.post(()->{
            if(!visible||service==null)return;pendingInterval=PollPolicy.minutes(minutes);
            if(coordinates&&!hasLocation()){
                requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},102);
            }else service.configure(pendingInterval,coordinates);
        });}
    }
    private boolean hasLocation(){
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED
                ||checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED;
    }
    private void requestInitialLocation(){
        SharedPreferences prefs=getSharedPreferences("options",0);
        boolean enabled=prefs.getBoolean("location",PollPolicy.DEFAULT_LOCATION);
        if(!visible||!PollPolicy.requestInitialLocation(enabled,hasLocation(),prefs.getBoolean("location_prompted",false)))return;
        prefs.edit().putBoolean("location_prompted",true).apply();
        requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},103);
    }
    private void openBackgroundLocation(){
        if(!visible)return;
        startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+getPackageName())));
    }
    private void startAuto(){if(!visible||service==null)return;try{startForegroundService(new Intent(this,TelemetryService.class).setAction(TelemetryService.START));}catch(RuntimeException e){showError("Android не разрешил запустить автоопрос");}}
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){
        super.onRequestPermissionsResult(request,permissions,results);
        if(request==103&&service!=null&&visible)service.refreshPermissions();
        if(request==101&&pendingAuto){pendingAuto=false;startAuto();}
        if(request==102&&service!=null&&visible){boolean granted=checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED||checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED;service.configure(pendingInterval,granted);if(!granted)showError("Доступ к координатам не предоставлен. Данные автомобиля доступны без него.");}
    }
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);updates=new UpdateManager(this,new UpdateManager.Listener(){
            public void status(String text){main.post(()->{if(visible)js("window.setUpdateStatus&&window.setUpdateStatus("+JSONObject.quote(text)+")");});}
            public void available(String version,String notes){main.post(()->{if(visible)js("window.showUpdate&&window.showUpdate("+JSONObject.quote(version)+","+JSONObject.quote(notes)+")");});}
            public void progress(long received,long total){main.post(()->{if(visible)js("window.setUpdateProgress&&window.setUpdateProgress("+received+","+total+")");});}
            public void ready(String version){main.post(()->{if(visible)js("window.setUpdateReady&&window.setUpdateReady("+JSONObject.quote(version)+")");});}
        });web=new WebView(this);web.setBackgroundColor(0xff0b1116);
        WebSettings settings=web.getSettings();settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(false);settings.setDatabaseEnabled(false);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);settings.setBlockNetworkLoads(true);settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);settings.setSupportZoom(false);
        web.addJavascriptInterface(new Actions(),"VehicleActions");web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest request){return true;}
            @Override public void onPageFinished(WebView v,String url){renderState();}
        });setContentView(web);
        try(InputStream in=getAssets().open("dashboard.html")){ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1)bytes.write(b,0,n);web.loadDataWithBaseURL("https://appassets.androidplatform.net/",bytes.toString("UTF-8"),"text/html","UTF-8",null);}catch(IOException e){finish();}
    }
    private void renderState(){if(snapshot!=null)js("window.applySnapshot("+snapshot+")");if(state!=null)js("window.applyServiceState("+state+")");}
    private void showError(String error){js("window.showError("+JSONObject.quote(error)+")");}
    private void js(String command){if(web!=null&&!isDestroyed())web.evaluateJavascript(command,null);}
    @Override protected void onStart(){super.onStart();visible=true;try{bound=bindService(new Intent(this,TelemetryService.class),connection,Context.BIND_AUTO_CREATE);}catch(RuntimeException e){showError("Не удалось подключить службу");}}
    @Override protected void onStop(){visible=false;pendingAuto=false;if(service!=null)service.unobserve(observer);service=null;if(bound){bound=false;unbindService(connection);}super.onStop();}
    @Override protected void onDestroy(){snapshot=null;state=null;if(updates!=null){updates.close();updates=null;}if(web!=null){web.removeJavascriptInterface("VehicleActions");web.clearCache(true);web.destroy();web=null;}super.onDestroy();}
}
