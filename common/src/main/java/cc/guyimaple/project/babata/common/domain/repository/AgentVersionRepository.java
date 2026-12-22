package cc.guyimaple.project.babata.common.domain.repository;

import cc.guyimaple.project.babata.common.domain.entity.AgentVersionEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** 负责已发布的智能体配置快照的持久化和实体查询。 */
public interface AgentVersionRepository extends JpaRepository<AgentVersionEntity, Long> {

    /** 核对账户和智能体归属后读取版本。 */
    Optional<AgentVersionEntity> findByOwnerIdAndAgentIdAndId(Long ownerId, Long agentId, Long id);

    /** 按账户和智能体分页读取版本，最新版本在前。 */
    List<AgentVersionEntity> findByOwnerIdAndAgentIdOrderByVersionNoDesc(Long ownerId, Long agentId, Pageable page);
}
