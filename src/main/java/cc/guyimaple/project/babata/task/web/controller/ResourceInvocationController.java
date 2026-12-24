package cc.guyimaple.project.babata.task.web.controller;

import cc.guyimaple.project.babata.task.service.ResourceInvocations;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/** 发布授权下的资源调用与回执查询，沿用现有网关审批接口。 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ResourceInvocationController {
    private final ResourceInvocations operations;

    /** 按实例列出获准调用的能力契约。 */
    @GetMapping("/resources/{id}/capabilities")
    public List<Map<String, Object>> capabilities(@PathVariable("id") long id) {
        return operations.available(id);
    }

    /** 以账户内唯一调用标识提交操作或重放回执。 */
    @PostMapping("/invocations")
    public Map<String, Object> submit(@RequestBody JsonNode request) {
        return operations.submit(request);
    }

    /** 查询原始调用状态及可交付结果。 */
    @GetMapping("/invocations/{id}")
    public Map<String, Object> get(@PathVariable("id") String id) {
        return operations.get(id);
    }
}
