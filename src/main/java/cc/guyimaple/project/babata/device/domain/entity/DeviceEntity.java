package cc.guyimaple.project.babata.device.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.time.Instant;
import java.util.List;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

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
    // 每次连接重新探测，模型列表首项为设备会话默认值。
    @JdbcTypeCode(SqlTypes.JSON)
    private java.util.Map<String, List<String>> acpModels = java.util.Map.of();
    private Instant lastSeen;
    private boolean revoked;
    // null 表示客户端不支持网站配置，空列表表示允许全部网站。
    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> allowedSites;
    private boolean sitesLocked;
    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> pendingSites;
    private String siteUpdateId;
    private Instant siteSentAt;
    private boolean siteError;
    @Version
    private long version;
}
