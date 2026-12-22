package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/** 按步骤持久化事件订阅和写入审批，标识在恢复时保持不变。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "task_wait")
public class TaskWaitEntity extends SuperEntity {
    private Long ownerId;
    private Long runId;
    private Long stepId;
    private String kind;
    private String correlation;
    private String phase;
    private Instant expiresAt;
    private Long invocationId;
    private Long grantId;
    private String payloadHash;
    private String risk;
    private String decision;
    private Long actorId;
    private Instant decidedAt;
    private Instant consumedAt;
    @Version
    private long version;
}
