package cc.guyimaple.project.babata.common.domain.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 映射 capability 表，保存可调用能力的代码和版本。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "capability")
public class CapabilityEntity extends SuperEntity {
    private Long ownerId;

    private String code;

    private int versionNo;
}
