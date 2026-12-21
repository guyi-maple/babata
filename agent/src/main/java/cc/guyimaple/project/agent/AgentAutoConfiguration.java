package cc.guyimaple.project.agent;

import cc.guyimaple.project.agent.chat.DefaultChatProviderFactory;
import cc.guyimaple.project.agent.chat.ChatProviderFactory;
import cc.guyimaple.project.babata.common.domain.repository.agent.AgentRepository;
import cc.guyimaple.project.babata.common.domain.repository.agent.ModelProviderRepository;
import cc.guyimaple.project.agent.trigger.AgentTriggerExecutor;
import cc.guyimaple.project.agent.trigger.DefaultAgentTriggerExecutor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.util.List;

@AutoConfiguration
public class AgentAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    AgentFactory agentFactory(AgentRepository repository, ChatProviderFactory factory) {
        return new DefaultAgentFactory(repository, factory);
    }

    @Bean
    @ConditionalOnMissingBean
    ChatProviderFactory modelProviderFactory(ModelProviderRepository repository) {
        return new DefaultChatProviderFactory(repository);
    }

    @Bean
    @ConditionalOnMissingBean
    AgentTriggerExecutor AgentTriggerExecutor(AgentFactory factory) {
        return new DefaultAgentTriggerExecutor(factory);
    }
}
