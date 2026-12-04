package org.qiyuan.community.telemetry;
import android.car.Car;
import android.car.hardware.CarPropertyValue;
import android.car.hardware.property.CarPropertyManager;
import android.content.Context;
import org.json.JSONObject;
final class PowerProbe {
    static JSONObject read(Context context){
        JSONObject result=new JSONObject();Car car=null;
        try{
            car=Car.createCar(context,null,1500,(c,ready)->{});
            if(car==null||!car.isConnected())throw new IllegalStateException("Статус питания автомобиля недоступен");
            CarPropertyManager manager=(CarPropertyManager)car.getCarManager(Car.PROPERTY_SERVICE);
            CarPropertyValue<?> value=manager.getProperty(289408009,0); // Standard read-only IGNITION_STATE.
            if(value==null||value.getStatus()!=CarPropertyValue.STATUS_AVAILABLE||!(value.getValue() instanceof Integer))
                throw new IllegalStateException("Автомобиль не подтвердил состояние зажигания");
            int state=(Integer)value.getValue();
            result.put("allowed",PollPolicy.ignitionOn(state)).put("ignition",state);
            result.put("reason",PollPolicy.ignitionOn(state)?"Зажигание включено":"Автоопрос остановлен: автомобиль не в состоянии ON / START");
        }catch(Exception|LinkageError e){try{result.put("allowed",false).put("reason","Автоопрос остановлен: статус зажигания недоступен. Ручное обновление доступно.");}catch(Exception ignored){}}
        finally{if(car!=null)try{car.disconnect();}catch(Exception ignored){}}
        return result;
    }
}
