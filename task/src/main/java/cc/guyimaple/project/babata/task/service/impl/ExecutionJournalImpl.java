package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.domain.task.ExecutionState;
import cc.guyimaple.project.babata.domain.task.StepAttempt;
import cc.guyimaple.project.babata.task.domain.entity.*;
import cc.guyimaple.project.babata.task.domain.repository.*;
import cc.guyimaple.project.babata.task.service.ExecutionJournal;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/** 通过运行行锁隔离预算竞争，检查点和预留不依赖模型调用所在的线程。 */
@RequiredArgsConstructor
@Transactional(propagation = Propagation.REQUIRES_NEW)
public class ExecutionJournalImpl implements ExecutionJournal {
    private final TaskStepRepository steps;
    private final TaskRunRepository runs;
    private final UsageReservationRepository reservations;
    private final CheckpointRepository checkpoints;

    /** 串行检查当前尝试和可用余额，只有成功提交预留才允许发起请求。 */
    @Override
    public boolean reserve(StepAttempt a, int call, long tokens) {
        if (tokens <= 0 || call <= 0) throw new IllegalArgumentException();
        var step = locked(a);
        if (step == null || step.getStatus() != ExecutionState.RUNNING) return false;
        var run = runs.findByOwnerIdAndId(a.ownerId(), a.runId()).orElseThrow();
        // 无上限时仍按轮次预留和结算，保留租约、截止时间与重复请求检查。
        var budget = run.getTokenBudget();
        if (!run.getDeadline().isAfter(Instant.now())
                || (budget != null && tokens > budget - run.getUsedTokens() - run.getReservedTokens())
                || reservations.findByOwnerIdAndStepIdAndAttemptNoAndCallNo(
                        a.ownerId(), a.stepId(), a.attemptNo(), call).isPresent()) return false;
        var row = new UsageReservationEntity();
        row.setOwnerId(a.ownerId());
        row.setRunId(a.runId());
        row.setStepId(a.stepId());
        row.setAttemptNo(a.attemptNo());
        row.setCallNo(call);
        row.setReserved(tokens);
        reservations.save(row);
        run.setReservedTokens(Math.addExact(run.getReservedTokens(), tokens));
        return true;
    }

    /** 迟到的真实账单仍应结算原预留，但不能修改执行结果或重复扣费。 */
    @Override
    public void settle(StepAttempt a, int call, long tokens) {
        if (tokens < 0) throw new IllegalArgumentException();
        var run = runs.findLockedByOwnerIdAndId(a.ownerId(), a.runId()).orElseThrow();
        var row = reservations.findByOwnerIdAndStepIdAndAttemptNoAndCallNo(
                a.ownerId(), a.stepId(), a.attemptNo(), call).orElseThrow();
        if (!row.getRunId().equals(run.getId())) throw new IllegalArgumentException();
        if (row.getActual() != null) return;
        row.setActual(tokens);
        run.setReservedTokens(run.getReservedTokens() - row.getReserved());
        run.setUsedTokens(Math.addExact(run.getUsedTokens(), tokens));
    }

    /** 对比持有者、隔离令牌及尝试次数，避免旧线程写入新一轮进度。 */
    @Override
    public void progress(StepAttempt a, String text) {
        var step = locked(a);
        if (step != null && step.getStatus() == ExecutionState.RUNNING) step.setPartialText(text);
    }

    private TaskStepEntity locked(StepAttempt a) {
        return steps.lockForCompletion(a.ownerId(), a.runId(), a.stepId(), a.workerId(), a.fenceToken())
                .filter(step -> step.getAttemptNo() == a.attemptNo()).orElse(null);
    }

    /** 持久化框架序列化状态，与平台运行、步骤、尝试和当前预算绑定。 */
    @Override
    public void save(StepAttempt a, String key, String state) {
        var step = locked(a);
        if (step == null || step.getStatus() != ExecutionState.RUNNING) throw new IllegalStateException("Lease lost");
        var run = runs.findByOwnerIdAndId(a.ownerId(), a.runId()).orElseThrow();
        var checkpoint = snapshot(run, step);
        checkpoint.setFrameworkKey(key);
        checkpoint.setFrameworkState(state);
        checkpoints.save(checkpoint);
    }

    /** 仅加载该步骤最后成功保存的工具轮次，未保存时从固定输入开始。 */
    @Override
    public String restore(StepAttempt a) {
        return checkpoints.findFirstByOwnerIdAndRunIdAndStepIdAndFrameworkStateIsNotNullOrderByIdDesc(
                a.ownerId(), a.runId(), a.stepId()).map(CheckpointEntity::getFrameworkState).orElse(null);
    }

    /** 记录图节点和单步任务共用的输入输出引用及预算位置。 */
    public static CheckpointEntity snapshot(TaskRunEntity run, TaskStepEntity step) {
        var row = new CheckpointEntity();
        row.setOwnerId(run.getOwnerId());
        row.setRunId(run.getId());
        row.setStepId(step.getId());
        row.setPlanVersion(run.getPlanVersion());
        if (step.getAttemptNo() > 0) row.setAttemptNo(step.getAttemptNo());
        String ref = "step:" + step.getId();
        row.setInputRef(ref + ":input");
        if (step.getOutput() != null) row.setOutputRef(ref + ":output");
        else if (step.getPartialText() != null) row.setOutputRef(ref + ":partial");
        row.setPayloadRef(row.getOutputRef() == null ? row.getInputRef() : row.getOutputRef());
        row.setReason(step.getReason());
        row.setTokenBudget(run.getTokenBudget());
        row.setReservedTokens(run.getReservedTokens());
        row.setUsedTokens(run.getUsedTokens());
        row.setCommittedAt(Instant.now());
        return row;
    }
}
