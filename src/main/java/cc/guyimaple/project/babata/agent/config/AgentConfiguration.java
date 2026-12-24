package cc.guyimaple.project.babata.agent.config;

import cc.guyimaple.project.babata.agent.domain.AgentFactory;
import cc.guyimaple.project.babata.agent.domain.repository.AgentConnectorRepository;
import cc.guyimaple.project.babata.agent.domain.repository.AgentDefinitionRepository;
import cc.guyimaple.project.babata.agent.domain.repository.AgentDraftRepository;
import cc.guyimaple.project.babata.agent.domain.repository.AgentVersionRepository;
import cc.guyimaple.project.babata.agent.runtime.ChatClientAgentFactory;
import cc.guyimaple.project.babata.agent.service.AgentExecution;
import cc.guyimaple.project.babata.agent.service.AgentRegistry;
import cc.guyimaple.project.babata.agent.service.RunService;
import cc.guyimaple.project.babata.agent.service.impl.AgentRegistryImpl;
import cc.guyimaple.project.babata.agent.service.impl.DefaultAgentRuntime;
import cc.guyimaple.project.babata.model.service.ModelConnectorService;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import java.util.List;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 装配交互与持久任务共用的智能体、模型、工具和认证能力。 */
@Configuration(proxyBeanMethods = false)
public class AgentConfiguration {
    @Bean
    ChatClientAgentFactory chatClientAgentFactory(AgentExecution execution,
                                                   OwnerContext owners, org.springframework.context.ApplicationEventPublisher events) {
        // 执行服务按当前身份决定是否加载任务检查点和用量。
        return new ChatClientAgentFactory(execution::checkpoint, execution::model, definition -> {
            var refs = definition.capabilityRefs();
            var callbacks = new java.util.ArrayList<ToolCallback>();
            // 设备回调沿用当前用户令牌或后台任务租约的有效期。
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            if (auth instanceof org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken jwt
                    && jwt.isAuthenticated() && jwt.getToken().getExpiresAt() != null)
                events.publishEvent(new InteractiveTools(owners.currentId(), definition.version().agentId(),
                        definition.modelRevisionId(), refs,
                        () -> java.time.Instant.now().isBefore(jwt.getToken().getExpiresAt()), callbacks));
            else if (auth instanceof cc.guyimaple.project.babata.security.auth.TaskAuthentication task)
                events.publishEvent(new InteractiveTools(owners.currentId(), definition.version().agentId(),
                        definition.modelRevisionId(), refs, task::active, callbacks));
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
        return new AgentRegistryImpl(definitions, drafts, versions, connectors, owners::currentId, () -> models.currentRevision(null),
                factories);
    }
}
