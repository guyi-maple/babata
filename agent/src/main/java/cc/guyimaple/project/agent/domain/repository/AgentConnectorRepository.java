package cc.guyimaple.project.agent.domain.repository;

import cc.guyimaple.project.agent.domain.entity.AgentConnectorEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

/** 查询账户内的连接器以及版本对应的默认实例。 */
public interface AgentConnectorRepository extends JpaRepository<AgentConnectorEntity, Long> {
    /** 按创建顺序稳定分页，保留历史版本用于回显。 */
    List<AgentConnectorEntity> findByOwnerIdOrderByCreateAtAscId(Long ownerId, Pageable page);

    /** 按账户和实例编号查找目标。 */
    Optional<AgentConnectorEntity> findByOwnerIdAndId(Long ownerId, Long id);

    /** 将旧发布版本引用转换为该版本唯一的自动实例。 */
    Optional<AgentConnectorEntity> findByOwnerIdAndAgentVersionIdAndAutomaticTrue(Long ownerId, Long versionId);
}
