package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.CheckpointEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** 持久化运行检查点与框架状态引用。 */
public interface CheckpointRepository extends JpaRepository<CheckpointEntity, Long> {
    /** 查询同一逻辑步骤最近一次已确认的工具轮次，跳过纯平台检查点。 */
    Optional<CheckpointEntity> findFirstByOwnerIdAndRunIdAndStepIdAndFrameworkStateIsNotNullOrderByIdDesc(
            Long ownerId, Long runId, Long stepId);

    /** 在账户内按运行和步骤查询运行检查点与框架状态引用。 */
    Optional<CheckpointEntity> findFirstByOwnerIdAndRunIdAndStepIdOrderByCommittedAtDescIdDesc(Long ownerId, Long runId, Long stepId);
}
