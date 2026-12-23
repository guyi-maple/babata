package cc.guyimaple.project.babata.device.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 保存会议链路、转写分段、预览和发布回执。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "meeting_record")
public class MeetingRecordEntity extends SuperEntity {
    private Long ownerId;
    private Long deviceId;
    private Long taskId;
    private Long runId;
    private Long publicationId;
    private String phase;
    private String participants;
    private boolean live;
    private Instant retentionUntil;
    private Instant startedAt;
    private Instant endedAt;
    private Instant dueAt;
    @JdbcTypeCode(SqlTypes.JSON)
    private List<Map<String,Object>> segments = new java.util.ArrayList<>();
    private String notes;
    private String target;
    private String businessKey;
    private String documentId;
    private String url;
    private String operation;
    @Version
    private long version;
}
