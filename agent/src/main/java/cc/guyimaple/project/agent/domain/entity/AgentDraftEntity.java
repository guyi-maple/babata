package cc.guyimaple.project.agent.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import java.util.List;

/** 映射 agent_draft 表，保存待发布的智能体配置。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "agent_draft")
public class AgentDraftEntity extends SuperEntity {
    private Long agentId;

    private Long ownerId;

    private Long modelProfileId;

    private String instructions;

    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> capabilityRefs;
}
