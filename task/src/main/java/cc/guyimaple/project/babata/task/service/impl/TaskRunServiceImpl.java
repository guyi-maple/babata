package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.task.domain.entity.CheckpointEntity;
import cc.guyimaple.project.babata.task.domain.repository.CheckpointRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository;
import cc.guyimaple.project.babata.task.service.TaskRunService;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;

/** 通过持久运行状态机提交取消请求。 */
@RequiredArgsConstructor
public class TaskRunServiceImpl implements TaskRunService {
    private final cc.guyimaple.project.babata.task.domain.repository.TaskWaitRepository waits;
    private final java.util.List<cc.guyimaple.project.babata.task.service.ExternalApproval> channels;
    private final CheckpointRepository checkpoints;
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;

    /** 在同一事务内按账户读取并迁移，提交时由乐观锁阻止覆盖并发结果。 */
    @Override
    @Transactional
    public void cancel(long ownerId, long runId) {
        // 与领取和结果提交保持相同的加锁顺序，读取最新运行状态后再决定取消方式。
        var wait = waits.findLockedByOwnerIdAndRunIdAndPhaseIn(ownerId, runId,
                java.util.List.of("SUBSCRIBED", "PENDING", "APPROVED", "ACCEPTED", "RECONCILE", "DEVICE", "FLOWGRAM"));
        // 图推进可能插入新节点，锁定运行后再枚举所有分支。
        var run = runs.findLockedByOwnerIdAndId(ownerId, runId).orElseThrow();
        var locked = steps.findLockedByOwnerIdAndRunIdOrderById(ownerId, runId);
        // 重复取消或已结束时不产生新的状态变更。
        var next = run.getState().requestCancellation();
        if (next == run.getState()) return;
        if (run.getState() == cc.guyimaple.project.babata.domain.task.ExecutionState.WAITING_USER
                || run.getState() == cc.guyimaple.project.babata.domain.task.ExecutionState.WAITING_EVENT) {
            wait.ifPresent(w -> {
                w.setPhase("CANCELLED");
                if (w.getInvocationId() != null && w.getConsumedAt() == null) {
                    channels.stream().filter(a -> a.supports(w.getKind())).forEach(a -> a.release(w));
                }
            });
        }
        run.setState(next);
        if (run.getGraphReady() != null) run.setGraphReady(true);
        // 同一事务取消尚未领取的步骤，避免已取消运行仍有可执行工作。
        for (var step : locked) {
            if (step.getStatus().requestCancellation() == step.getStatus()) continue;
            step.setStatus(step.getStatus().requestCancellation());
            step.setReason(next.name());
            checkpoints.save(CheckpointEntity.snapshot(run, step));
        }
    }
}
