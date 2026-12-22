package cc.guyimaple.project.babata.common.domain.entity.agent;

import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.Entity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;
import java.util.Map;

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
