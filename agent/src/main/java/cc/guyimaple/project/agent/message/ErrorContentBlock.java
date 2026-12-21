package cc.guyimaple.project.agent.message;

public record ErrorContentBlock(String conversationId) implements ContentBlock {

    @Override
    public String contentType() {
        return "";
    }

}
