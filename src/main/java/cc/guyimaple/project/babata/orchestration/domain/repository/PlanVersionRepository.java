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
    /** 按发布指针关联，只取当前正文，避免批量加载所有历史图。 */
    @org.springframework.data.jpa.repository.Query("""
            select v from PlanVersionEntity v, PlanDefinitionEntity d
            where v.ownerId = :owner and d.ownerId = :owner and d.id = v.definitionId and v.revision = d.published
            """)
    java.util.List<PlanVersionEntity> currentVersions(@org.springframework.data.repository.query.Param("owner") Long owner);

}
