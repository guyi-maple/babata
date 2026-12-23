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

/** 映射 agent_version 表，保存已发布的智能体配置快照。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "agent_version")
public class AgentVersionEntity extends SuperEntity {
    private Long ownerId;

    private Long agentId;

    private int versionNo;

    private String kind;

    private Long modelProfileId;

    private String instructions;

    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> capabilityRefs;
}
