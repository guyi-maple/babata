package cc.guyimaple.project.api.controller;

import cc.guyimaple.project.babata.capability.GrantedCapability;
import cc.guyimaple.project.babata.capability.InvocationResult;
import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.UUID;

/** 接收授权能力的查询、开通和调用请求。 */
@RestController
@RequestMapping("/api/v1/capabilities")
public class CapabilityController {
    private final CapabilityDispatcher dispatcher;

    public CapabilityController(CapabilityDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    /** 列出当前账户可用的能力及对应授权。 */
    @GetMapping
    public List<GrantedCapability> catalog() {
        return dispatcher.catalog();
    }

    /** 为当前账户开通本地模拟天气读取权限。 */
    @PostMapping("/mock-weather/enable")
    public GrantedCapability enableMockWeather() {
        return dispatcher.enableMockWeather();
    }

    /** 传入能力、授权、幂等键及输入并返回调用结果。 */
    @PostMapping("/{id}/invoke")
    public InvocationResult invoke(@PathVariable("id") UUID id, @RequestParam("grantId") UUID grantId,
                                   @RequestHeader("Idempotency-Key") String key, @RequestBody JsonNode input) {
        return dispatcher.invoke(id, grantId, key, input);
    }
}
