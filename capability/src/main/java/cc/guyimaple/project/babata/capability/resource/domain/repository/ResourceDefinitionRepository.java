package cc.guyimaple.project.babata.capability.resource.domain.repository;

import cc.guyimaple.project.babata.capability.resource.domain.entity.ResourceDefinitionEntity;
import org.springframework.data.jpa.repository.*;
import java.util.*;

/** 封装不可变资源类型版本的持久化查询。 */
public interface ResourceDefinitionRepository extends JpaRepository<ResourceDefinitionEntity, Long>, JpaSpecificationExecutor<ResourceDefinitionEntity> {
    /** 在当前账户内按编号读取不可变资源类型版本。 */
    Optional<ResourceDefinitionEntity> findByOwnerIdAndId(Long owner, Long id);
}
