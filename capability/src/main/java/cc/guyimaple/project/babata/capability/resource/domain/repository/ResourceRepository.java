package cc.guyimaple.project.babata.capability.resource.domain.repository;

import cc.guyimaple.project.babata.capability.resource.domain.entity.ResourceEntity;
import org.springframework.data.jpa.repository.*;
import java.util.*;

/** 封装账户资源实例的持久化查询。 */
public interface ResourceRepository extends JpaRepository<ResourceEntity, Long>, JpaSpecificationExecutor<ResourceEntity> {
    /** 在当前账户内按编号读取账户资源实例。 */
    Optional<ResourceEntity> findByOwnerIdAndId(Long owner, Long id);

    /** 回写探测前锁定父记录，防止与入口变更或其他探测交错。 */
    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<ResourceEntity> findLockedByOwnerIdAndIdAndRevision(Long owner, Long id, long revision);

    /** 投递前检查冻结版本及启用状态是否仍然有效。 */
    Optional<ResourceEntity> findByOwnerIdAndIdAndRevisionAndState(Long owner, Long id, long revision, String state);

    /** 在当前账户批量读取目录所需的启用记录。 */
    List<ResourceEntity> findByOwnerIdAndStateOrderById(Long owner, String state);
}
