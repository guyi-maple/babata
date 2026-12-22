package cc.guyimaple.project.agent;

import cc.guyimaple.project.agent.service.SampleAgentService;
import cc.guyimaple.project.agent.service.impl.SampleAgentServiceImpl;
import cc.guyimaple.project.agent.trigger.AgentTriggerExecutor;
import cc.guyimaple.project.agent.trigger.DefaultAgentTriggerExecutor;
import cc.guyimaple.project.babata.common.agent.domain.repository.AgentRepository;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.SessionService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** 为示例智能体装配工厂、会话记忆及触发器的默认实现。 */
@AutoConfiguration
public class AgentAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    SampleAgentService sampleAgentService(AgentRepository repository, ChatClientFactory factory) {
        return new SampleAgentServiceImpl(repository, factory);
    }

    @Bean
    @ConditionalOnMissingBean
    AgentFactory agentFactory(SampleAgentService service) {
        return new SampleAgentFactory(service);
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
