package cc.guyimaple.babata.phone;

import android.app.Application;
import android.content.SharedPreferences;
import android.content.Intent;
import android.speech.RecognizerIntent;
import android.security.keystore.*;
import android.util.Base64;
import okhttp3.*;
import org.json.JSONObject;
import java.io.*;
import java.security.*;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** 维护设备连接，仅将当前会话的语音输入请求交给本机用户确认。 */
public class Phone extends Application {
    private final OkHttpClient http=new OkHttpClient.Builder().followRedirects(false)
            .retryOnConnectionFailure(false).pingInterval(15,TimeUnit.SECONDS).build();
    private final ScheduledExecutorService io=Executors.newScheduledThreadPool(2);
    private SharedPreferences prefs;
    private volatile WebSocket socket;
    private volatile String session="";
    volatile String notice="";
    private volatile String request = "";
    private Instant deadline = Instant.EPOCH;
    private boolean supported;
    private long ping, retry;
    private int delay=1;

    /** 检测系统语音输入支持并启动连接心跳。 */
    @Override public void onCreate() {
        super.onCreate();
        prefs=getSharedPreferences("phone",MODE_PRIVATE);
        supported = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(getPackageManager()) != null;
        io.scheduleWithFixedDelay(this::tick,0,1,TimeUnit.SECONDS);
    }

    String get(String key) { return prefs.getString(key,""); }
    String command() { return request; }

    String description() {
        return (session.isEmpty() ? "未连接" : "已连接") + "　" + notice;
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

    private JSONObject post(String base,String path,JSONObject body) throws Exception {
        var req=new Request.Builder().url(base+"/api/v1/"+path)
                .post(RequestBody.create(body.toString(),MediaType.get("application/json")));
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
                    var result=post(base,"device-link",new JSONObject().put("name",android.os.Build.MODEL).put("ticket",ticket));
                    disconnect();
                    connect(base,result);
                } catch(Exception e) { notice="配对失败，请检查地址与配对码"; }
            }
        });
    }

    private synchronized void disconnect() {
        if (socket!=null) socket.cancel();
        request="";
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
                                .put("tag","phone").put("capabilities",supported
                                        ? new org.json.JSONArray().put("speech.recognize@1") : new org.json.JSONArray()));
                    } catch(Exception e) { disconnect(); }
                }
            }
            /** 校验连接和设备后接收工具请求。 */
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
            /** 弱网中断时废弃当前请求，避免跨连接提交。 */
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

    private void receive(JSONObject frame) throws Exception {
        if (frame.getInt("protocolVersion")!=1 || !get("id").equals(frame.getString("deviceId"))) throw new IOException();
        String type=frame.getString("type");
        var p=frame.getJSONObject("payload");
        if (type.equals("WELCOME") && session.isEmpty()) {
            session=frame.getString("connectionId");
            delay=1;
            notice=supported ? "等待语音输入请求" : "未安装系统语音识别服务";
            return;
        }
        if (!session.equals(frame.getString("connectionId"))) throw new IOException();

        if (type.equals("PONG") || type.equals("EVENT_ACK")) return;
        if (session.isEmpty() || !supported || !type.equals("TOOL_CALL")
                || !"speech.recognize@1".equals(p.getString("capability"))
                || p.getJSONObject("input").length() != 0) throw new IOException();
        deadline = Instant.parse(p.getString("deadline"));
        request = UUID.fromString(p.getString("callId")).toString();
        notice = "Agent 请求短语音输入。系统识别服务可能联网，识别文字将返回给 Agent。";
    }

    synchronized boolean pending(String id) {
        return !request.isEmpty() && request.equals(id) && Instant.now().isBefore(deadline);
    }

    synchronized void respond(String id, String text) {
        // 本机界面可能晚于原请求返回，过期或跨会话的结果必须丢弃。
        if (!pending(id)) return;
        request = "";
        try {
            boolean ok = text != null && !text.isEmpty() && text.length() <= 4096;
            var output = ok ? new JSONObject().put("text", text) : new JSONObject().put("error", "NO_INPUT");
            send("TOOL_RESULT", new JSONObject().put("callId", id)
                    .put("status", ok ? "SUCCEEDED" : "FAILED").put("output", output));
            notice = ok ? "文字已提交" : "未提交语音输入";
        } catch (Exception e) { disconnect(); }
    }

    private synchronized void tick() {
        try {
            if (!request.isEmpty() && !pending(request)) {
                request = "";
                notice = "请求已过期";
            }
            long now = System.currentTimeMillis();
            if (socket == null && !get("refresh").isEmpty() && now >= retry) {
                connect(get("base"), post(get("base"), "device-refresh",
                        new JSONObject().put("refresh", secret(get("refresh"), false))));
            }
            if (!session.isEmpty() && now > ping) {
                send("PING", new JSONObject());
                ping = now + 10000;
            }
        } catch (Exception e) {
            notice = "连接中断，正在重连。凭据失效时请重新配对";
            disconnect();
        }
    }
}
