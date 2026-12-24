package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.task.domain.entity.CheckpointEntity;
import cc.guyimaple.project.babata.task.domain.repository.CheckpointRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository;
import cc.guyimaple.project.babata.task.service.TaskRunService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 通过持久运行状态机提交取消请求。 */
@Service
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
        cancelAll(ownerId,java.util.List.of(runId));
    }

    /** 按等待、运行、步骤顺序分批加锁，避免逐个运行加载关联。 */
    @Override
    @Transactional
    public void cancelAll(long owner, java.util.List<Long> ids) {
        if (ids.isEmpty()) return;
        var waiting = waits.findLockedByOwnerIdAndRunIdInAndPhaseInOrderById(owner,ids,
                java.util.List.of("SUBSCRIBED", "PENDING", "APPROVED", "ACCEPTED", "RECONCILE", "DEVICE", "FLOWGRAM"))
                .stream().collect(java.util.stream.Collectors.groupingBy(w -> w.getRunId()));
        var targets = runs.findLockedByOwnerIdAndIdInOrderById(owner,ids);
        if (targets.size()!=ids.size()) throw new java.util.NoSuchElementException();
        var children = steps.findLockedByOwnerIdAndRunIdInOrderById(owner,ids).stream()
                .collect(java.util.stream.Collectors.groupingBy(s -> s.getRunId()));
        for (var run : targets) {
            cancelLocked(run,waiting.getOrDefault(run.getId(),java.util.List.of()),
                    children.getOrDefault(run.getId(),java.util.List.of()));
        }
    }

    private void cancelLocked(cc.guyimaple.project.babata.task.domain.entity.TaskRunEntity run,
                              java.util.List<cc.guyimaple.project.babata.task.domain.entity.TaskWaitEntity> waiting,
                              java.util.List<cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity> locked) {
        // 重复取消或已结束时不产生新的状态变更。
        var next = run.getState().requestCancellation();
        if (next == run.getState()) return;
        if (run.getState() == cc.guyimaple.project.babata.task.domain.enums.ExecutionState.WAITING_USER
                || run.getState() == cc.guyimaple.project.babata.task.domain.enums.ExecutionState.WAITING_EVENT) {
            waiting.forEach(w -> {
                // 已派发的操作可能在取消后到达，只保留对账入口，禁止再次派发。
                w.setPhase(java.util.Set.of("ACCEPTED","RECONCILE").contains(w.getPhase())
                        ? "CANCELLED_PENDING" : "CANCELLED");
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
