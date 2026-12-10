package org.qiyuan.community.telemetry;
import android.app.Service;
import android.content.Intent;
import android.os.*;
import org.json.JSONObject;

/** Lives only for the requested bounded snapshot; watchdog owns only this app's :capture process. */
public final class CaptureService extends Service {
    static final int START=1,CANCEL=2,RESULT=3,PROGRESS=4;
    static final int MANUAL_CAPTURE=0,AUTOMATIC_CAPTURE=1,ENERGY_CAPTURE=2;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final SnapshotReader reader=new SnapshotReader();
    private final EnergySnapshotReader energyReader=new EnergySnapshotReader();
    private Messenger client;
    private Thread worker;
    private boolean done;private int request;
    private final Runnable watchdog=()->finish(error("timeout","Чтение остановлено по лимиту 20 секунд"));
    private final Messenger messenger=new Messenger(new Handler(Looper.getMainLooper()){
        @Override public void handleMessage(Message msg){
            if(msg.what==START&&worker==null&&!done){
                request=msg.getData().getInt("request");client=msg.replyTo;boolean energy=msg.arg1==ENERGY_CAPTURE;boolean automatic=msg.arg1==AUTOMATIC_CAPTURE||energy;main.postDelayed(watchdog,20000);
                worker=new Thread(()->{
                    JSONObject result;
                    try{
                        JSONObject power=automatic?PowerProbe.read(getApplicationContext()):null;
                        if(reader.cancelled.get())result=error("cancelled","Чтение отменено");
                        else if(automatic&&!power.optBoolean("allowed"))result=error("power_blocked",power.optString("reason"));
                        else{result=energy?energyReader.read(getApplicationContext()):reader.read(getApplicationContext(),automatic,(n,total)->send(PROGRESS,n,total,null));if(power!=null)result.put("power",power);}
                    }
                    catch(Exception|LinkageError e){result=error("error",SnapshotReader.reason(e));}
                    JSONObject finalResult=result;main.post(()->finish(finalResult));
                },"snapshot-on-demand");worker.start();
            }else if(msg.what==CANCEL)cancel();
        }
    });
    @Override public IBinder onBind(Intent intent){return messenger.getBinder();}
    @Override public boolean onUnbind(Intent intent){cancel();return false;}
    private void cancel(){reader.cancel();if(worker!=null)worker.interrupt();if(!done){main.removeCallbacks(watchdog);main.postDelayed(watchdog,1500);}}
    private void send(int what,int n,int total,String json){
        if(client==null)return;
        try{Message m=Message.obtain(null,what,n,total);Bundle b=new Bundle();b.putInt("request",request);if(json!=null)b.putString("snapshot",json);m.setData(b);client.send(m);}catch(RemoteException ignored){}
    }
    private void finish(JSONObject report){
        if(done)return;done=true;main.removeCallbacks(watchdog);reader.cancel();
        send(RESULT,0,0,report.toString());stopSelf();
        // This process contains no other components. End even if a vendor Binder call hangs.
        main.postDelayed(()->android.os.Process.killProcess(android.os.Process.myPid()),250);
    }
    private static JSONObject error(String status,String detail){JSONObject r=new JSONObject();try{r.put("status",status).put("error",detail);}catch(Exception ignored){}return r;}
    @Override public void onDestroy(){reader.cancel();if(worker!=null)worker.interrupt();super.onDestroy();}
}
