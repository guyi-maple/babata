package cc.guyimaple.project.babata.common.domain.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 仅映射第二次迁移时存在的字段，用于在升级前写入旧版智能体。 */
@Entity
@Table(name = "agent")
public class LegacyAgentEntity {
    @Id
    private Long id;
    private String code;

    protected LegacyAgentEntity() {}

    public LegacyAgentEntity(Long id, String code) {
        this.id = id;
        this.code = code;
    }
}
