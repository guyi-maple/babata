package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.capability.domain.dto.CapabilityDescriptor;
import cc.guyimaple.project.babata.capability.domain.dto.CapabilityPolicy;
import cc.guyimaple.project.babata.capability.domain.dto.ProviderCall;
import cc.guyimaple.project.babata.capability.domain.dto.ProviderReceipt;
import cc.guyimaple.project.babata.capability.provider.CapabilityProvider;
import cc.guyimaple.project.babata.capability.provider.CurrentTimeProvider;
import tools.jackson.databind.JsonNode;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** 测试专用异步时钟，模拟执行完成后首个回执丢失。 */
class ReceiptFixture implements CapabilityProvider {
    final Map<String,JsonNode> results = new ConcurrentHashMap<>();
    final java.util.concurrent.atomic.AtomicInteger deliveries = new java.util.concurrent.atomic.AtomicInteger();
    final CurrentTimeProvider source = new CurrentTimeProvider(Clock.systemUTC());
    volatile boolean allowed = true;
    volatile boolean visible = true;
    volatile boolean lose;

    /** 与内置工具同名，来源和版本独立。 */
    public CapabilityDescriptor descriptor() {
        var d = source.descriptor();
        return new CapabilityDescriptor(d.code(),2,d.description(),d.inputSchema(),d.outputSchema(),
                new CapabilityPolicy("fixture","clock",List.of(),"READ_ONLY","LOW",List.of("clock.read"),
                        "ASYNC",60,true,true,true,"QUERY_KEY"));
    }

    /** 模拟撤下注册。 */
    public boolean visibleTo(long owner) { return visible; }

    /** 模拟权限变更。 */
    public boolean authorized(long owner) { return allowed; }

    /** 生成符合声明的结果。 */
    public JsonNode invoke(JsonNode input) { return source.invoke(input); }

    /** 先记录真实调用次数，再模拟传输异常。 */
    public ProviderReceipt start(ProviderCall call, JsonNode input) {
        deliveries.incrementAndGet();
        results.put(call.operationKey(),invoke(input));
        if (lose) throw new IllegalStateException("private upstream error");
        return new ProviderReceipt("ACCEPTED",call.operationKey(),null);
    }

    /** 仅按首次调用键查账。 */
    public ProviderReceipt query(ProviderCall call, String id) {
        return new ProviderReceipt("SUCCEEDED",call.operationKey(),results.get(call.operationKey()));
    }

    /** 返回取消回执。 */
    public ProviderReceipt cancel(ProviderCall call, String id) {
        return new ProviderReceipt("CANCELLED",id,null);
    }
}
