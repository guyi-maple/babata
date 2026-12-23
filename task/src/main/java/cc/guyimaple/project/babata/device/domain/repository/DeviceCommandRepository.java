package cc.guyimaple.project.babata.device.domain.repository;

import cc.guyimaple.project.babata.device.domain.entity.DeviceCommandEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

/** 查询和保存绑定调用与运行的设备命令及回执。 */
public interface DeviceCommandRepository extends JpaRepository<DeviceCommandEntity, Long> {
    /** 查找最早可投递或正在恢复的命令。 */
    Optional<DeviceCommandEntity> findFirstByDeviceIdAndStateInOrderById(Long device, Collection<String> states);

    /** 按账户取最近命令。 */
    List<DeviceCommandEntity> findTop100ByOwnerIdOrderByIdDesc(Long owner);

    /** 按运行与账户核对原始命令。 */
    Optional<DeviceCommandEntity> findByOwnerIdAndRunId(Long owner, Long run);

    /** 按主键锁定命令。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<DeviceCommandEntity> findLockedByOwnerIdAndId(Long owner, Long id);

    /** 取出已到期命令。 */
    Optional<DeviceCommandEntity> findFirstByStateInAndDeadlineBeforeOrderByDeadline(Collection<String> states, java.time.Instant now);

    /** 选择一条已解绑设备上的活动命令，离线时也能收尾。 */
    Optional<DeviceCommandEntity> findFirstByStateInAndDeviceRevokedTrueOrderById(Collection<String> states);

    /** 找到任务已取消但设备未回复的命令。 */
    Optional<DeviceCommandEntity> findFirstByStateInAndRunStateOrderById(Collection<String> states,
            cc.guyimaple.project.babata.domain.task.ExecutionState state);
}
