package cc.guyimaple.project.babata.common.domain.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 映射 model_provider 表，保存模型提供方及密钥别名。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "model_provider")
public class ModelProviderEntity extends SuperEntity {
    private Long ownerId;

    private String name;

    private String baseUrl;

    private String secretRef;

    private boolean enabled = true;

    private long version;
}
