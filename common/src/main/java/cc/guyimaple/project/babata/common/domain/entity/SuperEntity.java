package cc.guyimaple.project.babata.common.domain.entity;

import cc.guyimaple.project.babata.common.domain.id.YitterId;
import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import lombok.Data;

import java.time.Instant;

/** 为使用长整型主键的实体提供标识和审计时间映射。 */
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
