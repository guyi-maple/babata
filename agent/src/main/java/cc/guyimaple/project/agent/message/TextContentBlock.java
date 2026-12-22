package cc.guyimaple.project.agent.message;

import org.jspecify.annotations.NonNull;

/** 保存一次模型输出或用户输入的文本片段。 */
public record TextContentBlock(String text) implements ContentBlock {

    /** 返回文本块约定的媒体类型标识。 */
    @Override
    public String contentType() {
        return "text/plan";
    }

    /** 直接返回原始文本以便拼接增量。 */
    @Override
    public @NonNull String toString() {
        return this.text;
    }
}
