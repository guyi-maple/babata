package cc.guyimaple.project.babata.capability.driver.resource;

import cc.guyimaple.project.babata.capability.exception.resource.ResourceFailure;
import io.modelcontextprotocol.spec.McpSchema;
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
        try (var session = new McpSession(connection)) {
            return session.discover();
        }
    }

    /** 先确认绑定的工具存在，再区分结构化结果与纯文本。 */
    public JsonNode invoke(DirectConnection connection, String operation, JsonNode arguments) {
        try (var session = new McpSession(connection)) {
            if (!session.discover().contains(operation)) throw new ResourceFailure("UNKNOWN_OPERATION");
            var args = JSON.convertValue(arguments, new TypeReference<Map<String, Object>>() {});
            var result = session.call(McpSchema.METHOD_TOOLS_CALL, new CallToolRequest(operation, args), CallToolResult.class);
            if (Boolean.TRUE.equals(result.isError())) throw new ResourceFailure("TOOL_ERROR");
            if (result.structuredContent() != null) return JSON.valueToTree(result.structuredContent());
            if (result.content() != null && result.content().size() == 1 && result.content().getFirst() instanceof TextContent text)
                return JSON.valueToTree(text.text());
            throw new ResourceFailure("INVALID_OUTPUT");
        }
    }
}
