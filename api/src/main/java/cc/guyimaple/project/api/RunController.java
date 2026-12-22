package cc.guyimaple.project.api;

import cc.guyimaple.project.agent.registry.DefaultAgentRuntime;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/runs")
public class RunController {
    private final DefaultAgentRuntime runtime;

    private final ExecutionKeys keys;

    public RunController(DefaultAgentRuntime runtime, ExecutionKeys keys) {
        this.keys = keys;
        this.runtime = runtime;
    }

    @PostMapping("/{id}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable("id") UUID id, @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        keys.execute("cancel", id, key, null, Boolean.class, () -> {
            runtime.cancel(id);
            return true;
        });
    }
}
