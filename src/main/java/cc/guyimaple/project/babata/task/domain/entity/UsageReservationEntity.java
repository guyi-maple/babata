package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 映射 usage_reservation 表，保存单次模型调用的额度预留与结算。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "usage_reservation")
public class UsageReservationEntity extends SuperEntity {
    private Long ownerId;
    private Long runId;
    private Long stepId;
    private int attemptNo;
    private int callNo;
    private long reserved;
    private Long actual;

    @Version
    private long version;
}
