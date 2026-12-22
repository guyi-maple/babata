package cc.guyimaple.project.api.controller;

import cc.guyimaple.project.agent.registry.service.RunService;
import cc.guyimaple.project.api.service.ExecutionKeys;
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

    /** 通过幂等服务取消当前账户指定的运行。 */
    @PostMapping("/{id}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable("id") UUID id, @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        keys.execute("cancel", id.toString(), key, null, Boolean.class, () -> {
            runtime.cancel(id);
            return true;
        });
    }
}
