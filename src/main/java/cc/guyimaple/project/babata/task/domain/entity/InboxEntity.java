package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 按消费者记录处理过的事件并保存提前到达的信号。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "task_inbox")
public class InboxEntity extends SuperEntity {
    private Long ownerId;
    private Long eventId;
    private boolean consumed;
    private String consumer;
    private String kind;
    private String correlation;
}
