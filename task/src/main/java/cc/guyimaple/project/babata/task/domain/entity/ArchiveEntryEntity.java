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

/** 按账户只读映射任务历史证据，归档不授予执行能力。 */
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
