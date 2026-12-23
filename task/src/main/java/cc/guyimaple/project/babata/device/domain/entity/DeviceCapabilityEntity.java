package cc.guyimaple.project.babata.device.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 本地声明及用户批准的浏览器能力。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "device_capability")
public class DeviceCapabilityEntity extends SuperEntity {
    private Long ownerId;
    private Long deviceId;
    private String scope = "browser.recruitment.mock@1";
    private boolean declared;
    private Long grantId;
}
