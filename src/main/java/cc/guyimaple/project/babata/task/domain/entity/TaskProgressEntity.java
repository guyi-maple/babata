package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.Map;

/** 保存任务偏好、授权状态或外部业务对象的一次调用回执。 */
@Entity
@Data
@EqualsAndHashCode(callSuper = true)
@EntityListeners(AuditListener.class)
@Table(name = "task_progress")
public class TaskProgressEntity extends SuperEntity {
    private Long ownerId;
    private Long taskId;
    private String businessKey;
    @Version
    private long version;
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String,Object> data;
}
