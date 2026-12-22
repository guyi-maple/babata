package cc.guyimaple.project.application;

import cc.guyimaple.project.agent.ChatModelFactory;
import cc.guyimaple.project.agent.DefaultChatModelFactory;
import cc.guyimaple.project.babata.domain.SecretResolver;
import cc.guyimaple.project.babata.model.ModelService;
import cc.guyimaple.project.babata.security.OwnerContext;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Set;

@Configuration(proxyBeanMethods = false)
class ModelConfiguration {
    @Bean
    ModelService modelService(JdbcTemplate jdbc, OwnerContext owners, SecretResolver secrets,
                              @Value("${babata.models.allowed-base-urls}") Set<String> allowed) {
        return new ModelService(jdbc, owners::currentId, secrets, allowed);
    }

    @Bean
    @Profile("!cli")
    ChatModelFactory chatModels(ModelService models) {
        return new DefaultChatModelFactory(models::byName);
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
