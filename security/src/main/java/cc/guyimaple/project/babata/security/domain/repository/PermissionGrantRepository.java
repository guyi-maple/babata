package cc.guyimaple.project.babata.security.domain.repository;

import cc.guyimaple.project.babata.security.domain.entity.PermissionGrantEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.List;
import java.util.Optional;

/** 负责资源授权及调用额度的持久化和实体查询。 */
public interface PermissionGrantRepository extends JpaRepository<PermissionGrantEntity, Long> {

    /** 按所属账户和主键加写锁，串行处理并发变更。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<PermissionGrantEntity> findLockedByOwnerIdAndId(Long ownerId, Long id);

    /** 加载指定账户对资源的授权记录。 */
    List<PermissionGrantEntity> findByOwnerIdAndResourceId(Long ownerId, Long resourceId);

    /** 按账户读取全部资源授权及调用额度。 */
    List<PermissionGrantEntity> findByOwnerId(Long ownerId);

    /** 按固定顺序批量锁定运行涉及的本地授权，避免嵌套团队逐条查库。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<PermissionGrantEntity> findLockedByOwnerIdAndIdInOrderById(Long owner, java.util.Collection<Long> ids);
}
