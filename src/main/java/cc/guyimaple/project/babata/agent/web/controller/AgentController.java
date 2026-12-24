package cc.guyimaple.project.babata.agent.web.controller;

import cc.guyimaple.project.babata.api.web.response.RunEventResponse;
import cc.guyimaple.project.babata.agent.web.response.AgentDefinition;
import cc.guyimaple.project.babata.agent.web.request.AgentDraft;
import cc.guyimaple.project.babata.agent.web.request.AgentTestInput;
import cc.guyimaple.project.babata.agent.web.response.AgentTestResult;
import cc.guyimaple.project.babata.agent.web.request.NewAgent;
import cc.guyimaple.project.babata.agent.web.response.PublishedAgent;
import cc.guyimaple.project.babata.agent.service.AgentRegistry;
import cc.guyimaple.project.babata.agent.service.RunService;
import cc.guyimaple.project.babata.api.service.ExecutionKeys;
import cc.guyimaple.project.babata.api.web.ApiPage;
import cc.guyimaple.project.babata.api.web.RunStream;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

/** 接收智能体编辑、版本管理及调试请求。 */
@RestController
@RequestMapping("/api/v1/agents")
@RequiredArgsConstructor
public class AgentController {
    private final AgentRegistry agents;

    private final RunService runtime;

    private final ExecutionKeys keys;

    /** 提交基本信息并返回新定义和修订标签。 */
    @PostMapping
    public ResponseEntity<AgentDefinition> create(@RequestBody NewAgent input) {
        return response(HttpStatus.CREATED, agents.create(input));
    }

    /** 解析分页参数后返回定义列表及下一页游标。 */
    @GetMapping
    public ResponseEntity<List<AgentDefinition>> list(@RequestParam Map<String, String> pagination) {
        return ApiPage.read(pagination, agents::list);
    }

    /** 返回指定定义及可用于条件更新的标签。 */
    @GetMapping("/{id}")
    public ResponseEntity<AgentDefinition> get(@PathVariable("id") Long id) {
        return response(HttpStatus.OK, agents.get(id));
    }

    /** 读取目标智能体尚未发布的配置。 */
    @GetMapping("/{id}/draft")
    public AgentDraft draft(@PathVariable("id") Long id) {
        return agents.draft(id);
    }

    /** 解析条件请求头并按修订号提交草稿。 */
    @PutMapping("/{id}/draft")
    public ResponseEntity<AgentDefinition> save(@PathVariable("id") Long id, @RequestHeader("If-Match") String match,
                                                @RequestBody AgentDraft input) {
        return response(HttpStatus.OK, agents.save(id, revision(match), input));
    }

    /** 按请求修订号发布草稿并返回递增后的标签。 */
    @PostMapping("/{id}/publish")
    public ResponseEntity<PublishedAgent> publish(@PathVariable("id") Long id, @RequestHeader("If-Match") String match) {
        long revision = revision(match);
        return ResponseEntity.status(HttpStatus.CREATED).eTag("\"" + (revision + 1) + "\"")
                .body(agents.publish(id, revision));
    }

    /** 按幂等键执行单次调试并返回结果。 */
    @PostMapping("/{id}/test-runs")
    public AgentTestResult debug(@PathVariable("id") Long id, @RequestBody AgentTestInput input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return keys.execute("agent-test", id.toString(), key, input, AgentTestResult.class, () -> runtime.debug(id, input));
    }

    /** 将支持同键重放的调试事件编码为服务器推送事件。 */
    @PostMapping(value = "/{id}/test-runs/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<RunEventResponse>> stream(@PathVariable("id") Long id, @RequestBody AgentTestInput input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return RunStream.encode(keys.stream(id.toString(), key, input, () -> runtime.stream(id, input)));
    }

    /** 解析游标并返回指定智能体的发布历史。 */
    @GetMapping("/{id}/versions")
    public ResponseEntity<List<PublishedAgent>> versions(@PathVariable("id") Long id,
                                         @RequestParam Map<String, String> pagination) {
        return ApiPage.read(pagination, (limit, offset) -> agents.versions(id, limit, offset));
    }

    /** 按智能体及版本标识取得指定快照。 */
    @GetMapping("/{id}/versions/{version}")
    public PublishedAgent version(@PathVariable("id") Long id, @PathVariable("version") Long version) {
        return agents.version(id, version);
    }

    /** 解析修订标签并将所选版本设为当前版本。 */
    @PostMapping("/{id}/versions/{version}/activate")
    public ResponseEntity<AgentDefinition> activate(@PathVariable("id") Long id, @PathVariable("version") Long version,
                                                    @RequestHeader("If-Match") String match) {
        return response(HttpStatus.OK, agents.activate(id, version, revision(match)));
    }

    private static long revision(String match) {
        if (!match.matches("\"[0-9]+\"|[0-9]+")) throw new IllegalArgumentException();
        return Long.parseLong(match.replace("\"", ""));
    }

    private static ResponseEntity<AgentDefinition> response(HttpStatus status, AgentDefinition agent) {
        return ResponseEntity.status(status).eTag("\"" + agent.version() + "\"").body(agent);
    }
}
