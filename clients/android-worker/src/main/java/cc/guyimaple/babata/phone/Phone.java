package cc.guyimaple.babata.phone;

import android.app.Application;
import android.content.SharedPreferences;
import android.net.Uri;
import android.security.keystore.*;
import android.util.Base64;
import okhttp3.*;
import org.json.JSONObject;
import java.io.*;
import java.nio.*;
import java.security.*;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** 单设备命令日志，串行驱动配对、心跳、断线恢复和分片上传。 */
public class Phone extends Application {
    private final OkHttpClient http=new OkHttpClient.Builder().followRedirects(false)
            .retryOnConnectionFailure(false).pingInterval(15,TimeUnit.SECONDS).build();
    private final ScheduledExecutorService io=Executors.newScheduledThreadPool(2);
    private SharedPreferences prefs;
    private volatile WebSocket socket;
    private volatile String session="";
    volatile String notice="";
    volatile Recorder recorder;
    private long ping, retry;
    private int delay=1;
    private boolean uploading;

    /** 恢复本地命令，不在进程重建时自动启动麦克风。 */
    @Override public void onCreate() {
        super.onCreate();
        prefs=getSharedPreferences("phone",MODE_PRIVATE);
        if (state().equals("RECORDING") || state().equals("COPYING")) finish("FAILED");
        io.scheduleWithFixedDelay(this::tick,0,1,TimeUnit.SECONDS);
    }

    String get(String key) { return prefs.getString(key,""); }
    String command() { return get("command"); }
    String state() { return get("state"); }
    File file() { return new File(getFilesDir(),command()+".wav"); }
    boolean pending(String id) {
        return id!=null && id.equals(command()) && state().equals("USER_ACTION_REQUIRED") &&
                Instant.now().isBefore(Instant.parse(get("deadline"))) && !session.isEmpty();
    }

    String description() {
        return (session.isEmpty()?"未连接":"已连接")+"　"+notice+"\n"+get("purpose")+"\n"+
                (state().equals("USER_ACTION_REQUIRED")?"请确认或拒绝录音":state());
    }

    private String secret(String value,boolean save) throws Exception {
        var store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        String alias="babata-phone";
        if (!store.containsAlias(alias)) {
            var generator=KeyGenerator.getInstance("AES","AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build());
            generator.generateKey();
        }
        var key=store.getKey(alias,null);
        var cipher=Cipher.getInstance("AES/GCM/NoPadding");
        if (save) {
            cipher.init(Cipher.ENCRYPT_MODE,key);
            return Base64.encodeToString(cipher.getIV(),2)+"."+Base64.encodeToString(cipher.doFinal(value.getBytes("UTF-8")),2);
        }
        String[] parts=value.split("[.]");
        cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,Base64.decode(parts[0],2)));
        return new String(cipher.doFinal(Base64.decode(parts[1],2)),"UTF-8");
    }

    private JSONObject post(String base,String path,JSONObject body,String connection) throws Exception {
        var req=new Request.Builder().url(base+"/api/v1/"+path)
                .post(RequestBody.create(body.toString(),MediaType.get("application/json")));
        if (connection!=null) req.header("X-Device-Session",connection);
        try (var r=http.newCall(req.build()).execute()) {
            if (!r.isSuccessful()) throw new IOException();
            return new JSONObject(r.body().string());
        }
    }

    void pair(String base,String ticket) {
        io.execute(()-> {
            synchronized(this) {
                try {
                    if (!base.matches("https://[A-Za-z0-9.-]+(:[0-9]+)?") || !command().isEmpty()) {
                        notice="请使用 HTTPS 地址，并先结束现有请求";
                        return;
                    }
                    var result=post(base,"device-link",new JSONObject().put("name",android.os.Build.MODEL).put("ticket",ticket),null);
                    disconnect();
                    connect(base,result);
                } catch(Exception e) { notice="配对失败，请检查地址与配对码"; }
            }
        });
    }

    private synchronized void disconnect() {
        if (socket!=null) socket.cancel();
        socket=null;
        session="";
        retry=System.currentTimeMillis()+delay*1000L;
        delay=Math.min(delay*2,30);
    }

    private void connect(String base,JSONObject credentials) throws Exception {
        if (!prefs.edit().putString("base",base).putString("refresh",secret(credentials.getString("refresh"),true))
                .putString("id",credentials.getString("deviceId")).commit()) throw new IOException();
        socket=http.newWebSocket(new Request.Builder().url(base+"/api/v1/device-ws").build(),new WebSocketListener(){
            /** 新会话使用单次访问凭据。 */
            @Override public void onOpen(WebSocket ws,Response r) {
                synchronized(Phone.this) {
                    if (socket!=ws) return;
                    try {
                        send("HELLO",new JSONObject().put("access",credentials.getString("access")).put("version","1")
                                .put("tag","phone").put("cursor","WAL").put("capabilities",new org.json.JSONArray().put("meeting.record@1")));
                    } catch(Exception e) { disconnect(); }
                }
            }
            /** 校验连接和设备后持久化命令。 */
            @Override public void onMessage(WebSocket ws,String text) {
                synchronized(Phone.this) {
                    if (ws!=socket) return;
                    try { receive(new JSONObject(text)); } catch(Exception e) { disconnect(); }
                }
            }
            /** 服务端关闭时按退避策略刷新凭据。 */
            @Override public void onClosing(WebSocket ws,int code,String reason) {
                synchronized(Phone.this) { if (socket==ws) disconnect(); }
            }
            /** 弱网中断时保留录音和未完成上传。 */
            @Override public void onFailure(WebSocket ws,Throwable error,Response r) {
                synchronized(Phone.this) { if (socket==ws) disconnect(); }
            }
        });
    }

    private void send(String type,JSONObject payload) throws Exception {
        if (!socket.send(new JSONObject().put("protocolVersion",1).put("deviceId",get("id"))
                .put("connectionId",session).put("type",type).put("msgId",UUID.randomUUID().toString())
                .put("sentAt",Instant.now().toString()).put("payload",payload).toString())) throw new IOException();
    }

    private JSONObject ref() throws Exception {
        return new JSONObject().put("commandId",command()).put("recordingId",get("recording"))
                .put("fenceToken",Long.parseLong(get("fence")));
    }

    private void receive(JSONObject frame) throws Exception {
        if (frame.getInt("protocolVersion")!=1 || !get("id").equals(frame.getString("deviceId"))) throw new IOException();
        String type=frame.getString("type");
        var p=frame.getJSONObject("payload");
        if (type.equals("WELCOME") && session.isEmpty()) {
            session=frame.getString("connectionId");
            delay=1;
            notice="等待工作台请求";
            return;
        }
        if (!session.equals(frame.getString("connectionId"))) throw new IOException();
        if (type.equals("CANCEL") && command().equals(p.optString("commandId"))) {
            stop(true);
            return;
        }
        if (type.equals("EVENT_ACK") && p.optBoolean("terminal") && command().equals(p.optString("commandId"))) {
            clear();
            return;
        }
        if (!type.equals("COMMAND")) return;
        String id=p.getString("commandId");
        if (!id.matches("[1-9][0-9]{0,18}") || !"record".equals(p.getString("action"))
                || !"meeting.record@1".equals(p.getString("capability")) || !"android.local".equals(p.getString("origin")))
            throw new IOException();
        var input=p.getJSONObject("input");
        var log=prefs.edit().putString("fence",p.getString("fenceToken")).putString("bound",session);
        if (!command().equals(id)) {
            if (recorder!=null) { stop(true); throw new IOException(); }
            if (!command().isEmpty()) file().delete();
            log.putString("command",id).putString("recording",input.getString("recordingId"))
                    .putString("deadline",p.getString("deadline")).putString("state","USER_ACTION_REQUIRED")
                    .putString("purpose","会议 "+input.getString("recordingId")+" · 私有 WAV 上传，保留至 "+input.getString("retentionUntil")+
                            (input.getBoolean("live")?"，将发送至转写与纪要服务":"，仅生成模拟结果"));
        }
        // ACK 前同步写入。同一命令重投仅更新代次，不重复采集。
        if (!log.commit()) throw new IOException();
        send("COMMAND_ACK",ref());
        report();
    }

    private void report() throws Exception {
        if (session.isEmpty() || !session.equals(get("bound")) || command().isEmpty()) return;
        String value=state();
        if (value.equals("COPYING")) value="UPLOADING";
        boolean terminal=value.equals("FAILED") || value.equals("CANCELLED");
        send(terminal?"COMMAND_RESULT":"COMMAND_PROGRESS",ref().put("status",value));
    }

    synchronized void begin(String state) {
        if (!prefs.edit().putString("state",state).putString("start",Instant.now().toString()).commit())
            throw new IllegalStateException();
        try { report(); } catch(Exception e) { disconnect(); }
    }

    synchronized void finish(String state) {
        if (!state.equals("UPLOADING")) file().delete();
        prefs.edit().putString("state",state).putString("end",Instant.now().toString()).commit();
        try { report(); } catch(Exception e) { disconnect(); }
    }

    synchronized void stop(boolean cancel) {
        if (recorder!=null) recorder.stopCapture(cancel);
        else if (cancel && !command().isEmpty()) finish("CANCELLED");
    }

    private void clear() {
        file().delete();
        prefs.edit().remove("command").remove("purpose").remove("state").remove("bound").commit();
        notice="请求已结束";
    }

    void pick(String id,Uri uri) {
        synchronized(this) {
            if (!pending(id)) return;
            begin("COPYING");
        }
        var dest=file();
        io.execute(()-> {
            boolean ok=false;
            try (var in=getContentResolver().openInputStream(uri); var out=new FileOutputStream(dest)) {
                var data=new byte[65536];
                int total=0;
                for (int n;(n=in.read(data))!=-1;) {
                    total+=n;
                    if (total>268435456 || !"COPYING".equals(state())) throw new IOException();
                    out.write(data,0,n);
                }
                try (var f=new RandomAccessFile(dest,"r")) {
                    byte[] h=new byte[44];
                    f.readFully(h);
                    var b=ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
                    ok=total>44 && b.getInt(24)==16000 && b.getShort(22)==1 && b.getShort(34)==16 &&
                            b.getInt(36)==0x61746164 && b.getShort(20)==1;
                }
            } catch(Exception e) { notice="请选择标准 PCM WAV"; }
            synchronized(this) {
                if (command().equals(id) && "COPYING".equals(state())) finish(ok?"UPLOADING":"FAILED");
                else dest.delete();
            }
        });
    }

    private synchronized void tick() {
        try {
            if (!command().isEmpty() && Instant.now().isAfter(Instant.parse(get("deadline")))) {
                if (recorder!=null) stop(true);
                else clear();
            }
            long now=System.currentTimeMillis();
            if (socket==null && !get("refresh").isEmpty() && now>=retry) {
                connect(get("base"),post(get("base"),"device-refresh",new JSONObject().put("refresh",secret(get("refresh"),false)),null));
            }
            if (session.isEmpty()) return;
            if (now>ping) { send("PING",new JSONObject()); ping=now+10000; }
            if ("UPLOADING".equals(state()) && !uploading && session.equals(get("bound"))) {
                uploading=true;
                var body=ref().put("deviceId",get("id")).put("start",get("start")).put("end",get("end"));
                var connection=session;
                var source=file();
                io.execute(()->upload(source,body,connection));
            }
        } catch(Exception e) { notice="连接中断，正在重连。凭据失效时请重新配对"; disconnect(); }
    }

    private boolean current(File f,String conn) {
        return conn.equals(session) && f.equals(file()) && "UPLOADING".equals(state());
    }

    private void upload(File source,JSONObject body,String connection) {
        try (var f=new RandomAccessFile(source,"r")) {
            var digest=MessageDigest.getInstance("SHA-256");
            byte[] buf=new byte[65536];
            for (int n;(n=f.read(buf))!=-1;) digest.update(buf,0,n);
            StringBuilder hash=new StringBuilder();
            for (byte b:digest.digest()) hash.append(String.format("%02x",b&255));
            body.put("sha256",hash.toString()).put("size",source.length()).put("action","prepare");
            if (!current(source,connection)) return;
            var plan=post(get("base"),"device-upload",body,connection);
            if (!plan.has("artifactId")) {
                var urls=plan.getJSONObject("missing");
                int part=plan.getInt("partSize");
                if (part<=0 || part>4194304) throw new IOException();
                var keys=urls.keys();
                while(keys.hasNext()) {
                    if (!current(source,connection)) return;
                    String key=keys.next();
                    long start=Long.parseLong(key)*part;
                    f.seek(start);
                    byte[] data=new byte[(int)Math.min(part,f.length()-start)];
                    f.readFully(data);
                    var req=new Request.Builder().url(urls.getString(key)).put(RequestBody.create(data,null)).build();
                    if (!req.isHttps()) throw new IOException();
                    try (var r=http.newCall(req).execute()) { if (!r.isSuccessful()) throw new IOException(); }
                }
                if (!current(source,connection)) return;
                plan=post(get("base"),"device-upload",body.put("action","complete"),connection);
            }
            synchronized(this) {
                if (current(source,connection) && plan.has("artifactId")) clear();
            }
        } catch(Exception e) { notice="上传中断，保留分片并重试"; }
        finally { synchronized(this) { uploading=false; } }
    }
}
