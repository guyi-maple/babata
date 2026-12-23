package cc.guyimaple.project.babata.device.domain.repository;

import cc.guyimaple.project.babata.device.domain.entity.RecruitmentPlanEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

/** 查询和保存模拟招聘任务的定时策略与每日额度。 */
public interface RecruitmentPlanRepository extends JpaRepository<RecruitmentPlanEntity, Long> {
    /** 按账户读取全部模拟计划。 */
    List<RecruitmentPlanEntity> findByOwnerIdOrderByIdDesc(Long owner);

    /** 按任务串行处理触发与额度。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<RecruitmentPlanEntity> findLockedByOwnerIdAndTaskId(Long owner, Long task);

    /** 领取一个到期任务。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<RecruitmentPlanEntity> findFirstByStoppedFalseAndNextAtLessThanEqualOrderByNextAt(java.time.Instant now);
}
