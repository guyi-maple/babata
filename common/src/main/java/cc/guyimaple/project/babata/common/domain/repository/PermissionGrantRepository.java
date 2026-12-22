package cc.guyimaple.project.babata.common.domain.repository;

import cc.guyimaple.project.babata.common.domain.entity.PermissionGrantEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 负责资源授权及调用额度的持久化和实体查询。 */
public interface PermissionGrantRepository extends JpaRepository<PermissionGrantEntity, UUID> {

    /** 按所属账户和主键加写锁，串行处理并发变更。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<PermissionGrantEntity> findLockedByOwnerIdAndId(UUID ownerId, UUID id);

    /** 加载指定账户对资源的授权记录。 */
    List<PermissionGrantEntity> findByOwnerIdAndResourceId(UUID ownerId, UUID resourceId);

    /** 按账户读取全部资源授权及调用额度。 */
    List<PermissionGrantEntity> findByOwnerId(UUID ownerId);
}
