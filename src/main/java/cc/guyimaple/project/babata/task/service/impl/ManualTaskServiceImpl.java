package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.task.domain.enums.ExecutionState;
import cc.guyimaple.project.babata.task.web.response.RunStatus;
import cc.guyimaple.project.babata.task.web.response.StepAttachment;
import cc.guyimaple.project.babata.task.web.response.StepStatus;
import cc.guyimaple.project.babata.task.web.request.TaskOptions;
import cc.guyimaple.project.babata.task.domain.enums.TaskState;
import cc.guyimaple.project.babata.agent.domain.entity.AgentVersionEntity;
import cc.guyimaple.project.babata.task.domain.entity.CheckpointEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskRunEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskTriggerEntity;
import cc.guyimaple.project.babata.common.exception.TaskConflict;
import cc.guyimaple.project.babata.common.pagination.OffsetPage;
import cc.guyimaple.project.babata.agent.domain.repository.AgentDefinitionRepository;
import cc.guyimaple.project.babata.agent.domain.repository.AgentVersionRepository;
import cc.guyimaple.project.babata.model.domain.repository.ModelConnectorRepository;
import cc.guyimaple.project.babata.model.domain.repository.ModelRevisionRepository;
import cc.guyimaple.project.babata.task.domain.repository.CheckpointRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskTriggerRepository;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.service.ManualTaskService;
import cc.guyimaple.project.babata.task.service.TaskMaintenance;
import cc.guyimaple.project.babata.task.service.WaitService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 将手动、定时及事件触发原子地转换为固定版本的运行。 */
@Service
@RequiredArgsConstructor
@Transactional
public class ManualTaskServiceImpl implements ManualTaskService, TaskMaintenance {
    private final cc.guyimaple.project.babata.task.service.PlanService plans;
    private final List<cc.guyimaple.project.babata.task.service.LocalApproval> localApprovals;
    private final RevisionLog log;
    private final cc.guyimaple.project.babata.task.service.TaskRunService cancellations;
    private final java.time.Clock clock;
    private final WaitService waits;
    private static final Set<ExecutionState> TERMINAL = Set.of(
            ExecutionState.SUCCEEDED, ExecutionState.FAILED, ExecutionState.CANCELLED);
    private static final String MANUAL = "MANUAL";
    private static final String CONNECTOR = "agent-connector:";
    private final cc.guyimaple.project.babata.agent.domain.repository.AgentConnectorRepository instances;
    private static final String AGENT = "agent:";

    private final OwnerContext owners;
    private final cc.guyimaple.project.babata.task.domain.repository.ArchiveEntryRepository archive;
    private final TaskRepository tasks;
    private final TaskTriggerRepository triggers;
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;
    private final CheckpointRepository checkpoints;
    private final AgentDefinitionRepository agents;
    private final AgentVersionRepository versions;
    private final ModelConnectorRepository connectors;
    private final ModelRevisionRepository revisions;

    /** 校验目标和已发布版本后，同时创建任务与唯一的手动触发器。 */
    @Override
    public long create(long agentId, String objective, Long tokenBudget, TaskOptions options, boolean connector) {
        if (tokenBudget != null && (tokenBudget < 1 || tokenBudget > 131072)) throw new IllegalArgumentException();
        if (agentId <= 0 || objective == null || objective.isBlank() || objective.length() > 2000) {
            throw new IllegalArgumentException();
        }
        var owner = owners.currentId();
        if (connector) {
            var target = instances.findByOwnerIdAndId(owner, agentId).filter(c -> c.isEnabled()).orElseThrow();
            // 外部进程没有可预留的模型计量接口，不能静默忽略明确指定的预算。
            if (target.getDeviceConnectorId() != null && tokenBudget != null) throw new IllegalArgumentException();
        } else published(owner, agentId);
        var policy = new HashMap<String, Object>();
        policy.put("timeoutSeconds", 3600);
        if (tokenBudget != null) policy.put("tokenBudget", Math.toIntExact(tokenBudget));
        policy.put("allowOverlap", false);
        policy.put("autonomy", "L1");
        var timer = configure(options, policy);
        var task = new TaskEntity();
        task.setOwnerId(owner);
        task.setObjective(objective);
        task.setExecutorRef((connector ? CONNECTOR : AGENT) + agentId);
        task.setState(TaskState.DRAFT.transitionTo(TaskState.ACTIVE));
        task.setPolicySnapshot(policy);
        tasks.save(task);
        log.record(task);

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
        log.lockTimer(owner,taskId);
        var task = tasks.findLockedByOwnerIdAndId(owner, taskId).orElseThrow();
        return launch(task, MANUAL + ":" + key, text, clock.instant(), false);
    }

    private long launch(TaskEntity task, String triggerKey, String text, Instant now, boolean overlap) {
        var owner = task.getOwnerId();
        var taskId = task.getId();
        // 归档只能读取。即使误启用触发器也不能消费历史审批或创建运行。
        if (Boolean.TRUE.equals(task.getPolicySnapshot().get("retired"))) throw new TaskConflict();
        // 已确认的设备委派只启动一次，禁止以手动参数绕过原提案。
        if (task.getPolicySnapshot().get("gatewayCall") instanceof String call
                && !triggerKey.equals("MANUAL:gateway-"+call)) throw new TaskConflict();
        if (task.getPolicySnapshot().containsKey("acpDevice") && !triggerKey.equals(task.getPolicySnapshot().get("acpTrigger")))
            throw new TaskConflict();
        if (task.getPolicySnapshot().containsKey("boundVersion")) {
            if (!text.equals(task.getPolicySnapshot().get("input"))) throw new TaskConflict();
            return plans.launchBound(task, triggerKey, now, overlap);
        }
        var hash = fingerprint(text);
        // 先重放历史结果，避免新发布、暂停或权限变化导致同键重试另建运行。
        var existing = runs.findByOwnerIdAndTaskIdAndTriggerKey(owner, taskId, triggerKey);
        if (existing.isPresent()) {
            var previous = existing.get();
            if (!hash.equals(previous.getRequestHash())) throw new TaskConflict();
            return previous.getId();
        }
        // 通用任务只接受确认过的输入和入口，重复触发已在上方返回首个回执。
        if (task.getPolicySnapshot().containsKey("publication")) {
            var policy = task.getPolicySnapshot();
            var type = policy.get("type");
            if (task.getState()!=TaskState.ACTIVE || !text.equals(policy.get("input"))
                    || triggerKey.startsWith("MANUAL:") && !"MANUAL".equals(type)
                    || !overlap && runs.findFirstByOwnerIdAndTaskIdAndStateNotIn(owner,taskId,TERMINAL).isPresent())
                throw new TaskConflict();
            var run = new TaskRunEntity();
            run.setOwnerId(owner);
            run.setTaskId(taskId);
            run.setTriggerKey(triggerKey);
            run.setRequestHash(hash);
            run.setState(ExecutionState.QUEUED);
            run.setVersionSnapshot(Map.of("kind","capability","ref",task.getExecutorRef(),
                    "spec",TaskSpec.snapshot(task),"policy",new HashMap<>(policy),"triggerVersion",task.getTriggerVersion()));
            run.setPlanVersion(1);
            run.setDeadline(now.plusSeconds(((Number) policy.get("timeoutSeconds")).longValue()));
            runs.save(run);
            enqueue(run,task.getExecutorRef(),text,now);
            log.finishIfDue(task);
            return run.getId();
        }
        if (task.getState() != TaskState.ACTIVE || !(task.getExecutorRef().startsWith(AGENT) || task.getExecutorRef().startsWith(CONNECTOR))
                || triggers.findByOwnerIdAndTaskIdAndType(owner, taskId, MANUAL)
                        .filter(TaskTriggerEntity::isEnabled).isEmpty()
                || !overlap && runs.findFirstByOwnerIdAndTaskIdAndStateNotIn(owner, taskId, TERMINAL).isPresent()) {
            throw new TaskConflict();
        }

        // 连接器的目标不可变；旧任务仍在每次触发时选择当前发布版本。
        var ref = task.getExecutorRef();
        String executor;
        Map<String,Object> snapshot;
        if (ref.startsWith(CONNECTOR)) {
            var instance = instances.findByOwnerIdAndId(owner, Long.valueOf(ref.substring(CONNECTOR.length())))
                    .filter(c -> c.isEnabled()).orElseThrow(TaskConflict::new);
            executor = ref + "@1";
            snapshot = instance.getAgentId() == null
                    ? Map.of("model", Map.of("localAcp", true), "objective", task.getObjective(),
                            "policy", task.getPolicySnapshot(), "triggerVersion", task.getTriggerVersion(),
                            "plan", List.of(Map.of("logicalStepId", "main", "executorRef", executor)))
                    : snapshot(task, versions.findByOwnerIdAndAgentIdAndId(owner, instance.getAgentId(),
                            instance.getAgentVersionId()).orElseThrow(), executor);
            snapshot = new HashMap<>(snapshot);
            snapshot.put("agentConnectorId", instance.getId().toString());
        } else {
            var agent = published(owner, Long.parseLong(ref.substring(AGENT.length())));
            executor = ref + "@" + agent.getId();
            snapshot = snapshot(task, agent, executor);
        }
        var run = new TaskRunEntity();
        run.setOwnerId(owner);
        run.setTaskId(taskId);
        run.setTriggerKey(triggerKey);
        run.setRequestHash(hash);
        // 初始化即进入等待状态，避免出现可被其他实例提前领取的窗口。
        var policy = task.getPolicySnapshot();
        run.setState(policy.containsKey("target") ? ExecutionState.WAITING_USER
                : policy.containsKey("waitType") ? ExecutionState.WAITING_EVENT : ExecutionState.QUEUED);
        snapshot = new HashMap<>(snapshot);
        var spec = TaskSpec.snapshot(task);
        spec.put("input",text);
        snapshot.put("spec",spec);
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
        var model = connectors.findByOwnerIdAndId(owner, agent.getModelConnectorId()).orElseThrow();
        var revision = revisions.findByOwnerIdAndId(owner, agent.getModelRevisionId()).orElseThrow();
        if (!model.isEnabled() || revision.getApiKeyCiphertext() == null) throw new TaskConflict();
        // 历史版本的工具选择仅用于展示，运行时按账户发现工具。
        var refs = agent.getCapabilityRefs();
        var policy = cc.guyimaple.project.babata.task.runtime.ModelSnapshot.of(model, revision);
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
        checkpoints.save(CheckpointEntity.snapshot(run, step));
    }

    private TaskTriggerEntity configure(TaskOptions options, Map<String, Object> policy) {
        if (options == null) return null;
        if (options.target() != null) {
            if (options.target().isBlank() || options.target().length() > 256 || options.waitType() != null) throw new IllegalArgumentException();
            if (localApprovals.size()!=1) throw new TaskConflict();
            var handler = localApprovals.getFirst();
            var mode = handler.mode(options.mode());
            policy.put("approvalRef",handler.ref());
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
        timer.setNextFireAt(next(timer, clock.instant()));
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
            launch(task, "CRON:" + due, (String) task.getPolicySnapshot().getOrDefault("input", task.getObjective()), now, "ALLOW".equals(timer.getReentry()));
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
        if (task.getPolicySnapshot().containsKey("gatewayCall") || task.getPolicySnapshot().containsKey("publication") || "flowgram".equals(old.getVersionSnapshot().get("kind")) || task.getPolicySnapshot().containsKey("acpDevice") || old.getGraphReady() != null || old.getState() != ExecutionState.FAILED || task.getPolicySnapshot().containsKey("target"))
            throw new TaskConflict();
        var original = steps.findByOwnerIdAndRunIdAndPlanVersionAndLogicalStepId(
                owner, runId, old.getPlanVersion(), "main").orElseThrow();
        return launch(task, "RETRY:" + runId, (String) original.getInput().get("text"), clock.instant(), false);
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
        var visible = new HashMap<>(task.getPolicySnapshot());
        visible.remove("input");
        visible.remove("acpTrigger");
        return Map.of("id", task.getId().toString(), "objective", task.getObjective(), "state", task.getState(),
                "version", task.getVersion(), "executor", task.getExecutorRef(), "policy", visible);
    }

    /** 返回指定任务和下一触发时刻。 */
    @Override
    @Transactional(readOnly = true)
    public Map<String, Object> detail(long id) {
        var owner = owners.currentId();
        var task = tasks.findByOwnerIdAndId(owner, id).orElseThrow();
        var result = new HashMap<>(view(task));
        if (task.getPolicySnapshot().containsKey("input")) {
            result.put("policy", task.getPolicySnapshot());
            result.put("spec",TaskSpec.snapshot(task));
        }
        triggers.findByOwnerIdAndTaskIdAndType(owner, id, "CRON").filter(TaskTriggerEntity::isEnabled).ifPresent(t -> result.put("nextFireAt", t.getNextFireAt()));
        return result;
    }

    /** 暂停保留在途运行，恢复时按漏触发策略推进，结束时批量取消未完成运行。 */
    @Override
    public void change(long id, long version, TaskState target) {
        var owner = owners.currentId();
        var timer = triggers.findLockedByOwnerIdAndTaskIdAndType(owner, id, "CRON");
        var task = tasks.findLockedByOwnerIdAndId(owner, id).orElseThrow();
        if (Boolean.TRUE.equals(task.getPolicySnapshot().get("retired")) || task.getVersion() != version || task.getState() == target
                || !Set.of(TaskState.ACTIVE, TaskState.PAUSED).contains(task.getState())) throw new TaskConflict();
        task.setState(target);
        log.record(task);
        if (target == TaskState.CANCELLED) {
            log.disableManual(task);
            var active = runs.findByOwnerIdAndTaskIdAndStateNotIn(owner, id, TERMINAL);
            cancellations.cancelAll(owner, active.stream().map(TaskRunEntity::getId).toList());
        }
        timer.ifPresent(t -> {
            t.setEnabled(target == TaskState.ACTIVE);
            // ONCE 保留已过期的到期点，由下次轮询至多补一轮。
            if (t.isEnabled() && !"ONCE".equals(t.getMisfire())) t.setNextFireAt(next(t, clock.instant()));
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
                        "state", run.getState(), "createdAt", run.getCreateAt(),
                        "planVersion", run.getPlanVersion(), "triggerVersion", run.getVersionSnapshot().getOrDefault("triggerVersion", 0), "usedTokens", run.getUsedTokens()))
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
                        step.getPartialText(), step.getOutput() == null ? null : (String) step.getOutput().get("text"),
                        attachments(step)))
                .toList();
    }

    private List<StepAttachment> attachments(TaskStepEntity step) {
        var output = step.getOutput();
        // 历史文件回执仅有本步骤编号和摘要。普通文本或模型返回的链接不能声明下载地址。
        if (step.getStatus() != ExecutionState.SUCCEEDED || output == null
                || !step.getId().toString().equals(output.get("artifactId"))
                || !(output.get("sha256") instanceof String digest)) return List.of();
        var size = output.get("bytes") instanceof Number value ? value.longValue() : null;
        return List.of(new StepAttachment("asset", (String) output.get("mediaType"), size, digest),
                new StepAttachment("qa", "application/json", null, null));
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
                run.getState() == ExecutionState.FAILED && !write
                        && !"capability".equals(snapshot.get("kind")) && !((Map<?,?>) snapshot.getOrDefault("policy", Map.of())).containsKey("gatewayCall") && !((Map<?,?>) snapshot.getOrDefault("policy", Map.of())).containsKey("acpDevice") && !"device".equals(snapshot.get("kind")) && run.getGraphReady() == null);
    }
    /** 在创建图的事务内固定版本、输入与重入策略，定时和事件入口不提前运行。 */
    public Long bind(long id, String version, cc.guyimaple.project.babata.task.domain.ProposalContent content) {
        var task = tasks.findLockedByOwnerIdAndId(owners.currentId(), id).orElseThrow();
        boolean capability = task.getPolicySnapshot().containsKey("publication");
        if (task.getTriggerVersion()!=0 || !capability && !"workflows".equals(task.getExecutorRef())) throw new TaskConflict();
        task.setObjective(content.objective());
        var policy = new HashMap<>(task.getPolicySnapshot());
        if (!capability) {
            policy.put("boundVersion", version);
            policy.put("textOnly", true);
        }
        policy.put("input",content.input());
        policy.put("acceptance",content.acceptance());
        if (content.constraints().containsKey("budget"))
            policy.put("tokenBudget", Integer.valueOf(content.constraints().get("budget")));
        if (content.constraints().containsKey("requirements"))
            policy.put("requirements", tools.jackson.databind.json.JsonMapper.builder().build()
                    .readValue(content.constraints().get("requirements"), Map.class));
        var trigger = content.trigger();
        policy.put("type", trigger.type());
        if (trigger.event() != null) policy.put("event", trigger.event());
        policy.put("allowOverlap", "ALLOW".equals(content.constraints().get("reentry")));
        var manual = new TaskTriggerEntity();
        manual.setTaskId(id);
        manual.setOwnerId(task.getOwnerId());
        manual.setType(MANUAL);
        manual.setEnabled(!capability || MANUAL.equals(trigger.type()));
        triggers.save(manual);
        if ("CRON".equals(trigger.type())) {
            var timer = new TaskTriggerEntity();
            timer.setType("CRON");
            timer.setTaskId(id);
            timer.setOwnerId(task.getOwnerId());
            timer.setEnabled(true);
            timer.setReentry(content.constraints().get("reentry"));
            timer.setMisfire(content.constraints().get("misfire"));
            policy.put("misfire", timer.getMisfire());
            schedule(timer, policy, trigger.cron(), trigger.timezone());
            triggers.save(timer);
        }
        task.setPolicySnapshot(policy);
        log.record(task);
        return "IMMEDIATE".equals(trigger.type()) ? launch(task,"INITIAL",content.input(),clock.instant(),false) : null;
    }

    private void schedule(TaskTriggerEntity timer, Map<String,Object> policy, String cron, String zone) {
        if (cron == null || cron.trim().split("\\s+").length != 6 || zone == null
                || !ZoneId.getAvailableZoneIds().contains(zone)) throw new IllegalArgumentException();
        timer.setSchedule(cron);
        timer.setTimezone(zone);
        timer.setNextFireAt(next(timer, clock.instant()));
        policy.put("cron", cron);
        policy.put("timezone", zone);
    }

    /** 与调度器保持定时器、任务的锁顺序，暂停期间改期不会自动恢复。 */
    public void reschedule(long id, long version, String cron, String timezone) {
        var owner = owners.currentId();
        var timer = triggers.findLockedByOwnerIdAndTaskIdAndType(owner, id, "CRON").orElseThrow();
        var task = tasks.findLockedByOwnerIdAndId(owner, id).orElseThrow();
        if (Boolean.TRUE.equals(task.getPolicySnapshot().get("retired")) || task.getVersion() != version || !Set.of(TaskState.ACTIVE, TaskState.PAUSED).contains(task.getState()))
            throw new TaskConflict();
        schedule(timer, task.getPolicySnapshot(), cron, timezone);
        log.record(task);
    }

    /** 外部消息只匹配明确绑定的任务，等待步骤仍由原信号收件箱唤醒。 */
    public long event(long id, String event, String message) {
        if (event == null || message == null || message.isBlank() || message.length() > 128)
            throw new IllegalArgumentException();
        log.lockTimer(owners.currentId(),id);
        var task = tasks.findLockedByOwnerIdAndId(owners.currentId(), id).orElseThrow();
        var policy = task.getPolicySnapshot();
        if (!event.equals(policy.get("event"))) throw new TaskConflict();
        return launch(task,"EVENT:"+message,(String) policy.get("input"),clock.instant(),Boolean.TRUE.equals(policy.get("allowOverlap")));
    }

    /** 先锁定定义再锁任务，与手动调用顺序一致，换版时清除外部授权引用。 */
    public void rebind(long id, long version, String binding) {
        var latest = plans.latest(id);
        var task = tasks.findLockedByOwnerIdAndId(owners.currentId(), id).orElseThrow();
        var policy = task.getPolicySnapshot();
        if (Boolean.TRUE.equals(task.getPolicySnapshot().get("retired")) || task.getVersion() != version || !Set.of(TaskState.ACTIVE, TaskState.PAUSED).contains(task.getState())
                || !policy.containsKey("boundVersion") || !binding.equals(latest.get("id"))
                || binding.equals(policy.get("boundVersion"))) throw new TaskConflict();
        policy.put("boundVersion", binding);
        var body = (Map<?,?>) latest.get("body");
        policy.put("tokenBudget", ((Map<?,?>) body.get("policy")).get("tokenBudget"));
        policy.remove("grantRevision");
        log.record(task);
    }

    /** 核对所属账户后只返回存档字段，禁止据此重建执行请求。 */
    @Transactional(readOnly = true)
    public List<Map<String,Object>> archive(long id, int limit, int offset) {
        var owner = owners.currentId();
        tasks.findByOwnerIdAndId(owner,id).orElseThrow();
        if (limit<1 || limit>100 || offset<0) throw new IllegalArgumentException();
        return archive.findByOwnerIdAndTaskIdOrderById(owner,id,new OffsetPage(limit,offset)).stream()
                .map(row -> Map.<String,Object>of("id",row.getId().toString(),"data",row.getData())).toList();
    }

}
