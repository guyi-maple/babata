package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.task.domain.repository.CheckpointRepository;
import cc.guyimaple.project.babata.domain.task.service.TaskRunService;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;

/** 通过持久运行状态机提交取消请求。 */
@RequiredArgsConstructor
public class TaskRunServiceImpl implements TaskRunService {
    private final cc.guyimaple.project.babata.task.domain.repository.TaskWaitRepository waits;
    private final CheckpointRepository checkpoints;
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;

    /** 在同一事务内按账户读取并迁移，提交时由乐观锁阻止覆盖并发结果。 */
    @Override
    @Transactional
    public void cancel(long ownerId, long runId) {
        // 与领取和结果提交保持相同的加锁顺序，读取最新运行状态后再决定取消方式。
        var wait = waits.findLockedByOwnerIdAndRunId(ownerId, runId);
        var locked = steps.findLockedByOwnerIdAndRunIdOrderById(ownerId, runId);
        var run = runs.findByOwnerIdAndId(ownerId, runId).orElseThrow();
        // 重复取消或已结束时不产生新的状态变更。
        var next = run.getState().requestCancellation();
        if (next == run.getState()) return;
        if (run.getState() == cc.guyimaple.project.babata.domain.task.ExecutionState.WAITING_USER
                || run.getState() == cc.guyimaple.project.babata.domain.task.ExecutionState.WAITING_EVENT) {
            wait.ifPresent(w -> w.setPhase("CANCELLED"));
        }
        run.setState(next);
        // 同一事务取消尚未领取的步骤，避免已取消运行仍有可执行工作。
        for (var step : locked) {
            step.setStatus(step.getStatus().requestCancellation());
            step.setReason(next.name());
            checkpoints.save(ExecutionJournalImpl.snapshot(run, step));
        }
    }
}
