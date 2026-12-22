package cc.guyimaple.project.application;

import cc.guyimaple.project.agent.registry.AgentRegistry;
import cc.guyimaple.project.babata.conversation.ConversationService;
import org.springframework.transaction.support.TransactionTemplate;
import cc.guyimaple.project.agent.registry.DefaultAgentRuntime;
import cc.guyimaple.project.agent.registry.ChatClientAgentFactory;
import cc.guyimaple.project.babata.capability.CapabilityDispatcher;
import cc.guyimaple.project.babata.capability.GrantedCapability;
import cc.guyimaple.project.babata.domain.AgentFactory;
import cc.guyimaple.project.babata.model.ModelService;
import cc.guyimaple.project.babata.security.OwnerContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.stream.Collectors;

@Configuration(proxyBeanMethods = false)
class AgentConfiguration {
    private static String reference(GrantedCapability grant) {
        return grant.descriptor().code() + "@" + grant.descriptor().version();
    }

    @Bean
    ChatClientAgentFactory chatClientAgentFactory(ModelService models, CapabilityDispatcher dispatcher) {
        return new ChatClientAgentFactory(models::byId, refs -> {
            var grants = dispatcher.catalog();
            return refs.stream().<ToolCallback>map(ref -> new GrantedToolCallback(
                    grants.stream().filter(g -> reference(g).equals(ref)).findFirst().orElseThrow(), dispatcher)).toList();
        });
    }

    @Bean
    ConversationService conversations(JdbcTemplate jdbc, TransactionTemplate tx, DefaultAgentRuntime runtime, OwnerContext owners) {
        return new ConversationService(jdbc, tx, runtime, owners::currentId);
    }

    @Bean
    DefaultAgentRuntime agentRuntime(AgentRegistry registry, OwnerContext owners) {
        return new DefaultAgentRuntime(registry, owners::currentId);
    }

    @Bean
    AgentRegistry agentRegistry(JdbcTemplate jdbc, OwnerContext owners, ModelService models,
                                CapabilityDispatcher dispatcher, List<AgentFactory> factories) {
        return new AgentRegistry(jdbc, owners::currentId, models::available,
                () -> dispatcher.catalog().stream().map(AgentConfiguration::reference).collect(Collectors.toSet()),
                factories);
    }
}
