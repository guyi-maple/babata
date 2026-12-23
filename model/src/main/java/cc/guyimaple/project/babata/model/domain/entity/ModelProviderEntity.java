package cc.guyimaple.project.babata.model.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 映射 model_provider 表，保存模型提供方及加密凭据。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "model_provider")
public class ModelProviderEntity extends SuperEntity {
    private Long ownerId;

    private String name;

    private String baseUrl;

    @lombok.ToString.Exclude
    @Column(columnDefinition = "text")
    private String apiKeyCiphertext;

    private boolean enabled = true;

    @Version
    private long version;
}
