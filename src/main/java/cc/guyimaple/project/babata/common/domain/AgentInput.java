package cc.guyimaple.project.babata.common.domain;

import java.util.List;
import java.util.Objects;

/** 携带目标会话、本轮文本及已完成的历史问答。 */
public record AgentInput(String conversationId, String text, List<ChatTurn> history) {
    public AgentInput {
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(text, "text");
        history = List.copyOf(history);
    }

    public AgentInput(String conversationId, String text) {
        this(conversationId, text, List.of());
    }
}
