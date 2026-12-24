package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.TaskTriggerEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** 持久化任务触发策略。 */
public interface TaskTriggerRepository extends JpaRepository<TaskTriggerEntity, Long> {
    /** 领取最早到期的定时器，跨实例串行推进触发时间。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<TaskTriggerEntity> findFirstByEnabledTrueAndNextFireAtLessThanEqualOrderByNextFireAtAscId(java.time.Instant now);

    /** 暂停或恢复时只锁定有下一次触发时刻的定时器，已消费的单次触发器不会再次启用。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<TaskTriggerEntity> findLockedByOwnerIdAndTaskIdAndNextFireAtIsNotNull(Long owner, Long task);

    /** 暂停与恢复时沿用定时调度的加锁顺序。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<TaskTriggerEntity> findLockedByOwnerIdAndTaskIdAndType(Long owner, Long task, String type);

    /** 在账户内按任务和类型查询任务触发策略。 */
    Optional<TaskTriggerEntity> findByOwnerIdAndTaskIdAndType(Long ownerId, Long taskId, String type);
}
