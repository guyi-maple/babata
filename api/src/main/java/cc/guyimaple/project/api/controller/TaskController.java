package cc.guyimaple.project.api.controller;

import cc.guyimaple.project.babata.domain.task.RunStatus;
import cc.guyimaple.project.babata.domain.task.StepStatus;
import cc.guyimaple.project.babata.domain.task.service.ManualTaskService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** 接收单智能体任务的创建、手动触发与状态查询请求。 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class TaskController {
    private final ManualTaskService service;

    /** 绑定当前账户内的已发布智能体，返回启用的手动任务标识。 */
    @PostMapping("/tasks")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, String> create(@RequestBody JsonNode body) {
        var budget = body.path("tokenBudget");
        if (body.has("tokenBudget") && (!budget.isIntegralNumber() || !budget.canConvertToLong())) {
            throw new IllegalArgumentException();
        }
        if (body.size() != (body.has("tokenBudget") ? 3 : 2)
                || !body.path("agentId").isString() || !body.path("objective").isString()) {
            throw new IllegalArgumentException();
        }
        long id = service.create(id(body.get("agentId").asString()), body.get("objective").asString(),
                budget.asLong(131072));
        return Map.of("id", Long.toString(id));
    }

    /** 仅在任务与步骤提交后返回运行标识和可查询的状态地址。 */
    @PostMapping("/tasks/{id}/runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> start(@PathVariable("id") String taskId, @RequestHeader("Idempotency-Key") String key,
                                     @RequestBody JsonNode body) {
        if (body.size() != 1 || !body.path("text").isString()) throw new IllegalArgumentException();
        long run = service.start(id(taskId), key, body.get("text").asString());
        return Map.of("runId", Long.toString(run), "statusUrl", "/api/v1/runs/" + run);
    }

    /** 查询指定持久运行，不暴露内部计划或模型凭据。 */
    @GetMapping("/runs/{id}")
    public RunStatus status(@PathVariable("id") String runId) {
        return service.status(id(runId));
    }

    /** 返回当前账户运行的步骤、尝试次数、重试时间与可见结果。 */
    @GetMapping("/runs/{id}/steps")
    public List<StepStatus> steps(@PathVariable("id") String runId) {
        return service.steps(id(runId));
    }

    private long id(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException();
        return Long.parseLong(value);
    }
}
