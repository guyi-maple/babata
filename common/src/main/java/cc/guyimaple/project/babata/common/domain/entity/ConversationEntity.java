package cc.guyimaple.project.babata.common.domain.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 映射 conversation 表，保存会话绑定的智能体版本和轮次计数。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "conversation")
public class ConversationEntity extends SuperEntity {
    private Long ownerId;

    private Long agentId;

    private Long agentVersionId;

    private String title;

    private long version;
}
