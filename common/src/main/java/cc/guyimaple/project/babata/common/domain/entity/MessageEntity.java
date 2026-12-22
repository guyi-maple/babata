package cc.guyimaple.project.babata.common.domain.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.UUID;

/** 映射 message 表，保存会话中按序排列的用户或助手消息。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "message")
public class MessageEntity extends SuperEntity {
    private Long ownerId;

    private Long conversationId;

    private UUID runId;

    private long sequence;

    private String role;

    private String body;
}
