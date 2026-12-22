package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.capability.GrantedCapability;
import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.UUID;

/** 将账户已授权的能力适配为 Spring AI 工具。 */
final class GrantedToolCallback implements ToolCallback {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final GrantedCapability grant;
    private final JwtAuthenticationToken principal;
    private final CapabilityDispatcher dispatcher;

    GrantedToolCallback(GrantedCapability grant, CapabilityDispatcher dispatcher) {
        this.grant = grant;
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt)) {
            throw new AccessDeniedException("Missing account");
        }
        this.principal = jwt;
        this.dispatcher = dispatcher;
    }

    /** 从能力描述提取工具名、说明和输入模式。 */
    @Override
    public ToolDefinition getToolDefinition() {
        var descriptor = grant.descriptor();
        return ToolDefinition.builder().name(descriptor.code().replace('.', '_'))
                .description(descriptor.description()).inputSchema(descriptor.inputSchema().toString()).build();
    }

    /** 验证凭据时效并在调用期间临时恢复授权上下文。 */
    @Override
    public String call(String toolInput) {
        if (!principal.getToken().getExpiresAt().isAfter(Instant.now()) || Thread.currentThread().isInterrupted()) {
            throw new AccessDeniedException("Inactive tool context");
        }
        // 回调可能在工作线程中执行，凭据只进入安全上下文。
        var previous = SecurityContextHolder.getContext();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(principal);
        try {
            SecurityContextHolder.setContext(context);
            return dispatcher.invoke(grant.id(), grant.grantId(), UUID.randomUUID().toString(),
                    JSON.readTree(toolInput)).output().toString();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
