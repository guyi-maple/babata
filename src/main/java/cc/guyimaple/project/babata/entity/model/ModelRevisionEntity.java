package cc.guyimaple.project.babata.entity.model;

import cc.guyimaple.project.babata.entity.common.AuditListener;
import cc.guyimaple.project.babata.entity.common.SuperEntity;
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
}
