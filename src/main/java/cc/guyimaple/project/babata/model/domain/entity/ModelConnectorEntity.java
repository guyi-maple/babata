package cc.guyimaple.project.babata.model.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 映射 model_connector 表，保存实例状态及当前修订指针。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "model_connector")
public class ModelConnectorEntity extends SuperEntity {
    private Long ownerId;

    private Long revisionId;

    private String name;

    private boolean enabled = true;

    @Version
    private long version;
}
