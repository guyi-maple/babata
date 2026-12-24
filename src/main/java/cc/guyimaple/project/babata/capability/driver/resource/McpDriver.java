package cc.guyimaple.project.babata.capability.driver.resource;

import cc.guyimaple.project.babata.capability.exception.resource.ResourceFailure;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import org.springframework.ai.mcp.SyncMcpToolCallback;
import java.util.function.BiFunction;
import io.modelcontextprotocol.spec.McpSchema.*;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;

/** 使用 MCP SDK 的消息与结果模型，在受控 HTTP 通道上完成同步 Streamable HTTP 会话。 */
@Component
public final class McpDriver implements DirectDriver {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 返回 MCP 驱动键。 */
    public String key() { return "mcp"; }

    /** 静态限制传输方式及操作名，禁止将命令行配置用作远程入口。 */
    public void validate(JsonNode endpoint, String operation, JsonNode mapping, String effect) {
        if (!"streamable-http".equals(endpoint.path("transport").asString(""))
                || !operation.matches("[a-zA-Z0-9_.-]{1,128}")) throw new IllegalArgumentException();
    }

    /** 初始化后只枚举工具名称，候选不自动成为绑定。 */
    public List<String> probe(DirectConnection connection) {
        return withClient(connection, (client, tools) -> tools.stream()
                .map(tool -> SyncMcpToolCallback.builder().mcpClient(client).tool(tool).build().getOriginalToolName())
                .toList());
    }

    private <T> T withClient(DirectConnection connection, BiFunction<McpSyncClient, List<Tool>, T> action) {
        var transport = new DirectMcpTransport(connection);
        try (var client = McpClient.sync(transport).clientInfo(new Implementation("babata", "1.0"))
                .enableCallToolSchemaCaching(false).build()) {
            if (client.initialize().capabilities().tools() == null) throw new ResourceFailure("PROTOCOL_ERROR");
            var tools = client.listTools().tools();
            var names = new HashSet<String>();
            for (var tool : tools) {
                if (!tool.name().matches("[a-zA-Z0-9_.-]{1,128}") || !names.add(tool.name()))
                    throw new ResourceFailure("PROTOCOL_ERROR");
            }
            return action.apply(client, tools);
        } catch (ResourceFailure controlled) {
            throw controlled;
        } catch (RuntimeException protocol) {
            throw transport.error();
        }
    }

    /** 按原名调用 SDK，保留通用文本工具回调会舍弃的结构化输出。 */
    public JsonNode invoke(DirectConnection connection, String operation, JsonNode arguments) {
        return withClient(connection, (client, tools) -> {
            if (tools.stream().noneMatch(tool -> operation.equals(tool.name()))) throw new ResourceFailure("UNKNOWN_OPERATION");
            var args = JSON.convertValue(arguments, new TypeReference<Map<String, Object>>() {});
            var result = client.callTool(CallToolRequest.builder(operation).arguments(args).build());
            if (Boolean.TRUE.equals(result.isError())) throw new ResourceFailure("TOOL_ERROR");
            if (result.structuredContent() != null) return JSON.valueToTree(result.structuredContent());
            if (result.content() != null && result.content().size() == 1 && result.content().getFirst() instanceof TextContent text)
                return JSON.valueToTree(text.text());
            throw new ResourceFailure("INVALID_OUTPUT");
        });
    }
}
