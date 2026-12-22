package cc.guyimaple.project.babata.domain;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record AgentInput(UUID conversationId, String text, List<ChatTurn> history) {
    public AgentInput {
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(text, "text");
        history = List.copyOf(history);
    }

    public AgentInput(UUID conversationId, String text) {
        this(conversationId, text, List.of());
    }
}
