package cc.guyimaple.project.api;

import cc.guyimaple.project.babata.conversation.*;
import cc.guyimaple.project.babata.domain.RunEvent;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/conversations")
public class ConversationController {
    private final ConversationService service;

    public ConversationController(ConversationService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Conversation create(@RequestBody CreateConversation input) {
        return service.create(input);
    }

    @GetMapping
    public ResponseEntity<List<Conversation>> list(@RequestParam Map<String, String> pagination) {
        return ApiPage.read(pagination, service::list);
    }

    @GetMapping("/{id}")
    public Conversation get(@PathVariable("id") UUID id) {
        return service.get(id);
    }

    @GetMapping("/{id}/messages")
    public ResponseEntity<List<ConversationMessage>> messages(@PathVariable("id") UUID id,
                                              @RequestParam Map<String, String> pagination) {
        return ApiPage.read(pagination, (limit, offset) -> service.messages(id, limit, offset));
    }

    @GetMapping("/{id}/usage")
    public ConversationUsage usage(@PathVariable("id") UUID id) {
        return service.usage(id);
    }

    @PostMapping("/{id}/messages")
    public ResponseEntity<RunEvent> send(@PathVariable("id") UUID id, @RequestHeader("Idempotency-Key") String key,
                                          @RequestBody SendMessage input) {
        var event = service.send(id, key, input).blockLast();
        if ("run.failed".equals(event.type())) throw new UpstreamFailure(event.runId());
        return ResponseEntity.ok(event);
    }

    @PostMapping(value = "/{id}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<RunEvent>> stream(@PathVariable("id") UUID id,
                                                  @RequestHeader("Idempotency-Key") String key,
                                                  @RequestBody SendMessage input) {
        return RunStream.encode(service.send(id, key, input));
    }
}
