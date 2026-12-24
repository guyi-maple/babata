package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.Map;

/** 每次绑定和状态变更追加独立快照，不改写既有修订。 */
@Entity
@Data
@EqualsAndHashCode(callSuper = true)
@EntityListeners(AuditListener.class)
@Table(name = "task_revision")
public class TaskRevisionEntity extends SuperEntity {
    private Long ownerId;
    private Long taskId;
    private long revision;
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String,Object> snapshot;
}
