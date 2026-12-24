package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.task.domain.entity.TaskEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskRevisionEntity;
import cc.guyimaple.project.babata.task.domain.repository.TaskRevisionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.util.HashMap;
import java.util.Map;

/** 在持有任务锁的事务内追加版本快照。 */
@Component
@RequiredArgsConstructor
public class RevisionLog implements cc.guyimaple.project.babata.task.service.TaskRevisions {
    private final cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository runs;
    private final cc.guyimaple.project.babata.task.domain.repository.TaskTriggerRepository triggers;
    private final TaskRevisionRepository history;

    /** 可能自动收尾的入口与轮询器保持一致，先锁定时器再锁任务。 */
    public void lockTimer(long owner, long id) {
        triggers.findLockedByOwnerIdAndTaskIdAndNextFireAtIsNotNull(owner,id);
    }

    void record(TaskEntity task) {
        task.setTriggerVersion(task.getTriggerVersion() + 1);
        var row = new TaskRevisionEntity();
        row.setOwnerId(task.getOwnerId());
        row.setTaskId(task.getId());
        row.setRevision(task.getTriggerVersion());
        row.setSnapshot(Map.of("objective", task.getObjective(), "state", task.getState().name(),
                "spec", TaskSpec.snapshot(task), "policy", new HashMap<>(task.getPolicySnapshot())));
        history.save(row);
    }

    /** 在任务锁内按累计运行数收尾，最后一轮使用原快照并继续交付。 */
    public void finishIfDue(TaskEntity task) {
        if (!(TaskSpec.requirements(task.getPolicySnapshot()).get("stop") instanceof Map<?,?> stop)
                || !(stop.get("maxRuns") instanceof Number limit)) return;
        // 定位第 N 条记录，避免全量加载运行及模型快照。
        if (runs.findByOwnerIdAndTaskIdOrderByCreateAtDescIdDesc(task.getOwnerId(), task.getId(),
                org.springframework.data.domain.PageRequest.of(limit.intValue()-1, 1)).isEmpty()) return;
        task.setState(cc.guyimaple.project.babata.task.domain.enums.TaskState.COMPLETED);
        disableManual(task);
        triggers.findByOwnerIdAndTaskIdAndType(task.getOwnerId(), task.getId(), "AT".equals(task.getPolicySnapshot().get("type")) ? "AT" : "CRON")
                .ifPresent(timer -> timer.setEnabled(false));
        record(task);
    }

    void disableManual(TaskEntity task) {
        triggers.findByOwnerIdAndTaskIdAndType(task.getOwnerId(),task.getId(),"MANUAL")
                .ifPresent(timer -> timer.setEnabled(false));
    }

    /** 按规格合并已确认的执行要求，避免将停止条件传给模型。 */
    public String text(TaskEntity task) {
        return TaskSpec.text(task.getPolicySnapshot());
    }

    /** 复制当前策略并补全目标、执行器和规格版本。 */
    public Map<String,Object> snapshot(TaskEntity task) {
        return TaskSpec.snapshot(task);
    }
}
