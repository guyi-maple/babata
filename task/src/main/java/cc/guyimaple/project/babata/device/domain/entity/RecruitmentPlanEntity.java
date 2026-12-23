package cc.guyimaple.project.babata.device.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.time.Instant;
import java.util.Map;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 模拟招聘任务的定时策略与每日额度。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "recruitment_plan")
public class RecruitmentPlanEntity extends SuperEntity {
    private Long ownerId;
    private Long deviceId;
    private Long taskId;
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> options;
    private Instant nextAt;
    private Instant stopAt;
    private String quotaDate;
    private int used;
    private boolean stopped;
    @Version
    private long version;
}
