package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.task.domain.enums.TaskState;
import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.Map;

/** 映射 task 表，通过乐观锁保护状态与版本快照。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "task")
public class TaskEntity extends SuperEntity {
    private Long ownerId;
    private String objective;
    private String executorRef;
    private long triggerVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> policySnapshot;

    @Enumerated(EnumType.STRING)
    private TaskState state;

    @Version
    private long version;

    /** 仅允许状态机规定的启用、暂停、结束和归档操作。 */
    public void setState(TaskState next) {
        if (state != next) state = state == null ? next : state.transitionTo(next);
    }
}
