package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.capability.domain.dto.CapabilityDescriptor;
import cc.guyimaple.project.babata.capability.domain.dto.CapabilityPolicy;
import cc.guyimaple.project.babata.capability.provider.CapabilityProvider;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 每次启动使用不同名称，保证主助手与调度器无法依赖预设场景。 */
class ArbitraryFixture implements CapabilityProvider {
    static final String CODE = "fixture." + UUID.randomUUID();
    final AtomicInteger count = new AtomicInteger();

    /** 使用最小的自定义对象模式。 */
    public CapabilityDescriptor descriptor() {
        var schema = JsonMapper.builder().build().readTree("""
                {"type":"object","required":["value"],"properties":{"value":{"type":"integer"}},"additionalProperties":false}
                """);
        return new CapabilityDescriptor(CODE,7,"test fixture",schema,schema,
                new CapabilityPolicy("test",CODE,List.of(),"READ_ONLY","LOW",List.of(),"SYNC",60,true,false,false,"REPLAY"));
    }

    /** 仅在集成测试上下文中注册。 */
    public boolean visibleTo(long owner) { return true; }

    /** 使用账户级网关发布做第二层授权。 */
    public boolean authorized(long owner) { return true; }

    /** 精确统计实际执行次数。 */
    public JsonNode invoke(JsonNode input) {
        count.incrementAndGet();
        return input;
    }
}
