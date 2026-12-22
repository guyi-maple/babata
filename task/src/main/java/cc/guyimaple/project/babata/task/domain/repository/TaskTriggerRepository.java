package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.TaskTriggerEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** 持久化任务触发策略。 */
public interface TaskTriggerRepository extends JpaRepository<TaskTriggerEntity, Long> {
    /** 在账户内按任务和类型查询任务触发策略。 */
    Optional<TaskTriggerEntity> findByOwnerIdAndTaskIdAndType(Long ownerId, Long taskId, String type);
}
