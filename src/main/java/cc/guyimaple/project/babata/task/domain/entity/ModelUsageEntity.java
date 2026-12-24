package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 映射 model_usage 表，保存单次模型调用的实际用量。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "model_usage")
public class ModelUsageEntity extends SuperEntity {
    private Long ownerId;
    private Long runId;
    private Long stepId;
    private int attemptNo;
    private int callNo;
    private Long actual;

    @Version
    private long version;
}
