package org.qiyuan.community.telemetry;

import android.content.*;
import android.os.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** One allowlisted read through the exported OEM service. No event subscriptions or control route. */
final class VirtualVehicleReader {
    static final String DESCRIPTOR="com.incall.apps.coremanager.ICaSdkService";
    static final String[] KEYS={"vehicle.drive.totalMileageElectricity","vehicle.drive.totalMileageFuel",
        "vehicle.drive.totalVoltage","vehicle.drive.totalCurrent","vehicle.drive.averageTemperature"};
    static JSONArray read(Context context,AtomicBoolean cancelled,long budgetMs)throws JSONException {
        return read(context,cancelled,budgetMs,KEYS);
    }
    static JSONArray read(Context context,AtomicBoolean cancelled,long budgetMs,String... keys)throws JSONException {
        Map<String,JSONObject> rows=new LinkedHashMap<>();
        for(String key:keys)rows.put(key,new JSONObject().put("source","virtual").put("key",key)
            .put("group","energy").put("status","unavailable").put("detail","Штатный сервис не ответил")
            .put("interpretation","Значение уже преобразовано штатным приложением; время измерения неизвестно"));
        AtomicReference<IBinder> target=new AtomicReference<>();CountDownLatch ready=new CountDownLatch(1);
        ServiceConnection connection=new ServiceConnection(){
            public void onServiceConnected(ComponentName n,IBinder b){target.set(b);ready.countDown();}
            public void onServiceDisconnected(ComponentName n){target.set(null);}
            public void onNullBinding(ComponentName n){ready.countDown();}
            public void onBindingDied(ComponentName n){ready.countDown();}
        };
        boolean bound=false;ExecutorService executor=null;
        long deadline=SystemClock.elapsedRealtime()+Math.max(0,budgetMs);
        try{
            if(cancelled.get()||budgetMs<500)return asArray(rows);
            Intent intent=new Intent("com.incall.app.start.CoreService").setComponent(new ComponentName(
                "com.incall.apps.coreservice","com.incall.apps.coreservice.CaSdkService"));
            // No AUTO_CREATE: use the already-running service, never start/restart it for this feature.
            bound=context.bindService(intent,connection,0);
            if(!bound)throw new IllegalStateException("Нет доступа к работающему штатному сервису");
            if(!ready.await(Math.min(1200,budgetMs),TimeUnit.MILLISECONDS)||target.get()==null)
                throw new TimeoutException("Штатный сервис не подключился");
            if(cancelled.get())return asArray(rows);
            IBinder binder=target.get();
            executor=Executors.newSingleThreadExecutor();
            Future<String> response=executor.submit(()->{
                if(!DESCRIPTOR.equals(binder.getInterfaceDescriptor()))throw new SecurityException("Неизвестный интерфейс");
                JSONObject params=new JSONObject().put("pkeys",new JSONArray(Arrays.asList(keys))).put("BOOL_IS_SYNC",true);
                Parcel in=Parcel.obtain(),out=Parcel.obtain();
                try{
                    in.writeInterfaceToken(DESCRIPTOR);
                    in.writeString(context.getPackageName());
                    in.writeString("virtual_vehicle");in.writeString("vehicle_service");
                    in.writeString("getVirtualVehicle");in.writeString(params.toString());
                    if(!binder.transact(2,in,out,0))throw new RemoteException("GET не поддержан");
                    out.readException();return out.readString();
                }finally{in.recycle();out.recycle();}
            });
            String raw=response.get(Math.max(1,deadline-SystemClock.elapsedRealtime()),TimeUnit.MILLISECONDS);
            if(raw==null||raw.length()>40000)throw new IllegalStateException("Пустой или слишком большой ответ");
            JSONObject envelope=new JSONObject(raw);
            if(envelope.optInt("code",-1)!=0)throw new IllegalStateException("Код ответа "+envelope.optInt("code",-1));
            JSONObject data=envelope.optJSONObject("data");JSONArray values=data==null?null:data.optJSONArray("propertys");
            if(values==null)throw new IllegalStateException("Неизвестный формат ответа");
            for(int i=0;i<Math.min(values.length(),32);i++){
                JSONObject entry=values.optJSONObject(i);if(entry==null)continue;
                JSONObject row=rows.get(entry.optString("key"));if(row==null)continue;
                int status=entry.optInt("status",-1);String value=entry.optString("value","");
                row.put("vendor_status",status);
                if(entry.has("time"))row.put("vendor_time",entry.optString("time"));
                if(status!=0||!value.matches("-?\\d+(\\.\\d+)?")){
                    row.put("detail","Нет числового показания, статус "+status);continue;
                }
                double number=Double.parseDouble(value);
                if(!Double.isFinite(number)||number==-200||number==-201||number==-252||number==-253||number==-255||number==-400){
                    row.put("detail","Источник вернул код недоступности "+value);continue;
                }
                row.put("status","ok").put("value",number);row.remove("detail");
            }
        }catch(InterruptedException e){Thread.currentThread().interrupt();cancelled.set(true);}
        catch(Exception e){String reason=SnapshotReader.reason(e);for(JSONObject row:rows.values())row.put("detail",reason);}
        finally{
            if(executor!=null)executor.shutdownNow();
            if(bound)try{context.unbindService(connection);}catch(IllegalArgumentException ignored){}
        }
        return asArray(rows);
    }
    private static JSONArray asArray(Map<String,JSONObject> rows){JSONArray array=new JSONArray();for(JSONObject row:rows.values())array.put(row);return array;}
}
