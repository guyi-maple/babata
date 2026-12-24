package cc.guyimaple.project.babata.security.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 映射 account 表，保存账户及登录身份。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "account")
public class AccountEntity extends SuperEntity {
    private String issuer;

    private String oidcSubject;

    private String timezone = "UTC";

    @JdbcTypeCode(SqlTypes.JSON)
    private String settings = "{}";

    private long version;
}
