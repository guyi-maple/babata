package cc.guyimaple.project.babata.agent.config;

import cc.guyimaple.project.babata.model.domain.repository.ModelConnectorRepository;
import cc.guyimaple.project.babata.model.domain.repository.ModelRevisionRepository;
import cc.guyimaple.project.babata.model.service.impl.ModelConnectorServiceImpl;
import cc.guyimaple.project.babata.model.service.ModelConnectorService;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Set;

/** 装配按账户隔离的模型连接器服务。 */
@Configuration(proxyBeanMethods = false)
class ModelConfiguration {
    /** 使用当前账户、加密密钥和地址白名单构建模型服务。 */
    @Bean
    ModelConnectorService modelService(ModelRevisionRepository revisions, ModelConnectorRepository connectors,
                              OwnerContext owners, @Value("${babata.models.encryption-key:}") String encryptionKey,
                              @Value("${babata.models.allowed-base-urls}") Set<String> allowed) {
        return new ModelConnectorServiceImpl(revisions, connectors, owners::currentId, encryptionKey, allowed);
    }
}
