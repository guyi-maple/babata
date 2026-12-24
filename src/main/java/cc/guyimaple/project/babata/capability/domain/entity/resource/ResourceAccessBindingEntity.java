package cc.guyimaple.project.babata.capability.domain.entity.resource;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 保存资源访问入口及归属账户。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "resource_access_binding")
public class ResourceAccessBindingEntity extends SuperEntity {
    private Long ownerId;
    private Long resourceId;
    private String mode;
    private String driverKey;
    @JdbcTypeCode(SqlTypes.JSON)
    @lombok.ToString.Exclude
    private String endpoint;
    private String credentialRef;
    private boolean enabled;
    @Version
    private long revision;
}
