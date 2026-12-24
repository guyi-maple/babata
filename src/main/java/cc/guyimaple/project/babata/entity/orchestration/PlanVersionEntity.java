package cc.guyimaple.project.babata.entity.orchestration;

import cc.guyimaple.project.babata.entity.common.AuditListener;
import cc.guyimaple.project.babata.entity.common.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.Map;

/** 保存发布后不可修改的编排定义。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "plan_version")
public class PlanVersionEntity extends SuperEntity {
    private Long ownerId;
    private Long definitionId;
    private Long grantId;
    private int revision;

    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> body;
}
