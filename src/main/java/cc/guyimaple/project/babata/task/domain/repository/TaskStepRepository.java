package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/** 持久化执行步骤、租约与输入输出。 */
public interface TaskStepRepository extends JpaRepository<TaskStepEntity, Long> {
    /**
     * 全局领取一个已到期的 Agent 步骤，同时锁定对应运行。
     * 派生查询无法在跳过锁行的同时用数据库时间递增令牌并返回完整实体。
     * 只检查任务自身的并行上限，避免重启后与尚未到期的租约重叠。
     */
    @Query(value = """
            WITH picked AS (
                SELECT s.id FROM task_step s
                JOIN task_run r ON r.id = s.run_id AND r.owner_id = s.owner_id
                WHERE (s.logical_step_id = 'main' OR r.graph_ready IS NOT NULL)
                  AND (s.executor_ref LIKE 'agent-connector:%' OR s.input->>'kind'='capability'
                    OR (r.version_snapshot->>'kind'='capability' AND r.version_snapshot->>'ref'=s.executor_ref))
                  AND s.due_at <= statement_timestamp()
                  AND s.status = 'QUEUED' AND ((r.graph_ready IS NULL AND r.state = 'QUEUED')
                    OR (r.graph_ready IS NOT NULL AND r.state = 'RUNNING')) AND r.deadline > statement_timestamp()
                  AND NOT EXISTS (SELECT 1 FROM task_step f WHERE f.run_id = r.id AND f.status = 'FAILED'
                      AND (r.version_snapshot->'dynamic' IS NULL OR f.logical_step_id !~ '^v[1-4]_work_'))
                  AND NOT EXISTS (SELECT 1 FROM task_step w WHERE w.run_id=r.id AND w.status='WAITING_EVENT'
                      AND w.reason IN ('RECONCILE','AUTHORIZATION_CHANGED','BUDGET_EXHAUSTED'))
                  AND (SELECT count(*) FROM task_step a JOIN task_run t ON t.id = a.run_id
                       WHERE t.task_id = r.task_id AND a.status IN ('RUNNING','CANCEL_REQUESTED')
                         AND a.lease_until > statement_timestamp())
                      < COALESCE((r.version_snapshot ->> 'maxParallel')::integer, 1)
                  AND NOT EXISTS (SELECT 1 FROM step_dependency d JOIN task_step p ON p.id=d.predecessor_id
                                  WHERE d.step_id=s.id AND p.status <> 'SUCCEEDED')
                ORDER BY s.priority DESC, s.due_at, s.id
                LIMIT 1 FOR UPDATE OF s, r SKIP LOCKED
            )
            UPDATE task_step s SET status = 'RUNNING', lease_owner = :worker,
                lease_until = clock_timestamp() + :seconds * INTERVAL '1 second',
                attempt_no = attempt_no + 1, fence_token = fence_token + 1,
                version = version + 1, update_at = clock_timestamp()
            FROM picked WHERE s.id = picked.id RETURNING s.*
            """, nativeQuery = true)
    Optional<TaskStepEntity> claim(@Param("worker") String worker, @Param("seconds") int seconds);

    /** 跨账户扫描到期等待、失租与超时步骤，必须按数据库时钟同时跳过锁定的运行与步骤。 */
    @Query(value = """
            SELECT s.* FROM task_step s JOIN task_run r ON s.owner_id = r.owner_id AND s.run_id = r.id
            WHERE ((s.status = r.state AND s.logical_step_id = 'main' AND r.graph_ready IS NULL)
                OR (r.graph_ready IS NOT NULL AND (s.executor_ref LIKE 'agent-connector:%' OR s.input->>'kind'='capability')
                    AND r.state IN ('RUNNING','CANCEL_REQUESTED')))
              AND ((s.status IN ('RUNNING','CANCEL_REQUESTED') AND s.lease_until <= statement_timestamp())
               OR (s.status = 'RETRY_WAIT' AND s.due_at <= statement_timestamp())
               OR (s.status IN ('QUEUED','RETRY_WAIT') AND r.deadline <= statement_timestamp()))
            ORDER BY s.due_at, s.id LIMIT 1 FOR UPDATE OF s,r SKIP LOCKED
            """, nativeQuery = true)
    Optional<TaskStepEntity> recoverable();

    /** 以数据库时钟原子校验并续租，派生更新无法同时比较过期时间和返回更新后的实体。 */
    @Query(value = """
            UPDATE task_step SET lease_until = clock_timestamp() + :seconds * INTERVAL '1 second',
                version = version + 1, update_at = clock_timestamp()
            WHERE owner_id = :owner AND run_id = :run AND id = :step AND status = 'RUNNING'
              AND lease_owner = :worker AND fence_token = :token AND lease_until > clock_timestamp()
            RETURNING *
            """, nativeQuery = true)
    Optional<TaskStepEntity> renew(@Param("owner") long owner, @Param("run") long run, @Param("step") long step,
                                   @Param("worker") String worker, @Param("token") long token, @Param("seconds") int seconds);

    /** 使用数据库时钟而非节点本地时间，在模型启动或工具调用前确认租约仍有效。 */
    @Query(value = """
            SELECT s.* FROM task_step s WHERE owner_id = :owner AND run_id = :run AND id = :step
              AND status = 'RUNNING' AND lease_owner = :worker AND fence_token = :token
              AND lease_until > clock_timestamp()
            """, nativeQuery = true)
    Optional<TaskStepEntity> active(@Param("owner") long owner, @Param("run") long run, @Param("step") long step,
                                    @Param("worker") String worker, @Param("token") long token);

    /** 派生查询无法固定跨表加锁顺序。与取消一致先锁运行，再按数据库时钟核对步骤租约。 */
    @Query(value = """
            WITH locked_run AS MATERIALIZED (
                SELECT * FROM task_run WHERE owner_id = :owner AND id = :run FOR UPDATE
            )
            SELECT s.* FROM locked_run r JOIN task_step s ON r.id = s.run_id AND r.owner_id = s.owner_id
            WHERE s.owner_id = :owner AND s.run_id = :run AND s.id = :step
              AND s.lease_owner = :worker AND s.fence_token = :token AND s.lease_until > clock_timestamp()
              AND s.status IN ('RUNNING','CANCEL_REQUESTED') AND s.status = r.state
            FOR UPDATE OF s
            """, nativeQuery = true)
    Optional<TaskStepEntity> lockForCompletion(@Param("owner") long owner, @Param("run") long run,
                                               @Param("step") long step, @Param("worker") String worker,
                                               @Param("token") long token);

    /** 按固定的步骤标识顺序锁定所有分支，用于取消和审批。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<TaskStepEntity> findLockedByOwnerIdAndRunIdOrderById(Long ownerId, Long runId);

    /** 只读取指定计划中的逻辑步骤，供运行状态接口返回已确认的输出。 */
    Optional<TaskStepEntity> findByOwnerIdAndRunIdAndPlanVersionAndLogicalStepId(
            Long ownerId, Long runId, long planVersion, String logicalStepId);

    /** 在账户内按运行查询执行步骤、租约与输入输出。 */
    List<TaskStepEntity> findByOwnerIdAndRunIdOrderById(Long ownerId, Long runId);

    /** 按账户确认任务进度附件对应的原始步骤。 */
    Optional<TaskStepEntity> findByOwnerIdAndId(Long ownerId, Long id);

    /** 批量锁定同一授权的运行关联记录，按主键排序。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    java.util.List<TaskStepEntity> findLockedByOwnerIdAndRunIdInOrderById(Long owner, java.util.List<Long> ids);

}
