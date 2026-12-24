package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.task.domain.enums.ExecutionState;
import cc.guyimaple.project.babata.common.domain.StepAttempt;
import cc.guyimaple.project.babata.task.domain.entity.CheckpointEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity;
import cc.guyimaple.project.babata.task.domain.entity.ModelUsageEntity;
import cc.guyimaple.project.babata.task.domain.repository.CheckpointRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository;
import cc.guyimaple.project.babata.task.domain.repository.ModelUsageRepository;
import cc.guyimaple.project.babata.task.service.ExecutionJournal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/** 通过运行行锁保护用量累计，检查点和调用记录不依赖模型调用所在的线程。 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.REQUIRES_NEW)
public class ExecutionJournalImpl implements ExecutionJournal {
    private final TaskStepRepository steps;
    private final TaskRunRepository runs;
    private final ModelUsageRepository usages;
    private final CheckpointRepository checkpoints;

    /** 核对步骤执行权和截止时间，按尝试与序号登记唯一调用。 */
    @Override
    public boolean beginCall(StepAttempt a, int call) {
        if (call <= 0) throw new IllegalArgumentException();
        var step = locked(a);
        if (step == null || step.getStatus() != ExecutionState.RUNNING) return false;
        var run = runs.findByOwnerIdAndId(a.ownerId(), a.runId()).orElseThrow();
        if (!run.getDeadline().isAfter(Instant.now())
                || usages.findByOwnerIdAndStepIdAndAttemptNoAndCallNo(
                        a.ownerId(), a.stepId(), a.attemptNo(), call).isPresent()) return false;
        var row = new ModelUsageEntity();
        row.setOwnerId(a.ownerId());
        row.setRunId(a.runId());
        row.setStepId(a.stepId());
        row.setAttemptNo(a.attemptNo());
        row.setCallNo(call);
        usages.save(row);
        return true;
    }

    /** 按框架报告累计真实用量，迟到的回执不能修改结果或重复计数。 */
    @Override
    public void settle(StepAttempt a, int call, long tokens) {
        if (tokens < 0) throw new IllegalArgumentException();
        var run = runs.findLockedByOwnerIdAndId(a.ownerId(), a.runId()).orElseThrow();
        var row = usages.findByOwnerIdAndStepIdAndAttemptNoAndCallNo(
                a.ownerId(), a.stepId(), a.attemptNo(), call).orElseThrow();
        if (!row.getRunId().equals(run.getId())) throw new IllegalArgumentException();
        if (row.getActual() != null) return;
        row.setActual(tokens);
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

    /** 持久化框架序列化状态，与平台运行、步骤与尝试绑定。 */
    @Override
    public void save(StepAttempt a, String key, String state) {
        var step = locked(a);
        if (step == null || step.getStatus() != ExecutionState.RUNNING) throw new IllegalStateException("Lease lost");
        var run = runs.findByOwnerIdAndId(a.ownerId(), a.runId()).orElseThrow();
        var checkpoint = CheckpointEntity.snapshot(run, step);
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
}
