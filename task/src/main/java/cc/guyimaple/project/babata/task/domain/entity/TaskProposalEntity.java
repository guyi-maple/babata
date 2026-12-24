package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.Instant;
import java.util.Map;

/** 保存来源消息对应的当前提案，提交后冻结正文并原位保存回执。 */
@Entity
@Data
@EqualsAndHashCode(callSuper = true)
@EntityListeners(AuditListener.class)
@Table(name = "task_proposal")
public class TaskProposalEntity extends SuperEntity {
    private Long ownerId;
    private Long conversationId;
    private Long messageId;
    private long revision;
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> content;
    private String digest;
    private Long taskId;
    private Long runId;
    private boolean rejected;
    private Instant submittedAt;
}
