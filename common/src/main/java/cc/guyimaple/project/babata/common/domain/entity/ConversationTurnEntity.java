package cc.guyimaple.project.babata.common.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

/** 映射 conversation_turn 表，保存会话轮次的幂等键、终态和用量。 */
@Getter
@Setter
@Entity
@Table(name = "conversation_turn")
public class ConversationTurnEntity {
    @Id
    private UUID runId;

    private UUID ownerId;

    private UUID conversationId;

    private String idempotencyKey;

    private long turnNo;

    private String status;

    private String errorCode;

    private long terminalSequence = 1;

    private Integer promptTokens;

    private Integer completionTokens;

    private Integer totalTokens;

    @CreationTimestamp
    private Instant createdAt;

    @UpdateTimestamp
    private Instant updatedAt;
}
