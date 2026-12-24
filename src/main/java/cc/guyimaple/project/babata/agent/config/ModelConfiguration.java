package cc.guyimaple.project.babata.agent.config;

import cc.guyimaple.project.babata.security.domain.repository.AccountRepository;
import cc.guyimaple.project.babata.model.config.ModelProperties;
import cc.guyimaple.project.babata.model.domain.repository.ModelConnectorRepository;
import cc.guyimaple.project.babata.model.domain.repository.ModelRevisionRepository;
import cc.guyimaple.project.babata.model.service.impl.ModelConnectorServiceImpl;
import cc.guyimaple.project.babata.model.service.ModelConnectorService;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 装配按账户隔离的模型连接器服务。 */
@Configuration(proxyBeanMethods = false)
class ModelConfiguration {
    /** 使用当前账户、加密密钥和地址白名单构建模型服务。 */
    @Bean
    ModelConnectorService modelService(ModelRevisionRepository revisions, ModelConnectorRepository connectors,
                              AccountRepository accounts,
                              OwnerContext owners, ModelProperties models) {
        return new ModelConnectorServiceImpl(revisions, connectors, accounts, owners::currentId,
                models.getEncryptionKey(), models.getAllowedBaseUrls());
    }
}
