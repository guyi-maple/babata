package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.util.Map;

/** 从只读视图读取下线来源的历史证据，不具备执行能力。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@Immutable
@Table(name = "task_archive_entry")
public class ArchiveEntryEntity extends SuperEntity {
    private Long ownerId;
    private Long taskId;
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String,Object> data;
}
