package cc.guyimaple.project.babata.capability.domain.repository.resource;

import cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceCapabilityBindingEntity;
import org.springframework.data.jpa.repository.*;
import java.util.*;

/** 封装资源操作映射的持久化查询。 */
public interface ResourceCapabilityBindingRepository extends JpaRepository<ResourceCapabilityBindingEntity, Long> {
    /** 按资源读取账户下的资源操作映射，保持稳定顺序。 */
    List<ResourceCapabilityBindingEntity> findByOwnerIdAndResourceIdOrderById(Long owner, Long resourceId);

    /** 在当前账户批量读取目录所需的启用记录。 */
    List<ResourceCapabilityBindingEntity> findByOwnerIdAndResourceIdInAndEnabledTrueOrderById(Long owner, Set<Long> ids);
}
