package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.agent.config.InteractiveTools;
import cc.guyimaple.project.babata.capability.domain.dto.CapabilityCandidate;
import cc.guyimaple.project.babata.capability.service.CapabilitySearch;
import cc.guyimaple.project.babata.task.domain.entity.GatewayPublicationEntity;
import cc.guyimaple.project.babata.task.domain.repository.GatewayPublicationRepository;
import cc.guyimaple.project.babata.task.service.CapabilityGateway;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.context.event.EventListener;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import java.util.UUID;
import java.util.stream.Collectors;

/** 已发布的设备高风险操作只允许申请审批，不向模型提供决定入口。 */
@Component
@RequiredArgsConstructor
final class PublishedDeviceTools {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final GatewayPublicationRepository publications;
    private final CapabilitySearch catalog;
    private final CapabilityGateway gateway;
    private final TransactionTemplate transactions;

    /** 按完整引用批量装配当前账户的在线设备，子助手不能直接发起写入。 */
    @EventListener
    public void register(InteractiveTools event) {
        if (!event.ancestors().isEmpty() ||
                !(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt)) return;
        var grants = publications.findByOwnerId(event.owner()).stream()
                .filter(g -> g.isEnabled() && (g.getRef().startsWith("device:") || g.getRef().startsWith("agent-connector:")) && event.allows(g.getRef()))
                .collect(Collectors.toMap(GatewayPublicationEntity::getRef, GatewayPublicationEntity::getRevision));
        if (grants.isEmpty()) return;
        for (var target : catalog.resolveAll(grants.keySet())) {
            if (!target.requiresApproval() || !"PUBLISHED".equals(target.publication())
                    || !"AVAILABLE".equals(target.status()) || !java.util.Set.of("DEVICE", "LOCAL_ACP").contains(target.kind())) continue;
            event.callbacks().add(request(event, jwt, target, grants.get(target.ref())));
        }
    }

    private ToolCallback request(InteractiveTools event, JwtAuthenticationToken jwt, CapabilityCandidate target, long version) {
        boolean acp = "LOCAL_ACP".equals(target.kind());
        var definition = ToolDefinition.builder().name("approve_device_" + target.binding().substring(0, 24))
                .description("需确认：" + target.deviceName() + " " + target.toolId() + " " + target.name() + " " + target.description())
                .inputSchema(acp ? """
                        {"type":"object","properties":{"text":{"type":"string","minLength":1,"maxLength":32000}},"required":["text"],"additionalProperties":false}
                        """ : target.inputSchema().toString()).build();
        return new ToolCallback() {
            /** 模型只能提交契约中的输入。 */
            public ToolDefinition getToolDefinition() { return definition; }

            /** 在短事务内冻结原目标和发布修订，网关决定后才允许外发。 */
            public String call(String arguments) {
                var previous = SecurityContextHolder.getContext();
                if (!event.active().getAsBoolean() || Thread.currentThread().isInterrupted()
                        || previous.getAuthentication() != null && !jwt.equals(previous.getAuthentication()))
                    throw new AccessDeniedException("Inactive session");
                var security = SecurityContextHolder.createEmptyContext();
                security.setAuthentication(jwt);
                try {
                    SecurityContextHolder.setContext(security);
                    var body = JSON.createObjectNode().put("ref", target.ref()).put("binding", target.binding());
                    var input = JSON.readTree(arguments);
                    if (acp && !input.propertyNames().equals(java.util.Set.of("text"))) throw new IllegalArgumentException();
                    body.set("input", acp ? input.get("text") : input);
                    return transactions.execute(tx -> {
                        var receipt = gateway.prepare("interactive-" + UUID.randomUUID(), body);
                        if (((Number) receipt.get("revision")).longValue() != version)
                            throw new AccessDeniedException("Publication changed");
                        var card = JSON.createObjectNode().put("callId", receipt.get("id").toString())
                                .put("resourceName", target.deviceName()).put("resourceId", target.deviceId())
                                .put("status", "WAITING_USER").put("capability", acp ? target.name() + " · " + target.toolId() : target.toolId())
                                .put("risk", target.policy().risk()).put("effect", target.policy().effect())
                                .put("publicationRevision", version);
                        card.set("input", body.get("input"));
                        return card.toString();
                    });
                } finally {
                    SecurityContextHolder.setContext(previous);
                }
            }
        };
    }
}
