package cc.guyimaple.project.babata.common.domain.id;

import com.github.yitter.contract.IdGeneratorOptions;
import com.github.yitter.idgen.DefaultIdGenerator;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.generator.BeforeExecutionGenerator;
import org.hibernate.generator.EventType;
import org.hibernate.generator.EventTypeSets;

import java.util.EnumSet;

public class YitterIdGenerator implements BeforeExecutionGenerator {

    private static final DefaultIdGenerator ID_GENERATOR = new DefaultIdGenerator(
            new IdGeneratorOptions(Short.parseShort(System.getenv().getOrDefault("BABATA_WORKER_ID", "0")))
    );

    @Override
    public EnumSet<EventType> getEventTypes() {
        return EventTypeSets.INSERT_ONLY;
    }

    @Override
    public boolean allowAssignedIdentifiers() {
        return true;
    }

    @Override
    public Object generate(SharedSessionContractImplementor session, Object owner, Object currentValue,
                           EventType eventType) {
        Object id = session.getEntityPersister(null, owner).getIdentifier(owner, session);
        return id == null ? ID_GENERATOR.newLong() : id;
    }
}
