package cc.guyimaple.project.babata.common.domain.repository.agent;

import cc.guyimaple.project.babata.common.domain.entity.agent.ModelProviderEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface ModelProviderRepository extends JpaRepository<ModelProviderEntity, Long>, JpaSpecificationExecutor<ModelProviderEntity> {

    ModelProviderEntity findByCode(String code);

}
