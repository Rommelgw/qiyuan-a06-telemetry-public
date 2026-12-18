package org.qiyuan.community.telemetry;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import org.json.*;

/** Single owner for manual/automatic reads. Lives in foreground only while user enabled polling. */
public final class TelemetryService extends Service {
    static final String RESTORE="org.qiyuan.community.telemetry.RESTORE",START="org.qiyuan.community.telemetry.START_AUTO",STOP="org.qiyuan.community.telemetry.STOP_AUTO";
    private static final long INITIAL_SNAPSHOT_FALLBACK_MS=15000L;
    interface Observer {void changed(String snapshot,String state);void progress(int n,int total);}
    final class LocalBinder extends Binder {TelemetryService service(){return TelemetryService.this;}}
    private final Handler main=new Handler(Looper.getMainLooper());
    private final LocalBinder binder=new LocalBinder();private Observer observer;
    private TelemetryUploader uploader;private final String bootSession=java.util.UUID.randomUUID().toString();private String driveSession=java.util.UUID.randomUUID().toString(),nextEvent="resume";private long eventSequence;private int powerState=-1;private boolean seenPower,powered;
    private LocationSampler location;private RouteTracker routeTracker;private final RouteBatch<JSONObject> routePoints=new RouteBatch<>();private boolean routeFirstPointPersisted;private int routeIgnition=4;private Messenger capture;private boolean captureBound,busy,automatic,locationEnabled;
    private boolean cycleEnergy,parked,energyBaselinePending;private long lastEnergyCapture;private String energySessionId,cycleEnergySessionId;
    private final Runnable routeFlush=this::flushRoutePoints;
    private final Runnable energyTick=this::beginEnergy;
    private int interval=PollPolicy.DEFAULT_MINUTES,request;private long cycleStarted,lastCaptureEnd;private JSONObject snapshot, lastAutomaticSnapshot;
    private String message="Автоопрос выключен";private boolean cycleAutomatic;
    private boolean armed,watchBound,powerRebindScheduled;private final IgnitionGate ignition=new IgnitionGate();private Messenger watcher;private int watchTicket,powerRebindFailures;
    private final Runnable powerRebind=()->{powerRebindScheduled=false;if(armed&&awake())watchPower();};
    private final ParkPolicy parking=new ParkPolicy();private boolean cyclePark;
    private final StartupPolicy startup=new StartupPolicy();private StartupDiagnostics diagnostics;
    private JSONObject startupReport;private boolean diagnosticsBusy,startupSent;private long startupWindow;private int diagnosticsTicket;
    private void resetStartup(){startup.reset();startupReport=null;startupSent=false;startupWindow=0;cancelDiagnostics();}
    private void cancelDiagnostics(){diagnosticsTicket++;diagnosticsBusy=false;if(diagnostics!=null)diagnostics.cancel();}
    private final Runnable resumeCheck=()->refreshPower();
    private final Messenger powerReplies=new Messenger(new Handler(Looper.getMainLooper()){
        public void handleMessage(Message msg){
            if(!armed||!watchBound||msg.getData().getInt("ticket",-1)!=watchTicket)return;
            if(msg.what==PowerWatchService.GEAR){
                if(!powered||!ignition.allows()||!awake()){parking.reset();parked=false;closeEnergySession();return;}
                parked=msg.arg1==4;
                if(parked){
                    if(energySessionId==null){energySessionId=java.util.UUID.randomUUID().toString();energyBaselinePending=true;lastEnergyCapture=0;}
                    scheduleEnergy();
                }else closeEnergySession();
                boolean enteredPark=parking.update(msg.arg1);
                if(enteredPark&&automatic){finishRouteAtPark();schedule();}return;
            }
            if(msg.what==PowerWatchService.GEAR_UNKNOWN){parking.reset();parked=false;closeEnergySession();return;}
            if(msg.what==PowerWatchService.STATE){
                int value=msg.arg1;boolean wasPowered=powered;powerState=value;ignition.update(value);
                if(PollPolicy.ignitionOn(value)){
                    if(!powered){resetStartup();snapshot=null;lastAutomaticSnapshot=null;nextEvent=seenPower?"vehicle_on":"resume";driveSession=java.util.UUID.randomUUID().toString();energyBaselinePending=true;lastEnergyCapture=0;parked=false;energySessionId=null;}powered=true;seenPower=true;startup.on(SystemClock.elapsedRealtime());if(startupWindow==0)startupWindow=Math.max(System.currentTimeMillis()-SystemClock.elapsedRealtime(),System.currentTimeMillis()-120000);
                    if(ignition.allows()&&awake())activate();
                }else{
                    boolean off=value==1||value==2||value==3;
                    if(wasPowered||automatic||!off)pauseCollection(off?"Автомобиль выключен · ожидание следующего включения":"Статус питания неизвестен · сбор приостановлен",off);
                    if(off){powered=false;seenPower=true;if(wasPowered&&awake())sendEvent("vehicle_off",3000);location.clear();resetStartup();}
                }
            }else{ignition.invalidate();pauseCollection("Статус питания недоступен · сбор приостановлен");}
        }
    });
    private final ServiceConnection powerConnection=new ServiceConnection(){
        public void onServiceConnected(ComponentName n,IBinder b){
            if(!armed||!watchBound)return;watcher=new Messenger(b);
            try{Message m=Message.obtain(null,PowerWatchService.WATCH);m.replyTo=powerReplies;Bundle args=new Bundle();args.putInt("ticket",watchTicket);m.setData(args);watcher.send(m);stopPowerRebind();}
            catch(RemoteException e){recoverPowerWatcher("Не удалось подключить наблюдатель питания");}
        }
        public void onServiceDisconnected(ComponentName n){recoverPowerWatcher("Соединение со службой питания потеряно");}
        public void onNullBinding(ComponentName n){recoverPowerWatcher("Наблюдатель питания недоступен");}
        public void onBindingDied(ComponentName n){recoverPowerWatcher("Наблюдатель питания отключён");}
    };
    private void watchPower(){
        if(!armed||watchBound)return;
        main.removeCallbacks(powerRebind);powerRebindScheduled=false;watchTicket++;
        try{watchBound=bindService(new Intent(this,PowerWatchService.class),powerConnection,Context.BIND_AUTO_CREATE);if(!watchBound){pauseCollection("Не удалось наблюдать питание автомобиля");schedulePowerRebind();}}
        catch(RuntimeException e){watchBound=false;pauseCollection("Нет доступа к состоянию зажигания");schedulePowerRebind();}
    }
    private void releaseWatcher(){parking.reset();watchTicket++;watcher=null;ignition.invalidate();if(watchBound){watchBound=false;try{unbindService(powerConnection);}catch(Exception ignored){}}}
    private void stopPowerRebind(){main.removeCallbacks(powerRebind);powerRebindScheduled=false;powerRebindFailures=0;}
    private void schedulePowerRebind(){
        if(!armed||!awake()||watchBound||powerRebindScheduled)return;
        long delay=PollPolicy.powerRebindDelay(powerRebindFailures++);
        powerRebindScheduled=true;message="Восстанавливаю наблюдение питания";publish();main.postDelayed(powerRebind,delay);
    }
    private void recoverPowerWatcher(String why){releaseWatcher();if(!armed)return;pauseCollection(why);schedulePowerRebind();}
    private void refreshPower(){
        if(!armed||!awake())return;
        if(watcher==null){if(!watchBound)schedulePowerRebind();return;}
        try{watcher.send(Message.obtain(null,PowerWatchService.REFRESH));}catch(RemoteException e){recoverPowerWatcher("Не удалось проверить питание");}
    }
    private void activate(){
        if(!armed||automatic||!ignition.allows()||!awake())return;
        automatic=true;message="Автомобиль включён · автоопрос работает";
        try{promote();startRouteTracking();schedule();scheduleEnergy();publish();}catch(RuntimeException e){automatic=false;stopRouteTracking(false);main.removeCallbacks(energyTick);message="Android не разрешил режим сбора";publish();}
    }
    private void startRouteTracking(){
        if(!automatic||!locationEnabled||uploader==null||!uploader.enabled()||!canLocate())return;
        if(routeTracker==null)routeTracker=new RouteTracker(this,main,this::queueRoutePoint);
        routeIgnition=PollPolicy.ignitionOn(powerState)?powerState:4;
        routeTracker.start();
        if(routePoints.size()>=12)flushRoutePoints();else scheduleRouteFlush();
    }
    private void finishRouteAtPark(){
        if(routeTracker==null)return;
        routeTracker.finish();
        flushRoutePoints();
    }
    private void stopRouteTracking(boolean flush){stopRouteTracking(flush,false);}
    private void stopRouteTracking(boolean flush,boolean terminal){
        if(terminal&&routeTracker!=null)routeTracker.finish();
        if(routeTracker!=null)routeTracker.stop();
        main.removeCallbacks(routeFlush);
        if(flush)flushRoutePoints();
        routeFirstPointPersisted=false;
    }
    private void discardRoutePoints(){main.removeCallbacks(routeFlush);routePoints.clear();routeFirstPointPersisted=false;}
    private void queueRoutePoint(JSONObject point){
        if(routePoints.size()>=24&&!flushRoutePoints()){
            message="GPS-маршрут ожидает сохранения; новая точка не добавлена";
            publish();return;
        }
        routePoints.add(point);
        if(!routeFirstPointPersisted){
            if(flushRoutePoints())routeFirstPointPersisted=true;
        }else if(routePoints.size()>=12)flushRoutePoints();
        else if(routePoints.size()==1)scheduleRouteFlush();
    }
    private void scheduleRouteFlush(){
        if(routePoints.size()>0&&uploader!=null&&uploader.enabled()){
            main.removeCallbacks(routeFlush);main.postDelayed(routeFlush,60000);
        }
    }
    private boolean flushRoutePoints(){
        main.removeCallbacks(routeFlush);
        if(routePoints.size()==0)return true;
        if(uploader==null||!uploader.enabled())return false;
        try{
            java.util.List<JSONObject> batch=routePoints.snapshot();
            JSONArray points=new JSONArray();
            for(JSONObject point:batch)points.put(new JSONObject(point.toString()));
            String observedAt=points.getJSONObject(points.length()-1).getString("captured_at");
            long sequence=eventSequence+1;
            JSONObject event=new JSONObject().put("schema_version",1).put("app_version",AppVersion.read(this))
                .put("boot_session_id",bootSession).put("session_id",driveSession).put("event_seq",sequence)
                .put("event_kind","route").put("observed_at",observedAt)
                .put("observed_elapsed_ms",SystemClock.elapsedRealtime()).put("ignition",routeIgnition)
                .put("interval_seconds",interval*60).put("sample",JSONObject.NULL).put("route_points",points);
            if(routePoints.discardIfPersisted(batch,uploader.send(event,10000))){eventSequence=sequence;return true;}
        }catch(Exception ignored){}
        scheduleRouteFlush();
        return false;
    }
    private void pauseCollection(String why){pauseCollection(why,false);}
    private void pauseCollection(String why,boolean terminalRoutePoint){
        stopRouteTracking(true,terminalRoutePoint);
        parking.reset();parked=false;closeEnergySession();automatic=false;main.removeCallbacks(tick);main.removeCallbacks(energyTick);cancelDiagnostics();if(!startupSent)startupReport=null;cancelRead();message=why;
        if(armed)try{promote();}catch(RuntimeException ignored){}
        publish();
    }
    private void closeEnergySession(){energySessionId=null;main.removeCallbacks(energyTick);}
    private void scheduleEnergy(){
        main.removeCallbacks(energyTick);
        if(!automatic||uploader==null||!parked||energySessionId==null)return;
        long delay=PollPolicy.energyDelay(energyBaselinePending,parked,lastEnergyCapture,SystemClock.elapsedRealtime());
        if(delay>=0)main.postDelayed(energyTick,delay);
    }
    private void beginEnergy(){
        if(!automatic||!ignition.allows()||!awake()||!parked||energySessionId==null)return;
        if(busy){main.postDelayed(energyTick,1000);return;}
        begin(true,true);
    }
    private final Runnable tick=()->beginAutomatic();
    private void beginAutomatic(){
        if(!automatic||!ignition.allows()||!awake())return;
        if(!startupSent&&startup.remaining(SystemClock.elapsedRealtime())>0){schedule();return;}
        if(!startupSent&&startupReport==null){
            if(diagnosticsBusy)return;diagnosticsBusy=true;final int ticket=++diagnosticsTicket;
            message="Проверяю ошибки запуска";publish();
            diagnostics.collect(startupWindow,report->{
                if(ticket!=diagnosticsTicket||!automatic||!ignition.allows()||!awake())return;
                diagnosticsBusy=false;startupReport=report;publish();begin(true);
            });return;
        }
        // Do not overlap an event upload with the previous bounded attempt.
        if(parking.pending()&&startupSent&&uploader.busy()){main.removeCallbacks(tick);main.postDelayed(tick,1000);return;}
        begin(true);
    }
    private final Runnable timeout=()->fail("Чтение остановлено по лимиту времени");
    private final BroadcastReceiver sleepReceiver=new BroadcastReceiver(){public void onReceive(Context c,Intent i){
        String action=i.getAction();
        if(Intent.ACTION_SHUTDOWN.equals(action)){shutdownRuntime("Android выключается");return;}
        if(!awake()){ignition.sleep();pauseCollection("Система спит · сбор и GPS остановлены");powered=false;resetStartup();return;}
        // Screen state is only a trigger to re-check ignition, never proof that the car is off/on.
        if(Intent.ACTION_SCREEN_ON.equals(action)||Intent.ACTION_SCREEN_OFF.equals(action)||PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED.equals(action)){
            if(!Intent.ACTION_SCREEN_OFF.equals(action)){ignition.wake();pauseCollection("Проверяю питание после события системы");}
            main.removeCallbacks(resumeCheck);main.postDelayed(resumeCheck,500);
        }
    }};
    private final Messenger replies=new Messenger(new Handler(Looper.getMainLooper()){
        public void handleMessage(Message msg){
            if(!busy||msg.getData().getInt("request",-1)!=request)return;
            if(msg.what==CaptureService.PROGRESS){if(observer!=null)observer.progress(msg.arg1,msg.arg2);return;}
            if(msg.what!=CaptureService.RESULT)return;
            main.removeCallbacks(timeout);releaseCapture(false);lastCaptureEnd=SystemClock.elapsedRealtime();
            final int ticket=request;
            try{
                JSONObject result=new JSONObject(msg.getData().getString("snapshot","{}"));
                if(!"complete".equals(result.optString("status"))){fail(result.optString("error","Не удалось обновить данные"));return;}
                // Allow the isolated process to finish before enabling the next manual refresh.
                main.postDelayed(()->{
                    if(!busy||ticket!=request)return;
                    if(!awake()){pauseCollection("Система засыпает · сбор остановлен");return;}
                    if(cycleEnergy){complete(result);return;}
                    if(cycleAutomatic&&!startupSent){
                        if(locationEnabled)try{result.put("location",location.result("Первый снимок отправлен без ожидания координат"));}catch(Exception ignored){}
                        complete(result);return;
                    }
                    if(locationEnabled&&canLocate()&&(!cycleAutomatic||automatic)){
                        location.sample(PollPolicy.locationInterval(interval,cyclePark),cycleAutomatic,()->awake()&&(!cycleAutomatic||(automatic&&ignition.allows())),point->{if(busy&&ticket==request){try{result.put("location",point);}catch(Exception ignored){}complete(result);}});
                    }else{
                        if(locationEnabled)try{result.put("location",location.result("Для координат при автозапуске разреши геолокацию «Всегда» в Android"));}catch(Exception ignored){}
                        complete(result);
                    }
                },500);
            }catch(Exception e){fail("Не удалось разобрать ответ читателя");}
        }
    });
    private final ServiceConnection connection=new ServiceConnection(){
        public void onServiceConnected(ComponentName name,IBinder b){
            if(!busy||!awake()){releaseCapture(true);if(busy)pauseCollection("Система засыпает · сбор остановлен");return;}
            capture=new Messenger(b);
            try{Message m=Message.obtain(null,CaptureService.START);m.arg1=cycleEnergy?CaptureService.ENERGY_CAPTURE:cycleAutomatic?CaptureService.AUTOMATIC_CAPTURE:CaptureService.MANUAL_CAPTURE;m.replyTo=replies;Bundle args=new Bundle();args.putInt("request",request);m.setData(args);capture.send(m);}
            catch(RemoteException e){fail("Связь с читателем прервана");}
        }
        public void onServiceDisconnected(ComponentName n){if(busy&&capture!=null)fail("Читатель завершился без ответа");}
        public void onNullBinding(ComponentName n){fail("Читатель недоступен");}
        public void onBindingDied(ComponentName n){fail("Соединение с читателем закрыто");}
    };
    @Override public void onCreate(){
        super.onCreate();diagnostics=new StartupDiagnostics(this,main);location=new LocationSampler(this,main);uploader=new TelemetryUploader(this,main,this::publish);
        interval=PollPolicy.minutes(getSharedPreferences("options",0).getInt("interval",PollPolicy.DEFAULT_MINUTES));
        locationEnabled=getSharedPreferences("options",0).getBoolean("location",PollPolicy.DEFAULT_LOCATION);
        IntentFilter f=new IntentFilter();f.addAction(Intent.ACTION_SCREEN_OFF);f.addAction(Intent.ACTION_SCREEN_ON);f.addAction(Intent.ACTION_SHUTDOWN);f.addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(sleepReceiver,f,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(sleepReceiver,f);
        NotificationChannel channel=new NotificationChannel("polling","Фоновый опрос автомобиля",NotificationManager.IMPORTANCE_LOW);
        channel.setSound(null,null);channel.enableVibration(false);getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }
    @Override public IBinder onBind(Intent intent){return binder;}
    @Override public boolean onUnbind(Intent intent){observer=null;if(!automatic)cancelRead();return true;}
    @Override public int onStartCommand(Intent intent,int flags,int id){
        String action=intent==null?RESTORE:intent.getAction();
        if(STOP.equals(action)){stopPolling("Автозапуск выключен");return START_NOT_STICKY;}
        if(!START.equals(action)&&!RESTORE.equals(action))return START_NOT_STICKY;
        if(START.equals(action))getSharedPreferences("options",0).edit().putBoolean("auto_enabled",true).apply();
        if(!getSharedPreferences("options",0).getBoolean("auto_enabled",PollPolicy.DEFAULT_AUTOSTART)){shutdownRuntime("Автозапуск выключен");return START_NOT_STICKY;}

        armed=true;message="Ожидание состояния зажигания";
        try{promote();watchPower();if(watcher!=null)refreshPower();publish();}
        catch(RuntimeException e){shutdownRuntime("Android запретил автозапуск. Проверь разрешения приложения.");return START_NOT_STICKY;}
        return START_STICKY;
    }
    void observe(Observer value){observer=value;refreshPermissions();}
    void refreshPermissions(){
        if(armed&&automatic&&locationEnabled){
            try{promote();}catch(RuntimeException e){message="Проверь разрешения Android для фоновой геолокации";}
        }
        publish();
    }
    void unobserve(Observer value){if(observer==value)observer=null;}
    boolean running(){return automatic;}
    void manual(){begin(false);}
    void cancel(){cancelRead();message="Обновление отменено";if(automatic)schedule();publish();}
    void configure(int minutes,boolean coordinates){
        interval=PollPolicy.minutes(minutes);locationEnabled=coordinates;
        getSharedPreferences("options",0).edit().putInt("interval",interval).putBoolean("location",coordinates).apply();
        // Changing location mode while a read is active must not leave a cancelled callback holding busy=true.
        if(busy)cancelRead();
        if(!coordinates){stopRouteTracking(true);location.clear();snapshot=null;lastAutomaticSnapshot=null;}
        if(armed){try{promote();if(automatic){startRouteTracking();schedule();}}catch(RuntimeException e){stopPolling("Не удалось изменить режим фоновой службы");}}
        publish();
    }
    private boolean awake(){PowerManager p=getSystemService(PowerManager.class);return p!=null&&!p.isDeviceIdleMode();}
    private boolean canLocate(){return location.permitted()&&(observer!=null||checkSelfPermission(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED);}
    private void begin(boolean auto){begin(auto,false);}
    private void begin(boolean auto,boolean energy){
        if(busy||(auto&&(!automatic||!ignition.allows())))return;
        if(!energy&&auto&&!startupSent&&(startup.remaining(SystemClock.elapsedRealtime())>0||startupReport==null)){schedule();return;}
        if(!awake()){pauseCollection("Система спит · сбор приостановлен");return;}
        // Avoid rebinding to the :capture instance during its final 250-ms shutdown.
        if(SystemClock.elapsedRealtime()-lastCaptureEnd<750){message="Читатель завершает предыдущий запрос";if(automatic){if(energy)main.postDelayed(energyTick,1000);else{main.removeCallbacks(tick);main.postDelayed(tick,1000);}}publish();return;}
        main.removeCallbacks(tick);main.removeCallbacks(energyTick);busy=true;cycleAutomatic=auto;cycleEnergy=energy;cycleEnergySessionId=energy?energySessionId:null;cyclePark=!energy&&auto&&startupSent&&parking.pending()&&parking.consume();
        long now=SystemClock.elapsedRealtime();
        // An extra parked capture preserves the regular cadence; a due one satisfies both triggers.
        if(!energy&&(!cyclePark||PollPolicy.delay(interval,cycleStarted,now)<=1000))cycleStarted=now;
        request++;
        message=energy?"Сохраняю энергию прогрева…":cyclePark?"Парковка · внеочередное обновление…":auto?"Автоматическое обновление…":"Обновление по кнопке…";publish();main.postDelayed(timeout,energy?10000:23000);
        try{captureBound=bindService(new Intent(this,CaptureService.class),connection,Context.BIND_AUTO_CREATE);if(!captureBound)fail("Не удалось запустить читатель");}
        catch(RuntimeException e){fail("Не удалось запустить читатель");}
    }
    private void complete(JSONObject result){
        try{result.put("sample_id",java.util.UUID.randomUUID().toString());}catch(Exception ignored){}
        boolean energy=cycleEnergy;busy=false;message=energy?"Энергия прогрева сохранена":"Последний снимок получен";
        if(energy){
            if(!parked||cycleEnergySessionId==null||!cycleEnergySessionId.equals(energySessionId)){
                cycleEnergySessionId=null;
                message="Энергетический замер отменён после смены передачи";
                if(automatic)scheduleEnergy();publish();return;
            }
            lastEnergyCapture=SystemClock.elapsedRealtime();energyBaselinePending=false;
            if(automatic)sendEvent("energy",10000,result,cycleEnergySessionId);
            cycleEnergySessionId=null;scheduleEnergy();if(automatic)schedule();publish();return;
        }
        snapshot=result;
        if(cyclePark&&SystemClock.elapsedRealtime()-cycleStarted>=interval*60000L)cycleStarted=SystemClock.elapsedRealtime();
        if(cycleAutomatic&&automatic){lastAutomaticSnapshot=result;if(!startupSent&&startupReport!=null)try{startupReport.put("telemetry_read_status","complete");}catch(JSONException ignored){}boolean queued=sendEvent(cyclePark?"parked":nextEvent,10000,lastAutomaticSnapshot);if(!startupSent&&queued&&diagnostics!=null)diagnostics.acknowledgeCrashReports(startupReport);if(!cyclePark){startupSent=true;nextEvent="periodic";}}
        if(automatic)schedule();publish();
    }
    private void sendEvent(String kind,int deadline){sendEvent(kind,deadline,lastAutomaticSnapshot);}
    private boolean sendEvent(String kind,int deadline,JSONObject sample){return sendEvent(kind,deadline,sample,null);}
    private boolean sendEvent(String kind,int deadline,JSONObject sample,String energyId){
        if(uploader==null)return false;
        try{JSONObject event=new JSONObject().put("schema_version",1).put("app_version",AppVersion.read(this)).put("boot_session_id",bootSession).put("session_id",driveSession).put("event_seq",++eventSequence).put("event_kind",kind).put("observed_at",java.time.Instant.now().toString()).put("observed_elapsed_ms",SystemClock.elapsedRealtime()).put("ignition",powerState).put("interval_seconds",interval*60).put("sample",sample==null?JSONObject.NULL:new JSONObject(sample.toString()));if("energy".equals(kind)&&energyId!=null)event.put("energy_session_id",energyId);if(!startupSent&&!"vehicle_off".equals(kind)&&!"energy".equals(kind)&&startupReport!=null)event.put("startup_diagnostics",new JSONObject(startupReport.toString()));return uploader.send(event,deadline);}catch(Exception ignored){return false;}
    }
    void configureUpload(String address,boolean enabled)throws Exception{uploader.configure(address,enabled);if(enabled)startRouteTracking();else{stopRouteTracking(false);discardRoutePoints();}scheduleEnergy();if(automatic)schedule();}
    void uploadNow(){uploader.sendNow();}
    String uploadFailures(){return uploader==null?"[]":uploader.failedItems();}
    String uploadFailure(long id){return uploader==null?"":uploader.failedItem(id);}
    void clearRejectedUploadFailures(java.util.function.IntConsumer callback){
        if(uploader==null){callback.accept(-1);return;}
        uploader.clearRejected(callback);
    }
    void exportIdentity(java.util.function.Consumer<String> callback){uploader.export(callback);}

    private void fail(String reason){boolean wasAutomatic=automatic,automaticRead=cycleAutomatic,wasEnergy=cycleEnergy,sendFailure=false;
        if(wasEnergy){
            cancelRead();cycleEnergySessionId=null;energyBaselinePending=false;lastEnergyCapture=SystemClock.elapsedRealtime();message="Не удалось сохранить энергию прогрева";scheduleEnergy();if(automatic)schedule();publish();return;
        }
        if(automaticRead&&automatic&&!startupSent&&startupReport!=null&&ignition.allows()&&awake()){
            try{startupReport.put("telemetry_read_status","failed");}catch(JSONException ignored){}
            startupSent=true;sendFailure=true;
        }
        cancelRead();message=reason;
        if(wasAutomatic&&automaticRead){ignition.invalidate();pauseCollection(reason);}
        else{if(wasAutomatic)schedule();publish();}
        if(sendFailure){startupSent=false;if(sendEvent(nextEvent,10000,null)&&diagnostics!=null)diagnostics.acknowledgeCrashReports(startupReport);startupSent=true;nextEvent="periodic";}
    }
    private void schedule(){
        main.removeCallbacks(tick);if(!automatic)return;
        scheduleEnergy();
        if(!startupSent&&energyBaselinePending){
            main.postDelayed(tick,INITIAL_SNAPSHOT_FALLBACK_MS);
            return;
        }
        long now=SystemClock.elapsedRealtime(),delay=startupSent?PollPolicy.delay(interval,cycleStarted,now):startup.remaining(now);
        if(startupSent&&parking.pending())delay=Math.min(delay,Math.max(1,750-(now-lastCaptureEnd)));
        main.postDelayed(tick,delay);
    }
    private void releaseCapture(boolean cancel){
        if(cancel&&capture!=null)try{capture.send(Message.obtain(null,CaptureService.CANCEL));}catch(RemoteException ignored){}
        capture=null;if(captureBound){captureBound=false;try{unbindService(connection);}catch(IllegalArgumentException ignored){}}
    }
    private void cancelRead(){request++;main.removeCallbacks(timeout);location.cancel();if(busy)lastCaptureEnd=SystemClock.elapsedRealtime();busy=false;cycleEnergy=false;releaseCapture(true);}
    void stopPolling(String why){getSharedPreferences("options",0).edit().putBoolean("auto_enabled",false).apply();shutdownRuntime(why);}
    private void shutdownRuntime(String why){stopRouteTracking(true);resetStartup();armed=false;automatic=false;main.removeCallbacks(tick);main.removeCallbacks(resumeCheck);cancelRead();if(uploader!=null)uploader.cancel();stopPowerRebind();releaseWatcher();message=why;stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();publish();}
    private void promote(){
        Intent open=new Intent(this,MainActivity.class);
        PendingIntent content=PendingIntent.getActivity(this,1,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,TelemetryService.class).setAction(STOP),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification n=new Notification.Builder(this,"polling").setSmallIcon(R.drawable.ic_status).setContentTitle(automatic?"A06 · опрос раз в "+interval+" мин":"A06 · ожидание включения автомобиля")
            .setContentText(automatic?"Сбор включён · без истории":"Сбор и GPS выключены · ожидание событий питания").setContentIntent(content).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(new Notification.Action.Builder(null,"Остановить",stop).build()).build();
        int type=Build.VERSION.SDK_INT>=34?ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE:0;
        if(automatic&&locationEnabled&&canLocate())type|=ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
        startForeground(13,n,type);
    }
    String state(){JSONObject s=new JSONObject();try{s.put("automatic",armed).put("collecting",automatic).put("autostart_enabled",getSharedPreferences("options",0).getBoolean("auto_enabled",PollPolicy.DEFAULT_AUTOSTART)).put("background_location_permission",checkSelfPermission(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED).put("busy",busy).put("interval",interval).put("location_enabled",locationEnabled)
        .put("energy_baseline_pending",energyBaselinePending).put("energy_parked",parked).put("energy_last_capture_elapsed_ms",lastEnergyCapture).put("startup_diagnostics",startupReport==null?JSONObject.NULL:startupReport).put("startup_wait_seconds",automatic&&!startupSent?(startup.remaining(SystemClock.elapsedRealtime())+999)/1000:0).put("diagnostics_busy",diagnosticsBusy).put("upload",uploader.state()).put("location_permission",location.permitted()).put("location_minutes",interval).put("message",message);}catch(Exception ignored){}return s.toString();}
    private void publish(){if(observer!=null)observer.changed(snapshot==null?null:snapshot.toString(),state());}
    @Override public void onDestroy(){stopRouteTracking(true);if(diagnostics!=null)diagnostics.close();armed=false;automatic=false;stopPowerRebind();releaseWatcher();main.removeCallbacksAndMessages(null);cancelRead();if(uploader!=null)uploader.close();location.clear();observer=null;try{unregisterReceiver(sleepReceiver);}catch(Exception ignored){}super.onDestroy();}
}
