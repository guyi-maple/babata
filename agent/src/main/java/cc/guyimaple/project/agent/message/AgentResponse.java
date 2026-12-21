package cc.guyimaple.project.agent.message;

import org.springframework.ai.chat.metadata.FinishReasonCategory;
import org.springframework.ai.chat.metadata.Usage;

import java.util.List;

public record AgentResponse(List<ContentBlock> messages, FinishReasonCategory finishReason, Usage usage) {
}
