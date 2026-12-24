package cc.guyimaple.project.babata.agent.service.impl;

import cc.guyimaple.project.babata.agent.domain.AgentHandle;
import cc.guyimaple.project.babata.common.domain.AgentInput;
import cc.guyimaple.project.babata.common.domain.AgentVersionRef;
import cc.guyimaple.project.babata.common.domain.ResumeInput;
import cc.guyimaple.project.babata.common.domain.RunContext;
import cc.guyimaple.project.babata.common.domain.RunEvent;
import cc.guyimaple.project.babata.common.domain.RunHandle;
import cc.guyimaple.project.babata.common.domain.RunIdentificationRef;
import cc.guyimaple.project.babata.agent.web.request.AgentTestInput;
import cc.guyimaple.project.babata.agent.web.response.AgentTestResult;
import cc.guyimaple.project.babata.agent.exception.AgentConflict;
import cc.guyimaple.project.babata.agent.exception.AgentTestFailure;
import cc.guyimaple.project.babata.agent.runtime.ChatAgentHandle;
import cc.guyimaple.project.babata.agent.service.AgentRegistry;
import cc.guyimaple.project.babata.agent.service.RunService;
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

/** 管理账户隔离的活跃运行、超时终止和调试生命周期。 */
public final class DefaultAgentRuntime implements RunService, AutoCloseable {
    private final AgentRegistry registry;
    private final Supplier<Long> owner;
    private final ConcurrentHashMap<RunIdentificationRef, SpringRunHandle> active = new ConcurrentHashMap<>();
    private final ScheduledThreadPoolExecutor deadlines = new ScheduledThreadPoolExecutor(1, Thread.ofVirtual().factory());

    public DefaultAgentRuntime(AgentRegistry registry, Supplier<Long> owner) {
        this.registry = registry;
        this.owner = owner;
        deadlines.setRemoveOnCancelPolicy(true);
    }

    /** 交由注册服务解析指定版本的可执行句柄。 */
    @Override
    public AgentHandle resolve(AgentVersionRef version) {
        return registry.resolve(version);
    }

    /** 校验上下文后注册流式运行并安排超时任务。 */
    @Override
    public RunHandle start(AgentHandle agent, AgentInput input, RunContext context) {
        return launch(agent, input, context, true);
    }

    private SpringRunHandle launch(AgentHandle agent, AgentInput input, RunContext context, boolean streaming) {
        return launch(agent, input, context, streaming, null);
    }

    private SpringRunHandle launch(AgentHandle agent, AgentInput input, RunContext context, boolean streaming, ResumeInput resume) {
        context.requireOwner(agent.version());
        if (!owner.get().equals(context.ownerId())) throw new SecurityException("Account mismatch");
        if (!(agent instanceof ChatAgentHandle chat)) throw new IllegalArgumentException("Unsupported handle");
        var id = new RunIdentificationRef(context.ownerId(), context.runId());
        var identification = new RunIdentification(context.ownerId() + "/" + input.conversationId(), context.runId().toString());
        // 以账户和运行标识原子注册，重复提交不会再次启动模型。
        var handle = active.compute(id, (key, previous) -> {
            if (previous != null) throw new AgentConflict();
            if (!context.deadline().isAfter(Instant.now())) throw new AgentTestFailure();
            var run = new SpringRunHandle(id, agent.version().versionId(),
                    resume == null ? chat.start(input, identification, streaming) : chat.resume(identification, resume.payload()), () -> active.remove(id));
            run.started();
            return run;
        });
        // 正常结束后取消定时任务，避免超时回调重复终止。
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

    /** 启动流式调试并返回可取消的事件序列。 */
    @Override
    public Flux<RunEvent> stream(Long agentId, AgentTestInput input) {
        return testRun(agentId, input, true).flux();
    }

    /** 等待非流式运行完成，失败时隐藏模型异常。 */
    @Override
    public AgentTestResult debug(Long agentId, AgentTestInput input) {
        var run = testRun(agentId, input, false);
        var last = run.flux().blockLast();
        if (last == null || !"run.completed".equals(last.type())) throw new AgentTestFailure();
        return new AgentTestResult(run.versionId(), last.payload(), run.identification().runId(), last.usage());
    }

    private SpringRunHandle testRun(Long agentId, AgentTestInput input, boolean streaming) {
        if (input.text() == null || input.text().isBlank() || input.text().length() > 16000) {
            throw new IllegalArgumentException("Invalid input");
        }
        var versionId = input.versionId() == null ? registry.get(agentId).currentVersionId() : input.versionId();
        if (versionId == null) throw new AgentConflict();
        Long account = owner.get();
        UUID runId = UUID.randomUUID();
        var context = new RunContext(account, UUID.randomUUID(), runId, UUID.randomUUID(), "debug",
                UUID.randomUUID().toString(), Instant.now().plusSeconds(120), runId.toString());
        try {
            var handle = resolve(new AgentVersionRef(account, agentId, versionId));
            return launch(handle, new AgentInput(runId.toString(), input.text()), context, streaming);
        } catch (NoSuchElementException missing) {
            throw missing;
        } catch (RuntimeException failure) {
            throw new AgentTestFailure();
        }
    }

    /** 在当前账户的活跃运行中查找并停止目标任务。 */
    @Override
    public void cancel(UUID runId) {
        var run = active.get(new RunIdentificationRef(owner.get(), runId));
        if (run == null) throw new NoSuchElementException();
        run.stop("run.cancelled");
    }

    /** 核对账户与句柄身份后取消仍在运行的任务。 */
    @Override
    public void cancel(RunHandle handle) {
        var id = handle.identification();
        if (!id.ownerId().equals(owner.get())) throw new SecurityException("Account mismatch");
        if (active.get(id) == handle) ((SpringRunHandle) handle).stop("run.cancelled");
    }

    /** 验证所属账户和运行标识后在原会话内继续运行。 */
    @Override
    public RunHandle resume(AgentHandle agent, RunIdentificationRef id, ResumeInput input, RunContext context) {
        context.requireOwner(agent.version());
        context.requireRun(id);
        return launch(agent, new AgentInput(context.policySnapshotId(), ""), context, true, input);
    }

    /** 取消所有剩余运行并关闭超时调度器。 */
    @Override
    public void close() {
        active.values().forEach(run -> run.stop("run.cancelled"));
        deadlines.shutdownNow();
    }
}
