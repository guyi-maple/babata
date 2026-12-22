package cc.guyimaple.project.babata.orchestration.domain.repository;

import cc.guyimaple.project.babata.orchestration.domain.entity.PlanVersionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** 访问发布后不可修改的编排定义。 */
public interface PlanVersionRepository extends JpaRepository<PlanVersionEntity, Long> {
    /** 按账户读取指定定义的发布版本。 */
    Optional<PlanVersionEntity> findByOwnerIdAndDefinitionIdAndRevision(Long owner, Long definition, int revision);

    /** 读取账户内不可变的发布快照。 */
    Optional<PlanVersionEntity> findByOwnerIdAndId(Long owner, Long id);
}
