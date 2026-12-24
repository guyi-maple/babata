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

    /** 获取用于当前轮规划的内置执行器。 */
    @GetMapping("/choices")
    public List<Choice> choices() { return tasks.choices(); }

    /** 校验服务身份后接受用户消息来源，账户仍取自用户令牌。 */
    @PostMapping("/preview")
    public TaskCard preview(@RequestHeader(value = "X-Babata-Service", defaultValue = "") String key,
                            @RequestBody Delegation input) {
        if (secret.isBlank() || !java.security.MessageDigest.isEqual(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                key.getBytes(java.nio.charset.StandardCharsets.UTF_8))) throw new NoSuchElementException();
        return tasks.preview(input);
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
}
