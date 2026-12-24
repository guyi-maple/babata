package cc.guyimaple.project.babata.agent.config;

import cc.guyimaple.project.babata.security.auth.TaskAuthentication;
import cc.guyimaple.project.babata.capability.domain.dto.CapabilityDescriptor;
import cc.guyimaple.project.babata.capability.web.response.CatalogTool;
import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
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
final class BuiltinToolCallback implements ToolCallback {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final CatalogTool tool;
    private final Authentication principal;
    private final CapabilityDispatcher dispatcher;

    BuiltinToolCallback(CatalogTool tool, CapabilityDispatcher dispatcher) {
        this.tool = tool;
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
        return definition(tool.descriptor());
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
                    ? task.invocationPrefix() + ":" + tool.id() + ":" + task.nextToolCall()
                    : UUID.randomUUID().toString();
            return dispatcher.invoke(tool.id(), key,
                    JSON.readTree(toolInput)).output().toString();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
