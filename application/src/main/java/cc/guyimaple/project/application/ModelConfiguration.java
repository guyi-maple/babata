package cc.guyimaple.project.application;

import cc.guyimaple.project.agent.ChatClientFactory;
import cc.guyimaple.project.agent.ChatModelFactory;
import cc.guyimaple.project.agent.DefaultChatClientFactory;
import cc.guyimaple.project.agent.DefaultChatModelFactory;
import cc.guyimaple.project.babata.capability.BuiltinTool;
import cc.guyimaple.project.babata.common.domain.repository.ModelProfileRepository;
import cc.guyimaple.project.babata.common.domain.repository.ModelProviderRepository;
import cc.guyimaple.project.babata.domain.SecretResolver;
import cc.guyimaple.project.babata.model.service.ModelService;
import cc.guyimaple.project.babata.model.service.impl.ModelServiceImpl;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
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
    ModelService modelService(ModelProviderRepository providers, ModelProfileRepository profiles,
                              OwnerContext owners, SecretResolver secrets,
                              @Value("${babata.models.allowed-base-urls}") Set<String> allowed) {
        return new ModelServiceImpl(providers, profiles, owners::currentId, secrets, allowed);
    }

    @Bean
    @Profile("!cli")
    ChatModelFactory chatModels(ModelService models) {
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
        var model = OpenAiChatModel.builder().options(OpenAiChatOptions.builder()
                .baseUrl(url).model(name).apiKey(key).build()).build();
        return ignored -> model;
    }
}
