package cc.guyimaple.project.agent.config;

import cc.guyimaple.project.agent.domain.repository.AgentDefinitionRepository;
import cc.guyimaple.project.agent.domain.repository.AgentDraftRepository;
import cc.guyimaple.project.agent.domain.repository.AgentVersionRepository;
import cc.guyimaple.project.agent.registry.ChatClientAgentFactory;
import cc.guyimaple.project.agent.service.AgentExecution;
import cc.guyimaple.project.agent.registry.service.AgentRegistry;
import cc.guyimaple.project.agent.registry.service.RunService;
import cc.guyimaple.project.agent.registry.service.impl.AgentRegistryImpl;
import cc.guyimaple.project.agent.registry.service.impl.DefaultAgentRuntime;
import cc.guyimaple.project.babata.capability.BuiltinTool;
import cc.guyimaple.project.babata.capability.GrantedCapability;
import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import cc.guyimaple.project.babata.capability.service.impl.CapabilityDispatcherImpl;
import cc.guyimaple.project.babata.domain.AgentFactory;
import cc.guyimaple.project.babata.model.service.ModelService;
import cc.guyimaple.project.babata.security.SecurityConfiguration;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import java.util.List;
import java.util.stream.Collectors;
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
@Import({ModelConfiguration.class, SecurityConfiguration.class, CapabilityDispatcherImpl.class})
@ComponentScan({"cc.guyimaple.project.api", "cc.guyimaple.project.agent.controller",
        "cc.guyimaple.project.babata.security.controller", "cc.guyimaple.project.babata.model.controller",
        "cc.guyimaple.project.babata.capability.controller"})
@EntityScan({"cc.guyimaple.project.agent.domain.entity", "cc.guyimaple.project.babata.model.domain.entity",
        "cc.guyimaple.project.babata.security.domain.entity", "cc.guyimaple.project.babata.capability.domain.entity"})
@EnableJpaRepositories({"cc.guyimaple.project.agent.domain.repository", "cc.guyimaple.project.babata.model.domain.repository",
        "cc.guyimaple.project.babata.security.domain.repository", "cc.guyimaple.project.babata.capability.domain.repository"})
public class AgentConfiguration {
    private static String reference(GrantedCapability grant) {
        return grant.descriptor().code() + "@" + grant.descriptor().version();
    }

    @Bean
    ChatClientAgentFactory chatClientAgentFactory(ModelService models, CapabilityDispatcher dispatcher,
                                                   ObjectProvider<AgentExecution> execution) {
        // 交互应用不装配持久任务组件，只有后台执行需要检查点和预算控制。
        var context = execution.getIfAvailable();
        return new ChatClientAgentFactory(() -> context == null ? null : context.checkpoint(),
                id -> context == null ? models.byId(id) : context.model(id),
                refs -> dispatcher.catalog().stream()
                // 所有版本都获得内置工具，显式授权的写入只能经过任务审批网关。
                .filter(tool -> tool.grantId() == null && BuiltinTool.catalog().containsKey(tool.descriptor().code()))
                .<ToolCallback>map(tool -> new GrantedToolCallback(tool, dispatcher)).toList());
    }

    @Bean
    RunService agentRuntime(AgentRegistry registry, OwnerContext owners) {
        return new DefaultAgentRuntime(registry, owners::currentId);
    }

    @Bean
    AgentRegistry agentRegistry(AgentDefinitionRepository definitions, AgentDraftRepository drafts,
                                AgentVersionRepository versions, OwnerContext owners, ModelService models,
                                CapabilityDispatcher dispatcher, List<AgentFactory> factories) {
        return new AgentRegistryImpl(definitions, drafts, versions, owners::currentId, models::available,
                () -> dispatcher.catalog().stream().map(AgentConfiguration::reference).collect(Collectors.toSet()),
                factories);
    }
}
