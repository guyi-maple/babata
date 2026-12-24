package cc.guyimaple.project.babata.task.web.controller;

import cc.guyimaple.project.babata.task.web.response.RunStatus;
import cc.guyimaple.project.babata.task.web.response.RunUpdate;
import cc.guyimaple.project.babata.task.web.response.StepStatus;
import cc.guyimaple.project.babata.task.web.request.TaskOptions;
import cc.guyimaple.project.babata.task.domain.enums.TaskState;
import cc.guyimaple.project.babata.task.service.ManualTaskService;
import cc.guyimaple.project.babata.task.service.RunControl;
import cc.guyimaple.project.babata.api.web.ApiPage;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 接收任务创建、触发、授权与状态查询请求。 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class TaskController {
    private final ManualTaskService service;
    private final cc.guyimaple.project.babata.task.service.TaskProgress progress;
    private final RunControl control;
    private final ObjectMapper json;

    /** 明确确认任务偏好及单项目标的持续授权。 */
    @PutMapping("/tasks/{id}/authorization")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void authorize(@PathVariable("id") String task, @RequestHeader("If-Match") String revision,
                          @RequestBody cc.guyimaple.project.babata.task.web.request.TaskApproval approval) {
        progress.approve(id(task), version(revision), approval);
    }

    /** 按任务版本撤权，保留已产生的回执。 */
    @DeleteMapping("/tasks/{id}/authorization")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable("id") String task, @RequestHeader("If-Match") String revision) {
        progress.revoke(id(task), version(revision));
    }

    /** 查询已确认的偏好、进度与指定业务键的回执。 */
    @GetMapping("/tasks/{id}/progress")
    public Map<String,Object> progress(@PathVariable("id") String task,
                                        @RequestParam(value = "namespace", required = false) String namespace,
                                        @RequestParam(value = "key", required = false) String key) {
        return namespace == null ? progress.read(id(task), key) : progress.read(id(task), namespace, key);
    }

    /** 以二进制附件交付已核验的小型资产，禁止共享缓存。 */
    @GetMapping(value = "/tasks/{id}/progress/asset", produces = "application/octet-stream")
    public ResponseEntity<byte[]> asset(@PathVariable("id") String task, @RequestParam("namespace") String namespace,
                                         @RequestParam("key") String key) {
        return ResponseEntity.ok().header("Cache-Control","private, no-store")
                .header("Content-Disposition","attachment")
                .body(progress.asset(id(task),namespace,key));
    }

    /** 删除本人已过保留期的资产引用，保留操作回执。 */
    @DeleteMapping("/tasks/{id}/progress/result")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void purge(@PathVariable("id") String task, @RequestParam("namespace") String namespace,
                      @RequestParam("key") String key) {
        progress.purge(id(task),namespace,key);
    }

    /** 绑定当前账户内的已发布智能体，返回启用的手动任务标识。 */
    @PostMapping("/tasks")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, String> create(@RequestBody JsonNode body) {
        var budget = body.path("tokenBudget");
        String target = body.has("agentConnectorId") ? "agentConnectorId" : "agentId";
        if (body.has("tokenBudget") && (!budget.isIntegralNumber() || !budget.canConvertToLong())) {
            throw new IllegalArgumentException();
        }
        if (body.size() != (body.has("tokenBudget") ? 3 : 2) + (body.has("options") ? 1 : 0)
                || body.has("options") && !body.get("options").isObject()
                || !body.path(target).isString() || !body.path("objective").isString()) {
            throw new IllegalArgumentException();
        }
        long id = service.create(id(body.get(target).asString()), body.get("objective").asString(),
                body.has("tokenBudget") ? budget.asLong() : null,
                body.has("options") ? json.treeToValue(body.get("options"), TaskOptions.class) : null, body.has("agentConnectorId"));
        return Map.of("id", Long.toString(id));
    }

    /** 用外部消息编号去重，只向指定任务的事件入口投递。 */
    @PostMapping("/tasks/{id}/events")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String,String> event(@PathVariable("id") String task, @RequestHeader("Idempotency-Key") String key,
                                    @RequestBody Map<String,String> body) {
        return Map.of("runId", Long.toString(service.event(id(task), body.get("event"), key)));
    }

    /** 仅在持久化运行后返回标识和可查询的状态地址。 */
    @PostMapping("/tasks/{id}/runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> start(@PathVariable("id") String taskId, @RequestHeader("Idempotency-Key") String key,
                                     @RequestBody JsonNode body) {
        if (body.size() != 1 || !body.path("text").isString()) throw new IllegalArgumentException();
        long run = service.start(id(taskId), key, body.get("text").asString());
        return Map.of("runId", Long.toString(run), "statusUrl", "/api/v1/runs/" + run);
    }

    /** 支持浏览器重登后找回手动、定时和编排产生的运行。 */
    @GetMapping("/tasks/{id}/runs")
    public ResponseEntity<List<Map<String, Object>>> history(@PathVariable("id") String taskId,
                                                              @RequestParam Map<String, String> params) {
        return ApiPage.read(params, (limit, offset) -> service.history(id(taskId), limit, offset));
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


    /** 按状态和游标列出所属账户任务。 */
    @GetMapping("/tasks")
    public ResponseEntity<List<Map<String, Object>>> list(@RequestParam Map<String, String> params) {
        var state = params.containsKey("state") ? TaskState.valueOf(params.get("state")) : null;
        return ApiPage.read(params, (limit, offset) -> service.list(state, limit, offset));
    }

    /** 返回任务配置并提供后续修改所需的版本标签。 */
    @GetMapping("/tasks/{id}")
    public ResponseEntity<Map<String, Object>> detail(@PathVariable("id") String task) {
        var result = service.detail(id(task));
        return ResponseEntity.ok().eTag("\"" + result.get("version") + "\"").body(result);
    }

    /** 按修订号暂停未来触发，保留进行中的运行。 */
    @PostMapping("/tasks/{id}/pause")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void pause(@PathVariable("id") String task, @RequestHeader("If-Match") String revision) {
        service.change(id(task), version(revision), TaskState.PAUSED);
    }

    /** 按修订号重新启用任务。 */
    @PostMapping("/tasks/{id}/activate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void activate(@PathVariable("id") String task, @RequestHeader("If-Match") String revision) {
        service.change(id(task), version(revision), TaskState.ACTIVE);
    }

    /** 返回安全重试的后继运行地址。 */
    @PostMapping("/runs/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> retry(@PathVariable("id") String run) {
        var next = service.retry(id(run));
        return Map.of("runId", Long.toString(next), "statusUrl", "/api/v1/runs/" + next);
    }

    /** 提交本人输入信号，允许早于订阅到达。 */
    @PostMapping("/signals")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void signal(@RequestBody JsonNode body) {
        if (body.size() != 1 || !body.path("correlation").isString()) throw new IllegalArgumentException();
        control.signal(body.get("correlation").asString());
    }

    /** 分页列出指定状态的审批，默认只显示待决定记录。 */
    @GetMapping("/approvals")
    public ResponseEntity<List<Map<String, Object>>> approvals(@RequestParam Map<String, String> params) {
        return ApiPage.read(params, (limit, offset) ->
                control.approvals(params.getOrDefault("status", "PENDING"), limit, offset));
    }

    /** 禁止携带替换参数，只接受原始摘要和明确的布尔决定。 */
    @PostMapping("/approvals/{id}/decision")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decide(@PathVariable("id") String approval, @RequestHeader("If-Match") String revision,
                       @RequestBody JsonNode body) {
        if (body.size() != 2 || !body.path("payloadHash").isString() || !body.path("approved").isBoolean())
            throw new IllegalArgumentException();
        control.decide(id(approval), version(revision), body.get("payloadHash").asString(), body.get("approved").asBoolean());
    }

    /** 查询调用前的审批原文及调用后的回执。 */
    @GetMapping("/runs/{id}/audit")
    public Map<String, Object> audit(@PathVariable("id") String run) {
        return control.audit(id(run));
    }

    /** 逐批读取脱敏事件，短连接结束后客户端使用最后序号重连。 */
    @GetMapping(value = "/runs/{id}/events", produces = "text/event-stream")
    public Flux<ServerSentEvent<RunUpdate>> events(@PathVariable("id") String run,
            @RequestHeader(value = "Last-Event-ID", defaultValue = "0") long last) {
        if (last < 0) throw new IllegalArgumentException();
        var read = control.stream(id(run));
        var cursor = new java.util.concurrent.atomic.AtomicLong(last);
        // 数据库访问移到阻塞调度器，连接断开即取消下一轮查询。
        return Flux.defer(() -> Flux.fromIterable(read.apply(cursor.get())))
                .subscribeOn(Schedulers.boundedElastic())
                .repeatWhen(done -> done.delayElements(java.time.Duration.ofMillis(500)))
                .take(java.time.Duration.ofSeconds(25))
                .takeUntil(e -> java.util.Set.of("SUCCEEDED", "FAILED", "CANCELLED").contains(e.state()))
                .map(e -> {
                    cursor.set(e.sequence());
                    return ServerSentEvent.builder(e).id(Long.toString(e.sequence()))
                            .event(e.snapshot() ? "snapshot" : "state").build();
                });
    }

    private long version(String value) {
        if (!value.matches("\"[0-9]+\"|[0-9]+")) throw new IllegalArgumentException();
        return Long.parseLong(value.replace("\"", ""));
    }

    private long id(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException();
        return Long.parseLong(value);
    }
    /** 查看原任务的只读历史证据。 */
    @GetMapping("/tasks/{id}/archive")
    public List<Map<String,Object>> archive(@PathVariable("id") long id,
            @RequestParam(name="limit",defaultValue="50") int limit,
            @RequestParam(name="offset",defaultValue="0") int offset) {
        return service.archive(id,limit,offset);
    }

}
