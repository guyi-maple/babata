package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.SchedulerGateEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** 负责跨实例领取互斥行的持久化。 */
public interface SchedulerGateRepository extends JpaRepository<SchedulerGateEntity, Long> {
    /** 先锁定固定行再读取活跃租约，保证其他领取事务可见上次提交。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<SchedulerGateEntity> findLockedById(Long id);
}
