package cc.guyimaple.project.babata.capability.domain.entity.resource;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.time.Instant;

/** 保存当前账户在特定执行位置观察到的入口健康状态。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "resource_health")
public class ResourceHealthEntity extends SuperEntity {
    private Long ownerId;
    private Long resourceId;
    private String executorId;
    private long resourceRevision;
    private long accessRevision;
    private String status;
    private Instant checkedAt;
    private String errorCode;
}
