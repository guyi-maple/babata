package cc.guyimaple.project.babata.agent.service.impl;

import cc.guyimaple.project.babata.common.domain.RunEvent;
import cc.guyimaple.project.babata.common.domain.RunHandle;
import cc.guyimaple.project.babata.common.domain.RunIdentificationRef;
import cc.guyimaple.project.babata.common.domain.TokenUsage;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.agent.AgentEvent;
import org.springframework.ai.agent.AgentRun;
import org.springframework.ai.agent.RunEvent.*;
import org.springframework.ai.agent.model.ModelEvent;
import org.springframework.ai.agent.tools.ToolEvent;
import org.springframework.ai.chat.model.frame.ChatModelFrame;
import reactor.adapter.JdkFlowAdapter;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Flow;

/** 将 Spring AI 事件转换为有序、单终态的领域事件流。 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class SpringRunHandle implements RunHandle {
    private static final System.Logger LOG = System.getLogger(SpringRunHandle.class.getName());
    private final RunIdentificationRef id;
    private final Long versionId;

    // 为终态保留一个队列位置，避免慢订阅者错过结束信号。
    private final ArrayBlockingQueue<RunEvent> pending = new ArrayBlockingQueue<>(1025);
    private final Sinks.Many<RunEvent> events = Sinks.many().unicast().onBackpressureBuffer(pending);
    private final AgentRun<String> run;
    private final Runnable cleanup;
    private long sequence;
    private boolean terminal;

    Long versionId() {
        return versionId;
    }

    /** 返回账户与运行标识组成的索引键。 */
    @Override
    public RunIdentificationRef identification() {
        return id;
    }

    /** 将可取消事件流适配为 JDK 发布者。 */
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

    // 超时、取消与模型事件互斥发布，保证终态唯一。
    private synchronized boolean accept(AgentEvent event) {
        if (terminal) return true;
        // 子助手的中间文本与生命周期属于隔离会话，父调用只展示工具进度及自身答复。
        if (!event.path().isEmpty()) return false;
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
            case RunFailedEvent failed -> finish(event("run.failed", failureCode(failed.error())));
            case RunInterruptedEvent interrupted -> finish(event("run.interrupted", interrupted.payload().toString()));
            default -> { }
        }
        return terminal;
    }

    private String failureCode(Throwable failure) {
        // 只识别上游明确拒绝工具的错误，不向界面透传上游正文。
        for (var cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof com.openai.errors.OpenAIServiceException error
                    && (error.statusCode() == 400 || error.statusCode() == 422)) {
                var message = String.valueOf(error.getMessage()).toLowerCase(java.util.Locale.ROOT);
                if (message.contains("tool") && (message.contains("unsupported") || message.contains("not support")))
                    return "TOOLS_UNSUPPORTED";
            }
        }
        return "EXECUTION_FAILED";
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
