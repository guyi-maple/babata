package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.domain.BuiltinTools;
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
import java.time.ZoneId;
import org.springframework.scheduling.support.CronExpression;
import cc.guyimaple.project.babata.common.OffsetPage;
import cc.guyimaple.project.babata.domain.task.TaskOptions;
import cc.guyimaple.project.babata.task.service.TaskMaintenance;
import cc.guyimaple.project.babata.task.service.WaitService;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 将手动任务的一次触发原子地转换为固定版本的单步计划。 */
@RequiredArgsConstructor
@Transactional
public class ManualTaskServiceImpl implements ManualTaskService, TaskMaintenance {
    private final WaitService waits;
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
    public long create(long agentId, String objective, Long tokenBudget, TaskOptions options) {
        if (tokenBudget != null && (tokenBudget < 1 || tokenBudget > 131072)) throw new IllegalArgumentException();
        if (agentId <= 0 || objective == null || objective.isBlank() || objective.length() > 2000) {
            throw new IllegalArgumentException();
        }
        var owner = owners.currentId();
        var agent = published(owner, agentId);
        var policy = new HashMap<String, Object>();
        policy.put("timeoutSeconds", 3600);
        if (tokenBudget != null) policy.put("tokenBudget", Math.toIntExact(tokenBudget));
        policy.put("allowOverlap", false);
        policy.put("autonomy", "L1");
        var timer = configure(options, policy, agent);
        var task = new TaskEntity();
        task.setOwnerId(owner);
        task.setObjective(objective);
        task.setExecutorRef(AGENT + agentId);
        task.setState(TaskState.DRAFT.transitionTo(TaskState.ACTIVE));
        task.setPolicySnapshot(policy);
        task.setTriggerVersion(1);
        tasks.save(task);

        var trigger = new TaskTriggerEntity();
        trigger.setOwnerId(owner);
        trigger.setTaskId(task.getId());
        trigger.setType(MANUAL);
        trigger.setEnabled(true);
        triggers.save(trigger);
        if (timer != null) {
            timer.setOwnerId(owner);
            timer.setTaskId(task.getId());
            triggers.save(timer);
        }
        return task.getId();
    }

    /** 按账户和任务加行锁，在同一事务中完成幂等检查、版本固定和入队。 */
    @Override
    public long start(long taskId, String key, String text) {
        if (taskId <= 0 || key == null || key.isBlank() || key.length() > 128
                || text == null || text.isBlank() || text.length() > 32000) throw new IllegalArgumentException();
        var owner = owners.currentId();
        var task = tasks.findLockedByOwnerIdAndId(owner, taskId).orElseThrow();
        return launch(task, MANUAL + ":" + key, text, Instant.now(), false);
    }

    private long launch(TaskEntity task, String triggerKey, String text, Instant now, boolean overlap) {
        var owner = task.getOwnerId();
        var taskId = task.getId();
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
                || !overlap && runs.findFirstByOwnerIdAndTaskIdAndStateNotIn(owner, taskId, TERMINAL).isPresent()) {
            throw new TaskConflict();
        }

        var agent = published(owner, Long.parseLong(task.getExecutorRef().substring(AGENT.length())));
        // 新发布版本可能移除了写权限，必须在保存运行前拒绝。
        if (task.getPolicySnapshot().containsKey("target") && !agent.getCapabilityRefs().contains("mock.write@1"))
            throw new TaskConflict();
        var executor = task.getExecutorRef() + "@" + agent.getId();
        var snapshot = snapshot(task, agent, executor);
        var run = new TaskRunEntity();
        run.setOwnerId(owner);
        run.setTaskId(taskId);
        run.setTriggerKey(triggerKey);
        run.setRequestHash(hash);
        // 初始化即进入等待状态，避免出现可被其他实例提前领取的窗口。
        var policy = task.getPolicySnapshot();
        run.setState(policy.containsKey("target") ? ExecutionState.WAITING_USER
                : policy.containsKey("waitType") ? ExecutionState.WAITING_EVENT : ExecutionState.QUEUED);
        run.setVersionSnapshot(snapshot);
        run.setPlanVersion(1);
        if (policy.get("tokenBudget") instanceof Number budget) run.setTokenBudget(budget.longValue());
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
        var refs = BuiltinTools.active(agent.getCapabilityRefs());
        if (!refs.isEmpty()) {
            var allowed = capabilities.catalogFor(owner).stream()
                    .map(c -> c.descriptor().code() + "@" + c.descriptor().version()).collect(Collectors.toSet());
            if (!allowed.containsAll(refs)) throw new java.util.NoSuchElementException();
        }
        var policy = cc.guyimaple.project.babata.task.ModelSnapshot.of(model, provider);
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
        waits.register(run, step);
        step.setStatus(run.getState());
        steps.save(step);

        // 初始检查点只引用已持久化的输入，尚未领取时没有尝试或框架状态。
        checkpoints.save(ExecutionJournalImpl.snapshot(run, step));
    }

    private TaskTriggerEntity configure(TaskOptions options, Map<String, Object> policy, AgentVersionEntity agent) {
        if (options == null) return null;
        if (options.target() != null) {
            if (options.target().isBlank() || options.target().length() > 256 || options.waitType() != null
                    || !agent.getCapabilityRefs().contains("mock.write@1")) throw new IllegalArgumentException();
            var mode = options.mode() == null ? "SYNC" : options.mode();
            if (!Set.of("SYNC", "ASYNC", "TIMEOUT", "CANCEL").contains(mode)) throw new IllegalArgumentException();
            policy.put("target", options.target());
            policy.put("mode", mode);
        } else if (options.mode() != null) throw new IllegalArgumentException();
        if (options.waitType() != null) {
            if (!Set.of("USER_INPUT", "TASK_COMPLETED").contains(options.waitType())
                    || options.correlation() == null || options.correlation().isBlank()
                    || options.correlation().length() > 128) throw new IllegalArgumentException();
            policy.put("waitType", options.waitType());
            policy.put("correlation", options.correlation());
        } else if (options.correlation() != null) throw new IllegalArgumentException();
        if (options.cron() == null) {
            if (options.timezone() != null || options.misfire() != null || options.reentry() != null)
                throw new IllegalArgumentException();
            return null;
        }
        if (options.timezone() == null || !ZoneId.getAvailableZoneIds().contains(options.timezone()))
            throw new IllegalArgumentException();
        var timer = new TaskTriggerEntity();
        timer.setEnabled(true);
        timer.setType("CRON");
        timer.setSchedule(options.cron());
        timer.setTimezone(options.timezone());
        if (options.misfire() != null) timer.setMisfire(options.misfire());
        if (options.reentry() != null) timer.setReentry(options.reentry());
        if (!Set.of("SKIP", "ONCE").contains(timer.getMisfire())
                || !Set.of("SKIP", "ALLOW").contains(timer.getReentry())) throw new IllegalArgumentException();
        timer.setNextFireAt(next(timer, Instant.now()));
        policy.put("cron", timer.getSchedule());
        policy.put("timezone", timer.getTimezone());
        policy.put("misfire", timer.getMisfire());
        policy.put("allowOverlap", "ALLOW".equals(timer.getReentry()));
        return timer;
    }

    private Instant next(TaskTriggerEntity timer, Instant now) {
        var next = CronExpression.parse(timer.getSchedule()).next(now.atZone(ZoneId.of(timer.getTimezone())));
        if (next == null) throw new IllegalArgumentException();
        return next.toInstant();
    }

    /** 先推进到当前时刻之后，漏掉多个周期最多补一次。允许正常轮询延迟五秒。 */
    @Override
    public void fire(Instant now) {
        var timer = triggers.findFirstByEnabledTrueAndNextFireAtLessThanEqualOrderByNextFireAtAscId(now).orElse(null);
        if (timer == null) return;
        var task = tasks.findLockedByOwnerIdAndId(timer.getOwnerId(), timer.getTaskId()).orElseThrow();
        var due = timer.getNextFireAt();
        timer.setNextFireAt(next(timer, now));
        if (task.getState() != TaskState.ACTIVE || due.plusSeconds(5).isBefore(now)
                && !"ONCE".equals(timer.getMisfire())) return;
        try {
            launch(task, "CRON:" + due, task.getObjective(), now, "ALLOW".equals(timer.getReentry()));
        } catch (TaskConflict | java.util.NoSuchElementException blocked) {
            // 已有运行或配置失效时跳过本次触发，不阻塞其他任务。
        }
    }

    /** 仅允许重试未执行写操作的失败任务，同一失败记录只生成一个后继。 */
    @Override
    public long retry(long runId) {
        var owner = owners.currentId();
        var old = runs.findByOwnerIdAndId(owner, runId).orElseThrow();
        var task = tasks.findLockedByOwnerIdAndId(owner, old.getTaskId()).orElseThrow();
        if ("flowgram".equals(old.getVersionSnapshot().get("kind")) || old.getGraphReady() != null || old.getState() != ExecutionState.FAILED || task.getPolicySnapshot().containsKey("target"))
            throw new TaskConflict();
        var original = steps.findByOwnerIdAndRunIdAndPlanVersionAndLogicalStepId(
                owner, runId, old.getPlanVersion(), "main").orElseThrow();
        return launch(task, "RETRY:" + runId, (String) original.getInput().get("text"), Instant.now(), false);
    }

    /** 按账户和状态稳定分页，不加载执行输入。 */
    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(TaskState state, int limit, int offset) {
        return tasks.findByOwnerIdAndStateInOrderById(owners.currentId(),
                state == null ? List.of(TaskState.values()) : List.of(state), new OffsetPage(limit, offset))
                .stream().map(this::view).toList();
    }

    private Map<String, Object> view(TaskEntity task) {
        return Map.of("id", task.getId().toString(), "objective", task.getObjective(), "state", task.getState(),
                "version", task.getVersion(), "executor", task.getExecutorRef(), "policy", task.getPolicySnapshot());
    }

    /** 返回指定任务和下一触发时刻。 */
    @Override
    @Transactional(readOnly = true)
    public Map<String, Object> detail(long id) {
        var owner = owners.currentId();
        var result = new HashMap<>(view(tasks.findByOwnerIdAndId(owner, id).orElseThrow()));
        triggers.findByOwnerIdAndTaskIdAndType(owner, id, "CRON").ifPresent(t -> result.put("nextFireAt", t.getNextFireAt()));
        return result;
    }

    /** 只影响未来触发，恢复时跳过暂停期间的所有周期。 */
    @Override
    public void change(long id, long version, TaskState target) {
        var owner = owners.currentId();
        var timer = triggers.findLockedByOwnerIdAndTaskIdAndType(owner, id, "CRON");
        var task = tasks.findLockedByOwnerIdAndId(owner, id).orElseThrow();
        if (task.getVersion() != version || task.getState() == target
                || !Set.of(TaskState.ACTIVE, TaskState.PAUSED).contains(task.getState())) throw new TaskConflict();
        task.setState(target);
        timer.ifPresent(t -> {
            t.setEnabled(target == TaskState.ACTIVE);
            if (t.isEnabled()) t.setNextFireAt(next(t, Instant.now()));
        });
    }

    private String fingerprint(String text) {
        // 手动触发唯一的业务参数是原始文本，保留空白，忽略 JSON 封装差异。
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    /** 仅返回识别历史运行所需的元数据，隐藏输入和幂等键。 */
    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> history(long taskId, int limit, int offset) {
        var owner = owners.currentId();
        tasks.findByOwnerIdAndId(owner, taskId).orElseThrow();
        return runs.findByOwnerIdAndTaskIdOrderByCreateAtDescIdDesc(owner, taskId, new OffsetPage(limit, offset))
                .stream().map(run -> Map.<String, Object>of("runId", run.getId().toString(),
                        "state", run.getState(), "createdAt", run.getCreateAt(), "usedTokens", run.getUsedTokens()))
                .toList();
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
                            run.getOwnerId(), runId, run.getPlanVersion(), (String) run.getVersionSnapshot().getOrDefault("exit", "main"))
                    .map(TaskStepEntity::getOutput).map(output -> (String) output.get("text")).orElse(null);
        }
        var snapshot = run.getVersionSnapshot();
        boolean write = snapshot.get("policy") instanceof Map<?, ?> policy && policy.containsKey("target");
        return new RunStatus(run.getId().toString(), run.getTaskId().toString(), run.getState(), text,
                run.getTokenBudget(), run.getReservedTokens(), run.getUsedTokens(), run.getDeadline(),
                run.getPlanVersion(), (String) snapshot.getOrDefault("kind", "agent"),
                (String) snapshot.get("agentVersionId"), write,
                run.getState() == ExecutionState.FAILED && !write && !"device".equals(snapshot.get("kind")) && run.getGraphReady() == null);
    }
}
