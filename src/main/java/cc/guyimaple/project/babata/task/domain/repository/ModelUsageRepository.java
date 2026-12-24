package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.ModelUsageEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** 负责单次模型调用的实际用量的持久化。 */
public interface ModelUsageRepository extends JpaRepository<ModelUsageEntity, Long> {
    /** 在同一尝试中按调用次序定位唯一调用记录。 */
    Optional<ModelUsageEntity> findByOwnerIdAndStepIdAndAttemptNoAndCallNo(
            Long ownerId, Long stepId, int attemptNo, int callNo);
}
