package cc.guyimaple.project.babata.device.domain.repository;

import cc.guyimaple.project.babata.device.domain.entity.DeviceConnectorEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

/** 按账户读取设备连接器的授权状态和版本。 */
public interface DeviceConnectorRepository extends JpaRepository<DeviceConnectorEntity, Long> {
    /** 批量读取账户下的实例，供列表和工具发现使用。 */
    List<DeviceConnectorEntity> findByOwnerId(Long owner);

    /** 在账户内解析固定设备的连接器。 */
    Optional<DeviceConnectorEntity> findByOwnerIdAndDeviceId(Long owner, Long device);
}
