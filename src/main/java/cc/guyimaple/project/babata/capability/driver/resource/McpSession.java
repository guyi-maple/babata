package cc.guyimaple.project.babata.capability.driver.resource;

import cc.guyimaple.project.babata.capability.exception.resource.ResourceFailure;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.*;
import lombok.RequiredArgsConstructor;
import java.io.IOException;
import java.util.*;

/** 一次调用的协议状态，防止在不同账户或入口之间转移会话。 */
@RequiredArgsConstructor
final class McpSession implements AutoCloseable {
    private static final McpJsonMapper MCP = McpJsonDefaults.getMapper();
    private static final List<String> VERSIONS = List.of("2025-11-25", "2025-06-18", "2025-03-26");

    private final DirectConnection connection;
    private String sessionId;
    private String version;

    List<String> discover() {
        var init = new InitializeRequest(VERSIONS.getFirst(), ClientCapabilities.builder().build(),
                new Implementation("babata", "1.0"));
        var server = call(McpSchema.METHOD_INITIALIZE, init, InitializeResult.class);
        if (!VERSIONS.contains(server.protocolVersion()) || server.capabilities().tools() == null)
            throw new ResourceFailure("PROTOCOL_ERROR");
        version = server.protocolVersion();
        send(new JSONRPCNotification(McpSchema.METHOD_NOTIFICATION_INITIALIZED));
        var names = new LinkedHashSet<String>();
        var cursors = new HashSet<String>();
        String cursor = null;
        do {
            var page = call(McpSchema.METHOD_TOOLS_LIST, cursor == null ? Map.of() : Map.of("cursor", cursor),
                    ListToolsResult.class);
            for (var tool : page.tools()) {
                if (!tool.name().matches("[a-zA-Z0-9_.-]{1,128}") || !names.add(tool.name()))
                    throw new ResourceFailure("PROTOCOL_ERROR");
                if (names.size() > 256) throw new ResourceFailure("RESULT_TOO_LARGE");
            }
            cursor = page.nextCursor();
            if (cursor != null && (!cursors.add(cursor) || cursors.size() > 16))
                throw new ResourceFailure("PROTOCOL_ERROR");
        } while (cursor != null);
        return List.copyOf(names);
    }

    private DirectReply send(JSONRPCMessage message) {
        try {
            return connection.exchange("POST", MCP.writeValueAsBytes(message), sessionId, version);
        } catch (IOException error) {
            throw new ResourceFailure("PROTOCOL_ERROR");
        }
    }

    <T> T call(String method, Object params, Class<T> type) {
        String id = UUID.randomUUID().toString();
        var response = send(new JSONRPCRequest("2.0", method, id, params));
        if (response.session() != null) {
            if (!response.session().matches("[!-~]{1,256}") || version != null && !response.session().equals(sessionId))
                throw new ResourceFailure("PROTOCOL_ERROR");
            sessionId = response.session();
        }
        try {
            for (var frame : frames(response)) {
                var message = McpSchema.deserializeJsonRpcMessage(MCP, frame);
                if (message instanceof JSONRPCNotification) continue;
                if (!(message instanceof JSONRPCResponse result) || !"2.0".equals(result.jsonrpc()) || !id.equals(result.id()))
                    throw new ResourceFailure("PROTOCOL_ERROR");
                if (result.error() != null) throw new ResourceFailure("MCP_ERROR");
                return MCP.convertValue(result.result(), type);
            }
        } catch (IOException | IllegalArgumentException malformed) {
            throw new ResourceFailure("PROTOCOL_ERROR");
        }
        throw new ResourceFailure("PROTOCOL_ERROR");
    }

    private List<String> frames(DirectReply response) {
        if ("application/json".equalsIgnoreCase(response.type())) return List.of(response.body());
        if (!"text/event-stream".equalsIgnoreCase(response.type())) throw new ResourceFailure("PROTOCOL_ERROR");
        // 仅解析本次请求对应的有限事件流，不建立后台订阅。
        var frames = new ArrayList<String>();
        var data = new StringBuilder();
        for (String line : response.body().lines().toList()) {
            if (line.startsWith("data:")) data.append(line.substring(5).stripLeading()).append('\n');
            if (line.isEmpty() && !data.isEmpty()) {
                frames.add(data.toString());
                data.setLength(0);
            }
        }
        return frames;
    }

    /** 尝试释放上游会话；清理失败不能触发已完成操作重放。 */
    public void close() {
        if (sessionId != null) {
            try {
                connection.exchange("DELETE", null, sessionId, version);
            } catch (ResourceFailure ignored) {
                // 外层仍会关闭独占连接池。
            }
        }
    }
}
