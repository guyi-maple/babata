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

/** 绑定调用与运行的设备命令及回执。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "device_command")
public class DeviceCommandEntity extends SuperEntity {
    private Long ownerId;
    @Column(name = "device_id")
    private Long deviceId;
    // 只读关联供离线命令筛选，更新仍以原始外键为准。
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "device_id", insertable = false, updatable = false)
    @lombok.ToString.Exclude
    @EqualsAndHashCode.Exclude
    private DeviceEntity device;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "run_id", insertable = false, updatable = false)
    @lombok.ToString.Exclude
    @EqualsAndHashCode.Exclude
    private cc.guyimaple.project.babata.task.domain.entity.TaskRunEntity run;
    private Long invocationId;
    @Column(name = "run_id")
    private Long runId;
    private Long taskId;
    private Long grantId;
    private String kind;
    private String state;
    private Instant deadline;
    private String connection;
    private Long fence;
    @JdbcTypeCode(SqlTypes.JSON)
    @lombok.ToString.Exclude
    private Map<String, Object> payload;
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> result;
    @Version
    private long version;
}
