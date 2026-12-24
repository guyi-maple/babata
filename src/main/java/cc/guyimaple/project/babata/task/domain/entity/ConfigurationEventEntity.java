package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.util.Map;

/** 以账户、配置名称和修订隔离草稿、发布、单次授权与绑定回执。 */
@Entity
@Data
@EqualsAndHashCode(callSuper = true)
@EntityListeners(AuditListener.class)
@Table(name = "configuration_event")
public class ConfigurationEventEntity extends SuperEntity {
    private Long ownerId;
    private String kind;
    private String name;
    private long revision;
    private String sourceKey;
    private String operation;
    private String digest;
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String,Object> snapshot;
}
