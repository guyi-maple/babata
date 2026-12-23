package cc.guyimaple.project.agent.config;

import cc.guyimaple.project.agent.ChatClientFactory;
import cc.guyimaple.project.agent.ChatModelFactory;
import cc.guyimaple.project.agent.DefaultChatClientFactory;
import cc.guyimaple.project.agent.DefaultChatModelFactory;
import cc.guyimaple.project.babata.capability.BuiltinTool;
import cc.guyimaple.project.babata.model.domain.repository.ModelConnectorRepository;
import cc.guyimaple.project.babata.model.domain.repository.ModelRevisionRepository;
import cc.guyimaple.project.babata.model.service.ModelConnectorService;
import cc.guyimaple.project.babata.model.service.impl.ModelConnectorServiceImpl;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.model.OpenAiCompatibleConnector;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.util.Set;

/** 按运行环境选择账户模型服务或命令行模型工厂。 */
@Configuration(proxyBeanMethods = false)
class ModelConfiguration {
    @Bean
    ModelConnectorService modelService(ModelRevisionRepository revisions, ModelConnectorRepository connectors,
                              OwnerContext owners, @Value("${babata.models.encryption-key:}") String encryptionKey,
                              @Value("${babata.models.allowed-base-urls}") Set<String> allowed) {
        return new ModelConnectorServiceImpl(revisions, connectors, owners::currentId, encryptionKey, allowed);
    }

    @Bean
    @Profile("!cli")
    ChatModelFactory chatModels(ModelConnectorService models) {
        return new DefaultChatModelFactory(models::byName);
    }

    @Bean
    @Profile("cli")
    ChatClientFactory cliClients(ChatModelFactory factory, SessionService sessions) {
        var tools = BuiltinTool.catalog().values().stream().<ToolCallback>map(CliToolCallback::new).toList();
        return new DefaultChatClientFactory(factory, sessions, tools);
    }

    @Bean
    @Profile("cli")
    ChatModelFactory cliModels(@Value("${BABATA_MODEL_URL}") String url, @Value("${BABATA_MODEL_NAME}") String name,
                               @Value("${BABATA_MODEL_KEY}") String key) {
        var model = OpenAiCompatibleConnector.connect(url, key, name, null, null, 30, false, () -> true);
        return ignored -> model;
    }
}
