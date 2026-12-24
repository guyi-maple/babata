package cc.guyimaple.project.babata.repository.task;

import cc.guyimaple.project.babata.entity.task.UsageReservationEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** 负责单次模型调用的额度预留与结算的持久化。 */
public interface UsageReservationRepository extends JpaRepository<UsageReservationEntity, Long> {
    /** 在同一尝试中按调用次序定位唯一预留。 */
    Optional<UsageReservationEntity> findByOwnerIdAndStepIdAndAttemptNoAndCallNo(
            Long ownerId, Long stepId, int attemptNo, int callNo);
}
