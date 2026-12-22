package cc.guyimaple.project.agent.message;

/** 标识中断运行所属的会话。 */
public record ErrorContentBlock(String conversationId) implements ContentBlock {

    /** 返回空类型，表示错误块不承载媒体数据。 */
    @Override
    public String contentType() {
        return "";
    }

}
