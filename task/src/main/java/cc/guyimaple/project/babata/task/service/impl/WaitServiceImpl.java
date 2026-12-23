package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import cc.guyimaple.project.babata.common.OffsetPage;
import cc.guyimaple.project.babata.common.domain.repository.PermissionGrantRepository;
import cc.guyimaple.project.babata.domain.task.*;
import cc.guyimaple.project.babata.domain.task.service.RunControl;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.domain.entity.*;
import cc.guyimaple.project.babata.task.domain.repository.*;
import cc.guyimaple.project.babata.task.service.WaitService;
import cc.guyimaple.project.babata.task.service.ExternalApproval;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.LongFunction;

import static cc.guyimaple.project.babata.domain.task.ExecutionState.*;

/** 协调单步任务和工作流的持久等待、审批及模拟提供方对账。 */
@RequiredArgsConstructor
@Transactional
public class WaitServiceImpl implements WaitService, RunControl {
    private final Clock clock;
    private final List<ExternalApproval> external;

    private Optional<ExternalApproval> channel(TaskWaitEntity wait) {
        return external.stream().filter(a -> a.supports(wait.getKind())).findFirst();
    }
    private final OwnerContext owners;
    private final OutboxRepository outbox;
    private final InboxRepository inbox;
    private final TaskWaitRepository waits;
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;
    private final CheckpointRepository checkpoints;
    private final CapabilityDispatcher capabilities;
    private final PermissionGrantRepository grants;
    private final MockReceiptRepository receipts;

    /** 保存订阅和调用身份，命令由同事务的状态触发器写入队列。 */
    @Override
    public void register(TaskRunEntity run, TaskStepEntity step) {
        if (run.getState() == QUEUED) return;
        var policy = (Map<?, ?>) run.getVersionSnapshot().get("policy");
        var wait = new TaskWaitEntity();
        wait.setOwnerId(run.getOwnerId());
        wait.setRunId(run.getId());
        wait.setStepId(step.getId());
        wait.setExpiresAt(run.getDeadline().truncatedTo(java.time.temporal.ChronoUnit.MILLIS));
        if (run.getState() == WAITING_USER) {
            // 计划按运行号预留唯一发布调用，重试模型不产生新调用。
            wait.setInvocationId(run.getId());
            wait.setKind((String) run.getVersionSnapshot().getOrDefault("approvalKind", "mock.write@1"));
            wait.setCorrelation((String) policy.get("target"));
            wait.setPhase("PENDING");
            wait.setRisk("EXTERNAL_WRITE");
            if (channel(wait).isPresent()) {
                wait.setGrantId(Long.valueOf((String) policy.get("grantId")));
            } else wait.setGrantId(capabilities.catalogFor(run.getOwnerId()).stream()
                    .filter(g -> g.descriptor().code().equals("mock.write") && g.descriptor().version() == 1)
                    .findFirst().orElseThrow().grantId());
            if (!authorized(run, wait)) throw new TaskConflict();
            wait.setPayloadHash(hash(wait, step, policy));
        } else {
            if (run.getGraphReady() != null) policy = step.getInput();
            wait.setKind((String) policy.get("waitType"));
            wait.setCorrelation((String) policy.get("correlation"));
            wait.setPhase("SUBSCRIBED");
        }
        step.setReason(wait.getPhase());
        waits.save(wait);
    }

    private boolean authorized(TaskRunEntity run, TaskWaitEntity wait) {
        var policy = (Map<?, ?>) run.getVersionSnapshot().get("policy");
        var adapter = channel(wait);
        if (adapter.isPresent()) {
            return wait.getInvocationId().equals(run.getId()) && wait.getCorrelation().equals(policy.get("target"))
                    && wait.getGrantId().toString().equals(policy.get("grantId")) && adapter.get().permitted(wait);
        }
        return "mock.write@1".equals(wait.getKind()) && wait.getInvocationId().equals(run.getId())
                && wait.getCorrelation().equals(policy.get("target"))
                && run.getVersionSnapshot().get("capabilityRefs") instanceof List<?> refs && refs.contains(wait.getKind())
                && capabilities.catalogFor(run.getOwnerId()).stream().anyMatch(g -> g.grantId() != null && g.grantId().equals(wait.getGrantId())
                    && g.descriptor().code().equals("mock.write") && g.descriptor().version() == 1);
    }

    private String hash(TaskWaitEntity wait, TaskStepEntity step, Map<?, ?> policy) {
        try {
            // 固定字段顺序，以字节长度分隔，保留正文空白和 Unicode 原值。
            var digest = MessageDigest.getInstance("SHA-256");
            for (var value : List.of(wait.getOwnerId(), wait.getRunId(), wait.getInvocationId(), wait.getGrantId(),
                    wait.getKind(), wait.getCorrelation(), policy.get("mode"), step.getInput().get("text"),
                    wait.getExpiresAt().toEpochMilli())) {
                var bytes = value.toString().getBytes(StandardCharsets.UTF_8);
                digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    /** 用户只能提交本人信号，完成与审批事件保留给平台生成。 */
    @Override
    public void signal(String correlation) {
        if (correlation == null || correlation.isBlank() || correlation.length() > 128) throw new IllegalArgumentException();
        var event = new OutboxEntity();
        event.setOwnerId(owners.currentId());
        event.setKind("USER_INPUT");
        event.setCorrelation(correlation);
        outbox.save(event);
    }

    /** 消费记录和投递确认同事务提交，重投按消费者和消息主键去重。 */
    @Override
    public void deliver() {
        var batch = outbox.findTop100ByDeliveredFalseOrderByCreateAtAscId();
        if (batch.isEmpty()) return;
        var seen = new HashSet<Long>();
        inbox.findByConsumerAndEventIdIn("wait", batch.stream().map(OutboxEntity::getId).toList())
                .forEach(i -> seen.add(i.getEventId()));
        for (var event : batch) {
            event.setDelivered(true);
            if (!seen.add(event.getId())) continue;
            var message = new InboxEntity();
            message.setConsumer("wait");
            message.setOwnerId(event.getOwnerId());
            message.setEventId(event.getId());
            message.setKind("SUCCEEDED".equals(event.getKind()) ? "TASK_COMPLETED" : event.getKind());
            message.setCorrelation(event.getCorrelation());
            inbox.save(message);
        }
    }

    /** 行锁串行化审批，并复核步骤原文和授权，拒绝后直接结束本次运行。 */
    @Override
    public void decide(long id, long version, String hash, boolean approved) {
        var owner = owners.currentId();
        var wait = waits.findLockedByOwnerIdAndIdAndInvocationIdIsNotNull(owner, id).orElseThrow();
        if (wait.getVersion() != version || !"PENDING".equals(wait.getPhase())
                || !wait.getPayloadHash().equals(hash)) throw new TaskConflict();
        var step = lock(wait);
        var run = runs.findByOwnerIdAndId(owner, wait.getRunId()).orElseThrow();
        var now = clock.instant();
        if (run.getState() != WAITING_USER || !now.isBefore(wait.getExpiresAt())
                || !hash.equals(hash(wait, step, (Map<?, ?>) run.getVersionSnapshot().get("policy")))
                || approved && !authorized(run, wait)) throw new TaskConflict();
        wait.setActorId(owner);
        wait.setDecidedAt(now);
        wait.setDecision(approved ? "APPROVED" : "REJECTED");
        wait.setPhase(wait.getDecision());
        if (!approved) move(wait, run, step, FAILED, "REJECTED");
    }

    private TaskStepEntity lock(TaskWaitEntity wait) {
        return bound(wait, steps.findLockedByOwnerIdAndRunIdOrderById(wait.getOwnerId(), wait.getRunId()));
    }

    private TaskStepEntity bound(TaskWaitEntity wait, List<TaskStepEntity> rows) {
        // 旧单步订阅尚未存储步骤号。
        return wait.getStepId() == null ? rows.getFirst() : rows.stream()
                .filter(row -> row.getId().equals(wait.getStepId())).findFirst().orElseThrow();
    }

    /** 在订阅、步骤两层加锁后重新判断取消和截止时间，仅一次恢复可领取状态。 */
    @Override
    public boolean resume() {
        var wait = waits.ready(clock.instant()).orElse(null);
        if (wait == null) return false;
        var step = lock(wait);
        var run = runs.findByOwnerIdAndId(wait.getOwnerId(), wait.getRunId()).orElseThrow();
        if (run.getState() == CANCELLED) {
            wait.setPhase("CANCELLED");
        } else if (!clock.instant().isBefore(wait.getExpiresAt())) {
            move(wait, run, step, FAILED, "EXPIRED");
        } else if ("SUBSCRIBED".equals(wait.getPhase())) {
            // 同一输入只唤醒一次。任务完成事实则允许多个订阅者独立观察。
            if ("USER_INPUT".equals(wait.getKind())) {
                var signal = inbox.findFirstByOwnerIdAndConsumerAndKindAndCorrelationAndConsumedFalseOrderById(
                        wait.getOwnerId(), "wait", wait.getKind(), wait.getCorrelation());
                if (signal.isEmpty()) return false;
                signal.get().setConsumed(true);
            }
            move(wait, run, step, QUEUED, "MATCHED");
        } else if ("APPROVED".equals(wait.getPhase())) {
            dispatch(wait, run, step);
        } else {
            // 异步接受和超时只允许查询回执，不能回到派发分支。
            var receipt = receipts.findByInvocationId(wait.getInvocationId());
            if (receipt.isPresent() && "OK".equals(receipt.get().getResult())) {
                move(wait, run, step, QUEUED, "CONFIRMED");
            } else {
                move(wait, run, step, FAILED, "UNCONFIRMED");
            }
        }
        return true;
    }

    private void dispatch(TaskWaitEntity wait, TaskRunEntity run, TaskStepEntity step) {
        if (run.getGraphReady() != null && !publication(run).getInput().equals(step.getInput())) {
            move(wait, run, step, FAILED, "DENIED");
            return;
        }
        var grant = grants.findLockedByOwnerIdAndId(run.getOwnerId(), wait.getGrantId()).orElseThrow();
        var policy = (Map<?, ?>) run.getVersionSnapshot().get("policy");
        if (run.getState() != WAITING_USER || wait.getConsumedAt() != null || !authorized(run, wait)
                || !"APPROVED".equals(wait.getDecision()) || !run.getOwnerId().equals(wait.getActorId())
                || !wait.getPayloadHash().equals(hash(wait, step, policy))) {
            move(wait, run, step, FAILED, "DENIED");
            return;
        }
        var now = clock.instant();
        if (!now.isBefore(wait.getExpiresAt()) || !now.isBefore(grant.getExpiresAt())) {
            move(wait, run, step, FAILED, "EXPIRED");
            return;
        }
        // 模拟端与平台共用本地事务，唯一业务键记录实际发生的调用。
        grant.setUsedCalls(grant.getUsedCalls() + 1);
        wait.setConsumedAt(now);
        var adapter = channel(wait);
        if (adapter.isPresent()) {
            // 设备写入异步返回，不能用模拟回执代替执行结果。
            adapter.get().enqueue(wait);
            move(wait, run, step, WAITING_EVENT, adapter.get().pendingPhase());
            return;
        }
        var mode = (String) policy.get("mode");
        var receipt = new MockReceiptEntity();
        receipt.setInvocationId(wait.getInvocationId());
        receipt.setBusinessKey("mock.write:" + run.getId());
        receipt.setResult("CANCEL".equals(mode) ? "CANCELLED" : "OK");
        receipts.save(receipt);
        switch (mode) {
            case "SYNC" -> move(wait, run, step, QUEUED, "CONFIRMED");
            case "CANCEL" -> move(wait, run, step, CANCELLED, "CANCELLED");
            case "ASYNC" -> move(wait, run, step, WAITING_EVENT, "ACCEPTED");
            case "TIMEOUT" -> move(wait, run, step, WAITING_EVENT, "RECONCILE");
            default -> throw new IllegalStateException();
        }
    }

    private TaskStepEntity publication(TaskRunEntity run) {
        return steps.findByOwnerIdAndRunIdAndPlanVersionAndLogicalStepId(run.getOwnerId(), run.getId(),
                run.getPlanVersion(), (String) run.getVersionSnapshot().get("exit"))
                .filter(s -> s.getExecutorRef().equals("mock.write@1") && s.getStatus() == QUEUED).orElseThrow();
    }

    private void move(TaskWaitEntity wait, TaskRunEntity run, TaskStepEntity step, ExecutionState state, String phase) {
        wait.setPhase(phase);
        if (state == FAILED && wait.getInvocationId() != null) channel(wait).ifPresent(a -> a.release(wait));
        if (run.getGraphReady() != null && state == QUEUED) run.setGraphReady(true);
        run.setState(state);
        step.setStatus(state);
        step.setReason(state == QUEUED ? null : phase);
        if (run.getGraphReady() != null) {
            // 图等待是独立节点。恢复时确认节点，不让执行器再次派发写请求。
            if (state == QUEUED) {
                step.setStatus(RUNNING);
                step.setStatus(SUCCEEDED);
                step.setOutput(Map.of("text", wait.getInvocationId() == null ? wait.getCorrelation() : "approved"));
            }
            if (wait.getInvocationId() != null) {
                var target = publication(run);
                if (state == QUEUED) {
                    target.setStatus(RUNNING);
                    target.setStatus(SUCCEEDED);
                    target.setReason(null);
                    target.setOutput(Map.of("text", step.getInput().get("text"), "invocationId", wait.getInvocationId().toString()));
                } else {
                    target.setStatus(CANCELLED);
                    target.setReason(phase);
                }
                checkpoints.save(ExecutionJournalImpl.snapshot(run, target));
            }
        }
        checkpoints.save(ExecutionJournalImpl.snapshot(run, step));
    }

    /** 仅列出本人审批并提供目标、风险和绑定摘要。 */
    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> approvals(String status, int limit, int offset) {
        return waits.findByOwnerIdAndInvocationIdIsNotNullAndPhaseOrderById(owners.currentId(), status,
                new OffsetPage(limit, offset)).stream().map(this::view).toList();
    }

    private Map<String, Object> view(TaskWaitEntity wait) {
        var result = new LinkedHashMap<String, Object>();
        result.put("id", wait.getId().toString());
        result.put("version", wait.getVersion());
        result.put("runId", wait.getRunId().toString());
        result.put("invocationId", wait.getInvocationId().toString());
        result.put("operation", wait.getKind());
        result.put("target", wait.getCorrelation());
        result.put("risk", wait.getRisk());
        result.put("payloadHash", wait.getPayloadHash());
        result.put("expiresAt", wait.getExpiresAt());
        result.put("status", wait.getPhase());
        result.put("decision", wait.getDecision());
        result.put("actorId", Objects.toString(wait.getActorId(), null));
        result.put("decidedAt", wait.getDecidedAt());
        result.put("consumedAt", wait.getConsumedAt());
        result.put("grantId", wait.getGrantId().toString());
        return result;
    }

    /** 汇总审批、授权、模拟调用次数和结果，正文只向所属账户展示。 */
    @Override
    @Transactional(readOnly = true)
    public Map<String, Object> audit(long run) {
        var owner = owners.currentId();
        var wait = waits.findByOwnerIdAndRunIdAndInvocationIdIsNotNull(owner, run).orElseThrow();
        var result = view(wait);
        result.put("text", bound(wait, steps.findByOwnerIdAndRunIdOrderById(owner, run)).getInput().get("text"));
        var receipt = receipts.findByInvocationId(wait.getInvocationId());
        result.put("calls", receipt.isPresent() ? 1 : 0);
        result.put("result", receipt.map(MockReceiptEntity::getResult).orElse(null));
        channel(wait).ifPresent(a -> result.putAll(a.receipt(wait)));
        result.put("history", outbox.findByOwnerIdAndCorrelationAndKindStartingWithOrderById(owner,
                Long.toString(run), "WAIT_").stream().map(OutboxEntity::getKind).toList());
        return result;
    }

    /** 每次重连先鉴权，异步轮询仅捕获固定的账户和运行标识。 */
    @Override
    @Transactional(readOnly = true)
    public LongFunction<List<RunUpdate>> stream(long run) {
        var owner = owners.currentId();
        runs.findByOwnerIdAndId(owner, run).orElseThrow();
        return after -> {
            var current = runs.findByOwnerIdAndId(owner, run).orElseThrow();
            var first = outbox.findFirstByOwnerIdAndRunIdOrderByEventNo(owner, run);
            if (first.isEmpty() || after < first.get().getEventNo() - 1 || after > current.getEventNo()) {
                return List.of(new RunUpdate(current.getEventNo(), current.getState().name(), true));
            }
            return outbox.findTop100ByOwnerIdAndRunIdAndEventNoGreaterThanOrderByEventNo(owner, run, after)
                    .stream().map(e -> new RunUpdate(e.getEventNo(), e.getKind(), false)).toList();
        };
    }
}
