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

/** 持久化订阅与可选的单次人工审批，标识在恢复时保持不变。 */
public interface TaskWaitRepository extends JpaRepository<TaskWaitEntity, Long> {
    /** 限定账户与审批标识，串行处理决策。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<TaskWaitEntity> findLockedByOwnerIdAndIdAndKind(Long owner, Long id, String kind);

    /** 审计只引用人工审批，忽略前面已匹配的事件。 */
    Optional<TaskWaitEntity> findByOwnerIdAndRunIdAndKind(Long owner, Long run, String kind);

    /** 读取运行最近一次订阅，兼容多个依次等待的图节点。 */
    Optional<TaskWaitEntity> findFirstByOwnerIdAndRunIdOrderByIdDesc(Long owner, Long run);

    /** 按账户、阶段与游标查询人工审批。 */
    List<TaskWaitEntity> findByOwnerIdAndKindAndPhaseOrderById(
            Long owner, String kind, String phase, Pageable page);

    /** 匹配过期记录和提前到达的信号。派生查询无法跨表匹配并跳过锁定的订阅。 */
    @Query(value = """
            SELECT w.* FROM task_wait w JOIN task_run r ON r.id=w.run_id
            WHERE w.phase IN ('PENDING','SUBSCRIBED')
              AND (w.expires_at <= :now OR r.state='CANCELLED' OR (w.phase='SUBSCRIBED' AND EXISTS (
                  SELECT 1 FROM task_inbox i WHERE i.owner_id=w.owner_id AND i.consumer='wait' AND NOT i.consumed
                    AND i.kind=w.kind AND i.correlation=w.correlation)))
            ORDER BY w.expires_at,w.id LIMIT 1 FOR UPDATE OF w SKIP LOCKED
            """, nativeQuery = true)
    Optional<TaskWaitEntity> ready(@org.springframework.data.repository.query.Param("now") Instant now);

    /** 取消任务时按主键顺序锁定本账户仍在等待的订阅。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<TaskWaitEntity> findLockedByOwnerIdAndRunIdInAndPhaseInOrderById(Long owner, List<Long> ids, List<String> phases);

    /** 批量核对近期运行中的待审批。 */
    List<TaskWaitEntity> findByOwnerIdAndRunIdInAndPhaseIn(Long owner, List<Long> runs, List<String> phases);
}
