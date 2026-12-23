package cc.guyimaple.project.babata.model.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 映射 model_connector_revision 表，保存只追加的端点、推理参数和加密凭据。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@org.hibernate.annotations.Immutable
@EntityListeners(AuditListener.class)
@Table(name = "model_connector_revision")
public class ModelRevisionEntity extends SuperEntity {
    private Long ownerId;

    private Long connectorId;

    private String baseUrl;

    @lombok.ToString.Exclude
    @Column(columnDefinition = "text")
    private String apiKeyCiphertext;

    private String modelKey;
    private Double temperature;
    private Integer maxTokens;
    private int timeoutSeconds;

    // 仅升级前创建的任务需要核对旧快照。
    private Long legacyProviderId;
    private Long legacyProviderVersion;
    private Long legacyProfileVersion;
}
