package cc.guyimaple.project.application;

import cc.guyimaple.project.agent.registry.ChatClientAgentFactory;
import cc.guyimaple.project.agent.registry.service.AgentRegistry;
import cc.guyimaple.project.agent.registry.service.RunService;
import cc.guyimaple.project.agent.registry.service.impl.AgentRegistryImpl;
import cc.guyimaple.project.agent.registry.service.impl.DefaultAgentRuntime;
import cc.guyimaple.project.babata.capability.GrantedCapability;
import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import cc.guyimaple.project.babata.common.domain.repository.AgentDefinitionRepository;
import cc.guyimaple.project.babata.common.domain.repository.AgentDraftRepository;
import cc.guyimaple.project.babata.common.domain.repository.AgentVersionRepository;
import cc.guyimaple.project.babata.common.domain.repository.ConversationRepository;
import cc.guyimaple.project.babata.common.domain.repository.ConversationTurnRepository;
import cc.guyimaple.project.babata.common.domain.repository.MessageRepository;
import cc.guyimaple.project.babata.conversation.service.ConversationService;
import cc.guyimaple.project.babata.conversation.service.impl.ConversationServiceImpl;
import cc.guyimaple.project.babata.domain.AgentFactory;
import cc.guyimaple.project.babata.model.service.ModelService;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.security.TaskAuthentication;
import cc.guyimaple.project.babata.task.service.ExecutionJournal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.stream.Collectors;

/** 装配智能体注册、运行和会话服务及其跨模块依赖。 */
@Configuration(proxyBeanMethods = false)
class AgentConfiguration {
    private static String reference(GrantedCapability grant) {
        return grant.descriptor().code() + "@" + grant.descriptor().version();
    }

    @Bean
    ChatClientAgentFactory chatClientAgentFactory(ModelService models, CapabilityDispatcher dispatcher,
                                                   ExecutionJournal journal) {
        return new ChatClientAgentFactory(() ->
                SecurityContextHolder.getContext().getAuthentication() instanceof TaskAuthentication task
                        ? new TaskCheckpointStore(task, journal) : null, id -> {
            return SecurityContextHolder.getContext().getAuthentication() instanceof TaskAuthentication task
                    ? new BudgetedChatModel(models.forTask(id), task, journal) : models.byId(id);
        }, refs -> {
            // 没有工具引用时跳过授权查询，其余情况一次读取目录并按引用顺序装配。
            if (refs.isEmpty()) return List.of();
            var grants = dispatcher.catalog();
            // 写权限仅用于持久任务的审批网关，不能成为模型直接调用的工具。
            return refs.stream().filter(ref -> !"mock.write@1".equals(ref)).<ToolCallback>map(ref -> new GrantedToolCallback(
                    grants.stream().filter(g -> reference(g).equals(ref)).findFirst().orElseThrow(), dispatcher)).toList();
        });
    }

    @Bean
    ConversationService conversations(ConversationRepository conversations, ConversationTurnRepository turns,
                                      MessageRepository messages, AgentDefinitionRepository definitions,
                                      AgentVersionRepository versions, TransactionTemplate tx,
                                      RunService runtime, OwnerContext owners) {
        return new ConversationServiceImpl(conversations, turns, messages, definitions, versions,
                tx, runtime, owners::currentId);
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
