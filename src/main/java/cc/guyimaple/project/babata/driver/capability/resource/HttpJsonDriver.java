package cc.guyimaple.project.babata.driver.capability.resource;

import cc.guyimaple.project.babata.exception.capability.resource.ResourceFailure;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;

/** 固定读取已登记的 JSON 文档，调用参数不能改写请求。 */
@Component
public final class HttpJsonDriver implements DirectDriver {
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    /** 返回受限 HTTP JSON 驱动键。 */
    public String key() { return "http"; }

    /** 首版只接受固定地址的只读 GET，不支持请求参数映射。 */
    public void validate(JsonNode endpoint, String operation, JsonNode mapping, String effect) {
        if (!"GET".equals(operation) || !"READ".equals(effect) || !mapping.isEmpty()
                || endpoint.has("transport")) throw new IllegalArgumentException();
    }

    /** 仅用 HEAD 检查可达性，不读取业务内容。 */
    public List<String> probe(DirectConnection connection) {
        connection.exchange("HEAD", null, null, null);
        return List.of();
    }

    /** 只接受空对象，验证媒体类型与完整 JSON 后返回结果。 */
    public JsonNode invoke(DirectConnection connection, String operation, JsonNode arguments) {
        if (!"GET".equals(operation)) throw new ResourceFailure("UNKNOWN_OPERATION");
        if (!arguments.isObject() || !arguments.isEmpty()) throw new ResourceFailure("INVALID_INPUT");
        var reply = connection.exchange("GET", null, null, null);
        if (!"application/json".equalsIgnoreCase(reply.type()) || reply.body().isBlank())
            throw new ResourceFailure("INVALID_OUTPUT");
        try {
            return JSON.readTree(reply.body());
        } catch (RuntimeException invalid) {
            throw new ResourceFailure("INVALID_OUTPUT");
        }
    }

    /** 固定 GET 只接受空对象，在额度预留之前拒绝多余字段。 */
    @Override
    public JsonNode inputSchema(JsonNode declared) {
        var effective = JSON.createObjectNode().setAll((tools.jackson.databind.node.ObjectNode) declared);
        effective.put("type", "object");
        effective.put("maxProperties", 0);
        return effective;
    }
}
