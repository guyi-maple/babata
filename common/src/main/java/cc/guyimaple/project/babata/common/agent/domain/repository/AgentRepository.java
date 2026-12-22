package cc.guyimaple.project.babata.common.agent.domain.repository;

import cc.guyimaple.project.babata.common.agent.domain.entity.AgentEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/** 提供示例智能体配置的实体查询。 */
public interface AgentRepository extends JpaRepository<AgentEntity, Long>, JpaSpecificationExecutor<AgentEntity> {

    /** 按智能体代码匹配配置，找不到时返回空值。 */
    AgentEntity findByCode(String code);

}
