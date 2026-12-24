package cc.guyimaple.project.babata.entity.capability.resource;

import cc.guyimaple.project.babata.entity.common.AuditListener;
import cc.guyimaple.project.babata.entity.common.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 保存账户资源实例及归属账户。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "resource")
public class ResourceEntity extends SuperEntity {
    private Long ownerId;
    private String name;
    private Long definitionId;
    @JdbcTypeCode(SqlTypes.JSON)
    @lombok.ToString.Exclude
    private String labels;
    @JdbcTypeCode(SqlTypes.JSON)
    @lombok.ToString.Exclude
    private String config;
    private String state;
    @Version
    private long revision;
}
