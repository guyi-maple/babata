package cc.guyimaple.project.babata.device.websocket;

import cc.guyimaple.project.babata.common.domain.DeviceConnector;
import jakarta.websocket.*;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;

/** 仅允许首帧 HELLO 认证，并校验后续消息的会话归属。 */
@RequiredArgsConstructor
public final class DeviceLink extends Endpoint {
    private final DeviceConnector devices;
    private final ObjectMapper json;
    private final com.networknt.schema.Schema protocol;
    private final Map<String, DeviceLink> links;
    private final String connection = UUID.randomUUID().toString();
    private final Set<UUID> seen = new LinkedHashSet<>();
    private Session socket;
    private long device;
    private long second;
    private int count;

    /** 限制单帧长度和未认证连接的停留时间。 */
    @Override
    public void onOpen(Session s, EndpointConfig config) {
        socket=s;
        s.setMaxTextMessageBufferSize(65536);
        s.setMaxIdleTimeout(10000);
        s.addMessageHandler(String.class,(MessageHandler.Whole<String>)this::read);
    }

    private synchronized void read(String raw) {
        try {
            long now = Instant.now().getEpochSecond();
            if (now!=second) { second=now; count=0; }
            if (++count>32 || raw.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>65536)
                throw new IllegalArgumentException();
            var frame = json.readTree(raw);
            if (!protocol.validate(frame).isEmpty()) throw new IllegalArgumentException();
            Instant.parse(frame.get("sentAt").asString());
            String type = frame.path("type").asString("");
            long id = Long.parseLong(frame.path("deviceId").asString(""));
            boolean initial = device==0;
            if (!frame.path("protocolVersion").isInt() || frame.path("protocolVersion").asInt()!=1
                    || !frame.path("payload").isObject() || id<=0 || initial != "HELLO".equals(type)
                    || !initial && (id!=device || !connection.equals(frame.path("connectionId").asString(""))))
                throw new IllegalArgumentException();
            var msg = UUID.fromString(frame.path("msgId").asString(""));
            if (!seen.add(msg)) return;
            if (seen.size()>1024) seen.remove(seen.iterator().next());
            Map<String,Object> data = json.convertValue(frame.get("payload"), new tools.jackson.core.type.TypeReference<>() {});
            var reply = devices.receive(connection,id,type,data);
            if (initial) {
                device=id;
                socket.setMaxIdleTimeout(0);
                links.put(connection,this);
            }
            send(reply);
        } catch (Exception invalid) { close(); }
    }

    synchronized void poll() {
        try {
            if (socket.isOpen()) send(devices.poll(connection,device));
        } catch (Exception expired) { close(); }
    }

    private void send(Map<String,Object> value) {
        if (value.isEmpty()) return;
        var payload = new HashMap<>(value);
        var frame = Map.of("protocolVersion",1,"deviceId",Long.toString(device),"connectionId",connection,
                "type",payload.remove("type"),"sentAt",Instant.now().toString(),"msgId",UUID.randomUUID().toString(),
                "payload",payload);
        socket.getAsyncRemote().setSendTimeout(5000);
        socket.getAsyncRemote().sendText(json.writeValueAsString(frame), result -> {
            if (!result.isOK()) close();
        });
    }

    private void close() {
        try { socket.close(); } catch (java.io.IOException ignored) { links.remove(connection); }
    }

    /** 清理本连接的在线标识，不影响后续接管的连接。 */
    @Override
    public void onClose(Session s, CloseReason reason) {
        links.remove(connection);
        if (device!=0) devices.disconnect(connection,device);
    }
}
