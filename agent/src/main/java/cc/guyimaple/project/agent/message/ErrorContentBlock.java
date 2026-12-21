package cc.guyimaple.project.agent.message;

public record ErrorContentBlock(String sessionId) implements ContentBlock {

    @Override
    public String contentType() {
        return "";
    }

}
