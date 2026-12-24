package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 账户对确切能力版本的网关启用决定与剩余调用额度。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "gateway_publication")
public class GatewayPublicationEntity extends SuperEntity {
    private Long ownerId;
    private String ref;
    private String binding;
    private boolean enabled;
    private int remaining;
    private long revision;
}
