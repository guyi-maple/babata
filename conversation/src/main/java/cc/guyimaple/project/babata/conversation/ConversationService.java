package cc.guyimaple.project.babata.conversation;

import cc.guyimaple.project.babata.domain.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.adapter.JdkFlowAdapter;
import reactor.core.publisher.Flux;
import reactor.core.publisher.SignalType;
import reactor.core.scheduler.Schedulers;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

public final class ConversationService {
    private final ConversationStore store;
    private final AgentRuntime runtime;
    private final Supplier<UUID> currentOwner;

    public ConversationService(JdbcTemplate jdbc, TransactionTemplate tx, AgentRuntime runtime, Supplier<UUID> currentOwner) {
        this.store = new ConversationStore(jdbc, tx);
        this.runtime = runtime;
        this.currentOwner = currentOwner;
    }

    public Conversation create(CreateConversation input) {
        if (input.agentId() == null || (input.title() != null && (input.title().isBlank() || input.title().length() > 160))) {
            throw new IllegalArgumentException("Invalid conversation");
        }
        return store.create(currentOwner.get(), input);
    }

    public Conversation get(UUID id) {
        return store.get(currentOwner.get(), id);
    }

    public List<Conversation> list(int limit, int offset) {
        return store.list(currentOwner.get(), limit, offset);
    }

    public List<ConversationMessage> messages(UUID id, int limit, int offset) {
        return store.messages(currentOwner.get(), id, limit, offset);
    }

    public ConversationUsage usage(UUID id) {
        return store.totals(currentOwner.get(), id);
    }

    public Flux<RunEvent> send(UUID id, String key, SendMessage message) {
        String text = message.text();
        if (text == null || text.isBlank() || text.length() > 16000 || key == null || key.isBlank() || key.length() > 128) {
            throw new IllegalArgumentException("Invalid message or Idempotency-Key");
        }
        UUID owner = currentOwner.get();
        var conversation = store.get(owner, id);
        var turn = store.reserve(owner, id, key, text);
        if (turn.replay() != null) return Flux.just(turn.replay());

        // Resolve credentials on the authenticated request thread. No SQL transaction spans inference.
        RunHandle run;
        try {
            var agent = runtime.resolve(new AgentVersionRef(owner, conversation.agentId(), conversation.agentVersionId()));
            var input = new AgentInput(id, text, store.history(owner, id));
            var context = new RunContext(owner, UUID.randomUUID(), turn.runId(), UUID.randomUUID(),
                    "conversation", UUID.randomUUID().toString(), Instant.now().plusSeconds(120), key);
            run = runtime.start(agent, input, context);
        } catch (RuntimeException failure) {
            var failed = new RunEvent(turn.runId(), 1, "run.failed", "AGENT_UNAVAILABLE", null);
            store.finish(owner, id, turn, failed);
            return Flux.just(failed);
        }
        return JdkFlowAdapter.flowPublisherToFlux(run.events())
                .publishOn(Schedulers.boundedElastic())
                .doOnNext(event -> {
                    switch (event.type()) {
                        case "run.completed", "run.failed", "run.cancelled" -> {
                            if (!store.finish(owner, id, turn, event)) throw new ConversationConflict();
                        }
                        default -> { }
                    }
                })
                .doFinally(signal -> {
                    if (signal == SignalType.CANCEL || signal == SignalType.ON_ERROR) {
                        boolean cancelled = signal == SignalType.CANCEL;
                        store.finish(owner, id, turn, new RunEvent(turn.runId(), 1,
                                cancelled ? "run.cancelled" : "run.failed", cancelled ? "" : "STREAM_FAILED", null));
                    }
                });
    }
}
