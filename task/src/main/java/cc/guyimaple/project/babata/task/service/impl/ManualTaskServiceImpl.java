package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import cc.guyimaple.project.babata.common.domain.entity.AgentVersionEntity;
import cc.guyimaple.project.babata.common.domain.repository.AgentDefinitionRepository;
import cc.guyimaple.project.babata.common.domain.repository.AgentVersionRepository;
import cc.guyimaple.project.babata.common.domain.repository.ModelProfileRepository;
import cc.guyimaple.project.babata.common.domain.repository.ModelProviderRepository;
import cc.guyimaple.project.babata.domain.task.ExecutionState;
import cc.guyimaple.project.babata.domain.task.RunStatus;
import cc.guyimaple.project.babata.domain.task.StepStatus;
import cc.guyimaple.project.babata.domain.task.TaskConflict;
import cc.guyimaple.project.babata.domain.task.TaskState;
import cc.guyimaple.project.babata.domain.task.service.ManualTaskService;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.domain.entity.*;
import cc.guyimaple.project.babata.task.domain.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 将手动任务的一次触发原子地转换为固定版本的单步计划。 */
@RequiredArgsConstructor
@Transactional
public class ManualTaskServiceImpl implements ManualTaskService {
    private static final Set<ExecutionState> TERMINAL = Set.of(
            ExecutionState.SUCCEEDED, ExecutionState.FAILED, ExecutionState.CANCELLED);
    private static final String MANUAL = "MANUAL";
    private static final String AGENT = "agent:";

    private final OwnerContext owners;
    private final TaskRepository tasks;
    private final TaskTriggerRepository triggers;
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;
    private final CheckpointRepository checkpoints;
    private final AgentDefinitionRepository agents;
    private final AgentVersionRepository versions;
    private final ModelProfileRepository profiles;
    private final ModelProviderRepository providers;
    private final CapabilityDispatcher capabilities;

    /** 校验目标和已发布版本后，同时创建任务与唯一的手动触发器。 */
    @Override
    public long create(long agentId, String objective, long tokenBudget) {
        if (tokenBudget < 1 || tokenBudget > 131072) throw new IllegalArgumentException();
        if (agentId <= 0 || objective == null || objective.isBlank() || objective.length() > 2000) {
            throw new IllegalArgumentException();
        }
        var owner = owners.currentId();
        published(owner, agentId);
        var task = new TaskEntity();
        task.setOwnerId(owner);
        task.setObjective(objective);
        task.setExecutorRef(AGENT + agentId);
        task.setState(TaskState.DRAFT.transitionTo(TaskState.ACTIVE));
        task.setPolicySnapshot(Map.of("timeoutSeconds", 3600, "allowOverlap", false, "tokenBudget", tokenBudget));
        task.setTriggerVersion(1);
        tasks.save(task);

        var trigger = new TaskTriggerEntity();
        trigger.setOwnerId(owner);
        trigger.setTaskId(task.getId());
        trigger.setType(MANUAL);
        trigger.setEnabled(true);
        triggers.save(trigger);
        return task.getId();
    }

    /** 按账户和任务加行锁，在同一事务中完成幂等检查、版本固定和入队。 */
    @Override
    public long start(long taskId, String key, String text) {
        if (taskId <= 0 || key == null || key.isBlank() || key.length() > 128
                || text == null || text.isBlank() || text.length() > 32000) throw new IllegalArgumentException();
        var owner = owners.currentId();
        var task = tasks.findLockedByOwnerIdAndId(owner, taskId).orElseThrow();
        var triggerKey = MANUAL + ":" + key;
        var hash = fingerprint(text);
        // 先重放历史结果，避免新发布、暂停或权限变化导致同键重试另建运行。
        var existing = runs.findByOwnerIdAndTaskIdAndTriggerKey(owner, taskId, triggerKey);
        if (existing.isPresent()) {
            var previous = existing.get();
            if (!hash.equals(previous.getRequestHash())) throw new TaskConflict();
            return previous.getId();
        }
        if (task.getState() != TaskState.ACTIVE || !task.getExecutorRef().startsWith(AGENT)
                || triggers.findByOwnerIdAndTaskIdAndType(owner, taskId, MANUAL)
                        .filter(TaskTriggerEntity::isEnabled).isEmpty()
                || runs.findFirstByOwnerIdAndTaskIdAndStateNotIn(owner, taskId, TERMINAL).isPresent()) {
            throw new TaskConflict();
        }

        var agent = published(owner, Long.parseLong(task.getExecutorRef().substring(AGENT.length())));
        var executor = task.getExecutorRef() + "@" + agent.getId();
        var snapshot = snapshot(task, agent, executor);
        var now = Instant.now();
        var run = new TaskRunEntity();
        run.setOwnerId(owner);
        run.setTaskId(taskId);
        run.setTriggerKey(triggerKey);
        run.setRequestHash(hash);
        run.setState(ExecutionState.QUEUED);
        run.setVersionSnapshot(snapshot);
        run.setPlanVersion(1);
        run.setTokenBudget(((Number) task.getPolicySnapshot().getOrDefault("tokenBudget", 131072)).longValue());
        run.setDeadline(now.plusSeconds(((Number) task.getPolicySnapshot().get("timeoutSeconds")).longValue()));
        runs.save(run);
        enqueue(run, executor, text, now);
        return run.getId();
    }

    private AgentVersionEntity published(long owner, long agentId) {
        var definition = agents.findByOwnerIdAndId(owner, agentId).orElseThrow();
        if (definition.getCurrentVersionId() == null) throw new TaskConflict();
        return versions.findByOwnerIdAndAgentIdAndId(owner, agentId, definition.getCurrentVersionId()).orElseThrow();
    }

    private Map<String, Object> snapshot(TaskEntity task, AgentVersionEntity agent, String executor) {
        var owner = task.getOwnerId();
        var model = profiles.findByOwnerIdAndId(owner, agent.getModelProfileId()).orElseThrow();
        var provider = providers.findByOwnerIdAndId(owner, model.getProviderId()).orElseThrow();
        if (!model.isEnabled() || !provider.isEnabled()) throw new TaskConflict();
        // 已发布引用包含能力版本；批量校验当前授权，不将授权本身复制成永久权限。
        var refs = agent.getCapabilityRefs();
        if (!refs.isEmpty()) {
            var allowed = capabilities.catalog().stream()
                    .map(c -> c.descriptor().code() + "@" + c.descriptor().version()).collect(Collectors.toSet());
            if (!allowed.containsAll(refs)) throw new java.util.NoSuchElementException();
        }
        // 只保存提供方标识与版本，执行时须核对版本并重新解析凭据。
        var policy = new HashMap<String, Object>();
        policy.put("profileId", model.getId().toString());
        policy.put("profileVersion", model.getVersion());
        policy.put("providerId", provider.getId().toString());
        policy.put("providerVersion", provider.getVersion());
        policy.put("modelName", model.getModelName());
        policy.put("temperature", model.getTemperature());
        policy.put("maxTokens", model.getMaxTokens());
        policy.put("timeoutSeconds", model.getTimeoutSeconds());
        return Map.of("agentVersionId", agent.getId().toString(), "model", policy, "capabilityRefs", refs,
                "objective", task.getObjective(), "policy", task.getPolicySnapshot(), "triggerVersion", task.getTriggerVersion(),
                "plan", List.of(Map.of("logicalStepId", "main", "executorRef", executor)));
    }

    private void enqueue(TaskRunEntity run, String executor, String text, Instant now) {
        var step = new TaskStepEntity();
        step.setOwnerId(run.getOwnerId());
        step.setRunId(run.getId());
        step.setLogicalStepId("main");
        step.setPlanVersion(run.getPlanVersion());
        step.setExecutorRef(executor);
        step.setInput(Map.of("text", text));
        step.setDueAt(now);
        step.setStatus(ExecutionState.QUEUED);
        steps.save(step);

        // 初始检查点只引用已持久化的输入，尚未领取时没有尝试或框架状态。
        checkpoints.save(ExecutionJournalImpl.snapshot(run, step));
    }

    private String fingerprint(String text) {
        // 手动触发唯一的业务参数是原始文本，保留空白，忽略 JSON 封装差异。
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    /** 按账户批量读取步骤，等待重试才返回下一次到期时间。 */
    @Override
    @Transactional(readOnly = true)
    public List<StepStatus> steps(long runId) {
        var owner = owners.currentId();
        runs.findByOwnerIdAndId(owner, runId).orElseThrow();
        return steps.findByOwnerIdAndRunIdOrderById(owner, runId).stream().map(step ->
                new StepStatus(step.getId().toString(), step.getLogicalStepId(), step.getStatus(), step.getAttemptNo(),
                        step.getReason(), step.getStatus() == ExecutionState.RETRY_WAIT ? step.getDueAt() : null,
                        step.getPartialText(), step.getOutput() == null ? null : (String) step.getOutput().get("text")))
                .toList();
    }

    /** 按认证账户查询运行，返回可安全公开的状态与字符串标识。 */
    @Override
    @Transactional(readOnly = true)
    public RunStatus status(long runId) {
        var run = runs.findByOwnerIdAndId(owners.currentId(), runId).orElseThrow();
        // 只返回主步骤的已确认文本，禁止将内部执行参数或工具响应直接作为结果发布。
        String text = null;
        if (run.getState() == ExecutionState.SUCCEEDED) {
            text = steps.findByOwnerIdAndRunIdAndPlanVersionAndLogicalStepId(
                            run.getOwnerId(), runId, run.getPlanVersion(), "main")
                    .map(TaskStepEntity::getOutput).map(output -> (String) output.get("text")).orElse(null);
        }
        return new RunStatus(run.getId().toString(), run.getTaskId().toString(), run.getState(), text,
                run.getTokenBudget(), run.getReservedTokens(), run.getUsedTokens());
    }
}
