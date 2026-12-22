package cc.guyimaple.project.babata.capability;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 提供仅使用本地模拟数据的天气查询。 */
public final class MockWeatherProvider implements CapabilityProvider {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final CapabilityDescriptor WEATHER = new CapabilityDescriptor("mock.weather", 1,
            "查询模拟天气，不访问外部服务", JSON.readTree("""
            {"type":"object","required":["city"],"additionalProperties":false,
             "properties":{"city":{"type":"string","minLength":1,"maxLength":80,"pattern":"[^\\\\s]"}}}
            """), JSON.readTree("""
            {"type":"object","required":["city","temperatureC"],"additionalProperties":false,
             "properties":{"city":{"type":"string"},"temperatureC":{"type":"integer"}}}
            """));

    /** 返回模拟天气的城市参数和结果字段约束。 */
    @Override
    public CapabilityDescriptor descriptor() {
        return WEATHER;
    }

    /** 复用输入城市并生成固定的模拟气温。 */
    @Override
    public JsonNode invoke(JsonNode input) {
        return JSON.createObjectNode().put("city", input.get("city").asString()).put("temperatureC", 22);
    }
}
