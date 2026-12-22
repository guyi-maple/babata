package cc.guyimaple.project.babata.common.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

/** 映射 agent_definition 表，保存智能体元数据和当前版本指针。 */
@Getter
@Setter
@Entity
@Table(name = "agent_definition")
public class AgentDefinitionEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    private UUID ownerId;

    private String name;

    private String description;

    private String kind;

    private UUID currentVersionId;

    private long version;

    @CreationTimestamp
    private Instant createdAt;

    @UpdateTimestamp
    private Instant updatedAt;
}
