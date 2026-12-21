package cc.guyimaple.project.agent;

import cc.guyimaple.project.agent.chat.DefaultChatModelFactory;
import cc.guyimaple.project.agent.chat.ChatModelFactory;
import cc.guyimaple.project.babata.common.domain.repository.agent.AgentRepository;
import cc.guyimaple.project.babata.common.domain.repository.agent.ModelProviderRepository;
import cc.guyimaple.project.agent.trigger.AgentTriggerExecutor;
import cc.guyimaple.project.agent.trigger.DefaultAgentTriggerExecutor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
public class AgentAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    AgentFactory agentFactory(AgentRepository repository, ChatModelFactory factory) {
        return new DefaultAgentFactory(repository, factory);
    }

    @Bean
    @ConditionalOnMissingBean
    ChatModelFactory modelProviderFactory(ModelProviderRepository repository) {
        return new DefaultChatModelFactory(repository);
    }

    @Bean
    @ConditionalOnMissingBean
    AgentTriggerExecutor AgentTriggerExecutor(AgentFactory factory) {
        return new DefaultAgentTriggerExecutor(factory);
    }
}
