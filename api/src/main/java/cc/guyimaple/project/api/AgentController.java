package cc.guyimaple.project.api;

import cc.guyimaple.project.agent.registry.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import cc.guyimaple.project.babata.domain.RunEvent;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.http.MediaType;
import reactor.core.publisher.Flux;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/agents")
public class AgentController {
    private final AgentRegistry agents;

    private final DefaultAgentRuntime runtime;

    private final ExecutionKeys keys;

    public AgentController(AgentRegistry agents, DefaultAgentRuntime runtime, ExecutionKeys keys) {
        this.keys = keys;
        this.runtime = runtime;
        this.agents = agents;
    }

    @PostMapping
    public ResponseEntity<AgentDefinition> create(@RequestBody NewAgent input) {
        return response(HttpStatus.CREATED, agents.create(input));
    }

    @GetMapping
    public ResponseEntity<List<AgentDefinition>> list(@RequestParam Map<String, String> pagination) {
        return ApiPage.read(pagination, agents::list);
    }

    @GetMapping("/{id}")
    public ResponseEntity<AgentDefinition> get(@PathVariable("id") UUID id) {
        return response(HttpStatus.OK, agents.get(id));
    }

    @GetMapping("/{id}/draft")
    public AgentDraft draft(@PathVariable("id") UUID id) {
        return agents.draft(id);
    }

    @PutMapping("/{id}/draft")
    public ResponseEntity<AgentDefinition> save(@PathVariable("id") UUID id, @RequestHeader("If-Match") String match,
                                                @RequestBody AgentDraft input) {
        return response(HttpStatus.OK, agents.save(id, revision(match), input));
    }

    @PostMapping("/{id}/publish")
    public ResponseEntity<PublishedAgent> publish(@PathVariable("id") UUID id, @RequestHeader("If-Match") String match) {
        long revision = revision(match);
        return ResponseEntity.status(HttpStatus.CREATED).eTag("\"" + (revision + 1) + "\"")
                .body(agents.publish(id, revision));
    }

    @PostMapping("/{id}/test-runs")
    public AgentTestResult debug(@PathVariable("id") UUID id, @RequestBody AgentTestInput input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return keys.execute("agent-test", id, key, input, AgentTestResult.class, () -> runtime.debug(id, input));
    }

    @PostMapping(value = "/{id}/test-runs/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<RunEvent>> stream(@PathVariable("id") UUID id, @RequestBody AgentTestInput input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return RunStream.encode(keys.stream(id, key, input, () -> runtime.stream(id, input)));
    }

    @GetMapping("/{id}/versions")
    public ResponseEntity<List<PublishedAgent>> versions(@PathVariable("id") UUID id,
                                         @RequestParam Map<String, String> pagination) {
        return ApiPage.read(pagination, (limit, offset) -> agents.versions(id, limit, offset));
    }

    @GetMapping("/{id}/versions/{version}")
    public PublishedAgent version(@PathVariable("id") UUID id, @PathVariable("version") UUID version) {
        return agents.version(id, version);
    }

    @PostMapping("/{id}/versions/{version}/activate")
    public ResponseEntity<AgentDefinition> activate(@PathVariable("id") UUID id, @PathVariable("version") UUID version,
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
