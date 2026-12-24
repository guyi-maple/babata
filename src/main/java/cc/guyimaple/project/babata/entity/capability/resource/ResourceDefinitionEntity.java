package cc.guyimaple.project.babata.entity.capability.resource;

import cc.guyimaple.project.babata.entity.common.AuditListener;
import cc.guyimaple.project.babata.entity.common.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 保存不可变资源类型版本及归属账户。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "resource_definition")
public class ResourceDefinitionEntity extends SuperEntity {
    private Long ownerId;
    private String typeKey;
    private int versionNo;
    @JdbcTypeCode(SqlTypes.JSON)
    @lombok.ToString.Exclude
    private String configSchema;
    @JdbcTypeCode(SqlTypes.JSON)
    @lombok.ToString.Exclude
    private String allowedDrivers;
    private String state;
}
