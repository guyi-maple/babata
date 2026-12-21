package cc.guyimaple.project.babata.common.domain.entity;

import cc.guyimaple.project.babata.common.domain.id.YitterId;
import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import lombok.Data;

import java.time.Instant;

@Data
@MappedSuperclass
public class SuperEntity {

    @Id
    @YitterId
    private Long id;

    @Column(updatable = false)
    private Instant createAt;

    @Column(insertable = false)
    private Instant updateAt;

}
