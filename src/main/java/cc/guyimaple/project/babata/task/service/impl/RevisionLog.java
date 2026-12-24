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
class RevisionLog {
    private final cc.guyimaple.project.babata.task.domain.repository.TaskTriggerRepository triggers;
    private final TaskRevisionRepository history;

    void record(TaskEntity task) {
        task.setTriggerVersion(task.getTriggerVersion() + 1);
        var row = new TaskRevisionEntity();
        row.setOwnerId(task.getOwnerId());
        row.setTaskId(task.getId());
        row.setRevision(task.getTriggerVersion());
        row.setSnapshot(Map.of("objective", task.getObjective(), "state", task.getState().name(),
                "policy", new HashMap<>(task.getPolicySnapshot())));
        history.save(row);
    }

    void disableManual(TaskEntity task) {
        triggers.findByOwnerIdAndTaskIdAndType(task.getOwnerId(),task.getId(),"MANUAL")
                .ifPresent(timer -> timer.setEnabled(false));
    }
}
