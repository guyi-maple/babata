package cc.guyimaple.project.babata.device.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 一台配对设备对应一个不可改绑的实例，启停版本独立于心跳。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "device_connector")
public class DeviceConnectorEntity extends SuperEntity {
    @Column(updatable = false)
    private Long ownerId;
    @Column(updatable = false)
    private Long deviceId;
    private boolean enabled;
    @Version
    private Long version;
}
