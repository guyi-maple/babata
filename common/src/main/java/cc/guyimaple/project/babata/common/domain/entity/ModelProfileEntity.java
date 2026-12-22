package cc.guyimaple.project.babata.common.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

/** 映射 model_profile 表，保存模型参数和提供方引用。 */
@Getter
@Setter
@Entity
@Table(name = "model_profile")
public class ModelProfileEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    private UUID ownerId;

    private UUID providerId;

    private String name;

    private String modelName;

    private Double temperature;

    private Integer maxTokens;

    private int timeoutSeconds;

    private boolean enabled = true;

    private long version;

    @CreationTimestamp
    private Instant createdAt;

    @UpdateTimestamp
    private Instant updatedAt;
}
