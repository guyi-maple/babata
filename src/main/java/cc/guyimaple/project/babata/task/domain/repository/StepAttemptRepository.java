package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.StepAttemptEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** 持久化单次执行尝试。 */
public interface StepAttemptRepository extends JpaRepository<StepAttemptEntity, Long> {
    /** 定位指定步骤的单次尝试，接管和终态提交均只更新对应记录。 */
    Optional<StepAttemptEntity> findByOwnerIdAndStepIdAndAttemptNo(Long ownerId, Long stepId, int attemptNo);

    /** 在账户内按运行和步骤查询单次执行尝试。 */
    List<StepAttemptEntity> findByOwnerIdAndRunIdAndStepIdOrderByAttemptNo(Long ownerId, Long runId, Long stepId);
}
