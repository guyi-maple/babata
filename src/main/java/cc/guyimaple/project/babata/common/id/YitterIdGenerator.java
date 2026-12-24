package cc.guyimaple.project.babata.common.id;

import cc.guyimaple.project.babata.common.config.WorkerProperties;
import com.github.yitter.contract.IdGeneratorOptions;
import com.github.yitter.idgen.DefaultIdGenerator;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.generator.GeneratorCreationContext;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.generator.BeforeExecutionGenerator;
import org.hibernate.generator.EventType;
import org.hibernate.generator.EventTypeSets;

import java.lang.reflect.Member;
import java.util.EnumSet;
import java.util.concurrent.ConcurrentHashMap;

/** 按工作节点配置为 Hibernate 实体生成长整型主键。 */
public class YitterIdGenerator implements BeforeExecutionGenerator {

    // 同一 JVM 内相同节点的所有实体及会话工厂必须共享序列，避免主键重复。
    private static final ConcurrentHashMap<Short, DefaultIdGenerator> GENERATORS = new ConcurrentHashMap<>();
    private final short workerId;

    /** 通过 Hibernate 创建上下文读取已绑定的节点配置，独立 JPA 环境沿用默认节点。 */
    public YitterIdGenerator(YitterId annotation, Member member, GeneratorCreationContext context) {
        var settings = context.getServiceRegistry().requireService(ConfigurationService.class).getSettings();
        var worker = (WorkerProperties) settings.get(WorkerProperties.class.getName());
        workerId = worker == null ? 0 : worker.getId();
    }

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
        if (id != null) return id;
        return GENERATORS.computeIfAbsent(workerId, key -> new DefaultIdGenerator(new IdGeneratorOptions(key)))
                .newLong();
    }
}
