package cc.guyimaple.project.babata.capability.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 映射 capability_invocation 表，保存幂等调用的输入和结果。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "capability_invocation")
public class CapabilityInvocationEntity extends SuperEntity {
    private Long ownerId;

    private Long capabilityId;

    private Long grantId;

    private String idempotencyKey;

    @JdbcTypeCode(SqlTypes.JSON)
    private String input;

    @JdbcTypeCode(SqlTypes.JSON)
    private String output;
}
