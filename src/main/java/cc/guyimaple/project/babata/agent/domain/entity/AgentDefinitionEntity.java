package cc.guyimaple.project.babata.agent.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 映射 agent_definition 表，保存智能体元数据和当前版本指针。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "agent_definition")
public class AgentDefinitionEntity extends SuperEntity {
    private Long ownerId;

    private String name;

    private String description;

    private String kind;

    private Long currentVersionId;

    private long version;
}
