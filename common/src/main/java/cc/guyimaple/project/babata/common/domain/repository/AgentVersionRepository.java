package cc.guyimaple.project.babata.common.domain.repository;

import cc.guyimaple.project.babata.common.domain.entity.AgentVersionEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 负责已发布的智能体配置快照的持久化和实体查询。 */
public interface AgentVersionRepository extends JpaRepository<AgentVersionEntity, UUID> {

    /** 核对账户和智能体归属后读取版本。 */
    Optional<AgentVersionEntity> findByOwnerIdAndAgentIdAndId(UUID ownerId, UUID agentId, UUID id);

    /** 按账户和智能体分页读取版本，最新版本在前。 */
    List<AgentVersionEntity> findByOwnerIdAndAgentIdOrderByVersionNoDesc(UUID ownerId, UUID agentId, Pageable page);
}
