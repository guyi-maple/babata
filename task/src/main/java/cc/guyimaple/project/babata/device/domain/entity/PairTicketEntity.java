package cc.guyimaple.project.babata.device.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.time.Instant;

/** 单次配对票据摘要和使用期限。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "pair_ticket")
public class PairTicketEntity extends SuperEntity {
    private Long ownerId;
    private String digest;
    private Instant expiresAt;
    private boolean used;
}
