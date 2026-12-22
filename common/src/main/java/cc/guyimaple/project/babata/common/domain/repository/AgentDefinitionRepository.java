package cc.guyimaple.project.babata.common.domain.repository;

import cc.guyimaple.project.babata.common.domain.entity.AgentDefinitionEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 负责智能体元数据和当前版本指针的持久化和实体查询。 */
public interface AgentDefinitionRepository extends JpaRepository<AgentDefinitionEntity, UUID> {

    /** 按所属账户和主键加写锁，串行处理并发变更。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<AgentDefinitionEntity> findLockedByOwnerIdAndId(UUID ownerId, UUID id);

    /** 按所属账户和主键获取智能体元数据和当前版本指针。 */
    Optional<AgentDefinitionEntity> findByOwnerIdAndId(UUID ownerId, UUID id);

    /** 按账户分页读取，按创建时间升序和主键排序。 */
    List<AgentDefinitionEntity> findByOwnerIdOrderByCreatedAtAscId(UUID ownerId, Pageable page);
}
