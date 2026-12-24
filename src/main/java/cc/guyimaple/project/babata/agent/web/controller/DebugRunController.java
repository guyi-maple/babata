package cc.guyimaple.project.babata.agent.web.controller;

import cc.guyimaple.project.babata.agent.service.AgentConnectorService;
import cc.guyimaple.project.babata.api.service.ExecutionKeys;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** 处理交互运行的取消请求，数字任务标识由任务服务接收。 */
@RestController
@RequiredArgsConstructor
public class DebugRunController {
    private final AgentConnectorService runtime;
    private final ExecutionKeys keys;

    /** 校验调试运行标识并在当前账户内幂等取消。 */
    @PostMapping("/api/v1/runs/{id:(?![1-9][0-9]{0,18}$).+}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable("id") String id,
                       @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        // UUID.fromString 也接受缩写，要求标准形式以保证幂等键唯一。
        UUID debugId = UUID.fromString(id);
        if (!debugId.toString().equalsIgnoreCase(id)) throw new IllegalArgumentException();
        keys.execute("cancel", debugId.toString(), key, null, Boolean.class, () -> {
            runtime.cancel(debugId);
            return true;
        });
    }
}
