package cc.guyimaple.project.babata.capability.driver.resource;

import cc.guyimaple.project.babata.capability.exception.resource.ResourceFailure;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.*;
import lombok.RequiredArgsConstructor;
import java.io.IOException;
import java.util.*;

import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpClientTransport;
import reactor.core.publisher.Mono;
import java.util.function.Function;

/** 在固定地址和凭据的独占连接上传输 SDK 消息，不建立后台订阅。 */
@RequiredArgsConstructor
final class DirectMcpTransport implements McpClientTransport {
    private static final McpJsonMapper MCP = McpJsonDefaults.getMapper();
    private final DirectConnection connection;
    private Function<Mono<JSONRPCMessage>, Mono<JSONRPCMessage>> handler;
    private String sessionId;
    private String version;
    private ResourceFailure failure;

    /** SDK 负责请求匹配及会话状态，传输层保留响应处理器。 */
    public Mono<Void> connect(Function<Mono<JSONRPCMessage>, Mono<JSONRPCMessage>> handler) {
        this.handler = handler;
        return Mono.empty();
    }

    /** 使用同一 SDK 映射器解码泛型协议对象。 */
    public <T> T unmarshalFrom(Object data, TypeRef<T> type) {
        return MCP.convertValue(data, type);
    }

    /** 仅协商支持 Streamable HTTP 的协议版本。 */
    public List<String> protocolVersions() {
        return List.of("2025-03-26", "2025-06-18", "2025-11-25");
    }

    /** 每次投递均重新通过 DirectConnection 检查授权，禁止重放丢失的响应。 */
    public Mono<Void> sendMessage(JSONRPCMessage message) {
        return Mono.defer(() -> {
            try {
                var response = connection.exchange("POST", MCP.writeValueAsBytes(message), sessionId, version);
                if (!(message instanceof JSONRPCRequest request)) return Mono.empty();
                if (response.session() != null) {
                    if (!response.session().matches("[!-~]{1,256}") || version != null && !response.session().equals(sessionId))
                        throw new ResourceFailure("PROTOCOL_ERROR");
                    sessionId = response.session();
                }
                for (var frame : frames(response)) {
                    var incoming = McpSchema.deserializeJsonRpcMessage(MCP, frame);
                    if (incoming instanceof JSONRPCNotification) continue;
                    if (!(incoming instanceof JSONRPCResponse result) || !"2.0".equals(result.jsonrpc())
                            || !request.id().equals(result.id())) throw new ResourceFailure("PROTOCOL_ERROR");
                    if (McpSchema.METHOD_INITIALIZE.equals(request.method()) && result.error() == null)
                        version = MCP.convertValue(result.result(), InitializeResult.class).protocolVersion();
                    return handler.apply(Mono.just(incoming)).then();
                }
                throw new ResourceFailure("PROTOCOL_ERROR");
            } catch (IOException | IllegalArgumentException malformed) {
                failure = new ResourceFailure("PROTOCOL_ERROR");
                return Mono.error(failure);
            } catch (ResourceFailure error) {
                failure = error;
                return Mono.error(error);
            }
        });
    }

    ResourceFailure error() {
        return failure == null ? new ResourceFailure("MCP_ERROR") : failure;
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
    public Mono<Void> closeGracefully() {
        return Mono.fromRunnable(() -> {
            if (sessionId == null) return;
            var session = sessionId;
            sessionId = null;
            try {
                connection.exchange("DELETE", null, session, version);
            } catch (ResourceFailure ignored) {
                // 释放失败不影响业务回执，外层仍会关闭独占连接。
            }
        });
    }
}
