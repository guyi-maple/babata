package cc.guyimaple.project.babata.capability.web.controller;

import cc.guyimaple.project.babata.capability.web.response.CatalogTool;
import cc.guyimaple.project.babata.capability.web.response.InvocationResult;
import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import java.util.List;

/** 提供工具目录和内置工具调用入口。 */
@RestController
@RequestMapping("/api/v1/capabilities")
@RequiredArgsConstructor
public class CapabilityController {
    private final CapabilityDispatcher dispatcher;

    /** 列出当前账户可用的内置工具。 */
    @GetMapping
    public List<CatalogTool> catalog() {
        return dispatcher.catalog();
    }

    /** 按账户调用内置工具，使用幂等键重放已完成的结果。 */
    @PostMapping("/{id}/invoke")
    public InvocationResult invoke(@PathVariable("id") Long id,
                                   @RequestHeader("Idempotency-Key") String key, @RequestBody JsonNode input) {
        return dispatcher.invoke(id, key, input);
    }
}
