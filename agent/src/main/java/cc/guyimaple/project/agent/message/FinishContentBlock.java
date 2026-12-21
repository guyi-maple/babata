package cc.guyimaple.project.agent.message;

import org.jspecify.annotations.NonNull;
import org.springframework.ai.chat.metadata.FinishReasonCategory;

public record FinishContentBlock(FinishReasonCategory finishReason, ContentBlock block) implements ContentBlock {

    @Override
    public String contentType() {
        return this.block.contentType();
    }

    @Override
    public @NonNull String toString() {
        return this.block.toString();
    }
}
