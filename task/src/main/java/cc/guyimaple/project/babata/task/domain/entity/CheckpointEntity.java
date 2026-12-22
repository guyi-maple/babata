package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/** 映射 checkpoint 表，保存运行检查点与框架状态引用。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "checkpoint")
public class CheckpointEntity extends SuperEntity {
    private Long ownerId;
    private String frameworkState;
    private String inputRef;
    private String outputRef;
    private String reason;
    private long planVersion = 1;
    // 空值表示本次运行未设置 Token 总额限制。
    private Long tokenBudget;
    private long reservedTokens;
    private long usedTokens;
    private Long runId;
    private Long stepId;
    private Integer attemptNo;
    private String frameworkKey;
    private String payloadRef;
    private Instant committedAt;
}
