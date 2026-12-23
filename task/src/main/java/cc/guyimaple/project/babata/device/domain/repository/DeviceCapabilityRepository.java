package cc.guyimaple.project.babata.device.domain.repository;

import cc.guyimaple.project.babata.device.domain.entity.DeviceCapabilityEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

/** 查询和保存本地声明及用户批准的浏览器能力。 */
public interface DeviceCapabilityRepository extends JpaRepository<DeviceCapabilityEntity, Long> {
    /** 读取指定设备的声明。 */
    Optional<DeviceCapabilityEntity> findByOwnerIdAndDeviceId(Long owner, Long device);

    /** 按账户批量加载能力。 */
    List<DeviceCapabilityEntity> findByOwnerId(Long owner);
}
