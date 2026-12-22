package cc.guyimaple.project.babata.common.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

/** 映射 permission_grant 表，保存资源授权及调用额度。 */
@Getter
@Setter
@Entity
@Table(name = "permission_grant")
public class PermissionGrantEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    private UUID ownerId;

    private String scope;

    private UUID resourceId;

    private String origin;

    private String dataScope;

    private Instant expiresAt;

    private long maxCalls;

    private long usedCalls;

    private String approvalMode = "REQUIRED";

    private Instant revokedAt;

    private long version;

    @CreationTimestamp
    private Instant createdAt;

    @UpdateTimestamp
    private Instant updatedAt;
}
