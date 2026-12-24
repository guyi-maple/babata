package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.babata.device.domain.entity.DeviceConnectorEntity;
import cc.guyimaple.project.babata.device.domain.entity.DeviceEntity;
import cc.guyimaple.project.babata.device.domain.repository.DeviceConnectorRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.time.Clock;
import java.util.*;
import java.util.stream.Collectors;

/** 统一设备在线判定和连接器版本检查，避免普通工具与 ACP 使用不同规则。 */
@Component
@RequiredArgsConstructor
class DeviceAccess {
    private final DeviceConnectorRepository connectors;
    private final Clock clock;
    @Value("${babata.devices.offline:45}") private int offline = 45;

    boolean online(DeviceEntity d) {
        return !d.isRevoked() && d.getSessionId() != null && d.getExpiresAt().isAfter(clock.instant())
                && d.getLastSeen().plusSeconds(offline).isAfter(clock.instant());
    }

    Map<Long, DeviceConnectorEntity> instances(long owner) {
        return connectors.findByOwnerId(owner).stream()
                .collect(Collectors.toMap(DeviceConnectorEntity::getDeviceId, c -> c));
    }

    Optional<DeviceConnectorEntity> enabled(long owner, long device) {
        return connectors.findByOwnerIdAndDeviceId(owner, device).filter(DeviceConnectorEntity::isEnabled);
    }

    boolean current(DeviceBinding binding) {
        // 停用后再启用也不能恢复旧回调。
        return enabled(binding.owner(), binding.device())
                .filter(c -> c.getVersion() == binding.version()).isPresent();
    }
}
