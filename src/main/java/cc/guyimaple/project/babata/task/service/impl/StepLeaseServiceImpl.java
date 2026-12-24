package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.task.domain.enums.ExecutionState;
import cc.guyimaple.project.babata.common.domain.StepAttempt;
import cc.guyimaple.project.babata.task.domain.StepOutcome;
import cc.guyimaple.project.babata.task.domain.dto.SchedulerLimits;
import cc.guyimaple.project.babata.task.domain.entity.CheckpointEntity;
import cc.guyimaple.project.babata.task.domain.entity.StepAttemptEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskRunEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity;
import cc.guyimaple.project.babata.capability.provider.BuiltinTool;
import cc.guyimaple.project.babata.task.domain.repository.CheckpointRepository;
import cc.guyimaple.project.babata.task.domain.repository.SchedulerGateRepository;
import cc.guyimaple.project.babata.task.domain.repository.StepAttemptRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository;
import cc.guyimaple.project.babata.task.service.StepLeaseService;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static cc.guyimaple.project.babata.task.domain.enums.ExecutionState.*;

/** 以 PostgreSQL 租约为准协调多个实例，不在持锁期间执行模型或工具。 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.REQUIRES_NEW)
public class StepLeaseServiceImpl implements StepLeaseService {
    private final List<cc.guyimaple.project.babata.task.service.LocalApproval> approvals;
    private final SchedulerLimits limits;
    private final SchedulerGateRepository gate;
    private final EntityManager entities;
    private final CheckpointRepository checkpoints;
    private final TaskStepRepository steps;
    private final TaskRunRepository runs;
    private final StepAttemptRepository attempts;

    /** 在单个领取事务中回收一条到期记录并按可用并发额度分配下一步。 */
    @Override
    public Optional<StepAttempt> claim(String worker, int seconds) {
        if (worker == null || worker.isBlank() || seconds < 1) throw new IllegalArgumentException();
        // 跨实例串行化容量判定和分配，锁仅保留到本次领取事务提交。
        gate.findLockedById(1L).orElseThrow();
        steps.recoverable().ifPresent(this::recover);
        return steps.claim(worker, seconds, limits.global(), limits.owner(), limits.model()).map(step -> {
            var owner = step.getOwnerId();
            var run = runs.findByOwnerIdAndId(owner, step.getRunId()).orElseThrow();
            var started = step.getLeaseUntil().minusSeconds(seconds);
            step.setReason(null);
            run.setState(RUNNING);
            var row = new StepAttemptEntity();
            row.setOwnerId(owner);
            row.setRunId(run.getId());
            row.setStepId(step.getId());
            row.setAttemptNo(step.getAttemptNo());
            row.setStartedAt(started);
            row.setStatus(RUNNING);
            attempts.save(row);
            checkpoints.save(CheckpointEntity.snapshot(run, step));
            String key = "step:" + step.getId();
            return new StepAttempt(owner, run.getId(), step.getId(), step.getAttemptNo(), step.getFenceToken(),
                    worker, step.getExecutorRef(), key + ":input", key, run.getDeadline());
        });
    }

    private void recover(TaskStepEntity step) {
        var run = runs.findByOwnerIdAndId(step.getOwnerId(), step.getRunId()).orElseThrow();
        var state = step.getStatus();
        if (state == RUNNING || state == CANCEL_REQUESTED) {
            var prior = attempts.findByOwnerIdAndStepIdAndAttemptNo(step.getOwnerId(),
                    step.getId(), step.getAttemptNo()).orElseThrow();
            if (state == CANCEL_REQUESTED) {
                prior.setStatus(CANCEL_REQUESTED);
                prior.setStatus(CANCELLED);
                move(run, step, CANCELLED, "CANCELLED");
            } else {
                prior.setStatus(FAILED);
                prior.setError("LEASE_EXPIRED");
                if (!safe(run, step)) {
                    move(run, step, WAITING_EVENT, "RECONCILE");
                } else if (step.getAttemptNo() >= limits.maxAttempts()) {
                    move(run, step, FAILED, "LEASE_EXPIRED");
                } else {
                    move(run, step, RETRY_WAIT, "LEASE_EXPIRED");
                }
            }
            prior.setEndedAt(Instant.now());
            step.setLeaseOwner(null);
            step.setLeaseUntil(null);
        }
        if (step.getStatus() == RETRY_WAIT || step.getStatus() == QUEUED) {
            if (!run.getDeadline().isAfter(Instant.now())) move(run, step, FAILED, "DEADLINE_EXCEEDED");
            else move(run, step, QUEUED, null);
        }
        checkpoints.save(CheckpointEntity.snapshot(run, step));
        // 原生领取语句可能立即选中这一步，清除旧托管对象以读到递增后的令牌。
        entities.flush();
        entities.clear();
    }

    private boolean safe(TaskRunEntity run, TaskStepEntity step) {
        // 本地工具可能已经产生外部效果。即便团队未声明其他能力，也不能自动重放。
        var snapshot = run.getGraphReady() == null ? run.getVersionSnapshot() : step.getInput();
        // 网关使用步骤级持久操作键，失租后可安全查找原调用。
        if ("capability".equals(snapshot.get("kind"))) return true;
        if (snapshot.get("model") instanceof Map<?, ?> model && Boolean.TRUE.equals(model.get("localAcp")))
            return false;
        return run.getVersionSnapshot().get("capabilityRefs") instanceof List<?> refs
                && refs.stream().allMatch(ref -> ref instanceof String name && BuiltinTool.isDefault(name)
                        || approvals.stream().anyMatch(a -> a.ref().equals(ref) && a.replaySafe()));
    }

    private static void move(TaskRunEntity run, TaskStepEntity step, ExecutionState target, String reason) {
        step.setStatus(target);
        // 分支重试和结束不能直接结束整张图，由推进器汇总所有分支。
        if (run.getGraphReady() == null) run.setState(target);
        else run.setGraphReady(true);
        step.setReason(reason);
    }

    private boolean retry(TaskRunEntity run, TaskStepEntity step, String reason, Instant now) {
        if (reason == null || !Set.of("NETWORK", "TIMEOUT", "THROTTLED").contains(reason)
                || !safe(run, step) || step.getAttemptNo() >= limits.maxAttempts()) return false;
        // 在指数退避上限的后半区间随机取值，下一次不得跨越原始截止时间。
        long ceiling = Math.min(60000L, 1000L << Math.min(step.getAttemptNo() - 1, 6));
        var due = now.plusMillis(ThreadLocalRandom.current().nextLong(ceiling / 2, ceiling + 1));
        if (!due.isBefore(run.getDeadline())) return false;
        step.setDueAt(due);
        return true;
    }

    /** 续租不能复活过期令牌，也不能延长运行的总截止时间。 */
    @Override
    public boolean renew(StepAttempt a, int seconds) {
        if (seconds < 1) throw new IllegalArgumentException();
        return a.deadline().isAfter(Instant.now()) && steps.renew(a.ownerId(), a.runId(), a.stepId(),
                a.workerId(), a.fenceToken(), seconds).isPresent();
    }

    /** 在独立事务中读取最新状态，避免复用解析模型时缓存的实体。 */
    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public boolean active(StepAttempt a) {
        return a.deadline().isAfter(Instant.now()) && steps.active(a.ownerId(), a.runId(), a.stepId(),
                a.workerId(), a.fenceToken()).isPresent();
    }

    /** 只有持有有效令牌的线程可提交，已请求取消的运行不再采纳成功结果。 */
    @Override
    public boolean finish(StepAttempt a, StepOutcome outcome) {
        var locked = steps.lockForCompletion(a.ownerId(), a.runId(), a.stepId(), a.workerId(), a.fenceToken());
        if (locked.isEmpty() || locked.get().getAttemptNo() != a.attemptNo()) return false;
        var step = locked.get();
        var run = runs.findByOwnerIdAndId(a.ownerId(), a.runId()).orElseThrow();
        var row = attempts.findByOwnerIdAndStepIdAndAttemptNo(a.ownerId(), a.stepId(), a.attemptNo()).orElseThrow();
        var now = Instant.now();
        ExecutionState state = outcome.state();
        if (step.getStatus() == CANCEL_REQUESTED) {
            row.setStatus(CANCEL_REQUESTED);
            state = CANCELLED;
        } else if (!now.isBefore(run.getDeadline())) {
            state = FAILED;
            row.setError("DEADLINE_EXCEEDED");
        } else if (state == FAILED) {
            row.setError(outcome.reason());
            // 已接收的异步操作释放线程，下一次领取只能读原回执。
            if (("RECEIPT_PENDING".equals(outcome.reason()) || outcome.reason()!=null && outcome.reason().startsWith("APPROVE_"))
                    && "capability".equals((run.getGraphReady()==null ? run.getVersionSnapshot() : step.getInput()).get("kind"))) {
                step.setDueAt(now.plusSeconds(2));
                state = RETRY_WAIT;
            } else if ("UNKNOWN_EFFECT".equals(outcome.reason()) || run.getGraphReady()!=null
                    && ("BUDGET_EXHAUSTED".equals(outcome.reason()) || "AUTHORIZATION_CHANGED".equals(outcome.reason())))
                state = WAITING_EVENT;
            else if (retry(run, step, outcome.reason(), now)) state = RETRY_WAIT;
        } else {
            step.setOutput(output(outcome));
            step.setPartialText(null);
        }
        row.setEndedAt(now);
        // 本次尝试已经结束，等待重试的是步骤本身。
        row.setStatus(state == RETRY_WAIT || state == WAITING_EVENT ? FAILED : state);
        String reason = state == CANCELLED ? "CANCELLED" : "UNKNOWN_EFFECT".equals(row.getError()) ? "RECONCILE" : row.getError();
        move(run, step, state, reason);
        step.setLeaseOwner(null);
        step.setLeaseUntil(null);
        checkpoints.save(CheckpointEntity.snapshot(run, step));
        return true;
    }

    private Map<String, Object> output(StepOutcome outcome) {
        var result = new HashMap<String, Object>();
        result.put("text", outcome.text());
        if (outcome.usage() != null) {
            result.put("promptTokens", outcome.usage().promptTokens());
            result.put("completionTokens", outcome.usage().completionTokens());
            result.put("totalTokens", outcome.usage().totalTokens());
        }
        return result;
    }
}
