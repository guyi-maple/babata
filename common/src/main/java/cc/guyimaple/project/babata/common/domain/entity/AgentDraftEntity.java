package cc.guyimaple.project.babata.common.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

/** 映射 agent_draft 表，保存待发布的智能体配置。 */
@Getter
@Setter
@Entity
@Table(name = "agent_draft")
public class AgentDraftEntity {
    @Id
    private UUID agentId;

    private UUID ownerId;

    private UUID modelProfileId;

    private String instructions;

    @Column(columnDefinition = "text[]")
    private String[] capabilityRefs;

    @CreationTimestamp
    private Instant createdAt;

    @UpdateTimestamp
    private Instant updatedAt;
}
