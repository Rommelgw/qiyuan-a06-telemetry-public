package org.qiyuan.community.telemetry;
import android.content.*;
import android.os.*;
import org.json.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Consumer;
import javax.net.ssl.*;
/** One bounded attempt. No HTTP library retries, redirects, request files, cache or disk queue. */
final class TelemetryUploader {
    private final Context context;private final Handler main;private final Runnable changed;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private volatile boolean occupied,closed;private volatile long generation;private volatile java.net.Socket socket;
    private DeviceIdentity identity;private Runnable timeout;private String status="Отправка выключена";private long lastSuccess;
    TelemetryUploader(Context c,Handler h,Runnable cb){context=c;main=h;changed=cb;}
    private android.content.SharedPreferences prefs(){return context.getSharedPreferences("upload",0);}
    boolean busy(){return occupied;}
    boolean enabled(){return prefs().getBoolean("enabled",false);}
    static URL endpoint(String value)throws Exception{
        URL u=new URL(value);
        if(!"https".equals(u.getProtocol())||u.getUserInfo()!=null||u.getQuery()!=null||u.getRef()!=null||!"/v1/ingest".equals(u.getPath())||u.getHost().isEmpty()||value.length()>300)throw new IllegalArgumentException("HTTPS /v1/ingest required");return u;
    }
    void configure(String address,boolean enabled)throws Exception{
        if(enabled||!address.isEmpty())endpoint(address);cancel();prefs().edit().putString("endpoint",address).putBoolean("enabled",enabled).apply();status=enabled?"Готово · ключ должен быть зарегистрирован на сервере":"Отправка выключена";changed.run();
    }
    JSONObject state()throws Exception{return new JSONObject().put("enabled",enabled()).put("endpoint",prefs().getString("endpoint","")).put("status",status).put("last_success",lastSuccess).put("busy",occupied);}
    void export(Consumer<String> callback){
        if(occupied||closed){callback.accept(null);return;}occupied=true;
        worker.execute(()->{String data=null;try{if(identity==null)identity=new DeviceIdentity();data=identity.export();}catch(Exception ignored){}finally{occupied=false;}final String result=data;main.post(()->{if(!closed)callback.accept(result);});});
    }
    void send(JSONObject event,int deadlineMs){
        if(!enabled()||closed)return;
        if(occupied){status="Предыдущая операция ещё завершается · пакет пропущен";changed.run();return;}
        final String address=prefs().getString("endpoint","");final long ticket=++generation;occupied=true;status="Отправка…";changed.run();
        timeout=()->{if(generation==ticket){generation++;closeSocket();status="Таймаут · пакет отброшен";changed.run();}};main.postDelayed(timeout,deadlineMs);
        worker.execute(()->{
            String result="Ошибка отправки · пакет отброшен";boolean success=false;
            try{
                if(identity==null)identity=new DeviceIdentity();long now=System.currentTimeMillis()/1000;
                event.put("iss",identity.deviceId).put("aud","qiyuan-telemetry-ingest-v1").put("jti",UUID.randomUUID().toString()).put("iat",now).put("exp",now+120);
                byte[] body=identity.sign(event).getBytes(StandardCharsets.US_ASCII);
                if(body.length>512*1024)throw new IOException("size");
                URL u=endpoint(address);InetAddress ip=InetAddress.getByName(u.getHost());check(ticket);
                int port=u.getPort()<0?443:u.getPort();java.net.Socket raw=new java.net.Socket();socket=raw;check(ticket);raw.connect(new InetSocketAddress(ip,port),deadlineMs);check(ticket);
                SSLSocket ssl=(SSLSocket)((SSLSocketFactory)SSLSocketFactory.getDefault()).createSocket(raw,u.getHost(),port,true);socket=ssl;
                SSLParameters parameters=ssl.getSSLParameters();parameters.setEndpointIdentificationAlgorithm("HTTPS");ssl.setSSLParameters(parameters);ssl.setSoTimeout(deadlineMs);check(ticket);ssl.startHandshake();check(ticket);
                String host=u.getHost()+(port==443?"":":"+port);
                byte[] head=("POST /v1/ingest HTTP/1.1\r\nHost: "+host+"\r\nContent-Type: application/jose\r\nContent-Length: "+body.length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
                OutputStream out=ssl.getOutputStream();out.write(head);out.write(body);out.flush();check(ticket);
                InputStream in=ssl.getInputStream();ByteArrayOutputStream line=new ByteArrayOutputStream();for(int i=0;i<1024;i++){int b=in.read();if(b<0)throw new EOFException();if(b=='\n')break;line.write(b);}
                String first=line.toString("US-ASCII");if(!first.matches("HTTP/1\\.[01] [0-9]{3} .*\\r"))throw new IOException("response");
                int code=Integer.parseInt(first.substring(9,12));success=code>=200&&code<300;result=success?"Сервер принял снимок":"HTTP "+code+" · пакет отброшен";
            }catch(Exception ignored){}finally{closeSocket();occupied=false;}
            final boolean ok=success;final String finalResult=result;
            main.post(()->{if(closed||generation!=ticket)return;main.removeCallbacks(timeout);status=finalResult;if(ok)lastSuccess=System.currentTimeMillis();changed.run();});
        });
    }
    private void check(long ticket)throws IOException{if(closed||generation!=ticket)throw new IOException("cancelled");}
    private void closeSocket(){java.net.Socket s=socket;socket=null;if(s!=null)try{s.close();}catch(IOException ignored){}}
    void cancel(){generation++;if(timeout!=null)main.removeCallbacks(timeout);closeSocket();if(occupied)status="Отправка отменена · без очереди";}
    void close(){closed=true;cancel();worker.shutdownNow();}
}
