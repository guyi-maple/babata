package cc.guyimaple.project.agent;

import cc.guyimaple.project.babata.common.domain.repository.agent.AgentRepository;
import cc.guyimaple.project.agent.trigger.AgentTriggerExecutor;
import cc.guyimaple.project.agent.trigger.DefaultAgentTriggerExecutor;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.SessionService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
public class AgentAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    AgentFactory agentFactory(AgentRepository repository, ChatClientFactory factory) {
        return new SampleAgentFactory(repository, factory);
    }

    @Bean
    @ConditionalOnMissingBean
    SessionService sessionService() {
        return DefaultSessionService.builder()
                .sessionRepository(InMemorySessionRepository.builder().build())
                .build();
    }

    @Bean
    @ConditionalOnMissingBean
    ChatClientFactory chatClientFactory(ChatModelFactory factory, SessionService sessions) {
        return new DefaultChatClientFactory(factory, sessions);
    }

    @Bean
    @ConditionalOnMissingBean
    AgentTriggerExecutor AgentTriggerExecutor(AgentFactory factory) {
        return new DefaultAgentTriggerExecutor(factory);
    }
}
