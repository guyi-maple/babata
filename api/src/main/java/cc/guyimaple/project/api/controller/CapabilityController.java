package cc.guyimaple.project.api.controller;

import cc.guyimaple.project.babata.capability.GrantedCapability;
import cc.guyimaple.project.babata.capability.InvocationResult;
import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import java.util.List;

/** 接收授权能力的查询、开通和调用请求。 */
@RestController
@RequestMapping("/api/v1/capabilities")
@RequiredArgsConstructor
public class CapabilityController {
    private final CapabilityDispatcher dispatcher;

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

    /** 为当前用户开通仍需逐次审批的本地模拟写权限。 */
    @PostMapping("/mock-write/enable")
    public GrantedCapability enableMockWrite() {
        return dispatcher.enableMockWrite();
    }

    /** 传入能力、授权、幂等键及输入并返回调用结果。 */
    @PostMapping("/{id}/invoke")
    public InvocationResult invoke(@PathVariable("id") Long id, @RequestParam("grantId") Long grantId,
                                   @RequestHeader("Idempotency-Key") String key, @RequestBody JsonNode input) {
        return dispatcher.invoke(id, grantId, key, input);
    }
}
