package cc.guyimaple.project.babata.device.domain.repository;

import cc.guyimaple.project.babata.device.domain.entity.DeviceEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

/** 查询和保存账户设备与独立的认证凭据摘要。 */
public interface DeviceRepository extends JpaRepository<DeviceEntity, Long> {
    /** 按账户查找设备并读取当前认证连接。 */
    Optional<DeviceEntity> findByOwnerIdAndId(Long owner, Long id);

    /** 锁定当前账户设备。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<DeviceEntity> findLockedByOwnerIdAndId(Long owner, Long id);

    /** 按设备编号串行检查会话。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<DeviceEntity> findLockedById(Long id);

    /** 按刷新凭据摘要锁定有效设备。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<DeviceEntity> findLockedByRefreshHash(String hash);

    /** 按账户列出已配对设备。 */
    List<DeviceEntity> findByOwnerIdOrderById(Long owner);
}
