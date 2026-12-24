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
    private java.util.Map<String, Object> settings = new java.util.HashMap<>();

    private long version;

    /** 从账户设置读取运行时模型，未选择时由模型服务解析默认值。 */
    public Long selectedModelId() {
        var value = settings.get("selectedModelId");
        return value == null ? null : Long.valueOf(value.toString());
    }
}
