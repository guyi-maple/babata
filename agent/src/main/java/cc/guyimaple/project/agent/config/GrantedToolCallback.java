package cc.guyimaple.project.agent.config;

import cc.guyimaple.project.babata.capability.CapabilityDescriptor;
import cc.guyimaple.project.babata.capability.GrantedCapability;
import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import cc.guyimaple.project.babata.security.TaskAuthentication;
import org.springframework.security.core.Authentication;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.UUID;

/** 将账户可用的只读能力适配为 Spring AI 工具。 */
final class GrantedToolCallback implements ToolCallback {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final GrantedCapability grant;
    private final Authentication principal;
    private final CapabilityDispatcher dispatcher;

    GrantedToolCallback(GrantedCapability grant, CapabilityDispatcher dispatcher) {
        this.grant = grant;
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof JwtAuthenticationToken || auth instanceof TaskAuthentication) || !auth.isAuthenticated()) {
            throw new AccessDeniedException("Missing account");
        }
        this.principal = auth;
        this.dispatcher = dispatcher;
    }

    /** 从能力描述提取工具名、说明和输入模式。 */
    @Override
    public ToolDefinition getToolDefinition() {
        return definition(grant.descriptor());
    }

    static ToolDefinition definition(CapabilityDescriptor descriptor) {
        return ToolDefinition.builder().name(descriptor.code().replace('.', '_'))
                .description(descriptor.description()).inputSchema(descriptor.inputSchema().toString()).build();
    }

    /** 验证凭据时效并在调用期间临时恢复授权上下文。 */
    @Override
    public String call(String toolInput) {
        boolean active = switch (principal) {
            case TaskAuthentication task -> task.active();
            case JwtAuthenticationToken jwt -> jwt.getToken().getExpiresAt().isAfter(Instant.now());
            default -> false;
        };
        if (!active || Thread.currentThread().isInterrupted()) {
            throw new AccessDeniedException("Inactive tool context");
        }
        // 回调可能在工作线程中执行，凭据只进入安全上下文。
        var previous = SecurityContextHolder.getContext();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(principal);
        try {
            SecurityContextHolder.setContext(context);
            // 已确认轮次恢复序号，未确认的只读调用重试时沿用原幂等键。
            String key = principal instanceof TaskAuthentication task
                    ? task.invocationPrefix() + ":" + grant.id() + ":" + task.nextToolCall()
                    : UUID.randomUUID().toString();
            return dispatcher.invoke(grant.id(), grant.grantId(), key,
                    JSON.readTree(toolInput)).output().toString();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
