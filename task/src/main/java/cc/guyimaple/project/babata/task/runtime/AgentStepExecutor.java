package cc.guyimaple.project.babata.task.runtime;

import cc.guyimaple.project.babata.task.service.ExecutionJournal;
import cc.guyimaple.project.babata.model.domain.repository.ModelConnectorRepository;
import cc.guyimaple.project.babata.model.domain.repository.ModelRevisionRepository;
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
    private final cc.guyimaple.project.babata.device.domain.repository.DeviceConnectorRepository devices;
    private final cc.guyimaple.project.babata.capability.service.CapabilitySearch catalog;
    private final cc.guyimaple.project.babata.task.domain.repository.GatewayCallRepository gatewayCalls;
    private final cc.guyimaple.project.babata.task.service.CapabilityGateway gateway;
    private final ExecutionJournal journal;
    private final StepLeaseService leases;
    private final cc.guyimaple.project.agent.registry.service.AgentConnectorService instances;
    private final TaskStepRepository steps;
    private final TaskRunRepository runs;
    private final ModelConnectorRepository connectors;
    private final ModelRevisionRepository revisions;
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
            // 按运行快照分流，新增提供方不需要在调度器登记名称。
            if (!attempt.executorRef().startsWith("agent:") && !attempt.executorRef().startsWith("agent-connector:"))
                try {
                    return gateway.executeApproved(attempt);
                } catch (cc.guyimaple.project.babata.domain.task.TaskConflict | java.util.NoSuchElementException denied) {
                    return new StepOutcome(ExecutionState.FAILED,null,null,"AUTHORIZATION_CHANGED");
                }
            var prepared = Objects.requireNonNull(transactions.execute(status -> prepare(attempt)));
            if (!identity.active() || Thread.currentThread().isInterrupted()) throw new IllegalStateException();
            var handle = prepared.agent().start(prepared.input(), prepared.context());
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
                        last != null && "UNKNOWN_EFFECT".equals(last.payload()) ? "UNKNOWN_EFFECT"
                                : identity.failure() == null ? "AGENT_FAILED" : identity.failure());
            } finally {
                // 终态句柄的取消为空操作，中断等待则主动结束尚未关闭的流。
                prepared.agent().cancel(handle);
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
        if (run.getGraphReady() != null) snapshot = step.getInput();
        Long connectorId;
        if (ref.startsWith("agent-connector:") && ref.endsWith("@1")) {
            connectorId = Long.valueOf(ref.substring("agent-connector:".length(), ref.indexOf('@')));
            if (!connectorId.toString().equals(snapshot.get("agentConnectorId"))) throw new IllegalStateException();
        } else {
            long agentId = Long.parseLong(ref.substring("agent:".length(), ref.indexOf('@')));
            long versionId = Long.parseLong((String) snapshot.get("agentVersionId"));
            if (!ref.equals("agent:" + agentId + "@" + versionId)) throw new IllegalStateException();
            connectorId = instances.legacy(agentId, versionId).id();
        }
        var model = (Map<?, ?>) snapshot.get("model");
        if (!Boolean.TRUE.equals(model.get("localAcp"))) verifyModel(a.ownerId(), model);
        // 动态计划（含升级前已入队的运行）及文本委派均不继承普通助手的设备和网络工具。
        var restricted = run.getVersionSnapshot().containsKey("dynamic")
                || run.getVersionSnapshot().get("policy") instanceof Map<?, ?> policy && Boolean.TRUE.equals(policy.get("textOnly"));
        var agent = restricted ? instances.textOnly(connectorId, null) : instances.resolve(connectorId);
        // 网关绑定连接代次后再核对确认时的版本，拒绝停用后重新启用的旧委派。
        if (snapshot.get("policy") instanceof Map<?,?> policy && policy.get("acpDevice") instanceof String device) {
            devices.findByOwnerIdAndDeviceId(a.ownerId(), Long.valueOf(device))
                    .filter(d -> d.isEnabled() && d.getVersion().toString().equals(policy.get("acpVersion"))).orElseThrow();
        }
        // 运行队列可能跨越重配、断线和重新发布，绑定实际连接后再验证一次。
        if (snapshot.get("policy") instanceof Map<?,?> policy && policy.get("gatewayCall") instanceof String call) {
            var row = gatewayCalls.findByOwnerIdAndId(a.ownerId(),Long.valueOf(call)).orElseThrow();
            var current = catalog.resolve(ref);
            if (row.getRunId()!=a.runId() || !row.getRef().equals(ref) || !row.getBinding().equals(current.binding())
                    || !"AVAILABLE".equals(current.status())) throw new IllegalStateException();
        }
        UUID execution = UUID.randomUUID();
        var session = "run:" + a.runId() + (run.getGraphReady() == null ? "" : ":step:" + a.stepId());
        var context = new RunContext(a.ownerId(), new UUID(0, run.getTaskId()), execution,
                new UUID(0, a.stepId()), session, execution.toString(), run.getDeadline(), a.idempotencyKey());
        var input = new AgentInput(a.idempotencyKey(), (String) step.getInput().get("text"));
        return new PreparedStep(agent, input, context);
    }

    private void verifyModel(long owner, Map<?, ?> saved) {
        var id = Long.valueOf((String) saved.get(saved.containsKey("modelConnectorId") ? "modelConnectorId" : "profileId"));
        connectors.findByOwnerIdAndId(owner, id).filter(c -> c.isEnabled()).orElseThrow();
        // 升级前的快照没有修订标识，按同号初始修订核对原提供商和模型版本。
        boolean legacy = !saved.containsKey("modelRevisionId");
        var revisionId = legacy ? id : Long.valueOf((String) saved.get("modelRevisionId"));
        var revision = revisions.findByOwnerIdAndId(owner, revisionId).orElseThrow();
        if (!id.equals(revision.getConnectorId()) || revision.getApiKeyCiphertext() == null
                || (legacy && (!Objects.equals(revision.getLegacyProviderId(), Long.valueOf((String) saved.get("providerId")))
                || !Objects.equals(revision.getLegacyProviderVersion(), ((Number) saved.get("providerVersion")).longValue())
                || !Objects.equals(revision.getLegacyProfileVersion(), ((Number) saved.get("profileVersion")).longValue())))
                || !revision.getModelKey().equals(saved.get(legacy ? "modelName" : "modelKey"))
                || !Objects.equals(revision.getTemperature(), saved.get("temperature"))
                || !Objects.equals(revision.getMaxTokens(), saved.get("maxTokens"))
                || revision.getTimeoutSeconds() != ((Number) saved.get("timeoutSeconds")).intValue()) {
            throw new IllegalStateException("Model snapshot changed");
        }
    }
}
