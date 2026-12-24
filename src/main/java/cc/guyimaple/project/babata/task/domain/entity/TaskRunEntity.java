package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.task.domain.enums.ExecutionState;
import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Map;

/** 映射 task_run 表，通过乐观锁保护状态与版本快照。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "task_run")
public class TaskRunEntity extends SuperEntity {
    @Column(insertable = false, updatable = false)
    private long eventNo;
    private Long ownerId;
    // 空值表示本次运行未设置 Token 总额限制。
    private Long tokenBudget;
    private long reservedTokens;
    private long usedTokens;
    private Long taskId;
    // 单步任务为空，编排任务仅在需要推进图时置真。
    private Boolean graphReady;
    private String triggerKey;
    private String requestHash;
    private Instant deadline;
    private long planVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> versionSnapshot;

    @Enumerated(EnumType.STRING)
    private ExecutionState state;

    @Version
    private long version;

    /** 新记录直接初始化，后续变更必须经过状态机，重复写入保持原状态。 */
    public void setState(ExecutionState next) {
        if (state != next) state = state == null ? next : state.transitionTo(next);
    }
}
