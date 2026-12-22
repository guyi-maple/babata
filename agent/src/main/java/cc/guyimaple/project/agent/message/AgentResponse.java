package cc.guyimaple.project.agent.message;

import org.springframework.ai.chat.metadata.FinishReasonCategory;
import org.springframework.ai.chat.metadata.Usage;

import java.util.List;

/** 汇总智能体输出内容、停止原因和模型用量。 */
public record AgentResponse(List<ContentBlock> messages, FinishReasonCategory finishReason, Usage usage) {
}
