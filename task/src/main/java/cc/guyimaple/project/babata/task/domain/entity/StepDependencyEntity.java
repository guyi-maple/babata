package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 映射 step_dependency 表，保存同一运行内的步骤依赖。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "step_dependency")
public class StepDependencyEntity extends SuperEntity {
    private Long ownerId;
    private Long runId;
    private Long stepId;
    private Long predecessorId;
}
