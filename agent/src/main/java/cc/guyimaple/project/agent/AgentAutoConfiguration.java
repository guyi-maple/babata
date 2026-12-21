package cc.guyimaple.project.agent;

import cc.guyimaple.project.agent.chat.DefaultChatProviderFactory;
import cc.guyimaple.project.agent.chat.ChatProvider;
import cc.guyimaple.project.agent.chat.ChatProviderFactory;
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
    AgentFactory agentFactory(List<Agent> agents) {
        return new DefaultAgentFactory(agents);
    }

    @Bean
    @ConditionalOnMissingBean
    ChatProviderFactory modelProviderFactory(List<ChatProvider> providers) {
        return new DefaultChatProviderFactory(providers);
    }

    @Bean
    @ConditionalOnMissingBean
    AgentTriggerExecutor AgentTriggerExecutor(AgentFactory factory) {
        return new DefaultAgentTriggerExecutor(factory);
    }
}
