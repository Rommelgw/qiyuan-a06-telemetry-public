package org.qiyuan.community.telemetry;
import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private WebView web;private final Handler main=new Handler(Looper.getMainLooper());
    private TelemetryService service;private UpdateManager updates;private boolean bound,visible;private String snapshot,state;
    private AlertDialog updatePrompt,downloadDialog;private ProgressBar downloadProgress;private TextView downloadText;private boolean retryInstallAfterPermission;
    private int pendingInterval=PollPolicy.DEFAULT_MINUTES;private boolean pendingAuto;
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
    @Override protected void onResume(){super.onResume();resumed=true;updateRange();if(retryInstallAfterPermission&&updates!=null&&getPackageManager().canRequestPackageInstalls()){retryInstallAfterPermission=false;updates.install();}}
    @Override protected void onPause(){resumed=false;updateRange();super.onPause();}
    public final class Actions {
        @JavascriptInterface public void rangeVisible(boolean active){
            main.post(()->{overview=active;updateRange();});
        }
        @JavascriptInterface public void upload(String address,boolean enabled){main.post(()->{if(visible&&service!=null)try{service.configureUpload(address,enabled);}catch(Exception e){showError("Нужен HTTPS-адрес с путём /v1/ingest без параметров");}});}
        @JavascriptInterface public void uploadNow(){main.post(()->{if(visible&&service!=null)service.uploadNow();});}
        @JavascriptInterface public void uploadFailures(){main.post(()->{if(visible&&service!=null)js("window.showUploadFailures("+JSONObject.quote(service.uploadFailures())+")");});}
        @JavascriptInterface public void uploadFailure(long id){main.post(()->{if(visible&&service!=null)js("window.showUploadFailure("+JSONObject.quote(service.uploadFailure(id))+")");});}
        @JavascriptInterface public void copyUploadFailure(long id){main.post(()->{
            if(!visible||service==null)return;
            try{
                JSONObject detail=new JSONObject(service.uploadFailure(id));
                JSONObject event=detail.optJSONObject("event");
                if(event==null){showError("Исходное событие больше не найдено в очереди.");return;}
                String text="A06 telemetry diagnostic packet\nContains precise GPS coordinates; share only intentionally.\n\n"+event.toString(2);
                android.content.ClipboardManager clipboard=getSystemService(android.content.ClipboardManager.class);
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("A06 telemetry diagnostic packet",text));
                js("window.showUploadFailureCopied("+id+")");
            }catch(Exception e){showError("Не удалось подготовить исходное событие для копирования.");}
        });}
        @JavascriptInterface public void deleteUploadFailures(){main.post(()->{
            if(!visible||service==null)return;
            new AlertDialog.Builder(MainActivity.this)
                    .setTitle("Удалить отклонённые пакеты?")
                    .setMessage("Будут удалены только пакеты, у которых последняя ошибка — HTTP 401 и было не меньше пяти неудачных отправок. Остальные пакеты останутся в очереди.")
                    .setNegativeButton("Нет",null)
                    .setPositiveButton("Да",(dialog,which)->service.clearRejectedUploadFailures(removed->{
                        if(!visible)return;
                        if(removed<0){showError("Не удалось удалить отклонённые пакеты.");return;}
                        js("window.showUploadFailuresCleared("+removed+")");
                    })).show();
        });}
        @JavascriptInterface public void identity(){main.post(()->{if(visible&&service!=null)service.exportIdentity(value->{if(!visible)return;if(value==null){showError("Ключ недоступен или операция ещё выполняется");return;}android.content.ClipboardManager clipboard=getSystemService(android.content.ClipboardManager.class);clipboard.setPrimaryClip(android.content.ClipData.newPlainText("A06 public key",value));js("window.showIdentity("+JSONObject.quote(value)+")");});});}
        @JavascriptInterface public void checkUpdate(){main.post(()->{if(visible&&updates!=null)updates.check();});}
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
            public void available(String version,String notes){main.post(()->{if(visible)showUpdatePrompt(version,notes);});}
            public void progress(long received,long total){main.post(()->{if(visible){showDownloadProgress(received,total);js("window.setUpdateProgress&&window.setUpdateProgress("+received+","+total+")");}});}
            public void ready(String version){main.post(()->{if(visible){dismissDownloadDialog();js("window.setUpdateStatus&&window.setUpdateStatus("+JSONObject.quote("Версия "+version+" загружена. Открываю системную установку Android.")+")");updates.install();}});}
            public void failed(String text){main.post(()->{dismissDownloadDialog();if(visible)js("window.setUpdateStatus&&window.setUpdateStatus("+JSONObject.quote(text)+")");});}
            public void launchInstaller(Intent intent){main.post(()->{if(!visible)return;retryInstallAfterPermission=android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES.equals(intent.getAction());try{startActivity(intent);}catch(Exception e){retryInstallAfterPermission=false;failed("Не удалось открыть системную установку. Загрузи обновление заново.");}});}
        });web=new WebView(this);web.setBackgroundColor(0xff0b1116);
        WebSettings settings=web.getSettings();settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(false);settings.setDatabaseEnabled(false);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);settings.setBlockNetworkLoads(true);settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);settings.setSupportZoom(false);
        web.addJavascriptInterface(new Actions(),"VehicleActions");web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest request){return true;}
            @Override public void onPageFinished(WebView v,String url){renderState();}
        });setContentView(web);
        try(InputStream in=getAssets().open("dashboard.html")){ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1)bytes.write(b,0,n);web.loadDataWithBaseURL("https://appassets.androidplatform.net/",bytes.toString("UTF-8"),"text/html","UTF-8",null);}catch(IOException e){finish();}
    }
    private void showUpdatePrompt(String version,String notes){
        if(updatePrompt!=null)updatePrompt.dismiss();
        retryInstallAfterPermission=false;
        String message="Обнаружена новая версия "+version+". Обновить?"+(notes.isEmpty()?"":"\n\n"+notes);
        updatePrompt=new AlertDialog.Builder(this).setTitle("Обновление приложения").setMessage(message)
                .setNegativeButton("Нет",null).setPositiveButton("Обновить",(dialog,which)->updates.download()).create();
        updatePrompt.setOnDismissListener(dialog->updatePrompt=null);
        updatePrompt.show();
    }
    private void showDownloadProgress(long received,long total){
        if(downloadDialog==null){
            LinearLayout content=new LinearLayout(this);int padding=(int)(24*getResources().getDisplayMetrics().density);content.setPadding(padding,padding,padding,0);content.setOrientation(LinearLayout.VERTICAL);
            downloadProgress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);downloadProgress.setMax(100);content.addView(downloadProgress,new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,LinearLayout.LayoutParams.WRAP_CONTENT));
            downloadText=new TextView(this);content.addView(downloadText,new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,LinearLayout.LayoutParams.WRAP_CONTENT));
            downloadDialog=new AlertDialog.Builder(this).setTitle("Загрузка обновления").setView(content).setCancelable(false).create();
            downloadDialog.setCanceledOnTouchOutside(false);downloadDialog.show();
        }
        int percent=total>0?(int)Math.min(100,received*100/total):0;downloadProgress.setProgress(percent);
        downloadText.setText(percent+"% · "+(received+1023)/1024+" КБ из "+(total+1023)/1024+" КБ");
    }
    private void dismissDownloadDialog(){if(downloadDialog!=null){downloadDialog.dismiss();downloadDialog=null;downloadProgress=null;downloadText=null;}}
    private void renderState(){if(snapshot!=null)js("window.applySnapshot("+snapshot+")");if(state!=null)js("window.applyServiceState("+state+")");}
    private void showError(String error){js("window.showError("+JSONObject.quote(error)+")");}
    private void js(String command){if(web!=null&&!isDestroyed())web.evaluateJavascript(command,null);}
    @Override protected void onStart(){super.onStart();visible=true;try{bound=bindService(new Intent(this,TelemetryService.class),connection,Context.BIND_AUTO_CREATE);}catch(RuntimeException e){showError("Не удалось подключить службу");}}
    @Override protected void onStop(){visible=false;pendingAuto=false;if(service!=null)service.unobserve(observer);service=null;if(bound){bound=false;unbindService(connection);}super.onStop();}
    @Override protected void onDestroy(){snapshot=null;state=null;if(updatePrompt!=null)updatePrompt.dismiss();dismissDownloadDialog();if(updates!=null){updates.close();updates=null;}if(web!=null){web.removeJavascriptInterface("VehicleActions");web.clearCache(true);web.destroy();web=null;}super.onDestroy();}
}
