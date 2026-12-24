package cc.guyimaple.project.babata.entity.conversation;

import cc.guyimaple.project.babata.entity.common.AuditListener;
import cc.guyimaple.project.babata.entity.common.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.UUID;

/** 映射 conversation_turn 表，保存会话轮次的幂等键、终态和用量。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "conversation_turn")
public class ConversationTurnEntity extends SuperEntity {
    private UUID runId;

    private Long ownerId;

    private Long conversationId;

    private String idempotencyKey;

    private long turnNo;

    private String status;

    private String errorCode;

    private long terminalSequence = 1;

    private Integer promptTokens;

    private Integer completionTokens;

    private Integer totalTokens;
}
