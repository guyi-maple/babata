package cc.guyimaple.project.babata.capability.controller;

import cc.guyimaple.project.babata.capability.GrantedCapability;
import cc.guyimaple.project.babata.capability.InvocationResult;
import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import java.util.List;

/** 提供工具目录、额外授权开通和内置工具调用入口。 */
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

    /** 为当前用户开通仍需逐次审批的本地模拟写权限。 */
    @PostMapping("/mock-write/enable")
    public GrantedCapability enableMockWrite() {
        return dispatcher.enableMockWrite();
    }

    /** 按账户调用内置工具，使用幂等键重放已完成的结果。 */
    @PostMapping("/{id}/invoke")
    public InvocationResult invoke(@PathVariable("id") Long id, @RequestParam(value = "grantId", required = false) Long grantId,
                                   @RequestHeader("Idempotency-Key") String key, @RequestBody JsonNode input) {
        return dispatcher.invoke(id, grantId, key, input);
    }
}
