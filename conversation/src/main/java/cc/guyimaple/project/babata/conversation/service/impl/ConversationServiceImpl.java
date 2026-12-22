package cc.guyimaple.project.babata.conversation.service.impl;

import cc.guyimaple.project.babata.common.OffsetPage;
import cc.guyimaple.project.babata.common.domain.entity.ConversationEntity;
import cc.guyimaple.project.babata.common.domain.entity.ConversationTurnEntity;
import cc.guyimaple.project.babata.common.domain.entity.MessageEntity;
import cc.guyimaple.project.babata.common.domain.repository.AgentDefinitionRepository;
import cc.guyimaple.project.babata.common.domain.repository.AgentVersionRepository;
import cc.guyimaple.project.babata.common.domain.repository.ConversationRepository;
import cc.guyimaple.project.babata.common.domain.repository.ConversationTurnRepository;
import cc.guyimaple.project.babata.common.domain.repository.MessageRepository;
import cc.guyimaple.project.babata.conversation.Conversation;
import cc.guyimaple.project.babata.conversation.ConversationConflict;
import cc.guyimaple.project.babata.conversation.ConversationMessage;
import cc.guyimaple.project.babata.conversation.ConversationUsage;
import cc.guyimaple.project.babata.conversation.CreateConversation;
import cc.guyimaple.project.babata.conversation.SendMessage;
import cc.guyimaple.project.babata.conversation.service.ConversationService;
import cc.guyimaple.project.babata.domain.AgentInput;
import cc.guyimaple.project.babata.domain.AgentRuntime;
import cc.guyimaple.project.babata.domain.AgentVersionRef;
import cc.guyimaple.project.babata.domain.ChatTurn;
import cc.guyimaple.project.babata.domain.RunContext;
import cc.guyimaple.project.babata.domain.RunEvent;
import cc.guyimaple.project.babata.domain.RunHandle;
import cc.guyimaple.project.babata.domain.TokenUsage;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.adapter.JdkFlowAdapter;
import reactor.core.publisher.Flux;
import reactor.core.publisher.SignalType;
import reactor.core.scheduler.Schedulers;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** 管理会话实体和轮次事务，在推理前后分别预留和结算消息。 */
public class ConversationServiceImpl implements ConversationService {
    private final ConversationRepository conversations;
    private final ConversationTurnRepository turns;
    private final MessageRepository messages;
    private final AgentDefinitionRepository definitions;
    private final AgentVersionRepository versions;
    private final TransactionTemplate tx;
    private final AgentRuntime runtime;
    private final Supplier<UUID> currentOwner;

    public ConversationServiceImpl(ConversationRepository conversations,
            ConversationTurnRepository turns,
            MessageRepository messages,
            AgentDefinitionRepository definitions,
            AgentVersionRepository versions,
            TransactionTemplate tx,
            AgentRuntime runtime,
            Supplier<UUID> currentOwner) {
        this.conversations = conversations;
        this.turns = turns;
        this.messages = messages;
        this.definitions = definitions;
        this.versions = versions;
        this.tx = tx;
        this.runtime = runtime;
        this.currentOwner = currentOwner;
    }

    /** 校验标题及版本归属后保存固定版本的会话。 */
    @Transactional
    @Override
    public Conversation create(CreateConversation input) {
        if (input.agentId() == null || (input.title() != null && (input.title().isBlank() || input.title().length() > 160))) {
            throw new IllegalArgumentException("Invalid conversation");
        }
        var owner = currentOwner.get();
        var agent = definitions.findByOwnerIdAndId(owner, input.agentId()).orElseThrow();
        // 会话固定到创建时的版本，后续激活其他版本不会改变历史会话。
        var version = input.agentVersionId() == null ? agent.getCurrentVersionId() : input.agentVersionId();
        versions.findByOwnerIdAndAgentIdAndId(owner, agent.getId(), version).orElseThrow();
        var row = new ConversationEntity();
        row.setOwnerId(owner);
        row.setAgentId(agent.getId());
        row.setAgentVersionId(version);
        row.setTitle(input.title() == null ? agent.getName() : input.title());
        return view(conversations.saveAndFlush(row));
    }

    private Conversation view(ConversationEntity row) {
        return new Conversation(row.getId(), row.getAgentId(), row.getAgentVersionId(), row.getTitle(),
                row.getCreatedAt(), row.getUpdatedAt());
    }

    /** 按所属账户和主键读取并转换会话实体。 */
    @Override
    public Conversation get(UUID id) {
        return view(conversations.findByOwnerIdAndId(currentOwner.get(), id).orElseThrow());
    }

    /** 按更新时间和主键稳定分页并映射会话摘要。 */
    @Override
    public List<Conversation> list(int limit, int offset) {
        return conversations.findByOwnerIdOrderByUpdatedAtDescId(currentOwner.get(), new OffsetPage(limit, offset))
                .stream().map(this::view).toList();
    }

    private TokenUsage tokens(ConversationTurnEntity turn) {
        return turn.getTotalTokens() == null ? null : new TokenUsage(turn.getPromptTokens(),
                turn.getCompletionTokens(), turn.getTotalTokens());
    }

    /** 分页查询消息并按运行标识批量组装状态和助手用量。 */
    @Override
    public List<ConversationMessage> messages(UUID id, int limit, int offset) {
        var owner = currentOwner.get();
        conversations.findByOwnerIdAndId(owner, id).orElseThrow();
        var page = messages.findByOwnerIdAndConversationIdOrderBySequence(owner, id, new OffsetPage(limit, offset));
        if (page.isEmpty()) return List.of();
        // 用户消息和助手回复共用轮次，按去重后的运行标识一次加载状态。
        var runs = page.stream().map(MessageEntity::getRunId).collect(Collectors.toSet());
        var index = turns.findByOwnerIdAndConversationIdAndRunIdIn(owner, id, runs).stream()
                .collect(Collectors.toMap(ConversationTurnEntity::getRunId, Function.identity()));
        return page.stream().map(m -> {
            var turn = index.get(m.getRunId());
            return new ConversationMessage(m.getId(), m.getRunId(), m.getSequence(), m.getRole(), m.getBody(),
                    turn.getStatus(), "ASSISTANT".equals(m.getRole()) ? tokens(turn) : null, m.getCreatedAt());
        }).toList();
    }

    /** 只读取成功轮次并逐项累加非空用量。 */
    @Override
    public ConversationUsage usage(UUID id) {
        var owner = currentOwner.get();
        conversations.findByOwnerIdAndId(owner, id).orElseThrow();
        var completed = turns.findByOwnerIdAndConversationIdAndStatus(owner, id, "COMPLETED",
                Pageable.unpaged());
        // 未返回用量的成功轮次仍计入轮次数。
        long prompt = 0, completion = 0, total = 0;
        for (var row : completed) {
            if (row.getPromptTokens() != null) prompt += row.getPromptTokens();
            if (row.getCompletionTokens() != null) completion += row.getCompletionTokens();
            if (row.getTotalTokens() != null) total += row.getTotalTokens();
        }
        return new ConversationUsage(completed.size(), prompt, completion, total);
    }

    private List<ChatTurn> history(UUID owner, UUID id) {
        var recent = turns.findByOwnerIdAndConversationIdAndStatus(owner, id, "COMPLETED",
                PageRequest.of(0, 10, Sort.Direction.DESC, "turnNo"));
        if (recent.isEmpty()) return List.of();
        var runs = recent.stream().map(ConversationTurnEntity::getRunId).collect(Collectors.toSet());
        var grouped = messages.findByOwnerIdAndConversationIdAndRunIdIn(owner, id, runs).stream()
                .collect(Collectors.groupingBy(MessageEntity::getRunId,
                        Collectors.toMap(MessageEntity::getRole, MessageEntity::getBody)));
        // 从最近的完整问答开始截取，头插恢复模型需要的时间顺序。
        var selected = new ArrayList<ChatTurn>();
        int remaining = 32000;
        for (var row : recent) {
            var pair = grouped.get(row.getRunId());
            var turn = new ChatTurn(pair.get("USER"), pair.get("ASSISTANT"));
            remaining -= turn.user().length() + turn.assistant().length();
            if (remaining < 0) break;
            selected.addFirst(turn);
        }
        return selected;
    }

    private TurnReservation replay(ConversationTurnEntity row, String text) {
        var pair = messages.findByOwnerIdAndConversationIdAndRunIdIn(row.getOwnerId(), row.getConversationId(),
                Set.of(row.getRunId())).stream().collect(Collectors.toMap(MessageEntity::getRole, MessageEntity::getBody));
        if (!text.equals(pair.get("USER"))) throw new ConversationConflict();
        String type = switch (row.getStatus()) {
            case "COMPLETED" -> "run.completed";
            case "FAILED" -> "run.failed";
            case "CANCELLED" -> "run.cancelled";
            default -> throw new ConversationConflict();
        };
        String payload = "run.completed".equals(type) ? pair.get("ASSISTANT") : row.getErrorCode();
        return new TurnReservation(row.getRunId(), row.getTurnNo(),
                new RunEvent(row.getRunId(), row.getTerminalSequence(), type, payload, tokens(row)));
    }

    private TurnReservation reserve(UUID owner, UUID id, String key, String text) {
        return tx.execute(status -> {
            // 锁住会话后分配轮次，保证并发发送不会占用同一个序号。
            var conversation = conversations.findLockedByOwnerIdAndId(owner, id).orElseThrow();
            var running = turns.findLockedByOwnerIdAndConversationIdAndStatus(owner, id, "RUNNING");
            // 运行上限为 120 秒，额外保留 30 秒后回收进程退出遗留的轮次。
            if (running.isPresent() && running.get().getCreatedAt().isBefore(Instant.now().minusSeconds(150))) {
                running.get().setStatus("FAILED");
                running.get().setErrorCode("INTERRUPTED");
                turns.flush();
            }
            var existing = turns.findByOwnerIdAndConversationIdAndIdempotencyKey(owner, id, key);
            if (existing.isPresent()) return replay(existing.get(), text);
            if (running.isPresent() && "RUNNING".equals(running.get().getStatus())) throw new ConversationConflict();
            long number = conversation.getVersion() + 1;
            conversation.setVersion(number);
            var turn = new ConversationTurnEntity();
            turn.setOwnerId(owner);
            turn.setConversationId(id);
            turn.setRunId(UUID.randomUUID());
            turn.setTurnNo(number);
            turn.setIdempotencyKey(key);
            turn.setStatus("RUNNING");
            turns.saveAndFlush(turn);
            insertMessage(owner, id, turn.getRunId(), number * 2 - 1, "USER", text);
            return new TurnReservation(turn.getRunId(), number, null);
        });
    }

    private void insertMessage(UUID owner, UUID id, UUID run, long sequence, String role, String body) {
        var message = new MessageEntity();
        message.setOwnerId(owner);
        message.setConversationId(id);
        message.setRunId(run);
        message.setSequence(sequence);
        message.setRole(role);
        message.setBody(body);
        messages.save(message);
    }

    private boolean finish(UUID owner, UUID id, TurnReservation turn, RunEvent event) {
        String state = switch (event.type()) {
            case "run.completed" -> "COMPLETED";
            case "run.cancelled" -> "CANCELLED";
            case "run.failed" -> "FAILED";
            default -> throw new IllegalArgumentException("Not a terminal event");
        };
        return Boolean.TRUE.equals(tx.execute(status -> {
            // 取消和结束事件可能同时到达，仅首个终态能写入回复。
            var row = turns.findLockedByOwnerIdAndConversationIdAndRunId(owner, id, turn.runId()).orElseThrow();
            if (!"RUNNING".equals(row.getStatus())) return false;
            row.setStatus(state);
            row.setTerminalSequence(event.sequence());
            if (event.usage() != null) {
                row.setPromptTokens(event.usage().promptTokens());
                row.setCompletionTokens(event.usage().completionTokens());
                row.setTotalTokens(event.usage().totalTokens());
            }
            if ("COMPLETED".equals(state)) {
                insertMessage(owner, id, turn.runId(), turn.number() * 2, "ASSISTANT", event.payload());
            } else {
                row.setErrorCode(event.payload());
            }
            return true;
        }));
    }

    /** 预留轮次后启动推理，在完成、取消或异常时持久化唯一终态。 */
    @Override
    public Flux<RunEvent> send(UUID id, String key, SendMessage message) {
        String text = message.text();
        if (text == null || text.isBlank() || text.length() > 16000 || key == null || key.isBlank() || key.length() > 128) {
            throw new IllegalArgumentException("Invalid message or Idempotency-Key");
        }
        UUID owner = currentOwner.get();
        var conversation = view(conversations.findByOwnerIdAndId(owner, id).orElseThrow());
        var turn = reserve(owner, id, key, text);
        if (turn.replay() != null) return Flux.just(turn.replay());

        // 在已认证的请求线程上解析凭据，推理期间不持有数据库事务。
        RunHandle run;
        try {
            var agent = runtime.resolve(new AgentVersionRef(owner, conversation.agentId(), conversation.agentVersionId()));
            var input = new AgentInput(id, text, history(owner, id));
            var context = new RunContext(owner, UUID.randomUUID(), turn.runId(), UUID.randomUUID(),
                    "conversation", UUID.randomUUID().toString(), Instant.now().plusSeconds(120), key);
            run = runtime.start(agent, input, context);
        } catch (RuntimeException failure) {
            var failed = new RunEvent(turn.runId(), 1, "run.failed", "AGENT_UNAVAILABLE", null);
            finish(owner, id, turn, failed);
            return Flux.just(failed);
        }
        return JdkFlowAdapter.flowPublisherToFlux(run.events())
                .publishOn(Schedulers.boundedElastic())
                .doOnNext(event -> {
                    switch (event.type()) {
                        case "run.completed", "run.failed", "run.cancelled" -> {
                            if (!finish(owner, id, turn, event)) throw new ConversationConflict();
                        }
                        default -> { }
                    }
                })
                .doFinally(signal -> {
                    if (signal == SignalType.CANCEL || signal == SignalType.ON_ERROR) {
                        boolean cancelled = signal == SignalType.CANCEL;
                        finish(owner, id, turn, new RunEvent(turn.runId(), 1,
                                cancelled ? "run.cancelled" : "run.failed", cancelled ? "" : "STREAM_FAILED", null));
                    }
                });
    }
}
