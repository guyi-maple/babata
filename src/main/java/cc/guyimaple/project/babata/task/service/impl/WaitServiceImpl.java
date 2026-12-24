package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.task.domain.enums.ExecutionState;
import cc.guyimaple.project.babata.task.web.response.RunUpdate;
import cc.guyimaple.project.babata.task.domain.entity.CheckpointEntity;
import cc.guyimaple.project.babata.task.domain.entity.InboxEntity;
import cc.guyimaple.project.babata.task.domain.entity.OutboxEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskRunEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskWaitEntity;
import cc.guyimaple.project.babata.common.exception.TaskConflict;
import cc.guyimaple.project.babata.common.pagination.OffsetPage;
import cc.guyimaple.project.babata.task.domain.repository.CheckpointRepository;
import cc.guyimaple.project.babata.task.domain.repository.InboxRepository;
import cc.guyimaple.project.babata.task.domain.repository.OutboxRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskWaitRepository;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.service.RunControl;
import cc.guyimaple.project.babata.task.service.WaitService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.*;
import java.util.function.LongFunction;

import static cc.guyimaple.project.babata.task.domain.enums.ExecutionState.*;

/** 协调单步任务和工作流的事件订阅与人工审批。 */
@Service
@RequiredArgsConstructor
@Transactional
public class WaitServiceImpl implements WaitService, RunControl {
    private final Clock clock;
    private final OwnerContext owners;
    private final OutboxRepository outbox;
    private final InboxRepository inbox;
    private final TaskWaitRepository waits;
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;
    private final CheckpointRepository checkpoints;

    /** 为已保存的步骤登记事件订阅或冻结待审批内容。 */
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
            // 人工审批仅确认本次运行的内容，不代替能力网关的执行授权。
            wait.setKind("REVIEW");
            wait.setCorrelation((String) policy.get("target"));
            wait.setPhase("PENDING");
            wait.setPayloadHash(hash(wait, step));
        } else {
            if (run.getGraphReady() != null) policy = step.getInput();
            wait.setKind((String) policy.get("waitType"));
            wait.setCorrelation((String) policy.get("correlation"));
            wait.setPhase("SUBSCRIBED");
        }
        step.setReason(wait.getPhase());
        waits.save(wait);
    }

    private String hash(TaskWaitEntity wait, TaskStepEntity step) {
        try {
            // 固定字段顺序，以字节长度分隔，保留正文空白和 Unicode 原值。
            var digest = MessageDigest.getInstance("SHA-256");
            for (var value : List.of(wait.getOwnerId(), wait.getRunId(), step.getId(),
                    wait.getKind(), wait.getCorrelation(), step.getInput().get("text"),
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

    /** 行锁串行化审批，并复核步骤原文和归属，拒绝后直接结束本次运行。 */
    @Override
    public void decide(long id, long version, String hash, boolean approved) {
        var owner = owners.currentId();
        var wait = waits.findLockedByOwnerIdAndIdAndKind(owner, id, "REVIEW").orElseThrow();
        if (wait.getVersion() != version || !"PENDING".equals(wait.getPhase())
                || !wait.getPayloadHash().equals(hash)) throw new TaskConflict();
        var step = lock(wait);
        var run = runs.findByOwnerIdAndId(owner, wait.getRunId()).orElseThrow();
        var now = clock.instant();
        if (run.getState() != WAITING_USER || !now.isBefore(wait.getExpiresAt())
                || !hash.equals(hash(wait, step))) throw new TaskConflict();
        wait.setActorId(owner);
        wait.setDecidedAt(now);
        wait.setDecision(approved ? "APPROVED" : "REJECTED");
        if (approved) wait.setConsumedAt(now);
        move(wait, run, step, approved ? QUEUED : FAILED, approved ? "CONFIRMED" : "REJECTED");
    }

    private TaskStepEntity lock(TaskWaitEntity wait) {
        return bound(wait, steps.findLockedByOwnerIdAndRunIdOrderById(wait.getOwnerId(), wait.getRunId()));
    }

    private TaskStepEntity bound(TaskWaitEntity wait, List<TaskStepEntity> rows) {
        return rows.stream()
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
        }
        return true;
    }

    private void move(TaskWaitEntity wait, TaskRunEntity run, TaskStepEntity step, ExecutionState state, String phase) {
        wait.setPhase(phase);
        if (run.getGraphReady() != null && state == QUEUED) run.setGraphReady(true);
        run.setState(state);
        step.setStatus(state);
        step.setReason(state == QUEUED ? null : phase);
        if (run.getGraphReady() != null && state == QUEUED) {
            // 图等待是独立节点，确认后直接交付原文或事件结果。
            step.setStatus(RUNNING);
            step.setStatus(SUCCEEDED);
            var text = "REVIEW".equals(wait.getKind()) ? step.getInput().get("text")
                    : step.getInput().getOrDefault("confirmedOutput", wait.getCorrelation());
            step.setOutput(Map.of("text", text));
        }
        checkpoints.save(CheckpointEntity.snapshot(run, step));
    }

    /** 仅列出本人的审批目标和内容摘要。 */
    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> approvals(String status, int limit, int offset) {
        return waits.findByOwnerIdAndKindAndPhaseOrderById(owners.currentId(), "REVIEW", status,
                new OffsetPage(limit, offset)).stream().map(this::view).toList();
    }

    private Map<String, Object> view(TaskWaitEntity wait) {
        var result = new LinkedHashMap<String, Object>();
        result.put("id", wait.getId().toString());
        result.put("version", wait.getVersion());
        result.put("runId", wait.getRunId().toString());
        result.put("operation", wait.getKind());
        result.put("target", wait.getCorrelation());
        result.put("payloadHash", wait.getPayloadHash());
        result.put("expiresAt", wait.getExpiresAt());
        result.put("status", wait.getPhase());
        result.put("decision", wait.getDecision());
        result.put("actorId", Objects.toString(wait.getActorId(), null));
        result.put("decidedAt", wait.getDecidedAt());
        result.put("consumedAt", wait.getConsumedAt());
        return result;
    }

    /** 按账户返回本次审批的原文、决定及状态历史。 */
    @Override
    @Transactional(readOnly = true)
    public Map<String, Object> audit(long run) {
        var owner = owners.currentId();
        var wait = waits.findByOwnerIdAndRunIdAndKind(owner, run, "REVIEW").orElseThrow();
        var result = view(wait);
        result.put("text", bound(wait, steps.findByOwnerIdAndRunIdOrderById(owner, run)).getInput().get("text"));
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
