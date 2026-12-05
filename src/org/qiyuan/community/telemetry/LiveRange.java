package org.qiyuan.community.telemetry;

import android.car.Car;
import android.car.hardware.CarPropertyValue;
import android.car.hardware.property.CarPropertyManager;
import android.content.Context;
import android.os.*;
import org.json.*;
import java.lang.reflect.Array;
import java.util.function.Consumer;

/** Foreground-only. The only output is a view model passed to the local WebView. */
final class LiveRange {
    private static final int POWER=289408009, BCU=1100154624, REEV=1093693952,
            ENERGY=1092636672, FUEL=1093739520;
    private static final int[] IDS={BCU,REEV,ENERGY,FUEL};
    private final HandlerThread thread=new HandlerThread("A06-range");
    private final Handler io,main=new Handler(Looper.getMainLooper());
    private final Context context;
    private final Consumer<String> display;
    private volatile boolean closed;
    private Car car;
    private CarPropertyManager manager;
    private boolean on,waiting;
    private final JSONObject view=new JSONObject();

    LiveRange(Context app,Consumer<String> display){
        this.context=app;this.display=display;
        thread.start();io=new Handler(thread.getLooper());
        io.post(this::connect);
    }
    private void connect(){
        if(closed)return;
        try{
            car=Car.createCar(context,io,Car.CAR_WAIT_TIMEOUT_DO_NOT_WAIT,(c,ready)->{
                if(!closed)io.post(()->{
                    if(closed)return;
                    release();
                    if(!ready)return;
                    try{
                        manager=(CarPropertyManager)c.getCarManager(Car.PROPERTY_SERVICE);
                        if(manager==null)return;
                        if(!manager.registerCallback(power,POWER,CarPropertyManager.SENSOR_RATE_ONCHANGE))return;
                        power.onChangeEvent(manager.getProperty(POWER,0));
                    }catch(Exception|LinkageError e){release();}
                });
            });
        }catch(Exception|LinkageError ignored){release();}
    }
    private final CarPropertyManager.CarPropertyEventCallback power=new CarPropertyManager.CarPropertyEventCallback(){
        public void onChangeEvent(CarPropertyValue v){
            boolean enabled=v!=null&&v.getPropertyId()==POWER&&v.getAreaId()==0&&v.getStatus()==CarPropertyValue.STATUS_AVAILABLE
                    &&v.getValue() instanceof Integer&&PollPolicy.ignitionOn((Integer)v.getValue());
            if(!closed)io.post(()->setPower(enabled));
        }
        public void onErrorEvent(int id,int area){if(!closed)io.post(()->setPower(false));}
    };
    private final CarPropertyManager.CarPropertyEventCallback values=new CarPropertyManager.CarPropertyEventCallback(){
        public void onChangeEvent(CarPropertyValue v){
            if(!closed&&v!=null&&v.getAreaId()==0)io.post(()->accept(v.getPropertyId(),v));
        }
        public void onErrorEvent(int id,int area){if(!closed&&area==0)io.post(()->accept(id,null));}
    };
    private void setPower(boolean enabled){
        if(closed||manager==null||on==enabled)return;
        if(!enabled){stopData();return;}
        on=true;
        for(int id:IDS){
            if(closed)return;
            try{manager.registerCallback(values,id,CarPropertyManager.SENSOR_RATE_ONCHANGE);}
            catch(Exception|LinkageError ignored){} // The bounded foreground read can still work.
        }
        refresh.run();
    }
    // Initial values and a periodic check for firmware that omits change notifications.
    private final Runnable refresh=new Runnable(){public void run(){
        for(int id:IDS){
            if(closed||!on||manager==null)return;
            try{accept(id,manager.getProperty(id,0));}catch(Exception|LinkageError e){accept(id,null);}
        }
        if(!closed&&on)io.postDelayed(this,15000);
    }};
    private void accept(int id,CarPropertyValue v){
        if(!on||closed)return;
        String name=id==BCU?"battery":id==REEV?"tank":id==ENERGY?"electric":id==FUEL?"fuel":null;
        if(name==null)return;
        Object a=v!=null&&v.getPropertyId()==id&&v.getAreaId()==0&&v.getStatus()==CarPropertyValue.STATUS_AVAILABLE?v.getValue():null;
        view.remove(name);
        if(a instanceof int[]||a instanceof Integer[]){
            int n=Array.getLength(a);
            int[] fields=id==BCU?new int[]{3}:id==REEV?new int[]{1,2,3,5,6}:new int[]{8,9,10,12};
            if((id==BCU&&n>=6)||(id==REEV&&n==20)||(id==ENERGY&&n==24)||(id==FUEL&&n==28)){
                JSONArray result=new JSONArray();
                for(int i:fields)result.put(Array.get(a,i));
                try{view.put(name,result);}catch(JSONException ignored){}
            }
        }
        if(!waiting){waiting=true;io.postDelayed(flush,500);}
    }
    private final Runnable flush=()->{
        waiting=false;
        if(!closed&&on)publish(view.toString());
    };
    private void publish(String json){main.post(()->{if(!closed)display.accept(json);});}
    private void stopData(){
        on=false;waiting=false;io.removeCallbacks(refresh);io.removeCallbacks(flush);
        if(manager!=null)try{manager.unregisterCallback(values);}catch(Exception|LinkageError ignored){}
        for(String k:new String[]{"battery","tank","electric","fuel"})view.remove(k);
        publish("null");
    }
    private void release(){
        stopData();
        if(manager!=null)try{manager.unregisterCallback(power);}catch(Exception|LinkageError ignored){}
        manager=null;
    }
    void close(){
        closed=true;
        io.post(()->{
            try{release();if(car!=null)car.disconnect();}
            finally{thread.quitSafely();}
        });
    }
}
