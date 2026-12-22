package cc.guyimaple.project.babata.common.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.UUID;

/** 映射 message 表，保存会话中按序排列的用户或助手消息。 */
@Getter
@Setter
@Entity
@Table(name = "message")
public class MessageEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    private UUID ownerId;

    private UUID conversationId;

    private UUID runId;

    private long sequence;

    private String role;

    private String body;

    @CreationTimestamp
    private Instant createdAt;
}
