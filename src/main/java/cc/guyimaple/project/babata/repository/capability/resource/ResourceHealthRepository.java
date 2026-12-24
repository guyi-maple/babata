package cc.guyimaple.project.babata.repository.capability.resource;

import cc.guyimaple.project.babata.entity.capability.resource.ResourceHealthEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

/** 管理各执行位置隔离的探测结果。 */
public interface ResourceHealthRepository extends JpaRepository<ResourceHealthEntity, Long> {
    /** 按账户、实例和执行位置查询最近一次探测。 */
    Optional<ResourceHealthEntity> findByOwnerIdAndResourceIdAndExecutorId(Long owner, Long resource, String executor);
}
