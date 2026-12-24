package cc.guyimaple.project.babata.agent.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 账户内独立的执行目标，内置发布版本和设备工具互斥。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "agent_connector")
public class AgentConnectorEntity extends SuperEntity {
    private Long ownerId;
    private String name;
    private String implementation;
    private boolean automatic;
    private boolean enabled = true;
    private boolean retired;
    private Long sourceId;
    private Long agentId;
    private Long agentVersionId;
    private Long deviceConnectorId;
    private String toolId;

    /** 从已验证的发布版本复制归属和版本引用，不复制模型配置。 */
    public static AgentConnectorEntity builtin(AgentVersionEntity version, String name, boolean automatic) {
        var row = new AgentConnectorEntity();
        row.ownerId = version.getOwnerId();
        row.agentId = version.getAgentId();
        row.agentVersionId = version.getId();
        row.name = name;
        row.automatic = automatic;
        row.implementation = "builtin";
        return row;
    }
}
