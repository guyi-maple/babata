package cc.guyimaple.project.babata.device.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.time.Instant;

/** 账户设备与独立的认证凭据摘要。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "device")
public class DeviceEntity extends SuperEntity {
    private Long ownerId;
    private String name;
    private String tag = "desktop";
    @lombok.ToString.Exclude
    private String accessHash;
    @lombok.ToString.Exclude
    private String refreshHash;
    private Instant expiresAt;
    private String sessionId;
    private Instant lastSeen;
    private boolean revoked;
    @Version
    private long version;
}
