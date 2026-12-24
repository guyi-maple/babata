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

/** 映射 task_step 表，保存执行步骤、租约与输入输出。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "task_step")
public class TaskStepEntity extends SuperEntity {
    private Long ownerId;
    private String reason;
    private String partialText;
    private Long runId;
    private String logicalStepId;
    private long planVersion;
    private String executorRef;

    @Enumerated(EnumType.STRING)
    private ExecutionState status;
    // 首次入队由数据库生成时间，与领取查询共用时钟。重试、轮询仍可更新到期时间。
    @Column(insertable = false)
    private Instant dueAt;
    private int priority;
    private String leaseOwner;
    private Instant leaseUntil;
    private long fenceToken;
    private int attemptNo;

    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> input;

    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> output;

    @Version
    private long version;

    /** 新记录直接初始化，后续变更必须经过状态机，重复写入保持原状态。 */
    public void setStatus(ExecutionState next) {
        if (status != next) status = status == null ? next : status.transitionTo(next);
    }
}
