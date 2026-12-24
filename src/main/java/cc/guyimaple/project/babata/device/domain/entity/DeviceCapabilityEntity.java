package cc.guyimaple.project.babata.device.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 本地声明的设备能力。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "device_capability")
public class DeviceCapabilityEntity extends SuperEntity {
    private Long ownerId;
    private Long deviceId;
    private String scope;
    private String readDescription;
    // 撤下再上报时使已确认的旧能力绑定失效。
    @Version
    private long generation;
    private boolean declared;
}
