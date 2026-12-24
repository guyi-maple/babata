package cc.guyimaple.project.babata.task.web.controller;

import cc.guyimaple.project.babata.task.service.CapabilityGateway;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import java.util.*;

/** 只接受认证账户的发布、确认和回执操作。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/capabilities")
public class GatewayController {
    private final CapabilityGateway gateway;

    /** 列出当前账户的发布记录。 */
    @GetMapping("/publications")
    public List<Map<String,Object>> publications() { return gateway.publications(); }

    /** 发布、更新授权或停用能力。 */
    @PostMapping("/publications")
    public Map<String,Object> publish(@RequestBody JsonNode body) { return gateway.publish(body); }

    /** 申请调用，返回参数摘要。 */
    @PostMapping("/calls")
    public Map<String,Object> prepare(@RequestHeader("Idempotency-Key") String key, @RequestBody JsonNode body) {
        if (key.startsWith("reserved/") || key.startsWith("plan/") || key.startsWith("resource/")) throw new IllegalArgumentException();
        return gateway.prepare(key, body);
    }

    /** 确认或拒绝原始请求。 */
    @PostMapping("/calls/{id}/decision")
    public Map<String,Object> decide(@PathVariable("id") long id, @RequestBody JsonNode body) {
        return gateway.decide(id, body);
    }

    /** 查询状态并对账。 */
    @GetMapping("/calls/{id}")
    public Map<String,Object> get(@PathVariable("id") long id) { return gateway.inspect(id, false); }

    /** 请求取消并返回实际状态。 */
    @PostMapping("/calls/{id}/cancel")
    public Map<String,Object> cancel(@PathVariable("id") long id) { return gateway.inspect(id, true); }
}
