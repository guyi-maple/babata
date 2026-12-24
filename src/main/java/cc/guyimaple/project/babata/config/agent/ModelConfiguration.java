package cc.guyimaple.project.babata.config.agent;

import cc.guyimaple.project.babata.repository.model.ModelConnectorRepository;
import cc.guyimaple.project.babata.repository.model.ModelRevisionRepository;
import cc.guyimaple.project.babata.service.impl.model.ModelConnectorServiceImpl;
import cc.guyimaple.project.babata.service.model.ModelConnectorService;
import cc.guyimaple.project.babata.service.security.OwnerContext;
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
