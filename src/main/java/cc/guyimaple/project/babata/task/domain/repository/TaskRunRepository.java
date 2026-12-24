package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.enums.ExecutionState;
import cc.guyimaple.project.babata.task.domain.entity.TaskRunEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.Set;

/** 负责 task_run 表的账户隔离查询。 */
public interface TaskRunRepository extends JpaRepository<TaskRunEntity, Long> {
    /** 派生查询无法跳过其他实例持有的行锁，按更新时间只领取一个待推进的运行。 */
    @org.springframework.data.jpa.repository.Query(value = """
            SELECT * FROM task_run WHERE graph_ready AND state IN ('QUEUED','RUNNING','CANCEL_REQUESTED')
            ORDER BY update_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<TaskRunEntity> nextGraph();

    /** 按任务读取当前账户运行，时间相同时按标识稳定排序。 */
    java.util.List<TaskRunEntity> findByOwnerIdAndTaskIdOrderByCreateAtDescIdDesc(
            Long owner, Long taskId, org.springframework.data.domain.Pageable page);

    /** 按任务和触发键查找已提交的运行，供重复请求重放。 */
    Optional<TaskRunEntity> findByOwnerIdAndTaskIdAndTriggerKey(Long ownerId, Long taskId, String triggerKey);

    /** 检查同一任务是否仍有非终态运行，默认禁止重入。 */
    Optional<TaskRunEntity> findFirstByOwnerIdAndTaskIdAndStateNotIn(Long ownerId, Long taskId, Set<ExecutionState> terminal);

    /** 对同一运行的预算结算串行加锁，避免并发扣减丢失。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<TaskRunEntity> findLockedByOwnerIdAndId(Long ownerId, Long id);

    /** 仅返回归属当前账户的指定记录。 */
    Optional<TaskRunEntity> findByOwnerIdAndId(Long ownerId, Long id);
    /** 批量锁定同一授权的运行关联记录，按主键排序。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    java.util.List<TaskRunEntity> findLockedByOwnerIdAndIdInOrderById(Long owner, java.util.List<Long> ids);


    /** 一次加载需要协作取消的全部非终态运行。 */
    java.util.List<TaskRunEntity> findByOwnerIdAndTaskIdAndStateNotIn(Long owner, Long task, Set<ExecutionState> terminal);
}
