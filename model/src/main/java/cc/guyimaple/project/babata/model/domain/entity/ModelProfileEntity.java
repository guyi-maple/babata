package cc.guyimaple.project.babata.model.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 映射 model_profile 表，保存模型参数和提供方引用。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "model_profile")
public class ModelProfileEntity extends SuperEntity {
    private Long ownerId;

    private Long providerId;

    private String name;

    private String modelName;

    private Double temperature;

    private Integer maxTokens;

    private int timeoutSeconds;

    private boolean enabled = true;

    @Version
    private long version;
}
