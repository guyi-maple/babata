package cc.guyimaple.project.babata.device.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/** 保存私有录音的校验信息与清理期限。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "artifact")
public class ArtifactEntity extends SuperEntity {
    private Long ownerId;
    private Long meetingId;
    private Long sizeBytes;
    private String objectKey;
    private String sha256;
    private String status;
    private String mimeType;
    private Instant retentionUntil;
    private Instant cleanupAt;
    @Version
    private long version;
}
