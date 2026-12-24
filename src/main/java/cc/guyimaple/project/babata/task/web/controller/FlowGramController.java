package cc.guyimaple.project.babata.task.web.controller;

import cc.guyimaple.project.babata.task.service.FlowGramService;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** 为工作室提供原生画布的持久接口，任务标识对应平台运行号。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/flowgram")
public class FlowGramController {
    private final FlowGramService runtime;

    /** 查询当前账户是否启用了运行时。 */
    @GetMapping("/info")
    public Map<String, Object> info() {
        return runtime.info();
    }

    /** 按工作流标识校验草稿，指定修订号时改为校验历史版本。 */
    @PostMapping("/workflows/{id}/validate")
    public Map<String, Object> validate(@PathVariable("id") long id,
            @RequestParam(value = "revision", required = false) Integer revision,
            @RequestBody Map<String, Object> inputs) {
        return runtime.validate(id, revision, inputs);
    }

    /** 提交指定发布版本，返回运行时任务标识。 */
    @PostMapping("/workflows/{id}/versions/{revision}/runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> run(@PathVariable("id") long id, @PathVariable("revision") int revision,
                                   @RequestHeader("Idempotency-Key") String key,
                                   @RequestBody Map<String, Object> inputs) {
        return runtime.run(id, revision, key, inputs);
    }

    /** 查询持久任务的节点级执行报告。 */
    @GetMapping("/task/report")
    public Map<String, Object> report(@RequestParam("taskID") String taskId) {
        return runtime.report(taskId);
    }

    /** 查询执行结果，保留 JSON 字段类型。 */
    @GetMapping("/task/result")
    public Map<String, Object> result(@RequestParam("taskID") String taskId) {
        return runtime.result(taskId);
    }

    /** 仅转交任务标识，不接受运行时地址。 */
    @PutMapping("/task/cancel")
    public Map<String, Object> cancel(@RequestBody Map<String, String> body) {
        return runtime.cancel(body.get("taskID"));
    }
}
