package cc.guyimaple.project.babata.common.domain.repository.agent;

import cc.guyimaple.project.babata.common.domain.entity.agent.AgentEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface AgentRepository extends JpaRepository<AgentEntity, Long>, JpaSpecificationExecutor<AgentEntity> {

    AgentEntity findByCode(String code);

}
