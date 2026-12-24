package cc.guyimaple.project.babata.capability.domain.repository.resource;

import cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceAccessBindingEntity;
import org.springframework.data.jpa.repository.*;
import java.util.*;

/** 封装资源访问入口的持久化查询。 */
public interface ResourceAccessBindingRepository extends JpaRepository<ResourceAccessBindingEntity, Long> {
    /** 按资源读取账户下的资源访问入口，保持稳定顺序。 */
    List<ResourceAccessBindingEntity> findByOwnerIdAndResourceIdOrderById(Long owner, Long resourceId);

    /** 在当前账户批量读取目录所需的启用记录。 */
    List<ResourceAccessBindingEntity> findByOwnerIdAndResourceIdInAndEnabledTrue(Long owner, Set<Long> ids);
}
