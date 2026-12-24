package cc.guyimaple.project.babata.task.web.controller;

import cc.guyimaple.project.babata.api.service.ExecutionKeys;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.service.TaskRunService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** 处理运行中的任务控制请求。 */
@RestController
@RequestMapping("/api/v1/runs")
@RequiredArgsConstructor
public class RunController {
    private final ExecutionKeys keys;
    private final TaskRunService tasks;
    private final OwnerContext owners;

    /** 通过幂等服务取消当前账户指定的运行。 */
    @PostMapping("/{id:[1-9][0-9]{0,18}}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable("id") String id, @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        long runId = Long.parseLong(id);
        keys.execute("cancel", id, key, null, Boolean.class, () -> {
            tasks.cancel(owners.currentId(), runId);
            return true;
        });
    }
}
