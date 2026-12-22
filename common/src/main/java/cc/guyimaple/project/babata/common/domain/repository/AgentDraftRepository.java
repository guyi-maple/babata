package cc.guyimaple.project.babata.common.domain.repository;

import cc.guyimaple.project.babata.common.domain.entity.AgentDraftEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** 负责待发布的智能体配置的持久化和实体查询。 */
public interface AgentDraftRepository extends JpaRepository<AgentDraftEntity, UUID> {

    /** 按账户和智能体查找编辑中的草稿。 */
    Optional<AgentDraftEntity> findByOwnerIdAndAgentId(UUID ownerId, UUID agentId);

    /** 批量查询本页智能体的草稿，避免逐条加载。 */
    List<AgentDraftEntity> findByOwnerIdAndAgentIdIn(UUID ownerId, Set<UUID> ids);
}
