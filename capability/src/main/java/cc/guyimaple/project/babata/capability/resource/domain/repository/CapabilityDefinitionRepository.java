package cc.guyimaple.project.babata.capability.resource.domain.repository;

import cc.guyimaple.project.babata.capability.resource.domain.entity.CapabilityDefinitionEntity;
import org.springframework.data.jpa.repository.*;
import java.util.*;

/** 封装不可变能力契约版本的持久化查询。 */
public interface CapabilityDefinitionRepository extends JpaRepository<CapabilityDefinitionEntity, Long>, JpaSpecificationExecutor<CapabilityDefinitionEntity> {
    /** 在当前账户内按编号读取不可变能力契约版本。 */
    Optional<CapabilityDefinitionEntity> findByOwnerIdAndId(Long owner, Long id);

    /** 一次加载所有操作引用的账户内契约。 */
    List<CapabilityDefinitionEntity> findByOwnerIdAndIdIn(Long owner, Set<Long> ids);
}
