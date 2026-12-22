package cc.guyimaple.project.agent.message;

import org.springframework.ai.agent.AgentEvent;
import org.springframework.ai.agent.RunEvent;
import org.springframework.ai.agent.model.ModelEvent;
import org.springframework.ai.chat.metadata.FinishReasonCategory;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.frame.ChatModelFrame;
import org.springframework.util.StringUtils;

import java.util.Optional;

public sealed interface ContentBlock permits TextContentBlock,
        FinishContentBlock,
        MediaContentBlock,
        ErrorContentBlock {

    String contentType();

    static ContentBlock toBlock(ChatResponse response) {
        return Optional.ofNullable(response.getResult())
                .map(gen -> {
                    if (StringUtils.hasLength(gen.getMetadata().getFinishReason())) {
                        return new FinishContentBlock(gen.getMetadata().getFinishReasonCategory(), new TextContentBlock(gen.getOutput().getText()));
                    } else {
                        return new TextContentBlock(gen.getOutput().getText());
                    }
                })
                .orElse(null);
    }

    static ContentBlock toBlock(AgentEvent event) {
        return switch (event) {
            case ModelEvent.ModelFrameEvent e
                    when e.frame() instanceof ChatModelFrame.TextDelta(String text)
                    -> new TextContentBlock(text);
            case RunEvent.RunCompletedEvent completed -> new FinishContentBlock(
                    FinishReasonCategory.COMPLETED,
                    new TextContentBlock("")
            );
            case RunEvent.RunInterruptedEvent e -> new ErrorContentBlock(e.runId().runId());
            default -> null;
        };
    }

}
