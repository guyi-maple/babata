package cc.guyimaple.project.api.controller;

import cc.guyimaple.project.agent.registry.service.RunService;
import cc.guyimaple.project.api.service.ExecutionKeys;
import cc.guyimaple.project.babata.domain.task.service.TaskRunService;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** 处理运行中的任务控制请求。 */
@RestController
@RequestMapping("/api/v1/runs")
@RequiredArgsConstructor
public class RunController {
    private final RunService runtime;

    private final ExecutionKeys keys;
    private final TaskRunService tasks;
    private final OwnerContext owners;

    /** 通过幂等服务取消当前账户指定的运行。 */
    @PostMapping("/{id}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable("id") String id, @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        // 数字主键只进入持久任务服务，不回退到调试运行。
        if (id.matches("[1-9][0-9]{0,18}")) {
            long runId = Long.parseLong(id);
            keys.execute("cancel", id, key, null, Boolean.class, () -> {
                tasks.cancel(owners.currentId(), runId);
                return true;
            });
            return;
        }
        // UUID.fromString 也接受缩写，要求标准形式以保证幂等键唯一。
        UUID debugId = UUID.fromString(id);
        if (!debugId.toString().equalsIgnoreCase(id)) throw new IllegalArgumentException();
        keys.execute("cancel", debugId.toString(), key, null, Boolean.class, () -> {
            runtime.cancel(debugId);
            return true;
        });
    }
}
