package cc.guyimaple.project.babata.conversation.service.impl;

import cc.guyimaple.project.babata.common.domain.AgentConnector;
import cc.guyimaple.project.babata.common.domain.AgentInput;
import cc.guyimaple.project.babata.common.domain.ChatTurn;
import cc.guyimaple.project.babata.common.domain.RunContext;
import cc.guyimaple.project.babata.common.domain.RunEvent;
import cc.guyimaple.project.babata.common.domain.RunHandle;
import cc.guyimaple.project.babata.common.domain.TokenUsage;
import cc.guyimaple.project.babata.conversation.web.response.Conversation;
import cc.guyimaple.project.babata.conversation.web.response.ConversationMessage;
import cc.guyimaple.project.babata.conversation.web.response.ConversationUsage;
import cc.guyimaple.project.babata.conversation.web.request.CreateConversation;
import cc.guyimaple.project.babata.conversation.web.request.SendMessage;
import cc.guyimaple.project.babata.delegation.web.response.Choice;
import cc.guyimaple.project.babata.conversation.domain.entity.AssistantBindingEntity;
import cc.guyimaple.project.babata.conversation.domain.entity.ConversationEntity;
import cc.guyimaple.project.babata.conversation.domain.entity.ConversationTurnEntity;
import cc.guyimaple.project.babata.conversation.domain.entity.MessageEntity;
import cc.guyimaple.project.babata.conversation.exception.ConversationConflict;
import cc.guyimaple.project.babata.common.pagination.OffsetPage;
import cc.guyimaple.project.babata.conversation.domain.repository.AssistantBindingRepository;
import cc.guyimaple.project.babata.conversation.domain.repository.ConversationRepository;
import cc.guyimaple.project.babata.conversation.domain.repository.ConversationTurnRepository;
import cc.guyimaple.project.babata.conversation.domain.repository.MessageRepository;
import cc.guyimaple.project.babata.security.domain.repository.AccountRepository;
import cc.guyimaple.project.babata.agent.service.AgentConnectorService;
import cc.guyimaple.project.babata.conversation.service.ConversationService;
import cc.guyimaple.project.babata.delegation.service.DelegationService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.adapter.JdkFlowAdapter;
import reactor.core.publisher.Flux;
import reactor.core.publisher.SignalType;
import reactor.core.scheduler.Schedulers;

import cc.guyimaple.project.babata.security.service.OwnerContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.security.core.context.SecurityContextHolder;

/** 管理会话实体和轮次事务，在推理前后分别预留和结算消息。 */
@Service
@RequiredArgsConstructor
public class ConversationServiceImpl implements ConversationService {
    private final ConversationRepository conversations;
    private final ConversationTurnRepository turns;
    private final MessageRepository messages;
    private final AgentConnectorService agents;
    private final TransactionTemplate tx;
    private final OwnerContext owners;
    private final AssistantBindingRepository bindings;
    private final AccountRepository accounts;
    private final DelegationService tasks;

    /** 查询本账户显式固定的默认版本，不按列表顺序推测。 */
    @Override
    public Map<String, String> binding() {
        return bindings.findByOwnerId(owners.currentId())
                .map(b -> Map.of("connectorId", b.getConnectorId().toString())).orElseGet(Map::of);
    }

    /** 通过账户锁串行配置，排除外部 ACP 作为主助手。 */
    @Transactional
    @Override
    public void bind(long connectorId) {
        var owner = owners.currentId();
        accounts.findLockedById(owner).orElseThrow();
        if (agents.select(connectorId).agentVersionId() == null) throw new IllegalArgumentException();
        var row = bindings.findByOwnerId(owner).orElseGet(AssistantBindingEntity::new);
        row.setOwnerId(owner);
        row.setConnectorId(connectorId);
        bindings.save(row);
    }

    /** 校验标题及版本归属后保存固定版本的会话。 */
    @Transactional
    @Override
    public Conversation create(CreateConversation input) {
        boolean babata = input.agentId() == null && input.agentConnectorId() == null;
        if (input.agentId() != null && input.agentConnectorId() != null
                || input.agentId() == null && input.agentVersionId() != null
                || input.title() != null && (input.title().isBlank() || input.title().length() > 160)) {
            throw new IllegalArgumentException("Invalid conversation");
        }
        var owner = owners.currentId();
        // 创建时固定版本，后续激活其他版本不会改变历史会话。
        var agent = babata ? agents.select(bindings.findByOwnerId(owner).orElseThrow(ConversationConflict::new).getConnectorId())
                : input.agentConnectorId() == null ? agents.publishedConnector(input.agentId(), input.agentVersionId())
                : agents.select(input.agentConnectorId());
        var row = new ConversationEntity();
        row.setOwnerId(owner);
        row.setBabata(babata);
        row.setAgentConnectorId(agent.id());
        row.setAgentId(agent.agentId());
        row.setAgentVersionId(agent.agentVersionId());
        row.setTitle(input.title() == null ? agent.name() : input.title());
        return view(conversations.saveAndFlush(row));
    }

    private Conversation view(ConversationEntity row) {
        return new Conversation(row.getId(), row.getAgentConnectorId(), row.getAgentId(), row.getAgentVersionId(), row.getTitle(), row.isBabata(),
                row.getCreateAt(), row.getUpdateAt());
    }

    /** 按所属账户和主键读取并转换会话实体。 */
    @Override
    public Conversation get(Long id) {
        return view(conversations.findByOwnerIdAndId(owners.currentId(), id).orElseThrow());
    }

    /** 按更新时间和主键稳定分页并映射会话摘要。 */
    @Override
    public List<Conversation> list(int limit, int offset) {
        return conversations.findByOwnerIdOrderByUpdateAtDescId(owners.currentId(), new OffsetPage(limit, offset))
                .stream().map(this::view).toList();
    }

    private TokenUsage tokens(ConversationTurnEntity turn) {
        return turn.getTotalTokens() == null ? null : new TokenUsage(turn.getPromptTokens(),
                turn.getCompletionTokens(), turn.getTotalTokens());
    }

    /** 分页查询消息并按运行标识批量组装状态和助手用量。 */
    @Override
    public List<ConversationMessage> messages(Long id, int limit, int offset) {
        var owner = owners.currentId();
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
                    turn.getStatus(), java.util.Objects.toString(m.getProposalId(), null), "ASSISTANT".equals(m.getRole()) ? tokens(turn) : null, m.getCreateAt());
        }).toList();
    }

    /** 只读取成功轮次并逐项累加非空用量。 */
    @Override
    public ConversationUsage usage(Long id) {
        var owner = owners.currentId();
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

    private List<ChatTurn> history(Long owner, Long id) {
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
        return new TurnReservation(row.getRunId(), row.getTurnNo(), null,
                new RunEvent(row.getRunId(), row.getTerminalSequence(), type, payload, tokens(row)));
    }

    private TurnReservation reserve(Long owner, Long id, String key, String text) {
        return tx.execute(status -> {
            // 锁住会话后分配轮次，保证并发发送不会占用同一个序号。
            var conversation = conversations.findLockedByOwnerIdAndId(owner, id).orElseThrow();
            var running = turns.findLockedByOwnerIdAndConversationIdAndStatus(owner, id, "RUNNING");
            // 运行上限为 120 秒，额外保留 30 秒后回收进程退出遗留的轮次。
            if (running.isPresent() && running.get().getCreateAt().isBefore(Instant.now().minusSeconds(150))) {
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
            var source = insertMessage(owner, id, turn.getRunId(), number * 2 - 1, "USER", text);
            return new TurnReservation(turn.getRunId(), number, source.getId(), null);
        });
    }

    private MessageEntity insertMessage(Long owner, Long id, UUID run, long sequence, String role, String body) {
        var message = new MessageEntity();
        message.setOwnerId(owner);
        message.setConversationId(id);
        message.setRunId(run);
        message.setSequence(sequence);
        message.setRole(role);
        message.setBody(body);
        return messages.save(message);
    }

    private boolean finish(Long owner, Long id, TurnReservation turn, RunEvent event) {
        return finish(owner, id, turn, event, null);
    }

    private boolean finish(Long owner, Long id, TurnReservation turn, RunEvent event, Long proposalId) {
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
                insertMessage(owner, id, turn.runId(), turn.number() * 2, "ASSISTANT", event.payload()).setProposalId(proposalId);
            } else {
                row.setErrorCode(event.payload());
            }
            return true;
        }));
    }

    /** 预留轮次后启动推理，在完成、取消或异常时持久化唯一终态。 */
    @Override
    public Flux<RunEvent> send(Long id, String key, SendMessage message) {
        String text = message.text();
        if (text == null || text.isBlank() || text.length() > 16000 || key == null || key.isBlank() || key.length() > 128) {
            throw new IllegalArgumentException("Invalid message or Idempotency-Key");
        }
        Long owner = owners.currentId();
        var conversation = view(conversations.findByOwnerIdAndId(owner, id).orElseThrow());
        var turn = reserve(owner, id, key, text);
        if (turn.replay() != null) return Flux.just(turn.replay());

        // 在已认证的请求线程上解析凭据，推理期间不持有数据库事务。
        AgentConnector agent;
        RunHandle run;
        try {
            var planner = new BabataPlanner(tasks);
            var choices = conversation.babata() ? planner.candidates() : List.<Choice>of();
            agent = conversation.babata() ? agents.textOnly(conversation.agentConnectorId(), planner.instructions(choices, text))
                    : agents.resolve(conversation.agentConnectorId());
            var input = new AgentInput(id.toString(), text, history(owner, id));
            var context = new RunContext(owner, UUID.randomUUID(), turn.runId(), UUID.randomUUID(),
                    "conversation", UUID.randomUUID().toString(), Instant.now().plusSeconds(120), key);
            run = agent.start(input, context);
            if (conversation.babata()) return planned(owner, id, turn, planner, choices, run, text);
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

    private Flux<RunEvent> planned(Long owner, Long id, TurnReservation turn, BabataPlanner planner,
                                   List<Choice> choices, RunHandle run, String source) {
        var identity = SecurityContextHolder.getContext().getAuthentication();
        // 规划中的 JSON 不进入展示流；仅转发开始和最终结果，重新连续编号。
        return JdkFlowAdapter.flowPublisherToFlux(run.events()).publishOn(Schedulers.boundedElastic())
                .filter(e -> Set.of("run.started", "run.completed", "run.failed", "run.cancelled").contains(e.type()))
                .map(e -> {
                    if (e.type().equals("run.started")) return e;
                    var reply = new PlannerReply(e.payload(), null);
                    if (e.type().equals("run.completed")) {
                        // 工作线程没有 Servlet 上下文，只在受限的解析和提案调用期间恢复身份。
                        var previous = SecurityContextHolder.getContext();
                        var local = SecurityContextHolder.createEmptyContext();
                        local.setAuthentication(identity);
                        try {
                            SecurityContextHolder.setContext(local);
                            reply = planner.resolve(id, turn.messageId(), e.payload(), choices, source);
                        } finally {
                            SecurityContextHolder.setContext(previous);
                        }
                    }
                    var terminal = new RunEvent(turn.runId(), 2, e.type(), reply.text(), e.usage());
                    if (!finish(owner, id, turn, terminal, reply.proposalId())) throw new ConversationConflict();
                    return terminal;
                }).doFinally(signal -> {
                    if (signal == SignalType.CANCEL || signal == SignalType.ON_ERROR) {
                        boolean cancel = signal == SignalType.CANCEL;
                        finish(owner, id, turn, new RunEvent(turn.runId(), 2, cancel ? "run.cancelled" : "run.failed",
                                cancel ? "" : "STREAM_FAILED", null));
                    }
                });
    }
}
