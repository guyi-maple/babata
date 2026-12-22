package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.capability.CapabilityDispatcher;
import cc.guyimaple.project.babata.capability.GrantedCapability;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.access.AccessDeniedException;
import java.time.Instant;
import java.util.UUID;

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

    @Override
    public ToolDefinition getToolDefinition() {
        var descriptor = grant.descriptor();
        return ToolDefinition.builder().name(descriptor.code().replace('.', '_'))
                .description(descriptor.description()).inputSchema(descriptor.inputSchema().toString()).build();
    }

    @Override
    public String call(String toolInput) {
        if (!principal.getToken().getExpiresAt().isAfter(Instant.now()) || Thread.currentThread().isInterrupted()) {
            throw new AccessDeniedException("Inactive tool context");
        }
        // Spring AI may execute callbacks on its own worker. Keep credentials out of model inputs.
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
