package cc.guyimaple.project.babata.device.domain.repository;

import cc.guyimaple.project.babata.device.domain.entity.DeviceCapabilityEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

/** 查询和保存设备上报的能力。 */
public interface DeviceCapabilityRepository extends JpaRepository<DeviceCapabilityEntity, Long> {
    /** 读取指定设备的声明。 */
    List<DeviceCapabilityEntity> findByOwnerIdAndDeviceId(Long owner, Long device);

    /** 按账户、设备和版本化能力定位设备声明。 */
    Optional<DeviceCapabilityEntity> findByOwnerIdAndDeviceIdAndScope(Long owner, Long device, String scope);

    /** 按账户批量加载能力。 */
    List<DeviceCapabilityEntity> findByOwnerId(Long owner);
}
