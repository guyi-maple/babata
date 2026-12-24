package cc.guyimaple.project.agent.config;

import cc.guyimaple.project.agent.domain.repository.AgentDefinitionRepository;
import cc.guyimaple.project.agent.domain.repository.AgentDraftRepository;
import cc.guyimaple.project.agent.domain.repository.AgentVersionRepository;
import cc.guyimaple.project.agent.domain.repository.AgentConnectorRepository;
import cc.guyimaple.project.agent.registry.service.impl.AgentConnectorServiceImpl;
import cc.guyimaple.project.agent.registry.ChatClientAgentFactory;
import cc.guyimaple.project.agent.service.AgentExecution;
import cc.guyimaple.project.agent.registry.service.AgentRegistry;
import cc.guyimaple.project.agent.registry.service.RunService;
import cc.guyimaple.project.agent.registry.service.impl.AgentRegistryImpl;
import cc.guyimaple.project.agent.registry.service.impl.DefaultAgentRuntime;
import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import cc.guyimaple.project.babata.capability.service.impl.CapabilityDispatcherImpl;
import cc.guyimaple.project.babata.domain.AgentFactory;
import cc.guyimaple.project.babata.model.service.ModelConnectorService;
import cc.guyimaple.project.babata.security.SecurityConfiguration;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import java.util.List;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/** 装配交互与持久任务共用的智能体、模型、工具和认证能力。 */
@Configuration(proxyBeanMethods = false)
@Import({AgentConnectorServiceImpl.class, ModelConfiguration.class, SecurityConfiguration.class, CapabilityDispatcherImpl.class})
@ComponentScan({"cc.guyimaple.project.api", "cc.guyimaple.project.agent.controller",
        "cc.guyimaple.project.babata.security.controller", "cc.guyimaple.project.babata.model.controller",
        "cc.guyimaple.project.babata.capability.controller",
        "cc.guyimaple.project.babata.capability.resource"})
@EntityScan({"cc.guyimaple.project.agent.domain.entity", "cc.guyimaple.project.babata.model.domain.entity",
        "cc.guyimaple.project.babata.security.domain.entity", "cc.guyimaple.project.babata.capability.domain.entity",
        "cc.guyimaple.project.babata.capability.resource.domain.entity"})
@EnableJpaRepositories({"cc.guyimaple.project.agent.domain.repository", "cc.guyimaple.project.babata.model.domain.repository",
        "cc.guyimaple.project.babata.security.domain.repository", "cc.guyimaple.project.babata.capability.domain.repository",
        "cc.guyimaple.project.babata.capability.resource.domain.repository"})
public class AgentConfiguration {
    @Bean
    ChatClientAgentFactory chatClientAgentFactory(ModelConnectorService models, CapabilityDispatcher dispatcher,
                                                   ObjectProvider<AgentExecution> execution,
                                                   OwnerContext owners, org.springframework.context.ApplicationEventPublisher events) {
        // 交互应用不装配持久任务组件，只有后台执行需要检查点和预算控制。
        var context = execution.getIfAvailable();
        return new ChatClientAgentFactory(() -> context == null ? null : context.checkpoint(),
                id -> context == null ? models.byRevision(id) : context.model(id),
                () -> {
            var callbacks = new java.util.ArrayList<ToolCallback>();
            dispatcher.catalog().forEach(tool -> callbacks.add(new BuiltinToolCallback(tool, dispatcher)));
            // 设备回调沿用当前用户令牌或后台任务租约的有效期。
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            if (auth instanceof org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken jwt
                    && jwt.isAuthenticated() && jwt.getToken().getExpiresAt() != null)
                events.publishEvent(new InteractiveTools(owners.currentId(),
                        () -> java.time.Instant.now().isBefore(jwt.getToken().getExpiresAt()), callbacks));
            else if (auth instanceof cc.guyimaple.project.babata.security.TaskAuthentication task)
                events.publishEvent(new InteractiveTools(owners.currentId(), task::active, callbacks));
            return callbacks;
        });
    }

    @Bean
    RunService agentRuntime(AgentRegistry registry, OwnerContext owners) {
        return new DefaultAgentRuntime(registry, owners::currentId);
    }

    @Bean
    AgentRegistry agentRegistry(AgentDefinitionRepository definitions, AgentDraftRepository drafts,
                                AgentVersionRepository versions, AgentConnectorRepository connectors, OwnerContext owners, ModelConnectorService models,
                                List<AgentFactory> factories) {
        return new AgentRegistryImpl(definitions, drafts, versions, connectors, owners::currentId, models::currentRevision,
                factories);
    }
}
