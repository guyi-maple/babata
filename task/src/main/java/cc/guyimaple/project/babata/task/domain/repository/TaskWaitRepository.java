package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.TaskWaitEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** 持久化订阅与可选的单次写入审批，标识在恢复时保持不变。 */
public interface TaskWaitRepository extends JpaRepository<TaskWaitEntity, Long> {
    /** 限定账户与审批标识，串行处理决策。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<TaskWaitEntity> findLockedByOwnerIdAndIdAndInvocationIdIsNotNull(Long owner, Long id);

    /** 取消与决策按相同顺序锁定订阅和步骤。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<TaskWaitEntity> findLockedByOwnerIdAndRunIdAndPhaseIn(Long owner, Long run, List<String> phases);

    /** 审计只引用写审批，忽略前面已匹配的事件。 */
    Optional<TaskWaitEntity> findByOwnerIdAndRunIdAndInvocationIdIsNotNull(Long owner, Long run);

    /** 读取运行最近一次订阅，兼容多个依次等待的图节点。 */
    Optional<TaskWaitEntity> findFirstByOwnerIdAndRunIdOrderByIdDesc(Long owner, Long run);

    /** 按账户、阶段与游标查询写操作审批。 */
    List<TaskWaitEntity> findByOwnerIdAndInvocationIdIsNotNullAndPhaseOrderById(
            Long owner, String phase, Pageable page);

    /** 匹配提前到达的信号和已投递命令。派生查询无法跨表匹配并跳过其他实例锁定的订阅。 */
    @Query(value = """
            SELECT w.* FROM task_wait w JOIN task_run r ON r.id=w.run_id
            WHERE w.phase IN ('PENDING','SUBSCRIBED','APPROVED','ACCEPTED','RECONCILE')
              AND (w.expires_at <= :now OR r.state='CANCELLED' OR EXISTS (
                  SELECT 1 FROM task_inbox i WHERE i.owner_id=w.owner_id AND i.consumer='wait' AND NOT i.consumed
                    AND i.kind=CASE WHEN w.phase='SUBSCRIBED' THEN w.kind ELSE 'WAIT_'||w.phase END
                    AND i.correlation=CASE WHEN w.phase='SUBSCRIBED' THEN w.correlation ELSE w.run_id::text END
                    AND w.phase <> 'PENDING'))
            ORDER BY w.expires_at,w.id LIMIT 1 FOR UPDATE OF w SKIP LOCKED
            """, nativeQuery = true)
    Optional<TaskWaitEntity> ready(@org.springframework.data.repository.query.Param("now") Instant now);
    /** 批量锁定同一授权的运行关联记录，按主键排序。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    java.util.List<TaskWaitEntity> findLockedByOwnerIdAndRunIdInAndPhaseInOrderById(Long owner, java.util.List<Long> ids, java.util.List<String> phases);


    /** 批量核对近期运行中的待审批和未决对账项。 */
    List<TaskWaitEntity> findByOwnerIdAndRunIdInAndPhaseIn(Long owner, List<Long> runs, List<String> phases);
}
