package org.qiyuan.community.telemetry;

import android.car.Car;
import android.car.hardware.CarPropertyValue;
import android.car.hardware.property.CarPropertyManager;
import android.content.Context;
import android.os.*;
import org.json.*;
import java.io.*;
import java.lang.reflect.Array;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Manufacturer getters verified in VehicleSetting; meter callback wire format verified in HMIService.
 * No setters, no ACK, no DDS, no global registration changes. One bounded snapshot, scheduled by the single coordinator.
 */
final class SnapshotReader {
    static final String DESCRIPTOR="com.incall.doublesdk.IMeterInteractive";
    static final String CALLBACK="com.incall.doublesdk.callback.IMeterInfoCallback";
    final AtomicBoolean cancelled=new AtomicBoolean(false);
    private final Object lock=new Object();
    private final Map<Integer,String> packets=new LinkedHashMap<>();
    private final Map<Integer,String> packetTimes=new HashMap<>();
    private volatile boolean accepting=true;
    private int callbacks, dropped, ignored;
    private final Binder listener=new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if(code==IBinder.INTERFACE_TRANSACTION){if(reply!=null)reply.writeString(CALLBACK);return true;}
            if(code!=1)return super.onTransact(code,data,reply,flags);
            data.enforceInterface(CALLBACK);
            int type=data.readInt();String payload=data.readString();
            synchronized(lock){
                if(accepting&&!cancelled.get()){
                    callbacks++;
                    // Only replace the latest packet. Parsing is kept off the caller's Binder thread.
                    if(payload!=null&&payload.length()<=32768&&(packets.containsKey(type)||packets.size()<32)){
                        packets.put(type,payload);packetTimes.put(type,Instant.now().toString());
                    } else dropped++;
                }
            }
            if(reply!=null)reply.writeNoException();return true;
        }
    };
    private boolean primaryMeterPacketReceived(){
        synchronized(lock){return packets.containsKey(0x8001);}
    }
    interface Progress {void update(int done,int total);}
    void cancel(){cancelled.set(true);accepting=false;}
    JSONObject read(Context context,boolean automatic,Progress progress)throws Exception{
        if(cancelled.get())throw new InterruptedException("cancelled");
        long began=SystemClock.elapsedRealtime();
        JSONObject report=new JSONObject().put("version",AppVersion.read(context)).put("captured_at",Instant.now().toString())
            .put("read_mode",automatic?"automatic":"manual");
        JSONArray signals=new JSONArray(),issues=new JSONArray();
        report.put("signals",signals).put("issues",issues);
        IBinder meter=null;Car car=null;boolean attempted=false;
        try{
            try{
                meter=(IBinder)Class.forName("android.os.ServiceManager").getDeclaredMethod("getService",String.class).invoke(null,"DoubleInteractive");
                if(meter==null)issues.put("Поток приборки недоступен");
                else if(!DESCRIPTOR.equals(meter.getInterfaceDescriptor())){issues.put("Неизвестная версия интерфейса приборки");meter=null;}
                else{attempted=true;subscription(meter,1);report.put("registered",true);}
            }catch(Exception e){issues.put("Приборка: "+reason(e));}
            JSONArray catalog;
            try(InputStream input=context.getAssets().open("properties.json")){
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] b=new byte[4096];int n;
                while((n=input.read(b))!=-1)bytes.write(b,0,n);
                catalog=new JSONArray(bytes.toString("UTF-8"));
            }
            CarPropertyManager manager=null;
            try{
                car=Car.createCar(context,null,2500,(c,ready)->{});
                if(car!=null&&car.isConnected())manager=(CarPropertyManager)car.getCarManager(Car.PROPERTY_SERVICE);
            }catch(Exception e){issues.put("Свойства автомобиля: "+reason(e));}
            long readsEnd=began+12000;
            int readCount=0,planned=0,omitted=automatic?Math.max(0,VirtualVehicleReader.KEYS.length-1):0;
            for(int i=0;i<catalog.length();i++)if(!automatic||!catalog.getJSONObject(i).optBoolean("manual_only"))planned++;
            int processed=0;
            for(int i=0;i<catalog.length();i++){
                if(cancelled.get())break;
                JSONObject def=catalog.getJSONObject(i);
                if(automatic&&def.optBoolean("manual_only")){omitted++;continue;}
                JSONObject signal=new JSONObject().put("source","property").put("key",def.getString("key"))
                    .put("group",def.getString("group")).put("id",def.getInt("id")).put("area",def.getInt("area"));
                if(def.optBoolean("candidate"))signal.put("candidate",true);
                if(manager==null)signal.put("status","unavailable").put("detail","Служба свойств недоступна");
                else if(SystemClock.elapsedRealtime()>=readsEnd)signal.put("status","deferred").put("detail","Лимит времени чтения");
                else{
                    try{
                        CarPropertyValue<?> v=manager.getProperty(def.getInt("id"),def.getInt("area"));
                        readCount++;
                        if(v==null)signal.put("status","unavailable");
                        else{
                            signal.put("property_status",v.getStatus()).put("timestamp_ns",v.getTimestamp());
                            if(v.getStatus()!=CarPropertyValue.STATUS_AVAILABLE)signal.put("status","unavailable");
                            else if(v.getValue()==null)signal.put("status","unavailable");
                            else {
                                Object value=jsonValue(v.getValue());
                                if(value instanceof JSONArray && PollPolicy.omitRollingAverages(automatic,def.getString("key"),def.getInt("area"))){
                                    // Keep the manufacturer's indices intact, including trip consumption at 12.
                                    JSONArray values=(JSONArray)value;
                                    for(int j=8;j<=10 && j<values.length();j++)values.put(j,JSONObject.NULL);
                                }
                                if(value instanceof JSONArray && PollPolicy.omitHoldActivity(automatic,def.getString("key"),def.getInt("area"))){
                                    // Preserve validity and switch state only. Never send momentary braking activity.
                                    JSONArray hold=(JSONArray)value;
                                    if(hold.length()==3)hold.put(2,JSONObject.NULL);
                                    else value=JSONObject.NULL;
                                }
                                signal.put("status","ok").put("value",value);
                            }
                        }
                    }catch(Exception e){signal.put("status","unavailable").put("detail",reason(e));}
                    // Small bounded gap avoids a tight burst of Binder requests; no retries.
                    Thread.sleep(12);
                }
                signals.put(signal);
                processed++;if(processed%12==0)progress.update(processed,planned);
            }
            // One bounded getter per snapshot. Never serialize the BCU packet.
            if(manager!=null&&!cancelled.get()&&SystemClock.elapsedRealtime()<readsEnd){
                boolean charging=false;
                for(int i=0;i<signals.length();i++){
                    JSONObject lamp=signals.getJSONObject(i);
                    if(!"ID_ENERGY_PTLAMP_STATUS".equals(lamp.optString("key"))||
                            lamp.optInt("area",-1)!=0||!"ok".equals(lamp.optString("status")))continue;
                    JSONArray a=lamp.optJSONArray("value");
                    charging=a!=null&&PollPolicy.timedCharge(a.opt(24));
                    break;
                }
                planned++;
                try{
                    CarPropertyValue<?> v=manager.getProperty(1100154624,0);
                    readCount++;
                    if(v!=null&&v.getStatus()==CarPropertyValue.STATUS_AVAILABLE){
                        Object packet=v.getValue();
                        int mean=PollPolicy.batteryMeanCode(packet);
                        if(mean>=0)signals.put(new JSONObject().put("source","property")
                            .put("key","ID_ENERGY_BCU_PARAMS_STATUS[16]").put("id",1100154624)
                            .put("group","energy").put("area",0).put("status","ok")
                            .put("timestamp_ns",v.getTimestamp()).put("value",mean));
                        if(charging){
                            int minutes=PollPolicy.remainingMinutes(packet);
                            if(minutes>0)signals.put(new JSONObject().put("source","property")
                                .put("key","ID_ENERGY_BCU_PARAMS_STATUS[5]").put("id",1100154624)
                                .put("group","energy").put("area",0).put("status","ok")
                                .put("timestamp_ns",v.getTimestamp()).put("value",minutes));
                        }
                    }
                }catch(RuntimeException ignoredEstimate){/* Optional field, no retry. */}
            }
            if(!cancelled.get()){
                long budget=automatic?Math.min(3000,Math.max(0,readsEnd-SystemClock.elapsedRealtime())):
                    Math.min(3500,Math.max(0,17500-(SystemClock.elapsedRealtime()-began)));
                JSONArray extra=automatic
                    ?VirtualVehicleReader.read(context,cancelled,budget,"vehicle.drive.averageTemperature")
                    :VirtualVehicleReader.read(context,cancelled,budget);
                for(int n=0;n<extra.length();n++)signals.put(extra.get(n));
            }
            report.put("property_reads",readCount).put("properties_planned",planned).put("manual_only_omitted",omitted);
            if(attempted){
                long minimumEnd=began+6000L,maximumEnd=began+12000L;
                while(!cancelled.get()){
                    long now=SystemClock.elapsedRealtime();
                    if(now>=maximumEnd||(now>=minimumEnd&&primaryMeterPacketReceived()))break;
                    Thread.sleep(100);
                }
            }
        }catch(InterruptedException e){cancelled.set(true);Thread.currentThread().interrupt();}
        finally{
            accepting=false;
            if(attempted&&meter!=null){
                try{subscription(meter,2);report.put("unregistered",true);}
                catch(Exception e){report.put("unregistered",false);issues.put("Не удалось подтвердить снятие подписки: "+reason(e));}
            }
            if(car!=null)try{car.disconnect();}catch(Exception e){issues.put("Отключение CarService: "+reason(e));}
        }
        synchronized(lock){
            JSONArray packetTopics=new JSONArray();
            for(Integer type:packets.keySet())packetTopics.put(String.format(Locale.ROOT,"0x%04x",type));
            report.put("packet_topics",packetTopics)
                .put("callbacks",callbacks).put("packet_types",packets.size()).put("dropped_packets",dropped)
                .put("meter_wait_ms",SystemClock.elapsedRealtime()-began);
            for(Map.Entry<Integer,String> packet:packets.entrySet()){
                String topic=String.format(Locale.ROOT,"0x%04x",packet.getKey());
                try{
                    Object obj=new JSONTokener(packet.getValue()).nextValue();
                    if(obj instanceof JSONArray){
                        JSONArray array=(JSONArray)obj;
                        for(int i=0;i<Math.min(array.length(),256);i++){
                            JSONObject field=array.optJSONObject(i);
                            if(field!=null&&field.has("k")&&field.has("v")){
                                String key=field.optString("k");
                                if(sensitive(key))continue;
                                if(redundantMeterField(topic,key)||PollPolicy.skipMeterField(automatic,topic,key,field.opt("v"))){ignored++;continue;}
                                signals.put(new JSONObject().put("source","meter").put("topic",topic).put("key",key)
                                    .put("group",meterGroup(key)).put("status","ok").put("value",field.get("v"))
                                    .put("type",field.optString("t")).put("sample_at",packetTimes.get(packet.getKey())));
                            }else{
                                String key="item_"+i;
                                Object value=array.opt(i);
                                if(PollPolicy.skipMeterField(automatic,topic,key,value)){ignored++;continue;}
                                signals.put(rawPacket(topic,key,value));
                            }
                        }
                    }else if(obj instanceof JSONObject){
                        JSONObject object=(JSONObject)obj;Iterator<String> keys=object.keys();int n=0;
                        while(keys.hasNext()&&n++<256){
                            String key=keys.next();
                            if(sensitive(key))continue;
                            if(PollPolicy.skipMeterField(automatic,topic,key,object.opt(key))){ignored++;continue;}
                            signals.put(rawPacket(topic,key,object.get(key)));
                        }
                    }else signals.put(rawPacket(topic,"payload",String.valueOf(obj)));
                }catch(Exception e){issues.put("Не удалось разобрать пакет "+topic);}
            }
            packets.clear();packetTimes.clear();
        }
        if(automatic){
            // Never send opaque packets, exception text, or new keys added by a firmware update.
            report.remove("issues");
            for(int i=signals.length()-1;i>=0;i--){
                JSONObject s=signals.getJSONObject(i);
                s.remove("detail");
                s.remove("type");
                Object v=s.opt("value");
                String source=s.optString("source");
                if("meter".equals(source)){
                    if(!UploadFields.meter(s.optString("topic"),s.optString("key"),v)){
                        signals.remove(i);
                        ignored++;
                    }
                }else if("virtual".equals(source)){
                    if(!UploadFields.virtual(s.optString("key"),v)){
                        signals.remove(i);
                        ignored++;
                    }
                }else if(!"property".equals(source)||s.has("value")&&!numericProperty(v)){
                    signals.remove(i);
                    ignored++;
                }
            }
        }
        int trimmed=0;
        // Keep the result safely below Binder's shared transaction buffer. Never misreport omitted signals.
        while(report.toString().length()>180000&&signals.length()>0){signals.remove(signals.length()-1);trimmed++;}
        report.put("ignored_signals",ignored).put("trimmed_signals",trimmed).put("duration_ms",SystemClock.elapsedRealtime()-began)
            .put("status",cancelled.get()?"cancelled":"complete").put("completed_at",Instant.now().toString());
        return report;
    }
    private static boolean numericProperty(Object value){
        if(!(value instanceof JSONArray))return value instanceof Boolean||UploadFields.numeric(value);
        JSONArray elements=(JSONArray)value;
        if(elements.length()>128)return false;
        for(int i=0;i<elements.length();i++){
            Object item=elements.opt(i);
            if(item!=JSONObject.NULL&&!(item instanceof Boolean)&&!UploadFields.numeric(item))return false;
        }
        return true;
    }
    static boolean redundantMeterField(String topic,String key){
        // Exact allowlist of duplicate/rendering fields. Never discard a whole array because it is zero.
        if(!"0x8001".equals(topic))return false;
        return Arrays.asList("mileage.odo","mileage_total","charge.soc","charge.range","charge.addmil",
            "soc.resicolor","Frame","front_calc_pvalue","rear_calc_pvalue","out_car_tts",
            "fuel_cap_pos","veh_power_tpye","fatel_fault_msg_hud").contains(key);
    }
    static boolean sensitive(String key){return key.toLowerCase(Locale.ROOT).matches(".*(password|secret|token|vin$|imei|latitude|longitude|phone_number).*");}
    static Object jsonValue(Object v)throws JSONException{
        if(v==null)return JSONObject.NULL;
        if(v.getClass().isArray()){JSONArray arr=new JSONArray();int n=Array.getLength(v);for(int i=0;i<Math.min(n,128);i++)arr.put(jsonValue(Array.get(v,i)));if(n>128)arr.put("… truncated");return arr;}
        if(v instanceof Number||v instanceof Boolean)return v;
        String s=String.valueOf(v);return s.length()>4096?s.substring(0,4096)+"…":s;
    }
    private JSONObject rawPacket(String topic,String key,Object value)throws JSONException{
        return new JSONObject().put("source","meter").put("topic",topic).put("key",key).put("group",meterGroup(key)).put("status","ok").put("value",value==null?JSONObject.NULL:value);
    }
    static String meterGroup(String key){String k=key.toLowerCase(Locale.ROOT);
        if(k.equals("led.lowbeam")||k.equals("led.highbeam"))return "lights";
        if(k.contains("tpms"))return "tires";
        if(k.contains("soc")||k.contains("fuel")||k.contains("mil")||k.contains("charge"))return "energy";
        if(k.contains("door")||k.contains("window")||k.contains("lock"))return "body";
        if(k.contains("seat")||k.contains("belt"))return "seats";
        if(k.contains("temp"))return "climate";
        if(k.contains("speed")||k.contains("gear")||k.contains("drvmode"))return "drive";
        if(k.contains("warn")||k.contains("ads")||k.contains("safe")||k.contains("fault"))return "assist";
        return "system";
    }
    static String reason(Throwable e){Throwable c=e.getCause()==null?e:e.getCause();String s=c.getClass().getSimpleName()+": "+String.valueOf(c.getMessage());return s.length()>240?s.substring(0,240):s;}
    private void subscription(IBinder target,int code)throws RemoteException{
        if(code!=1&&code!=2)throw new IllegalArgumentException("read subscription only");
        Parcel in=Parcel.obtain(),out=Parcel.obtain();
        try{in.writeInterfaceToken(DESCRIPTOR);in.writeStrongBinder(listener);if(!target.transact(code,in,out,0))throw new RemoteException("unsupported callback");out.readException();}
        finally{in.recycle();out.recycle();}
    }
}
