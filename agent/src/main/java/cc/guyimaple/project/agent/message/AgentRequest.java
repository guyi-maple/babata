package cc.guyimaple.project.agent.message;

import java.util.List;
import java.util.UUID;

public record AgentRequest(String modelKey, List<ContentBlock> messages, String conversationId) {

    public AgentRequest {
        if (conversationId == null || conversationId.isBlank()) {
            conversationId = UUID.randomUUID().toString();
        }
    }

    public AgentRequest(String modelKey, List<ContentBlock> messages) {
        this(modelKey, messages, null);
    }
}
