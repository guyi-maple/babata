package cc.guyimaple.project.babata.entity.task;

import cc.guyimaple.project.babata.entity.common.AuditListener;
import cc.guyimaple.project.babata.entity.common.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/** 映射 task_trigger 表，保存任务触发策略。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "task_trigger")
public class TaskTriggerEntity extends SuperEntity {
    private Long ownerId;
    private Long taskId;
    private String type;
    private String schedule;
    private String misfire = "SKIP";
    private String reentry = "SKIP";
    private String timezone;
    private Instant nextFireAt;
    private boolean enabled;

    @Version
    private long version;
}
