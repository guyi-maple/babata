package cc.guyimaple.project.babata.security.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import java.time.Instant;

/** 映射 permission_grant 表，保存资源授权及调用额度。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "permission_grant")
public class PermissionGrantEntity extends SuperEntity {
    private Long ownerId;

    private String scope;

    private Long resourceId;

    private String origin;

    private String dataScope;

    private Instant expiresAt;

    private long maxCalls;

    private long usedCalls;

    private String approvalMode = "REQUIRED";

    private Instant revokedAt;

    private long version;
}
