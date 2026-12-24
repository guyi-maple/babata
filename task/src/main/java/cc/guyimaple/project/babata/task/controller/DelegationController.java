package cc.guyimaple.project.babata.task.controller;

import cc.guyimaple.project.babata.tasksdk.*;
import cc.guyimaple.project.babata.tasksdk.service.TaskClient;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.NoSuchElementException;

/** 任务卡由用户读取和决定，来源写入仅允许可信会话服务。 */
@RestController
@RequestMapping("/api/v1/delegations")
@RequiredArgsConstructor
public class DelegationController {
    private final TaskClient tasks;
    @Value("${babata.task-sdk.secret:}") private String secret;

    /** 获取本轮可用的内置与本地执行器。 */
    @GetMapping("/choices")
    public List<Choice> choices() { return tasks.choices(); }

    /** 校验服务身份后接受用户消息来源，账户仍取自用户令牌。 */
    @PostMapping("/preview")
    public TaskCard preview(@RequestHeader(value = "X-Babata-Service", defaultValue = "") String key,
                            @RequestBody Delegation input) {
        verify(key);
        return tasks.preview(input);
    }

    /** 仅受信会话可登记变更意图，提交仍走统一决定接口。 */
    @PostMapping("/manage")
    public ManagementReply manage(@RequestHeader(value = "X-Babata-Service", defaultValue = "") String key,
                                  @RequestBody Management command) {
        verify(key);
        return tasks.manage(command);
    }

    private void verify(String key) {
        if (secret.isBlank() || !java.security.MessageDigest.isEqual(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                key.getBytes(java.nio.charset.StandardCharsets.UTF_8))) throw new NoSuchElementException();
    }

    /** 核对决定并返回可重放回执。 */
    @PostMapping("/{id}/decision")
    public TaskCard decide(@PathVariable("id") long id, @RequestBody Decision input) { return tasks.decide(id, input); }

    /** 返回本人提案的当前状态。 */
    @GetMapping("/{id}")
    public TaskCard card(@PathVariable("id") long id) { return tasks.card(id); }

    /** 只读查询最近的本人任务。 */
    @GetMapping("/recent")
    public String recent() { return tasks.recent(); }
    /** 返回当前用户目标相关的只读能力摘要。 */
    @PostMapping("/discover")
    public tools.jackson.databind.JsonNode discover(@RequestBody DiscoveryRequest request) {
        return tasks.discover(request);
    }


    /** 先验证服务身份，配置工具不暴露用户许可签发操作。 */
    @PostMapping("/configure")
    public String configure(@RequestHeader(value = "X-Babata-Service", defaultValue = "") String key,
                            @RequestBody ConfigurationTurn turn) {
        verify(key);
        return tasks.configure(turn);
    }

    /** 仅接受通过服务校验的会话工具请求。 */
    @PostMapping("/resource-tool")
    public tools.jackson.databind.JsonNode resourceTool(@RequestHeader(value = "X-Babata-Service", defaultValue = "") String key,
                                                       @RequestBody tools.jackson.databind.JsonNode request) {
        verify(key);
        return tasks.resourceTool(request);
    }
}
