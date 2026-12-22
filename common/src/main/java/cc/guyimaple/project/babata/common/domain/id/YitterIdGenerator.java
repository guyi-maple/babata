package cc.guyimaple.project.babata.common.domain.id;

import com.github.yitter.contract.IdGeneratorOptions;
import com.github.yitter.idgen.DefaultIdGenerator;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.generator.BeforeExecutionGenerator;
import org.hibernate.generator.EventType;
import org.hibernate.generator.EventTypeSets;

import java.util.EnumSet;

/** 按工作节点配置为 Hibernate 实体生成长整型主键。 */
public class YitterIdGenerator implements BeforeExecutionGenerator {

    private static final DefaultIdGenerator ID_GENERATOR = new DefaultIdGenerator(
            new IdGeneratorOptions(Short.parseShort(System.getenv().getOrDefault("BABATA_WORKER_ID", "0")))
    );

    /** 限定标识生成仅在插入时触发。 */
    @Override
    public EnumSet<EventType> getEventTypes() {
        return EventTypeSets.INSERT_ONLY;
    }

    /** 允许调用方预先指定主键以兼容导入记录。 */
    @Override
    public boolean allowAssignedIdentifiers() {
        return true;
    }

    /** 优先保留实体已有标识，缺失时从节点生成器取新值。 */
    @Override
    public Object generate(SharedSessionContractImplementor session, Object owner, Object currentValue,
                           EventType eventType) {
        Object id = session.getEntityPersister(null, owner).getIdentifier(owner, session);
        return id == null ? ID_GENERATOR.newLong() : id;
    }
}
