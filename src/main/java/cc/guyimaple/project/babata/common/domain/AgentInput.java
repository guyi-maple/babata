package cc.guyimaple.project.babata.common.domain;

import java.util.List;
import java.util.Objects;

/** 携带目标会话、本轮文本及已完成的历史问答。 */
public record AgentInput(String conversationId, String text, List<ChatTurn> history, String acpModelId) {
    public AgentInput {
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(text, "text");
        history = List.copyOf(history);
    }

    /** 普通多轮对话沿用默认模型。 */
    public AgentInput(String conversationId, String text, List<ChatTurn> history) {
        this(conversationId, text, history, null);
    }

    /** 单轮任务不携带历史。 */
    public AgentInput(String conversationId, String text) {
        this(conversationId, text, List.of(), null);
    }
}
