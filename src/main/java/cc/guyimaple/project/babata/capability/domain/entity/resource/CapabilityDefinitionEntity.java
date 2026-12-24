package cc.guyimaple.project.babata.capability.domain.entity.resource;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 保存不可变能力契约版本及归属账户。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "capability_definition")
public class CapabilityDefinitionEntity extends SuperEntity {
    private Long ownerId;
    private String capabilityKey;
    private int versionNo;
    private String description;
    @JdbcTypeCode(SqlTypes.JSON)
    @lombok.ToString.Exclude
    private String inputSchema;
    @JdbcTypeCode(SqlTypes.JSON)
    @lombok.ToString.Exclude
    private String outputSchema;
    private String effect;
    private String risk;
    private String state;
}
