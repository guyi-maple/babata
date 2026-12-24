package cc.guyimaple.project.babata.capability.resource.domain.repository;

import cc.guyimaple.project.babata.capability.resource.domain.entity.ResourceHealthEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

/** 管理各执行位置隔离的探测结果。 */
public interface ResourceHealthRepository extends JpaRepository<ResourceHealthEntity, Long> {
    /** 按账户、实例和执行位置查询最近一次探测。 */
    Optional<ResourceHealthEntity> findByOwnerIdAndResourceIdAndExecutorId(Long owner, Long resource, String executor);
}
