package cc.guyimaple.project.agent.registry;

import cc.guyimaple.project.babata.domain.*;
import org.springframework.ai.agent.RunIdentification;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.time.Instant;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public final class DefaultAgentRuntime implements AgentRuntime, AutoCloseable {
    private final AgentRegistry registry;
    private final Supplier<UUID> owner;
    private final ConcurrentHashMap<RunIdentificationRef, SpringRunHandle> active = new ConcurrentHashMap<>();
    private final ScheduledThreadPoolExecutor deadlines = new ScheduledThreadPoolExecutor(1, Thread.ofVirtual().factory());

    public DefaultAgentRuntime(AgentRegistry registry, Supplier<UUID> owner) {
        this.registry = registry;
        this.owner = owner;
        deadlines.setRemoveOnCancelPolicy(true);
    }

    @Override
    public AgentHandle resolve(AgentVersionRef version) {
        return registry.resolve(version);
    }

    @Override
    public RunHandle start(AgentHandle agent, AgentInput input, RunContext context) {
        return launch(agent, input, context, true);
    }

    private SpringRunHandle launch(AgentHandle agent, AgentInput input, RunContext context, boolean streaming) {
        context.requireOwner(agent.version());
        if (!owner.get().equals(context.ownerId())) throw new SecurityException("Account mismatch");
        if (!(agent instanceof ChatAgentHandle chat)) throw new IllegalArgumentException("Unsupported handle");
        var id = new RunIdentificationRef(context.ownerId(), context.runId());
        var identification = new RunIdentification(context.ownerId() + "/" + input.conversationId(), context.runId().toString());
        var handle = active.compute(id, (key, previous) -> {
            if (previous != null) throw new AgentConflict();
            if (!context.deadline().isAfter(Instant.now())) throw new AgentTestFailure();
            var run = new SpringRunHandle(id, agent.version().versionId(),
                    chat.start(input, identification, streaming), () -> active.remove(id));
            run.started();
            return run;
        });
        var timeout = deadlines.schedule(() -> handle.stop("run.failed"),
                Duration.between(Instant.now(), context.deadline()).toMillis(), TimeUnit.MILLISECONDS);
        Thread.startVirtualThread(() -> {
            try {
                handle.consume();
            } finally {
                timeout.cancel(false);
            }
        });
        return handle;
    }

    public Flux<RunEvent> stream(UUID agentId, AgentTestInput input) {
        return testRun(agentId, input, true).flux();
    }

    public AgentTestResult debug(UUID agentId, AgentTestInput input) {
        var run = testRun(agentId, input, false);
        var last = run.flux().blockLast();
        if (last == null || !"run.completed".equals(last.type())) throw new AgentTestFailure();
        return new AgentTestResult(run.versionId(), last.payload(), run.identification().runId(), last.usage());
    }

    private SpringRunHandle testRun(UUID agentId, AgentTestInput input, boolean streaming) {
        if (input.text() == null || input.text().isBlank() || input.text().length() > 16000) {
            throw new IllegalArgumentException("Invalid input");
        }
        var versionId = input.versionId() == null ? registry.get(agentId).currentVersionId() : input.versionId();
        if (versionId == null) throw new AgentConflict();
        UUID account = owner.get();
        UUID runId = UUID.randomUUID();
        var context = new RunContext(account, UUID.randomUUID(), runId, UUID.randomUUID(), "debug",
                UUID.randomUUID().toString(), Instant.now().plusSeconds(120), runId.toString());
        try {
            var handle = resolve(new AgentVersionRef(account, agentId, versionId));
            return launch(handle, new AgentInput(UUID.randomUUID(), input.text()), context, streaming);
        } catch (NoSuchElementException missing) {
            throw missing;
        } catch (RuntimeException failure) {
            throw new AgentTestFailure();
        }
    }

    public void cancel(UUID runId) {
        var run = active.get(new RunIdentificationRef(owner.get(), runId));
        if (run == null) throw new NoSuchElementException();
        run.stop("run.cancelled");
    }

    @Override
    public void cancel(RunHandle handle) {
        var id = handle.identification();
        if (!id.ownerId().equals(owner.get())) throw new SecurityException("Account mismatch");
        if (active.get(id) == handle) ((SpringRunHandle) handle).stop("run.cancelled");
    }

    @Override
    public RunHandle resume(AgentHandle agent, RunIdentificationRef id, ResumeInput input, RunContext context) {
        context.requireOwner(agent.version());
        context.requireRun(id);
        throw new UnsupportedOperationException("Interactive runs do not retain checkpoints");
    }

    @Override
    public void close() {
        active.values().forEach(run -> run.stop("run.cancelled"));
        deadlines.shutdownNow();
    }
}
