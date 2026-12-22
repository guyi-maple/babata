package cc.guyimaple.project.agent.message;

import org.jspecify.annotations.NonNull;
import org.springframework.ai.chat.metadata.FinishReasonCategory;

/** 为最后一个内容块附加模型停止原因。 */
public record FinishContentBlock(FinishReasonCategory finishReason, ContentBlock block) implements ContentBlock {

    /** 沿用被包装内容块的媒体类型。 */
    @Override
    public String contentType() {
        return this.block.contentType();
    }

    /** 委托内部内容块生成可展示文本。 */
    @Override
    public @NonNull String toString() {
        return this.block.toString();
    }
}
