package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.capability.domain.dto.CapabilityDescriptor;
import cc.guyimaple.project.babata.capability.domain.dto.CapabilityPolicy;
import cc.guyimaple.project.babata.capability.provider.CapabilityProvider;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 用随机版本引用及非对称输入输出验证图不依赖字段名。 */
class MappingFixture implements CapabilityProvider {
    static final String CODE = "mapping."+UUID.randomUUID();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    final AtomicInteger writes = new AtomicInteger();

    /** 输入与输出使用不同的键。 */
    public CapabilityDescriptor descriptor() {
        var schema = """
                {"type":"object","properties":{"seed":{"type":"integer"}},"required":["seed"],"additionalProperties":false}
                """;
        return new CapabilityDescriptor(CODE,3,"mapped",JSON.readTree(schema),JSON.readTree(schema.replace("seed","next")),
                new CapabilityPolicy("mapping",CODE,List.of(),"SIDE_EFFECT","HIGH",List.of(),"SYNC",30,true,false,false,"REPLAY"));
    }

    /** 仅由测试应用导入。 */
    public boolean visibleTo(long owner) { return true; }

    /** 配额与每次写入仍由网关检查。 */
    public boolean authorized(long owner) { return true; }

    /** 统计真实进入提供方的次数。 */
    public JsonNode invoke(JsonNode input) {
        writes.incrementAndGet();
        return JSON.createObjectNode().put("next",input.get("seed").asInt()+1);
    }
}
