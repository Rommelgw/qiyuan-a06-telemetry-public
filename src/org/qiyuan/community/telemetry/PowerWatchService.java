package org.qiyuan.community.telemetry;
import android.app.Service;
import android.car.Car;
import android.car.hardware.CarPropertyValue;
import android.car.hardware.property.CarPropertyManager;
import android.content.Intent;
import android.os.*;
import java.util.concurrent.*;
/** Passive ONCHANGE ignition subscription. No recurring reads, control calls or wake locks. */
public final class PowerWatchService extends Service {
    static final int WATCH=1,REFRESH=2,STATE=3,UNKNOWN=4,GEAR=5,GEAR_UNKNOWN=6;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private volatile boolean closed,subscribed;private boolean started;private volatile Car car;private volatile CarPropertyManager manager;
    private Messenger client;private boolean refreshing;private int ticket;private long lastTimestamp=-1,gearTimestamp=-1;
    private final Runnable timeout=()->{close();android.os.Process.killProcess(android.os.Process.myPid());};
    private final CarPropertyManager.CarPropertyEventCallback callback=new CarPropertyManager.CarPropertyEventCallback(){
        public synchronized void onChangeEvent(CarPropertyValue value){
            if(value==null){send(UNKNOWN,0);return;}
            if(!closed&&subscribed&&value.getPropertyId()==1082135296&&value.getAreaId()==0){
                if(value.getTimestamp()<gearTimestamp)return;gearTimestamp=value.getTimestamp();
                int gear=value.getStatus()==CarPropertyValue.STATUS_AVAILABLE?ParkPolicy.fromManufacturer(value.getValue()):-1;
                if(gear>=0)send(GEAR,gear);else if(gear!=-2)send(GEAR_UNKNOWN,0);
                return;
            }
            if(closed||!subscribed||value.getPropertyId()!=289408009||value.getAreaId()!=0)return;
            if(value.getTimestamp()<lastTimestamp)return;lastTimestamp=value.getTimestamp();
            if(value.getStatus()==CarPropertyValue.STATUS_AVAILABLE&&value.getValue() instanceof Integer)send(STATE,(Integer)value.getValue());else send(UNKNOWN,0);
        }
        public void onErrorEvent(int property,int area){if(property==289408009)send(UNKNOWN,0);else if(property==1082135296)send(GEAR_UNKNOWN,0);}
    };
    private final Messenger messenger=new Messenger(new Handler(Looper.getMainLooper()){
        public void handleMessage(Message msg){if(closed)return;
            if(msg.what==WATCH){client=msg.replyTo;ticket=msg.getData().getInt("ticket");if(!started){started=true;connect();}else refresh();}
            else if(msg.what==REFRESH)refresh();
        }
    });
    private void connect(){
        main.postDelayed(timeout,30000);
        try{car=Car.createCar(this,main,Car.CAR_WAIT_TIMEOUT_DO_NOT_WAIT,(connected,ready)->{
            if(closed)return;
            if(!ready){subscribed=false;manager=null;gearTimestamp=-1;send(GEAR_UNKNOWN,0);send(UNKNOWN,0);return;}
            try{worker.execute(()->{
                try{
                    CarPropertyManager m=(CarPropertyManager)connected.getCarManager(Car.PROPERTY_SERVICE);
                    if(closed)return;manager=m;
                    subscribed=m.registerCallback(callback,289408009,CarPropertyManager.SENSOR_RATE_ONCHANGE);
                    if(!subscribed){manager=null;throw new IllegalStateException("Ignition subscription unavailable");}
                    read();
                    // Stock DriveModel observes ID_DRIVE_GEAR_VALUE: [gear, validity], P=1, valid=0.
                    // Independent optional read-only subscription; failure does not stop ignition observation.
                    try{if(!m.registerCallback(callback,1082135296,CarPropertyManager.SENSOR_RATE_ONCHANGE))send(GEAR_UNKNOWN,0);
                        else readGear();
                    }catch(Exception|LinkageError e){send(GEAR_UNKNOWN,0);}
                }catch(Exception|LinkageError e){send(UNKNOWN,0);}
                finally{main.post(()->main.removeCallbacks(timeout));}
            });}catch(RejectedExecutionException ignored){}
        });}catch(Exception|LinkageError e){main.removeCallbacks(timeout);send(UNKNOWN,0);}
    }
    private void refresh(){
        if(refreshing||closed||manager==null)return;refreshing=true;main.postDelayed(timeout,5000);
        worker.execute(()->{try{read();readGear();}finally{main.post(()->{refreshing=false;main.removeCallbacks(timeout);});}});
    }
    private void readGear(){try{CarPropertyManager m=manager;if(m==null||closed)return;CarPropertyValue<?> value=m.getProperty(1082135296,0);if(value==null)send(GEAR_UNKNOWN,0);else callback.onChangeEvent(value);}catch(Exception|LinkageError e){send(GEAR_UNKNOWN,0);}}
    private void read(){try{CarPropertyManager m=manager;if(m==null||closed)return;CarPropertyValue<?> value=m.getProperty(289408009,0);callback.onChangeEvent(value);}catch(Exception|LinkageError e){send(UNKNOWN,0);}}
    private void send(int what,int state){main.post(()->{if(!closed&&client!=null)try{Message m=Message.obtain(null,what,state,0);Bundle b=new Bundle();b.putInt("ticket",ticket);m.setData(b);client.send(m);}catch(RemoteException ignored){}});}
    private void close(){
        if(closed)return;closed=true;main.removeCallbacksAndMessages(null);
        worker.execute(()->{try{if(manager!=null)manager.unregisterCallback(callback);}catch(Exception ignored){}finally{try{if(car!=null)car.disconnect();}catch(Exception ignored){}}});
        worker.shutdown();
    }
    @Override public IBinder onBind(Intent intent){return messenger.getBinder();}
    @Override public boolean onUnbind(Intent intent){close();stopSelf();main.postDelayed(()->android.os.Process.killProcess(android.os.Process.myPid()),300);return false;}
    @Override public void onDestroy(){close();super.onDestroy();}
}
