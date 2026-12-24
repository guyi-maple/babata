package cc.guyimaple.project.babata.orchestration.domain.repository;

import cc.guyimaple.project.babata.orchestration.domain.entity.PlanDefinitionEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;

/** 访问账户内可修订的工作流或团队草稿。 */
public interface PlanDefinitionRepository extends JpaRepository<PlanDefinitionEntity, Long> {
    /** 按账户和类型锁定草稿，串行发布和启动。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<PlanDefinitionEntity> findLockedByOwnerIdAndKindAndId(Long owner, String kind, Long id);

    /** 稳定分页列出账户内定义。 */
    List<PlanDefinitionEntity> findByOwnerIdAndKindOrderById(Long owner, String kind, Pageable page);
    /** 查找本人任务唯一对应的工作流，锁住发布指针直到完成绑定。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<PlanDefinitionEntity> findLockedByOwnerIdAndKindAndTaskId(Long owner, String kind, Long task);

    /** 批量读取当前账户已发布的团队和工作流。 */
    List<PlanDefinitionEntity> findByOwnerIdAndPublishedGreaterThan(Long owner, int revision);

}
