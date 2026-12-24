package cc.guyimaple.project.babata.conversation.web.controller;

import cc.guyimaple.project.babata.api.web.response.RunEventResponse;
import cc.guyimaple.project.babata.conversation.web.response.Conversation;
import cc.guyimaple.project.babata.conversation.web.response.ConversationMessage;
import cc.guyimaple.project.babata.conversation.web.response.ConversationUsage;
import cc.guyimaple.project.babata.conversation.web.request.CreateConversation;
import cc.guyimaple.project.babata.conversation.web.request.SendMessage;
import cc.guyimaple.project.babata.api.exception.UpstreamFailure;
import cc.guyimaple.project.babata.conversation.service.ConversationService;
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

/** 提供固定版本会话的创建、消息收发和用量查询入口。 */
@RestController
@RequestMapping("/api/v1/conversations")
@RequiredArgsConstructor
public class ConversationController {
    private final ConversationService service;

    /** 查询当前账户的运行时模型。 */
    @GetMapping("/babata")
    public Map<String, String> babata() { return service.babata(); }

    /** 为主助手和内部助手选择模型。 */
    @PostMapping("/model/{connectorId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void selectModel(@PathVariable("connectorId") long connectorId) { service.selectModel(connectorId); }

    /** 按请求绑定智能体版本并返回新会话。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Conversation create(@RequestBody CreateConversation input) {
        return service.create(input);
    }

    /** 按分页参数返回最近更新的会话。 */
    @GetMapping
    public ResponseEntity<List<Conversation>> list(@RequestParam Map<String, String> pagination) {
        return ApiPage.read(pagination, service::list);
    }

    /** 通过会话服务查询当前账户可访问的详情。 */
    @GetMapping("/{id}")
    public Conversation get(@PathVariable("id") Long id) {
        return service.get(id);
    }

    /** 按游标返回指定会话的有序消息。 */
    @GetMapping("/{id}/messages")
    public ResponseEntity<List<ConversationMessage>> messages(@PathVariable("id") Long id,
                                              @RequestParam Map<String, String> pagination) {
        return ApiPage.read(pagination, (limit, offset) -> service.messages(id, limit, offset));
    }

    /** 读取已完成轮次的累计模型用量。 */
    @GetMapping("/{id}/usage")
    public ConversationUsage usage(@PathVariable("id") Long id) {
        return service.usage(id);
    }

    /** 等待消息终态并将上游失败转换为接口异常。 */
    @PostMapping("/{id}/messages")
    public ResponseEntity<RunEventResponse> send(@PathVariable("id") Long id, @RequestHeader("Idempotency-Key") String key,
                                          @RequestBody SendMessage input) {
        var event = service.send(id, key, input).blockLast();
        if ("run.failed".equals(event.type())) throw new UpstreamFailure(event.runId());
        return ResponseEntity.ok(RunEventResponse.from(event));
    }

    /** 将带幂等键的消息运行编码为服务器推送事件。 */
    @PostMapping(value = "/{id}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<RunEventResponse>> stream(@PathVariable("id") Long id,
                                                  @RequestHeader("Idempotency-Key") String key,
                                                  @RequestBody SendMessage input) {
        return RunStream.encode(service.send(id, key, input));
    }

    /** 客户端只能选择同意或拒绝，目标、参数和版本从原轮次取得。 */
    @PostMapping("/{id}/runs/{run}/decision")
    public RunEventResponse decide(@PathVariable("id") Long id, @PathVariable("run") java.util.UUID run,
                                   @RequestBody tools.jackson.databind.JsonNode body) {
        if (!body.propertyNames().equals(java.util.Set.of("callId", "approved"))
                || !body.path("callId").isString() || !body.path("approved").isBoolean())
            throw new IllegalArgumentException();
        return RunEventResponse.from(service.decide(id, run, body.get("callId").asString(), body.get("approved").asBoolean()));
    }
}
