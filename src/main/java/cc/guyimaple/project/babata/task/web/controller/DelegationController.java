package cc.guyimaple.project.babata.task.web.controller;

import cc.guyimaple.project.babata.delegation.web.response.Choice;
import cc.guyimaple.project.babata.delegation.web.request.Decision;
import cc.guyimaple.project.babata.delegation.web.request.DiscoveryRequest;
import cc.guyimaple.project.babata.delegation.web.response.TaskCard;
import cc.guyimaple.project.babata.delegation.service.DelegationService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;

/** 面向登录用户提供任务候选、提案查询和决定操作。 */
@RestController
@RequestMapping("/api/v1/delegations")
@RequiredArgsConstructor
public class DelegationController {
    private final DelegationService tasks;

    /** 获取本轮可用的内置与本地执行器。 */
    @GetMapping("/choices")
    public List<Choice> choices() { return tasks.choices(); }

    /** 核对决定并返回可重放回执。 */
    @PostMapping("/{id:[0-9]+}/decision")
    public TaskCard decide(@PathVariable("id") long id, @RequestBody Decision input) { return tasks.decide(id, input); }

    /** 返回本人提案的当前状态。 */
    @GetMapping("/{id:[0-9]+}")
    public TaskCard card(@PathVariable("id") long id) { return tasks.card(id); }

    /** 只读查询最近的本人任务。 */
    @GetMapping("/recent")
    public String recent() { return tasks.recent(); }

    /** 返回当前用户目标相关的只读能力摘要。 */
    @PostMapping("/discover")
    public tools.jackson.databind.JsonNode discover(@RequestBody DiscoveryRequest request) {
        return tasks.discover(request);
    }
}
