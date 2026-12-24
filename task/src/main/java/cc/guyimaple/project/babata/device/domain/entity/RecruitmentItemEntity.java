package cc.guyimaple.project.babata.device.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 按账户与外部标识去重的岗位、匹配、申请和会话消息。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "recruitment_item")
public class RecruitmentItemEntity extends SuperEntity {
    private Long ownerId;
    private Long taskId;
    private String externalId;
    private String threadId;
    private String kind;
    private String body;
    private String evidence;
    private String draft;
    private String status;
    private String receipt;
    private java.time.LocalDate contactDay;
    private Long runId;
    @Version
    private long version;
}
