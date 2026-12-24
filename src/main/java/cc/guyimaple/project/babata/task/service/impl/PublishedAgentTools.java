package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.agent.config.InteractiveTools;
import cc.guyimaple.project.babata.agent.service.AgentConnectorService;
import cc.guyimaple.project.babata.agent.service.AgentRegistry;
import cc.guyimaple.project.babata.capability.domain.dto.CapabilityCandidate;
import cc.guyimaple.project.babata.capability.service.CapabilitySearch;
import cc.guyimaple.project.babata.model.service.ModelConnectorService;
import cc.guyimaple.project.babata.task.domain.entity.GatewayPublicationEntity;
import cc.guyimaple.project.babata.task.domain.repository.GatewayPublicationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.agent.chatclient.ChatClientAgent;
import org.springframework.ai.agent.tools.AgentTools;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.context.event.EventListener;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.function.Function;
import java.util.stream.Collectors;

/** 将已持续授权的内部助手作为独立文本工具提供给交互会话。 */
@Component
@RequiredArgsConstructor
final class PublishedAgentTools {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final GatewayPublicationRepository publications;
    private final CapabilitySearch catalog;
    private final AgentConnectorService connectors;
    private final AgentRegistry registry;
    private final ModelConnectorService models;
    private final org.springframework.context.ApplicationEventPublisher events;

    /** 批量筛选获准目标。 */
    @EventListener
    public void register(InteractiveTools event) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof JwtAuthenticationToken jwt) || !jwt.isAuthenticated()) return;
        var grants = publications.findByOwnerId(event.owner()).stream()
                .filter(g -> g.isEnabled() && g.getRef().startsWith("agent-connector:"))
                .filter(g -> event.allows(g.getRef()))
                .collect(Collectors.toMap(GatewayPublicationEntity::getRef, Function.identity()));
        if (grants.isEmpty()) return;
        for (var target : catalog.resolveAll(grants.keySet())) {
            if ("AGENT".equals(target.kind()) && "AVAILABLE".equals(target.status())
                    && "PUBLISHED".equals(target.publication())) {
                event.callbacks().add(callback(event, jwt, target, grants.get(target.ref()).getRevision()));
            }
        }
    }

    private ToolCallback callback(InteractiveTools event, JwtAuthenticationToken jwt,
                                  CapabilityCandidate target, long revision) {
        long id = Long.parseLong(target.ref().split("[:@]")[1]);
        var definition = ToolDefinition.builder().name("agent_" + id)
                .description(target.name() + " · " + target.description())
                .inputSchema("""
                        {"type":"object","additionalProperties":false,"required":["text"],
                         "properties":{"text":{"type":"string","minLength":1,"maxLength":32000}}}
                        """).build();
        return new ToolCallback() {
            /** 模型仅能提交本轮委派文本。 */
            @Override
            public ToolDefinition getToolDefinition() { return definition; }

            /** 无框架上下文时独立运行。 */
            @Override
            public String call(String input) { return call(input, null); }

            /** 复核原授权和连接器后交给框架，保留父运行上下文并隔离子会话。 */
            @Override
            public String call(String input, ToolContext context) {
                var body = JSON.readTree(input);
                var text = body.path("text");
                if (!body.isObject() || body.size() != 1 || !text.isString() || text.asString().isBlank()
                        || text.asString().length() > 32000) throw new IllegalArgumentException();
                var previous = SecurityContextHolder.getContext();
                if (!event.active().getAsBoolean() || Thread.currentThread().isInterrupted()
                        || previous.getAuthentication() != null && !jwt.equals(previous.getAuthentication()))
                    throw new AccessDeniedException("Inactive session");
                var security = SecurityContextHolder.createEmptyContext();
                security.setAuthentication(jwt);
                try {
                    SecurityContextHolder.setContext(security);
                    var grant = publications.findByOwnerIdAndRef(event.owner(), target.ref()).orElseThrow();
                    var current = catalog.resolve(target.ref());
                    var connector = connectors.select(id);
                    if (!grant.isEnabled() || grant.getRevision() != revision || !current.binding().equals(target.binding())
                            || !"PUBLISHED".equals(current.publication()) || !"AVAILABLE".equals(current.status())
                            || connector.agentId() == event.agentId()) throw new AccessDeniedException("Invalid delegation");
                    var version = registry.version(connector.agentId(), connector.agentVersionId());
                    // 子会话只接收本轮文本，重新装配双方都获准的工具，禁止越权及循环委派。
                    var scope = event.child(connector.agentId(), version.configuration().capabilityRefs());
                    events.publishEvent(scope);
                    var client = ChatClient.builder(models.byRevision(event.modelRevision()))
                            .defaultSystem(version.configuration().instructions())
                            .defaultTemplateRenderer((template, variables) -> template);
                    if (!scope.callbacks().isEmpty()) client.defaultTools(scope.callbacks().toArray());
                    var child = ChatClientAgent.builder(client.build()).name(definition.name())
                            .description(definition.description()).build();
                    return AgentTools.asToolCallback(child).call(text.toString(), context);
                } finally {
                    SecurityContextHolder.setContext(previous);
                }
            }
        };
    }
}
