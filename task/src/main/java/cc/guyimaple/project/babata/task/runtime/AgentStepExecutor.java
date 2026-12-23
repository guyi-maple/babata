package cc.guyimaple.project.babata.task.runtime;

import cc.guyimaple.project.babata.task.service.ExecutionJournal;
import cc.guyimaple.project.babata.model.domain.repository.ModelProfileRepository;
import cc.guyimaple.project.babata.model.domain.repository.ModelProviderRepository;
import cc.guyimaple.project.babata.domain.*;
import cc.guyimaple.project.babata.domain.task.*;
import cc.guyimaple.project.babata.security.TaskAuthentication;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository;
import cc.guyimaple.project.babata.task.service.StepLeaseService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.adapter.JdkFlowAdapter;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 在后台账户上下文中解析固定版本，提交准备事务后才启动 AgentRuntime。 */
@Component
@RequiredArgsConstructor
final class AgentStepExecutor implements StepExecutor {
    private final ExecutionJournal journal;
    private final StepLeaseService leases;
    private final AgentRuntime runtime;
    private final TaskStepRepository steps;
    private final TaskRunRepository runs;
    private final ModelProfileRepository profiles;
    private final ModelProviderRepository providers;
    private final TransactionTemplate transactions;

    /** 将领域事件流收敛成单次结果，租约丢失或中断时停止活跃句柄并恢复线程身份。 */
    @Override
    public StepOutcome execute(StepAttempt attempt) {
        var previous = SecurityContextHolder.getContext();
        var context = SecurityContextHolder.createEmptyContext();
        var identity = new TaskAuthentication(attempt, () -> leases.active(attempt));
        context.setAuthentication(identity);
        try {
            SecurityContextHolder.setContext(context);
            var prepared = Objects.requireNonNull(transactions.execute(status -> prepare(attempt)));
            if (!identity.active() || Thread.currentThread().isInterrupted()) throw new IllegalStateException();
            var handle = runtime.start(prepared.agent(), prepared.input(), prepared.context());
            try {
                // 第一段立即可见，后续按时间和长度合并写入，避免每个 Token 都更新数据库。
                var partial = new StringBuilder();
                var saved = new java.util.concurrent.atomic.AtomicLong();
                var last = JdkFlowAdapter.flowPublisherToFlux(handle.events())
                        .publishOn(reactor.core.scheduler.Schedulers.boundedElastic())
                        .doOnNext(event -> {
                            if (!"message.delta".equals(event.type()) || partial.length() >= 32000) return;
                            partial.append(event.payload(), 0, Math.min(32000 - partial.length(), event.payload().length()));
                            long now = System.nanoTime();
                            if (saved.get() == 0 || now - saved.get() >= 500_000_000L) {
                                journal.progress(attempt, partial.toString());
                                saved.set(now);
                            }
                        }).blockLast();
                if (last != null && "run.completed".equals(last.type())) {
                    return new StepOutcome(ExecutionState.SUCCEEDED, last.payload(), last.usage(), null);
                }
                if (!partial.isEmpty()) journal.progress(attempt, partial.toString());
                return new StepOutcome(ExecutionState.FAILED, null, null,
                        identity.failure() == null ? "AGENT_FAILED" : identity.failure());
            } finally {
                // 终态句柄的取消为空操作，中断等待则主动结束尚未关闭的流。
                runtime.cancel(handle);
            }
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private PreparedStep prepare(StepAttempt a) {
        var step = steps.active(a.ownerId(), a.runId(), a.stepId(), a.workerId(), a.fenceToken()).orElseThrow();
        var run = runs.findByOwnerIdAndId(a.ownerId(), a.runId()).orElseThrow();
        var snapshot = run.getVersionSnapshot();
        var ref = step.getExecutorRef();
        long agentId = Long.parseLong(ref.substring("agent:".length(), ref.indexOf('@')));
        // 图节点携带各自的不可变版本与模型配置，只向模型传递映射后的文本。
        if (run.getGraphReady() != null) snapshot = step.getInput();
        long versionId = Long.parseLong((String) snapshot.get("agentVersionId"));
        if (!ref.equals("agent:" + agentId + "@" + versionId)) throw new IllegalStateException();
        verifyModel(a.ownerId(), (Map<?, ?>) snapshot.get("model"));
        // 同一持久化上下文内解析模型并加载当前账户工具，不按当前发布指针动态换版。
        var agent = runtime.resolve(new AgentVersionRef(a.ownerId(), agentId, versionId));
        UUID execution = UUID.randomUUID();
        var session = "run:" + a.runId() + (run.getGraphReady() == null ? "" : ":step:" + a.stepId());
        var context = new RunContext(a.ownerId(), new UUID(0, run.getTaskId()), execution,
                new UUID(0, a.stepId()), session, execution.toString(), run.getDeadline(), a.idempotencyKey());
        var input = new AgentInput(a.idempotencyKey(), (String) step.getInput().get("text"));
        return new PreparedStep(agent, input, context);
    }

    private void verifyModel(long owner, Map<?, ?> saved) {
        var profile = profiles.findByOwnerIdAndId(owner, Long.valueOf((String) saved.get("profileId"))).orElseThrow();
        var provider = providers.findByOwnerIdAndId(owner, profile.getProviderId()).orElseThrow();
        // 旧配置没有独立历史表，发现漂移时拒绝执行，禁止静默改用其他模型或端点。
        if (!profile.isEnabled() || !provider.isEnabled()
                || !provider.getId().toString().equals(saved.get("providerId"))
                || provider.getVersion() != ((Number) saved.get("providerVersion")).longValue()
                || profile.getVersion() != ((Number) saved.get("profileVersion")).longValue()
                || !profile.getModelName().equals(saved.get("modelName"))
                || !Objects.equals(profile.getTemperature(), saved.get("temperature"))
                || !Objects.equals(profile.getMaxTokens(), saved.get("maxTokens"))
                || profile.getTimeoutSeconds() != ((Number) saved.get("timeoutSeconds")).intValue()) {
            throw new IllegalStateException("Model snapshot changed");
        }
    }
}
