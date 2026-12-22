package cc.guyimaple.project.babata.common.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.UUID;

/** 映射 agent_version 表，保存已发布的智能体配置快照。 */
@Getter
@Setter
@Entity
@Table(name = "agent_version")
public class AgentVersionEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    private UUID ownerId;

    private UUID agentId;

    private int versionNo;

    private String kind;

    private UUID modelProfileId;

    private String instructions;

    @Column(columnDefinition = "text[]")
    private String[] capabilityRefs;

    @CreationTimestamp
    private Instant publishedAt;
}
