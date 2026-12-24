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
     * 已持有调度门锁，使用同一快照核对全局、用户、模型和任务的活跃数量。
     */
    @Query(value = """
            WITH active AS MATERIALIZED (
                SELECT s.owner_id, r.task_id, COALESCE(s.input #>> '{model,modelConnectorId}', s.input #>> '{model,profileId}',
                        r.version_snapshot #>> '{model,modelConnectorId}', r.version_snapshot #>> '{model,profileId}') AS model
                FROM task_step s JOIN task_run r ON r.id = s.run_id
                WHERE (s.status IN ('RUNNING','CANCEL_REQUESTED') OR s.lease_owner = 'flowgram')
                  AND s.lease_until > statement_timestamp()
            ), picked AS (
                SELECT s.id FROM task_step s
                JOIN task_run r ON r.id = s.run_id AND r.owner_id = s.owner_id
                WHERE (s.logical_step_id = 'main' OR r.graph_ready IS NOT NULL)
                  AND (s.executor_ref LIKE 'agent:%' OR s.executor_ref LIKE 'agent-connector:%' OR s.input->>'kind'='capability'
                    OR (r.version_snapshot->>'kind'='capability' AND r.version_snapshot->>'ref'=s.executor_ref))
                  AND s.due_at <= statement_timestamp()
                  AND s.status = 'QUEUED' AND ((r.graph_ready IS NULL AND r.state = 'QUEUED')
                    OR (r.graph_ready IS NOT NULL AND r.state = 'RUNNING')) AND r.deadline > statement_timestamp()
                  AND NOT EXISTS (SELECT 1 FROM task_step f WHERE f.run_id = r.id AND f.status = 'FAILED'
                      AND (r.version_snapshot->'dynamic' IS NULL OR f.logical_step_id !~ '^v[1-4]_work_'))
                  AND NOT EXISTS (SELECT 1 FROM task_step w WHERE w.run_id=r.id AND w.status='WAITING_EVENT'
                      AND w.reason IN ('RECONCILE','AUTHORIZATION_CHANGED','BUDGET_EXHAUSTED'))
                  AND (SELECT count(*) FROM active) < :globalLimit
                  AND (SELECT count(*) FROM active a WHERE a.owner_id = s.owner_id) < :ownerLimit
                  AND (SELECT count(*) FROM active a WHERE a.model = (COALESCE(s.input #>> '{model,modelConnectorId}', s.input #>> '{model,profileId}',
                        r.version_snapshot #>> '{model,modelConnectorId}', r.version_snapshot #>> '{model,profileId}'))) < :modelLimit
                  AND (SELECT count(*) FROM active a WHERE a.task_id = r.task_id)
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
    Optional<TaskStepEntity> claim(@Param("worker") String worker, @Param("seconds") int seconds,
                                   @Param("globalLimit") int globalLimit, @Param("ownerLimit") int ownerLimit,
                                   @Param("modelLimit") int modelLimit);

    /** 跨账户扫描到期等待、失租与超时步骤，必须按数据库时钟同时跳过锁定的运行与步骤。 */
    @Query(value = """
            SELECT s.* FROM task_step s JOIN task_run r ON s.owner_id = r.owner_id AND s.run_id = r.id
            WHERE ((s.status = r.state AND s.logical_step_id = 'main' AND r.graph_ready IS NULL)
                OR (r.graph_ready IS NOT NULL AND (s.executor_ref LIKE 'agent:%' OR s.executor_ref LIKE 'agent-connector:%' OR s.input->>'kind'='capability')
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

    /** 按账户确认创作资产对应的原始步骤。 */
    Optional<TaskStepEntity> findByOwnerIdAndId(Long ownerId, Long id);

    /** 派生查询无法同时跳过被其他实例锁定的运行和步骤，按到期时间领取一条创作回执。 */
    @Query(value = """
            SELECT s.* FROM task_run r JOIN task_step s ON s.run_id=r.id AND s.owner_id=r.owner_id
            WHERE s.status='WAITING_EVENT' AND s.executor_ref IN (:refs) AND s.due_at<=statement_timestamp()
              AND r.state IN ('RUNNING','WAITING_EVENT')
            ORDER BY s.due_at,s.id LIMIT 1 FOR UPDATE OF r,s SKIP LOCKED
            """, nativeQuery = true)
    Optional<TaskStepEntity> nextRender(@Param("refs") java.util.Set<String> refs);

    /** 在调度门锁内读取未过期的执行租约，用于核对全局及账户并发。 */
    List<TaskStepEntity> findByLeaseUntilAfter(java.time.Instant now);

    /** 按到期时间定位已批准的外部任务及待送达的取消命令，领取时再按运行加锁复核。 */
    Optional<TaskStepEntity> findFirstByExecutorRefAndReasonInAndDueAtLessThanEqualOrderByDueAtAscIdAsc(
            String executor, List<String> reasons, java.time.Instant now);
    /** 批量锁定同一授权的运行关联记录，按主键排序。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    java.util.List<TaskStepEntity> findLockedByOwnerIdAndRunIdInOrderById(Long owner, java.util.List<Long> ids);

}
