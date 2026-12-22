package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.domain.task.ExecutionState;
import cc.guyimaple.project.babata.task.domain.entity.TaskRunEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.Set;

/** 负责 task_run 表的账户隔离查询。 */
public interface TaskRunRepository extends JpaRepository<TaskRunEntity, Long> {
    /** 按任务和触发键查找已提交的运行，供重复请求重放。 */
    Optional<TaskRunEntity> findByOwnerIdAndTaskIdAndTriggerKey(Long ownerId, Long taskId, String triggerKey);

    /** 检查同一任务是否仍有非终态运行，默认禁止重入。 */
    Optional<TaskRunEntity> findFirstByOwnerIdAndTaskIdAndStateNotIn(Long ownerId, Long taskId, Set<ExecutionState> terminal);

    /** 对同一运行的预算结算串行加锁，避免并发扣减丢失。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<TaskRunEntity> findLockedByOwnerIdAndId(Long ownerId, Long id);

    /** 仅返回归属当前账户的指定记录。 */
    Optional<TaskRunEntity> findByOwnerIdAndId(Long ownerId, Long id);
}
