package cc.guyimaple.project.babata.orchestration.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.Map;

/** 保存账户内可修订的工作流或团队草稿。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "plan_definition")
public class PlanDefinitionEntity extends SuperEntity {
    private Long ownerId;
    private String kind;
    private String name;
    private Long taskId;
    private int published;
    @Version
    private long version;

    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> body;
}
