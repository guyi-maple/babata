package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.task.domain.enums.ExecutionState;
import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/** 映射 step_attempt 表，保存单次执行尝试。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "step_attempt")
public class StepAttemptEntity extends SuperEntity {
    private Long ownerId;
    private Long runId;
    private Long stepId;
    private int attemptNo;
    private Instant startedAt;
    private Instant endedAt;

    @Enumerated(EnumType.STRING)
    private ExecutionState status;
    private String error;

    @Version
    private long version;

    /** 新记录直接初始化，后续变更必须经过状态机，重复写入保持原状态。 */
    public void setStatus(ExecutionState next) {
        if (status != next) status = status == null ? next : status.transitionTo(next);
    }
}
