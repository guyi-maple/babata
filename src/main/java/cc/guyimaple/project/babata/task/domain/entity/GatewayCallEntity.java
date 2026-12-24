package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.time.Instant;

/** 保存操作幂等键、确认参数、外部回执和待对账状态，避免请求重放再次投递。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "gateway_call")
public class GatewayCallEntity extends SuperEntity {
    private Long ownerId;
    private String operationKey;
    private String ref;
    private String binding;
    private long revision;
    private String digest;
    @lombok.ToString.Exclude
    private String payload;
    private String status;
    private Instant deadline;
    private Instant decidedAt;
    private String externalId;
    private Long runId;
    @lombok.ToString.Exclude
    private String result;
    private String reason;

    private Long principalId;
    private Long resourceId;
    private Long capabilityDefinitionId;
    private Long resourceRevision;
    private String traceId;
    private Long durationMs;
    private String errorCode;
}
