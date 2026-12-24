package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.GatewayPublicationEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import java.util.*;

/** 按账户隔离网关发布与配额。 */
public interface GatewayPublicationRepository extends JpaRepository<GatewayPublicationEntity, Long> {

    /** 批量读取当前账户的网关发布记录。 */
    List<GatewayPublicationEntity> findByOwnerId(Long owner);

    /** 串行化发布、停用和额度扣减。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<GatewayPublicationEntity> findLockedByOwnerIdAndRef(Long owner, String ref);
    /** 在设备出队和后台运行时复核原始授权。 */
    Optional<GatewayPublicationEntity> findByOwnerIdAndRef(Long owner, String ref);

}
