package cc.guyimaple.project.babata.entity.task;

import cc.guyimaple.project.babata.entity.common.AuditListener;
import cc.guyimaple.project.babata.entity.common.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 持久化脱敏事件与投递进度。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "task_outbox")
public class OutboxEntity extends SuperEntity {
    private Long ownerId;
    private Long runId;
    private Long eventNo;
    private String kind;
    private String correlation;
    private boolean delivered;
}
