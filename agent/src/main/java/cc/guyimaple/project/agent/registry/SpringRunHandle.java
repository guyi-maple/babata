package cc.guyimaple.project.agent.registry;

import cc.guyimaple.project.babata.domain.RunEvent;
import cc.guyimaple.project.babata.domain.RunHandle;
import cc.guyimaple.project.babata.domain.RunIdentificationRef;
import cc.guyimaple.project.babata.domain.TokenUsage;
import org.springframework.ai.agent.AgentEvent;
import org.springframework.ai.agent.AgentRun;
import org.springframework.ai.agent.RunEvent.*;
import org.springframework.ai.agent.model.ModelEvent;
import org.springframework.ai.agent.tools.ToolEvent;
import org.springframework.ai.chat.model.frame.ChatModelFrame;
import reactor.adapter.JdkFlowAdapter;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.util.UUID;
import java.util.concurrent.Flow;
import java.util.concurrent.ArrayBlockingQueue;

final class SpringRunHandle implements RunHandle {
    private static final System.Logger LOG = System.getLogger(SpringRunHandle.class.getName());
    private final RunIdentificationRef id;
    private final UUID versionId;

    // Leave one queue slot for a terminal event even when the subscriber stops requesting.
    private final ArrayBlockingQueue<RunEvent> pending = new ArrayBlockingQueue<>(1025);
    private final Sinks.Many<RunEvent> events = Sinks.many().unicast().onBackpressureBuffer(pending);
    private final AgentRun<String> run;
    private final Runnable cleanup;
    private long sequence;
    private boolean terminal;

    SpringRunHandle(RunIdentificationRef id, UUID versionId, AgentRun<String> run, Runnable cleanup) {
        this.id = id;
        this.versionId = versionId;
        this.run = run;
        this.cleanup = cleanup;
    }

    UUID versionId() {
        return versionId;
    }

    @Override
    public RunIdentificationRef identification() {
        return id;
    }

    @Override
    public Flow.Publisher<RunEvent> events() {
        return JdkFlowAdapter.publisherToFlowPublisher(flux());
    }

    Flux<RunEvent> flux() {
        return events.asFlux().doOnCancel(() -> stop("run.cancelled"));
    }

    void consume() {
        try (run) {
            var source = run.events();
            while (source.receiveNext()) {
                if (accept(source.next())) return;
            }
            fail("MISSING_RESULT");
        } catch (Exception failure) {
            fail("EXECUTION_FAILED");
        }
    }

    // Only one producer may publish or terminate at a time, including the deadline and cancel paths.
    private synchronized boolean accept(AgentEvent event) {
        if (terminal) return true;
        switch (event) {
            case ModelEvent.ModelFrameEvent frame when frame.frame() instanceof ChatModelFrame.TextDelta delta ->
                    emit(event("message.delta", delta.text()));
            case ToolEvent.ToolCallStartedEvent tool -> emit(event("tool.started", tool.name()));
            case ToolEvent.ToolCallCompletedEvent tool -> emit(event("tool.completed", tool.name()));
            case ToolEvent.ToolCallFailedEvent tool -> emit(event("tool.failed", tool.name()));
            case RunCompletedEvent completed -> {
                var usage = completed.result().usage();
                var tokens = new TokenUsage(usage.getPromptTokens(), usage.getCompletionTokens(), usage.getTotalTokens());
                emit(event("usage.updated", "", tokens));
                finish(event("run.completed", (String) completed.output(), tokens));
            }
            case RunFailedEvent failed -> finish(event("run.failed", "EXECUTION_FAILED"));
            case RunInterruptedEvent interrupted -> finish(event("run.failed", "RESUME_UNAVAILABLE"));
            default -> { }
        }
        return terminal;
    }

    private synchronized void fail(String reason) {
        if (!terminal) finish(event("run.failed", reason));
    }

    synchronized void started() {
        emit(event("run.started", id.runId().toString()));
    }

    private RunEvent event(String type, String payload) {
        return event(type, payload, null);
    }

    private RunEvent event(String type, String payload, TokenUsage usage) {
        return new RunEvent(id.runId(), ++sequence, type, payload, usage);
    }

    private void emit(RunEvent event) {
        if (!terminal && pending.remainingCapacity() <= 1) {
            run.cancel();
            finish(new RunEvent(id.runId(), event.sequence(), "run.failed", "SLOW_CONSUMER", null));
            return;
        }
        events.tryEmitNext(event);
    }

    synchronized void stop(String type) {
        if (!terminal) {
            run.cancel();
            finish(event(type, type.equals("run.failed") ? "DEADLINE_EXCEEDED" : ""));
        }
    }

    private synchronized void finish(RunEvent event) {
        if (terminal) return;
        terminal = true;
        cleanup.run();
        if ("run.failed".equals(event.type())) {
            LOG.log(System.Logger.Level.WARNING, "Run {0} failed: {1}", id.runId(), event.payload());
        }
        emit(event);
        events.tryEmitComplete();
    }
}
