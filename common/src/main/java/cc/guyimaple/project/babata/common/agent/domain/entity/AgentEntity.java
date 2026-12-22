package cc.guyimaple.project.babata.common.agent.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.Entity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;
import java.util.Map;

/** 映射示例智能体的代码、类型、系统提示列表和 JSON 参数。 */
@Data
@Entity(name = "agent")
@EqualsAndHashCode(callSuper = true)
public class AgentEntity extends SuperEntity {

    private String code;

    private String name;

    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> system;

    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, String> params;

    private String type;

}
