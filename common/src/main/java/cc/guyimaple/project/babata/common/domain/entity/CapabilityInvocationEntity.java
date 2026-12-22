package cc.guyimaple.project.babata.common.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** 映射 capability_invocation 表，保存幂等调用的输入和结果。 */
@Getter
@Setter
@Entity
@Table(name = "capability_invocation")
public class CapabilityInvocationEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    private UUID ownerId;

    private UUID capabilityId;

    private UUID grantId;

    private String idempotencyKey;

    @JdbcTypeCode(SqlTypes.JSON)
    private String input;

    @JdbcTypeCode(SqlTypes.JSON)
    private String output;

    @CreationTimestamp
    private Instant createdAt;

    @UpdateTimestamp
    private Instant updatedAt;
}
