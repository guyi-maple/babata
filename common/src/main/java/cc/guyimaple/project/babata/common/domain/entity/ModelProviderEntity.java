package cc.guyimaple.project.babata.common.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

/** 映射 model_provider 表，保存模型提供方及密钥别名。 */
@Getter
@Setter
@Entity
@Table(name = "model_provider")
public class ModelProviderEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    private UUID ownerId;

    private String name;

    private String baseUrl;

    private String secretRef;

    private boolean enabled = true;

    private long version;

    @CreationTimestamp
    private Instant createdAt;

    @UpdateTimestamp
    private Instant updatedAt;
}
